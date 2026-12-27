package io.github.nanomuse.ui.pet

import android.os.Build
import android.view.View
import android.view.Window
import java.util.WeakHashMap

internal data class MeraRefreshMode(val refreshRate: Float, val width: Int = 0, val height: Int = 0)

/**
 * Highest display mode rate worth requesting while the native pet is on screen. A panel whose
 * modes all run at 60 Hz or slower needs no mode request, so returns null.
 */
internal fun meraHighRefreshRate(modes: List<MeraRefreshMode>): Float? {
    val highest = modes.asSequence().map { it.refreshRate }.filter { it.isFinite() }.maxOrNull() ?: return null
    return highest.takeIf { it > 60f }
}

/**
 * Shares one window preference between the native pet and any other owner on the same window,
 * such as the chat's temporary scroll request on Android 14 and older. The first owner saves
 * the previous preference and applies the target; later owners only take a reference. The
 * saved value returns when the last owner releases, so overlapping lifecycles cannot restore
 * each other's value or leave a high rate behind after both have gone.
 *
 * Entries hold no reference to the window key, and the key is weak, so a window that is gone
 * without a release cannot keep itself alive through this table.
 */
internal class MeraWindowRefreshTable<K : Any>(
    private val read: (K) -> Float,
    private val write: (K, Float) -> Unit,
) {
    private class Entry(var owners: Int, val saved: Float, val target: Float)

    private val entries = WeakHashMap<K, Entry>()

    /**
     * Adds one owner for [key]. The first owner writes [target] and remembers the preference it
     * replaced. Returns false when the window could not be read or written, leaving no owner
     * behind to release later.
     */
    @Synchronized
    fun acquire(key: K, target: Float): Boolean {
        val existing = entries[key]
        if (existing != null) {
            existing.owners += 1
            return true
        }
        val saved = try {
            read(key)
        } catch (_: RuntimeException) {
            return false
        }
        if (saved != target) {
            try {
                write(key, target)
            } catch (_: RuntimeException) {
                return false
            }
        }
        entries[key] = Entry(owners = 1, saved = saved, target = target)
        return true
    }

    /**
     * Drops one owner. Only the last release writes, and only when the window still carries the
     * target this table applied: if another component changed the preference meanwhile, its
     * value is not ours to overwrite.
     */
    @Synchronized
    fun release(key: K) {
        val entry = entries[key] ?: return
        entry.owners -= 1
        if (entry.owners > 0) return
        entries.remove(key)
        if (entry.saved == entry.target) return
        try {
            if (read(key) == entry.target) write(key, entry.saved)
        } catch (_: RuntimeException) {
            // The window is already going away; there is nothing left to restore.
        }
    }

    @Synchronized
    fun ownerCount(key: K): Int = entries[key]?.owners ?: 0
}

internal val meraWindowRefreshes = MeraWindowRefreshTable<Window>(
    read = { window -> window.attributes.preferredRefreshRate },
    write = { window, value ->
        val attrs = window.attributes
        attrs.preferredRefreshRate = value
        window.attributes = attrs
    },
)

/**
 * Temporarily asks the window for the panel's highest refresh rate and puts the previous
 * preference back when the native host pauses, stops or is replaced by the WebView fallback.
 * Android 15 and newer also vote through the view's own requested frame rate, which is the
 * adaptive-refresh path there; older versions keep the window preference.
 *
 * The window preference is leased through [meraWindowRefreshes], so a chat scroll request and
 * the full-screen pet can overlap on one window without either restoring the other's value.
 */
internal class MeraDisplayRefresh(
    private val window: Window?,
    private val view: View?,
) {
    private var windowApplied = false
    private var viewVoteApplied = false
    private var host: MeraWindowRefreshHost? = null

    fun acquire() {
        // LifecycleRegistry.addObserver can deliver ON_RESUME immediately; the init block also
        // calls acquire. Re-entering here must not take a second lease.
        if (host != null || windowApplied || viewVoteApplied) return
        val window = window ?: return
        MeraWindowRefreshHost.find(window)?.let {
            host = it
            it.addMotionOwner()
            return
        }
        val display = window.decorView.display ?: return
        val mode = display.mode
        val target = meraHighRefreshRate(
            display.supportedModes.map { MeraRefreshMode(it.refreshRate, it.physicalWidth, it.physicalHeight) },
            mode.physicalWidth,
            mode.physicalHeight,
        ) ?: return

        windowApplied = meraWindowRefreshes.acquire(window, target)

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
        host?.let {
            host = null
            it.removeMotionOwner()
        }
        if (windowApplied) {
            windowApplied = false
            window?.let(meraWindowRefreshes::release)
        }
        if (viewVoteApplied) {
            viewVoteApplied = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                try {
                    // NO_PREFERENCE removes this view's vote entirely. DEFAULT is NaN, which
                    // AOSP View still classifies as NORMAL (60 Hz) in INTERMITTENT state.
                    view?.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE
                } catch (_: RuntimeException) {
                    // The view is already detached.
                }
            }
        }
    }
}
