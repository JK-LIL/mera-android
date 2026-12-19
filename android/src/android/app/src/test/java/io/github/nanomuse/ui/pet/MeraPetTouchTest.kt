package io.github.nanomuse.ui.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The care trigger must agree with the painted character, not with a rectangle around it. These
 * checks pin every shared hit layer to its zone, the shadow exclusion for the limbs mask, the
 * body's head/body split, and the two camera mappings (native pixels and WebView CSS/DPR pixels).
 */
class MeraPetTouchTest {
    private data class LayerSample(val part: Int, val x: Double, val y: Double, val zone: MeraPetZone)

    private fun assertZone(expected: MeraPetZone, x: Double, y: Double) {
        assertEquals("zone at ($x, $y)", expected, MeraPetTouchHit.zoneAt(x, y))
    }

    @Test fun `every painted layer maps to the renderer zone`() {
        val samples = listOf(
            LayerSample(MeraPetTouchMasks.TAIL, 806.0, 523.0, MeraPetZone.TAIL),
            LayerSample(MeraPetTouchMasks.HAUNCHES, 640.0, 700.0, MeraPetZone.BODY),
            LayerSample(MeraPetTouchMasks.EARS, 200.0, 200.0, MeraPetZone.EAR_LEFT),
            LayerSample(MeraPetTouchMasks.EARS, 510.0, 220.0, MeraPetZone.EAR_RIGHT),
            LayerSample(MeraPetTouchMasks.BODY, 72.0, 558.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.BODY, 72.0, 568.0, MeraPetZone.BODY),
            LayerSample(MeraPetTouchMasks.CHEST_RUFF, 264.0, 672.0, MeraPetZone.BODY),
            LayerSample(MeraPetTouchMasks.LIMBS, 271.0, 768.0, MeraPetZone.PAW),
            LayerSample(MeraPetTouchMasks.FACE, 140.0, 535.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.FACE_POUT, 155.0, 535.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.EYES_OPEN, 220.0, 505.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.EYES_POUT, 215.0, 475.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.EYES_CLOSED, 200.0, 465.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.AHOGE, 300.0, 185.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.HAIR_WINGS, 430.0, 270.0, MeraPetZone.HEAD),
            LayerSample(MeraPetTouchMasks.HAIR_LOCKS, 375.0, 310.0, MeraPetZone.HEAD),
        )
        for (sample in samples) {
            assertEquals(
                "painted part at (${sample.x}, ${sample.y})",
                sample.part,
                MeraPetTouchHit.partAt(sample.x, sample.y),
            )
            assertZone(sample.zone, sample.x, sample.y)
        }
    }

    @Test fun `only hair ears and the head half of the body are head zones`() {
        for (zone in listOf(MeraPetZone.HEAD, MeraPetZone.EAR_LEFT, MeraPetZone.EAR_RIGHT)) {
            assertTrue("$zone is a head zone", zone.isHead)
        }
        for (zone in listOf(MeraPetZone.NONE, MeraPetZone.TAIL, MeraPetZone.PAW, MeraPetZone.BODY)) {
            assertFalse("$zone is not a head zone", zone.isHead)
        }
    }

    @Test fun `blank pixels stay blank even where a head halo would reach them`() {
        val blank = listOf(
            20.0 to 20.0,
            30.0 to 20.0,
            640.0 to 300.0,
            640.0 to 800.0,
            500.0 to 820.0,
            900.0 to 700.0,
            900.0 to 100.0,
            320.0 to 180.0,
        )
        for ((x, y) in blank) {
            assertNull("part at blank ($x, $y)", MeraPetTouchHit.partAt(x, y))
            assertZone(MeraPetZone.NONE, x, y)
        }
        // The live page's findZoneAt would borrow this nearby head hit; the care trigger does not.
        assertZone(MeraPetZone.HEAD, 320.0, 198.0)
        // The point is inside the tail's bounds but not on its paint.
        assertFalse(MeraPetTouchMasks.hit(MeraPetTouchMasks.TAIL, 800.0, 300.0))
        assertZone(MeraPetZone.NONE, 800.0, 300.0)
        assertNull(MeraPetTouchHit.partAt(800.0, 300.0))
    }

    @Test fun `limbs shadow alpha is not a paw and does not hide lower layers`() {
        for ((x, y) in listOf(205.0 to 773.0, 301.0 to 783.0, 327.0 to 777.0, 520.0 to 777.0)) {
            assertTrue("limbs mask alpha at ($x, $y)", MeraPetTouchMasks.hit(MeraPetTouchMasks.LIMBS, x, y))
            assertFalse("art outline at ($x, $y)", MeraPetTouchHit.insidePawArt(x, y))
            assertNull("part at shadow ($x, $y)", MeraPetTouchHit.partAt(x, y))
            assertZone(MeraPetZone.NONE, x, y)
        }
        // The same mask reaches the chest ruff outside the paw; the lower painted layer must win.
        assertTrue(MeraPetTouchMasks.hit(MeraPetTouchMasks.LIMBS, 264.0, 672.0))
        assertFalse(MeraPetTouchHit.insidePawArt(264.0, 672.0))
        assertEquals(MeraPetTouchMasks.CHEST_RUFF, MeraPetTouchHit.partAt(264.0, 672.0))
        assertZone(MeraPetZone.BODY, 264.0, 672.0)
    }

