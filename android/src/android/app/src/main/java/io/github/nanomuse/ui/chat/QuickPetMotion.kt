package io.github.nanomuse.ui.chat

internal const val QUICK_PET_OPEN_MS = 320
internal const val QUICK_PET_CLOSE_MS = 240

// Matches the native pet camera's width to height, including room for a stretched paw.
private const val QUICK_PET_ASPECT_RATIO = 1.07f
private const val QUICK_PET_STAGE_HEIGHT_FRACTION = 0.70f
private const val QUICK_PET_PORTRAIT_WIDTH_FRACTION = 0.96f
private const val QUICK_PET_LANDSCAPE_WIDTH_FRACTION = 0.84f

/** Pixel bounds relative to the overlay's viewport. */
internal data class QuickPetBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    /** The same progress describes the same bounds in either direction. */
    fun interpolateTo(target: QuickPetBounds, fraction: Float): QuickPetBounds {
        if (fraction.isNaN() || fraction <= 0f) return this
        if (fraction >= 1f) return target
        return QuickPetBounds(
            left = left + (target.left - left) * fraction,
            top = top + (target.top - top) * fraction,
            width = width + (target.width - width) * fraction,
            height = height + (target.height - height) * fraction,
        )
    }
}

internal fun quickPetTarget(
    viewportWidth: Float,
    viewportHeight: Float,
    sceneAspectRatio: Float = QUICK_PET_ASPECT_RATIO,
): QuickPetBounds {
    if (!viewportWidth.isFinite() || viewportWidth <= 0f ||
        !viewportHeight.isFinite() || viewportHeight <= 0f ||
        !sceneAspectRatio.isFinite() || sceneAspectRatio <= 0f
    ) {
        return QuickPetBounds(0f, 0f, 0f, 0f)
    }

    // Portrait can use nearly the full width: the height cap leaves dismiss space above and below.
    val widthFraction = if (viewportWidth < viewportHeight) {
        QUICK_PET_PORTRAIT_WIDTH_FRACTION
    } else {
        QUICK_PET_LANDSCAPE_WIDTH_FRACTION
    }
    val height = minOf(
        viewportHeight * QUICK_PET_STAGE_HEIGHT_FRACTION,
        viewportWidth * widthFraction / sceneAspectRatio,
    )
    val width = height * sceneAspectRatio
    return QuickPetBounds(
        left = (viewportWidth - width) / 2f,
        top = (viewportHeight - height) / 2f,
        width = width,
        height = height,
    )
}
