package io.github.nanomuse.ui.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraIdlePauseDebounceTest {
    @Test fun `a short drag shorter than the debounce never sends pause to WebView`() {
        val d = MeraIdlePauseDebounce()
        val start = d.request(appliedPause = false, wantPause = true, showing = true)
        assertTrue(start is MeraIdlePauseDebounce.Action.Schedule)
        val cancel = d.request(appliedPause = false, wantPause = false, showing = true)
        assertTrue(cancel is MeraIdlePauseDebounce.Action.None)
        // Old timer fires after cancellation: ignored.
        assertNull(d.onTimer((start as MeraIdlePauseDebounce.Action.Schedule).token))
    }

    @Test fun `repeated drag signals do not reset an armed pause timer`() {
        val d = MeraIdlePauseDebounce()
        val first = d.request(false, true, true) as MeraIdlePauseDebounce.Action.Schedule
        val second = d.request(false, true, true)
        assertEquals(MeraIdlePauseDebounce.Action.None, second)
        val fired = d.onTimer(first.token)
        assertEquals(MeraIdlePauseDebounce.Action.Send(true), fired)
        // Once applied, next request sees appliedPause=true and is a no-op.
        assertEquals(MeraIdlePauseDebounce.Action.None, d.request(true, true, true))
    }

    @Test fun `resuming from an applied pause is immediate`() {
        val d = MeraIdlePauseDebounce()
        val resume = d.request(appliedPause = true, wantPause = false, showing = true)
        assertEquals(MeraIdlePauseDebounce.Action.Send(false), resume)
    }

    @Test fun `hidden or paused lifecycle bypasses the debounce and pauses at once`() {
        val d = MeraIdlePauseDebounce()
        val first = d.request(false, true, true) as MeraIdlePauseDebounce.Action.Schedule
        val lifecyclePause = d.request(appliedPause = false, wantPause = true, showing = false)
        assertEquals(MeraIdlePauseDebounce.Action.Send(true), lifecyclePause)
        assertNull(d.onTimer(first.token))
    }

    @Test fun `immediate request during pending timer cancels the stale timer`() {
        val d = MeraIdlePauseDebounce()
        val first = d.request(false, true, true) as MeraIdlePauseDebounce.Action.Schedule
        val forced = d.request(false, true, true, immediate = true)
        assertEquals(MeraIdlePauseDebounce.Action.Send(true), forced)
        assertNull(d.onTimer(first.token))
    }
}
