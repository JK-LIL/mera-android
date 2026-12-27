package io.github.nanomuse.ui.avatar

import android.webkit.WebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.isNull
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock

class MeraWebViewHolderPauseTest {
    private class Fixture {
        val posts = mutableListOf<Pair<Runnable, Long>>()
        val queued = mutableSetOf<Runnable>()
        val scripts = mutableListOf<String>()
        val view: WebView = mock(WebView::class.java)
        val holder = MeraWebViewHolder().apply {
            this.view = this@Fixture.view
            pageFinished = true
            ready = true
        }

        init {
            doAnswer {
                val runnable = it.getArgument<Runnable>(0)
                posts += runnable to it.getArgument<Long>(1)
                queued += runnable
                true
            }.`when`(view).postDelayed(any(Runnable::class.java), anyLong())
            doAnswer { queued.remove(it.getArgument<Runnable>(0)) }
                .`when`(view).removeCallbacks(any(Runnable::class.java))
            doAnswer {
                scripts += it.getArgument<String>(0)
                null
            }.`when`(view).evaluateJavascript(anyString(), isNull())
            holder.syncState()
            scripts.clear()
        }

        fun motion(wanted: Boolean) {
            holder.deferIdleMotion = wanted
            holder.syncState()
        }

        fun fire() {
            val runnable = queued.single()
            queued.remove(runnable)
            runnable.run()
        }
    }

    @Test fun `same idle defer update retains the original posted callback and resumes immediately`() {
        val f = Fixture()
        f.motion(true)
        val (original, delay) = f.posts.single()
        assertEquals(120L, delay)

        // The helper alone kept its token before the fix. The holder removed this Runnable.
        f.motion(true)
        assertTrue("unchanged update removed the original callback", original in f.queued)
        repeat(2) { f.motion(true) }
        assertEquals(1, f.posts.size)
        assertSame(original, f.queued.single())
        assertTrue(f.scripts.isEmpty())

        f.fire()
        assertTrue(f.scripts.single().contains("__meraSetFramePaused(true, false)"))
        f.motion(false)
        assertEquals(2, f.scripts.size)
        assertTrue(f.scripts.last().contains("__meraSetFramePaused(false, false)"))
    }

    @Test fun `short motion cancels the real posted callback without evaluating JavaScript`() {
        val f = Fixture()
        f.motion(true)
        val pending = f.queued.single()
        f.motion(false)
        assertFalse(pending in f.queued)
        assertTrue(f.scripts.isEmpty())
    }

    @Test fun `working hiding or backgrounding supersedes a pending idle pause immediately`() {
        val working = Fixture()
        working.motion(true)
        working.holder.requested = MeraAvatarVisualState.WORKING
        working.holder.syncState()
        assertTrue(working.queued.isEmpty())
        assertTrue(working.scripts.single().contains("meraAvatarSetState('working')"))
        assertFalse(working.scripts.single().contains("__meraSetFramePaused(true,"))

        for (hide in listOf(true, false)) {
            val f = Fixture()
            f.motion(true)
            if (hide) f.holder.visible = false else f.holder.paused = true
            f.holder.syncState()
            assertTrue(f.queued.isEmpty())
            assertTrue(f.scripts.single().contains("__meraSetFramePaused(true, false)"))
            f.holder.deferIdleMotion = false
            f.holder.visible = true
            f.holder.paused = false
            f.holder.syncState()
            assertTrue(f.scripts.last().contains("__meraSetFramePaused(false, false)"))
        }
    }

    @Test fun `page reset and disposal each remove a pending callback`() {
        for (reset in listOf(true, false)) {
            val f = Fixture()
            f.motion(true)
            if (reset) f.holder.resetPageState() else f.holder.markDisposed()
            assertTrue(f.queued.isEmpty())
            assertTrue(f.scripts.isEmpty())
        }
    }
}
