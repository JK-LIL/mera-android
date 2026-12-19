// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The character zone under a pointer. This is the subset of Mera Lab's zones the care task needs:
 * only the hair, face and ears count as a head pet; the tail, paws and body never pay out.
 */
internal enum class MeraPetZone {
    NONE,
    TAIL,
    EAR_LEFT,
    EAR_RIGHT,
    HEAD,
    PAW,
    BODY,
}

internal val MeraPetZone.isHead: Boolean
    get() = this == MeraPetZone.HEAD || this == MeraPetZone.EAR_LEFT || this == MeraPetZone.EAR_RIGHT

internal enum class MeraPetTouchAction { DOWN, MOVE, UP, CANCEL, OTHER }

private const val EAR_SPLIT_X = 364.0

/**
 * The rest-pose hit test shared by the native engine and the offline page.
 *
 * Both renderers paint the same 15 character layers over the same world. This port follows the
 * Lab page's `hitTestAt` for the static pose: scan the layers from the top down, skip the ground
 * shadow, and require the limbs layer to also pass `insidePawArt` because its alpha mask includes
 * the soft shadow below the paws. Tests sample the alpha masks with the same nearest-neighbour
 * rounding as `partAlphaAt`, and the body/ears use the same splits as `zoneForHit`.
 *
 * The live page and engine can displace hair, tail and paws with the simulation; Android's
 * observable surface has no way to ask for that pose, so this uses the authored rest pose rather
 * than changing the engine or guessing a halo around the head. Blank pixels therefore remain
 * blank: a tail, paw or shadow point must not be treated as a head just because it is nearby.
 */
internal object MeraPetTouchHit {
    /** The painted part at [x], [y] in world units, or `null` for a blank pixel. */
    fun partAt(x: Double, y: Double): Int? {
        if (!x.isFinite() || !y.isFinite()) return null
        for (part in MeraPetTouchMasks.PART_COUNT - 1 downTo 1) {
            if (part == MeraPetTouchMasks.LIMBS) {
                if (MeraPetTouchMasks.hit(part, x, y) && insidePawArt(x, y)) return part
            } else if (MeraPetTouchMasks.hit(part, x, y)) {
                return part
            }
        }
        return null
    }

    /** The semantic zone for the painted part at [x], [y]. */
    fun zoneAt(x: Double, y: Double): MeraPetZone {
        val part = partAt(x, y) ?: return MeraPetZone.NONE
        return when (part) {
            MeraPetTouchMasks.TAIL -> MeraPetZone.TAIL
            MeraPetTouchMasks.EARS ->
                if (x < EAR_SPLIT_X) MeraPetZone.EAR_LEFT else MeraPetZone.EAR_RIGHT
            MeraPetTouchMasks.AHOGE,
            MeraPetTouchMasks.HAIR_WINGS,
            MeraPetTouchMasks.HAIR_LOCKS,
            MeraPetTouchMasks.FACE,
            MeraPetTouchMasks.FACE_POUT,
            MeraPetTouchMasks.EYES_OPEN,
            MeraPetTouchMasks.EYES_POUT,
            MeraPetTouchMasks.EYES_CLOSED,
            -> MeraPetZone.HEAD
            MeraPetTouchMasks.LIMBS -> MeraPetZone.PAW
            MeraPetTouchMasks.CHEST_RUFF,
            MeraPetTouchMasks.HAUNCHES,
            -> MeraPetZone.BODY
            MeraPetTouchMasks.BODY -> {
                val offset = MeraPetTouchMasks.BODY * 4
                val top = MeraPetTouchMasks.bounds[offset + 1]
                val height = MeraPetTouchMasks.bounds[offset + 3]
                if (y < top + height * 0.60) MeraPetZone.HEAD else MeraPetZone.BODY
            }
            else -> MeraPetZone.NONE
        }
    }

