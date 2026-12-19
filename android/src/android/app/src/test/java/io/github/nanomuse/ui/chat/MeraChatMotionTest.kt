package io.github.nanomuse.ui.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeraChatMotionTest {
    @Test fun `open and closed keyboards both return the chat to idle`() {
        assertFalse(chatInMotion(true, false, 0, 0))
        assertFalse(chatInMotion(true, false, 980, 980))
        assertTrue(chatInMotion(true, false, 0, 980))
        assertTrue(chatInMotion(true, false, 980, 1030))
    }

    @Test fun `a fling still votes when the keyboard settles but hidden tabs never vote`() {
        assertTrue(chatInMotion(true, true, 980, 980))
        assertFalse(chatInMotion(false, true, 0, 980))
        assertFalse(chatInMotion(false, false, 980, 0))
    }

    private fun demand(dragging: Boolean, scrolling: Boolean, imeAnimating: Boolean) =
        ChatScrollDemand(dragging = dragging, scrolling = scrolling, imeAnimating = imeAnimating)

    private class Recorder {
        val events = mutableListOf<String>()

        fun acquire() {
            events += "acquire"
        }

        fun restore() {
            events += "restore"
        }
    }

    @Test fun `a drag and its fling request once and release after the grace`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        // The finger lifts and the fling continues: still one owner, no second window write.
        signals.tryEmit(demand(dragging = false, scrolling = true, imeAnimating = false))
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = false))
        runCurrent()
        advanceTimeBy(MERA_CHAT_SCROLL_RELEASE_MS - 1)
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("acquire", "restore"), recorder.events)
        job.cancelAndJoin()
    }

    @Test fun `a scroll resumed inside the grace does not change the window again`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = false))
        runCurrent()
        advanceTimeBy(MERA_CHAT_SCROLL_RELEASE_MS - 1)
        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = false))
        runCurrent()
        advanceTimeBy(MERA_CHAT_SCROLL_RELEASE_MS)
        runCurrent()
        assertEquals(listOf("acquire", "restore"), recorder.events)
        job.cancelAndJoin()
    }

    @Test fun `programmatic scrolling and the keyboard never request high refresh`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        // Streaming auto-follow sets isScrollInProgress without any drag interaction.
        signals.tryEmit(demand(dragging = false, scrolling = true, imeAnimating = false))
        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = false))
        // The keyboard opening moves the list, but it is layout rather than scroll intent.
        signals.tryEmit(demand(dragging = false, scrolling = true, imeAnimating = true))
        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = true))
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(recorder.events.isEmpty())
        job.cancelAndJoin()
    }

    @Test fun `a drag during the keyboard animation waits for the animation to end`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = true))
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertTrue(recorder.events.isEmpty())

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)
        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = false))
        runCurrent()
        advanceTimeBy(MERA_CHAT_SCROLL_RELEASE_MS)
        runCurrent()
        assertEquals(listOf("acquire", "restore"), recorder.events)
        job.cancelAndJoin()
    }

    @Test fun `an IME animation started mid-scroll holds the window until it settles`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = true))
        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = true))
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        signals.tryEmit(demand(dragging = false, scrolling = false, imeAnimating = false))
        runCurrent()
        advanceTimeBy(MERA_CHAT_SCROLL_RELEASE_MS)
        runCurrent()
        assertEquals(listOf("acquire", "restore"), recorder.events)
        job.cancelAndJoin()
    }

    @Test fun `a finger resting on the list arms the next scroll`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        signals.tryEmit(demand(dragging = true, scrolling = false, imeAnimating = false))
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertTrue(recorder.events.isEmpty())

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)
        job.cancelAndJoin()
    }

    @Test fun `cancelling the already-resumed screen releases the high refresh`() = runTest {
        val signals = MutableSharedFlow<ChatScrollDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            runMeraChatScrollRefresh(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()

        signals.tryEmit(demand(dragging = true, scrolling = true, imeAnimating = false))
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        job.cancelAndJoin()
        assertEquals(listOf("acquire", "restore"), recorder.events)
    }
}
