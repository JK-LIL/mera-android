package io.github.nanomuse.ui.avatar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.artRes
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The drink her care state has put on the header: a small cup resting outside the lower-right
 * of the avatar, and, while she works, a random little sip.
 *
 * Only [MeraCapsule]'s visible, resumed header starts the schedule. A drink is not consumed and
 * the schedule never runs while she is idle, hidden or in the background: nothing here owns an
 * idle ticker, and the cup itself is one static bitmap draw until [MeraSipState.enabled] turns
 * true. The cup and both paws are drawn at the slot's draw scale, so the same pose works at
 * every avatar size, on the home tabs, the chat header, a deep-link chat and the split chat.
 */

internal const val MERA_SIP_FIRST_MIN_MS = 5_000L
internal const val MERA_SIP_FIRST_MAX_MS = 12_000L
internal const val MERA_SIP_NEXT_MIN_MS = 40_000L
internal const val MERA_SIP_NEXT_MAX_MS = 90_000L

internal const val MERA_SIP_GRIP_MS = 180
internal const val MERA_SIP_RAISE_MS = 600
internal const val MERA_SIP_HOLD_MS = 1_200
internal const val MERA_SIP_RETURN_MS = 560
internal const val MERA_SIP_RELEASE_MS = 180
internal const val MERA_SIP_TOTAL_MS =
    MERA_SIP_GRIP_MS + MERA_SIP_RAISE_MS + MERA_SIP_HOLD_MS + MERA_SIP_RETURN_MS + MERA_SIP_RELEASE_MS

/** Time from the start of the raise to the bubble, which stays through the hold. */
internal const val MERA_SIP_BUBBLE_IN_MS = MERA_SIP_GRIP_MS + MERA_SIP_RAISE_MS - 80
internal const val MERA_SIP_BUBBLE_OUT_MS = MERA_SIP_GRIP_MS + MERA_SIP_RAISE_MS + MERA_SIP_HOLD_MS + 140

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
 * remembered rhythm away with the composition, so the next visible work period starts fresh.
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

@Stable
internal class MeraSipState internal constructor(
    internal val enabled: Boolean,
    private val progress: Animatable<Float, AnimationVector1D>,
    private val bubble: State<Boolean>,
) {
    /** Read in draw scope while animating, so no sip frame recomposes this header. */
    internal val liftProgress: Float get() = progress.value

    /** Read in composition; toggles twice per sip and never while idle. */
    internal val bubbleVisible: Boolean get() = bubble.value
}

/**
 * Owns the sip's frame clock and bubble flag. All of the state is keyed by [enabled] and
 * [drink], so stopping work, hiding the avatar, leaving the foreground or losing the day's
 * drink discards a waiting timer or an in-flight sip and puts the cup straight back at rest.
 * The loop itself only waits; it never polls or asks for frames between sips.
 */
@Composable
internal fun rememberMeraSipState(
    enabled: Boolean,
    drink: Drink?,
    random: Random = Random.Default,
): MeraSipState {
    val progress = remember(enabled, drink) { Animatable(0f) }
    val bubble = remember(enabled, drink) { mutableStateOf(false) }
    val rhythm = remember(enabled, drink) { MeraSipRhythm(random) }
    LaunchedEffect(enabled, drink) {
        if (!enabled || drink == null) return@LaunchedEffect
        while (true) {
            delay(rhythm.nextDelay())
            rhythm.onSipStarted()
            progress.snapTo(0f)
            bubble.value = false
            coroutineScope {
                val bubbleJob = launch {
                    delay(MERA_SIP_BUBBLE_IN_MS.toLong())
                    bubble.value = true
                    delay((MERA_SIP_BUBBLE_OUT_MS - MERA_SIP_BUBBLE_IN_MS).toLong())
                    bubble.value = false
                }
                try {
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(MERA_SIP_TOTAL_MS, easing = LinearEasing),
                    )
                } finally {
                    bubbleJob.cancel()
                    bubble.value = false
                }
            }
        }
    }
    return remember(enabled, drink) { MeraSipState(enabled, progress, bubble) }
}

