package io.github.nanomuse.ui.avatar

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.artRes
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Immutable images shared by the main and side chat. Decoded on IO only once. */
internal class MeraCareWorkArt private constructor(private val assets: AssetManager) {
    private fun layer(name: String) = assets.open("mera-work/$name.webp").use {
        requireNotNull(BitmapFactory.decodeStream(it))
    }

    val faces = listOf("serious", "effort", "expect", "angry", "happy").map(::layer)
    val laptop = layer("laptop")
    val left = layer("left")
    val right = layer("right")
    val motion = MeraCareWorkMotion(assets.open("mera-work/sip.bin").buffered())

    companion object {
        @Volatile var cached: MeraCareWorkArt? = null
            private set

        @Synchronized fun load(assets: AssetManager): MeraCareWorkArt? = cached ?: try {
            MeraCareWorkArt(assets).also { cached = it }
        } catch (_: Exception) {
            // Leave the protected scene available if an asset is missing or unreadable.
            null
        }
    }
}

@Composable
internal fun rememberMeraCareWorkArt(): MeraCareWorkArt? {
    val assets = LocalContext.current.applicationContext.assets
    val art by produceState(MeraCareWorkArt.cached, assets) {
        if (value == null) value = withContext(Dispatchers.IO) { MeraCareWorkArt.load(assets) }
    }
    return art
}

/** [active] includes header visibility, resumed lifecycle and the current work request. */
@Composable
internal fun MeraCareWorkScene(
    art: MeraCareWorkArt,
    drink: Drink,
    viewport: MeraCareSceneViewport,
    scale: Float,
    active: Boolean,
): Boolean {
    val cup = ImageBitmap.imageResource(drink.artRes).asAndroidBitmap()
    val scene = remember(art, cup) { MeraCareWorkPainter(art, cup) }
    val tick = remember(scene, active) { mutableLongStateOf(0L) }
    val bubble = remember(scene, active) { mutableStateOf(false) }
    LaunchedEffect(scene, active) {
        if (!active) return@LaunchedEffect
        val rhythm = MeraSipRhythm()
        val start = SystemClock.uptimeMillis()
        var nextSip = rhythm.nextDelay()
        var nextFace = Random.nextLong(1200, 2801)
        while (true) {
            val now = SystemClock.uptimeMillis() - start
            if (now >= nextFace) {
                scene.face = (scene.face + Random.nextInt(1, art.faces.size)) % art.faces.size
                nextFace = now + Random.nextLong(1200, 2801)
            }
            if (now >= nextSip + MERA_CARE_SIP_TOTAL_MS) {
                rhythm.onSipStarted()
                nextSip = now + rhythm.nextDelay()
            }
            scene.sip = now - nextSip
            bubble.value = meraCareSipBubbleAt(scene.sip)
            tick.longValue = now
            delay(meraCareWorkFrameDelayMs(now))
        }
    }
    Canvas(
        Modifier.requiredSize(viewport.width, viewport.height).graphicsLayer {
            scaleX = scale / WORKING_CAPSULE_SCALE
            scaleY = scaleX
        },
    ) {
        val elapsed = tick.longValue // Only invalidate drawing on a tick.
        drawIntoCanvas { scene.draw(it.nativeCanvas, size.width, size.height, elapsed, active) }
    }
    return bubble.value
}

/** Original 1280 x 900 art projected through the Lab's square avatar camera. */
private fun x(world: Int) = (3.313865f + world * 0.54773006f) / 512f
private fun y(world: Int) = (-0.337669f + world * 0.54773006f) / 512f

internal class MeraCareWorkPainter(private val art: MeraCareWorkArt, private val cup: Bitmap?) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val square = RectF(0f, 0f, 1f, 1f)
    private val circle = Path().apply { addOval(square, Path.Direction.CW) }
    private val pose = FloatArray(MeraCareWorkMotion.STRIDE)
    var face = 0
    var sip = -1L

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        elapsed: Long,
        active: Boolean,
        captureCup: ((x: Float, y: Float, size: Float, angle: Float) -> Unit)? = null,
    ) {
        if (height <= 0f || width <= 0f) return
        val time = if (active && cup != null) sip else -1L
        // No cup also means no cup-specific resting offset for the laptop.
        if (cup == null) pose.fill(0f) else art.motion.sample(time, width / height, pose)
        val save = canvas.save()
        canvas.clipRect(0f, 0f, width, height)
        canvas.translate((width - height) / 2f, 0f)
        canvas.scale(height, height)
        canvas.save()
        canvas.clipPath(circle)
        canvas.save()
        val breath = 0.012f * sin(elapsed * 0.00345575).toFloat()
        canvas.scale(1f, 1f + breath, x(364), y(573))
        canvas.drawBitmap(art.faces[face], null, square, paint)
        canvas.restore()
        canvas.translate(pose[0], pose[1])
        canvas.rotate(pose[2], x(330), y(710))
        canvas.drawBitmap(art.laptop, null, square, paint)
        canvas.restore()
        if (cup != null) {
            val size = MERA_CUP_SIZE_RATIO * meraCupScale(width, height)
            if (captureCup != null) {
                captureCup((width - height) / 2f + pose[3] * height, pose[4] * height, size * height, pose[5])
            } else {
                canvas.save()
                canvas.translate(pose[3], pose[4])
                canvas.rotate(pose[5])
                canvas.scale(size, size)
                canvas.translate(-0.5f, -0.5f)
                canvas.drawBitmap(cup, null, square, paint)
                canvas.restore()
            }
        }
        val blend = when {
            time < 0 -> 0f
            time < 160 -> time / 160f
            time > 4500 -> ((4580 - time) / 80f).coerceAtLeast(0f)
            else -> 1f
        }
        val carry = blend * blend * (3 - 2 * blend)
        drawPaw(canvas, false, elapsed, carry)
        drawPaw(canvas, true, elapsed, carry)
        canvas.restoreToCount(save)
    }

    private fun drawPaw(canvas: Canvas, right: Boolean, elapsed: Long, carry: Float) {
        val index = if (right) 9 else 6
        val px = x(if (right) 457 else 352)
        val py = y(if (right) 662 else 663)
        val cx = x(if (right) 442 else 357)
        val cy = y(if (right) 759 else 751)
        val lift = meraCareTypingLift(elapsed, right)
        val typing = 1f - carry
        canvas.save()
        canvas.translate((pose[index] - cx) * carry, (pose[index + 1] - cy) * carry)
        canvas.rotate(pose[index + 2] * carry, cx, cy)
        canvas.rotate((if (right) 1.6f else -1.6f) * lift * typing, px, py)
        canvas.scale(1f, 1f + (0.016f - 0.091f * lift) * typing, px, py)
        canvas.drawBitmap(if (right) art.right else art.left, null, square, paint)
        canvas.restore()
    }
}
