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
}
