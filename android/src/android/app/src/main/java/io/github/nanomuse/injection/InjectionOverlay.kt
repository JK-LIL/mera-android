package io.github.nanomuse.injection

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage

/** Use only on an outbound view; the stored user message and old history are not modified. */
internal fun appendInjectionSuffix(
    history: List<LLMMessage>,
    userId: String?,
    suffix: String?,
): List<LLMMessage> {
    if (userId == null || suffix.isNullOrEmpty()) return history
    val index = history.indexOfLast { it.dbMessageId == userId && it.role == LLMMessage.Role.USER }
    if (index < 0) return history
    val message = history[index]
    if (message.contentParts.any { it is AgentContentPart.ToolResult }) return history
    if (message.content.endsWith(suffix) && (message.contentParts.isEmpty() ||
            (message.contentParts.lastOrNull() as? AgentContentPart.Text)?.text == suffix)) return history
    return history.toMutableList().apply {
        this[index] = message.copy(
            content = message.content + suffix,
            // Legacy messages use content + their separate image/audio lists. Preserve that shape.
            contentParts = if (message.contentParts.isEmpty()) message.contentParts
                else message.contentParts + AgentContentPart.Text(suffix),
        )
    }
}
