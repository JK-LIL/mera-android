package io.github.nanomuse.chat

import com.openminis.app.data.db.MessageEntity
import io.github.nanomuse.interactions.InteractionEvent
import org.json.JSONArray
import org.json.JSONObject

internal fun InteractionEvent.userPartsJson(): String =
    JSONArray().put(JSONObject().put("type", "text").put("value", originalText)).toString()

// Only a terminal assistant turn gets this ID. An interrupted attempt cannot be mistaken for it.
internal fun InteractionEvent.replyId(): String = "mera-reply-$id"

internal fun MessageEntity.hasInteractionTool(toolCallId: String): Boolean =
    role == "assistant" && runCatching {
        val parts = JSONArray(partsJson)
        (0 until parts.length()).any { index ->
            val part = parts.optJSONObject(index)
            val tool = part?.takeIf { it.optString("type") == "toolUse" }?.optJSONObject("value")
            tool != null && tool.optString("toolUseId") == toolCallId &&
                MeraInteractionTools.isCardTool(tool.optString("name"))
        }
    }.getOrDefault(false)
