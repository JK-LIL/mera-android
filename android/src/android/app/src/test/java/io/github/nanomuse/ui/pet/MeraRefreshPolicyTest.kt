package io.github.nanomuse.ui.pet

import org.junit.Assert.*
import org.junit.Test

class MeraRefreshPolicyTest {
    @Test fun `idle resumes to system policy after a bounded interaction tail`() {
        val policy = MeraRefreshPolicy().apply { resumed = true }
        assertFalse(policy.wantsHigh(0))
        policy.pulse(100)
        assertTrue(policy.wantsHigh(999))
        assertFalse(policy.wantsHigh(1000))
        assertNull(policy.expiry(1000))
    }

    @Test fun `repeated transition pulses extend without shortening the tail`() {
        val policy = MeraRefreshPolicy().apply { resumed = true }
        policy.pulse(100)
        policy.pulse(500)
        policy.pulse(600, duration = 100)
        assertTrue(policy.wantsHigh(1399))
        assertEquals(1400L, policy.expiry(600))
        assertFalse(policy.wantsHigh(1400))
    }

    @Test fun `fling and IME owners outlive the touch pulse until motion ends`() {
        val policy = MeraRefreshPolicy().apply { resumed = true }
        policy.pulse(0)
        policy.motionOwners = 1
        assertTrue(policy.wantsHigh(10_000))
        policy.motionOwners = 2
        policy.motionOwners--
        assertTrue(policy.wantsHigh(10_000))
        policy.motionOwners--
        assertFalse(policy.wantsHigh(10_000))
    }

    @Test fun `stationary finger still counts as interaction but not after cancel`() {
        val policy = MeraRefreshPolicy().apply { resumed = true; touching = true }
        assertTrue(policy.wantsHigh(10_000))
        policy.clearInteraction()
        assertFalse(policy.wantsHigh(10_000))
    }

    @Test fun `ordinary battery saver defeats even native animation and ongoing touch`() {
        val policy = MeraRefreshPolicy().apply { resumed = true; motionOwners = 1; touching = true }
        policy.pulse(0)
        policy.powerSave = true
        assertFalse(policy.wantsHigh(100))
        policy.clearInteraction()
        policy.pulse(100) // user interaction cannot bypass power saving
        policy.motionOwners = 0
        policy.powerSave = false
        assertFalse(policy.wantsHigh(101))
    }

    @Test fun `background revokes high refresh without depending on focus`() {
        val policy = MeraRefreshPolicy().apply { resumed = true; motionOwners = 1 }
        policy.pulse(0)
        policy.resumed = false
        policy.clearInteraction()
        assertFalse(policy.wantsHigh(100))
        policy.resumed = true
        assertTrue(policy.wantsHigh(100)) // visible animation owner can resume
        policy.motionOwners = 0
        assertFalse(policy.wantsHigh(100)) // stale transition pulse does not return
    }

    @Test fun `display resolution or supported maximum changes refresh identity but rate mode callbacks do not`() {
        val modes = listOf(MeraRefreshMode(60f, 1080, 2400), MeraRefreshMode(120f, 1080, 2400))
        val target = meraRefreshTarget(0, 1080, 2400, modes)
        assertEquals(target, meraRefreshTarget(0, 1080, 2400, modes.reversed()))
        assertNotEquals(target, meraRefreshTarget(1, 1080, 2400, modes))
        assertNotEquals(target, meraRefreshTarget(0, 1440, 3200, modes))
        assertNotEquals(target, meraRefreshTarget(0, 1080, 2400, modes.dropLast(1)))
    }

    @Test fun `rate selection ignores other resolutions and invalid modes`() {
        val modes = listOf(
            MeraRefreshMode(60f, 1080, 2400), MeraRefreshMode(120f, 1080, 2400),
            MeraRefreshMode(144f, 1440, 3200), MeraRefreshMode(Float.NaN, 1080, 2400),
            MeraRefreshMode(Float.POSITIVE_INFINITY, 1080, 2400),
        )
        assertEquals(120f, meraHighRefreshRate(modes, 1080, 2400)!!, 0f)
        assertEquals(144f, meraHighRefreshRate(modes, 1440, 3200)!!, 0f)
        assertNull(meraHighRefreshRate(modes, 720, 1600))
        assertNull(meraHighRefreshRate(listOf(MeraRefreshMode(60f, 1080, 2400)), 1080, 2400))
    }
}
