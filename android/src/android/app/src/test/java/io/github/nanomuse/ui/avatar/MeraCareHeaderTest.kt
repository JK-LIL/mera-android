package io.github.nanomuse.ui.avatar

import io.github.nanomuse.care.Drink
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The header sip's timing, guard and drawing geometry, independent of a device. */
class MeraCareHeaderTest {
    @Test fun `the first sip waits five to twelve seconds and later sips forty to ninety`() {
        assertEquals(5_000L..12_000L, meraSipWaitRange(first = true))
        assertEquals(40_000L..90_000L, meraSipWaitRange(first = false))

        val rhythm = MeraSipRhythm(Random(7))
        repeat(64) {
            val wait = rhythm.nextDelay()
            assertTrue("first wait $wait", wait in 5_000L..12_000L)
        }
        rhythm.onSipStarted()
        repeat(128) {
            val wait = rhythm.nextDelay()
            assertTrue("later wait $wait", wait in 40_000L..90_000L)
        }
        // A new visible work period starts with its own fresh first wait, not the 40-90 s one.
        assertTrue(MeraSipRhythm(Random(7)).nextDelay() in 5_000L..12_000L)
    }

    @Test fun `a sip needs the drink, work, visibility, foreground and a disc`() {
        assertTrue(meraSipEnabled(Drink.ORANGE, true, true, true, true))
        for (drink in Drink.entries) assertTrue(meraSipEnabled(drink, true, true, true, true))

        assertFalse(meraSipEnabled(null, true, true, true, true))
        assertFalse(meraSipEnabled(Drink.ORANGE, false, true, true, true))
        assertFalse(meraSipEnabled(Drink.ORANGE, true, false, true, true))
        assertFalse(meraSipEnabled(Drink.ORANGE, true, true, false, true))
        assertFalse(meraSipEnabled(Drink.ORANGE, true, true, true, false))
    }

    @Test fun `the pose lifts to the mouth, holds with a sip and returns to rest`() {
        fun poseAt(ms: Int) = meraSipPose(ms.toFloat() / MERA_SIP_TOTAL_MS)

        val rest = poseAt(0)
        assertEquals(0f, rest.lift, 0.0001f)
        assertEquals(0f, rest.angleDegrees, 0.0001f)
        assertEquals(0f, rest.pawAlpha, 0.0001f)
        assertEquals(0.86f, rest.pawScale, 0.0001f)

        val gripEnd = MERA_SIP_GRIP_MS
        val raiseEnd = gripEnd + MERA_SIP_RAISE_MS
        val holdEnd = raiseEnd + MERA_SIP_HOLD_MS
        val returnEnd = holdEnd + MERA_SIP_RETURN_MS
        assertEquals(returnEnd + MERA_SIP_RELEASE_MS, MERA_SIP_TOTAL_MS)
        assertEquals(1f, poseAt(gripEnd).pawAlpha, 0.0001f)
        assertEquals(0f, poseAt(gripEnd).lift, 0.0001f)

        val raised = poseAt(raiseEnd)
        assertEquals(1f, raised.lift, 0.0001f)
        assertEquals(1f, raised.pawAlpha, 0.0001f)
        assertEquals(1f, raised.pawScale, 0.0001f)
        assertEquals(-6f, raised.angleDegrees, 0.0001f)

        val holdMid = poseAt(raiseEnd + MERA_SIP_HOLD_MS / 2)
        assertEquals(1f, holdMid.lift, 0.0001f)
        assertEquals(-8.4f, holdMid.angleDegrees, 0.0005f)
        assertEquals(1f, holdMid.pawAlpha, 0.0001f)

        val returned = poseAt(returnEnd)
        assertEquals(0f, returned.lift, 0.0001f)
        assertEquals(0f, returned.angleDegrees, 0.0001f)
        assertEquals(1f, returned.pawAlpha, 0.0001f)

        val done = poseAt(MERA_SIP_TOTAL_MS)
        assertEquals(0f, done.lift, 0.0001f)
        assertEquals(0f, done.angleDegrees, 0.0001f)
        assertEquals(0f, done.pawAlpha, 0.0001f)
    }

    @Test fun `the sip bubble speaks during the hold and never outlives the animation`() {
        val raiseEnd = MERA_SIP_GRIP_MS + MERA_SIP_RAISE_MS
        val holdEnd = raiseEnd + MERA_SIP_HOLD_MS
        val returnEnd = holdEnd + MERA_SIP_RETURN_MS
        assertTrue(MERA_SIP_BUBBLE_IN_MS > MERA_SIP_GRIP_MS)
        assertTrue(MERA_SIP_BUBBLE_IN_MS <= raiseEnd)
        assertTrue(MERA_SIP_BUBBLE_OUT_MS > holdEnd)
        assertTrue(MERA_SIP_BUBBLE_OUT_MS < returnEnd)
        assertTrue(MERA_SIP_BUBBLE_OUT_MS < MERA_SIP_TOTAL_MS)
    }