    @Test fun `body switches from head to body at sixty percent of its height`() {
        // body top 238.666..., height 539.333...; the cutoff is 562.266...
        assertZone(MeraPetZone.HEAD, 55.0, 562.2)
        assertZone(MeraPetZone.BODY, 55.0, 562.3)
        assertEquals(MeraPetTouchMasks.BODY, MeraPetTouchHit.partAt(55.0, 562.2))
        assertEquals(MeraPetTouchMasks.BODY, MeraPetTouchHit.partAt(55.0, 562.3))
    }

    @Test fun `native host camera matches Camera fit and maps view pixels`() {
        val geometry = MeraPetTouchGeometry.forNative(768, 1278)!!
        assertEquals(768.0, geometry.cameraWidth, 0.0)
        assertEquals(1278.0, geometry.cameraHeight, 0.0)
        assertEquals(0.8304294478527607, geometry.scale, 1e-9)
        assertEquals(0.895214723926415, geometry.translateX, 1e-9)
        assertEquals(250.359018404908, geometry.translateY, 1e-9)

        assertEquals(MeraPetZone.HEAD, geometry.zoneAt(312.3, 507.8))
        assertEquals(MeraPetZone.EAR_LEFT, geometry.zoneAt(167.0, 416.4))
        assertEquals(MeraPetZone.EAR_RIGHT, geometry.zoneAt(490.8, 341.7))
        assertEquals(MeraPetZone.TAIL, geometry.zoneAt(670.2, 684.7))
        assertEquals(MeraPetZone.PAW, geometry.zoneAt(225.9, 888.1))
        assertEquals(MeraPetZone.PAW, geometry.zoneAt(380.4, 888.1))
        assertEquals(MeraPetZone.BODY, geometry.zoneAt(220.1, 808.4))
        assertEquals(MeraPetZone.NONE, geometry.zoneAt(171.1, 892.3))
        assertEquals(MeraPetZone.NONE, geometry.zoneAt(532.4, 499.5))
    }

    @Test fun `offline camera uses CSS pixels and caps the device pixel ratio at two`() {
        val capped = MeraPetTouchGeometry.forWebView(1080, 2100, 2.75f)!!
        // 1080 / 2.75 = 392.727 CSS px; * 2 = 785.45 -> 785, not 1080 and not 2160.
        assertEquals(785.0, capped.cameraWidth, 0.0)
        assertEquals(1527.0, capped.cameraHeight, 0.0)
        assertEquals(0.8488113496932514, capped.scale, 1e-9)
        assertEquals(0.9150306748466619, capped.translateX, 1e-9)
        assertEquals(366.25628834355837, capped.translateY, 1e-9)

        assertEquals(MeraPetZone.HEAD, capped.zoneAt(439.2, 865.6))
        assertEquals(MeraPetZone.EAR_LEFT, capped.zoneAt(234.8, 737.2))
        assertEquals(MeraPetZone.EAR_RIGHT, capped.zoneAt(690.3, 632.1))
        assertEquals(MeraPetZone.TAIL, capped.zoneAt(942.5, 1114.2))
        assertEquals(MeraPetZone.PAW, capped.zoneAt(317.7, 1400.2))
        assertEquals(MeraPetZone.BODY, capped.zoneAt(309.6, 1288.1))
        assertEquals(MeraPetZone.NONE, capped.zoneAt(240.7, 1406.0))
        assertEquals(MeraPetZone.NONE, capped.zoneAt(748.6, 853.9))
        assertEquals(MeraPetZone.NONE, capped.zoneAt(935.5, 853.9))

        // No cap applies below two: CSS * 1.5 is the view's pixel size again.
        assertEquals(1080.0, MeraPetTouchGeometry.forWebView(1080, 2100, 1.5f)!!.cameraWidth, 0.0)
        assertEquals(2100.0, MeraPetTouchGeometry.forWebView(1080, 2100, 1.5f)!!.cameraHeight, 0.0)
    }

    @Test fun `landscape fit reserves seventy world units for a pulled paw`() {
        val geometry = MeraPetTouchGeometry.forNative(1280, 720)!!
        assertEquals(0.8328137817883511, geometry.scale, 1e-9)
        assertEquals(255.7952420016407, geometry.translateX, 1e-9)
        assertEquals(-58.90533223954054, geometry.translateY, 1e-9)
    }

    @Test fun `invalid camera geometry is rejected`() {
        assertNull(MeraPetTouchGeometry.forNative(0, 1278))
        assertNull(MeraPetTouchGeometry.forNative(768, 0))
        assertNull(MeraPetTouchGeometry.forWebView(0, 2100, 2.75f))
        assertNull(MeraPetTouchGeometry.forWebView(1080, 2100, 0f))
        assertNull(MeraPetTouchGeometry.forWebView(1080, 2100, Float.NaN))
    }
}
