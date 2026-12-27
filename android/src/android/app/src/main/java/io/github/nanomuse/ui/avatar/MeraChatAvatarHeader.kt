package io.github.nanomuse.ui.avatar

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import com.openminis.app.R
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.artRes
import io.github.nanomuse.ui.chat.QuickPetCupPose
import io.github.nanomuse.ui.home.avatarDiscColor
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class MeraPortraitEyes(val leftX: Float, val rightX: Float, val y: Float) {
    val centerX: Float get() = (leftX + rightX) / 2f
    val width: Float get() = rightX - leftX
    companion object { val Idle = MeraPortraitEyes(.2804f, .5217f, .475f) }
}

internal class MeraAvatarTransitionCapture(val portrait: GraphicsLayer) {
    @Volatile var recorded = false
    @Volatile var cupPose: QuickPetCupPose? = null
    @Volatile var eyes: MeraPortraitEyes = MeraPortraitEyes.Idle
}

/** The shared lightweight renderer for chat and ordinary Muse page headers. */
@Composable
internal fun MeraChatAvatarHeader(
    discSize: Dp,
    scale: Float,
    state: MeraAvatarVisualState,
    drink: Drink?,
    onClick: (() -> Unit)?,
    contentDescription: String?,
    avatarVisible: Boolean,
    deferIdleMotion: Boolean,
    lifecycleResumed: Boolean,
    modifier: Modifier = Modifier,
    transitionCapture: MeraAvatarTransitionCapture? = null,
    transitionOwnsAvatar: Boolean = false,
    onDiscPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    val active = avatarVisible && lifecycleResumed && !transitionOwnsAvatar
    val idle = active && state == MeraAvatarVisualState.IDLE
    val cup = rememberMeraHeaderBitmap(drink?.artRes)
    val workArt = if (state == MeraAvatarVisualState.WORKING) rememberMeraCareWorkArt() else null
    val frame = if (workArt == null) {
        rememberMeraHeaderBitmap(state.headerDrawable(), fallbackResId = R.drawable.nm_avatar_idle)
            ?: MeraHeaderBitmapCache.peek(R.drawable.mera_header_idle)
    } else {
        null
    }
    val blinkFrame = if (idle) rememberMeraHeaderBitmap(R.drawable.mera_header_idle_blink) else null
    // A key change abandons the state of the previous visible run: no stale blink or sip can
    // reappear after a state, visibility or lifecycle transition.
    var idleDeferred by remember(idle) { mutableStateOf(false) }
    LaunchedEffect(idle, deferIdleMotion) {
        idleDeferred = false
        if (idle && deferIdleMotion) {
            delay(MERAG_IDLE_PAUSE_DEBOUNCE_MS)
            idleDeferred = true
        }
    }
    val blinkActive = idle && blinkFrame != null && (!deferIdleMotion || !idleDeferred)
    val blink = remember(blinkActive) { mutableStateOf(false) }
    LaunchedEffect(blinkActive) {
        if (!blinkActive) return@LaunchedEffect
        while (true) {
            delay(meraHeaderBlinkDelayMs(Random.Default))
            blink.value = true
            delay(MERA_HEADER_BLINK_DURATION_MS)
            blink.value = false
        }
    }

    val work = remember(workArt, cup, active) { workArt?.let { MeraCareWorkPainter(it, cup) } }
    val workActive = active && work != null
    val tick = remember(work, workActive) { mutableLongStateOf(0L) }
    var sipBubble by remember(work, workActive) { mutableStateOf(false) }
    LaunchedEffect(work, workActive) {
        if (work == null || !workActive) return@LaunchedEffect
        val start = SystemClock.uptimeMillis()
        val sip = if (cup != null) MeraHeaderSipClock() else null
        var nextFace = Random.nextLong(1_200, 2_801)
        while (true) {
            val elapsed = SystemClock.uptimeMillis() - start
            if (elapsed >= nextFace) {
                val faceCount = checkNotNull(workArt).faces.size
                work.face = (work.face + Random.nextInt(1, faceCount)) % faceCount
                nextFace = elapsed + Random.nextLong(1_200, 2_801)
            }
            work.sip = sip?.sample(elapsed) ?: -1L
            sipBubble = meraCareSipBubbleAt(work.sip)
            tick.longValue = elapsed
            delay(meraCareWorkFrameDelayMs(elapsed))
        }
    }

    val backdrop = avatarDiscColor()
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    val square = remember { RectF() }
    val circle = remember { Path() }
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val viewport = remember(maxWidth, discSize) { meraCareSceneViewport(maxWidth, discSize) }
        Canvas(
            Modifier.requiredSize(viewport.width, viewport.height).graphicsLayer {
                scaleX = scale / WORKING_CAPSULE_SCALE
                scaleY = scaleX
            },
        ) {
            if (transitionOwnsAvatar || size.width <= 0f || size.height <= 0f) return@Canvas
            val diameter = size.height
            val center = Offset(size.width / 2f, diameter / 2f)
            var recordedCup: QuickPetCupPose? = null
            fun DrawScope.drawPortrait(captureCup: Boolean = false) {
                if (work != null) {
                    // The 30 Hz clock invalidates only this draw, not the capsule or transcript.
                    val elapsed = tick.longValue
                    drawIntoCanvas { canvas ->
                        if (captureCup) {
                            work.draw(canvas.nativeCanvas, size.width, diameter, elapsed, workActive) { x, y, s, a ->
                                recordedCup = QuickPetCupPose(x, y, s, a)
                            }
                        } else {
                            work.draw(canvas.nativeCanvas, size.width, diameter, elapsed, workActive)
                        }
                    }
                } else {
                    val image = if (blinkActive && blink.value) blinkFrame else frame
                    if (image != null) {
                        square.set(center.x - center.y, 0f, center.x + center.y, diameter)
                        circle.reset()
                        circle.addOval(Rect(square.left, square.top, square.right, square.bottom))
                        clipPath(circle) {
                            drawIntoCanvas { it.nativeCanvas.drawBitmap(image, null, square, paint) }
                        }
                    }
                    if (cup != null) {
                        val pad = (diameter * 0.01f).coerceIn(1.dp.toPx(), 3.dp.toPx())
                        val frame = meraCupFrame(size.width, diameter, pad)
                        if (captureCup) {
                            recordedCup = QuickPetCupPose(
                                frame.restX + frame.cupSize / 2f, frame.restY + frame.cupSize / 2f, frame.cupSize,
                            )
                        } else {
                            square.set(frame.restX, frame.restY, frame.restX + frame.cupSize, frame.restY + frame.cupSize)
                            drawIntoCanvas { it.nativeCanvas.drawBitmap(cup, null, square, paint) }
                        }
                    }
                }
            }
            drawCircle(backdrop, radius = diameter / 2f, center = center)
            if (transitionCapture != null) {
                // Record the same live header pose once; the quick layer can then keep the
                // lightweight header out of the way while it owns the transition.
                transitionCapture.portrait.record(
                    density = Density(density, fontScale),
                    layoutDirection = layoutDirection,
                    size = size.toIntSize(),
                ) { drawPortrait(captureCup = true) }
                transitionCapture.cupPose = recordedCup
                transitionCapture.eyes = when (work?.face) {
                    0 -> MeraPortraitEyes(.278f, .524f, .483f)
                    1 -> MeraPortraitEyes(.262f, .530f, .484f)
                    2 -> MeraPortraitEyes(.281f, .521f, .475f)
                    3 -> MeraPortraitEyes(.276f, .525f, .480f)
                    4 -> MeraPortraitEyes(.267f, .525f, .470f)
                    else -> MeraPortraitEyes.Idle
                }
                transitionCapture.recorded = true
            }
            // Preserve paint order (especially the working paws over the cup) until ownership moves.
            drawPortrait()
        }
        MeraCareDiscInteraction(viewport, scale, onClick, contentDescription, onDiscPositioned)
        if (active) MeraCelebration(state, discSize * scale, sipBubble)
    }
}

