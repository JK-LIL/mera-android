package io.github.nanomuse.ui.chat

internal const val QUICK_PET_OPEN_MS = 320
internal const val QUICK_PET_CLOSE_MS = 240

// Only the short portion nearest the chat avatar uses the old portrait.
private const val QUICK_PET_HANDOFF_END = 0.16f

internal fun quickPetHandoffMix(progress: Float): Float {
    val step = if (progress.isNaN()) 0f else (progress / QUICK_PET_HANDOFF_END).coerceIn(0f, 1f)
    return step * step * (3f - 2f * step)
}

internal fun quickPetUsesNativeFrame(
    frameReady: Boolean,
    failed: Boolean,
    closing: Boolean,
    hadNativeAtClose: Boolean,
): Boolean = frameReady && !failed && (!closing || hadNativeAtClose)

/** Start the final camera at the avatar's eye line and eye distance, not its outer disc. */
internal fun quickPetSceneBounds(
    anchor: QuickPetBounds,
    target: QuickPetBounds,
    progress: Float,
    avatarEyes: QuickPetBounds,
    stageEyes: QuickPetBounds,
): QuickPetBounds {
    if (stageEyes.width <= 0f || avatarEyes.width <= 0f) return anchor.interpolateTo(target, progress)
    val scale = avatarEyes.width / stageEyes.width
    val start = QuickPetBounds(
        left = anchor.left + avatarEyes.centerX - stageEyes.centerX * scale,
        top = anchor.top + avatarEyes.centerY - stageEyes.centerY * scale,
        width = target.width * scale,
        height = target.height * scale,
    )
    return start.interpolateTo(target, progress)
}

/** A cup in local pixels, described by its square texture centre and clockwise angle. */
internal data class QuickPetCupPose(val x: Float, val y: Float, val size: Float, val angle: Float = 0f) {
    fun transform(offsetX: Float, offsetY: Float, scale: Float): QuickPetCupPose =
        QuickPetCupPose(offsetX + x * scale, offsetY + y * scale, size * scale, angle)

    fun interpolateTo(target: QuickPetCupPose, fraction: Float): QuickPetCupPose = QuickPetCupPose(
        x + (target.x - x) * fraction,
        y + (target.y - y) * fraction,
        size + (target.size - size) * fraction,
        angle + (target.angle - angle) * fraction,
    )
}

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
    val centerX: Float get() = left + width / 2f
    val centerY: Float get() = top + height / 2f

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
