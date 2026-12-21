package io.github.nanomuse.ui.avatar

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraCareWorkMotionTest {
    @Test fun `only the working Android 16 drink header uses native motion`() {
        for (sdk in 26..37) for (state in MeraAvatarVisualState.entries) {
            assertEquals(sdk == 36 && state == MeraAvatarVisualState.WORKING, meraCareNativeWork(sdk, state))
        }
    }

    @Test fun `narrow and wide scenes interpolate both time and available space without wrapping`() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            repeat(3) { width -> repeat(139) { frame -> repeat(12) { property ->
                out.writeFloat((width * 200 + frame + property).toFloat())
            } } }
        }
        val motion = MeraCareWorkMotion(bytes.toByteArray().inputStream())
        val pose = FloatArray(12)
        for ((time, ratio, expected) in listOf(
            Triple(-500L, 0.8f, 0f), Triple(50L, 1.09f, 101.5f),
            Triple(2000L, 1.18f, 260f), Triple(3000L, 1.34f, 390f),
            Triple(4600L, 1.5f, 538f), Triple(9000L, 2f, 538f),
        )) {
            motion.sample(time, ratio, pose)
            for (i in pose.indices) assertEquals(expected + i, pose[i], 0.001f)
        }
        assertFalse(meraCareSipBubbleAt(-500))
        assertTrue(meraCareSipBubbleAt(2500))
    }
}