    /**
     * `limbs.svg` draws a solid paw, a fur cuff and three toes, while the hit mask also contains
     * the paw's soft shadow. Mirror Lab's `insidePawArt`, including its fifth-degree tilt and the
     * mirror about the character's centre, so shadow pixels stay blank and are not misread as a
     * paw or anything else.
     */
    fun insidePawArt(x: Double, y: Double): Boolean {
        val dx = (min(x, PAW_MIRROR_X * 2 - x) - PAW_MIRROR_X) / 1.042 + 90.0
        val dy = (y - 789.0) / 1.048 + 30.0
        val u = PAW_COS * dx - PAW_SIN * dy
        val v = PAW_SIN * dx + PAW_COS * dy
        if (abs(u) > 69.0 || v < -80.0 || v > 33.0) return false
        if (pointInOutline(u, v, PAW_BASE) || (v < 0.0 && pointInOutline(u, v, PAW_CUFF))) return true
        if (v < -28.0) return false
        for (toe in PAW_TOES) {
            val px = u - toe.x
            val py = v - toe.y
            val xTerm = (toe.cosine * px + toe.sine * py) / toe.rx
            val yTerm = (toe.cosine * py - toe.sine * px - 1.0) / 26.0
            if (xTerm * xTerm + yTerm * yTerm <= 1.0) return true
        }
        return false
    }
}

private const val PAW_MIRROR_X = 364.0
private const val PAW_ANGLE = 5.0 * Math.PI / 180.0
private val PAW_COS = cos(PAW_ANGLE)
private val PAW_SIN = sin(PAW_ANGLE)

private class PawToe(x: Double, y: Double, angle: Double, rx: Double) {
    val x = x
    val y = y
    val rx = rx
    val cosine: Double
    val sine: Double

    init {
        val radians = angle * Math.PI / 180.0
        cosine = cos(radians)
        sine = sin(radians)
    }
}

private val PAW_TOES = arrayOf(
    PawToe(-37.0, 2.0, -17.0, 26.0),
    PawToe(38.0, 0.0, 12.0, 27.0),
    PawToe(0.0, 5.0, -2.0, 29.0),
)

private fun flattenPawOutline(start: DoubleArray, segments: Array<DoubleArray>): DoubleArray {
    val points = ArrayList<Double>()
    var x = start[0]
    var y = start[1]
    points.add(x)
    points.add(y)
    for (segment in segments) {
        if (segment.size == 2) {
            x = segment[0]
            y = segment[1]
            points.add(x)
            points.add(y)
            continue
        }
        for (step in 1..8) {
            val t = step / 8.0
            val s = 1.0 - t
            val px: Double
            val py: Double
            if (segment.size == 4) {
                px = s * s * x + 2.0 * s * t * segment[0] + t * t * segment[2]
                py = s * s * y + 2.0 * s * t * segment[1] + t * t * segment[3]
            } else {
                px = s * s * s * x + 3.0 * s * s * t * segment[0] +
                    3.0 * s * t * t * segment[2] + t * t * t * segment[4]
                py = s * s * s * y + 3.0 * s * s * t * segment[1] +
                    3.0 * s * t * t * segment[3] + t * t * t * segment[5]
            }
            points.add(px)
            points.add(py)
        }
        x = segment[segment.size - 2]
        y = segment[segment.size - 1]
    }
    return points.toDoubleArray()
}

private val PAW_BASE: DoubleArray = flattenPawOutline(
    doubleArrayOf(-55.0, -16.0),
    arrayOf(
        doubleArrayOf(-60.0, -59.0, -23.0, -72.0),
        doubleArrayOf(13.0, -88.0, 41.0, -60.0),
        doubleArrayOf(56.0, -49.0, 54.0, -25.0),
        doubleArrayOf(78.0, -7.0, 61.0, 28.0, 28.0, 24.0),
        doubleArrayOf(10.0, 40.0, -15.0, 29.0),
        doubleArrayOf(-46.0, 37.0, -77.0, 13.0, -55.0, -16.0),
    ),
)

