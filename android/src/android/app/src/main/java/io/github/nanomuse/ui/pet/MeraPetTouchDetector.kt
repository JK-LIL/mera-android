// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import android.view.MotionEvent
import android.view.View

/**
 * Observes touches on a live pet surface without consuming any of them.
 *
 * The listener is installed on the renderer view, below the care overlay and the diagnostics
 * panel. It returns false on every event, never calls `requestDisallowInterceptTouchEvent`, and
 * never forwards anything to the renderer: the native view and the WebView page still receive
 * the exact MotionEvent stream they had before. It only classifies the pointer on DOWN and MOVE
 * using the same painted masks and camera fit as the renderer, and asks for one head pet per
 * single-finger gesture.
 *
 * [ready] gates the trigger on a live frame. The native view's readiness is true only after its
 * first frame and only while resumed, not failed and not disposed; the offline holder is ready
 * only after its page reports a full frame and while it is not paused. Removing this callback
 * does not affect rendering or the underlying touch gestures.
 */
internal class MeraPetHeadTouchDetector(
    private val ready: () -> Boolean,
    private val geometry: (width: Int, height: Int) -> MeraPetTouchGeometry?,
    private val onHeadPet: () -> Unit,
) : View.OnTouchListener {
    private val tracker = MeraPetHeadTouchTracker()
    private var cachedWidth = -1
    private var cachedHeight = -1
    private var cachedGeometry: MeraPetTouchGeometry? = null

    fun reset() = tracker.reset()

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> MeraPetTouchAction.DOWN
            MotionEvent.ACTION_MOVE -> MeraPetTouchAction.MOVE
            MotionEvent.ACTION_UP -> MeraPetTouchAction.UP
            MotionEvent.ACTION_CANCEL -> MeraPetTouchAction.CANCEL
            else -> MeraPetTouchAction.OTHER
        }
        val pet = tracker.observe(
            enabled = ready(),
            action = action,
            pointerCount = event.pointerCount,
        ) {
            geometryFor(view)?.zoneAt(event.getX(0).toDouble(), event.getY(0).toDouble())
                ?: MeraPetZone.NONE
        }
        if (pet) onHeadPet()
        return false
    }

    /**
     * Geometry changes only when the view's layout size changes, so a stroke does not refit the
     * camera on every MOVE. A density change on the same layout size is a configuration change
     * that recreates the view; the native camera itself only refits on a surface size change.
     */
    private fun geometryFor(view: View): MeraPetTouchGeometry? {
        if (cachedGeometry == null || cachedWidth != view.width || cachedHeight != view.height) {
            cachedWidth = view.width
            cachedHeight = view.height
            cachedGeometry = geometry(view.width, view.height)
        }
        return cachedGeometry
    }
}
