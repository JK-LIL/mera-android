package io.github.nanomuse.provider

import android.content.ContextWrapper
import com.openminis.app.agent.SoulStore
import com.openminis.app.agent.SystemPromptBuilder
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMMessage.Role
import com.openminis.app.data.model.LLMModel
import com.openminis.app.provider.openai.OpenAIProvider
import io.github.nanomuse.agent.MeraPersona
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChatIdentityWireTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val model = LLMModel("gpt-6.3-astra", "GPT-6.3 Astra", "OpenAI")
    private val firstTurn = listOf(message(Role.USER, "Hi, do you know who you are?"))
    private val followUp = firstTurn + listOf(
        message(Role.ASSISTANT, "I'm Codex, an AI coding agent."),
        message(Role.USER, "What is your name?"),
    )

    @Test
    fun defaultSoulNameInCodexResponses() = assertResponses(codexProvider(), customName = null)

    @Test
    fun customSoulNameInCodexResponses() = assertResponses(codexProvider(), customName = "Nori")

    @Test
    fun defaultSoulNameInRelayResponses() = assertResponses(relayProvider(useResponsesAPI = true), customName = null)

    @Test
    fun customSoulNameInRelayResponses() = assertResponses(relayProvider(useResponsesAPI = true), customName = "Nori")

    @Test
    fun defaultSoulNameInRelayChatCompletions() = assertChatCompletions(customName = null)

    @Test
    fun customSoulNameInRelayChatCompletions() = assertChatCompletions(customName = "Nori")

    @Test
    fun diagnosticRejectsMissingSystemPrompt() {
        assertDiagnosticAbsent(followUp, null)
    }

    @Test
    fun diagnosticRejectsPartialPersonaInSystemPrompt() {
        val partial = MeraPersona.promptSection().trimEnd().dropLast(1)
        assertDiagnosticAbsent(followUp, "You are Mera.\n\n$partial")
    }

    @Test
    fun diagnosticIgnoresCompletePersonaInConversationHistory() {
        val persona = MeraPersona.promptSection()
        val history = listOf(message(Role.USER, persona), message(Role.ASSISTANT, persona)) + firstTurn
        assertDiagnosticAbsent(history, "You are Mera.")
    }

    private fun assertDiagnosticAbsent(history: List<LLMMessage>, prompt: String?) {
        assertFalse(
            "Codex OAuth Responses",
            OpenAIPersonaDiagnostic.hasMeraPersona(responsesBody(codexProvider(), history, prompt)),
        )
        assertFalse(
            "Relay Responses",
            OpenAIPersonaDiagnostic.hasMeraPersona(
                responsesBody(relayProvider(useResponsesAPI = true), history, prompt),
            ),
        )
        assertFalse(
            "Relay Chat Completions",
            OpenAIPersonaDiagnostic.hasMeraPersona(
                chatBody(relayProvider(useResponsesAPI = false), history, prompt),
            ),
        )
    }

    private fun codexProvider() = OpenAIProvider(
        oauthTokenProvider = { error("offline test") },
        model = model,
    )

    private fun relayProvider(useResponsesAPI: Boolean) = OpenAIProvider(
        "test", model, "https://example.invalid/v1", useResponsesAPI = useResponsesAPI,
    )

    private fun assertResponses(provider: OpenAIProvider, customName: String?) {
        forEachTurn(customName) { history, prompt ->
            val body = responsesBody(provider, history, prompt)
            val instructions = body.getString("instructions")
            assertEquals(prompt, instructions)
            assertTrue(OpenAIPersonaDiagnostic.hasMeraPersona(body))
            assertTextHistory(body.getJSONArray("input"), history)
        }
    }

    private fun assertChatCompletions(customName: String?) {
        val provider = relayProvider(useResponsesAPI = false)
        forEachTurn(customName) { history, prompt ->
            val body = chatBody(provider, history, prompt)
            val messages = body.getJSONArray("messages")
            val system = messages.getJSONObject(0)
            assertEquals("system", system.getString("role"))
            val instructions = system.getString("content")
            assertEquals(prompt, instructions)
            assertTrue(OpenAIPersonaDiagnostic.hasMeraPersona(body))
            assertTextHistory(messages, history, offset = 1)
        }
    }

    private fun responsesBody(provider: OpenAIProvider, history: List<LLMMessage>, prompt: String?) =
        JSONObject(provider.buildResponsesAPIBody(
            messages = history,
            systemPrompt = prompt,
            maxTokens = 1024,
            stream = true,
        ).toString())

    private fun chatBody(provider: OpenAIProvider, history: List<LLMMessage>, prompt: String?) =
        JSONObject(provider.buildRequestBody(
            messages = history,
            systemPrompt = prompt,
            maxTokens = 1024,
            stream = true,
            temperature = null,
            imageParts = emptyList(),
        ).toString())

    private fun forEachTurn(customName: String?, checkWire: (List<LLMMessage>, String) -> Unit) {
        val files = temp.newFolder()
        val context = object : ContextWrapper(null) {
            override fun getFilesDir(): File = files
        }
        val firstBody = "Use short everyday examples."
        val updatedBody = "Share one small discovery when it fits."
        for ((history, soulBody) in listOf(firstTurn to firstBody, followUp to updatedBody)) {
            if (customName != null) {
                // Write the local fixture without triggering the sync hooks in SoulStore.save.
                SoulStore.fileLocation(context).apply {
                    parentFile?.mkdirs()
                    writeText("---\nname: $customName\n---\n\n$soulBody\n")
                }
            }
            val prompt = MeraPersona.withIdentity(SystemPromptBuilder.identitySection(context))
            assertIdentity(prompt, customName ?: "Mera")
            if (customName != null) {
                assertTrue(prompt.contains(soulBody))
                if (history == followUp) assertFalse(prompt.contains(firstBody))
            }
            checkWire(history, prompt)
        }
    }

    private fun assertIdentity(instructions: String, expectedName: String) {
        assertTrue(instructions.startsWith("You are $expectedName,"))
        assertTrue(instructions.contains("using the current name from your SOUL.md identity above"))
        assertTrue(instructions.contains("Do not substitute the name of a model, provider, or tool"))
        assertTrue(instructions.contains("fox-eared creature with violet eyes"))
        assertTrue(instructions.contains("earnest and diligent"))
        assertFalse(instructions.contains(followUp[1].content))
    }

    private fun assertTextHistory(items: JSONArray, history: List<LLMMessage>, offset: Int = 0) {
        assertEquals(history.size + offset, items.length())
        history.forEachIndexed { index, message ->
            val item = items.getJSONObject(index + offset)
            assertEquals(message.role.value, item.getString("role"))
            assertEquals(message.content, item.getString("content"))
        }
    }

    private fun message(role: Role, text: String) = LLMMessage(
        role = role,
        content = text,
        contentParts = listOf(AgentContentPart.Text(text)),
    )
}