    @Test fun `the mirrored right paw overhangs the cup and the grip pulls it into the slot`() {
        // A mirrored paw's rightmost pixel is contactX paw-widths right of its contact, so the
        // pull must be positive; getting this backwards clips a paw at the title's right edge.
        val expected = MERA_CUP_GRIP_RIGHT_X + MERA_PAW_CONTACT_X * MERA_PAW_WIDTH_PER_CUP
        assertEquals(expected, MERA_PAW_VISUAL_RIGHT_PER_CUP, 0.0001f)
        assertTrue(MERA_PAW_VISUAL_RIGHT_PER_CUP > MERA_CUP_VISUAL_RIGHT)
        assertTrue(MERA_PAW_VISUAL_LEFT_PER_CUP < MERA_CUP_VISUAL_LEFT)
        val frame = meraCupFrame(184f, 152f, 2f)
        assertTrue("paw pull ${frame.pawPull}", frame.pawPull > 0f)
    }

    @Test fun `the resting cup and its paws stay in the title slot and mostly outside the circle`() {
        // The narrowest current chat title slot is the 144 dp chat inset; the home header uses
        // 136 dp. Exercise both, every avatar size, wide-screen panes and the 36 dp deep-link.
        val cases = buildList {
            for (screen in listOf(320, 360, 390, 412, 600)) {
                for (gutter in listOf(136, 144)) {
                    for (base in listOf(44, 56, 66, 76)) {
                        add(Triple((screen - gutter).toFloat(), base.toFloat() * 1.13f, "rest $screen-$gutter-$base"))
                        add(Triple((screen - gutter).toFloat(), base.toFloat() * 2f, "working $screen-$gutter-$base"))
                    }
                }
                add(Triple((screen - 124).toFloat(), 36f * 1.13f, "deep-link rest $screen"))
                add(Triple((screen - 124).toFloat(), 36f * 2f, "deep-link working $screen"))
            }
        }
        for ((width, height, label) in cases) {
            val pad = 2f
            val frame = meraCupFrame(width, height, pad)
            val cup = frame.cupSize
            assertTrue("$label scale ${frame.cupScale}", frame.cupScale in 0.82f..1f)
            val left = frame.restX + MERA_CUP_VISUAL_LEFT * cup
            val right = frame.restX + MERA_CUP_VISUAL_RIGHT * cup
            val top = frame.restY + MERA_CUP_VISUAL_TOP * cup
            val bottom = frame.restY + MERA_CUP_VISUAL_BOTTOM * cup
            assertTrue("$label cup left $left", left >= pad - 0.01f)
            assertTrue("$label cup right $right", right <= width - pad + 0.01f)
            assertTrue("$label cup top $top", top >= pad - 0.01f)
            assertTrue("$label cup bottom $bottom", bottom <= height - pad + 0.01f)

            // During the grip the whole group shifts in by pawPull; both paws must still fit.
            val gripX = frame.restX - frame.pawPull
            val pawLeft = gripX + MERA_PAW_VISUAL_LEFT_PER_CUP * cup
            val pawRight = gripX + MERA_PAW_VISUAL_RIGHT_PER_CUP * cup
            assertTrue("$label paw left $pawLeft", pawLeft >= pad - 0.01f)
            assertTrue("$label paw right $pawRight", pawRight <= width - pad + 0.01f)

            // The artwork's centre sits beyond the circle edge, so the cup reads as beside the
            // avatar rather than on her face. Narrow slots are allowed to borrow only the rim.
            val cupCenterX = frame.restX + (MERA_CUP_VISUAL_LEFT + MERA_CUP_VISUAL_RIGHT) / 2 * cup
            val cupCenterY = frame.restY + (MERA_CUP_VISUAL_TOP + MERA_CUP_VISUAL_BOTTOM) / 2 * cup
            val distance = hypot(cupCenterX - width / 2f, cupCenterY - height / 2f)
            assertTrue("$label centre $distance vs radius ${height / 2f}", distance > height / 2f)
        }
    }

    @Test fun `the straw starts at its rest point, meets the mouth and returns`() {
        val rest = meraSipStraw(100f, 110f, 60f, 90f, 152f, 0f)
        assertEquals(100f, rest.x, 0.001f)
        assertEquals(110f, rest.y, 0.001f)
        val mouth = meraSipStraw(100f, 110f, 60f, 90f, 152f, 1f)
        assertEquals(60f, mouth.x, 0.001f)
        assertEquals(90f, mouth.y, 0.001f)
        // The arc is in the space between the two, not a jump outside the title slot.
        for (step in 1..90) {
            val point = meraSipStraw(100f, 110f, 60f, 90f, 152f, step / 100f)
            assertTrue(point.x in 40f..120f)
            assertTrue(point.y in 20f..130f)
        }
        val back = meraSipStraw(100f, 110f, 60f, 90f, 152f, 0f)
        assertEquals(rest, back)
    }
}
