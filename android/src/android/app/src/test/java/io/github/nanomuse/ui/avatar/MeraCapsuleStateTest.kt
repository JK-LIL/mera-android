package io.github.nanomuse.ui.avatar

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeraCapsuleStateTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setMainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    /** The capsule's real-time clock follows the test scheduler unless a test overrides it. */
    private fun TestScope.capsule(clock: (() -> Long)? = null) =
        CapsuleState(now = clock ?: { testScheduler.currentTime })

    @Test fun `an idle capsule opens the pet page on the first tap`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.tap { opened++ }
        assertEquals(1, opened)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `working swallows taps until the run finishes`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.tap { opened++ }
        assertEquals(0, opened)
        assertEquals(MeraAvatarVisualState.WORKING, capsule.state)
        capsule.close()
    }

    @Test fun `a finished run shows happy for exactly sixty seconds`() = runTest(dispatcher) {
        val capsule = capsule()
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)

        advanceTimeBy(MERA_HAPPY_WINDOW_MS - 1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `the first happy tap plays shy without opening, and the next tap opens`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        capsule.tap { opened++ }
        assertEquals(0, opened)
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)

        // A second tap during playback is still swallowed; it neither opens nor restarts shy.
        advanceTimeBy(MERA_SHY_PLAYBACK_MS - 500)
        runCurrent()
        capsule.tap { opened++ }
        assertEquals(0, opened)
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)

        advanceTimeBy(499)
        runCurrent()
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `name receipt acknowledges once while avatar and repeated receipt taps never navigate`() =
        runTest(dispatcher) {
            val capsule = capsule()
            var opened = 0
            capsule.observeWorking(true)
            capsule.observeWorking(false)

            capsule.tapAvatar { opened++ }
            assertEquals(0, opened)
            assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)

            capsule.tapName(receiptShown = true) { opened++ }
            assertEquals(0, opened)
            assertEquals(MeraAvatarVisualState.SHY, capsule.state)
            advanceTimeBy(MERA_SHY_PLAYBACK_MS - 1)
            runCurrent()
            capsule.tapName(receiptShown = true) { opened++ }
            capsule.tapName(receiptShown = false) { opened++ }
            assertEquals(0, opened)
            assertEquals(MeraAvatarVisualState.SHY, capsule.state)

            advanceTimeBy(1)
            runCurrent()
            assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
            capsule.tapName(receiptShown = false) { opened++ }
            assertEquals(1, opened)
            capsule.close()
        }

    @Test fun `a stale receipt callback after its deadline cannot navigate`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()

        // The UI callback was composed while the receipt was visible, before its deadline.
        capsule.tapName(receiptShown = true) { opened++ }
        assertEquals(0, opened)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `an expired happy window opens directly instead of spending the tap on shy`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `a real-time deadline passed during deep sleep cannot eat the next tap`() = runTest(dispatcher) {
        var clock = 0L
        val capsule = capsule { clock }
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)

        // The phone slept: elapsedRealtime moved past the deadline, but the delayed job has not run.
        clock = MERA_HAPPY_WINDOW_MS + 30_000
        capsule.tap { opened++ }

        assertEquals(1, opened)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        // The retired coroutine wakes up later and must not undo the idle state.
        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `a real-time shy deadline passed during deep sleep opens on the next tap`() = runTest(dispatcher) {
        var clock = 0L
        val capsule = capsule { clock }
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        capsule.tap { opened++ }
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)

        clock = MERA_SHY_PLAYBACK_MS
        capsule.tap { opened++ }

        assertEquals(1, opened)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        advanceTimeBy(MERA_SHY_PLAYBACK_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `a foreground resume drops an expired happy window before the next tap`() = runTest(dispatcher) {
        var clock = 0L
        val capsule = capsule { clock }
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        clock = MERA_HAPPY_WINDOW_MS
        capsule.refreshExpiry()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `foreground resume re-arms a live window for the real time left without moving its deadline`() =
        runTest(dispatcher) {
            var clock = 0L
            val capsule = capsule { clock }
            capsule.observeWorking(true)
            capsule.observeWorking(false)
            advanceTimeBy(10_000)
            clock = 10_000
            runCurrent()

            // Deep sleep: elapsed real time moves 35s while the coroutine clock does not.
            clock = 45_000
            capsule.refreshExpiry()

            // The old delay was arming for 60s of uptime; the fresh one must wake at the same
            // real deadline, only 15s away, not 50s.
            advanceTimeBy(14_999)
            clock = 59_999
            runCurrent()
            assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)

            advanceTimeBy(1)
            clock = 60_000
            runCurrent()
            assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
            capsule.close()
        }

    @Test fun `foreground resume re-arms a live shy playback for the real time left`() = runTest(dispatcher) {
        var clock = 0L
        val capsule = capsule { clock }
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        capsule.tap { }
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)
        advanceTimeBy(500)
        clock = 500
        runCurrent()

        // 700ms of deep sleep; 500ms of the 1700ms real window is left.
        clock = 1_200
        capsule.refreshExpiry()
        advanceTimeBy(499)
        clock = 1_699
        runCurrent()
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)
        advanceTimeBy(1)
        clock = 1_700
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `new work retires the old happy timer and starts a fresh window when it ends`() = runTest(dispatcher) {
        val capsule = capsule()
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        advanceTimeBy(30_000)
        runCurrent()

        capsule.observeWorking(true)
        assertEquals(MeraAvatarVisualState.WORKING, capsule.state)
        // The first run's sixty seconds elapse while the second run is still working.
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(MeraAvatarVisualState.WORKING, capsule.state)

        capsule.observeWorking(false)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
        advanceTimeBy(MERA_HAPPY_WINDOW_MS - 1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `new work interrupts shy and retires its timer`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        capsule.tap { opened++ }
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)

        capsule.observeWorking(true)
        assertEquals(MeraAvatarVisualState.WORKING, capsule.state)
        advanceTimeBy(MERA_SHY_PLAYBACK_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.WORKING, capsule.state)
        assertEquals(0, opened)

        capsule.observeWorking(false)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
        capsule.close()
    }

    @Test fun `another header reporting the same finish does not extend the happy window`() = runTest(dispatcher) {
        val capsule = capsule()
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        advanceTimeBy(30_000)
        runCurrent()

        // A second capsule composition (chat and tab header) reports the already-finished run.
        capsule.observeWorking(false)
        capsule.observeWorking(false)
        advanceTimeBy(MERA_HAPPY_WINDOW_MS - 30_000 - 1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `recomposition does not start another expiry coroutine for the same finish`() = runTest(dispatcher) {
        var clockReads = 0
        val capsule = capsule {
            clockReads++
            testScheduler.currentTime
        }
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        runCurrent()

        val beforeReports = clockReads
        repeat(5) {
            capsule.observeWorking(false)
            runCurrent()
        }
        // Each report checks the deadline once. Restarting the coroutine reads the clock again.
        assertEquals(5, clockReads - beforeReports)
        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.close()
    }

    @Test fun `a second tap right after work end does not replay or steal the first tap`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        capsule.tap { opened++ }
        capsule.tap { opened++ }
        assertEquals(0, opened)
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)

        advanceTimeBy(MERA_SHY_PLAYBACK_MS)
        runCurrent()
        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `main and side capsules keep separate reactions and timers`() = runTest(dispatcher) {
        val main = capsule()
        val side = capsule()
        var mainOpened = 0
        var sideOpened = 0
        main.observeWorking(true)
        main.observeWorking(false)
        assertEquals(MeraAvatarVisualState.HAPPY, main.state)
        assertEquals(MeraAvatarVisualState.IDLE, side.state)

        main.tap { mainOpened++ }
        side.tap { sideOpened++ }
        assertEquals(0, mainOpened)
        assertEquals(1, sideOpened)
        assertEquals(MeraAvatarVisualState.SHY, main.state)
        assertEquals(MeraAvatarVisualState.IDLE, side.state)

        advanceTimeBy(MERA_SHY_PLAYBACK_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, main.state)
        assertEquals(MeraAvatarVisualState.IDLE, side.state)
        main.close()
        side.close()
    }

    @Test fun `a failed run returns straight to idle and the next tap opens`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Failed)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `a cancelled run returns straight to idle without a celebration window`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Cancelled)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        advanceTimeBy(1)
        runCurrent()
        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `a failed new run replaces an older happy window and leaves no stale timer`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Completed)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
        advanceTimeBy(10_000)
        runCurrent()

        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Failed)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)
        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `a later completed report cannot revive a run another header saw abort`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Cancelled)
        capsule.observeWorking(false, AgentRunEnd.Completed)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        capsule.tap { opened++ }
        assertEquals(1, opened)
        capsule.close()
    }

    @Test fun `a successful run after a failed one still celebrates normally`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Failed)
        assertEquals(MeraAvatarVisualState.IDLE, capsule.state)

        capsule.observeWorking(true)
        capsule.observeWorking(false, AgentRunEnd.Completed)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
        capsule.tap { opened++ }
        assertEquals(MeraAvatarVisualState.SHY, capsule.state)
        assertEquals(0, opened)
        capsule.close()
    }

    @Test fun `closing a capsule cancels its timer and ignores further taps`() = runTest(dispatcher) {
        val capsule = capsule()
        var opened = 0
        capsule.observeWorking(true)
        capsule.observeWorking(false)
        capsule.close()
        advanceTimeBy(MERA_HAPPY_WINDOW_MS)
        runCurrent()
        capsule.tap { opened++ }
        assertEquals(0, opened)
        assertEquals(MeraAvatarVisualState.HAPPY, capsule.state)
    }
}
