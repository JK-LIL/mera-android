package io.github.nanomuse.ui.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeraPetPerformanceTrackerTest {
    private fun MeraPetPerformanceTracker.feed(
        startNanos: Long,
        intervalsMs: List<Long>,
        simulationNanos: Long = 1_000_000L,
        submitNanos: Long = 2_000_000L,
        steps: Long = 2L,
        draws: Long = 7L,
    ): Long {
        var time = startNanos
        onFrame(time, simulationNanos, submitNanos, steps, draws)
        for (ms in intervalsMs) {
            time += ms * 1_000_000L
            onFrame(time, simulationNanos, submitNanos, steps, draws)
        }
        return time
    }

    @Test fun `an empty tracker reports zeros`() {
        val snapshot = MeraPetPerformanceTracker().snapshot("GL Test")
        assertEquals(0.0, snapshot.fps, 0.0)
        assertEquals(0.0, snapshot.p95FrameMs, 0.0)
        assertEquals(0.0, snapshot.simulationMs, 0.0)
        assertEquals(0.0, snapshot.submitMs, 0.0)
        assertNull(snapshot.swapMs)
        assertEquals(0L, snapshot.simulationSteps)
        assertEquals(0L, snapshot.drawCalls)
        assertEquals(0L, snapshot.touchEvents)
        assertEquals(0.0, snapshot.touchDelayMs, 0.0)
        assertEquals("GL Test", snapshot.glInfo)
    }

    @Test fun `fps and P95 come from the latest callback frame gaps`() {
        val tracker = MeraPetPerformanceTracker(capacity = 100)
        var time = tracker.feed(0L, emptyList())
        assertEquals(0.0, tracker.snapshot("").fps, 0.0)
        assertEquals(0.0, tracker.snapshot("").p95FrameMs, 0.0)

        time = tracker.feed(time, (1L..100L).toList())
        val snapshot = tracker.snapshot("Adreno")
        val expectedFps = 100.0 * 1_000_000_000.0 / 5_050_000_000.0
        assertEquals(expectedFps, snapshot.fps, 1e-9)
        assertEquals(95.0, snapshot.p95FrameMs, 0.0)
        assertEquals(1.0, snapshot.simulationMs, 0.0)
        assertEquals(2.0, snapshot.submitMs, 0.0)
        assertEquals(2L, snapshot.simulationSteps)
        assertEquals(7L, snapshot.drawCalls)
        assertEquals("Adreno", snapshot.glInfo)
    }

    @Test fun `a full ring drops old frame gaps and uses nearest-rank P95`() {
        val tracker = MeraPetPerformanceTracker(capacity = 4)
        tracker.feed(0L, listOf(10L, 20L, 30L, 40L, 50L))
        val snapshot = tracker.snapshot("")
        val expectedFps = 4.0 * 1_000_000_000.0 / 140_000_000.0
        assertEquals(expectedFps, snapshot.fps, 1e-9)
        assertEquals(50.0, snapshot.p95FrameMs, 0.0)
    }

    @Test fun `P95 sorts unsorted gaps inside the window`() {
        val tracker = MeraPetPerformanceTracker(capacity = 4)
        tracker.feed(0L, listOf(4L, 1L, 3L, 2L))
        assertEquals(4.0, tracker.snapshot("").p95FrameMs, 0.0)
    }

    @Test fun `clearing the frame window keeps touch and engine counters`() {
        val tracker = MeraPetPerformanceTracker(capacity = 8)
        tracker.feed(0L, listOf(5L, 5L), simulationNanos = 3_000_000L, steps = 3L, draws = 4L)
        tracker.onTouchForwarded(2_500_000L)
        tracker.onSwap(4_000_000L)
        tracker.clearFrameWindow()
        val snapshot = tracker.snapshot("")
        assertEquals(0.0, snapshot.fps, 0.0)
        assertEquals(0.0, snapshot.p95FrameMs, 0.0)
        assertNull(snapshot.swapMs)
        assertEquals(3.0, snapshot.simulationMs, 0.0)
        assertEquals(3L, snapshot.simulationSteps)
        assertEquals(4L, snapshot.drawCalls)
        assertEquals(1L, snapshot.touchEvents)
        assertEquals(2.5, snapshot.touchDelayMs, 0.0)
    }

    @Test fun `swap timing is a diagnostics sample and clamps negative values`() {
        val tracker = MeraPetPerformanceTracker()
        assertNull(tracker.snapshot("").swapMs)
        tracker.onSwap(2_500_000L)
        assertEquals(2.5, tracker.snapshot("").swapMs ?: -1.0, 0.0)
        tracker.onSwap(-5L)
        assertEquals(0.0, tracker.snapshot("").swapMs ?: -1.0, 0.0)
        tracker.clearSwapSample()
        assertNull(tracker.snapshot("").swapMs)
        tracker.onSwap(1_000_000L)
        tracker.reset()
        assertNull(tracker.snapshot("").swapMs)
    }

    @Test fun `touch forwarding counts events and clamps negative delays`() {
        val tracker = MeraPetPerformanceTracker()
        tracker.onTouchForwarded(-10L)
        assertEquals(1L, tracker.snapshot("").touchEvents)
        assertEquals(0.0, tracker.snapshot("").touchDelayMs, 0.0)
        tracker.onTouchForwarded(3_250_000L)
        assertEquals(2L, tracker.snapshot("").touchEvents)
        assertEquals(3.25, tracker.snapshot("").touchDelayMs, 0.0)
        tracker.reset()
        assertEquals(0L, tracker.snapshot("").touchEvents)
        assertEquals(0.0, tracker.snapshot("").touchDelayMs, 0.0)
    }

    @Test fun `surface update estimates exclude paused time and the initial sample`() {
        val cadence = MeraTextureCadence()
        assertEquals(null, cadence.update(0L))
        for (n in 1L..59L) assertEquals(null, cadence.update(n * 500_000_000L / 60L))
        assertEquals(120.0, cadence.update(500_000_000L)!!, 0.001)
        cadence.reset()
        assertEquals(null, cadence.update(40_000_000_000L))
        assertEquals(2.0, cadence.update(40_500_000_000L)!!, 0.001)
    }
}
