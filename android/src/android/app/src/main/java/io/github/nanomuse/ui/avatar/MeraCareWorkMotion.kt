package io.github.nanomuse.ui.avatar

import java.io.DataInputStream
import java.io.InputStream

/** A working scene never depends on a successful WebView probe on Android 16. */
internal fun meraCareNativeWork(sdk: Int, state: MeraAvatarVisualState): Boolean =
    sdk == 36 && state == MeraAvatarVisualState.WORKING

/**
 * The source is the same 4.6 s motion used by the SVG scene. Each 30 Hz sample holds
 * x, y and rotation for the laptop, cup, left and right paw. Positions are relative to
 * the central square, so changing the capsule's render scale never resets a gesture.
 */
internal class MeraCareWorkMotion(input: InputStream) {
    private val samples = DataInputStream(input).use { stream ->
        FloatArray(3 * FRAMES * STRIDE) { stream.readFloat() }.also { require(stream.read() == -1) }
    }

    fun sample(sipMs: Long, widthRatio: Float, pose: FloatArray) {
        val frame = sipMs.coerceIn(0L, MERA_CARE_SIP_TOTAL_MS) * 0.03f
        val first = frame.toInt().coerceAtMost(FRAMES - 2)
        val fraction = frame - first
        val narrow = widthRatio <= 1.18f
        val blend = if (narrow) (widthRatio - 1f) / 0.18f else (widthRatio - 1.18f) / 0.32f
        val amount = blend.coerceIn(0f, 1f)
        val base = ((if (narrow) 0 else FRAMES) + first) * STRIDE
        for (i in 0 until STRIDE) {
            val a = base + i
            val b = a + FRAMES * STRIDE
            val left = samples[a] + (samples[a + STRIDE] - samples[a]) * fraction
            val right = samples[b] + (samples[b + STRIDE] - samples[b]) * fraction
            pose[i] = left + (right - left) * amount
        }
    }

    companion object {
        const val STRIDE = 12
        private const val FRAMES = 139
    }
}
