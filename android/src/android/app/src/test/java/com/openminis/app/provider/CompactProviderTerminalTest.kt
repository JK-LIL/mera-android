package com.openminis.app.provider

import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.LLMStreamChunk
import com.openminis.app.provider.anthropic.AnthropicProvider
import com.openminis.app.provider.gemini.GeminiProvider
import com.openminis.app.provider.openai.OpenAIProvider
import io.github.nanomuse.chat.CompactSummary
import io.github.nanomuse.chat.CompactSummaryOutputException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CompactProviderTerminalTest {
    private val messages = listOf(LLMMessage(LLMMessage.Role.USER, "synthetic transcript"))

    private fun MockWebServer.enqueueEvents(vararg data: String) = enqueue(
        MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody(data.joinToString("") { "data: $it\n\n" }),
    )

    private suspend fun assertRejected(provider: LLMProvider, expected: CompactSummaryOutputException.Reason) {
        val failure = try {
            CompactSummary.collect(provider.streamMessage(messages, null, 1024))
            error("Expected a compaction failure")
        } catch (error: CompactSummaryOutputException) {
            error
        }
        assertEquals(expected, failure.reason)
    }

    @Test
    fun `OpenAI DONE without a reason and structured refusal cannot certify compaction`() = runBlocking {
        MockWebServer().use { server ->
            val provider = OpenAIProvider("test-key", LLMModel.gpt4oMini, server.url("/").toString().trimEnd('/'))
            val text = """{"choices":[{"delta":{"content":"draft"}}]}"""
            server.enqueueEvents(text, "[DONE]")
            assertRejected(provider, CompactSummaryOutputException.Reason.MISSING_TERMINAL)
            server.enqueueEvents(text, """{"choices":[{"delta":{"refusal":"refusal payload"},"finish_reason":"stop"}]}""", "[DONE]")
            assertRejected(provider, CompactSummaryOutputException.Reason.REFUSED)
        }
    }

    @Test
    fun `OpenAI Responses keeps legacy length while distinguishing filtered output`() = runBlocking {
        MockWebServer().use { server ->
            val provider = OpenAIProvider("test-key", LLMModel.gpt4oMini,
                server.url("/").toString().trimEnd('/'), useResponsesAPI = true)
            val text = """{"type":"response.output_text.delta","delta":"draft"}"""
            val filtered = """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"content_filter"}}}"""
            server.enqueueEvents(text, filtered)
            val legacy = provider.streamMessage(messages, null, 1024).toList()
                .filterIsInstance<LLMStreamChunk.Finished>().single()
            assertEquals("length", legacy.stopReason)
            assertEquals("content_filter", legacy.compactionReason)
            server.enqueueEvents(text, filtered)
            assertRejected(provider, CompactSummaryOutputException.Reason.REFUSED)
        }
    }

    @Test
    fun `Gemini fallback is still available to chat but does not certify compaction`() = runBlocking {
        MockWebServer().use { server ->
            val provider = GeminiProvider("test-key", LLMModel.gemini25Flash, server.url("/").toString().trimEnd('/'))
            val text = """{"candidates":[{"content":{"parts":[{"text":"checkpoint"}]}}]}"""
            server.enqueueEvents(text)
            val legacy = provider.streamMessage(messages, null, 1024).toList()
                .filterIsInstance<LLMStreamChunk.Finished>().single()
            assertEquals("end_turn", legacy.stopReason)
            assertFalse(legacy.explicit)
            server.enqueueEvents(text)
            assertRejected(provider, CompactSummaryOutputException.Reason.MISSING_TERMINAL)
            server.enqueueEvents(text, """{"candidates":[{"finishReason":"STOP"}]}""")
            assertEquals("checkpoint", CompactSummary.collect(provider.streamMessage(messages, null, 1024)))
            val refusal = """{"promptFeedback":{"blockReason":"SAFETY"}}"""
            server.enqueueEvents(refusal)
            assertRejected(provider, CompactSummaryOutputException.Reason.REFUSED)

            val fragmentedRefusal = MockResponse().setHeader("Content-Type", "text/event-stream")
                .setChunkedBody("data: $refusal\r\n\r\n", 7)
            server.enqueue(fragmentedRefusal)
            assertRejected(provider, CompactSummaryOutputException.Reason.REFUSED)

            server.enqueue(fragmentedRefusal)
            val chunks = mutableListOf<LLMStreamChunk>()
            val failure = try {
                provider.streamMessage(messages, null, 1024).toList(chunks)
                error("Expected Gemini's empty-stream error")
            } catch (error: LLMError.TransientError) {
                error
            }
            assertEquals("Empty stream from Gemini", failure.detail)
            assertEquals(listOf(LLMStreamChunk.Started, LLMStreamChunk.Refused), chunks)
        }
    }

    @Test
    fun `Anthropic requires message stop in addition to the delta reason`() = runBlocking {
        MockWebServer().use { server ->
            val provider = AnthropicProvider("test-key", LLMModel.claudeHaiku45, server.url("/").toString().trimEnd('/'))
            val text = """{"type":"content_block_delta","delta":{"type":"text_delta","text":"checkpoint"}}"""
            val end = """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""
            server.enqueueEvents(text, end)
            val legacy = provider.streamMessage(messages, null, 1024).toList()
                .filterIsInstance<LLMStreamChunk.Finished>().single()
            assertEquals("end_turn", legacy.stopReason)
            assertFalse(legacy.explicit)
            server.enqueueEvents(text, end)
            assertRejected(provider, CompactSummaryOutputException.Reason.MISSING_TERMINAL)
            server.enqueueEvents(text, end, """{"type":"message_stop"}""")
            assertEquals("checkpoint", CompactSummary.collect(provider.streamMessage(messages, null, 1024)))
        }
    }
}
