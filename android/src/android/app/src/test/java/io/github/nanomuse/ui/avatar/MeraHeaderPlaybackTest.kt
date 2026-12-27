package io.github.nanomuse.ui.avatar

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraHeaderPlaybackTest {
    @Test fun blinkWaitDoesNotRequireFramePolling() {
        val random = Random(11)
        repeat(1_000) {
            assertTrue(meraHeaderBlinkDelayMs(random) in 3_500L..7_000L)
        }
        assertEquals(140L, MERA_HEADER_BLINK_DURATION_MS)
    }

    @Test fun sipSamplesTheOriginalMotionAndBubbleWindowBeforeARepeatWait() {
        val seed = 29
        val rhythm = MeraSipRhythm(Random(seed))
        val start = rhythm.nextDelay()
        val clock = MeraHeaderSipClock(Random(seed))

        assertTrue(start in 5_000L..12_000L)
        assertEquals(-1L, clock.sample(start - 1L))
        assertEquals(0L, clock.sample(start))
        assertFalse(meraCareSipBubbleAt(clock.sample(start + 1_969L)))
        assertTrue(meraCareSipBubbleAt(clock.sample(start + 1_970L)))
        assertTrue(meraCareSipBubbleAt(clock.sample(start + 3_229L)))
        assertFalse(meraCareSipBubbleAt(clock.sample(start + 3_230L)))
        assertEquals(4_599L, clock.sample(start + 4_599L))

        val finish = start + 4_600L
        assertEquals(-1L, clock.sample(finish))
        rhythm.onSipStarted()
        val repeatWait = rhythm.nextDelay()
        assertTrue(repeatWait in 40_000L..90_000L)
        assertEquals(-1L, clock.sample(finish + repeatWait - 1L))
        assertEquals(0L, clock.sample(finish + repeatWait))
    }

    @Test fun aNewVisibleRunDoesNotInheritTheInterruptedSip() {
        val seed = 7
        val first = MeraSipRhythm(Random(seed)).nextDelay()
        val old = MeraHeaderSipClock(Random(seed))
        assertEquals(2_000L, old.sample(first + 2_000L))

        val resumed = MeraHeaderSipClock(Random(seed))
        assertEquals(-1L, resumed.sample(0L))
        assertEquals(-1L, resumed.sample(first - 1L))
        assertEquals(0L, resumed.sample(first))
    }

    @Test fun aMissedSipNeverReplaysItsFrames() {
        val seed = 36
        val rhythm = MeraSipRhythm(Random(seed))
        val late = rhythm.nextDelay() + 9_000L
        val clock = MeraHeaderSipClock(Random(seed))
        assertEquals(-1L, clock.sample(late))

        rhythm.onSipStarted()
        val next = late + rhythm.nextDelay()
        assertEquals(-1L, clock.sample(next - 1L))
        assertEquals(0L, clock.sample(next))
    }
}
