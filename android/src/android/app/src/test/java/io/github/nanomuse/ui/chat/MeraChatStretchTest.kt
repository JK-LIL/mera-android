package io.github.nanomuse.ui.chat

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class MeraChatStretchTest {
    private class Frames(private val hz: Int = 120) : MonotonicFrameClock {
        var frame = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(1000L / hz)
            return onFrame(++frame * 1_000_000_000L / hz)
        }
    }

    private val drag = NestedScrollSource.UserInput
    private fun MeraChatStretch.pull(y: Float) = onPostScroll(Offset.Zero, Offset(0f, y), drag)

    @Test fun `ordinary scrolling and fractional leftovers never stretch`() = runTest {
        val edge = MeraChatStretch(this).apply { height = 1000 }
        assertEquals(Offset.Zero, edge.onPreScroll(Offset(0f, 80f), drag))
        assertEquals(Offset.Zero, edge.onPostScroll(Offset(0f, 80f), Offset(50f, 0f), drag))
        assertEquals(Offset.Zero, edge.pull(-0.5f))
        assertEquals(Offset.Zero, edge.onPostScroll(Offset.Zero, Offset(0f, 50f), NestedScrollSource.SideEffect))
        assertEquals(Velocity.Zero, edge.onPreFling(Velocity(0f, 2500f)))
        assertEquals(Velocity.Zero, edge.onPostFling(Velocity(0f, 2500f), Velocity.Zero))
        assertFalse(edge.active)
    }

    @Test fun `both edges resist and reverse hands the remaining distance straight back`() = runTest {
        val edge = MeraChatStretch(this).apply { height = 1000 }
        for (direction in listOf(1f, -1f)) {
            val delta = 50f * direction
            assertEquals(Offset(0f, delta), edge.onPostScroll(Offset(0f, delta), Offset(30f, delta), drag))
            val first = edge.extension * direction
            assertTrue(first in 1f..49f)
            edge.pull(delta)
            assertTrue(edge.extension * direction in first..(2f * first - 0.01f))
            val used = edge.onPreScroll(Offset(12f, -300f * direction), drag)
            assertEquals(0f, used.x, 0f)
            assertTrue(-used.y * direction in 1f..100f)
            assertFalse(edge.active)
            assertEquals(0f, edge.extension, 0f)
        }
    }

    @Test fun `fling impact peaks once and settles at both refresh rates`() {
        for (hz in listOf(60, 120)) {
            val clock = Frames(hz)
            runTest(clock) {
                val edge = MeraChatStretch(this).apply { height = 1000 }
                for (sign in listOf(-1f, 1f)) {
                    val impact = Velocity(0f, sign * 30_000f)
                    val start = clock.frame
                    assertEquals(impact, edge.onPostFling(Velocity.Zero, impact))
                    var previous = 0f
                    var peak = 0f
                    while (edge.active && clock.frame - start < hz) {
                        advanceTimeBy(1000L / hz + 1)
                        val current = edge.extension * sign
                        assertTrue(current in 0f..55.01f)
                        if (previous < peak) assertTrue(current <= previous)
                        peak = maxOf(peak, current)
                        previous = current
                    }
                    assertTrue(peak > 10f)
                    assertFalse(edge.active)
                    assertEquals(0f, edge.extension, 0f)
                    assertTrue(clock.frame - start < hz / 2)
                }
            }
        }
    }

    @Test fun `a reverse drag takes back an edge fling before its first frame`() = runTest(Frames()) {
        val edge = MeraChatStretch(this).apply { height = 1000 }
        val impact = Velocity(0f, -12_000f)
        // The list has run out of room and hands the remaining fling to the edge.
        assertEquals(impact, edge.onPostFling(Velocity.Zero, impact))
        assertTrue(edge.active)
        assertEquals(0f, edge.extension, 0f)

        // Before the rebound draws a frame, the finger reverses; none of the drag is consumed.
        assertEquals(Offset.Zero, edge.onPreScroll(Offset(0f, 36f), drag))
        assertFalse(edge.active)
        assertEquals(0f, edge.extension, 0f)
        advanceUntilIdle()
        assertFalse(edge.active)
        assertEquals(0f, edge.extension, 0f)
    }

    @Test fun `one batched drag and split equal drags stretch equally`() = runTest(Frames()) {
        for (direction in listOf(1f, -1f)) {
            val batched = MeraChatStretch(this).apply { height = 1000 }
            val split = MeraChatStretch(this).apply { height = 1000 }
            val total = 640f * direction
            val steps = 40
            batched.pull(total)
            repeat(steps) {
                split.pull(total / steps)
                advanceTimeBy(9)
            }
            assertTrue(batched.active)
            assertTrue(abs(batched.extension) in 1f..54f)
            assertEquals(batched.extension, split.extension, 0.01f)
        }
    }

    @Test fun `regrabbing a spring cancels its writes and an inward fling reaches the list`() = runTest(Frames()) {
        val edge = MeraChatStretch(this).apply { height = 1500 }
        edge.pull(-500f)
        assertEquals(Velocity(0f, -300f), edge.onPreFling(Velocity(30f, -300f)))
        advanceTimeBy(80)
        assertTrue(edge.active)
        val before = edge.extension
        edge.onPreScroll(Offset(0f, -4f), drag)
        edge.pull(-4f)
        val held = edge.extension
        assertTrue(held < before)
        advanceUntilIdle()
        assertEquals(held, edge.extension, 0f)
        assertEquals(Velocity.Zero, edge.onPreFling(Velocity(0f, 700f)))
        advanceUntilIdle()
        assertFalse(edge.active)
        assertEquals(0f, edge.extension, 0f)
    }

    @Test fun `cancel and detach leave no stretch behind`() = runTest(Frames()) {
        val edge = MeraChatStretch(this)
        assertEquals(Offset.Zero, edge.pull(300f))
        edge.height = 1200
        edge.pull(500f)
        assertTrue(edge.active)
        edge.reset()
        assertFalse(edge.active)
        assertEquals(0f, edge.extension, 0f)

        edge.pull(5000f)
        assertTrue(abs(edge.extension) <= 66.01f)
        edge.release()
        edge.reset()
        advanceUntilIdle()
        assertFalse(edge.active)
        assertEquals(0f, edge.extension, 0f)

        edge.pull(5000f)
        edge.release()
        advanceTimeBy(48)
        assertTrue(edge.active)
        edge.reset()
        advanceUntilIdle()
        assertFalse(edge.active)
        assertEquals(0f, edge.extension, 0f)
    }
}
