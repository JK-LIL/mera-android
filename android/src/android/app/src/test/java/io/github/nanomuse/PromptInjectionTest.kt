package io.github.nanomuse

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import io.github.nanomuse.chat.CheckpointReplay
import io.github.nanomuse.chat.ContextBudget
import io.github.nanomuse.chat.ContextEstimate
import io.github.nanomuse.injection.InjectionConfig
import io.github.nanomuse.injection.InjectionMode
import io.github.nanomuse.injection.InjectionOrigin
import io.github.nanomuse.injection.InjectionPosition
import io.github.nanomuse.injection.InjectionRequest
import io.github.nanomuse.injection.InjectionTool
import io.github.nanomuse.injection.InjectionTurn
import io.github.nanomuse.injection.RevisitRecord
import io.github.nanomuse.injection.RevisitTracker
import io.github.nanomuse.injection.RevisitTurnGate
import io.github.nanomuse.injection.appendInjectionSuffix
import io.github.nanomuse.injection.definition
import io.github.nanomuse.injection.executeInjectionTool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PromptInjectionTest {
    private val hour = 3_600_000L
    private val last = 1_800_000_000_000L
    private val enabled = InjectionConfig(revisitEnabled = true)

    /** Recreating the tracker simulates a cold open; retaining it simulates a warm one. */
    private class StampStore(var exchange: Long) {
        var consumedExchange: Long = 0
        var exchangeWrites = 0
        var consumeWrites = 0

        fun tracker() = RevisitTracker(
            { exchange }, { exchange = it; exchangeWrites++ },
            { consumedExchange }, { consumedExchange = it; consumeWrites++ },
        )
    }

    @Test fun coldOpenRequiresAnActualPreviousLocalExchange() {
        val store = StampStore(0)
        val tracker = store.tracker()
        tracker.opened(last + 24 * hour)
        assertNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(0, store.consumeWrites)
    }

    @Test fun warmReopenUsesDefaultThresholdIncludingTheExactBoundary() {
        val store = StampStore(last)
        val tracker = store.tracker()
        assertNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        tracker.opened(last + 3 * hour - 1)
        assertNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        tracker.closed()
        tracker.opened(last + 3 * hour)
        val claim = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(3 * hour, tracker.consume(claim, enabled))
        assertEquals(1, store.consumeWrites)
    }

    @Test fun remainingInForegroundDoesNotCreateAReopen() {
        val tracker = StampStore(last).tracker()
        tracker.opened(last)
        tracker.opened(last + 4 * hour) // duplicate start, not an actual background → foreground transition
        assertNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        tracker.closed()
        assertNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        tracker.opened(last + 4 * hour)
        assertNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
    }

    @Test fun firstSidebarEnableCanPickUpAnAlreadyQualifiedOpening() {
        val defaults = InjectionConfig()
        assertFalse(defaults.revisitEnabled)
        val switched = defaults.copy(revisitEnabled = true)
        val revisitOnly = InjectionRequest.build(switched, InjectionOrigin.LOCAL, revisitMillis = 4 * hour)
        assertTrue("4 hours" in revisitOnly.suffix.orEmpty())
        assertTrue(revisitOnly.tools.isEmpty())
        assertNull(revisitOnly.persona)
        val changedSeparately = defaults.copy(
            timeMode = InjectionMode.TOOL, weatherMode = InjectionMode.ALWAYS, weatherCity = "Synthetic City",
            customEnabled = true, customPrompt = "existing custom text", customPosition = InjectionPosition.AFTER_PERSONA,
        )
        assertEquals(changedSeparately, changedSeparately.copy(revisitEnabled = true).copy(revisitEnabled = false))
        val tracker = StampStore(last).tracker()
        tracker.opened(last + 4 * hour)
        assertNull(tracker.peek(InjectionOrigin.LOCAL, defaults))
        val claim = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, switched))
        assertEquals(4 * hour, tracker.consume(claim, switched))
        assertNull(tracker.peek(InjectionOrigin.LOCAL, switched))
    }

    @Test fun recoveringAbortedPreflightDoesNotConsumeTheNextLocalTurn() {
        val store = StampStore(last)
        val tracker = store.tracker()
        tracker.opened(last + 4 * hour)
        val rejectedDraft = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(0, store.consumeWrites) // estimate/dialog/failed user-row insert only peeks
        val committedDraft = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(4 * hour, tracker.consume(committedDraft, enabled))
        assertNull(tracker.consume(rejectedDraft, enabled))
        assertEquals(1, store.consumeWrites)
    }

    @Test fun nonLocalWorkCannotConsumeOpportunityOrMoveTheLocalAnchor() {
        val store = StampStore(last)
        val tracker = store.tracker()
        tracker.opened(last + 5 * hour)
        // Scheduled tasks, hub work, retry and continuation do not own a fresh local send.
        repeat(3) {
            assertNull(tracker.peek(InjectionOrigin.OTHER, enabled))
            tracker.recordExchange(last + 5 * hour + it, InjectionOrigin.OTHER)
        }
        assertEquals(last, store.exchange)
        assertEquals(0, store.exchangeWrites)
        val local = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(5 * hour, tracker.consume(local, enabled))
    }

    @Test fun consumedAnchorDoesNotRearmAfterProcessDeathWithoutAnotherLocalExchange() {
        val store = StampStore(last)
        val first = store.tracker()
        first.opened(last + 3 * hour)
        val claim = checkNotNull(first.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(3 * hour, first.consume(claim, enabled))

        val restarted = store.tracker()
        restarted.opened(last + 5 * hour)
        assertNull(restarted.peek(InjectionOrigin.LOCAL, enabled))
        // A successful fresh local exchange becomes the next real anchor, not a new opening.
        restarted.recordExchange(last + 5 * hour, InjectionOrigin.LOCAL)
        assertEquals(1, store.exchangeWrites)
        assertNull(restarted.peek(InjectionOrigin.LOCAL, enabled))
        restarted.closed()
        restarted.opened(last + 8 * hour)
        assertNotNull(restarted.peek(InjectionOrigin.LOCAL, enabled))
    }

    @Test fun claimFromAnOlderForegroundEpisodeCannotConsumeTheNewOne() {
        val tracker = StampStore(last).tracker()
        tracker.opened(last + 3 * hour)
        val stale = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        tracker.closed()
        tracker.opened(last + 5 * hour)
        assertNull(tracker.consume(stale, enabled))
        val current = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(5 * hour, tracker.consume(current, enabled))
    }

    @Test fun thresholdIsRecheckedAtCommitAndDoesNotBurnAnUnsentOpening() {
        val store = StampStore(last)
        val tracker = store.tracker()
        tracker.opened(last + 4 * hour)
        val claim = checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertNull(tracker.consume(claim, enabled.copy(revisitEnabled = false)))
        assertNull(tracker.consume(claim, enabled.copy(revisitHours = 5)))
        assertEquals(0, store.consumeWrites)
        assertEquals(4 * hour, tracker.consume(claim, enabled.copy(revisitHours = 4)))
    }

    @Test fun clockRollbackDoesNotArmAnOpeningOrMoveTheAnchorBackwards() {
        val store = StampStore(last)
        val tracker = store.tracker()
        tracker.opened(last - hour)
        tracker.recordExchange(last - hour, InjectionOrigin.LOCAL)
        assertNull(tracker.peek(InjectionOrigin.LOCAL, enabled))
        assertEquals(last, store.exchange)
        assertEquals(0, store.exchangeWrites)
    }

    @Test fun timeAndWeatherModesChooseToolsOrTextIndependently() {
        for (timeMode in InjectionMode.entries) for (weatherMode in InjectionMode.entries) {
            val request = InjectionRequest.build(
                InjectionConfig(timeMode = timeMode, weatherMode = weatherMode, weatherCity = "Synthetic City"),
                InjectionOrigin.LOCAL,
                deviceTime = "2099-01-01T06:30:00+08:00",
                weather = "Synthetic forecast: sleet, -2 °C",
            )
            val label = "time=$timeMode weather=$weatherMode"
            assertEquals(label, timeMode == InjectionMode.TOOL, InjectionTool.DEVICE_TIME in request.tools)
            assertEquals(label, weatherMode == InjectionMode.TOOL, InjectionTool.CITY_WEATHER in request.tools)
            assertEquals(label, timeMode == InjectionMode.ALWAYS, "2099-01-01T06:30:00+08:00" in request.suffix.orEmpty())
            assertEquals(label, weatherMode == InjectionMode.ALWAYS, "Synthetic forecast: sleet, -2 °C" in request.suffix.orEmpty())
        }
    }

    @Test fun cityMustBeExplicitAndFailureDoesNotFabricateWeatherOrSuppressCustomText() {
        val configured = InjectionConfig(weatherMode = InjectionMode.TOOL, weatherCity = "   ")
        val noTool = InjectionRequest.build(configured, InjectionOrigin.LOCAL)
        assertFalse(InjectionTool.CITY_WEATHER in noTool.tools)
        val noCity = InjectionRequest.build(
            configured.copy(weatherMode = InjectionMode.ALWAYS), InjectionOrigin.LOCAL, weather = "unexpected snapshot",
        )
        assertNull(noCity.suffix)
        val failedLookup = InjectionRequest.build(
            configured.copy(
                weatherMode = InjectionMode.ALWAYS, weatherCity = "Synthetic City",
                customEnabled = true, customPrompt = "fixture custom instruction",
            ), InjectionOrigin.LOCAL, weather = null,
        )
        assertTrue("fixture custom instruction" in failedLookup.suffix.orEmpty())
        assertFalse("weather" in failedLookup.suffix.orEmpty().lowercase())
        assertTrue(failedLookup.tools.isEmpty())
    }

    @Test fun disabledToolsNeverInvokeDataSourcesAndEnabledToolsDispatchOnlyTheirOwnSource() = runTest {
        var timeReads = 0
        var weatherReads = 0
        val time = { timeReads++; "fixture clock" }
        val weather: suspend () -> String? = { weatherReads++; null }
        val config = InjectionConfig(timeMode = InjectionMode.TOOL, weatherMode = InjectionMode.ALWAYS, weatherCity = "Synthetic City")
        val timeOnly = InjectionRequest.build(config, InjectionOrigin.LOCAL)
        assertEquals(setOf(InjectionTool.DEVICE_TIME), timeOnly.tools)
        assertFalse(executeInjectionTool(InjectionTool.CITY_WEATHER, timeOnly.tools, time, weather).success)
        assertEquals(0, weatherReads)
        val timeResult = executeInjectionTool(InjectionTool.DEVICE_TIME, timeOnly.tools, time, weather)
        assertTrue(timeResult.success)
        assertEquals("fixture clock", timeResult.output)
        assertEquals(1, timeReads)
        assertEquals(0, weatherReads)

        val weatherOnly = InjectionRequest.build(config.copy(timeMode = InjectionMode.OFF, weatherMode = InjectionMode.TOOL), InjectionOrigin.LOCAL)
        val unavailable = executeInjectionTool(InjectionTool.CITY_WEATHER, weatherOnly.tools, time, weather)
        assertFalse(unavailable.success)
        assertTrue(unavailable.output.isNotBlank())
        assertEquals(1, weatherReads)
        assertEquals(1, timeReads)
        // Only the configured city may be resolved; the model cannot supply an argument to either tool.
        assertTrue(InjectionTool.CITY_WEATHER.definition.parameters.isEmpty())
        assertTrue(InjectionTool.DEVICE_TIME.definition.parameters.isEmpty())
    }

    @Test fun toolSchemasAndAfterPersonaTextAreChargedAsFixedContext() {
        val role = "Role description. "
        val request = InjectionRequest.build(
            InjectionConfig(
                customEnabled = true, customPrompt = "角色之后的说明📎", customPosition = InjectionPosition.AFTER_PERSONA,
                timeMode = InjectionMode.TOOL, weatherMode = InjectionMode.TOOL, weatherCity = "Synthetic City",
            ),
            InjectionOrigin.LOCAL,
        )
        val baseFixed = ContextEstimate.request(emptyList(), role)
        val customFixed = ContextEstimate.request(emptyList(), request.afterPersona(role))
        val combinedFixed = ContextEstimate.request(emptyList(), request.afterPersona(role), request.tools.map { it.definition })
        val ordinary = ContextBudget.forModel(128_000, 4096, baseFixed)
        val injected = ContextBudget.forModel(128_000, 4096, combinedFixed)
        assertTrue(customFixed > baseFixed)
        assertTrue(combinedFixed > customFixed)
        assertNull(request.suffix)
        assertTrue(injected.replayBudget() < ordinary.replayBudget())
    }

    @Test fun automationCannotInheritStaticContextToolsOrAClaim() {
        val config = enabled.copy(
            timeMode = InjectionMode.ALWAYS, weatherMode = InjectionMode.TOOL, weatherCity = "Synthetic City",
            customEnabled = true, customPrompt = "must not spill to routine",
        )
        val request = InjectionRequest.build(
            config, InjectionOrigin.OTHER, revisitMillis = 4 * hour, deviceTime = "fixture time", weather = "fixture weather",
        )
        assertNull(request.suffix)
        assertTrue(request.tools.isEmpty())
    }

    @Test fun requestOverlayCopiesOnlyItsUserRowAndLeavesAttachmentsAndToolHistoryIntact() {
        val image = byteArrayOf(1, 2, 3)
        val imagePart = AgentContentPart.ImageData(image, "image/png", linuxPath = "/test/image.png")
        val audio = LLMMessage.AudioPart("wav", "AQID")
        val old = LLMMessage(LLMMessage.Role.USER, "older message", dbMessageId = "u0")
        val original = LLMMessage(
            LLMMessage.Role.USER, "用户原文\n🙂", audioParts = listOf(audio),
            contentParts = listOf(AgentContentPart.Text("用户原文\n🙂"), imagePart), dbMessageId = "u1",
        )
        val toolResult = LLMMessage(
            LLMMessage.Role.USER, "", dbMessageId = "tool-result",
            contentParts = listOf(AgentContentPart.ToolResult("result-id", "fixture", "synthetic result")),
        )
        val durableHistory = listOf(old, original, toolResult)
        val suffix = "\n\nfixture context"
        val outbound = appendInjectionSuffix(durableHistory, original.dbMessageId, suffix)
        assertEquals(3, outbound.size)
        assertSame(old, outbound[0])
        assertSame(toolResult, outbound[2])
        assertEquals(original.content + suffix, outbound[1].content)
        assertEquals(original.contentParts + AgentContentPart.Text(suffix), outbound[1].contentParts)
        assertSame(imagePart, outbound[1].contentParts[1])
        assertSame(audio, outbound[1].audioParts.single())
        assertEquals("用户原文\n🙂", durableHistory[1].content)
        assertEquals(listOf(AgentContentPart.Text("用户原文\n🙂"), imagePart), durableHistory[1].contentParts)
        assertEquals(outbound, appendInjectionSuffix(outbound, original.dbMessageId, suffix))
        assertSame(durableHistory, appendInjectionSuffix(durableHistory, "missing", suffix))
        assertSame(durableHistory, appendInjectionSuffix(durableHistory, toolResult.dbMessageId, suffix))
    }

    @Test fun legacyOverlayPreservesPlainTextAndSeparateMediaAndIsCountedOnlyOnce() {
        val message = LLMMessage(
            LLMMessage.Role.USER, "legacy caption",
            imageParts = listOf(LLMMessage.ImagePart(byteArrayOf(7), "image/png")),
            audioParts = listOf(LLMMessage.AudioPart("wav", "Bw==")), dbMessageId = "legacy",
        )
        val history = listOf(message)
        val suffix = "FFFF".repeat(40)
        val outbound = appendInjectionSuffix(history, "legacy", suffix)
        assertEquals("legacy caption" + suffix, outbound.single().content)
        assertTrue(outbound.single().contentParts.isEmpty())
        assertSame(message.imageParts, outbound.single().imageParts)
        assertSame(message.audioParts, outbound.single().audioParts)
        assertEquals(ContextEstimate.text(suffix), ContextEstimate.request(outbound) - ContextEstimate.request(history))
    }

    @Test fun customPositionSwitchDoesNotDuplicateOrChangeTheStoredConversation() {
        val prompt = "‹只在一个位置的测试💬›"
        val config = InjectionConfig(customEnabled = true, customPrompt = prompt)
        val role = "Synthetic role description. "
        val rules = "Stable system rules"
        val user = LLMMessage(LLMMessage.Role.USER, "用户原文", dbMessageId = "now")
        val history = listOf(LLMMessage(LLMMessage.Role.ASSISTANT, "old reply", dbMessageId = "old"), user)

        val head = InjectionRequest.build(config.copy(customPosition = InjectionPosition.AFTER_PERSONA), InjectionOrigin.LOCAL)
        val identity = head.afterPersona(role)
        val headSystem = identity + rules
        assertTrue(headSystem.indexOf(role.trimEnd()) < headSystem.indexOf(prompt))
        assertTrue(headSystem.indexOf(prompt) < headSystem.indexOf(rules))
        assertEquals(1, headSystem.windowed(prompt.length).count { it == prompt })
        assertEquals(identity, head.afterPersona(identity))
        assertSame(history, appendInjectionSuffix(history, "now", head.suffix))

        val tail = InjectionRequest.build(config.copy(customPosition = InjectionPosition.CONTEXT_BOTTOM), InjectionOrigin.LOCAL)
        assertEquals(role, tail.afterPersona(role))
        val outboundTail = appendInjectionSuffix(history, "now", tail.suffix)
        assertTrue(outboundTail.last().content.indexOf(user.content) < outboundTail.last().content.indexOf(prompt))
        assertEquals(1, outboundTail.last().content.windowed(prompt.length).count { it == prompt })
        assertEquals(outboundTail, appendInjectionSuffix(history, "now", tail.suffix))
        assertEquals(user, history.last())

        for (position in InjectionPosition.entries) {
            val disabled = InjectionRequest.build(config.copy(customPosition = position, customEnabled = false), InjectionOrigin.LOCAL)
            assertEquals(role, disabled.afterPersona(role))
            assertSame(history, appendInjectionSuffix(history, "now", disabled.suffix))
        }
    }

    @Test fun customTailCanCrossAHardLimitWithoutChangingStoredHistoryOrTheNextTurn() {
        val history = listOf(LLMMessage(LLMMessage.Role.USER, "text".repeat(3980), dbMessageId = "near-hard"))
        val config = InjectionConfig(customEnabled = true, customPrompt = "预算💬".repeat(500))
        val request = InjectionRequest.build(config, InjectionOrigin.LOCAL)
        val outbound = appendInjectionSuffix(history, "near-hard", request.suffix)
        val system = "Role"
        val fixed = ContextEstimate.request(emptyList(), system)
        val budget = ContextBudget.forModel(contextWindow = 5_000, maxOutputTokens = 1_000, fixedTokens = fixed)
        val baseline = ContextEstimate.request(history, system)
        val estimated = ContextEstimate.request(outbound, system)
        assertEquals(ContextBudget.Preflight.PROCEED, ContextBudget.preflight(budget, baseline, false))
        assertEquals(ContextBudget.Preflight.EXHAUSTED, ContextBudget.preflight(budget, estimated, false))
        assertEquals(estimated, ContextEstimate.request(appendInjectionSuffix(history, "near-hard", request.suffix), system))
        assertEquals(baseline, ContextEstimate.request(history, system))
        assertSame(history, appendInjectionSuffix(history, "near-hard", null))
    }

    @Test fun compactReplayAndRetryRebuildOneRequestOverlayFromUntouchedRows() {
        val covered = listOf(
            LLMMessage(LLMMessage.Role.USER, "Old synthetic chat", dbMessageId = "old-u"),
            LLMMessage(LLMMessage.Role.ASSISTANT, "Old synthetic answer".repeat(100), dbMessageId = "old-a"),
        )
        val user = LLMMessage(LLMMessage.Role.USER, "新的问题", dbMessageId = "new-u")
        val call = LLMMessage(
            LLMMessage.Role.ASSISTANT, "", dbMessageId = "call-row",
            contentParts = listOf(AgentContentPart.ToolUse("round-id", "fixture", JSONObject())),
        )
        val result = LLMMessage(
            LLMMessage.Role.USER, "", dbMessageId = "result-row",
            contentParts = listOf(AgentContentPart.ToolResult("round-id", "fixture", "synthetic output")),
        )
        val persisted = listOf(user, call, result)
        val budget = ContextBudget.forModel(32_000, 4096)
        val summary = CheckpointReplay.wrapSummary("Synthetic checkpoint.")
        val custom = "one synthetic context marker"
        val config = enabled.copy(customEnabled = true, customPrompt = custom)
        val turn = InjectionTurn(
            InjectionOrigin.LOCAL, checkNotNull(user.dbMessageId), 4 * hour,
            config, weatherScope = null, deviceTime = null, weather = null,
        )
        fun compacted() = CheckpointReplay.plan(covered, persisted, summary, budget, allowOptional = false).messages
        val initial = appendInjectionSuffix(compacted(), turn.userId, turn.request().suffix)
        val fallback = appendInjectionSuffix(compacted(), turn.userId, turn.request().suffix)
        assertEquals(initial, fallback)
        val initialUser = initial.single { it.dbMessageId == user.dbMessageId }
        val nextRequest = appendInjectionSuffix(compacted(), turn.userId, turn.request(includeRevisit = false).suffix)
        val continued = nextRequest.single { it.dbMessageId == user.dbMessageId }
        assertTrue("4 hours" in initialUser.content)
        assertFalse("4 hours" in continued.content)
        assertEquals(1, initialUser.content.windowed(custom.length).count { it == custom })
        assertEquals(1, continued.content.windowed(custom.length).count { it == custom })
        assertEquals(listOf(call, result), nextRequest.takeLast(2))
        assertFalse(compacted().any { custom in it.content })
        assertFalse(compacted().any { "4 hours" in it.content })
        assertEquals("新的问题", persisted.first().content)
    }

    @Test fun persistedRevisitIsAnIdempotentDisplayRecordNotExecutableToolHistory() {
        val original = "用户原文\nA literal <tag> and a quote: \"💬\""
        val media = JSONObject().put("relativePath", "fake/pasted.txt").put("mimeType", "text/plain")
        val parts = JSONArray()
            .put(JSONObject().put("type", "text").put("value", original))
            .put(JSONObject().put("type", "mediaRef").put("value", media))
        val serialized = " [\n  ${parts.getJSONObject(0)},\n  ${parts.getJSONObject(1)}\n ]\t"
        val saved = RevisitRecord.append(serialized, 4 * hour)
        assertTrue(saved.startsWith(serialized.substringBeforeLast(']')))
        assertEquals(saved, RevisitRecord.append(saved, 5 * hour)) // no second notice on a retry
        assertEquals(serialized, RevisitRecord.append(serialized, null))
        val restored = JSONArray(saved)
        val values = (0 until restored.length()).map { restored.getJSONObject(it) }
        assertEquals(original, values[0].getString("value"))
        assertTrue(media.similar(values[1].getJSONObject("value")))
        assertEquals(listOf(4 * hour), values.mapNotNull(RevisitRecord::elapsed))
        assertFalse(values.any { it.optString("type") in setOf("toolUse", "toolResult") })
        assertNull(RevisitRecord.elapsed(JSONObject().put("type", "nmInjectionRevisit").put("value", "4 fake")))
    }

    @Test fun realSaveGateAnnotatesOnlyOneRowAcrossSessionsWhileAutomationWritesNormally() = runTest {
        val store = StampStore(last)
        val tracker = store.tracker()
        val gate = RevisitTurnGate(tracker)
        tracker.opened(last + 4 * hour)
        val entered = CompletableDeferred<Long?>()
        val finish = CompletableDeferred<Unit>()
        val first = async {
            gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed ->
                entered.complete(elapsed)
                finish.await()
                "first local row"
            }
        }
        assertEquals(4 * hour, entered.await())
        val second = async {
            gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed ->
                assertNull(elapsed)
                "second local row"
            }
        }
        val auto = gate.save(InjectionOrigin.OTHER, { error("Automation must not read local settings") }) { elapsed ->
            assertNull(elapsed)
            "routine row"
        }
        assertEquals("routine row" to null, auto)
        finish.complete(Unit)
        assertEquals("first local row" to 4 * hour, first.await())
        assertEquals("second local row" to null, second.await())
        assertEquals(1, store.consumeWrites)
    }

    @Test fun optionalRecordMustNotPushAnOtherwiseValidUserRowOverStorageCap() = runTest {
        val store = StampStore(last)
        val tracker = store.tracker()
        val gate = RevisitTurnGate(tracker)
        tracker.opened(last + 4 * hour)
        val original = JSONArray().put(JSONObject().put("type", "text").put("value", "original text")).toString()
        // Set a synthetic storage cap at the exact length of the existing row.
        val capped = gate.save(InjectionOrigin.LOCAL, { enabled }, canStore = {
            RevisitRecord.append(original, it).length <= original.length
        }) { elapsed -> RevisitRecord.append(original, elapsed) }
        assertEquals(original to null, capped)
        assertEquals(0, store.consumeWrites)
        val next = gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed -> RevisitRecord.append("[]", elapsed) }
        assertEquals(4 * hour, next.second)
        assertEquals(4 * hour, RevisitRecord.elapsed(JSONArray(next.first).getJSONObject(0)))
    }

    @Test fun failedClaimPersistenceDoesNotBlockTheActualChatWrite() = runTest {
        val tracker = RevisitTracker({ last }, {}, { 0L }, { throw IllegalStateException("fixture disk failure") })
        val gate = RevisitTurnGate(tracker)
        tracker.opened(last + 4 * hour)
        var writes = 0
        val sent = gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed ->
            assertNull(elapsed)
            writes++
            "untouched row"
        }
        assertEquals("untouched row" to null, sent)
        assertEquals(1, writes)
    }

    @Test fun cancellingACommittedSendDoesNotPermitADuplicateAfterColdOpen() = runTest {
        val store = StampStore(last)
        val tracker = store.tracker()
        val gate = RevisitTurnGate(tracker)
        tracker.opened(last + 4 * hour)
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val rows = mutableListOf<String>()
        val pendingSend = launch {
            gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed ->
                entered.complete(Unit)
                finish.await()
                RevisitRecord.append("[]", elapsed).also(rows::add)
            }
        }
        entered.await()
        pendingSend.cancel() // Stop may race a Room insert after acceptance.
        finish.complete(Unit)
        pendingSend.join()
        assertTrue(pendingSend.isCancelled)
        val row = JSONArray(rows.single())
        assertEquals(4 * hour, RevisitRecord.elapsed(row.getJSONObject(0)))
        val reopened = store.tracker().apply { opened(last + 5 * hour) }
        assertNull(reopened.peek(InjectionOrigin.LOCAL, enabled))
    }

    @Test fun realSaveGateRollsBackRejectedRowAndMeasuresTheActualNewOpening() = runTest {
        val store = StampStore(last)
        val tracker = store.tracker()
        val gate = RevisitTurnGate(tracker)
        tracker.opened(last + 4 * hour)
        val rejected = runCatching {
            gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed ->
                assertEquals(4 * hour, elapsed)
                tracker.closed()
                tracker.opened(last + 5 * hour)
                throw IllegalStateException("synthetic insert rejection")
            }
        }
        assertEquals("synthetic insert rejection", rejected.exceptionOrNull()?.message)
        assertEquals(0L, store.consumedExchange)
        val next = gate.save(InjectionOrigin.LOCAL, { enabled }) { elapsed ->
            assertEquals(5 * hour, elapsed)
            "committed after reentry"
        }
        assertEquals("committed after reentry" to 5 * hour, next)
    }

    @Test fun concurrentLocalSendsCannotBothConsumeOneOpening() {
        val store = StampStore(last)
        val tracker = store.tracker()
        tracker.opened(last + 4 * hour)
        val claims = List(2) { checkNotNull(tracker.peek(InjectionOrigin.LOCAL, enabled)) }
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(claims.size)
        try {
            val futures = claims.map { claim ->
                pool.submit(Callable {
                    check(gate.await(5, TimeUnit.SECONDS))
                    tracker.consume(claim, enabled)
                })
            }
            gate.countDown()
            val consumed = futures.mapNotNull { it.get(5, TimeUnit.SECONDS) }
            assertEquals(listOf(4 * hour), consumed)
            assertEquals(1, store.consumeWrites)
        } finally {
            pool.shutdownNow()
        }
    }
}
