package io.github.nanomuse.ui.pet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraFrameSchedulerTest {
    private class Fixture {
        var posts = 0
        var removes = 0
        var pending = 0
        val scheduler = MeraFrameScheduler(
            post = {
                posts++
                pending++
            },
            remove = {
                removes++
                pending--
            },
        )

        /** The queued callback starts, so it is no longer pending. */
        fun startCallback(): Int {
            val generation = scheduler.take()
            if (generation >= 0) pending--
            return generation
        }
    }

    @Test fun `a second schedule while one is pending is ignored`() {
        val fixture = Fixture()
        assertTrue(fixture.scheduler.schedule(3))
        assertFalse(fixture.scheduler.schedule(4))
        assertEquals(1, fixture.posts)
        assertEquals(1, fixture.pending)
        assertEquals(3, fixture.startCallback())
        assertEquals(0, fixture.pending)
        assertFalse(fixture.scheduler.hasPendingCallback)
    }

    @Test fun `repeated frames keep exactly one callback pending`() {
        val fixture = Fixture()
        assertTrue(fixture.scheduler.schedule(2))
        repeat(240) {
            assertEquals(2, fixture.startCallback())
            assertTrue(fixture.scheduler.schedule(2))
            assertFalse(fixture.scheduler.schedule(2))
            assertEquals(1, fixture.pending)
        }
        assertEquals(241, fixture.posts)
        assertEquals(0, fixture.removes)
    }

    @Test fun `rearming before work and cancelling leaves no callback queued`() {
        val fixture = Fixture()
        assertTrue(fixture.scheduler.schedule(7))
        assertEquals(7, fixture.startCallback())

        // The frame callback posts its successor before draw and swap.
        assertTrue(fixture.scheduler.schedule(7))
        assertFalse(fixture.scheduler.schedule(7))
        assertEquals(2, fixture.posts)
        assertEquals(1, fixture.pending)

        // draw failure, present failure, pause or teardown all take this path.
        fixture.scheduler.cancel()
        fixture.scheduler.cancel()
        assertEquals(1, fixture.removes)
        assertEquals(0, fixture.pending)
        assertFalse(fixture.scheduler.hasPendingCallback)
        assertEquals(-1, fixture.startCallback())

        // A later session can still post exactly one callback.
        assertTrue(fixture.scheduler.schedule(8))
        assertEquals(3, fixture.posts)
        assertEquals(1, fixture.pending)
        assertEquals(8, fixture.startCallback())
    }
}
