package io.github.nanomuse.chat

/**
 * [T-android-missing-reply-row] Pure, Android-free helpers for the "live reply has
 * nowhere to draw" family of chat bugs.
 *
 * A streaming turn writes its text into a side channel keyed by the assistant
 * message id (`ChatViewModel.streamingById`); the render layer merges that channel
 * over the canonical message list. The contract breaks silently whenever the
 * canonical row is missing — a list reload landing after the placeholder append, a
 * run whose id never made it into the list, a drain that replaced the row — and
 * every consequence hides itself:
 *
 *  - the delta has nowhere to land, so the reply text is never drawn;
 *  - `ChatScreen`'s frozen/live split asks `indexOfFirst { stream.containsKey(id) }`
 *    and gets -1, so the whole transcript is treated as frozen, the live suffix is
 *    EMPTY and even the rows that do exist stop updating (this is the "no text
 *    above the thinking dots" report);
 *  - at turn end the canonical write looks the row up by id, misses, and drops the
 *    accumulated text on the floor.
 *
 * These helpers are the pure core of the fix, kept free of Compose/Android types so
 * the contract can be unit-tested: name the deltas that no row can render, restore a
 * row for each of them, and find the first live row in O(rows).
 */
internal object ChatReplyRows {

    /** Index of the first row whose id is live, or [rows]`.size` when none is. */
    fun <T> firstLiveIndex(rows: List<T>, streamingIds: Set<String>, idOf: (T) -> String): Int {
        if (streamingIds.isEmpty()) return rows.size
        rows.forEachIndexed { index, row -> if (streamingIds.contains(idOf(row))) return index }
        return rows.size
    }

    /**
     * Every live delta needs exactly one row to draw into. Existing rows keep their
     * position; a missing one is appended through [create] (a live delta is always
     * the newest turn, and appending keeps it below the queued user rows it answers).
     * Returns the SAME list instance when nothing is missing, so the per-token
     * streaming path allocates nothing extra.
     */
    fun <T> restoreLiveRows(
        rows: List<T>,
        streamingIds: Collection<String>,
        idOf: (T) -> String,
        create: (String) -> T,
    ): List<T> {
        if (streamingIds.isEmpty()) return rows
        val present = rows.mapTo(HashSet(rows.size)) { idOf(it) }
        val missing = streamingIds.filter { !present.contains(it) }
        if (missing.isEmpty()) return rows
        val out = ArrayList<T>(rows.size + missing.size)
        out.addAll(rows)
        missing.forEach { out.add(create(it)) }
        return out
    }

    /**
     * Live ids that no row can render. Dropping these deltas is the only way to keep
     * the frozen/live split honest: a surviving orphan key makes `firstLiveIndex`
     * fall back to `rows.size`, which freezes the whole transcript.
     */
    fun <T> orphanLiveIds(
        rows: List<T>,
        streamingIds: Collection<String>,
        idOf: (T) -> String,
    ): Set<String> {
        if (streamingIds.isEmpty()) return emptySet()
        val present = rows.mapTo(HashSet(rows.size)) { idOf(it) }
        return streamingIds.filterTo(LinkedHashSet()) { !present.contains(it) }
    }
}
