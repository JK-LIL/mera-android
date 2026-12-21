package io.github.nanomuse.ui.avatar

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fallback work animation uses a pure clock and stays inside the 4600 ms sip cycle. */
class MeraCareWorkClockTest {
    @Test fun `typing lifts are bounded complements with the right paw half a cycle later`() {
        for (ms in 0L..MERA_CARE_SIP_TOTAL_MS) {
            val left = meraCareTypingLift(ms, right = false)
            val right = meraCareTypingLift(ms, right = true)
            assertTrue("left at $ms = $left", left in 0f..1f)
            assertTrue("right at $ms = $right", right in 0f..1f)
            assertEquals("opposite phases at $ms", 1f, left + right, 1e-5f)
        }

        assertEquals(0.5f, meraCareTypingLift(0L, right = false), 1e-6f)
        assertEquals(0.5f, meraCareTypingLift(0L, right = true), 1e-6f)

        val expectedLeft = (0.5 + 0.5 * sin(155L / 155.0)).toFloat()
        val expectedRight = (0.5 + 0.5 * sin(155L / 155.0 + PI)).toFloat()
        assertEquals(expectedLeft, meraCareTypingLift(155L, right = false), 1e-6f)
        assertEquals(expectedRight, meraCareTypingLift(155L, right = true), 1e-6f)
        assertTrue(expectedLeft > 0.9f)
        assertTrue(expectedRight < 0.1f)
    }

    @Test fun `the sip bubble is confined to its window in the 4600 ms cycle`() {
        assertEquals(4_600L, MERA_CARE_SIP_TOTAL_MS)
        assertFalse(meraCareSipBubbleAt(-1L))
        assertFalse(meraCareSipBubbleAt(0L))
        assertFalse(meraCareSipBubbleAt(MERA_CARE_SIP_BUBBLE_IN_MS - 1L))
        assertTrue(meraCareSipBubbleAt(MERA_CARE_SIP_BUBBLE_IN_MS))
        assertTrue(meraCareSipBubbleAt(MERA_CARE_SIP_BUBBLE_OUT_MS - 1L))
        assertFalse(meraCareSipBubbleAt(MERA_CARE_SIP_BUBBLE_OUT_MS))
        assertFalse(meraCareSipBubbleAt(MERA_CARE_SIP_TOTAL_MS - 1L))
        assertFalse(meraCareSipBubbleAt(MERA_CARE_SIP_TOTAL_MS))

        var visibleSamples = 0L
        for (ms in 0L until MERA_CARE_SIP_TOTAL_MS) {
            if (meraCareSipBubbleAt(ms)) visibleSamples++
        }
        assertEquals(
            MERA_CARE_SIP_BUBBLE_OUT_MS - MERA_CARE_SIP_BUBBLE_IN_MS,
            visibleSamples,
        )
    }

    @Test fun `frame delays keep the 0 34 67 100 sample grid and skip missed frames`() {
        val sampleTimes = listOf(
            0L, 34L, 67L, 100L, 134L, 167L, 200L,
            234L, 267L, 300L, 334L, 367L, 400L,
        )
        for (index in 0 until sampleTimes.lastIndex) {
            assertEquals(
                "delay from ${sampleTimes[index]}",
                sampleTimes[index + 1] - sampleTimes[index],
                meraCareWorkFrameDelayMs(sampleTimes[index]),
            )
        }
        assertEquals(1L, meraCareWorkFrameDelayMs(33L))
        assertEquals(33L, meraCareWorkFrameDelayMs(34L))
        assertEquals(1L, meraCareWorkFrameDelayMs(66L))
        assertEquals(33L, meraCareWorkFrameDelayMs(67L))
        assertEquals(1L, meraCareWorkFrameDelayMs(99L))
        assertEquals(34L, meraCareWorkFrameDelayMs(100L))
        assertEquals(1L, meraCareWorkFrameDelayMs(MERA_CARE_SIP_TOTAL_MS - 1L))
        assertEquals(34L, meraCareWorkFrameDelayMs(MERA_CARE_SIP_TOTAL_MS))

        var time = 0L
        var sampleCount = 0
        while (time < MERA_CARE_SIP_TOTAL_MS) {
            val delay = meraCareWorkFrameDelayMs(time)
            assertTrue("delay $delay at $time", delay in 1L..34L)
            time += delay
            sampleCount++
            assertTrue("overshot the cycle at $time", time <= MERA_CARE_SIP_TOTAL_MS)
            val phase = time % 100L
            assertTrue("off-grid sample $time", phase == 0L || phase == 34L || phase == 67L)
        }
        assertEquals(MERA_CARE_SIP_TOTAL_MS, time)
        assertEquals(138, sampleCount)
    }

    @Test fun `frame delays stay positive before the first sample`() {
        for (elapsed in -100L..-1L) {
            assertEquals(-elapsed, meraCareWorkFrameDelayMs(elapsed))
        }
        assertTrue(meraCareWorkFrameDelayMs(Long.MIN_VALUE) > 0L)
    }
}
