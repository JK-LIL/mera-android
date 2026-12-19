package io.github.nanomuse.ui.pet

/**
 * Immutable data shown by the long-press renderer panel.
 *
 * [submitMs] is the engine's own GL submission time. [swapMs] is the wall-clock duration of the
 * last `eglSwapBuffers` call while the panel was open, including any wait for a free buffer; it
 * is null until such a sample exists and is not a GPU timer.
 */
internal data class MeraPetPerformance(
    val fps: Double = 0.0,
    val p95FrameMs: Double = 0.0,
    val simulationMs: Double = 0.0,
    val submitMs: Double = 0.0,
    val swapMs: Double? = null,
    val simulationSteps: Long = 0L,
    val drawCalls: Long = 0L,
    val touchEvents: Long = 0L,
    val touchDelayMs: Double = 0.0,
    val glInfo: String = "",
)

/**
 * Frame, engine and touch statistics for the native host. Used only on the GL thread, except
 * for [snapshot] values handed out through the view's StateFlow.
 *
 * FPS is measured over the latest [capacity] callback intervals after successful swaps. P95 is the
 * nearest-rank 95th percentile of those intervals in milliseconds.
 */
internal class MeraPetPerformanceTracker(private val capacity: Int = 120) {
    private val intervals = LongArray(capacity)
    private var intervalCount = 0
    private var nextInterval = 0
    private var hasLastFrame = false
    private var lastFrameNanos = 0L

    private var simulationNanos = 0L
    private var submitNanos = 0L
    private var simulationSteps = 0L
    private var drawCalls = 0L
    private var touchEvents = 0L
    private var touchDelayNanos = 0L
    private var swapNanos = 0L
    private var hasSwapSample = false

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    fun reset() {
        clearFrameWindow()
        simulationNanos = 0L
        submitNanos = 0L
        simulationSteps = 0L
        drawCalls = 0L
        touchEvents = 0L
        touchDelayNanos = 0L
    }

    fun clearFrameWindow() {
        intervalCount = 0
        nextInterval = 0
        hasLastFrame = false
        lastFrameNanos = 0L
        clearSwapSample()
    }

    fun onFrame(
        frameTimeNanos: Long,
        simulationNanos: Long,
        glSubmitNanos: Long,
        simulationSteps: Long,
        drawCalls: Long,
    ) {
        if (hasLastFrame) {
            val interval = frameTimeNanos - lastFrameNanos
            if (interval > 0L) {
                intervals[nextInterval] = interval
                nextInterval = (nextInterval + 1) % capacity
                if (intervalCount < capacity) intervalCount++
            }
        }
        hasLastFrame = true
        lastFrameNanos = frameTimeNanos
        this.simulationNanos = simulationNanos.coerceAtLeast(0L)
        this.submitNanos = glSubmitNanos.coerceAtLeast(0L)
        this.simulationSteps = simulationSteps.coerceAtLeast(0L)
        this.drawCalls = drawCalls.coerceAtLeast(0L)
    }

    fun onTouchForwarded(delayNanos: Long) {
        touchEvents++
        touchDelayNanos = delayNanos.coerceAtLeast(0L)
    }

    /** One successful swap call's wall time. Collected only while the panel is open. */
    fun onSwap(durationNanos: Long) {
        swapNanos = durationNanos.coerceAtLeast(0L)
        hasSwapSample = true
    }

    /** Drop the swap sample without touching the other counters. */
    fun clearSwapSample() {
        swapNanos = 0L
        hasSwapSample = false
    }

    fun snapshot(glInfo: String): MeraPetPerformance {
        val samples = activeIntervals()
        var fps = 0.0
        var p95Ms = 0.0
        if (samples.isNotEmpty()) {
            var total = 0L
            for (sample in samples) total += sample
            if (total > 0L) fps = samples.size * 1_000_000_000.0 / total
            samples.sort()
            val rank = ((samples.size * 95 + 99) / 100).coerceIn(1, samples.size)
            p95Ms = samples[rank - 1] / 1_000_000.0
        }
        return MeraPetPerformance(
            fps = fps,
            p95FrameMs = p95Ms,
            simulationMs = simulationNanos / 1_000_000.0,
            submitMs = submitNanos / 1_000_000.0,
            swapMs = if (hasSwapSample) swapNanos / 1_000_000.0 else null,
            simulationSteps = simulationSteps,
            drawCalls = drawCalls,
            touchEvents = touchEvents,
            touchDelayMs = touchDelayNanos / 1_000_000.0,
            glInfo = glInfo,
        )
    }

    private fun activeIntervals(): LongArray {
        val result = LongArray(intervalCount)
        if (intervalCount == 0) return result
        if (intervalCount < capacity) {
            System.arraycopy(intervals, 0, result, 0, intervalCount)
        } else {
            val tail = capacity - nextInterval
            System.arraycopy(intervals, nextInterval, result, 0, tail)
            System.arraycopy(intervals, 0, result, tail, nextInterval)
        }
        return result
    }
}

/** Asset paths come from native code; keep them relative to the APK asset tree. */
internal fun meraTextureAssetPathAllowed(path: String): Boolean {
    if (path.isBlank() || path.startsWith('/') || path.startsWith('\\')) return false
    val parts = path.split('/')
    return parts.none { it.isEmpty() || it == "." || it == ".." }
}

/** Main-thread update cadence, measured separately from GL producer callbacks. */
internal class MeraTextureCadence {
    private var start = -1L
    private var count = 0

    fun reset() {
        start = -1L
        count = 0
    }

    /** Returns a sample only after at least half a second of texture updates. */
    fun update(now: Long): Double? {
        if (start < 0L || now < start) {
            start = now
            count = 0
            return null
        }
        count++
        val elapsed = now - start
        if (elapsed < 500_000_000L) return null
        val rate = count * 1_000_000_000.0 / elapsed
        start = now
        count = 0
        return rate
    }
}
