// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.runtime

import io.github.nanomuse.interactions.RallyResult
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class PluginRuntimeFeedback { COMPLETED, ABANDONED }

internal sealed interface BridgeCall {
    data object Ready : BridgeCall
    data object GetSave : BridgeCall
    data class SetSave(val value: String) : BridgeCall
    data object RemoveSave : BridgeCall
    data object ReadMood : BridgeCall
    data class Report(
        val feedback: PluginRuntimeFeedback,
        val starsLit: Int? = null,
        val focusSeconds: Int? = null,
        val rally: RallyResult? = null,
    ) : BridgeCall
}

internal sealed interface BridgeRequest {
    data class Accepted(val id: String, val call: BridgeCall) : BridgeRequest
    data class Rejected(val id: String?, val code: String) : BridgeRequest
}

internal object PluginBridgeProtocol {
    const val objectName = "MeraNative"
    private const val version = 1
    private const val maxSaveBytes = 64 * 1024
    // A JSON string may encode one ASCII byte as six UTF-16 units (\u0000).
    private const val maxWireLength = 6 * maxSaveBytes + 256
    private val requestId = Regex("[a-zA-Z0-9._-]{1,64}")

    fun decode(payload: String?): BridgeRequest {
        val obj = readWireObject(payload) ?: return BridgeRequest.Rejected(null, "INVALID_REQUEST")
        val id = idOf(obj)
            ?: return BridgeRequest.Rejected(null, "INVALID_REQUEST")
        if (obj.keys != setOf("v", "id", "method", "params")) return BridgeRequest.Rejected(id, "INVALID_REQUEST")
        if (obj["v"] != JsonPrimitive(version)) return BridgeRequest.Rejected(id, "UNSUPPORTED_VERSION")
        val method = obj["method"].stringValue() ?: return BridgeRequest.Rejected(id, "INVALID_REQUEST")
        val params = obj["params"] as? JsonObject ?: return BridgeRequest.Rejected(id, "INVALID_PARAMS")
        val call = when (method) {
            "ready" -> BridgeCall.Ready.takeIf { params.isEmpty() }
            "storage.get" -> BridgeCall.GetSave.takeIf { params.isEmpty() }
            "storage.set" -> {
                val value = params["value"].stringValue()?.takeIf { params.size == 1 }
                if (value != null && value.toByteArray(Charsets.UTF_8).size > maxSaveBytes) {
                    return BridgeRequest.Rejected(id, "LIMIT_EXCEEDED")
                }
                value?.let(BridgeCall::SetSave)
            }
            "storage.remove" -> BridgeCall.RemoveSave.takeIf { params.isEmpty() }
            "character.mood.read" -> BridgeCall.ReadMood.takeIf { params.isEmpty() }
            "interaction.report" -> decodeReport(params)
            else -> return BridgeRequest.Rejected(id, "UNKNOWN_METHOD")
        } ?: return BridgeRequest.Rejected(id, "INVALID_PARAMS")
        return BridgeRequest.Accepted(id, call)
    }

    private fun decodeReport(params: JsonObject): BridgeCall.Report? {
        val outcome = params["outcome"].stringValue()
        if (outcome == "abandoned" && params.size == 1) {
            return BridgeCall.Report(PluginRuntimeFeedback.ABANDONED)
        }
        if (outcome != "completed") return null
        val completed = PluginRuntimeFeedback.COMPLETED
        return when (params.keys) {
            RallyResult.keys.toSet() + "outcome" -> {
                val fields = RallyResult.keys.map { key ->
                    val v = params[key] as? JsonPrimitive ?: return null
                    if (v.isString) return null
                    v.content.toIntOrNull() ?: return null
                }
                BridgeCall.Report(completed, rally = RallyResult.parse(fields) ?: return null)
            }
            setOf("outcome") -> BridgeCall.Report(completed)
            setOf("outcome", "starsLit") -> BridgeCall.Report(completed, starsLit = 3)
                .takeIf { params["starsLit"] == JsonPrimitive(3) }
            setOf("outcome", "focusSeconds") -> BridgeCall.Report(completed, focusSeconds = 15)
                .takeIf { params["focusSeconds"] == JsonPrimitive(15) }
            else -> null
        }
    }

    fun idOf(payload: String?): String? = readWireObject(payload)?.let(::idOf)

    private fun idOf(obj: JsonObject): String? = obj["id"].stringValue()?.takeIf(requestId::matches)

    private fun readWireObject(payload: String?): JsonObject? =
        payload?.takeIf { it.length <= maxWireLength && boundedNesting(it) }?.let(::parseObject)

    fun success(id: String, result: String? = null): String = buildJsonObject {
        put("v", version)
        put("id", id)
        put("ok", true)
        put("result", result?.let(::JsonPrimitive) ?: JsonNull)
    }.toString()

    fun error(id: String?, code: String): String = buildJsonObject {
        put("v", version)
        put("id", id?.let(::JsonPrimitive) ?: JsonNull)
        put("ok", false)
        put("error", buildJsonObject { put("code", code) })
    }.toString()

    fun foregroundEvent(foreground: Boolean): String = buildJsonObject {
        put("v", version)
        put("event", if (foreground) "resume" else "pause")
    }.toString()

    private fun JsonElement?.stringValue(): String? =
        (this as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

    private fun parseObject(payload: String): JsonObject? = try {
        Json.parseToJsonElement(payload) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

    // Bound parser work before decoding, without treating brackets in a save string as structure.
    private fun boundedNesting(payload: String): Boolean {
        var depth = 0
        var quoted = false
        var escaped = false
        for (ch in payload) {
            when {
                escaped -> escaped = false
                quoted && ch == '\\' -> escaped = true
                ch == '"' -> quoted = !quoted
                quoted -> Unit
                ch == '[' || ch == '{' -> if (++depth > 2) return false
                ch == ']' || ch == '}' -> if (--depth < 0) return false
            }
        }
        return depth == 0 && !quoted
    }
}
