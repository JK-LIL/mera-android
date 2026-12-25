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
    @Test fun `open and closed keyboards both return the idle defer to false`() {
        assertFalse(chatInMotion(true, false, from = 0, to = 0))
        assertFalse(chatInMotion(true, false, from = 980, to = 980))
        assertTrue(chatInMotion(true, false, from = 0, to = 980))
        assertTrue(chatInMotion(true, false, from = 980, to = 1030))
    }

    @Test fun `scrolling defers idle avatar only when chat is visible`() {
        assertTrue(chatInMotion(true, true, from = 980, to = 980))
        assertFalse(chatInMotion(false, true, from = 0, to = 980))
        assertFalse(chatInMotion(false, false, from = 980, to = 0))
    }

    private class Recorder {
        val events = mutableListOf<String>()

        fun acquire() {
            events += "acquire"
        }

        fun restore() {
            events += "restore"
        }
    }

    @Test fun `a steady chat holds one window lease across motion changes and releases on hide`() = runTest {
        val signals = MutableSharedFlow<ChatRefreshDemand>(extraBufferCapacity = 16)
        val recorder = Recorder()
        val job = launch {
            collectChatRefreshLeases(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()
        assertTrue(recorder.events.isEmpty())

        signals.tryEmit(ChatRefreshDemand(active = true))
        runCurrent()
        assertEquals(listOf("acquire"), recorder.events)

        // Repeating visibility and scrolling never rewrites the window lease.
        repeat(5) {
            signals.tryEmit(ChatRefreshDemand(active = true))
            runCurrent()
            advanceTimeBy(500)
        }
        assertEquals(listOf("acquire"), recorder.events)

        signals.tryEmit(ChatRefreshDemand(active = false))
        runCurrent()
        assertEquals(listOf("acquire", "restore"), recorder.events)

        signals.tryEmit(ChatRefreshDemand(active = true))
        runCurrent()
        assertEquals(listOf("acquire", "restore", "acquire"), recorder.events)
        job.cancelAndJoin()
        assertEquals(listOf("acquire", "restore", "acquire", "restore"), recorder.events)
    }

    @Test fun `cancellation while visible restores the window exactly once`() = runTest {
        val signals = MutableSharedFlow<ChatRefreshDemand>(extraBufferCapacity = 4)
        val recorder = Recorder()
        val job = launch {
            collectChatRefreshLeases(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()
        signals.tryEmit(ChatRefreshDemand(active = true))
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf("acquire", "restore"), recorder.events)
    }

    @Test fun `cancellation while hidden does not restore a lease it does not hold`() = runTest {
        val signals = MutableSharedFlow<ChatRefreshDemand>(extraBufferCapacity = 4)
        val recorder = Recorder()
        val job = launch {
            collectChatRefreshLeases(signals, recorder::acquire, recorder::restore)
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(recorder.events.isEmpty())
    }
}
