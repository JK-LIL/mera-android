package io.github.nanomuse.ui.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraPetHeadTouchTrackerTest {
    @Test fun `a head gesture fires exactly once`() {
        val tracker = MeraPetHeadTouchTracker()
        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.EAR_LEFT })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
    }

    @Test fun `a gesture that starts elsewhere fires when it enters the head`() {
        val tracker = MeraPetHeadTouchTracker()
        assertFalse(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.NONE })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.TAIL })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.PAW })
        assertTrue(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.EAR_RIGHT })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { MeraPetZone.HEAD })
    }

    @Test fun `only head zones can fire`() {
        for (zone in MeraPetZone.entries.filter { it.isHead }) {
            val tracker = MeraPetHeadTouchTracker()
            assertTrue("$zone must fire", tracker.observe(true, MeraPetTouchAction.DOWN, 1) { zone })
        }
        for (zone in MeraPetZone.entries.filterNot { it.isHead }) {
            val tracker = MeraPetHeadTouchTracker()
            assertFalse("$zone must not fire", tracker.observe(true, MeraPetTouchAction.DOWN, 1) { zone })
            assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { zone })
            assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { zone })
        }
    }

    @Test fun `not being ready cannot fire and needs a fresh down`() {
        val tracker = MeraPetHeadTouchTracker()
        assertFalse(tracker.observe(false, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { MeraPetZone.HEAD })
        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
    }

    @Test fun `losing readiness mid gesture disarms the rest of that gesture`() {
        val tracker = MeraPetHeadTouchTracker()
        assertFalse(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.TAIL })
        assertFalse(tracker.observe(false, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { MeraPetZone.HEAD })
        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
    }

    @Test fun `a second finger and its trailing single pointer moves cannot fire`() {
        val tracker = MeraPetHeadTouchTracker()
        assertFalse(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.TAIL })
        assertFalse(tracker.observe(true, MeraPetTouchAction.OTHER, 2) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
    }

    @Test fun `a multi touch down never arms and needs a new single finger down`() {
        val tracker = MeraPetHeadTouchTracker()
        assertFalse(tracker.observe(true, MeraPetTouchAction.DOWN, 2) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.CANCEL, 1) { MeraPetZone.HEAD })
        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
    }

    @Test fun `cancel and up end a gesture without accepting their own zone`() {
        for (end in listOf(MeraPetTouchAction.UP, MeraPetTouchAction.CANCEL)) {
            val tracker = MeraPetHeadTouchTracker()
            assertFalse(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.TAIL })
            assertFalse(tracker.observe(true, end, 1) { MeraPetZone.HEAD })
            assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { MeraPetZone.HEAD })
            assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { MeraPetZone.HEAD })
        }
    }

    @Test fun `no zone lookup runs while disabled or after the gesture fired`() {
        val tracker = MeraPetHeadTouchTracker()
        var lookups = 0
        assertFalse(tracker.observe(false, MeraPetTouchAction.DOWN, 1) { lookups++; MeraPetZone.HEAD })
        assertFalse(tracker.observe(false, MeraPetTouchAction.MOVE, 1) { lookups++; MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { lookups++; MeraPetZone.HEAD })
        assertEquals(0, lookups)

        assertTrue(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { lookups++; MeraPetZone.HEAD })
        assertEquals(1, lookups)
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { lookups++; MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.UP, 1) { lookups++; MeraPetZone.HEAD })
        assertFalse(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { lookups++; MeraPetZone.HEAD })
        assertEquals(1, lookups)

        assertFalse(tracker.observe(true, MeraPetTouchAction.DOWN, 1) { lookups++; MeraPetZone.TAIL })
        assertEquals(2, lookups)
        assertTrue(tracker.observe(true, MeraPetTouchAction.MOVE, 1) { lookups++; MeraPetZone.HEAD })
        assertEquals(3, lookups)
    }
}
