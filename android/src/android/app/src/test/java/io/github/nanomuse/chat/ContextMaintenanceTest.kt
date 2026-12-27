package io.github.nanomuse.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ContextMaintenanceTest {
    private val budget = ContextBudget.forModel(128_000, 16_384, 4_000)

    @Test fun `existing Chinese conversation at 32038 does not summarize`() = runTest {
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        assertEquals(ContextMaintenance.Action.PROCEED, guard.check(budget, { 32_038 }) { _, _ ->
            error("32k is not this model's capacity or maintenance target")
        })
        assertEquals(0, guard.attempts)
    }

    @Test fun `soft summary failure continues and defers later tool results`() = runTest {
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        var tokens = budget.compactThreshold
        assertEquals(ContextMaintenance.Action.PROCEED, guard.check(budget, { tokens }) { _, _ -> false })
        assertTrue(guard.softDeferred)
        tokens += 500
        assertEquals(ContextMaintenance.Action.PROCEED, guard.check(budget, { tokens }) { _, _ ->
            error("failed maintenance must not run again after every tool")
        })
        assertEquals(1, guard.attempts)
    }

    @Test fun `hard pressure retries a deferred failure then stops`() = runTest {
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        var tokens = budget.compactThreshold
        guard.check(budget, { tokens }) { _, _ -> false }
        tokens = budget.hardLimit
        assertEquals(ContextMaintenance.Action.STOP, guard.check(budget, { tokens }) { _, n ->
            assertEquals(2, n)
            false
        })
    }

    @Test fun `partial reduction below hard limit does not immediately summarize again`() = runTest {
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        var tokens = budget.hardLimit + 1_000
        assertEquals(ContextMaintenance.Action.COMPACTED, guard.check(budget, { tokens }) { _, _ ->
            tokens = budget.compactThreshold + 1
            true
        })
        assertEquals(ContextMaintenance.Action.PROCEED, guard.check(budget, { tokens }) { _, _ ->
            error("partial reduction already made room")
        })
    }

    @Test fun `no gain at hard capacity cannot proceed`() = runTest {
        assertEquals(ContextMaintenance.Action.STOP,
            ContextMaintenance(autoCompactEnabled = { true }).check(budget, { budget.hardLimit }) { _, _ -> true })
    }

    @Test fun `a failed summary followed by successful local trimming can proceed`() = runTest {
        var tokens = budget.hardLimit
        assertEquals(ContextMaintenance.Action.PROCEED,
            ContextMaintenance(autoCompactEnabled = { true }).check(budget, { tokens }) { _, _ ->
                tokens = budget.targetTokens
                false
            })
    }

    @Test fun `one calibration only overflow probe is allowed per run`() = runTest {
        val guard = ContextMaintenance(maxCompactions = 1, autoCompactEnabled = { true })
        repeat(2) { attempt ->
            assertEquals(if (attempt == 0) ContextMaintenance.Action.PROCEED else ContextMaintenance.Action.STOP,
                guard.check(budget, { budget.hardLimit + 1 }, { budget.hardLimit - 1 }) { _, _ -> false })
        }
        assertEquals(1, guard.attempts)
    }

    @Test fun `hard pressure has a bounded number of genuine reduction attempts`() = runTest {
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        var tokens = budget.hardLimit + 30_000
        repeat(3) {
            assertEquals(ContextMaintenance.Action.COMPACTED, guard.check(budget, { tokens }) { _, _ ->
                tokens -= 5_000
                true
            })
        }
        assertEquals(ContextMaintenance.Action.STOP, guard.check(budget, { tokens }) { _, _ ->
            error("three attempts are already spent")
        })
    }

    @Test fun `small models leave output room without expensive summaries`() = runTest {
        val small = ContextBudget.forModel(16_000, 4_096)
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        assertEquals(ContextMaintenance.Action.PROCEED, guard.check(small, { small.hardLimit - 1 }) { _, _ ->
            error("small window does not summarize")
        })
        assertEquals(ContextMaintenance.Action.STOP, guard.check(small, { small.hardLimit }) { _, _ ->
            error("small window does not summarize")
        })
    }

    @Test fun `cancel propagates without resuming an answer`() = runTest {
        val cancellation = CancellationException("user stopped")
        try {
            ContextMaintenance(autoCompactEnabled = { true }).check(budget, { budget.compactThreshold }) { _, _ -> throw cancellation }
            fail("expected cancellation")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
    }

    @Test fun `direct and disabled auto never summarize even on a later tool turn`() = runTest {
        for (guard in listOf(
            ContextMaintenance(intent = ContextCompactIntent.SEND_DIRECT, autoCompactEnabled = { true }),
            ContextMaintenance(autoCompactEnabled = { false }),
            ContextMaintenance(),
        )) {
            for (tokens in listOf(budget.compactThreshold, budget.hardLimit - 1, budget.hardLimit)) {
                val expected = if (tokens < budget.hardLimit) ContextMaintenance.Action.PROCEED
                    else ContextMaintenance.Action.STOP
                assertEquals(expected, guard.check(budget, { tokens }) { _, _ -> error("summary not authorized") })
            }
            assertFalse(guard.recoverOverflow(budget, { budget.hardLimit - 1 }, {}) {
                error("server rejection does not authorize a summary")
            })
            assertEquals(0, guard.attempts)
        }
    }

    @Test fun `explicit one time intent consumes its allowance below the soft line even if unsuccessful`() = runTest {
        for (installed in listOf(false, true)) {
            val guard = ContextMaintenance(intent = ContextCompactIntent.COMPACT_ONCE, autoCompactEnabled = { true })
            var tokens = budget.compactThreshold - 1
            assertEquals(
                if (installed) ContextMaintenance.Action.COMPACTED else ContextMaintenance.Action.PROCEED,
                guard.check(budget, { tokens }) { _, attempt ->
                    assertEquals(1, attempt)
                    if (installed) tokens = budget.targetTokens
                    installed
                },
            )
            val fallback = ContextBudget.forModel(32_000, 4_096)
            assertEquals(ContextMaintenance.Action.STOP, guard.check(fallback, { fallback.hardLimit }) { _, _ ->
                error("the explicit attempt cannot run again even on another model")
            })
            assertFalse(guard.recoverOverflow(fallback, { fallback.hardLimit - 1 }, {}) {
                error("the recovery path shares the explicit attempt limit")
            })
            assertEquals(1, guard.attempts)
        }
    }

    @Test fun `small window overflow only recovers with a smaller fitting local request`() = runTest {
        val small = ContextBudget.forModel(16_000, 4_096)
        val guard = ContextMaintenance(autoCompactEnabled = { true })
        var tokens = small.hardLimit + 10
        assertFalse(guard.recoverOverflow(small, { tokens }, { tokens = small.hardLimit }) {
            error("small windows cannot summarize after a server overflow")
        })
        assertTrue(guard.recoverOverflow(small, { tokens }, {
            assertFalse(it)
            tokens = 11_500
        }) { error("local trim already made room") })
        assertFalse(guard.recoverOverflow(small, { tokens }, {}) { error("small windows cannot summarize") })
        assertEquals(0, guard.attempts)
    }

    @Test fun `recovery counts against the same allowance and cancellation consumes an attempt`() = runTest {
        val guard = ContextMaintenance(maxCompactions = 2, autoCompactEnabled = { true })
        guard.check(budget, { budget.compactThreshold }) { _, _ -> false }
        val cancellation = CancellationException("stopped")
        try {
            guard.recoverOverflow(budget, { budget.compactThreshold }, {}) { throw cancellation }
            fail("expected cancellation")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
        assertEquals(2, guard.attempts)
        assertFalse(guard.recoverOverflow(budget, { budget.compactThreshold }, {}) {
            error("all attempts already spent")
        })
    }

    @Test fun `live pref disabling suppresses recovery after a prior attempt`() = runTest {
        var enabled = true
        val guard = ContextMaintenance(autoCompactEnabled = { enabled })
        guard.check(budget, { budget.compactThreshold }) { _, _ -> false }
        enabled = false
        assertFalse(guard.recoverOverflow(budget, { budget.compactThreshold }, {}) {
            error("the user has switched automatic compaction off")
        })
        assertEquals(1, guard.attempts)
    }

    @Test fun `model windows give different maintenance thresholds`() = runTest {
        val large = ContextBudget.forModel(1_000_000, 32_000)
        assertEquals(ContextMaintenance.Action.PROCEED,
            ContextMaintenance(autoCompactEnabled = { true }).check(large, { 128_000 }) { _, _ -> error("large model still fits") })
        val capped = ContextBudget.forModel(64_000, 16_384)
        assertEquals(ContextMaintenance.Action.STOP,
            ContextMaintenance(autoCompactEnabled = { true }).check(capped, { 64_000 }) { _, _ -> false })
    }
}
