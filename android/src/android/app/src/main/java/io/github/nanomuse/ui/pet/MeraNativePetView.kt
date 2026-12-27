package io.github.nanomuse.ui.pet

import android.content.Context
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.TextureView
import android.view.Window
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.StateFlow

private const val NATIVE_READY_TIMEOUT_MS = 10_000L
private const val TAG = "MeraPet"

/**
 * Transparent full-stage native pet. The Compose gradient stays behind the TextureView; the
 * engine renders premultiplied RGBA into an alpha-enabled EGL window and [isOpaque] false lets
 * the background show through. Until the first presented frame the surface has nothing to show,
 * so slow startup leaves the native base visible rather than a white or black rectangle.
 *
 * All renderer calls happen on [MeraNativeRenderer]'s GL thread. This class only translates the
 * View lifecycle, surfaces and single-finger gestures into commands for that thread.
 */
internal class MeraNativePetView(
    context: Context,
    private val lifecycleOwner: LifecycleOwner,
    window: Window?,
    private val awaitTextureFrame: Boolean = false,
) : TextureView(context), TextureView.SurfaceTextureListener, LifecycleEventObserver {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refresh = MeraDisplayRefresh(window, this)
    private val renderer = MeraNativeRenderer(
        context = context,
        onFirstFrame = { generation -> deliverFirstFrame(generation) },
        onFailure = { generation, reason -> deliverFailure(generation, reason) },
    )

    val performance: StateFlow<MeraPetPerformance> get() = renderer.performance

    private val cadence = MeraTextureCadence()
    private var showDiagnostics = false
    var updatesPerSecond: Double? = null
        private set

    /**
     * A presented frame exists for the current surface and the view can still receive touches.
     * Resuming keeps the last presented frame, so pause does not discard `ready` and the next
     * surface still has to present its own first frame before this becomes true again.
     */
    internal val touchReady: Boolean
        get() = ready && interactionEnabled && textureVisible && hostResumed && !disposed && !failed

    var onReady: (() -> Unit)? = null
    var onFailed: ((String) -> Unit)? = null

    private var disposed = false
    private var failed = false
    private var hostResumed = false
    private var ready = false
    private var sessionGeneration = 0
    private var frameSubmitted = false
    private var textureUpdated = false
    private var previousTextureTimestamp = 0L
    private var interactionEnabled = true
    private var textureVisible = true
    private val hiddenTexturePaint by lazy { Paint().apply { alpha = 0 } }
    private var headTouchDetector: MeraPetHeadTouchDetector? = null

    private var ownedSurface: SurfaceTexture? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var timeoutArmed = false

    private var touchActive = false
    private var activePointerId = -1
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val readyTimeout = Runnable {
        timeoutArmed = false
        if (!disposed && !failed && !ready && hostResumed) {
            failNative("timeout")
        }
    }

    init {
        // No background drawable on purpose: the TextureView composites transparent pixels
        // between the Compose base and the native pet. Hiding it with alpha 0 would let the
        // framework skip drawing it, so the view stays visible to the render tree.
        isOpaque = false
        surfaceTextureListener = this
        lifecycleOwner.lifecycle.addObserver(this)
        hostResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (hostResumed) {
            refresh.acquire()
            armReadyTimeout()
        }
    }

    /** The performance panel subscribes only while it is visible. */
    fun setDiagnosticsVisible(visible: Boolean) {
        if (disposed) return
        if (showDiagnostics == visible) return
        showDiagnostics = visible
        resetCadence()
        renderer.setDiagnosticsVisible(visible)
    }

    /** Keep acquiring buffers while only the transition image is visible. */
    fun setTransitionVisibility(visible: Boolean) {
        if (disposed || textureVisible == visible) return
        textureVisible = visible
        // View.alpha=0 can skip View.draw, where TextureView applies buffer updates.
        // The layer paint controls compositing without hiding the view from the draw pass.
        setLayerPaint(if (visible) null else hiddenTexturePaint)
    }

    fun setInteractionEnabled(enabled: Boolean) {
        if (disposed || interactionEnabled == enabled) return
        interactionEnabled = enabled
        if (!enabled) {
            headTouchDetector?.reset()
            if (touchActive) cancelGesture(lastTouchX, lastTouchY, SystemClock.uptimeMillis())
        }
    }

    fun observeHeadPet(onHeadPet: () -> Unit) {
        val detector = MeraPetHeadTouchDetector(
            ready = { touchReady },
            geometry = MeraPetTouchGeometry::forNative,
            onHeadPet = onHeadPet,
        )
        headTouchDetector = detector
        setOnTouchListener(detector)
    }

    /** Stop the thread renderer before the view leaves the composition. */
    fun dispose() {
        if (disposed) return
        disposed = true
        lifecycleOwner.lifecycle.removeObserver(this)
        cancelReadyTimeout()
        resetGestureState()
        refresh.restore()
        val oldGeneration = sessionGeneration
        renderer.setExpected(oldGeneration, false)
        sessionGeneration = oldGeneration + 1
        val surface = ownedSurface
        ownedSurface = null
        onReady = null
        onFailed = null
        renderer.shutdown(surface)
    }

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        if (disposed) return
        when (event) {
            Lifecycle.Event.ON_RESUME -> {
                if (failed) return
                hostResumed = true
                refresh.acquire()
                armReadyTimeout()
                val surface = ownedSurface ?: return
                renderer.setExpected(sessionGeneration, true)
                if (awaitTextureFrame) finishFirstFrame()
                startSurface(surface)
            }
            Lifecycle.Event.ON_PAUSE -> {
                hostResumed = false
                resetCadence()
                renderer.setExpected(sessionGeneration, false)
                cancelReadyTimeout()
                resetGestureState()
                renderer.pause()
                refresh.restore()
            }
            Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                hostResumed = false
                resetCadence()
                timeoutArmed = false
                mainHandler.removeCallbacks(readyTimeout)
                resetGestureState()
                refresh.restore()
                abandonSession()
            }
            else -> Unit
        }
    }

    /**
     * A new SurfaceTexture begins a fresh renderer generation. The first-frame deadline is not
     * extended, so a surface that never arrives still ends in the WebView fallback.
     */
    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (disposed || failed) return
        resetGestureState()
        val oldGeneration = sessionGeneration
        renderer.setExpected(oldGeneration, false)
        sessionGeneration = oldGeneration + 1
        ownedSurface = surface
        resetCadence()
        surfaceWidth = width
        surfaceHeight = height
        resetFirstFrame()
        if (hostResumed) {
            renderer.setExpected(sessionGeneration, true)
            armReadyTimeout()
            startSurface(surface)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (disposed || ownedSurface !== surface) return
        surfaceWidth = width
        surfaceHeight = height
        renderer.resize(surface, width, height, resources.displayMetrics.density)
    }

    /**
     * The renderer destroys its EGL surface on the GL thread, then releases this SurfaceTexture
     * itself after EGL has let go. Returning false gives the view's listener ownership of the
     * SurfaceTexture for that short hand-off.
     */
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        if (disposed) return false
        if (ownedSurface === surface) {
            resetGestureState()
            val oldGeneration = sessionGeneration
            renderer.setExpected(oldGeneration, false)
            sessionGeneration = oldGeneration + 1
            ownedSurface = null
            resetFirstFrame()
            if (hostResumed) armReadyTimeout()
        }
        renderer.releaseSurface(surface)
        return false
    }

    private fun resetCadence() {
        cadence.reset()
        updatesPerSecond = null
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (!hostResumed || surface !== ownedSurface || disposed || failed) return
        if (awaitTextureFrame && !ready && surface.timestamp != previousTextureTimestamp) {
            textureUpdated = true
            finishFirstFrame()
        }
        if (showDiagnostics) cadence.update(System.nanoTime())?.let { updatesPerSecond = it }
    }

    /**
     * Single-finger forwarding only. A second finger cancels the current gesture once and the
     * rest of that multi-touch stream is ignored until the next ACTION_DOWN. Coordinates are the
     * TextureView's pixels, which are the EGL surface pixels; times use the same monotonic base
     * as Choreographer's frameTimeNanos.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (disposed || failed || !interactionEnabled || (awaitTextureFrame && !touchReady)) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (touchActive) {
                    dispatchTouch(3, lastTouchX, lastTouchY, event.eventTime * 1_000_000L)
                }
                touchActive = true
                activePointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                requestUnbufferedDispatch(event)
                dispatchTouch(0, event.getX(0), event.getY(0), event.eventTime * 1_000_000L)
            }
            else -> {
                if (!touchActive) return true
                if (event.pointerCount > 1) {
                    val index = event.findPointerIndex(activePointerId).coerceAtLeast(0)
                    cancelGesture(event.getX(index), event.getY(index), event.eventTime)
                    return true
                }
                val index = event.findPointerIndex(activePointerId)
                if (index < 0) {
                    cancelGesture(lastTouchX, lastTouchY, event.eventTime)
                    return true
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        dispatchTouch(2, event.getX(index), event.getY(index), event.eventTime * 1_000_000L)
                    }
                    MotionEvent.ACTION_UP -> {
                        dispatchTouch(1, event.getX(index), event.getY(index), event.eventTime * 1_000_000L)
                        finishGesture()
                        parent?.requestDisallowInterceptTouchEvent(false)
                        performClick()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        dispatchTouch(3, event.getX(index), event.getY(index), event.eventTime * 1_000_000L)
                        finishGesture()
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
            }
        }
        return true
    }

    private fun cancelGesture(x: Float, y: Float, eventTimeMillis: Long) {
        dispatchTouch(3, x, y, eventTimeMillis * 1_000_000L)
        finishGesture()
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun finishGesture() {
        touchActive = false
        activePointerId = -1
    }

    private fun resetGestureState() {
        touchActive = false
        activePointerId = -1
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun dispatchTouch(action: Int, x: Float, y: Float, timeNanos: Long) {
        lastTouchX = x
        lastTouchY = y
        renderer.touch(action, x, y, timeNanos)
    }

    private fun startSurface(surface: SurfaceTexture) {
        renderer.start(
            generation = sessionGeneration,
            surface = surface,
            width = surfaceWidth,
            height = surfaceHeight,
            density = resources.displayMetrics.density,
        )
    }

    private fun armReadyTimeout() {
        if (timeoutArmed || ready || disposed || failed || !hostResumed) return
        timeoutArmed = true
        mainHandler.postDelayed(readyTimeout, NATIVE_READY_TIMEOUT_MS)
    }

    private fun cancelReadyTimeout() {
        timeoutArmed = false
        mainHandler.removeCallbacks(readyTimeout)
    }

    /** Called on the main thread after the GL thread has submitted its first frame. */
    private fun deliverFirstFrame(generation: Int) {
        if (disposed || failed || generation != sessionGeneration || ownedSurface == null) return
        frameSubmitted = true
        finishFirstFrame()
    }

    private fun finishFirstFrame() {
        if (ready || !frameSubmitted || (awaitTextureFrame && (!hostResumed || !textureUpdated))) return
        ready = true
        cancelReadyTimeout()
        onReady?.invoke()
    }

    private fun resetFirstFrame() {
        ready = false
        frameSubmitted = false
        textureUpdated = false
        if (awaitTextureFrame) previousTextureTimestamp = ownedSurface?.timestamp ?: 0L
    }

    private fun deliverFailure(generation: Int, reason: String) {
        if (disposed || failed || generation != sessionGeneration) return
        failNative(reason)
    }

    private fun failNative(reason: String) {
        if (disposed || failed) return
        failed = true
        ready = false
        cancelReadyTimeout()
        resetGestureState()
        renderer.setExpected(sessionGeneration, false)
        renderer.pause()
        Log.w(TAG, "Native pet unavailable: $reason")
        onFailed?.invoke(reason)
    }

    /** Lifecycle stop or view teardown: destroy EGL and engine, keep the surface for reuse. */
    private fun abandonSession() {
        val oldGeneration = sessionGeneration
        renderer.setExpected(oldGeneration, false)
        sessionGeneration = oldGeneration + 1
        resetFirstFrame()
        renderer.stop()
    }
}
