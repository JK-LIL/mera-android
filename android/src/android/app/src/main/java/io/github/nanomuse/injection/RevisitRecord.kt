package io.github.nanomuse.injection

import org.json.JSONArray
import org.json.JSONObject

/** Display-only metadata on the owner user row, never an assistant call or a tool result. */
internal object RevisitRecord {
    private const val TYPE = "nmInjectionRevisit"

    fun append(partsJson: String, millis: Long?): String {
        if (millis == null || millis < HOUR_MILLIS) return partsJson
        val parts = JSONArray(partsJson)
        if ((0 until parts.length()).any { parts.optJSONObject(it)?.optString("type") == TYPE }) return partsJson
        // Keep the existing serialized text/media bytes, including escaping, exactly as written.
        val end = partsJson.lastIndexOf(']')
        val marker = JSONObject().put("type", TYPE).put("value", millis).toString()
        val separator = if (parts.length() == 0) "" else ","
        return partsJson.substring(0, end) + separator + marker + partsJson.substring(end)
    }

    fun elapsed(part: JSONObject): Long? = if (part.optString("type") == TYPE) {
        (part.opt("value") as? Number)?.toLong()?.takeIf { it >= HOUR_MILLIS }
    } else null
}
