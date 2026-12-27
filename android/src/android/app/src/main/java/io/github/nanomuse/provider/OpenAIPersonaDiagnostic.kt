package io.github.nanomuse.provider

import io.github.nanomuse.agent.MeraPersona
import org.json.JSONObject

/** Checks the final wire body without logging or retaining the prompt. */
internal object OpenAIPersonaDiagnostic {
    private val character = MeraPersona.promptSection().trimEnd()

    fun hasMeraPersona(body: JSONObject): Boolean {
        val instructions = body.opt("instructions") as? String
        if (instructions?.contains(character) == true) return true

        val messages = body.optJSONArray("messages") ?: return false
        for (index in 0 until messages.length()) {
            val message = messages.optJSONObject(index) ?: continue
            if (message.optString("role") != "system") continue
            val content = message.opt("content") as? String ?: continue
            if (content.contains(character)) return true
        }
        return false
    }
}
