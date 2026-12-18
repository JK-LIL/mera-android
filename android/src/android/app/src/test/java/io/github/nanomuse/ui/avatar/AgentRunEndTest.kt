package io.github.nanomuse.ui.avatar

import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.service.SessionBadgeStore
import com.openminis.app.service.ToolOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentRunEndTest {
    @Test fun `a normal reply is completed with or without a successful tool`() {
        assertEquals(AgentRunEnd.Completed, agentRunEnd(null, null))
        assertEquals(AgentRunEnd.Completed, agentRunEnd(ToolOutcome.Unknown, null))
        assertEquals(AgentRunEnd.Completed, agentRunEnd(ToolOutcome.Success, null))
    }

    @Test fun `message errors, tool errors and timeouts are failed`() {
        assertEquals(AgentRunEnd.Failed, agentRunEnd(null, "network down"))
        assertEquals(AgentRunEnd.Failed, agentRunEnd(ToolOutcome.Error, null))
        assertEquals(AgentRunEnd.Failed, agentRunEnd(ToolOutcome.Timeout, null))
        assertEquals(AgentRunEnd.Failed, agentRunEnd(ToolOutcome.Success, "interrupted"))
    }

    @Test fun `a stop stays cancelled even when an error accompanies it`() {
        assertEquals(AgentRunEnd.Cancelled, agentRunEnd(ToolOutcome.Cancelled, null))
        assertEquals(AgentRunEnd.Cancelled, agentRunEnd(ToolOutcome.Cancelled, "stopped"))
    }

    @Test fun `a text-only stop is recorded on the session and a fresh run resets it`() {
        val id = "agent-run-end-text-stop"
        try {
            SessionActivityTracker.setActive(id)
            // A Stop during a text-only reply has no running tool to clear.
            SessionActivityTracker.clearToolRunning(ToolOutcome.Cancelled, sessionId = id)
            SessionActivityTracker.markReplyIncomplete(id)
            SessionActivityTracker.setInactive(id)
            assertEquals(ToolOutcome.Cancelled, agentRunOutcome(id))
            assertEquals(AgentRunEnd.Cancelled, agentRunEnd(agentRunOutcome(id), null))

            SessionActivityTracker.setActive(id)
            // A new run starts from Unknown; its normal tool-less reply must still celebrate.
            assertEquals(ToolOutcome.Unknown, agentRunOutcome(id))
            assertEquals(AgentRunEnd.Completed, agentRunEnd(agentRunOutcome(id), null))
            SessionActivityTracker.setInactive(id)
        } finally {
            SessionActivityTracker.markReplyIncomplete(id)
            SessionActivityTracker.setInactive(id)
            SessionBadgeStore.clear(id)
        }
    }

    @Test fun `a stop before the tracker activates is still recorded`() {
        val id = "agent-run-end-early-stop"
        try {
            SessionActivityTracker.clearToolRunning(ToolOutcome.Cancelled, sessionId = id)
            assertEquals(ToolOutcome.Cancelled, agentRunOutcome(id))
            assertEquals(AgentRunEnd.Cancelled, agentRunEnd(agentRunOutcome(id), null))
        } finally {
            SessionActivityTracker.markReplyIncomplete(id)
            SessionActivityTracker.setInactive(id)
            SessionBadgeStore.clear(id)
        }
    }

    @Test fun `a failed result does not leak into the next run's completed reading`() {
        val id = "agent-run-end-failed-reset"
        try {
            SessionActivityTracker.setActive(id)
            SessionActivityTracker.markStreamError(id)
            SessionActivityTracker.setInactive(id)
            assertEquals(ToolOutcome.Error, agentRunOutcome(id))
            assertEquals(AgentRunEnd.Failed, agentRunEnd(agentRunOutcome(id), null))

            SessionActivityTracker.setActive(id)
            assertEquals(ToolOutcome.Unknown, agentRunOutcome(id))
            assertEquals(AgentRunEnd.Completed, agentRunEnd(agentRunOutcome(id), null))
            SessionActivityTracker.setInactive(id)
        } finally {
            SessionActivityTracker.markReplyIncomplete(id)
            SessionActivityTracker.setInactive(id)
            SessionBadgeStore.clear(id)
        }
    }

    @Test fun `outcome is read from the requested session rather than the last active one`() {
        val main = "agent-run-end-main"
        val side = "agent-run-end-side"
        try {
            SessionActivityTracker.setActive(main)
            SessionActivityTracker.setActive(side)
            SessionActivityTracker.markStreamError(side)
            SessionActivityTracker.setInactive(side)
            assertEquals(AgentRunEnd.Completed, agentRunEnd(agentRunOutcome(main), null))
            assertEquals(AgentRunEnd.Failed, agentRunEnd(agentRunOutcome(side), null))
        } finally {
            for (id in listOf(main, side)) {
                SessionActivityTracker.markReplyIncomplete(id)
                SessionActivityTracker.setInactive(id)
                SessionBadgeStore.clear(id)
            }
        }
    }
}
