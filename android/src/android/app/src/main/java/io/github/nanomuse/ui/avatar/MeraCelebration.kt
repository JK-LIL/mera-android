package io.github.nanomuse.ui.avatar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import io.github.nanomuse.ui.home.MuseTones
import kotlinx.coroutines.delay
import kotlin.random.Random

private val workingQuotes = intArrayOf(
    R.string.nm_mera_work_focus,
    R.string.nm_mera_work_tired,
    R.string.nm_mera_work_breath,
    R.string.nm_mera_work_next_step,
    R.string.nm_mera_work_progress,
)

/**
 * The speech bubble and one-shot celebration drawn beside the header face.
 *
 * Host contract: call this in a BoxScope whose width spans the safe title area and whose height
 * and top edge are the **rendered** avatar disc area (pass that rendered diameter as [discSize]),
 * with the face centred horizontally. The overlay only draws; it never takes a click. The last
 * 10 dp of the disc belong to the overlapping name pill, which is why the bubble keeps clear of
 * the bottom edge.
 */
@Composable
internal fun BoxScope.MeraCelebration(
    state: MeraAvatarVisualState,
    discSize: Dp,
    sipBubble: Boolean = false,
) {
    // Keep the previous quote across work runs, while cancelling the current one immediately.
    var lastQuote by remember { mutableStateOf(-1) }
    // A header mounted midway through SHY (e.g. when changing tabs) must not replay the burst.
    var burstRequested by remember { mutableStateOf(false) }
    var lastState by remember { mutableStateOf(state) }
    SideEffect {
        if (lastState != state) {
            burstRequested = lastState == MeraAvatarVisualState.HAPPY && state == MeraAvatarVisualState.SHY
            lastState = state
        }
    }

    when (state) {
        MeraAvatarVisualState.WORKING -> if (sipBubble) {
            // The sip owns the working bubble while it plays. Removing WorkingSpeech here
            // (rather than drawing two bubbles) pauses its quote loop and prevents overlap.
            SpeechBubble(
                discSize = discSize,
                message = stringResource(R.string.nm_care_sip),
                completed = false,
            )
        } else {
            WorkingSpeech(discSize, lastQuote) { lastQuote = it }
        }
        MeraAvatarVisualState.HAPPY -> SpeechBubble(
            discSize = discSize,
            message = stringResource(R.string.nm_mera_task_done),
            completed = true,
        )
        MeraAvatarVisualState.SHY -> if (burstRequested) StarBurst()
        MeraAvatarVisualState.IDLE -> Unit
    }
}

@Composable
private fun BoxScope.WorkingSpeech(discSize: Dp, lastQuote: Int, onQuote: (Int) -> Unit) {
    val opacity = remember { Animatable(0f) }
    var quote by remember { mutableStateOf(-1) }
    LaunchedEffect(Unit) {
        var previous = lastQuote
        delay(Random.nextLong(650L, 1_201L))
        while (true) {
            // Choose uniformly from every index except the one we just showed.
            val next = Random.nextInt(workingQuotes.size - if (previous >= 0) 1 else 0)
            quote = if (previous >= 0 && next >= previous) next + 1 else next
            previous = quote
            onQuote(quote)
            opacity.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
            delay(Random.nextLong(2_300L, 3_001L))
            opacity.animateTo(0f, tween(240))
            quote = -1
            delay(Random.nextLong(2_000L, 3_701L))
        }
    }
    if (quote >= 0) {
        SpeechBubble(discSize, stringResource(workingQuotes[quote]), completed = false) { opacity.value }
    }
}

