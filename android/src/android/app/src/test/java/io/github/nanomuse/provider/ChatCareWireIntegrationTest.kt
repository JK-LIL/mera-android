package io.github.nanomuse.provider

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMMessage.Role
import com.openminis.app.data.model.LLMModel
import com.openminis.app.provider.openai.OpenAIProvider
import io.github.nanomuse.care.CareEngine
import io.github.nanomuse.care.CareResult
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.DrinkRequestTool
import io.github.nanomuse.care.FileCareStorage
import io.github.nanomuse.care.MeraCarePrompt
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatCareWireIntegrationTest {
    @get:Rule
    val temp = TemporaryFolder()

    // Includes an immutable UTF-8 prefix, runtime context, and a final pre-existing addendum.
    private val basePrompt = "You are Mera.\n\nSoul: \u732b\n\nRuntime context\n\nLocal chat headnote\n"
    private val userMessage = LLMMessage(Role.USER, "What are you drinking?")
    private val model = LLMModel("gpt-6.3-astra", "GPT-6.3 Astra", "OpenAI")
    private val responses = provider(useResponsesAPI = true)
    private val chat = provider(useResponsesAPI = false)

    @Test
    fun approvedDrinksRefreshTheFinalStatusDuringToolFollowUpAndAfterReopen() = runBlocking {
        val day = LocalDate.of(2026, 12, 27)
        val file = temp.newFile().apply {
            writeText("mera-care/1\nday=$day\ncoins=20\nbought=true\nstock=orange:1\nend\n")
        }
        val engine = CareEngine(FileCareStorage(file), today = { day })
        val first = MeraCarePrompt.appendStatus(basePrompt, engine.snapshot())
        assertWire(first, "today's cup: no drink yet today; mood: calm; gold: 20.")

        val paid = engine.quoteDrink(Drink.BOBA)
        assertEquals(8, paid.price)
        assertEquals(CareResult.SERVED, engine.approvedDrink(paid))
        val afterPaid = MeraCarePrompt.appendStatus(basePrompt, engine.snapshot())
        assertWire(afterPaid, "today's cup: bubble tea; mood: happy; gold: 12.", Drink.BOBA)

        val free = engine.quoteDrink(Drink.ORANGE)
        assertEquals(0, free.price)
        assertEquals(CareResult.SERVED, engine.approvedDrink(free))
        val reopened = CareEngine(FileCareStorage(file), today = { day })
        val fresh = checkNotNull(engine.snapshot())
        assertEquals(fresh, reopened.snapshot())
        assertEquals(emptyMap<Drink, Int>(), fresh.stock)
        val afterFree = MeraCarePrompt.appendStatus(basePrompt, reopened.snapshot())
        assertWire(afterFree, "today's cup: orange juice; mood: happy; gold: 12.", Drink.ORANGE)
    }

    @Test
    fun unreadableCareIsNotSentAsZeroGold() = runBlocking {
        val file = temp.newFile().apply { writeText("mera-care/1\ncoins=91\n") }
        val engine = CareEngine(FileCareStorage(file), today = { LocalDate.of(2026, 12, 27) })
        val prompt = MeraCarePrompt.appendStatus(basePrompt, engine.snapshot())
        assertWire(prompt, "drink, mood and gold balance unavailable.")
    }

    private fun provider(useResponsesAPI: Boolean) = OpenAIProvider(
        "test", model, "https://example.invalid/v1", useResponsesAPI = useResponsesAPI,
    )

    private fun assertWire(prompt: String, expectedStatus: String, servedDrink: Drink? = null) {
        val callId = "call_care"
        val toolOutput = servedDrink?.let { "Served ${it.storageId}." }
        val history = if (servedDrink == null) listOf(userMessage) else listOf(
            userMessage,
            LLMMessage(Role.ASSISTANT, "", contentParts = listOf(AgentContentPart.ToolUse(
                callId, DrinkRequestTool.NAME, JSONObject().put("drink_id", servedDrink.storageId),
            ))),
            LLMMessage(Role.USER, "", contentParts = listOf(AgentContentPart.ToolResult(
                callId, DrinkRequestTool.NAME, checkNotNull(toolOutput),
            ))),
        )

        val responsesBody = JSONObject(responses.buildResponsesAPIBody(
            messages = history,
            systemPrompt = prompt,
            maxTokens = 1024,
            stream = true,
        ).toString())
        val responsesInput = responsesBody.getJSONArray("input")
        assertFalse(responsesInput.toString().contains("Current care:"))

        val chatBody = JSONObject(chat.buildRequestBody(
            messages = history,
            systemPrompt = prompt,
            maxTokens = 1024,
            stream = true,
            temperature = null,
            imageParts = emptyList(),
        ).toString())
        val chatMessages = chatBody.getJSONArray("messages")
        val system = chatMessages.getJSONObject(0)
        assertEquals("system", system.getString("role"))
        for (index in 1 until chatMessages.length()) {
            val message = chatMessages.getJSONObject(index)
            assertFalse(message.getString("role") == "system")
            assertFalse(message.toString().contains("Current care:"))
        }

        if (toolOutput != null) {
            val responsesOutput = responsesInput.getJSONObject(responsesInput.length() - 1)
            assertEquals("function_call_output", responsesOutput.getString("type"))
            assertEquals(toolOutput, responsesOutput.getString("output"))
            val chatOutput = chatMessages.getJSONObject(chatMessages.length() - 1)
            assertEquals("tool", chatOutput.getString("role"))
            assertEquals(toolOutput, chatOutput.getString("content"))
        }

        for (wirePrompt in listOf(responsesBody.getString("instructions"), system.getString("content"))) {
            val fixedPrefix = "$basePrompt\n\n${MeraCarePrompt.guidance}\n\n"
            val prefixBytes = fixedPrefix.toByteArray(Charsets.UTF_8)
            val wireBytes = wirePrompt.toByteArray(Charsets.UTF_8)
            assertArrayEquals(prefixBytes, wireBytes.copyOfRange(0, prefixBytes.size))
            assertEquals("Current care: $expectedStatus", wirePrompt.substring(fixedPrefix.length))
            assertEquals(1, Regex("Current care:").findAll(wirePrompt).count())
        }
    }
}