private val PAW_CUFF: DoubleArray = flattenPawOutline(
    doubleArrayOf(-53.0, -20.0),
    arrayOf(
        doubleArrayOf(-53.0, -45.0, -44.0, -59.0),
        doubleArrayOf(-26.0, -82.0, 7.0, -76.0),
        doubleArrayOf(47.0, -72.0, 53.0, -46.0),
        doubleArrayOf(61.0, -24.0),
        doubleArrayOf(53.0, -24.0, 46.0, -30.0),
        doubleArrayOf(46.0, -20.0, 53.0, -16.0),
        doubleArrayOf(36.0, -15.0, 29.0, -25.0),
        doubleArrayOf(28.0, -17.0, 35.0, -11.0),
        doubleArrayOf(17.0, -9.0, 8.0, -21.0),
        doubleArrayOf(6.0, -12.0, 9.0, -8.0),
        doubleArrayOf(-8.0, -8.0, -19.0, -21.0),
        doubleArrayOf(-19.0, -15.0, -25.0, -13.0),
        doubleArrayOf(-38.0, -14.0, -41.0, -26.0),
        doubleArrayOf(-45.0, -21.0, -53.0, -20.0),
    ),
)

private fun pointInOutline(x: Double, y: Double, outline: DoubleArray): Boolean {
    var inside = false
    var previous = outline.size / 2 - 1
    for (index in 0 until outline.size / 2) {
        val ax = outline[previous * 2]
        val ay = outline[previous * 2 + 1]
        val bx = outline[index * 2]
        val by = outline[index * 2 + 1]
        if ((ay > y) != (by > y) && x < ax + (bx - ax) * (y - ay) / (by - ay)) {
            inside = !inside
        }
        previous = index
    }
    return inside
}

/**
 * Maps Android view pixels to the same world coordinates as the renderer.
 *
 * Native: EGL renders at the TextureView's pixel size, and `MeraNativePetView` forwards view
 * pixels to `Camera::world`. Offline: the WebView page reports pointer CSS pixels and maps them
 * with `cam.cw / rect.width`, where the camera is fit to the backing size. The page caps the
 * device pixel ratio at two, so at density 2.75 a 1080-pixel-wide view maps through a
 * 785-pixel-wide camera, not 1080 and not 2160. Both fits use the union of the authored part
 * bounds, 94 percent contain, and the 70-unit paw allowance when the bottom is tight.
 *
 * Like the renderer's inverse, this is an inverse mapping of the static pose. The live `toWorld`
 * additionally removes the breathing scale; that small oscillation is not reproduced here.
 */