// Art geometry. The cup is a 256 square with its straw at (128, 24) and the paw grip at
// (78, 149)/(178, 149); the paw sheet is 128x96 with its contact at (98, 49) and mirrors to
// (30, 49). Fractions below are in that sheet space.
internal const val MERA_CUP_SIZE_RATIO = 0.5f
internal const val MERA_CUP_STRAW_X = 128f / 256f
internal const val MERA_CUP_STRAW_Y = 24f / 256f
internal const val MERA_CUP_VISUAL_LEFT = 51f / 256f
internal const val MERA_CUP_VISUAL_RIGHT = 221f / 256f
internal const val MERA_CUP_VISUAL_TOP = 20f / 256f
internal const val MERA_CUP_VISUAL_BOTTOM = 225f / 256f
internal const val MERA_PAW_WIDTH_PER_CUP = 0.38f
internal const val MERA_PAW_HEIGHT_PER_CUP = MERA_PAW_WIDTH_PER_CUP * 96f / 128f
internal const val MERA_PAW_CONTACT_X = 98f / 128f
internal const val MERA_PAW_CONTACT_Y = 49f / 96f
internal const val MERA_CUP_GRIP_LEFT_X = 78f / 256f
internal const val MERA_CUP_GRIP_RIGHT_X = 178f / 256f
internal const val MERA_CUP_GRIP_Y = 149f / 256f
internal const val MERA_PAW_VISUAL_LEFT_PER_CUP = MERA_CUP_GRIP_LEFT_X - MERA_PAW_CONTACT_X * MERA_PAW_WIDTH_PER_CUP
// A mirrored right paw extends to the right of its contact by the contact's own offset:
// (gripRight + contactX * pawWidth), not the 1 - contactX distance of the unmirrored sprite.
internal const val MERA_PAW_VISUAL_RIGHT_PER_CUP =
    MERA_CUP_GRIP_RIGHT_X + MERA_PAW_CONTACT_X * MERA_PAW_WIDTH_PER_CUP

/** Mouth centre in the avatar's circular area, measured from the circle's top-left. */
internal const val MERA_MOUTH_X = 0.42f
internal const val MERA_MOUTH_Y = 0.58f

// The resting cup is anchored outside the lower-right of the circle by these fractions of the
// disc diameter; the title slot clamps them on narrow layouts.
private const val MERA_CUP_REST_X = 0.493f
private const val MERA_CUP_REST_Y = 0.336f

internal data class MeraCupFrame(
    val diameter: Float,
    val cupScale: Float,
    val cupSize: Float,
    val restX: Float,
    val restY: Float,
    val restStrawX: Float,
    val restStrawY: Float,
    val mouthX: Float,
    val mouthY: Float,
    /** How far the cup slides in as the paws close on it; keeps the right paw inside the slot. */
    val pawPull: Float,
)

internal fun meraCupScale(slotWidth: Float, diameter: Float): Float {
    if (diameter <= 0f) return 0.82f
    val sideRoom = ((slotWidth - diameter) / 2f).coerceAtLeast(0f) / diameter
    val room = sideRoom.coerceIn(0.09f, 0.30f)
    return 0.82f + 0.18f * ((room - 0.09f) / 0.21f)
}

/**
 * The static rest rectangle and the mouth target for a title slot. The cup is anchored at the
 * lower-right arc and clamped so its artwork (and, when they appear, both paws) stays inside
 * the slot. This is the single geometry definition used by the draw code and its unit tests.
 */
internal fun meraCupFrame(slotWidth: Float, slotHeight: Float, pad: Float): MeraCupFrame {
    val diameter = slotHeight.coerceAtLeast(0f)
    val scale = meraCupScale(slotWidth, diameter)
    val cupSize = MERA_CUP_SIZE_RATIO * diameter * scale
    val centerX = slotWidth / 2f
    val centerY = slotHeight / 2f
    val contentCenterX = (MERA_CUP_VISUAL_LEFT + MERA_CUP_VISUAL_RIGHT) / 2f
    val contentCenterY = (MERA_CUP_VISUAL_TOP + MERA_CUP_VISUAL_BOTTOM) / 2f
    val targetX = centerX + MERA_CUP_REST_X * diameter - contentCenterX * cupSize
    val targetY = centerY + MERA_CUP_REST_Y * diameter - contentCenterY * cupSize
    // The right paw reaches past the cup artwork as it closes. The cup slides in by exactly
    // that overhang when the paws appear, so both the cup and both paws stay inside the title
    // slot without giving up the cup's resting position at the lower-right arc.
    val pawPull = (MERA_PAW_VISUAL_RIGHT_PER_CUP - MERA_CUP_VISUAL_RIGHT) * cupSize
    val minX = pad + pawPull
    val maxX = slotWidth - pad - MERA_CUP_VISUAL_RIGHT * cupSize
    val minY = pad - MERA_CUP_VISUAL_TOP * cupSize
    val maxY = slotHeight - pad - MERA_CUP_VISUAL_BOTTOM * cupSize
    val restX = fit(targetX, minX, maxX)
    val restY = fit(targetY, minY, maxY)
    return MeraCupFrame(
        diameter = diameter,
        cupScale = scale,
        cupSize = cupSize,
        restX = restX,
        restY = restY,
        restStrawX = restX + MERA_CUP_STRAW_X * cupSize,
        restStrawY = restY + MERA_CUP_STRAW_Y * cupSize,
        mouthX = centerX + (MERA_MOUTH_X - 0.5f) * diameter,
        mouthY = centerY + (MERA_MOUTH_Y - 0.5f) * diameter,
        pawPull = pawPull,
    )
}

