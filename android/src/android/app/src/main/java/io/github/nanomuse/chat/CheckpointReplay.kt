package io.github.nanomuse.chat

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage

/** Optional verbatim replay of messages that a complete checkpoint already covers. */
object CheckpointReplay {
    data class Plan(
        val messages: List<LLMMessage>,
        val coveredTokens: Int,
        val replayTokens: Int,
        val optionalReplayTokens: Int,
        val estimatedTokens: Int,
    )

    /** Version 3 preserves v2's anchor and stores the accepted optional-token cap. */
    internal const val BOUNDED_REPLAY_MARKER = 3

    internal fun optionalTokenCap(version: Int, storedCap: Int?): Int =
        if (version >= BOUNDED_REPLAY_MARKER) (storedCap ?: 0).coerceAtLeast(0) else Int.MAX_VALUE

    internal data class Decision(val beforeTokens: Int, val afterTokens: Int, val plan: Plan) {
        val accepted: Boolean get() = afterTokens < beforeTokens
        val acceptedOptionalTokens: Int? get() = plan.optionalReplayTokens.takeIf { accepted }
    }

    internal fun choose(
        beforeTokens: Int,
        candidate: Plan,
        measure: (List<LLMMessage>) -> Int,
        mandatory: () -> Plan,
    ): Decision {
        val after = measure(candidate.messages)
        if (after < beforeTokens || candidate.optionalReplayTokens == 0) {
            return Decision(beforeTokens, after, candidate)
        }
        val reduced = mandatory()
        return Decision(beforeTokens, measure(reduced.messages), reduced)
    }

    fun wrapSummary(summary: String): String = "<context-summary>\n" +
        "The following is a summary of the earlier conversation that was compacted to save context space.\n" +
        "Completed work is background. Resume only the explicitly active task if it still agrees with the latest user request. New user instructions take precedence; never revive completed, cancelled or superseded work. Avoid repeating tools whose results are already available.\n\n" +
        summary + "\n</context-summary>"