private val speechTextStyle = TextStyle(
    fontSize = 11.sp,
    lineHeight = 1.2.em,
    fontWeight = FontWeight.Medium,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

@Composable
private fun BoxScope.SpeechBubble(
    discSize: Dp,
    message: String,
    completed: Boolean,
    opacity: () -> Float = { 1f },
) {
    val dark = MuseTones.isDark
    val density = LocalDensity.current
    // Keep the user's larger text scale when it fits. On a small disc, allow the text to
    // fit to a physical 7 dp minimum even when the system font scale is set to its maximum.
    val minFontSize = with(density) { minOf(7.dp.toSp().value, 11f).sp }
    val textSize = remember(minFontSize) {
        TextAutoSize.StepBased(minFontSize = minFontSize, maxFontSize = 11.sp, stepSize = 0.25.sp)
    }
    val fill = if (completed) {
        if (dark) Color(0xFF382D23) else Color(0xFFFFF4DF)
    } else {
        if (dark) Color(0xFF382738) else Color(0xFFFFF2F9)
    }
    val edge = if (completed) {
        if (dark) Color(0xFF795A37) else Color(0xFFECD09C)
    } else {
        if (dark) Color(0xFF72536E) else Color(0xFFE8C8DC)
    }
    val ink = if (completed) {
        if (dark) Color(0xFFFFE6BA) else Color(0xFF684619)
    } else {
        if (dark) Color(0xFFFBE5F5) else Color(0xFF644260)
    }
    Layout(
        modifier = Modifier.matchParentSize().clipToBounds(),
        content = {
            BasicText(
                text = message,
                style = speechTextStyle.copy(color = ink),
                maxLines = if (completed) 2 else 3,
                overflow = TextOverflow.Ellipsis,
                // Let short lines keep the user's text scale. Only shrink copy that would run
                // out of actual room in this overlay, including the small deep-link avatar.
                autoSize = textSize,
                modifier = Modifier
                    .graphicsLayer { alpha = opacity() }
                    .drawWithCache {
                        val stroke = 1.dp.toPx()
                        val shape = speechOutline(size, layoutDirection, 9.dp.toPx(), stroke)
                        val outline = Stroke(width = stroke)
                        onDrawBehind {
                            drawPath(shape, fill)
                            drawPath(shape, edge, style = outline)
                        }
                    }
                    .padding(start = 10.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
            )
        },
    ) { measurables, incoming ->
        val width = incoming.maxWidth
        val height = incoming.maxHeight
        val top = 2.dp.roundToPx()
        val endMargin = 2.dp.roundToPx()
        val disc = discSize.roundToPx().coerceAtMost(width)
        // Fit beside the upper arc. The compact layout can borrow a little of the disc's rim.
        val outerWidth = width / 2 - ((disc / 2) * 0.72f).toInt() - endMargin
        val compactWidth = width / 2 - ((disc / 2) * 0.38f).toInt() - endMargin
        val maxWidth = maxOf(outerWidth, minOf(68.dp.roundToPx(), compactWidth))
            .coerceAtMost(112.dp.roundToPx())
        // The resting name pill may overlap the lower 10 dp of the disc.
        val availableHeight = height - top - 11.dp.roundToPx()
        val bubble = if (maxWidth >= 42.dp.roundToPx() && availableHeight >= 22.dp.roundToPx()) {
            measurables.single().measure(
                Constraints(maxWidth = maxWidth, maxHeight = availableHeight),
            )
        } else {
            null
        }
        layout(width, height) {
            if (bubble != null) {
                // Hug the face on roomy layouts, and the edge of the safe title slot on narrow ones.
                val preferredStart = width / 2 + ((disc / 2) * 0.72f).toInt()
                val start = minOf(preferredStart, width - endMargin - bubble.width)
                bubble.placeRelative(start, top)
            }
        }
    }
}

/** The start-side tail points back into the avatar; the whole outline stays inside the node. */
private fun speechOutline(size: Size, direction: LayoutDirection, radius: Float, stroke: Float): Path {
    val left = 6f * stroke
    val right = size.width - stroke
    val top = stroke
    val bottom = size.height - stroke
    val round = minOf(radius, (bottom - top) * 0.39f, (right - left) * 0.39f)
    val tail = top + (bottom - top) * 0.57f
    val tailHalf = (bottom - top) * 0.16f
    fun x(value: Float): Float = if (direction == LayoutDirection.Ltr) value else size.width - value
    return Path().apply {
        moveTo(x(left + round), top)
        lineTo(x(right - round), top)
        quadraticTo(x(right), top, x(right), top + round)
        lineTo(x(right), bottom - round)
        quadraticTo(x(right), bottom, x(right - round), bottom)
        lineTo(x(left + round), bottom)
        quadraticTo(x(left), bottom, x(left), bottom - round)
        lineTo(x(left), tail + tailHalf)
        quadraticTo(x(left - tailHalf / 2f), tail + tailHalf * 0.65f, x(stroke), tail + tailHalf * 0.35f)
        quadraticTo(x(stroke), tail, x(left), tail - tailHalf)
        lineTo(x(left), top + round)
        quadraticTo(x(left), top, x(left + round), top)
        close()
    }
}

private enum class ParticleShape { STAR, CONFETTI, DOT }

private data class Particle(
    val x: Float,
    val y: Float,
    val dx: Float,
    val dy: Float,
    val radius: Float,
    val turn: Float,
    val shape: ParticleShape,
    val tone: Int,
)

// x/dx and y/dy are fractions of the burst's horizontal span and its upper-disc height.
private val particles = listOf(
    Particle(-0.22f, 0.50f, -0.54f, -0.27f, 4.3f, -14f, ParticleShape.STAR, 0),
    Particle(0.24f, 0.47f, 0.47f, -0.41f, 5.2f, 13f, ParticleShape.STAR, 0),
    Particle(-0.12f, 0.30f, -0.24f, -0.24f, 3.2f, 20f, ParticleShape.STAR, 1),
    Particle(0.31f, 0.57f, 0.57f, 0.20f, 3.8f, 16f, ParticleShape.STAR, 2),
    Particle(-0.15f, 0.65f, -0.67f, 0.15f, 2.6f, -125f, ParticleShape.CONFETTI, 2),
    Particle(0.18f, 0.63f, 0.46f, 0.24f, 2.4f, 100f, ParticleShape.CONFETTI, 1),
    Particle(-0.18f, 0.43f, -0.68f, -0.03f, 1.5f, 0f, ParticleShape.DOT, 1),
    Particle(0.10f, 0.33f, 0.26f, -0.16f, 1.5f, 0f, ParticleShape.DOT, 2),
    Particle(0.27f, 0.46f, 0.62f, -0.11f, 1.6f, 0f, ParticleShape.DOT, 0),
)

@Composable
private fun BoxScope.StarBurst() {
    val progress = remember { Animatable(0f) }
    var playing by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(680, easing = LinearEasing))
        playing = false
    }
    if (!playing) return

    val dark = MuseTones.isDark
    val palette = remember(dark) {
        if (dark) {
            listOf(Color(0xFFFFD57F), Color(0xFFF8A9DA), Color(0xFFC5B5FF))
        } else {
            listOf(Color(0xFFD79041), Color(0xFFD66F9E), Color(0xFF9384D5))
        }
    }
    Spacer(
        Modifier.matchParentSize().clipToBounds().drawWithCache {
            val span = minOf(size.width / 2 - 7.dp.toPx(), size.height * 0.90f).coerceAtLeast(0f)
            val rise = minOf(size.height * 0.58f, (size.height - 24.dp.toPx()).coerceAtLeast(0f))
            val top = 7.dp.toPx()
            val starPath = Path()
            onDrawBehind {
                // Draw-phase state keeps every frame local to this overlay.
                val t = progress.value
                val travel = t * (2f - t)
                val opacity = minOf(t / 0.12f, (1f - t) / 0.56f, 1f)
                for (particle in particles) {
                    val center = Offset(
                        size.width / 2 + span * (particle.x + particle.dx * travel),
                        top + rise * (particle.y + particle.dy * travel + 0.09f * t * t),
                    )
                    val radius = particle.radius.dp.toPx() * (0.72f + 0.28f * travel)
                    val color = palette[particle.tone].copy(alpha = opacity)
                    rotate(particle.turn * travel, center) {
                        when (particle.shape) {
                            ParticleShape.STAR -> {
                                starPath.reset()
                                val pinch = radius * 0.25f
                                starPath.moveTo(center.x, center.y - radius)
                                starPath.quadraticTo(center.x + pinch, center.y - pinch, center.x + radius, center.y)
                                starPath.quadraticTo(center.x + pinch, center.y + pinch, center.x, center.y + radius)
                                starPath.quadraticTo(center.x - pinch, center.y + pinch, center.x - radius, center.y)
                                starPath.quadraticTo(center.x - pinch, center.y - pinch, center.x, center.y - radius)
                                starPath.close()
                                drawPath(starPath, color)
                            }
                            ParticleShape.CONFETTI -> drawRoundRect(
                                color = color,
                                topLeft = center - Offset(radius / 2f, radius),
                                size = Size(radius, radius * 2f),
                                cornerRadius = CornerRadius(radius / 3f),
                            )
                            ParticleShape.DOT -> drawCircle(color, radius, center)
                        }
                    }
                }
            }
        },
    )
}