private fun fit(target: Float, min: Float, max: Float): Float =
    if (min <= max) target.coerceIn(min, max) else (min + max) / 2f

internal data class MeraSipPoint(val x: Float, val y: Float)

internal data class MeraSipPose(
    val lift: Float,
    val angleDegrees: Float,
    val pawAlpha: Float,
    val pawScale: Float,
)

private const val MERA_SIP_ANGLE_DEGREES = -6f
private const val MERA_SIP_TILT_DEGREES = 2.4f

/**
 * One 2.72 s sip: paws close (180 ms), lift to the mouth (600 ms), hold with a small tilt
 * (1200 ms), return (560 ms) and release (180 ms). The hold's single sine is a quiet sip, not
 * a loop; at 0 and 1 the pose is the untouched rest pose. [progress] is only read in draw
 * scope by the header.
 */
internal fun meraSipPose(progress: Float): MeraSipPose {
    val ms = progress.coerceIn(0f, 1f) * MERA_SIP_TOTAL_MS
    val gripEnd = MERA_SIP_GRIP_MS.toFloat()
    val raiseEnd = (MERA_SIP_GRIP_MS + MERA_SIP_RAISE_MS).toFloat()
    val holdEnd = (MERA_SIP_GRIP_MS + MERA_SIP_RAISE_MS + MERA_SIP_HOLD_MS).toFloat()
    val returnEnd = holdEnd + MERA_SIP_RETURN_MS
    val lift = when {
        ms <= gripEnd -> 0f
        ms < raiseEnd -> ease((ms - gripEnd) / MERA_SIP_RAISE_MS)
        ms <= holdEnd -> 1f
        ms < returnEnd -> 1f - ease((ms - holdEnd) / MERA_SIP_RETURN_MS)
        else -> 0f
    }
    val angle = when {
        ms <= gripEnd -> 0f
        ms < raiseEnd -> MERA_SIP_ANGLE_DEGREES * ease((ms - gripEnd) / MERA_SIP_RAISE_MS)
        ms <= holdEnd -> {
            val phase = (ms - raiseEnd) / MERA_SIP_HOLD_MS
            MERA_SIP_ANGLE_DEGREES - MERA_SIP_TILT_DEGREES * sin(PI.toFloat() * phase)
        }
        ms < returnEnd -> MERA_SIP_ANGLE_DEGREES * (1f - ease((ms - holdEnd) / MERA_SIP_RETURN_MS))
        else -> 0f
    }
    val pawAlpha = when {
        ms < gripEnd -> ease(ms / MERA_SIP_GRIP_MS)
        ms <= returnEnd -> 1f
        else -> 1f - ease(((ms - returnEnd) / MERA_SIP_RELEASE_MS).coerceIn(0f, 1f))
    }
    return MeraSipPose(
        lift = lift,
        angleDegrees = angle,
        pawAlpha = pawAlpha,
        pawScale = 0.86f + 0.14f * pawAlpha,
    )
}

