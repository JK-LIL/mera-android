package io.github.nanomuse.ui.avatar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.webkit.WebView
import kotlin.math.max
import kotlin.math.roundToInt

/** Longest side of the in-memory, transparent sample. The bitmap stays a few dozen KiB. */
internal const val MERA_CARE_FRAME_SAMPLE_MAX_EDGE = 96

/** One transparent software draw of the local care WebView. Never persisted or logged. */
internal data class MeraCareFrameSample(val width: Int, val height: Int, val argb: IntArray)

/**
 * Draws [view] into a small transparent ARGB bitmap and returns its pixels. The caller must be
 * on the main thread and should require a laid-out, attached view first. A failed draw/yield is
 * null, which the caller treats as a retryable blank sample rather than as proof of a character.
 */
internal fun sampleMeraCareSceneFrame(view: WebView): MeraCareFrameSample? {
    val width = view.width
    val height = view.height
    if (width <= 0 || height <= 0 || !view.isAttachedToWindow) return null
    val scale = minOf(1f, MERA_CARE_FRAME_SAMPLE_MAX_EDGE.toFloat() / max(width, height))
    val sampleWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val sampleHeight = (height * scale).roundToInt().coerceAtLeast(1)
    val bitmap = runCatching {
        Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888)
    }.getOrNull() ?: return null
    return try {
        val canvas = Canvas(bitmap)
        canvas.save()
        canvas.scale(sampleWidth / width.toFloat(), sampleHeight / height.toFloat())
        view.draw(canvas)
        canvas.restore()
        val pixels = IntArray(sampleWidth * sampleHeight)
        bitmap.getPixels(pixels, 0, sampleWidth, 0, 0, sampleWidth, sampleHeight)
        MeraCareFrameSample(sampleWidth, sampleHeight, pixels)
    } catch (_: RuntimeException) {
        null
    } finally {
        bitmap.recycle()
    }
}
