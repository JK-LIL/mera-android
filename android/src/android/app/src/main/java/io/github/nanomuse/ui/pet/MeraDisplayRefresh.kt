package io.github.nanomuse.ui.pet

import android.os.Build
import android.view.View
import android.view.Window

internal data class MeraRefreshMode(val refreshRate: Float)

/**
 * Highest display mode rate worth requesting while the native pet is on screen. A panel whose
 * modes all run at 60 Hz or slower needs no mode request, so returns null.
 */
internal fun meraHighRefreshRate(modes: List<MeraRefreshMode>): Float? {
    val highest = modes.maxOfOrNull { it.refreshRate } ?: return null
    return highest.takeIf { it > 60f }
}

/**
 * Temporarily asks the window for the panel's highest refresh rate and puts the previous
 * preference back when the native host pauses, stops or is replaced by the WebView fallback.
 * Android 15 and newer also vote through the view's own requested frame rate, which is the
 * adaptive-refresh path there; older versions keep the window preference.
 */
internal class MeraDisplayRefresh(
    private val window: Window?,
    private val view: View?,
) {
    private var windowApplied = false
    private var viewVoteApplied = false
    private var savedPreferredRefreshRate = 0f

    fun acquire() {
        // LifecycleRegistry.addObserver can deliver ON_RESUME immediately; the init block also
        // calls acquire. Re-entering here must not overwrite the saved original preference.
        if (windowApplied || viewVoteApplied) return
        val window = window ?: return
        val display = window.windowManager.defaultDisplay
        val target = meraHighRefreshRate(
            display.supportedModes.map { MeraRefreshMode(it.refreshRate) }
        ) ?: return

        try {
            val attrs = window.attributes
            savedPreferredRefreshRate = attrs.preferredRefreshRate
            attrs.preferredRefreshRate = target
            window.attributes = attrs
            windowApplied = true
        } catch (_: RuntimeException) {
            windowApplied = false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val targetView = view ?: return
            try {
                targetView.requestedFrameRate = target
                viewVoteApplied = true
            } catch (_: RuntimeException) {
                viewVoteApplied = false
            }
        }
    }

    fun restore() {
        if (windowApplied) {
            windowApplied = false
            window?.let { window ->
                try {
                    val attrs = window.attributes
                    if (attrs.preferredRefreshRate != savedPreferredRefreshRate) {
                        attrs.preferredRefreshRate = savedPreferredRefreshRate
                        window.attributes = attrs
                    }
                } catch (_: RuntimeException) {
                    // The window is already going away; there is nothing left to restore.
                }
            }
        }
        if (viewVoteApplied) {
            viewVoteApplied = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                try {
                    view?.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
                } catch (_: RuntimeException) {
                    // The view is already detached.
                }
            }
        }
    }
}
