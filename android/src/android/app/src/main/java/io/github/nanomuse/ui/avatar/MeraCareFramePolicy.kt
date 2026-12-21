package io.github.nanomuse.ui.avatar

/**
 * How many small in-memory samples the Android 16 care scene may take before it stops trying
 * to reveal the WebView and keeps the native static fallback. The samples are cheap and only
 * run once per page.
 */
internal const val MERA_CARE_FRAME_MAX_ATTEMPTS = 4

internal const val MERA_CARE_FRAME_LOG_TAG = "MeraCareFrame"

/** ARGB pixels below this alpha are treated as transparent page background. */
internal const val MERA_CARE_FRAME_MIN_ALPHA = 32

/** The upper-middle character window, relative to the square scene height. */
internal const val MERA_CARE_FRAME_CENTRAL_HALF_WIDTH_RATIO = 0.30f
internal const val MERA_CARE_FRAME_CENTRAL_BOTTOM_RATIO = 0.40f

/** Minimum opaque part of the character window that a visible character must cover. */
internal const val MERA_CARE_FRAME_MIN_COVERAGE = 0.08f

/** Minimum distinct quantized RGB colors and maximum share of one color in that window. */
internal const val MERA_CARE_FRAME_MIN_COLORS = 3
internal const val MERA_CARE_FRAME_MAX_DOMINANT_SHARE = 0.90f

/** What an in-memory WebView sample shows in the character's central window. */
internal enum class MeraCareFrameVerdict {
    /** No visible pixels at all. */
    EMPTY,

    /** Visible pixels, but the character window is effectively one flat color. */
    FLAT,

    /** Visible pixels, but none/sufficiently few in the character window (e.g. only the cup). */
    CUP_ONLY,

    /** A visible, multi-color character occupies the central window. */
    CHARACTER,
}

/** What the host should do with the care scene after one sample. */
internal enum class MeraCareFrameAction {
    REVEAL,
    RETRY,
    FALLBACK,
}

/**
 * Classifies a sample of the care WebView. [argb] is row-major, [width] by [height]; the scene
 * square is the full height, centred horizontally. This is deliberately Android-free so the
 * shape judgment can be tested as plain pixels.
 *
 * The character window is the upper-middle part of the square (x = centre +/- 0.30 H,
 * y = 0..0.40 H), where the resting cup does not draw. Empty and flat frames fail; a frame with
 * visible pixels only outside this window is [MeraCareFrameVerdict.CUP_ONLY]. A character needs
 * at least 8% opaque coverage in the window, at least 3 distinct 5-bit RGB colors, and no single
 * quantized color above 90% of the window's opaque pixels.
 */
internal fun meraCareFrameVerdict(argb: IntArray, width: Int, height: Int): MeraCareFrameVerdict {
    if (width <= 0 || height <= 0 || argb.size < width * height) {
        return MeraCareFrameVerdict.EMPTY
    }
    val left = (width / 2f - height * MERA_CARE_FRAME_CENTRAL_HALF_WIDTH_RATIO)
        .toInt().coerceAtLeast(0)
    val right = (width / 2f + height * MERA_CARE_FRAME_CENTRAL_HALF_WIDTH_RATIO)
        .toInt().coerceAtMost(width)
    val bottom = (height * MERA_CARE_FRAME_CENTRAL_BOTTOM_RATIO)
        .toInt().coerceIn(0, height)
    var anyVisible = false
    var centralVisible = 0
    val colors = HashMap<Int, Int>()
    for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
            val pixel = argb[row + x]
            if ((pixel ushr 24) < MERA_CARE_FRAME_MIN_ALPHA) continue
            anyVisible = true
            if (y >= bottom || x < left || x >= right) continue
            centralVisible += 1
            val red = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val blue = pixel and 0xFF
            val key = ((red ushr 3) shl 10) or ((green ushr 3) shl 5) or (blue ushr 3)
            colors[key] = (colors[key] ?: 0) + 1
        }
    }
    if (!anyVisible) return MeraCareFrameVerdict.EMPTY
    val area = (right - left).coerceAtLeast(0) * bottom
    if (area <= 0 || centralVisible < area * MERA_CARE_FRAME_MIN_COVERAGE) {
        return MeraCareFrameVerdict.CUP_ONLY
    }
    val dominant = colors.values.maxOrNull() ?: 0
    if (colors.size < MERA_CARE_FRAME_MIN_COLORS ||
        dominant > centralVisible * MERA_CARE_FRAME_MAX_DOMINANT_SHARE
    ) {
        return MeraCareFrameVerdict.FLAT
    }
    return MeraCareFrameVerdict.CHARACTER
}

/** The small, boolean form used by the reveal gate. */
internal fun meraCareFrameHasCharacter(argb: IntArray, width: Int, height: Int): Boolean =
    meraCareFrameVerdict(argb, width, height) == MeraCareFrameVerdict.CHARACTER

/** Only Android 16's local care WebView keeps the frame check before its first reveal. */
internal fun meraCareFrameVerificationRequired(sdkInt: Int): Boolean = sdkInt == 36

/**
 * Decides after one sample: any SDK other than Android 16 keeps the original immediate reveal;
 * on Android 16 only a character is revealed, other samples retry while attempts remain, and
 * the last failed sample falls back instead of leaving the placeholder up forever.
 *
 * [attemptsUsed] is 1-based and counts completed samples, not scheduled callbacks.
 */
internal fun meraCareFrameNextAction(
    sdkInt: Int,
    verdict: MeraCareFrameVerdict,
    attemptsUsed: Int,
): MeraCareFrameAction = when {
    !meraCareFrameVerificationRequired(sdkInt) -> MeraCareFrameAction.REVEAL
    verdict == MeraCareFrameVerdict.CHARACTER -> MeraCareFrameAction.REVEAL
    attemptsUsed < MERA_CARE_FRAME_MAX_ATTEMPTS -> MeraCareFrameAction.RETRY
    else -> MeraCareFrameAction.FALLBACK
}
