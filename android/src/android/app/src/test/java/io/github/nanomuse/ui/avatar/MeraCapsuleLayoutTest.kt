package io.github.nanomuse.ui.avatar

import androidx.compose.ui.unit.dp
import io.github.nanomuse.ui.home.PILL_AREA_HEIGHT
import io.github.nanomuse.ui.home.PILL_OVERLAP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraCapsuleLayoutTest {
    @Test fun `default working avatar leaves the entire two line pill below the face`() {
        val height = meraCapsuleHeight(76.dp, working = true, scale = 2f)
        assertEquals(204.dp, height)
        assertEquals(PILL_AREA_HEIGHT, height - 152.dp)
    }

    @Test fun `reserve space before growth and release it only after the last shrink frame`() {
        // Deep-link chat, then the four visible sizes in Appearance.
        for (diameter in listOf(36, 44, 56, 66, 76)) {
            val disc = diameter.dp
            val expanded = disc * WORKING_CAPSULE_SCALE + PILL_AREA_HEIGHT
            val resting = disc * NORMAL_CAPSULE_SCALE - PILL_OVERLAP + PILL_AREA_HEIGHT
            assertEquals(expanded, meraCapsuleHeight(disc, true, NORMAL_CAPSULE_SCALE))
            for (scale in listOf(Math.nextUp(NORMAL_CAPSULE_SCALE), 1.4f, 1.85f, WORKING_CAPSULE_SCALE)) {
                assertEquals(expanded, meraCapsuleHeight(disc, true, scale))
                assertEquals(expanded, meraCapsuleHeight(disc, false, scale))
            }
            assertEquals(resting.value, meraCapsuleHeight(disc, false, NORMAL_CAPSULE_SCALE).value, 0.001f)
        }
    }

    @Test fun `pill moves with the face without leaving the reserved area`() {
        val disc = 76.dp
        var previous = meraCapsulePillTop(disc, NORMAL_CAPSULE_SCALE)
        assertEquals(disc * NORMAL_CAPSULE_SCALE - PILL_OVERLAP, previous)
        for (scale in listOf(1.25f, 1.5f, 1.75f, WORKING_CAPSULE_SCALE)) {
            val top = meraCapsulePillTop(disc, scale)
            assertTrue(top > previous)
            assertTrue(top + PILL_AREA_HEIGHT <= meraCapsuleHeight(disc, false, scale))
            previous = top
        }
        assertEquals(152.dp, previous)
    }

    @Test fun `hidden avatar leaves only the same inset and pill in either state`() {
        for (working in listOf(false, true)) {
            for (scale in listOf(NORMAL_CAPSULE_SCALE, 1.5f, WORKING_CAPSULE_SCALE)) {
                assertEquals(10.dp + PILL_AREA_HEIGHT, meraCapsuleHeight(null, working, scale))
            }
        }
    }
}
