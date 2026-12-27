package io.github.nanomuse.chat

import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMStreamChunk
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompactRecoveryTest {
    private val identity = CompactCheckpointMetadata("a".repeat(64), "source", false)
    private val saved = "Earlier facts. " + "context details; ".repeat(12) + "The unique saved tail ends here:"
    private val anchor = checkNotNull(CompactRecovery.anchor(saved))
    private val complete = LLMStreamChunk.Finished("stop")
    private val length = LLMStreamChunk.Finished("length")
    private fun text(value: String) = LLMStreamChunk.Text(value)

    private suspend fun summarize(
        checkpoint: CompactCheckpoint? = null,
        maxCalls: Int = 6,
        save: suspend (CompactCheckpoint) -> Unit = {},
        progress: (CompactStreamProgress) -> Unit = {},
        send: suspend (LLMMessage, Int) -> Flow<LLMStreamChunk>,
    ): String = CompactSegments().summarizeStream(
        messages = listOf(LLMMessage(LLMMessage.Role.USER, "Synthetic source record")),
        previousSummary = null, activeTask = null, route = "synthetic", window = 128_000,
        maxOutput = 16_384, maxCalls = maxCalls, retryable = { false }, checkpoint = checkpoint,
        checkpointIdentity = identity, onCheckpoint = save, onProgress = progress,
    ) { message, _, _, call, _ -> send(message, call) }

    private suspend inline fun <reified T : Throwable> failure(block: () -> Unit): T {
        try {
            block()
        } catch (caught: Throwable) {
            if (caught is T) return caught
            throw caught
        }
        error("Expected ${T::class.java.simpleName}")
    }

    @Test
    fun `an interrupted attempt recovers using exact split overlap and publishes only new text`() = runTest {
        val checkpoints = mutableListOf<CompactCheckpoint>()
        val progress = mutableListOf<CompactStreamProgress>()
        val result = summarize(save = { checkpoints += it }, progress = { progress += it }) { request, call ->
            if (call == 1) flowOf(text(saved)) else {
                assertEquals(2, call)
                assertTrue(request.content.endsWith(JSONObject.quote(anchor)))
                flowOf(text(anchor.take(25)), LLMStreamChunk.ThinkingDelta("not summary"),
                    text(anchor.drop(25)), text(" new facts."), complete)
            }
        }
        assertEquals("$saved new facts.", result)
        assertEquals(saved, checkpoints.first().partialText)
        assertTrue(progress.any { it.phase == CompactStreamPhase.RESUMING && it.continuationCount == 1 })
        assertEquals(result.length, progress.last().receivedChars)
    }

    @Test
    fun `a restored checkpoint rejects repeated displaced incomplete or whitespace only overlap`() = runTest {
        var checkpoint: CompactCheckpoint? = null
        failure<CompactSummaryOutputException> {
            summarize(maxCalls = 1, save = { checkpoint = it }) { _, _ -> flowOf(text(saved), length) }
        }
        for (reply in listOf(anchor, anchor + anchor, "displaced $anchor extra", anchor.take(25), "$anchor  \n")) {
            var calls = 0
            val caught = failure<CompactSummaryOutputException> {
                summarize(checkpoint = checkpoint) { _, _ -> calls++; flowOf(text(reply), complete) }
            }
            assertEquals(CompactSummaryOutputException.Reason.MERGE_MISMATCH, caught.reason)
            assertEquals(1, calls)
        }
    }

    @Test
    fun `a prefix too short to verify is replaced by a fresh response never spliced`() = runTest {
        val result = summarize { request, call ->
            assertFalse(request.content.contains("exact characters"))
            if (call == 1) flowOf(text("too short"), length)
            else flowOf(text("Complete replacement"), complete)
        }
        assertEquals("Complete replacement", result)
    }

    @Test
    fun `overlap cut off before novel text keeps the original checkpoint without looping`() = runTest {
        var checkpoint: CompactCheckpoint? = null
        var calls = 0
        failure<IOException> {
            summarize(save = { checkpoint = it }) { _, call ->
                calls++
                if (call == 1) flowOf(text(saved), length) else flow {
                    emit(text(anchor.take(32)))
                    throw IOException("synthetic disconnect")
                }
            }
        }
        assertEquals(2, calls)
        assertEquals(saved, checkpoint?.partialText)
        assertEquals(1, checkpoint?.continuationCount)
        val resumed = summarize(checkpoint = checkpoint) { _, call ->
            assertEquals(1, call)
            flowOf(text("$anchor recovered."), complete)
        }
        assertEquals("$saved recovered.", resumed)
    }

    @Test
    fun `callbackFlow network cancellation is recoverable but a real stop is not`() = runTest {
        val disconnected = summarize { _, call ->
            if (call == 1) callbackFlow {
                send(text(saved))
                // Also model the extra wrapper produced by stacktrace recovery when JVM assertions are off.
                val failure = CancellationException("Stream error", LLMError.NetworkError(IOException("synthetic disconnect")))
                cancel("Stream error", failure)
            } else flowOf(text("$anchor resumed."), complete)
        }
        assertEquals("$saved resumed.", disconnected)

        var stopped = false
        var returned = false
        var attempts = 0
        val job = launch {
            summarize { _, _ ->
                attempts++
                flow {
                    try {
                        emit(text(saved))
                        awaitCancellation()
                    } finally {
                        stopped = true
                    }
                }
            }
            returned = true
        }
        runCurrent()
        job.cancel(CancellationException("user stopped", LLMError.NetworkError(IOException("cancelled socket"))))
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(stopped)
        assertFalse(returned)
        assertEquals(1, attempts)

        val cancelled = failure<CancellationException> {
            summarize { _, call ->
                assertEquals(1, call)
                flow { emit(text(saved)); throw CancellationException("provider cancelled") }
            }
        }
        assertEquals("provider cancelled", cancelled.message)
    }

    @Test
    fun `continuation budget is persisted before the request and cannot reset after a stop`() = runTest {
        var checkpoint: CompactCheckpoint? = null
        var attempts = 0
        val job = launch {
            summarize(save = { checkpoint = it }) { _, call ->
                attempts++
                when (call) {
                    1 -> flowOf(text(saved), length)
                    2 -> flowOf(text("$anchor appended once."), length)
                    else -> {
                        assertEquals(2, checkpoint?.continuationCount)
                        flow { awaitCancellation() }
                    }
                }
            }
        }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(3, attempts)
        assertEquals("$saved appended once.", checkpoint?.partialText)
        val caught = failure<CompactSummaryOutputException> {
            summarize(checkpoint = checkpoint) { _, _ -> error("An exhausted checkpoint must not reach the provider") }
        }
        assertEquals(CompactSummaryOutputException.Reason.TRUNCATED, caught.reason)
    }
}
