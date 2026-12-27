package io.github.nanomuse.chat

import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMStreamChunk
import com.openminis.app.provider.LLMProvider
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A temporary provider may have the same name and model ID as the saved entry. */
internal class CompactRoute private constructor(val provider: LLMProvider, val key: String) {
    companion object {
        fun resolve(turn: LLMProvider?, bound: LLMProvider?, entryId: String?): CompactRoute? {
            val provider = turn ?: bound ?: return null
            val key = if (provider === bound) "entry:$entryId" else "turn:${System.identityHashCode(provider)}"
            return CompactRoute(provider, key)
        }
    }
}

/**
 * One per chat. Feed each checkpoint into the next segment, charging the actual prompt,
 * task, checkpoint and output allowance before taking more history. Only a finished run is
 * returned to the caller for persistence. Continuation state is private to this view model.
 */
internal class CompactSegments {
    private data class Record(val role: String, val json: String) {
        val tokens = ContextEstimate.text(json)
    }
    private data class Cursor(val index: Int = 0, val offset: Int = 0)
    private data class Segment(val text: String, val next: Cursor)
    private data class Resume(
        val fingerprint: ByteArray, val recordCount: Int, val next: Cursor,
        val checkpoint: String, val ceiling: Int,
    )

    @Volatile private var pending: Resume? = null

