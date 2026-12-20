package io.github.nanomuse.ui.avatar

import androidx.compose.ui.unit.dp
import io.github.nanomuse.care.Drink
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The header scene host's timing, gating, viewport, script safety and static fallback. */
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

    @Test fun `the scene action is one shot for 4600 ms with its bubble during the hold`() {
        assertEquals(4_600L, MERA_CARE_SIP_TOTAL_MS)
        assertEquals(1_970L, MERA_CARE_SIP_BUBBLE_IN_MS)
        assertEquals(3_230L, MERA_CARE_SIP_BUBBLE_OUT_MS)
        assertTrue(MERA_CARE_SIP_BUBBLE_IN_MS > 0L)
        assertTrue(MERA_CARE_SIP_BUBBLE_IN_MS < MERA_CARE_SIP_BUBBLE_OUT_MS)
        assertTrue(MERA_CARE_SIP_BUBBLE_OUT_MS < MERA_CARE_SIP_TOTAL_MS)
        assertEquals("mera-avatar-sip.js", MERA_CARE_SIP_SCRIPT_ASSET)
    }

    @Test fun `the scene viewport is centred on a two-D working disc capped by the title slot`() {
        // Real title slots: the home header reserves 136 dp (124 dp for the small deep-link
        // header), the chat header 144 dp. Working face diameter is 2 x the size setting.
        for (screen in listOf(320, 360, 390, 412, 600, 800)) {
            for (gutter in listOf(124, 136, 144)) {
                val slot = (screen - gutter).dp
                for (disc in listOf(36, 44, 56, 66, 76)) {
                    val viewport = meraCareSceneViewport(slot, disc.dp)
                    val diameter = disc * 2
                    val maxWidth = diameter * 1.5f
                    val label = "screen=$screen gutter=$gutter disc=$disc"
                    assertEquals(label, diameter.toFloat(), viewport.height.value, 0.001f)
                    assertEquals(label, minOf(maxWidth, slot.value), viewport.width.value, 0.001f)
                    assertTrue("$label width fits slot", viewport.width <= slot)
                    assertTrue("$label width <= 1.5D", viewport.width.value <= maxWidth + 0.001f)
                    if (slot.value >= diameter) {
                        assertTrue("$label width >= D", viewport.width.value >= diameter - 0.001f)
                    }
                    // Fixed layout: only the slot and face size define it, never the animated
                    // working scale, the current avatar state or the sip.
                    assertEquals(viewport, meraCareSceneViewport(slot, disc.dp))
                }
            }
        }

        // Narrow chat: 320 - 144 = 176 dp slot, 76 dp base disc -> W/D = 176/152 = 1.158.
        val narrowChat = meraCareSceneViewport(176.dp, 76.dp)
        assertEquals(176f, narrowChat.width.value, 0.001f)
        assertEquals(152f, narrowChat.height.value, 0.001f)
        assertEquals(1.158f, narrowChat.width.value / narrowChat.height.value, 0.001f)

        // Roomy title slot: width saturates at 1.5D and the max fixed workspace ratio.
        val roomy = meraCareSceneViewport(464.dp, 76.dp)
        assertEquals(228f, roomy.width.value, 0.001f)
        assertEquals(152f, roomy.height.value, 0.001f)
        assertEquals(1.5f, roomy.width.value / roomy.height.value, 0.001f)

        // Small deep-link face: 36 dp -> 72 dp working disc and its 1.5D width still fits.
        val small = meraCareSceneViewport(196.dp, 36.dp)
        assertEquals(108f, small.width.value, 0.001f)
        assertEquals(72f, small.height.value, 0.001f)
    }

    @Test fun `a raw RGB PNG becomes a single line data url that round trips`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 1, 2, -1)
        val url = meraCarePngDataUrl(png)
        assertTrue(url.startsWith("data:image/png;base64,"))
        assertFalse(url.contains('\n'))
        assertFalse(url.contains('\r'))
        assertArrayEquals(png, Base64.getDecoder().decode(url.substringAfter(',')))
    }

    @Test fun `the injected expressions escape their input and never embed raw newlines`() {
        assertEquals("'a\\'b\\\\c\\nd\\u2028'", meraCareJsStringLiteral("a'b\\c\nd\u2028"))
        assertEquals("'\\''", meraCareJsStringLiteral("'"))
        assertEquals("'\\\\'", meraCareJsStringLiteral("\\"))

        val url = meraCarePngDataUrl(byteArrayOf(1, 2, 3, 4))
        val cup = meraCareCupSetupExpression(url)
        assertTrue(cup.contains("typeof window.__meraCareSetCup === 'function'"))
        assertTrue(cup.contains("'$url'"))
        assertFalse(cup.contains('\n'))
        assertTrue(meraCareCupSetupExpression(null).contains("window.__meraCareSetCup(null)"))
        // A string that could break out of a JS literal is escaped, not interpolated raw.
        val suspicious = meraCareJsStringLiteral("x'); window.__meraCareSip(true); ('")
        assertEquals("'x\\'); window.__meraCareSip(true); (\\''", suspicious)
        assertTrue(meraCareSipExpression(true).contains("window.__meraCareSip(true) === true"))
        assertTrue(meraCareSipExpression(false).contains("window.__meraCareSip(false) === true"))
        assertFalse(meraCareSipExpression(true).contains("window.__meraCareSip(true) === true\n"))
    }

    @Test fun `the fallback cup follows the scene lower-right centre offset inside the slot`() {
        // The JS scene places the cup's centre at (+0.38 D, +0.34 D) from the circle centre.
        // A roomy slot lets the horizontal target through; the slot's lower edge clamps the
        // vertical position so the artwork stays inside the clear title slot.
        val width = 400f
        val height = 152f
        val pad = 2f
        val frame = meraCupFrame(width, height, pad)
        val contentCenterX = (MERA_CUP_VISUAL_LEFT + MERA_CUP_VISUAL_RIGHT) / 2f
        val contentCenterY = (MERA_CUP_VISUAL_TOP + MERA_CUP_VISUAL_BOTTOM) / 2f
        val centerX = frame.restX + contentCenterX * frame.cupSize
        val centerY = frame.restY + contentCenterY * frame.cupSize
        assertEquals(width / 2f + MERA_CUP_CENTER_OFFSET_X * height, centerX, 0.02f)
        assertTrue(centerX > width / 2f)
        assertTrue(centerY > height / 2f)
        assertTrue(centerY <= height / 2f + MERA_CUP_CENTER_OFFSET_Y * height + 0.02f)
        // The slot clamps only to keep the artwork inside; the test checks bounds, not an exact
        // bottom edge, so fine timing/geometry refinements in the scene do not break it.
        val left = frame.restX + MERA_CUP_VISUAL_LEFT * frame.cupSize
        val right = frame.restX + MERA_CUP_VISUAL_RIGHT * frame.cupSize
        val top = frame.restY + MERA_CUP_VISUAL_TOP * frame.cupSize
        val bottom = frame.restY + MERA_CUP_VISUAL_BOTTOM * frame.cupSize
        assertTrue(left >= pad - 0.02f)
        assertTrue(right <= width - pad + 0.02f)
        assertTrue(top >= pad - 0.02f)
        assertTrue(bottom <= height - pad + 0.02f)
    }

    @Test fun `the fallback cup uses the scene size ratio and centre constants`() {
        assertEquals(0.44f, MERA_CUP_SIZE_RATIO, 0.0001f)
        assertEquals(0.38f, MERA_CUP_CENTER_OFFSET_X, 0.0001f)
        assertEquals(0.34f, MERA_CUP_CENTER_OFFSET_Y, 0.0001f)
    }

    @Test fun `the resting fallback cup fits every title slot at the lower right`() {
        // The narrowest current title slots: chat subtracts 144 dp, the home header 136 dp.
        // Cover every avatar size, the small deep-link face and the working 2x face, plus the
        // exact working viewports used by the rectangular scene (W/D about 1.16 and 1.5).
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
            add(Triple(176f, 152f, "narrow scene 1.16"))
            add(Triple(228f, 152f, "wide scene 1.5"))
        }
        for ((width, height, label) in cases) {
            val pad = 2f
            val cupFrame = meraCupFrame(width, height, pad)
            val cup = cupFrame.cupSize
            assertTrue("$label scale ${cupFrame.cupScale}", cupFrame.cupScale in 0.82f..1f)
            val left = cupFrame.restX + MERA_CUP_VISUAL_LEFT * cup
            val right = cupFrame.restX + MERA_CUP_VISUAL_RIGHT * cup
            val top = cupFrame.restY + MERA_CUP_VISUAL_TOP * cup
            val bottom = cupFrame.restY + MERA_CUP_VISUAL_BOTTOM * cup
            assertTrue("$label cup left $left", left >= pad - 0.02f)
            assertTrue("$label cup right $right", right <= width - pad + 0.02f)
            assertTrue("$label cup top $top", top >= pad - 0.02f)
            assertTrue("$label cup bottom $bottom", bottom <= height - pad + 0.02f)

            // The cup's centre stays on the lower-right side of the disc, never on the face's
            // upper-left side; narrow slots may clamp it inward but keep the artwork inside.
            val cupCenterX = cupFrame.restX + (MERA_CUP_VISUAL_LEFT + MERA_CUP_VISUAL_RIGHT) / 2 * cup
            val cupCenterY = cupFrame.restY + (MERA_CUP_VISUAL_TOP + MERA_CUP_VISUAL_BOTTOM) / 2 * cup
            assertTrue("$label centre x $cupCenterX", cupCenterX > width / 2f)
            assertTrue("$label centre y $cupCenterY", cupCenterY > height / 2f)
        }
    }
}