private fun ease(value: Float): Float {
    val x = value.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/** The straw's arc from its resting point to the mouth. Same path out and back. */
internal fun meraSipStraw(
    restX: Float,
    restY: Float,
    mouthX: Float,
    mouthY: Float,
    diameter: Float,
    lift: Float,
): MeraSipPoint {
    val t = lift.coerceIn(0f, 1f)
    val u = 1f - t
    val c1x = restX
    val c1y = restY - 0.34f * diameter
    val c2x = mouthX + 0.20f * diameter
    val c2y = mouthY + 0.24f * diameter
    val uu = u * u
    val tt = t * t
    return MeraSipPoint(
        x = uu * u * restX + 3f * uu * t * c1x + 3f * u * tt * c2x + tt * t * mouthX,
        y = uu * u * restY + 3f * uu * t * c1y + 3f * u * tt * c2y + tt * t * mouthY,
    )
}

/**
 * Draws the cup and the paw pair over the avatar. While idle [MeraSipState.enabled] is false
 * and this is a single, static cup draw; no pointer input is attached, so the avatar tap and
 * header buttons keep their own hit targets.
 */
@Composable
internal fun BoxScope.MeraCareCup(
    drink: Drink,
    sip: MeraSipState,
) {
    val cup = ImageBitmap.imageResource(drink.artRes)
    val paw = ImageBitmap.imageResource(R.drawable.mera_care_paw)
    Spacer(
        Modifier
            .matchParentSize()
            .clipToBounds()
            .drawBehind {
                if (size.width <= 0f || size.height <= 0f) return@drawBehind
                val frame = meraCupFrame(size.width, size.height, 2.dp.toPx())
                if (frame.cupSize <= 0f) return@drawBehind
                val pose = meraSipPose(if (sip.enabled) sip.liftProgress else 0f)
                val restStrawX = frame.restStrawX - pose.pawAlpha * frame.pawPull
                val straw = meraSipStraw(
                    restX = restStrawX,
                    restY = frame.restStrawY,
                    mouthX = frame.mouthX,
                    mouthY = frame.mouthY,
                    diameter = frame.diameter,
                    lift = pose.lift,
                )
                val cupSize = frame.cupSize
                val strawLocalX = cupSize * MERA_CUP_STRAW_X
                val strawLocalY = cupSize * MERA_CUP_STRAW_Y
                withTransform({
                    translate(straw.x, straw.y)
                    rotate(pose.angleDegrees, pivot = Offset.Zero)
                    translate(-strawLocalX, -strawLocalY)
                }) {
                    val cupPixels = cupSize.roundToInt().coerceAtLeast(1)
                    drawImage(cup, dstSize = IntSize(cupPixels, cupPixels))
                    if (pose.pawAlpha > 0f) drawGripPaws(paw, cupSize, pose)
                }
            },
    )
}

private fun DrawScope.drawGripPaws(paw: ImageBitmap, cupSize: Float, pose: MeraSipPose) {
    val pawWidth = MERA_PAW_WIDTH_PER_CUP * cupSize
    val pawHeight = MERA_PAW_HEIGHT_PER_CUP * cupSize
    val pawPixels = IntSize(pawWidth.roundToInt().coerceAtLeast(1), pawHeight.roundToInt().coerceAtLeast(1))
    drawGripPaw(
        paw = paw,
        pawSize = pawPixels,
        pawWidth = pawWidth,
        pawHeight = pawHeight,
        gripX = MERA_CUP_GRIP_LEFT_X * cupSize,
        gripY = MERA_CUP_GRIP_Y * cupSize,
        mirror = false,
        pose = pose,
    )
    drawGripPaw(
        paw = paw,
        pawSize = pawPixels,
        pawWidth = pawWidth,
        pawHeight = pawHeight,
        gripX = MERA_CUP_GRIP_RIGHT_X * cupSize,
        gripY = MERA_CUP_GRIP_Y * cupSize,
        mirror = true,
        pose = pose,
    )
}

private fun DrawScope.drawGripPaw(
    paw: ImageBitmap,
    pawSize: IntSize,
    pawWidth: Float,
    pawHeight: Float,
    gripX: Float,
    gripY: Float,
    mirror: Boolean,
    pose: MeraSipPose,
) {
    val alpha = pose.pawAlpha.coerceIn(0f, 1f)
    withTransform({
        translate(gripX, gripY)
        scale(pose.pawScale, pose.pawScale, pivot = Offset.Zero)
        if (mirror) scale(-1f, 1f, pivot = Offset.Zero)
        translate(
            -MERA_PAW_CONTACT_X * pawWidth,
            -MERA_PAW_CONTACT_Y * pawHeight,
        )
    }) {
        drawImage(
            image = paw,
            dstOffset = IntOffset.Zero,
            dstSize = pawSize,
            alpha = alpha,
        )
    }
}
