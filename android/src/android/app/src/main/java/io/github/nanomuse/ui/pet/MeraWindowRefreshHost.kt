package io.github.nanomuse.ui.pet

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.Window
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * One writer for the main window, not a per-destination refresh preference. Touch/route pulses
 * bridge transitions; explicit motion owners cover flings, IME animation and the native pet.
 * Idle hands control back to the system. Never forces a mode id or changes display resolution.
 */
internal class MeraWindowRefreshHost(private val activity: Activity) : LifecycleEventObserver {
    private val window get() = activity.window
    private val handler = Handler(Looper.getMainLooper())
    private val policy = MeraRefreshPolicy()
    private val power = activity.getSystemService(PowerManager::class.java)
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private var target: MeraRefreshTarget? = null
    private var applied: MeraRefreshTarget? = null
    private var savedViewRate: Float? = null
    private var closed = false
    private val expiry = Runnable { update() }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshDisplay(force = true)
        override fun onDisplayRemoved(displayId: Int) = refreshDisplay(force = true)
        override fun onDisplayChanged(displayId: Int) = refreshDisplay(force = true)
    }
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            policy.powerSave = power?.isPowerSaveMode == true
            if (policy.powerSave) policy.clearInteraction()
            update()
        }
    }
    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshDisplay() }

    init {
        hosts[window] = WeakReference(this)
        policy.powerSave = power?.isPowerSaveMode == true
        displays?.registerDisplayListener(displayListener, handler)
        activity.registerReceiver(powerReceiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        window.decorView.addOnLayoutChangeListener(layoutListener)
    }

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_RESUME -> resume()
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> pause()
            Lifecycle.Event.ON_DESTROY -> close()
            else -> Unit
        }
    }

    private fun resume() {
        policy.resumed = true
        policy.powerSave = power?.isPowerSaveMode == true
        refreshDisplay(force = true)
        pulse()
    }

    private fun pause() {
        policy.resumed = false
        policy.clearInteraction()
        update()
    }

    fun onTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { policy.touching = true; pulse() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { policy.touching = false; pulse() }
        }
    }

    fun pulse() {
        if (closed) return
        policy.pulse(SystemClock.uptimeMillis())
        update()
    }

    fun addMotionOwner() {
        if (closed) return
        policy.motionOwners++
        update()
    }

    fun removeMotionOwner() {
        if (closed) return
        policy.motionOwners = (policy.motionOwners - 1).coerceAtLeast(0)
        // Tail covers rebound and a navigation destination replacing its source's composition.
        pulse()
    }

    private fun refreshDisplay(force: Boolean = false) {
        if (closed) return
        val display = window.decorView.display
        val mode = display?.mode
        if (!force && target?.let {
                it.displayId == display?.displayId && it.width == mode?.physicalWidth && it.height == mode?.physicalHeight
            } == true) return
        val next = if (display != null && mode != null) meraRefreshTarget(
            display.displayId, mode.physicalWidth, mode.physicalHeight,
            display.supportedModes.map {
                MeraRefreshMode(it.refreshRate, it.physicalWidth, it.physicalHeight)
            },
        ) else null
        if (target == next) return // includes self-triggered 60/120 mode-change callbacks
        target = next
        update()
    }

    private fun update() {
        handler.removeCallbacks(expiry)
        val now = SystemClock.uptimeMillis()
        val wanted = target?.takeIf { !closed && policy.wantsHigh(now) && it.hz != null }
        if (applied != wanted) {
            release()
            if (wanted != null && meraWindowRefreshes.acquire(window, requireNotNull(wanted.hz))) {
                applied = wanted
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    try {
                        savedViewRate = window.decorView.requestedFrameRate
                        window.decorView.requestedFrameRate = requireNotNull(wanted.hz)
                    } catch (_: RuntimeException) { savedViewRate = null }
                }
            }
        }
        policy.expiry(now)?.let { handler.postAtTime(expiry, it) }
    }

    private fun release() {
        val previous = applied ?: return
        applied = null
        meraWindowRefreshes.release(window)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                if (window.decorView.requestedFrameRate == previous.hz) {
                    window.decorView.requestedFrameRate = savedViewRate
                        ?: View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE
                }
            } catch (_: RuntimeException) { /* detached */ }
        }
        savedViewRate = null
    }

    fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacks(expiry)
        release()
        displays?.unregisterDisplayListener(displayListener)
        activity.unregisterReceiver(powerReceiver)
        window.decorView.removeOnLayoutChangeListener(layoutListener)
        if (find(window) === this) hosts.remove(window)
    }

    companion object {
        private val hosts = WeakHashMap<Window, WeakReference<MeraWindowRefreshHost>>()
        fun find(window: Window): MeraWindowRefreshHost? = hosts[window]?.get()

        fun pulse(context: Context) {
            var hostContext = context
            while (hostContext is android.content.ContextWrapper && hostContext !is Activity) {
                hostContext = hostContext.baseContext
            }
            (hostContext as? Activity)?.window?.let { find(it)?.pulse() }
        }
    }
}
