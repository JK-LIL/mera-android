package io.github.nanomuse.ui.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Choreographer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val EGL_OPENGL_ES3_BIT_KHR = 0x40
private const val DIAGNOSTIC_INTERVAL_NANOS = 250_000_000L

/**
 * Owns the EGL/GLES 3 thread and every call into [MeraNative]. Commands are posted to a
 * HandlerThread; frames are driven by that thread's Choreographer. Normal teardown stops the
 * frame loop without reporting failure; only an error while [setExpected] is active and the
 * generation is current reaches [onFailure].
 *
 * The generation token is owned by the view: when a surface is destroyed, the activity stops or
 * the host times out, the view advances it and marks the previous session inactive. In-flight
 * work from the old generation is ignored instead of being mistaken for a renderer failure.
 */
internal class MeraNativeRenderer(
    context: Context,
    private val onFirstFrame: (generation: Int) -> Unit,
    private val onFailure: (generation: Int, reason: String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val thread = HandlerThread("MeraPetGL").apply { start() }
    private val handler = Handler(thread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tracker = MeraPetPerformanceTracker()
    private val _performance = MutableStateFlow(tracker.snapshot(""))
    val performance: StateFlow<MeraPetPerformance> = _performance.asStateFlow()

    @Volatile private var disposed = false
    @Volatile private var diagnosticsEnabled = false
    @Volatile private var expected = false
    @Volatile private var expectedGeneration = -1

    // GL-thread state.
    private var eglDisplay: EGLDisplay? = null
    private var eglInitialized = false
    private var eglContext: EGLContext? = null
    private var eglSurface: EGLSurface? = null
    private var engineHandle = 0L
    private var sessionSurface: SurfaceTexture? = null
    private var sessionGeneration = -1
    private var failedGeneration = -1
    private var width = 0
    private var height = 0
    private var density = 1f
    private var rendering = false
    private var choreographer: Choreographer? = null
    private var frameScheduler: MeraFrameScheduler? = null
    private var sessionFirstFrame = false
    private var glInfo = ""
    private var lastPublishNanos = 0L

    private var touchDown = false
    private var touchX = 0f
    private var touchY = 0f
    private val metrics = LongArray(4)

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        onFrame(frameTimeNanos)
    }

    /**
     * Mark the current generation active or inactive. Called on the main thread before the
     * matching start, pause or stop command is posted. Inactive generations never draw, create
     * or report failures.
     */
    fun setExpected(generation: Int, active: Boolean) {
        if (disposed) return
        if (active) {
            expected = false
            expectedGeneration = generation
            expected = true
        } else if (generation < 0 || generation == expectedGeneration) {
            expected = false
        }
    }

    fun start(generation: Int, surface: SurfaceTexture, width: Int, height: Int, density: Float) {
        if (disposed) return
        handler.post { ensureSession(generation, surface, width, height, density) }
    }

    fun resize(surface: SurfaceTexture, width: Int, height: Int, density: Float) {
        if (disposed) return
        handler.post { resizeSession(surface, width, height, density) }
    }

    fun pause() {
        if (disposed) return
        handler.post { pauseRendering() }
    }

    fun stop() {
        if (disposed) return
        handler.post { stopSessionInternal() }
    }

    /** Stop a session and release the SurfaceTexture after EGL has let go of it. */
    fun releaseSurface(surface: SurfaceTexture) {
        if (disposed) {
            runCatching { surface.release() }
            return
        }
        handler.post { releaseSurfaceAndStop(surface) }
    }

    fun touch(action: Int, x: Float, y: Float, eventTimeNanos: Long) {
        if (disposed) return
        handler.post { handleTouch(action, x, y, eventTimeNanos) }
    }

    /**
     * The view collects the state flow only while its panel is visible. Publishing is gated here
     * so a closed panel causes no per-frame StateFlow writes or Compose work.
     */
    fun setDiagnosticsVisible(visible: Boolean) {
        if (disposed) return
        val changed = diagnosticsEnabled != visible
        diagnosticsEnabled = visible
        if (!visible) {
            // Swap timing is only collected while the panel is open; do not show a sample from
            // an earlier panel session when it opens again.
            if (changed) handler.post { tracker.clearSwapSample() }
        } else if (changed) {
            handler.post { publishSnapshot(force = true) }
        }
    }

    /**
     * Final teardown for the view. All earlier commands run first; the thread then exits. The
     * SurfaceTexture, when present, is released only after the EGL surface has been destroyed.
     */
    fun shutdown(releaseSurface: SurfaceTexture?) {
        if (disposed) return
        disposed = true
        expected = false
        handler.post {
            stopSessionInternal()
            if (releaseSurface != null) runCatching { releaseSurface.release() }
            Looper.myLooper()?.quitSafely()
        }
    }

    private fun shouldRun(generation: Int): Boolean =
        !disposed && expected && generation == expectedGeneration && generation != failedGeneration

    private fun ensureSession(
        generation: Int,
        surface: SurfaceTexture,
        viewWidth: Int,
        viewHeight: Int,
        viewDensity: Float,
    ) {
        if (disposed || !shouldRun(generation)) return

        if (engineHandle != 0L && sessionSurface === surface) {
            if (sessionGeneration != generation) {
                stopSessionInternal()
            } else {
                resizeEngine(viewWidth, viewHeight, viewDensity, generation)
                startRendering(generation)
                return
            }
        }

        if (engineHandle != 0L || eglDisplay != null || eglContext != null || eglSurface != null) {
            stopSessionInternal()
        }

        val ready = try {
            createSession(surface, viewWidth, viewHeight, viewDensity)
        } catch (_: Throwable) {
            false
        }
        if (!ready) {
            val report = shouldRun(generation)
            stopSessionInternal()
            if (report) failSession(generation, "init")
            return
        }

        sessionGeneration = generation
        sessionFirstFrame = false
        lastPublishNanos = 0L
        glInfo = queryGlInfo()
        tracker.reset()
        publishSnapshot()
        startRendering(generation)
    }

    private fun createSession(
        surface: SurfaceTexture,
        viewWidth: Int,
        viewHeight: Int,
        viewDensity: Float,
    ): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return false
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == null || display == EGL14.EGL_NO_DISPLAY) return false
        eglDisplay = display
        val versions = IntArray(2)
        if (!EGL14.eglInitialize(display, versions, 0, versions, 1)) return false
        eglInitialized = true

        val config = chooseConfig(display) ?: return false
        val surfaceAttrs = intArrayOf(EGL14.EGL_NONE)
        val windowSurface = EGL14.eglCreateWindowSurface(
            display,
            config,
            surface,
            surfaceAttrs,
            0,
        )
        if (windowSurface == null || windowSurface == EGL14.EGL_NO_SURFACE) return false
        eglSurface = windowSurface
        sessionSurface = surface

        val contextAttrs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE,
        )
        val glContext = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            contextAttrs,
            0,
        )
        if (glContext == null || glContext == EGL14.EGL_NO_CONTEXT) return false
        eglContext = glContext
        if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, glContext)) return false

        width = viewWidth
        height = viewHeight
        density = viewDensity

        val handle = try {
            MeraNative.create()
        } catch (_: Throwable) {
            0L
        }
        if (handle == 0L) return false
        engineHandle = handle

        val names = try {
            MeraNative.textureNames(handle)
        } catch (_: Throwable) {
            null
        } ?: return false
        if (names.isEmpty()) return false

        for (index in names.indices) {
            val path = names[index]
            if (!meraTextureAssetPathAllowed(path)) return false
            val bitmap = decodeAsset(path) ?: return false
            try {
                val uploaded = try {
                    MeraNative.upload(handle, index, bitmap)
                } catch (_: Throwable) {
                    false
                }
                if (!uploaded) return false
            } finally {
                bitmap.recycle()
            }
        }

        try {
            MeraNative.resize(handle, width, height, density)
        } catch (_: Throwable) {
            return false
        }
        return true
    }

    private fun chooseConfig(display: EGLDisplay): EGLConfig? {
        val base = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val candidates = listOf(
            base,
            base.dropLast(1).toIntArray() + intArrayOf(EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_NONE),
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        for (attributes in candidates) {
            if (EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0) {
                configs[0]?.let { return it }
            }
        }
        return null
    }

    private fun decodeAsset(path: String): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = true
            inDither = false
        }
        return appContext.assets.open(path).use { input ->
            BitmapFactory.decodeStream(input, null, options)
        }
    }

    private fun queryGlInfo(): String = buildString {
        fun appendPart(value: String?) {
            if (value.isNullOrBlank()) return
            if (isNotEmpty()) append(", ")
            append(value)
        }
        appendPart(try { GLES20.glGetString(GLES20.GL_RENDERER) } catch (_: Throwable) { null })
        appendPart(try { GLES20.glGetString(GLES20.GL_VENDOR) } catch (_: Throwable) { null })
        appendPart(try { GLES20.glGetString(GLES20.GL_VERSION) } catch (_: Throwable) { null })
        appendPart(
            try {
                val display = eglDisplay
                if (display == null) null
                else EGL14.eglQueryString(display, EGL14.EGL_VERSION)?.let { "EGL $it" }
            } catch (_: Throwable) {
                null
            }
        )
    }

    private fun resizeSession(surface: SurfaceTexture, viewWidth: Int, viewHeight: Int, viewDensity: Float) {
        if (disposed || engineHandle == 0L || sessionSurface !== surface) return
        resizeEngine(viewWidth, viewHeight, viewDensity, sessionGeneration)
    }

    private fun resizeEngine(
        viewWidth: Int,
        viewHeight: Int,
        viewDensity: Float,
        generation: Int,
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        width = viewWidth
        height = viewHeight
        density = viewDensity
        if (engineHandle == 0L) return
        try {
            MeraNative.resize(engineHandle, width, height, density)
        } catch (_: Throwable) {
            failSession(generation, "resize")
        }
    }

    private fun startRendering(generation: Int) {
        if (disposed || !shouldRun(generation) || engineHandle == 0L || sessionGeneration != generation) {
            return
        }
        val display = eglDisplay ?: return
        val surface = eglSurface ?: return
        val context = eglContext ?: return
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            failSession(generation, "egl")
            return
        }
        rendering = true
        scheduleFrame(generation)
    }

    private fun scheduleFrame(generation: Int) {
        if (!rendering || disposed || !shouldRun(generation)) return
        val choreographer = choreographer ?: Choreographer.getInstance().also { choreographer = it }
        val scheduler = frameScheduler ?: MeraFrameScheduler(
            post = { choreographer.postFrameCallback(frameCallback) },
            remove = { runCatching { choreographer.removeFrameCallback(frameCallback) } },
        ).also { frameScheduler = it }
        scheduler.schedule(generation)
    }

    private fun removeFrameCallback() {
        frameScheduler?.cancel()
    }

    private fun onFrame(frameTimeNanos: Long) {
        val generation = frameScheduler?.take() ?: return
        if (generation < 0) return
        val display = eglDisplay
        val surface = eglSurface
        if (!rendering || disposed || !shouldRun(generation) || engineHandle == 0L ||
            display == null || surface == null
        ) return

        // Register the next callback before drawing and swapping. eglSwapBuffers can wait for
        // a free buffer under backpressure, and a callback registered after that wait can miss
        // the next vsync. The scheduler keeps one callback pending; failSession, pause and
        // teardown cancel it through removeFrameCallback.
        scheduleFrame(generation)

        val collectSwap = diagnosticsEnabled
        val drawn = try {
            MeraNative.draw(engineHandle, frameTimeNanos, metrics)
        } catch (_: Throwable) {
            false
        }
        if (!drawn) {
            failSession(generation, "draw")
            return
        }
        val swapStart = if (collectSwap) System.nanoTime() else 0L
        val presented = try {
            EGL14.eglSwapBuffers(display, surface)
        } catch (_: Throwable) {
            false
        }
        if (!presented) {
            failSession(generation, "present")
            return
        }
        if (collectSwap) {
            // CPU wall time of the swap call, including any BufferQueue wait. Not a GPU timer.
            tracker.onSwap(System.nanoTime() - swapStart)
        }

        if (!sessionFirstFrame) {
            sessionFirstFrame = true
            val delivered = generation
            mainHandler.post {
                if (!disposed) onFirstFrame(delivered)
            }
        }

        tracker.onFrame(
            frameTimeNanos = frameTimeNanos,
            simulationNanos = metrics[0],
            glSubmitNanos = metrics[1],
            simulationSteps = metrics[2],
            drawCalls = metrics[3],
        )
        if (diagnosticsEnabled &&
            (lastPublishNanos == 0L || frameTimeNanos - lastPublishNanos >= DIAGNOSTIC_INTERVAL_NANOS)
        ) {
            lastPublishNanos = frameTimeNanos
            publishSnapshot()
        }
    }

    private fun handleTouch(action: Int, x: Float, y: Float, eventTimeNanos: Long) {
        val generation = sessionGeneration
        if (engineHandle == 0L || !shouldRun(generation)) return
        val accepted = try {
            MeraNative.touch(engineHandle, action, x, y, eventTimeNanos)
            true
        } catch (_: Throwable) {
            false
        }
        if (!accepted) {
            failSession(generation, "touch")
            return
        }
        touchDown = when (action) {
            0 -> true
            1, 3 -> false
            else -> touchDown
        }
        touchX = x
        touchY = y
        if (action != 3) {
            tracker.onTouchForwarded(System.nanoTime() - eventTimeNanos)
        }
    }

    private fun pauseRendering() {
        removeFrameCallback()
        rendering = false
        cancelTouchOnGl()
        tracker.clearFrameWindow()
        publishSnapshot()
    }

    private fun cancelTouchOnGl() {
        if (!touchDown) return
        touchDown = false
        if (engineHandle != 0L) {
            runCatching { MeraNative.touch(engineHandle, 3, touchX, touchY, System.nanoTime()) }
        }
    }

    private fun releaseSurfaceAndStop(surface: SurfaceTexture) {
        if (sessionSurface === surface) stopSessionInternal()
        runCatching { surface.release() }
    }

    private fun failSession(generation: Int, reason: String) {
        if (!shouldRun(generation)) return
        failedGeneration = generation
        stopSessionInternal()
        mainHandler.post {
            if (!disposed) onFailure(generation, reason)
        }
    }

    private fun stopSessionInternal() {
        removeFrameCallback()
        rendering = false
        cancelTouchOnGl()
        val display = eglDisplay
        if (engineHandle != 0L) {
            val handle = engineHandle
            engineHandle = 0L
            // Renderer destruction releases GL objects. Make the session context current again
            // when possible, including after a failed make-current path.
            val surface = eglSurface
            val context = eglContext
            if (display != null && surface != null && context != null) {
                runCatching { EGL14.eglMakeCurrent(display, surface, surface, context) }
            }
            runCatching { MeraNative.destroy(handle) }
        }
        if (display != null) {
            val surface = eglSurface
            val context = eglContext
            if (surface != null || context != null) {
                runCatching {
                    EGL14.eglMakeCurrent(
                        display,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                }
            }
            if (surface != null) {
                runCatching { EGL14.eglDestroySurface(display, surface) }
            }
            if (context != null) {
                runCatching { EGL14.eglDestroyContext(display, context) }
            }
            runCatching { EGL14.eglReleaseThread() }
            if (eglInitialized) {
                runCatching { EGL14.eglTerminate(display) }
                eglInitialized = false
            }
        }
        eglDisplay = null
        eglContext = null
        eglSurface = null
        sessionSurface = null
        sessionGeneration = -1
        sessionFirstFrame = false
        glInfo = ""
        tracker.reset()
        lastPublishNanos = 0L
        publishSnapshot()
    }

    private fun publishSnapshot(force: Boolean = false) {
        if (!force && !diagnosticsEnabled) return
        _performance.value = tracker.snapshot(glInfo)
    }
}
