package io.github.nanomuse.ui.avatar

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.artRes
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The care drink that rests outside the avatar on a header.
 *
 * When the unified avatar scene can run, its script owns both the resting cup and the working
 * sip, so it draws the only cup and uses the original drawing paws. This file is only the
 * static Compose fallback: before the script or cup data is ready, and when the scene cannot be
 * installed at all, the old round avatar is paired with this resting cup. No paws are drawn
 * here, so the fallback can never add a second pair.
 *
 * The geometry helpers below remain the single definition of the fallback's rest rectangle.
 * They use the scene's lower-right cup-centre offset, (+0.38 D, +0.34 D), so the Compose cup
 * and the script's resting cup sit in the same place on the rare hand-off between them.
 */

internal const val MERA_SIP_FIRST_MIN_MS = 5_000L
internal const val MERA_SIP_FIRST_MAX_MS = 12_000L
internal const val MERA_SIP_NEXT_MIN_MS = 40_000L
internal const val MERA_SIP_NEXT_MAX_MS = 90_000L

/** Whether a header may start or continue the working sip. Checked on every read. */
internal fun meraSipEnabled(
    todayDrink: Drink?,
    working: Boolean,
    avatarVisible: Boolean,
    lifecycleResumed: Boolean,
    hasDisc: Boolean,
): Boolean = todayDrink != null && working && avatarVisible && lifecycleResumed && hasDisc

/** Inclusive random wait before the first and every later sip in one continuous work period. */
internal fun meraSipWaitRange(first: Boolean): LongRange =
    if (first) MERA_SIP_FIRST_MIN_MS..MERA_SIP_FIRST_MAX_MS
    else MERA_SIP_NEXT_MIN_MS..MERA_SIP_NEXT_MAX_MS

/**
 * One work period's wait rhythm. The first read is a fresh 5-12 s wait; once a sip has started,
 * every later read is 40-90 s. A new work period, a hidden header or a paused app throws the
 * remembered rhythm away with the scheduler, so the next visible work period starts fresh.
 */
internal class MeraSipRhythm(private val random: Random = Random.Default) {
    private var firstWait = true

    fun nextDelay(): Long {
        val range = meraSipWaitRange(firstWait)
        return random.nextLong(range.first, range.last + 1L)
    }

    fun onSipStarted() {
        firstWait = false
    }
}

// Art geometry shared with the JS scene: the drink PNG is a 256 square with these outer alpha
// bounds, drawn at 0.44 D so the original paws can reach it without leaving the slot. Its centre
// sits at (+0.38 D, +0.34 D) from the circle centre and the title slot clamps the artwork inside.
// The Compose fallback draws no paws; it only matches the scene's resting cup.
internal const val MERA_CUP_SIZE_RATIO = 0.44f
internal const val MERA_CUP_VISUAL_LEFT = 0.199f
internal const val MERA_CUP_VISUAL_RIGHT = 0.868f
internal const val MERA_CUP_VISUAL_TOP = 0.078f
internal const val MERA_CUP_VISUAL_BOTTOM = 0.883f
internal const val MERA_CUP_CENTER_OFFSET_X = 0.38f
internal const val MERA_CUP_CENTER_OFFSET_Y = 0.34f

internal data class MeraCupFrame(
    val diameter: Float,
    val cupScale: Float,
    val cupSize: Float,
    val restX: Float,
    val restY: Float,
)

internal fun meraCupScale(slotWidth: Float, diameter: Float): Float {
    if (diameter <= 0f) return 0.82f
    val sideRoom = ((slotWidth - diameter) / 2f).coerceAtLeast(0f) / diameter
    val room = sideRoom.coerceIn(0.09f, 0.30f)
    return 0.82f + 0.18f * ((room - 0.09f) / 0.21f)
}

/**
 * The static rest rectangle for a title slot. The cup's centre is placed at the scene's
 * lower-right offset and its artwork is clamped to stay inside the slot. This is the single
 * geometry definition used by the fallback draw code and its tests.
 */
internal fun meraCupFrame(slotWidth: Float, slotHeight: Float, pad: Float): MeraCupFrame {
    val diameter = slotHeight.coerceAtLeast(0f)
    val scale = meraCupScale(slotWidth, diameter)
    val cupSize = MERA_CUP_SIZE_RATIO * diameter * scale
    val centerX = slotWidth / 2f
    val centerY = slotHeight / 2f
    val contentCenterX = (MERA_CUP_VISUAL_LEFT + MERA_CUP_VISUAL_RIGHT) / 2f
    val contentCenterY = (MERA_CUP_VISUAL_TOP + MERA_CUP_VISUAL_BOTTOM) / 2f
    val targetX = centerX + MERA_CUP_CENTER_OFFSET_X * diameter - contentCenterX * cupSize
    val targetY = centerY + MERA_CUP_CENTER_OFFSET_Y * diameter - contentCenterY * cupSize
    val minX = pad
    val maxX = slotWidth - pad - MERA_CUP_VISUAL_RIGHT * cupSize
    val minY = pad - MERA_CUP_VISUAL_TOP * cupSize
    val maxY = slotHeight - pad - MERA_CUP_VISUAL_BOTTOM * cupSize
    return MeraCupFrame(
        diameter = diameter,
        cupScale = scale,
        cupSize = cupSize,
        restX = fit(targetX, minX, maxX),
        restY = fit(targetY, minY, maxY),
    )
}

private fun fit(target: Float, min: Float, max: Float): Float =
    if (min <= max) target.coerceIn(min, max) else (min + max) / 2f

/**
 * Draws only the resting care cup over the fallback avatar. The unified scene draws the cup and
 * every working motion while it is available; this composable has no pointer input and draws no
 * paws, so it can never intercept the header tap target or add a second pair of hands.
 */
@Composable
internal fun BoxScope.MeraCareCup(drink: Drink) {
    val cup = ImageBitmap.imageResource(drink.artRes)
    Spacer(
        Modifier
            .matchParentSize()
            .clipToBounds()
            .drawBehind {
                if (size.width <= 0f || size.height <= 0f) return@drawBehind
                // Match the JS scene's 1-3 CSS px edge padding, expressed in local pixels.
                val pad = (size.height * 0.01f).coerceIn(1.dp.toPx(), 3.dp.toPx())
                val frame = meraCupFrame(size.width, size.height, pad)
                if (frame.cupSize <= 0f) return@drawBehind
                val cupPixels = frame.cupSize.roundToInt().coerceAtLeast(1)
                withTransform({ translate(frame.restX, frame.restY) }) {
                    drawImage(
                        image = cup,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(cupPixels, cupPixels),
                    )
                }
            },
    )
}
