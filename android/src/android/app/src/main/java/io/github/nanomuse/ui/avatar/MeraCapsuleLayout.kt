package io.github.nanomuse.ui.avatar

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.nanomuse.ui.home.PILL_AREA_HEIGHT
import io.github.nanomuse.ui.home.PILL_OVERLAP

internal const val NORMAL_CAPSULE_SCALE = 1.13f
internal const val WORKING_CAPSULE_SCALE = 2f

/** The name pill overlaps the chin at rest and sits below the face at working scale. */
internal fun meraCapsulePillTop(discSize: Dp?, scale: Float): Dp {
    if (discSize == null) return 10.dp
    val overlap = PILL_OVERLAP *
        ((WORKING_CAPSULE_SCALE - scale) / (WORKING_CAPSULE_SCALE - NORMAL_CAPSULE_SCALE))
            .coerceIn(0f, 1f)
    return discSize * scale - overlap
}

internal fun meraCapsuleReservedPillTop(discSize: Dp?, working: Boolean, scale: Float): Dp =
    meraCapsulePillTop(
        discSize,
        if (working || scale > NORMAL_CAPSULE_SCALE) WORKING_CAPSULE_SCALE else NORMAL_CAPSULE_SCALE,
    )

/** Minimum height shared by the capsule and the top bar. Release the work space only at rest. */
internal fun meraCapsuleHeight(discSize: Dp?, working: Boolean, scale: Float): Dp =
    meraCapsuleReservedPillTop(discSize, working, scale) + PILL_AREA_HEIGHT