internal class MeraPetTouchGeometry private constructor(
    val viewWidth: Double,
    val viewHeight: Double,
    val cameraWidth: Double,
    val cameraHeight: Double,
    val scale: Double,
    val translateX: Double,
    val translateY: Double,
) {
    fun zoneAt(viewX: Double, viewY: Double): MeraPetZone {
        if (!viewX.isFinite() || !viewY.isFinite()) return MeraPetZone.NONE
        val cameraX = viewX * cameraWidth / viewWidth
        val cameraY = viewY * cameraHeight / viewHeight
        val worldX = (cameraX - translateX) / scale
        val worldY = (cameraY - translateY) / scale
        return MeraPetTouchHit.zoneAt(worldX, worldY)
    }

    companion object {
        /** The native EGL surface is the view's pixel size. */
        fun forNative(viewWidth: Int, viewHeight: Int): MeraPetTouchGeometry? {
            if (viewWidth <= 0 || viewHeight <= 0) return null
            return fit(viewWidth.toDouble(), viewHeight.toDouble(), viewWidth.toDouble(), viewHeight.toDouble())
        }

        /**
         * The WebView stage fills the view in CSS pixels but renders the offline page at
         * `round(css * min(devicePixelRatio, 2))` backing pixels. Android's display density is
         * WebView's device pixel ratio. The page uses the full stage width in `embed=pet` mode.
         */
        fun forWebView(viewWidth: Int, viewHeight: Int, density: Float): MeraPetTouchGeometry? {
            if (viewWidth <= 0 || viewHeight <= 0 || !density.isFinite() || density <= 0f) return null
            val cssWidth = viewWidth.toDouble() / density
            val cssHeight = viewHeight.toDouble() / density
            val ratio = min(density.toDouble(), 2.0)
            val cameraWidth = Math.round(cssWidth * ratio).toDouble()
            val cameraHeight = Math.round(cssHeight * ratio).toDouble()
            if (cameraWidth <= 0.0 || cameraHeight <= 0.0) return null
            return fit(viewWidth.toDouble(), viewHeight.toDouble(), cameraWidth, cameraHeight)
        }

        private fun fit(
            viewWidth: Double,
            viewHeight: Double,
            cameraWidth: Double,
            cameraHeight: Double,
        ): MeraPetTouchGeometry? {
            if (cameraWidth <= 0.0 || cameraHeight <= 0.0) return null
            var left = Double.POSITIVE_INFINITY
            var top = Double.POSITIVE_INFINITY
            var right = Double.NEGATIVE_INFINITY
            var bottom = Double.NEGATIVE_INFINITY
            for (part in 0 until MeraPetTouchMasks.PART_COUNT) {
                val offset = part * 4
                val x = MeraPetTouchMasks.bounds[offset]
                val y = MeraPetTouchMasks.bounds[offset + 1]
                val w = MeraPetTouchMasks.bounds[offset + 2]
                val h = MeraPetTouchMasks.bounds[offset + 3]
                left = min(left, x)
                top = min(top, y)
                right = maxOf(right, x + w)
                bottom = maxOf(bottom, y + h)
            }
            val boxWidth = right - left
            val boxHeight = bottom - top
            var scale = min(cameraWidth / boxWidth, cameraHeight / boxHeight) * 0.94
            var translateX = (cameraWidth - boxWidth * scale) / 2.0 - left * scale
            var translateY = (cameraHeight - boxHeight * scale) / 2.0 - top * scale
            val bottomRoom = (cameraHeight - (translateY + bottom * scale)) / scale
            if (bottomRoom < 70.0) {
                scale = min(cameraWidth / boxWidth, cameraHeight / (boxHeight + 70.0)) * 0.94
                translateX = (cameraWidth - boxWidth * scale) / 2.0 - left * scale
                translateY = (cameraHeight - (boxHeight + 70.0) * scale) / 2.0 - top * scale
            }
            return MeraPetTouchGeometry(
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                cameraWidth = cameraWidth,
                cameraHeight = cameraHeight,
                scale = scale,
                translateX = translateX,
                translateY = translateY,
            )
        }
    }
}

/**
 * One gesture, at most one pet.
 *
 * Only a new single-pointer DOWN can arm the tracker. A head hit on that DOWN or on a later MOVE
 * fires once; other fingers, UP, CANCEL, losing render readiness and another finger invalidate the
 * gesture until the next DOWN. Points are tested exactly through the zone lookup: there is no
 * radius and no scan of surrounding offsets, so the tail and paws cannot promote a nearby blank
 * pixel into an ear or hair hit.
 */
internal class MeraPetHeadTouchTracker {
    private var armed = false
    private var fired = false

    /** Returns true only for the single head hit of this gesture. */
    fun observe(
        enabled: Boolean,
        action: MeraPetTouchAction,
        pointerCount: Int,
        zoneAt: () -> MeraPetZone,
    ): Boolean {
        if (!enabled || pointerCount != 1) {
            disarm()
            return false
        }
        return when (action) {
            MeraPetTouchAction.DOWN -> {
                armed = true
                fired = false
                hit(zoneAt)
            }
            MeraPetTouchAction.MOVE -> {
                if (!armed || fired) {
                    false
                } else {
                    hit(zoneAt)
                }
            }
            MeraPetTouchAction.UP,
            MeraPetTouchAction.CANCEL,
            -> {
                disarm()
                false
            }
            MeraPetTouchAction.OTHER -> false
        }
    }

    /** Forget any gesture in progress; the next pet needs a fresh DOWN. */
    fun reset() = disarm()

    private fun hit(zoneAt: () -> MeraPetZone): Boolean {
        if (!zoneAt().isHead) return false
        fired = true
        return true
    }

    private fun disarm() {
        armed = false
        fired = false
    }
}
