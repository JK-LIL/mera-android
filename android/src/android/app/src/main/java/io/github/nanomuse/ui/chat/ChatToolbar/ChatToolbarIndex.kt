package io.github.nanomuse.ui.chat

/**
 * Canonical tool history, built once per messages snapshot. Live text/thinking updates never walk
 * history or copy ChatMessage instances. The complete ordered history remains available to details
 * and toolbar actions; an empty overlay replaces that message's tools, not earlier messages' tools.
 *
 * Call [overlay] from one collector. Cache ownership must match the canonical snapshot/session.
 */
internal class ChatToolbarIndex<M, B>(
    messages: List<M>,
    messageId: (M) -> String,
    isAssistant: (M) -> Boolean,
    blocks: (M) -> List<B>,
    private val accepts: (B) -> Boolean,
) {
    private data class Range(val order: Int, val start: Int, val end: Int)
    private val history = ArrayList<B>()
    private val rangesById = HashMap<String, MutableList<Range>>()
    private var previousInputs: Map<String, List<B>> = emptyMap()
    private var previousOverrides: Map<String, List<B>> = emptyMap()
    private var previousResult: List<B> = history

    init {
        for ((order, message) in messages.withIndex()) {
            if (!isAssistant(message)) continue
            val start = history.size
            blocks(message).filterTo(history, accepts)
            // Include empty canonical ranges: a live overlay can introduce its first tool.
            rangesById.getOrPut(messageId(message)) { ArrayList() }
                .add(Range(order, start, history.size))
        }
    }

    fun <D> overlay(streaming: Map<String, D>, blocks: (D) -> List<B>): List<B> {
        val inputs = HashMap<String, List<B>>()
        val overrides = HashMap<String, List<B>>()
        for ((id, delta) in streaming) {
            if (id !in rangesById) continue // Ignore orphans and non-assistant messages.
            val input = blocks(delta)
            inputs[id] = input
            // Stream snapshots are immutable. Reuse a filtered range when only text changed.
            overrides[id] = if (input === previousInputs[id]) {
                previousOverrides.getValue(id)
            } else {
                input.filter(accepts)
            }
        }
        previousInputs = inputs
        // Compare only active ranges, never the complete historical tools table.
        if (overrides == previousOverrides) return previousResult
        val result = if (overrides.isEmpty()) history else {
            val replacements = overrides.flatMap { (id, live) ->
                rangesById.getValue(id).map { it to live }
            }.sortedBy { it.first.order }
            ArrayList<B>().apply {
                var position = 0
                for ((range, live) in replacements) {
                    addAll(history.subList(position, range.start))
                    addAll(live)
                    position = range.end
                }
                addAll(history.subList(position, history.size))
            }
        }
        previousOverrides = overrides
        previousResult = result
        return result
    }
}

/** Gate before reading layoutInfo, so manual scroll frames do not subscribe to list geometry. */
internal inline fun <T> chatLayoutFollowSample(
    canAutoScroll: Boolean,
    scrollInProgress: Boolean,
    nearBottom: () -> Boolean,
    sample: () -> T,
): T? = if (!canAutoScroll || scrollInProgress || !nearBottom()) null else sample()
