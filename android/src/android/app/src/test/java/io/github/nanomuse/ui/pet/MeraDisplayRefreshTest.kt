package io.github.nanomuse.ui.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraDisplayRefreshTest {
    private class FakeWindow(var preferredRefreshRate: Float = 0f) {
        var writes = 0
        var failWrites = false
    }

    private fun table() = MeraWindowRefreshTable<FakeWindow>(
        read = { window -> window.preferredRefreshRate },
        write = { window, value ->
            if (window.failWrites) throw IllegalStateException("window is going away")
            window.preferredRefreshRate = value
            window.writes += 1
        },
    )

    @Test fun `overlapping owners share one high rate until the last release`() {
        val window = FakeWindow(preferredRefreshRate = 60f)
        val refreshes = table()

        assertTrue(refreshes.acquire(window, 120f))
        assertEquals(120f, window.preferredRefreshRate, 0f)
        assertEquals(1, refreshes.ownerCount(window))

        // A second owner arrives while the first still holds the window.
        assertTrue(refreshes.acquire(window, 120f))
        assertEquals(2, refreshes.ownerCount(window))
        assertEquals("the second owner must not rewrite the window", 1, window.writes)

        // The first owner leaves; the second still needs the high rate.
        refreshes.release(window)
        assertEquals(120f, window.preferredRefreshRate, 0f)
        assertEquals(1, refreshes.ownerCount(window))

        // The last owner leaves and the original preference returns.
        refreshes.release(window)
        assertEquals(60f, window.preferredRefreshRate, 0f)
        assertEquals(0, refreshes.ownerCount(window))
        assertEquals(2, window.writes)
    }

    @Test fun `an owner that arrives second cannot restore the first owner's value`() {
        val window = FakeWindow()
        val refreshes = table()

        assertTrue(refreshes.acquire(window, 120f))
        assertTrue(refreshes.acquire(window, 120f))
        refreshes.release(window)
        refreshes.release(window)
        assertEquals(0f, window.preferredRefreshRate, 0f)

        // Releasing again without ownership does nothing.
        refreshes.release(window)
        assertEquals(0f, window.preferredRefreshRate, 0f)
        assertEquals(2, window.writes)
    }

    @Test fun `a preference already at the target is left alone`() {
        val window = FakeWindow(preferredRefreshRate = 120f)
        val refreshes = table()

        assertTrue(refreshes.acquire(window, 120f))
        refreshes.release(window)
        assertEquals(120f, window.preferredRefreshRate, 0f)
        assertEquals(0, window.writes)
    }

    @Test fun `a failed window write leaves no owner behind`() {
        val window = FakeWindow()
        window.failWrites = true
        val refreshes = table()

        assertFalse(refreshes.acquire(window, 120f))
        assertEquals(0, refreshes.ownerCount(window))

        window.failWrites = false
        assertTrue(refreshes.acquire(window, 120f))
        assertEquals(120f, window.preferredRefreshRate, 0f)
        refreshes.release(window)
        assertEquals(0f, window.preferredRefreshRate, 0f)
    }

    @Test fun `a value changed by someone else is not overwritten on release`() {
        val window = FakeWindow()
        val refreshes = table()

        assertTrue(refreshes.acquire(window, 120f))
        window.preferredRefreshRate = 90f
        refreshes.release(window)
        assertEquals(90f, window.preferredRefreshRate, 0f)
        assertEquals(1, window.writes)
    }

    @Test fun `a second owner with another target does not rewrite or restore the window`() {
        val window = FakeWindow(preferredRefreshRate = 60f)
        val refreshes = table()

        // The chat owns the window first; the full-screen pet joins later with its own target.
        assertTrue(refreshes.acquire(window, 120f))
        assertTrue(refreshes.acquire(window, 90f))
        assertEquals(120f, window.preferredRefreshRate, 0f)
        assertEquals(1, window.writes)
        assertEquals(2, refreshes.ownerCount(window))

        // Releasing either owner must keep the window at the first target.
        refreshes.release(window)
        assertEquals(120f, window.preferredRefreshRate, 0f)
        assertEquals(1, refreshes.ownerCount(window))

        // Only the last owner restores the preference that existed before the first acquire.
        refreshes.release(window)
        assertEquals(60f, window.preferredRefreshRate, 0f)
        assertEquals(0, refreshes.ownerCount(window))
        assertEquals(2, window.writes)
    }

    @Test fun `a failed second acquire keeps the first owner and its target`() {
        val window = FakeWindow(preferredRefreshRate = 60f)
        val refreshes = table()

        assertTrue(refreshes.acquire(window, 120f))
        window.failWrites = true
        // The shared entry is already present, so joining needs no write and must succeed.
        assertTrue(refreshes.acquire(window, 120f))
        assertEquals(2, refreshes.ownerCount(window))

        window.failWrites = false
        refreshes.release(window)
        assertEquals(120f, window.preferredRefreshRate, 0f)
        refreshes.release(window)
        assertEquals(60f, window.preferredRefreshRate, 0f)
        assertEquals(0, refreshes.ownerCount(window))
    }
}
