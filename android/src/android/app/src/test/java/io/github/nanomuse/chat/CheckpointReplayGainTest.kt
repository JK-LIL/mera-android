package io.github.nanomuse.chat

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckpointReplayGainTest {
    private val summary = "A brief synthetic finding. ".repeat(82).take(1_899)
    private val wrapped = CheckpointReplay.wrapSummary(summary)
    private val largeWindow = ContextBudget.forModel(1_000_000, 16_384)

    private fun user(id: String, text: String) = LLMMessage(LLMMessage.Role.USER, text, dbMessageId = id)
    private fun assistant(id: String, text: String) =
        LLMMessage(LLMMessage.Role.ASSISTANT, text, dbMessageId = id)

    private fun conversation(turns: IntRange) = turns.flatMap { n -> listOf(
        user("u$n", "Review synthetic document $n."),
        assistant("a$n", "Simulated observation $n. ".repeat(650)),
    ) }

    private fun call(id: String, signature: String? = null) = assistant("$id-call", "").copy(
        contentParts = listOf(AgentContentPart.ToolUse(id, "read", JSONObject(), signature)),
    )

    private fun result(id: String, text: String) = user("$id-result", "").copy(
        contentParts = listOf(AgentContentPart.ToolResult(id, "read", text)),
    )

    private fun assertSingleSummary(messages: List<LLMMessage>, expected: String = wrapped) {
        val wireText = messages.flatMap { row ->
            if (row.contentParts.isEmpty()) listOf(row.content)
            else row.contentParts.filterIsInstance<AgentContentPart.Text>().map { it.text }
        }.joinToString("\n")
        assertEquals(1, Regex("<context-summary>").findAll(wireText).count())
        assertTrue(wireText.contains(expected))
    }

    @Test fun `manual compaction actually reduces the next request even when all raw turns fit`() {
        val covered = conversation(1..12)
        val snapshot = covered.map { it.copy() }
        val before = ContextEstimate.request(covered)
        assertEquals(1_899, summary.length)
        for (window in listOf(128_000, 1_000_000, Int.MAX_VALUE)) {
            val budget = ContextBudget.forModel(window, 16_384)
            assertTrue(budget.replayBudget(ContextEstimate.request(listOf(user("marker", wrapped)))) > before)
            val outbound = CheckpointReplay.plan(covered, emptyList(), wrapped, budget)
            val after = ContextEstimate.request(outbound.messages)
            assertTrue("window=$window: $before → $after", after < before)
            assertTrue(outbound.messages.any { it.dbMessageId == "u12" && it.content == covered[22].content })
            assertFalse(outbound.messages.any { it.dbMessageId == "a1" })
            assertSingleSummary(outbound.messages)
        }
        assertEquals(snapshot, covered)
    }

    @Test fun `next send injects one checkpoint into structured request without touching following rows`() {
        val stored = conversation(1..12)
        val image = AgentContentPart.ImageData(byteArrayOf(1, 2, 3), "image/png")
        val request = user("request", "New question").copy(
            contentParts = listOf(AgentContentPart.Text("New question"), image),
        )
        val tool = call("new")
        val output = result("new", "uncovered output".repeat(100))
        val post = listOf(request, tool, output)
        val outbound = CheckpointReplay.plan(stored, post, wrapped, largeWindow).messages
        val injected = outbound.single { it.dbMessageId == "request" }
        assertEquals(AgentContentPart.Text("$wrapped\n\n"), injected.contentParts.first())
        assertEquals(request.contentParts, injected.contentParts.drop(1))
        assertSame(image, injected.contentParts.last())
        assertEquals(listOf(tool, output), outbound.takeLast(2))
        assertTrue(ContextEstimate.request(outbound) < ContextEstimate.request(stored + post))
        assertSingleSummary(outbound)
    }

    @Test fun `reloaded rows and a fresh large window still reduce provider context`() {
        val persisted = conversation(1..12)
        val post = listOf(user("new-request", "Compare the saved findings."))
        val first = CheckpointReplay.plan(persisted, post, wrapped, largeWindow).messages
        val copiedRows = persisted.map { it.copy() }
        val copiedPost = post.map { it.copy() }
        val reloaded = CheckpointReplay.plan(copiedRows, copiedPost, CheckpointReplay.wrapSummary(summary),
            ContextBudget.forModel(1_000_000, 16_384), ContextEstimate.Calibration()).messages
        assertEquals(first, reloaded)
        assertTrue(ContextEstimate.request(reloaded) < ContextEstimate.request(copiedRows + copiedPost))
        assertSingleSummary(reloaded)
    }

    @Test fun `accepted optional cap survives reloading onto a larger model`() {
        val covered = conversation(1..12)
        val smallWindow = ContextBudget.forModel(32_000, 4_096)
        val first = CheckpointReplay.plan(covered, emptyList(), wrapped, smallWindow)
        val acceptance = CheckpointReplay.choose(ContextEstimate.request(covered), first, ::measure) {
            error("The first candidate already fits and shrinks the request")
        }
        assertTrue(acceptance.accepted)
        val savedCap = checkNotNull(acceptance.acceptedOptionalTokens)
        assertTrue(savedCap > 0)
        val uncapped = CheckpointReplay.plan(covered, emptyList(), wrapped, largeWindow)
        assertTrue(uncapped.optionalReplayTokens > savedCap)

        val restoredCap = CheckpointReplay.optionalTokenCap(CheckpointReplay.BOUNDED_REPLAY_MARKER, savedCap)
        val reloaded = CheckpointReplay.plan(covered.map { it.copy() }, emptyList(), wrapped, largeWindow,
            maxOptionalTokens = restoredCap)
        assertEquals(first.messages, reloaded.messages)
        assertEquals(savedCap, reloaded.optionalReplayTokens)
        assertEquals(0, CheckpointReplay.optionalTokenCap(CheckpointReplay.BOUNDED_REPLAY_MARKER, null))
        assertEquals(Int.MAX_VALUE, CheckpointReplay.optionalTokenCap(2, null))
    }

    @Test fun `second compaction automatically retries smaller replay and stays smaller after reload`() {
        val firstCovered = conversation(1..12)
        val newlyCovered = listOf(user("u13", "Review a final short finding."),
            assistant("a13", "A newly recorded observation. ".repeat(50)))
        val oldCap = CheckpointReplay.optionalTokenCap(CheckpointReplay.BOUNDED_REPLAY_MARKER, 0)
        val before = CheckpointReplay.plan(firstCovered, newlyCovered, wrapped, largeWindow,
            maxOptionalTokens = oldCap)
        val allCovered = firstCovered + newlyCovered
        val secondSummary = CheckpointReplay.wrapSummary("The first findings and the follow-up are consolidated.")
        val firstCandidate = CheckpointReplay.plan(allCovered, emptyList(), secondSummary, largeWindow)
        val beforeTokens = measure(before.messages)
        assertTrue(measure(firstCandidate.messages) >= beforeTokens)
        var retried = 0
        val selection = CheckpointReplay.choose(beforeTokens, firstCandidate, ::measure) {
            retried++
            CheckpointReplay.plan(allCovered, emptyList(), secondSummary, largeWindow, allowOptional = false)
        }
        assertEquals(1, retried)
        assertTrue(selection.accepted)
        assertTrue(selection.afterTokens < beforeTokens)
        assertEquals(0, selection.acceptedOptionalTokens)
        val restoredCap = CheckpointReplay.optionalTokenCap(CheckpointReplay.BOUNDED_REPLAY_MARKER,
            selection.acceptedOptionalTokens)
        val reloaded = CheckpointReplay.plan(allCovered.map { it.copy() }, emptyList(), secondSummary,
            largeWindow, maxOptionalTokens = restoredCap)
        assertEquals(selection.plan.messages, reloaded.messages)
        assertSingleSummary(reloaded.messages, secondSummary)
        assertFalse(reloaded.messages.any { it.content.contains(summary) })
        assertTrue(reloaded.messages.any { it.dbMessageId == "u13" && it.content == newlyCovered[0].content })
    }

    private fun measure(messages: List<LLMMessage>) = ContextEstimate.request(messages)

    @Test fun `an uncovered result keeps its covered call even with zero optional budget`() {
        val cross = call("cross")
        val carrier = result("cross", "not yet summarized")
        val nextUser = user("next", "Use the result.")
        val unrelated = call("covered-only")
        val covered = conversation(1..12) + listOf(unrelated, result("covered-only", "Old output"), cross)
        val replay = CheckpointReplay.plan(covered, listOf(carrier, nextUser), wrapped, largeWindow,
            allowOptional = false).messages
        assertFalse(replay.any { it.dbMessageId == unrelated.dbMessageId })
        val callIndex = replay.indexOfFirst { it === cross }
        val resultIndex = replay.indexOfFirst { it === carrier }
        assertTrue(callIndex >= 0 && resultIndex > callIndex)
        assertEquals(nextUser.dbMessageId, replay.last().dbMessageId)
        assertSingleSummary(replay)
    }

    @Test fun `zero optional replay keeps the latest complete unsigned tool iteration`() {
        val request = user("current", "Compare the two read operations.")
        val oldCall = call("old-unsigned")
        val oldResult = result("old-unsigned", "Earlier synthetic output. ".repeat(500))
        val latestCall = call("latest-unsigned")
        val latestResult = result("latest-unsigned", "Most recent synthetic output.")
        val covered = conversation(1..12) + listOf(request, oldCall, oldResult, latestCall, latestResult)
        val mandatory = CheckpointReplay.plan(covered, emptyList(), wrapped, largeWindow,
            allowOptional = false)
        assertEquals(0, mandatory.optionalReplayTokens)
        assertEquals(listOf(request, latestCall, latestResult), mandatory.messages.dropLast(1))
        assertSingleSummary(mandatory.messages)
        assertTrue(measure(mandatory.messages) < measure(covered))

        val restoredCap = CheckpointReplay.optionalTokenCap(CheckpointReplay.BOUNDED_REPLAY_MARKER, 0)
        val reloaded = CheckpointReplay.plan(covered.map { it.copy() }, emptyList(), wrapped, largeWindow,
            maxOptionalTokens = restoredCap)
        assertEquals(mandatory.messages, reloaded.messages)
        assertEquals(0, reloaded.optionalReplayTokens)
    }

    @Test fun `covered latest tool pair keeps its result image and provider signature intact`() {
        val request = user("current", "Use the identified document")
        val signed = call("signed", "fixture-signature")
        val image = byteArrayOf(1, 4, 9)
        val signedResult = result("signed", "image result").copy(contentParts = listOf(
            AgentContentPart.ToolResult("signed", "read", "image result", imageData = image,
                imageMimeType = "image/png"),
        ))
        val covered = conversation(1..12) + listOf(request, signed, signedResult)
        val replay = CheckpointReplay.plan(covered, emptyList(), wrapped, largeWindow,
            allowOptional = false).messages
        assertTrue(replay.any { it === request })
        assertTrue(replay.indexOfFirst { it === signed } in 0 until replay.indexOfFirst { it === signedResult })
        val retained = replay.single { it.dbMessageId == "signed-result" }
        assertSame(image, (retained.contentParts.single() as AgentContentPart.ToolResult).imageData)
        assertTrue(ContextEstimate.request(replay) < ContextEstimate.request(covered))
    }

    @Test fun `the latest request carries its legacy attachments through idle compaction`() {
        val image = LLMMessage.ImagePart(byteArrayOf(6, 7, 8), "image/png")
        val audio = LLMMessage.AudioPart("wav", "sample")
        val activeRequest = user("current", "Refer to both attachments").copy(
            imageParts = listOf(image), audioParts = listOf(audio),
        )
        val covered = conversation(1..12) + listOf(activeRequest, assistant("answer", "Extra narration".repeat(500)))
        val internalReminder = user("reminder", "<system-reminder>Continue</system-reminder>")
        val replay = CheckpointReplay.plan(covered, listOf(internalReminder), wrapped, largeWindow,
            allowOptional = false).messages
        val retained = replay.single { it.dbMessageId == "current" }
        assertEquals(activeRequest.content, retained.content)
        assertSame(image, retained.imageParts.single())
        assertSame(audio, retained.audioParts.single())
        assertTrue(replay.any { it === internalReminder })
        assertSingleSummary(replay)
    }

    @Test fun `adding a checkpoint to wholly indispensable input is still genuinely negative gain`() {
        val onlyRequest = user("only", "Retain exactly this original request.").copy(
            imageParts = listOf(LLMMessage.ImagePart(byteArrayOf(9), "image/png")),
        )
        val original = listOf(onlyRequest)
        val candidate = CheckpointReplay.plan(original, emptyList(), wrapped, largeWindow)
        val before = measure(original)
        val selection = CheckpointReplay.choose(before, candidate, ::measure) {
            CheckpointReplay.plan(original, emptyList(), wrapped, largeWindow, allowOptional = false)
        }
        assertSame(onlyRequest, selection.plan.messages.first())
        assertTrue(selection.afterTokens > before)
        assertFalse(selection.accepted)
        assertNull(selection.acceptedOptionalTokens)
        assertSingleSummary(selection.plan.messages)
    }
}