    suspend fun summarize(
        messages: List<LLMMessage>,
        previousSummary: String?,
        activeTask: String?,
        route: String,
        window: Int,
        maxOutput: Int,
        maxCalls: Int,
        retryable: (Throwable) -> Boolean,
        send: suspend (message: LLMMessage, prompt: String, output: Int, call: Int, split: Boolean) -> String,
    ): String {
        require(messages.isNotEmpty() && maxCalls > 0)
        val last = pending
        pending = null
        val prompt = CompactSummary.systemPrompt(activeTask != null)
        fun request(text: String, checkpoint: String?) =
            LLMMessage(LLMMessage.Role.USER, CompactSummary.userMessage(text, checkpoint, activeTask))
        fun cost(message: LLMMessage) = ContextEstimate.request(listOf(message), prompt)
        val output = CompactSummaryBudget.outputTokens(0, window, maxOutput)
        val inputLimit = window - output
        // An older, much larger model can leave a checkpoint bigger than the new window.
        // In that case summarize it as the oldest source material, never silently drop it.
        val records = ArrayList<Record>(messages.size)
        var checkpoint = previousSummary
        if (!previousSummary.isNullOrBlank() && cost(request("", previousSummary)) > inputLimit / 2) {
            records += Record("previous_checkpoint", JSONObject()
                .put("previous_checkpoint", previousSummary).toString() + "\n")
            checkpoint = null
        }
        for (message in messages) {
            currentCoroutineContext().ensureActive()
            records += Record(message.role.value, CompactSummary.transcript(listOf(message)))
        }

        // Continue may append a reminder. Reuse only if all the prior records match on the
        // same route with the same task and starting checkpoint, never a changed request.
        fun fingerprint(count: Int): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256")
            hash.update(JSONObject.quote(route).toByteArray())
            hash.update("$window/$maxOutput\n".toByteArray())
            hash.update(request("", previousSummary).content.toByteArray())
            for (i in 0 until count) hash.update(records[i].json.toByteArray())
            return hash.digest()
        }
        val resume = last?.takeIf {
            it.recordCount <= records.size && it.fingerprint.contentEquals(fingerprint(it.recordCount))
        }
        var cursor = resume?.next ?: Cursor()
        var ceiling = resume?.ceiling ?: inputLimit
        if (resume != null) checkpoint = resume.checkpoint
        fun rememberProgress() {
            val complete = checkpoint ?: return
            if (cursor != Cursor()) {
                pending = Resume(fingerprint(records.size), records.size, cursor, complete, ceiling)
            }
        }
        var retries = 0
        for (call in 1..maxCalls) {
            currentCoroutineContext().ensureActive()
            val budget = minOf(ceiling, inputLimit - cost(request("", checkpoint)))
            val segment = take(records, cursor, budget)
            val message = request(segment.text, checkpoint)
            // Check the final wire representation, including the quoted checkpoint.
            val allowed = CompactSummaryBudget.outputTokens(cost(message), window, maxOutput)
            val split = cursor != Cursor() || segment.next.index < records.size
            currentCoroutineContext().ensureActive()
            val result = try {
                send(message, prompt, allowed, call, split)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // The provider's tokenizer may disagree. Shrink this and all following
                // segments without replaying earlier ones or retrying quota/network errors.
                currentCoroutineContext().ensureActive()
                if (error is LLMError.Cancelled) throw error
                if (!retryable(error) || retries >= 3) {
                    rememberProgress()
                    throw error
                }
                ceiling = ContextEstimate.text(segment.text) / 2
                if (call == maxCalls) {
                    rememberProgress()
                    throw error
                }
                retries++
                continue
            }
            currentCoroutineContext().ensureActive()
            if (segment.next.index == records.size) return result
            cursor = segment.next
            checkpoint = result
        }
        rememberProgress()
        throw CompactSummaryOutputException(CompactSummaryOutputException.Reason.INCOMPLETE)
    }

    /** Stream recovery uses the same transcript cursor, never a new conversation turn. */
    suspend fun summarizeStream(
        messages: List<LLMMessage>,
        previousSummary: String?,
        activeTask: String?,
        @Suppress("UNUSED_PARAMETER") route: String, // included in the VM's exact source identity
        window: Int,
        maxOutput: Int,
        maxCalls: Int,
        retryable: (Throwable) -> Boolean,
        checkpoint: CompactCheckpoint? = null,
        checkpointIdentity: CompactCheckpointMetadata? = null,
        onCheckpoint: suspend (CompactCheckpoint) -> Unit = {},
        onProgress: (CompactStreamProgress) -> Unit = {},
        send: suspend (message: LLMMessage, prompt: String, output: Int, call: Int, split: Boolean) -> Flow<LLMStreamChunk>,
    ): String {
        require(messages.isNotEmpty() && maxCalls > 0)
        val prompt = CompactSummary.systemPrompt(activeTask != null)
        fun request(text: String, prior: String?, tail: String = "") =
            LLMMessage(LLMMessage.Role.USER, CompactSummary.userMessage(text, prior, activeTask) + tail)
        fun cost(message: LLMMessage) = ContextEstimate.request(listOf(message), prompt)
        val output = CompactSummaryBudget.outputTokens(0, window, maxOutput)
        val inputLimit = window - output
        val records = ArrayList<Record>(messages.size)
        var complete = previousSummary
        if (!previousSummary.isNullOrBlank() && cost(request("", previousSummary)) > inputLimit / 2) {
            records += Record("previous_checkpoint", JSONObject()
                .put("previous_checkpoint", previousSummary).toString() + "\n")
            complete = null
        }
        for (message in messages) {
            currentCoroutineContext().ensureActive()
            records += Record(message.role.value, CompactSummary.transcript(listOf(message)))
        }

        var cursor = Cursor()
        var ceiling = inputLimit
        var number = 1
        var continuations = 0
        var retries = 0
        var partial: String? = null
        if (checkpoint != null) {
            val identity = checkpointIdentity
            val index = checkpoint.recordIndex
            val offset = checkpoint.recordOffset
            val record = records.getOrNull(index)?.json
            if (identity == null || checkpoint.key != identity.key || checkpoint.anchorId != identity.anchorId ||
                checkpoint.active != identity.active || record == null || offset !in record.indices ||
                record[offset].isLowSurrogate() || checkpoint.segment < 1 || checkpoint.ceiling !in 1..inputLimit ||
                checkpoint.continuationCount !in 0..CompactRecovery.MAX_CONTINUATIONS || checkpoint.retryCount !in 0..3 ||
                (checkpoint.completedSummary?.length ?: 0) > CompactSummary.MAX_TEXT_CHARS ||
                (checkpoint.partialText?.length ?: 0) > CompactSummary.MAX_TEXT_CHARS ||
                (index + offset > 0 && checkpoint.completedSummary.isNullOrBlank())
            ) {
                throw CompactSummaryOutputException(CompactSummaryOutputException.Reason.MERGE_MISMATCH)
            }
            cursor = Cursor(index, offset)
            if (cursor != Cursor()) complete = checkpoint.completedSummary
            ceiling = checkpoint.ceiling
            number = checkpoint.segment
            continuations = checkpoint.continuationCount
            retries = checkpoint.retryCount
            partial = checkpoint.partialText
        }

        suspend fun save(text: String?) {
            val identity = checkpointIdentity ?: return
            if (cursor == Cursor() && text.isNullOrBlank()) return
            currentCoroutineContext().ensureActive()
            onCheckpoint(CompactCheckpoint(identity.key, identity.anchorId, identity.active,
                cursor.index, cursor.offset, complete?.takeIf { cursor != Cursor() }, text,
                ceiling, number, continuations, retries))
        }

        var lastChars = partial?.length ?: 0
        var lastDeltaAt: Long? = null
        var lastProgressNs: Long? = null
        var lastSaveNs: Long? = null
        var phase = if (checkpoint == null) CompactStreamPhase.WAITING else CompactStreamPhase.RESUMING
        var knownCount: Int? = null
        fun progress() {
            onProgress(CompactStreamProgress(phase, lastChars, lastDeltaAt, number,
                continuations, knownCount, retries))
            lastProgressNs = System.nanoTime()
        }
        progress()
        for (call in 1..maxCalls) {
            currentCoroutineContext().ensureActive()
            val inputBudget = inputLimit - cost(request("", complete))
            // Reserve space for a short, quoted overlap without shrinking a resumed segment.
            val reserve = minOf(768, (inputBudget / 8).coerceAtLeast(0))
            val budget = minOf(ceiling, inputBudget - reserve)
            val segment = take(records, cursor, budget)
            val isContinuation = partial != null
            if (isContinuation && continuations >= CompactRecovery.MAX_CONTINUATIONS) {
                throw CompactSummaryOutputException(CompactSummaryOutputException.Reason.TRUNCATED)
            }
            val anchor = partial?.let(CompactRecovery::anchor)
            val prefix = if (anchor == null) "" else checkNotNull(partial)
            val message = request(segment.text, complete, anchor?.let(CompactRecovery::requestTail).orEmpty())
            val allowed = CompactSummaryBudget.outputTokens(cost(message), window, maxOutput)
            if (isContinuation) {
                continuations++
                // Charge the attempt before sending, including a process stop before its first delta.
                save(partial)
            }
            knownCount = number.takeIf { segment.next.index == records.size }
            phase = if (isContinuation || (checkpoint != null && call == 1) || retries > 0 && lastChars == 0)
                CompactStreamPhase.RESUMING else CompactStreamPhase.WAITING
            lastChars = prefix.length
            lastDeltaAt = null
            progress()
            val split = cursor != Cursor() || segment.next.index < records.size
            var incoming: CharSequence? = null
            var acceptedLength = 0
            fun savedTail(): String? = incoming?.let {
                CompactRecovery.combine(prefix, anchor, it.subSequence(0, acceptedLength))
            } ?: partial
            val result = try {
                val collected = CompactSummary.collectText(send(message, prompt, allowed, call, split)) { text ->
                    val novelChars = CompactRecovery.novelLength(prefix, anchor, text)
                    if (novelChars > 0 && (acceptedLength > 0 ||
                            (text.length - novelChars until text.length).any { !text[it].isWhitespace() })) {
                        incoming = text
                        acceptedLength = text.length
                        lastChars = prefix.length + novelChars
                        lastDeltaAt = System.currentTimeMillis()
                        val now = System.nanoTime()
                        if (phase != CompactStreamPhase.STREAMING || lastProgressNs?.let {
                                now - it >= CompactRecovery.NOTIFY_INTERVAL_MS * 1_000_000
                            } != false) {
                            phase = CompactStreamPhase.STREAMING
                            progress()
                        }
                        if (lastSaveNs?.let { now - it >= CompactRecovery.SAVE_INTERVAL_MS * 1_000_000 } != false) {
                            save(savedTail())
                            lastSaveNs = now
                        }
                    }
                }
                if (CompactRecovery.novelLength(prefix, anchor, collected) == 0 ||
                    (anchor != null && collected.substring(anchor.length).isBlank())) {
                    throw CompactSummaryOutputException(CompactSummaryOutputException.Reason.MERGE_MISMATCH)
                }
                CompactRecovery.combine(prefix, anchor, collected).trim()
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (error is CancellationException || error is LLMError.Cancelled) throw error
                progress()
                if (CompactRecovery.canContinue(error)) {
                    val tail = savedTail()?.takeUnless(String::isBlank)
                    // No identical follow-up if the attempt made no progress. A user can still
                    // resume at the most recent complete segment, if one exists.
                    val advanced = incoming != null && tail != partial
                    partial = tail
                    save(tail)
                    if (advanced && call < maxCalls && continuations < CompactRecovery.MAX_CONTINUATIONS) continue
                } else if (incoming == null && !isContinuation && retryable(error) && retries < 3) {
                    val shrunk = ContextEstimate.text(segment.text) / 2
                    if (shrunk in 1 until ceiling) {
                        ceiling = shrunk
                        retries++
                        save(null)
                        if (call < maxCalls) continue
                    }
                }
                throw error
            }
            currentCoroutineContext().ensureActive()
            progress()
            if (segment.next.index == records.size) return result
            cursor = segment.next
            complete = result
            partial = null
            continuations = 0
            number++
            save(null)
            lastSaveNs = System.nanoTime()
        }
        throw CompactSummaryOutputException(CompactSummaryOutputException.Reason.INCOMPLETE)
    }

    /** Keep ordinary JSON lines intact. A single huge record can span multiple windows. */
    private fun take(records: List<Record>, start: Cursor, budget: Int): Segment {
        var cursor = start
        var remaining = budget
        val text = StringBuilder()
        while (cursor.index < records.size) {
            val record = records[cursor.index]
            val size = record.tokens
            if (cursor.offset == 0 && size <= remaining) {
                text.append(record.json)
                remaining -= size
                cursor = Cursor(cursor.index + 1)
                continue
            }
            if (text.isNotEmpty() && (size <= budget || remaining < budget / 4)) break
            // Re-quote pieces of the source record, including structured messages. Never
            // let a split expose raw user or tool text as instructions outside the record.
            fun fragment(end: Int) = JSONObject()
                .put("role", record.role)
                .put("record_index", cursor.index)
                .put("offset", cursor.offset)
                .put("continues", end < record.json.length)
                .put("transcript_fragment", record.json.substring(cursor.offset, end))
                .toString() + "\n"
            var low = cursor.offset
            var high = minOf(record.json.length.toLong(), low + 4L * remaining).toInt()
            while (low < high) {
                var end = low + (high - low + 1) / 2
                if (end < record.json.length && record.json[end].isLowSurrogate()) end++
                if (end <= high && ContextEstimate.text(fragment(end)) <= remaining) {
                    low = end
                } else {
                    high = end - 1
                    if (record.json[high].isLowSurrogate()) high--
                }
            }
            if (low == cursor.offset) break
            text.append(fragment(low))
            cursor = if (low == record.json.length) Cursor(cursor.index + 1) else Cursor(cursor.index, low)
            break
        }
        if (text.isEmpty()) throw CompactSummaryOutputException(CompactSummaryOutputException.Reason.INCOMPLETE)
        return Segment(text.toString(), cursor)
    }
}

/**
 * One history generation owns all partial checkpoints and deferred writes. Clear detaches it
 * immediately, then serializes deletion behind any insert already in the database. A late
 * completion from an old generation cannot republish its checkpoint in the new conversation.
 */
internal class CompactSession {
    @Volatile var current = CompactSegments()
        private set
    private val writes = Mutex()

    suspend fun write(owner: CompactSegments, insert: suspend () -> Unit): Boolean = writes.withLock {
        if (current !== owner) return@withLock false
        insert()
        current === owner
    }

    suspend fun clear(delete: suspend () -> Unit) {
        current = CompactSegments()
        writes.withLock { delete() }
    }
}