    /**
     * Spend at most half the actual savings on optional whole turns, and never exceed the
     * model's replay allowance or the accepted marker cap. The mandatory replay may exceed
     * either budget; keep it intact and let the caller reject a non-shrinking replacement.
     */
    fun plan(
        covered: List<LLMMessage>,
        postAnchor: List<LLMMessage>,
        wrappedSummary: String,
        budget: ContextBudget.Plan,
        calibration: ContextEstimate.Calibration = ContextEstimate.Calibration(),
        imageTokens: (ByteArray) -> Int = { 1000 },
        allowOptional: Boolean = true,
        maxOptionalTokens: Int = Int.MAX_VALUE,
    ): Plan {
        val estimator = Estimator(imageTokens)
        val costs = LongArray(covered.size) { estimator.message(covered[it]).toLong() }
        val coveredTokens = costs.sum()
        val starts = covered.indices.filter { ContextTurns.isUserRequest(covered[it]) }
        val firstNewUser = postAnchor.indexOfFirst(ContextTurns::isUserRequest)
        val summaryMessage = LLMMessage(LLMMessage.Role.USER, wrappedSummary)
        val summaryTokens = estimator.message(summaryMessage)
        val tail = postAnchor.toMutableList()
        if (firstNewUser < 0) tail.add(summaryMessage)
        else tail[firstNewUser] = CompactHistory.prependSummary(tail[firstNewUser], wrappedSummary)
        val tailTokens = tail.sumOf { estimator.message(it).toLong() } + ContextEstimate.request(emptyList())

        val required = BooleanArray(covered.size)
        val dependencies = ToolDependencies(covered, postAnchor)
        val latestStart = starts.lastOrNull()
        if (firstNewUser < 0 && covered.isNotEmpty()) {
            val start = latestStart ?: 0
            // Keep the live request, its attachments, and the latest tool iteration
            // (plus irreplaceable chains). The summary stands in for covered prose and old pairs.
            val live = covered.subList(start, covered.size)
            val retained = retainCovered(live, maxTokens = 0, keepRecentIterations = 1) { messages ->
                estimator.total(messages)
            }
            // Use identity: two rows with identical text are still different source rows.
            val retainedMessages = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<LLMMessage, Boolean>())
            retainedMessages.addAll(retained)
            for (index in start until covered.size) required[index] = covered[index] in retainedMessages
        }
        dependencies.closeRequired(required)
        // A tool carrier retained across the marker should not open a request with
        // an assistant message when its original user turn is available.
        val firstRequired = required.indexOfFirst { it }
        if (firstRequired >= 0 && covered[firstRequired].role == LLMMessage.Role.ASSISTANT) {
            starts.lastOrNull { it < firstRequired }?.let { required[it] = true }
        }
        var requiredTokens = 0L
        for (index in covered.indices) if (required[index]) requiredTokens += costs[index]
        val reclaimed = (coveredTokens - requiredTokens - summaryTokens).coerceAtLeast(0)
        val calibratedReserved = calibration.estimate(asInt(tailTokens + requiredTokens))
        val windowSpare = budget.replayBudget(calibratedReserved)
        val rawWindowSpare = (windowSpare / calibration.snapshot().scale).toLong()
        val optionalBudget = if (allowOptional) minOf(reclaimed / 2, rawWindowSpare,
            maxOptionalTokens.coerceAtLeast(0).toLong()) else 0L
        val selected = required.copyOf()
        var optionalTokens = 0L
        if (optionalBudget > 0) {
            // Scan once, newest first. Each optional batch consists of whole turns and
            // extends left over any older tool carrier it depends on. A non-fitting batch
            // ends optional replay instead of pulling unrelated older text back in.
            val turnAt = IntArray(covered.size)
            var turnStart = 0
            var next = 0
            for (index in covered.indices) {
                if (next < starts.size && starts[next] == index) {
                    turnStart = index
                    next++
                }
                turnAt[index] = turnStart
            }
            var end = covered.size
            while (end > 0) {
                var index = end - 1
                var start = turnAt[index]
                var additional = 0L
                while (index >= start) {
                    if (!required[index]) {
                        additional += costs[index]
                        start = minOf(start, turnAt[dependencies.earliest(index)])
                    }
                    index--
                }
                if (optionalTokens + additional > optionalBudget) break
                for (included in start until end) selected[included] = true
                optionalTokens += additional
                end = start
            }
        }
        val outbound = buildList {
            for (index in covered.indices) if (selected[index]) add(covered[index])
            addAll(tail)
        }
        return Plan(outbound, asInt(coveredTokens), asInt(requiredTokens + optionalTokens),
            asInt(optionalTokens), asInt(tailTokens + requiredTokens + optionalTokens))
    }

    internal class Estimator(imageTokens: (ByteArray) -> Int) {
        private val imageCache = java.util.IdentityHashMap<ByteArray, Int>()
        private val messageCache = java.util.IdentityHashMap<LLMMessage, Int>()
        private val imageCost: (ByteArray) -> Int = { bytes -> imageCache.getOrPut(bytes) { imageTokens(bytes) } }

        fun message(message: LLMMessage): Int = messageCache.getOrPut(message) {
            // The constant reply overhead is shared, not charged once per message.
            (ContextEstimate.request(listOf(message), imageTokens = imageCost) - ContextEstimate.request(emptyList()))
                .coerceAtLeast(0)
        }

        fun total(messages: List<LLMMessage>): Int = asInt(
            ContextEstimate.request(emptyList()).toLong() + messages.sumOf { message(it).toLong() },
        )
    }

    private fun asInt(value: Long): Int = value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private class ToolDependencies(covered: List<LLMMessage>, postAnchor: List<LLMMessage>) {
        private val parent = IntArray(covered.size) { it }
        private val size = IntArray(covered.size) { 1 }
        private val first = IntArray(covered.size) { it }
        private val required = BooleanArray(covered.size)
        private val carriers = HashMap<String, Int>()

        init {
            // Count all carriers of an ambiguous/reused id together. Optional removal must
            // not strand one part of a multi-call or mixed result message across a boundary.
            covered.forEachIndexed { index, message ->
                for (part in message.contentParts) toolId(part)?.let { id ->
                    val existing = carriers.putIfAbsent(id, index)
                    if (existing != null) union(existing, index)
                }
            }
            val postCalls = HashSet<String>()
            val postResults = HashSet<String>()
            for (message in postAnchor) for (part in message.contentParts) when (part) {
                is AgentContentPart.ToolUse -> postCalls += part.id
                is AgentContentPart.ToolResult -> if (part.id !in postCalls) postResults += part.id
                else -> Unit
            }
            for (id in postResults) carriers[id]?.let { required[root(it)] = true }
        }

        fun earliest(index: Int): Int = first[root(index)]

        fun closeRequired(selected: BooleanArray) {
            for (index in selected.indices) if (selected[index]) required[root(index)] = true
            for (index in selected.indices) selected[index] = required[root(index)]
        }

        private fun root(index: Int): Int {
            var node = index
            while (parent[node] != node) {
                parent[node] = parent[parent[node]]
                node = parent[node]
            }
            return node
        }

        private fun union(left: Int, right: Int) {
            var a = root(left)
            var b = root(right)
            if (a == b) return
            if (size[a] < size[b]) { val swap = a; a = b; b = swap }
            parent[b] = a
            size[a] += size[b]
            first[a] = minOf(first[a], first[b])
        }

        private fun toolId(part: AgentContentPart): String? = when (part) {
            is AgentContentPart.ToolUse -> part.id
            is AgentContentPart.ToolResult -> part.id
            else -> null
        }?.takeIf { it.isNotEmpty() }
    }

    private data class Step(val assistant: Int, val carriers: List<Int>, val replaceable: Boolean)

    /**
     * Use only after building a successful checkpoint, and only for its covered replay prefix.
     * Uncovered post-anchor messages belong to the caller and must never enter this function.
     *
     * A giant latest turn must not defeat its own checkpoint by replaying every old step. Keep
     * user text and attachments verbatim, plus the last [keepRecentIterations] tool iterations.
     * If that still exceeds [maxTokens], keep the last iteration. Only complete, unambiguous
     * pairs and plain assistant narrative can be replaced by the checkpoint. A signed chain,
     * dangling call/result, mixed user/tool message or attachment stays intact even over budget.
     */
    fun retainCovered(
        messages: List<LLMMessage>,
        maxTokens: Int,
        keepRecentIterations: Int = 3,
        estimate: (List<LLMMessage>) -> Int = { ContextEstimate.request(it) },
    ): List<LLMMessage> {
        require(keepRecentIterations > 0) { "At least one recent tool iteration must be retained" }
        val before = estimate(messages)
        val target = maxTokens.coerceAtLeast(0)
        if (before <= target || messages.isEmpty()) return messages

        val steps = steps(messages)
        // A signature can bind a provider-specific continuation chain. Without an adapter
        // proof that it can be separated, preserve everything from its first signed call.
        val signedStart = messages.indexOfFirst { message ->
            message.contentParts.any {
                it is AgentContentPart.ToolUse && !it.thoughtSignature.isNullOrEmpty()
            }
        }.takeIf { it >= 0 } ?: messages.size

        fun candidate(keep: Int): List<LLMMessage> {
            val removed = mutableSetOf<Int>()
            for (step in steps.dropLast(keep)) {
                if (!step.replaceable || step.assistant >= signedStart ||
                    step.carriers.any { it >= signedStart }
                ) continue
                removed += step.assistant
                removed += step.carriers
            }
            for ((index, message) in messages.withIndex()) {
                if (index < signedStart && message.role == LLMMessage.Role.ASSISTANT &&
                    message.imageParts.isEmpty() && message.audioParts.isEmpty() &&
                    message.contentParts.all { it is AgentContentPart.Text }
                ) removed += index
            }
            return if (removed.isEmpty()) messages else messages.filterIndexed { index, _ -> index !in removed }
        }

        var best = messages
        var bestTokens = before
        for (keep in listOf(keepRecentIterations, 1).distinct()) {
            val candidate = candidate(keep)
            val tokens = estimate(candidate)
            if (tokens < bestTokens) {
                best = candidate
                bestTokens = tokens
            }
            if (bestTokens <= target) break
        }
        return best
    }

    private fun steps(messages: List<LLMMessage>): List<Step> {
        val parts = messages.flatMap { it.contentParts }
        val callCounts = parts.filterIsInstance<AgentContentPart.ToolUse>()
            .groupingBy { it.id }.eachCount()
        val resultCounts = parts.filterIsInstance<AgentContentPart.ToolResult>()
            .groupingBy { it.id }.eachCount()
        return messages.mapIndexedNotNull { index, message ->
            if (message.role != LLMMessage.Role.ASSISTANT) return@mapIndexedNotNull null
            val calls = message.contentParts.filterIsInstance<AgentContentPart.ToolUse>()
            if (calls.isEmpty()) return@mapIndexedNotNull null
            val ids = calls.map { it.id }.toSet()
            val carriers = mutableListOf<Int>()
            val found = mutableSetOf<String>()
            var safe = calls.all {
                it.id.isNotEmpty() && callCounts[it.id] == 1 && resultCounts[it.id] == 1 &&
                    it.thoughtSignature.isNullOrEmpty()
            } && message.imageParts.isEmpty() && message.audioParts.isEmpty() &&
                message.contentParts.all { it is AgentContentPart.Text || it is AgentContentPart.ToolUse }
            for (following in index + 1 until messages.size) {
                val carrier = messages[following]
                if (carrier.role != LLMMessage.Role.USER) break
                val results = carrier.contentParts.filterIsInstance<AgentContentPart.ToolResult>()
                if (results.isEmpty()) break
                if (results.any { it.id !in ids }) {
                    safe = false
                    break
                }
                carriers += following
                found += results.map { it.id }
                safe = safe && carrier.content.isEmpty() &&
                    carrier.imageParts.isEmpty() && carrier.audioParts.isEmpty() &&
                    carrier.contentParts.all { it is AgentContentPart.ToolResult && it.imageData == null }
                if (found == ids) break
            }
            Step(index, carriers, safe && found == ids)
        }
    }
}