@DrawableRes
private fun MeraAvatarVisualState.headerDrawable(): Int = when (this) {
    MeraAvatarVisualState.IDLE -> R.drawable.mera_header_idle
    MeraAvatarVisualState.WORKING -> R.drawable.mera_header_working
    MeraAvatarVisualState.HAPPY -> R.drawable.mera_header_happy
    MeraAvatarVisualState.SHY -> R.drawable.mera_header_shy
}

/** Fixed nodpi artwork shared across mounted headers. Cache nulls as well as successful decodes. */
private object MeraHeaderBitmapCache {
    private class Entry(val bitmap: Bitmap?)
    private val images = ConcurrentHashMap<Int, Entry>()

    fun peek(@DrawableRes resId: Int): Bitmap? = images[resId]?.bitmap

    @Synchronized
    fun load(resources: Resources, @DrawableRes resId: Int): Bitmap? {
        images[resId]?.let { return it.bitmap }
        val options = BitmapFactory.Options().apply { inScaled = false }
        val bitmap = try {
            BitmapFactory.decodeResource(resources, resId, options)
        } catch (_: Resources.NotFoundException) {
            null
        }
        images[resId] = Entry(bitmap)
        return bitmap
    }
}

@Composable
private fun rememberMeraHeaderBitmap(
    @DrawableRes resId: Int?,
    @DrawableRes fallbackResId: Int? = null,
): Bitmap? {
    if (resId == null) return null
    val resources = LocalContext.current.applicationContext.resources
    return key(resId) {
        val bitmap by produceState(MeraHeaderBitmapCache.peek(resId), resources, resId) {
            if (value == null) {
                value = withContext(Dispatchers.IO) {
                    MeraHeaderBitmapCache.load(resources, resId)
                        ?: fallbackResId?.let { MeraHeaderBitmapCache.load(resources, it) }
                }
            }
        }
        bitmap
    }
}
