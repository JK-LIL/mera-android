package io.github.nanomuse.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-android-missing-reply-row] The frozen/live split and the "live delta needs a row"
 * contract, tested on plain strings so no Compose/Android type is involved.
 *
 * Rows are message ids; a "live" id is one the streaming side channel holds a delta
 * for. The bug this covers: a delta whose row is gone used to make the split fall back
 * to `rows.size`, which froze the WHOLE transcript — the reply's text never rendered.
 */
class ChatReplyRowRecoveryTest {

    private val idOf: (String) -> String = { it }

    // ─── firstLiveIndex ────────────────────────────────────────────────

    @Test
    fun `first live row is the split point`() {
        val rows = listOf("user1", "assistant1", "user2", "assistant2")
        assertEquals(3, ChatReplyRows.firstLiveIndex(rows, setOf("assistant2"), idOf))
    }

    @Test
    fun `no live row freezes nothing when the list is empty`() {
        assertEquals(0, ChatReplyRows.firstLiveIndex(emptyList<String>(), setOf("assistant1"), idOf))
    }

    @Test
    fun `an orphan live id falls back to the end of the list`() {
        // This is the -1 case that froze the whole transcript. It must stay a valid
        // index (rows.size) so the caller can still build the frozen prefix.
        val rows = listOf("user1", "assistant1", "user2")
        assertEquals(3, ChatReplyRows.firstLiveIndex(rows, setOf("ghost"), idOf))
    }

    @Test
    fun `no daemon deltas means the whole list is frozen`() {
        val rows = listOf("user1", "assistant1")
        assertEquals(rows.size, ChatReplyRows.firstLiveIndex(rows, emptySet(), idOf))
    }

    @Test
    fun `several live rows split at the first one`() {
        val rows = listOf("user1", "assistant1", "assistant2")
        assertEquals(1, ChatReplyRows.firstLiveIndex(rows, setOf("assistant1", "assistant2"), idOf))
    }

    // ─── restoreLiveRows ───────────────────────────────────────────────

    @Test
    fun `a live delta with no row is appended so its text has somewhere to land`() {
        val rows = listOf("user1", "assistant1", "user2")
        val restored = ChatReplyRows.restoreLiveRows(rows, listOf("assistant2"), idOf) { it }
        assertEquals(listOf("user1", "assistant1", "user2", "assistant2"), restored)
    }

    @Test
    fun `restoring keeps the split working afterwards`() {
        val rows = listOf("user1", "assistant1", "user2")
        val live = listOf("assistant2")
        val restored = ChatReplyRows.restoreLiveRows(rows, live, idOf) { it }
        assertEquals(3, ChatReplyRows.firstLiveIndex(restored, live.toSet(), idOf))
    }

    @Test
    fun `nothing missing returns the same instance`() {
        val rows = listOf("user1", "assistant1")
        val restored = ChatReplyRows.restoreLiveRows(rows, listOf("assistant1"), idOf) { it }
        assertSame(rows, restored)
    }

    @Test
    fun `no live deltas returns the same instance`() {
        val rows = listOf("user1", "assistant1")
        assertSame(rows, ChatReplyRows.restoreLiveRows(rows, emptyList(), idOf) { it })
    }

    @Test
    fun `restoring is idempotent`() {
        val live = listOf("assistant2")
        val once = ChatReplyRows.restoreLiveRows(listOf("user1"), live, idOf) { it }
        val twice = ChatReplyRows.restoreLiveRows(once, live, idOf) { it }
        assertSame(once, twice)
        assertEquals(listOf("user1", "assistant2"), twice)
    }

    @Test
    fun `a restored live row is appended below the queued user row it answers`() {
        // The reported transcript: two back-to-back user rows, the second queued while
        // the first turn is still streaming. The answer belongs at the bottom, not
        // between them.
        val rows = listOf("user1", "assistant1", "user2", "queued:user3")
        val restored = ChatReplyRows.restoreLiveRows(rows, listOf("assistant2"), idOf) { it }
        assertEquals("assistant2", restored.last())
        assertEquals(4, ChatReplyRows.firstLiveIndex(restored, setOf("assistant2"), idOf))
    }

    @Test
    fun `several missing deltas keep their arrival order`() {
        val restored = ChatReplyRows.restoreLiveRows(
            listOf("user1", "queued:user3"),
            listOf("assistant2", "assistant3"),
            idOf,
        ) { it }
        assertEquals(listOf("user1", "queued:user3", "assistant2", "assistant3"), restored)
    }

    @Test
    fun `an empty list still gets its live row`() {
        val restored = ChatReplyRows.restoreLiveRows(emptyList<String>(), listOf("assistant1"), idOf) { it }
        assertEquals(listOf("assistant1"), restored)
    }

    // ─── orphanLiveIds ─────────────────────────────────────────────────

    @Test
    fun `orphan ids are exactly the deltas no row can render`() {
        val rows = listOf("user1", "assistant1")
        val orphans = ChatReplyRows.orphanLiveIds(rows, listOf("assistant1", "ghost"), idOf)
        assertEquals(setOf("ghost"), orphans)
    }

    @Test
    fun `no orphans when every delta has a row`() {
        assertTrue(
            ChatReplyRows.orphanLiveIds(listOf("assistant1"), listOf("assistant1"), idOf).isEmpty(),
        )
    }

    @Test
    fun `no orphans when there are no deltas`() {
        assertTrue(ChatReplyRows.orphanLiveIds(listOf("user1"), emptyList(), idOf).isEmpty())
    }

    @Test
    fun `every delta is an orphan when the list is empty`() {
        assertEquals(
            setOf("assistant1"),
            ChatReplyRows.orphanLiveIds(emptyList(), listOf("assistant1"), idOf),
        )
    }
}
