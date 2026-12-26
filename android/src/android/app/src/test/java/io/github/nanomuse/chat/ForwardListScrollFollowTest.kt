package io.github.nanomuse.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardListScrollFollowTest {
    private val thresholdPx = 144 // 48.dp at 3x

    private fun nearBottom(
        lastIndex: Int = 9,
        total: Int = 10,
        lastBottom: Int = 1_000,
        viewportEnd: Int = 1_000,
        afterPadding: Int = 24,
    ): Boolean? = forwardListNearBottom(
        lastVisibleIndex = lastIndex,
        lastVisibleOffset = lastBottom - 200,
        lastVisibleSize = 200,
        totalItemsCount = total,
        viewportEndOffset = viewportEnd,
        afterContentPadding = afterPadding,
        thresholdPx = thresholdPx,
    )

    @Test fun `content growth at bottom follows and SideEffect scroll does not detach`() {
        val f = ForwardListScrollFollow()
        assertTrue(f.shouldFollowStream(nearBottom(), nowMs = 1_000L))

        // Programmatic animateScrollToItem moves the viewport upward past intermediate items.
        // Those passes have no user scroll session and report nearBottom=false mid-flight.
        f.onPositionObserved(nearBottom = false, nowMs = 1_010L)
        assertTrue("programmatic SideEffect must not detach", f.following)
        assertFalse("only streams near bottom trigger scrolls", f.shouldFollowStream(nearBottom = false, nowMs = 1_020L))

        // Once the programmatic scroll reaches the bottom, follow stays armed.
        f.onPositionObserved(nearBottom = true, nowMs = 1_050L)
        assertTrue(f.shouldFollowStream(nearBottom(), nowMs = 1_400L))
    }

    @Test fun `growth while finger is dragging never scrolls even at bottom`() {
        val f = ForwardListScrollFollow()
        f.onUserDragStarted(nowMs = 1_000L)
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 1_050L))

        // User releases finger without moving: quiet window still blocks immediate re-pull.
        f.onUserDragEnded(nowMs = 1_080L)
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 1_200L))
        assertTrue(f.shouldFollowStream(nearBottom(), nowMs = 1_400L))
    }

    @Test fun `touching down without moving pauses follow before any pixel delta`() {
        val f = ForwardListScrollFollow()
        f.onUserDragStarted(nowMs = 2_000L)
        assertTrue(f.userScrollActive)
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 2_010L))
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 2_250L))
    }

    @Test fun `leaving bottom via user drag stops follow until user returns to bottom`() {
        val f = ForwardListScrollFollow()
        f.onUserDragStarted(nowMs = 1_000L)
        f.onUserScrollDelta(nowMs = 1_020L, awayDeltaPx = 80f)
        f.onPositionObserved(nearBottom = false, nowMs = 1_030L)
        f.onUserDragEnded(nowMs = 1_060L)

        assertFalse(f.following)
        assertFalse(f.shouldFollowStream(nearBottom = false, nowMs = 2_000L))
        assertFalse(f.shouldFollowStream(nearBottom = false, nowMs = 10_000L))

        // Content keeps growing while detached: position observation stays false and never re-attaches.
        f.onPositionObserved(nearBottom = false, nowMs = 10_050L)
        assertFalse(f.shouldFollowStream(nearBottom = false, nowMs = 10_100L))

        // User manually scrolls back inside 48.dp of bottom and lifts finger -> follow restored.
        f.onUserDragStarted(nowMs = 11_000L)
        f.onPositionObserved(nearBottom = true, nowMs = 11_050L)
        f.onUserDragEnded(nowMs = 11_060L)
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 11_100L))
        assertTrue(f.shouldFollowStream(nearBottom(), nowMs = 11_400L))
    }

    @Test fun `fling deltas report SideEffect source but fling session marks user motion`() {
        val f = ForwardListScrollFollow()
        f.onUserScrollStart(nowMs = 1_000L)
        f.onUserScrollDelta(nowMs = 1_010L, awayDeltaPx = 120f)
        assertTrue(f.userScrollActive)
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 1_020L))
        f.onPositionObserved(nearBottom = false, nowMs = 1_030L)
        f.onUserScrollEnd(nowMs = 1_200L)
        assertFalse(f.following)
        assertFalse(f.shouldFollowStream(nearBottom = false, nowMs = 2_000L))
    }

    @Test fun `send while user is at top re-arms follow and scrolls down`() {
        val f = ForwardListScrollFollow()
        f.onUserDragStarted(nowMs = 1_000L)
        f.onUserScrollDelta(nowMs = 1_010L, awayDeltaPx = 200f)
        f.onUserDragEnded(nowMs = 1_050L)
        assertFalse(f.following)

        assertTrue(f.onSend(nowMs = 1_100L))
        assertTrue(f.following)
        // Stream growth alone only scrolls once the send-scroll (or manual scroll) reaches bottom.
        assertFalse(f.shouldFollowStream(nearBottom = false, nowMs = 1_200L))
        assertFalse(f.shouldFollowStream(nearBottom = false, nowMs = 1_450L))
        assertTrue(f.shouldFollowStream(nearBottom(), nowMs = 1_500L))
    }

    @Test fun `send while finger is still dragging waits for release and quiet window`() {
        val f = ForwardListScrollFollow()
        f.onUserDragStarted(nowMs = 1_000L)
        assertTrue(f.userScrollActive)
        assertFalse(f.onSend(nowMs = 1_050L))
        assertTrue(f.following)
        assertFalse(f.shouldFollowStream(nearBottom(), nowMs = 1_100L))
        assertFalse(f.canRunPendingSend(nowMs = 1_200L))
        f.onUserDragEnded(nowMs = 1_300L)
        assertFalse(f.canRunPendingSend(nowMs = 1_500L))
        assertTrue(f.canRunPendingSend(nowMs = 1_610L))
    }

    @Test fun `threshold geometry handles content padding and partial last items`() {
        // contentEnd = 1000 - 24 = 976; lastBottom = 1000 -> 24px gap <= 144 threshold.
        assertTrue(nearBottom() == true)
        // Gap of 150px > 144 threshold -> false.
        assertFalse(nearBottom(lastBottom = 976 + 150) == true)
        // Earlier item visible -> not near bottom regardless of padding.
        assertFalse(nearBottom(lastIndex = 7) == true)
        // Empty or not-yet-measured list -> null (no decision yet).
        assertNull(nearBottom(lastIndex = -1, total = 0))
    }
}
