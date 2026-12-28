package io.github.nanomuse.injection

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Independent opt-ins; existing installs send no extra context. */
enum class InjectionMode { OFF, TOOL, ALWAYS }
enum class InjectionPosition { AFTER_PERSONA, CONTEXT_BOTTOM }

data class InjectionConfig(
    val revisitEnabled: Boolean = false,
    val revisitHours: Int = 3,
    val timeMode: InjectionMode = InjectionMode.OFF,
    val weatherMode: InjectionMode = InjectionMode.OFF,
    val weatherCity: String = "",
    val customEnabled: Boolean = false,
    val customPrompt: String = "",
    val customPosition: InjectionPosition = InjectionPosition.CONTEXT_BOTTOM,
) {
    internal fun normalized(): InjectionConfig = copy(
        revisitHours = revisitHours.coerceIn(1, 168),
        weatherCity = weatherCity.trim().take(64),
        customPrompt = customPrompt.take(2_000),
    )
}

/** Only an explicit local submission starts a new injection turn. */
enum class InjectionOrigin { LOCAL, OTHER }
enum class InjectionTool { DEVICE_TIME, CITY_WEATHER }

/** One request-side snapshot, assembled independently of persistent conversation history. */
internal data class InjectionRequest(
    val suffix: String? = null,
    val tools: Set<InjectionTool> = emptySet(),
    val persona: String? = null,
) {
    fun afterPersona(roleDescription: String): String = persona?.let {
        val block = "\n\n$it\n\n"
        if (roleDescription.endsWith(block)) roleDescription else roleDescription.trimEnd() + block
    } ?: roleDescription

    companion object {
        fun build(
            config: InjectionConfig,
            origin: InjectionOrigin,
            revisitMillis: Long? = null,
            deviceTime: String? = null,
            weather: String? = null,
        ): InjectionRequest {
            if (origin != InjectionOrigin.LOCAL) return InjectionRequest()
            val settings = config.normalized()
            val custom = settings.customPrompt.trim().takeIf { settings.customEnabled && it.isNotEmpty() }
            val suffix = listOfNotNull(
                revisitMillis?.takeIf { settings.revisitEnabled && it >= settings.revisitHours * HOUR_MILLIS }
                    ?.let { "The user reopened the app ${revisitHoursText(it)} hours after the last conversation." },
                deviceTime?.takeIf { it.isNotBlank() && settings.timeMode == InjectionMode.ALWAYS }
                    ?.let { "Current device time: $it" },
                weather?.takeIf { it.isNotBlank() && settings.weatherMode == InjectionMode.ALWAYS && settings.weatherCity.isNotBlank() }
                    ?.let { "Current configured city weather: ${it.take(250)}" },
                custom.takeIf { settings.customPosition == InjectionPosition.CONTEXT_BOTTOM },
            ).takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "\n\n[Prompt Injection Assistant — optional context]\n")
            val tools = buildSet {
                if (settings.timeMode == InjectionMode.TOOL) add(InjectionTool.DEVICE_TIME)
                if (settings.weatherMode == InjectionMode.TOOL && settings.weatherCity.isNotBlank()) add(InjectionTool.CITY_WEATHER)
            }
            return InjectionRequest(suffix, tools, custom.takeIf { settings.customPosition == InjectionPosition.AFTER_PERSONA })
        }
    }
}

internal data class InjectionTurn(
    val origin: InjectionOrigin,
    val userId: String,
    val revisitMillis: Long?,
    val config: InjectionConfig,
    val weatherScope: String?,
    val deviceTime: String?,
    val weather: String?,
) {
    private val initialRequest by lazy { InjectionRequest.build(config, origin, revisitMillis, deviceTime, weather) }
    private val continuationRequest by lazy { InjectionRequest.build(config, origin, null, deviceTime, weather) }

    fun request(includeRevisit: Boolean = true): InjectionRequest =
        if (includeRevisit || revisitMillis == null) initialRequest else continuationRequest
}

internal const val HOUR_MILLIS = 3_600_000L

/** Floor to a tenth of an hour; for display only, never for eligibility. */
internal fun revisitHoursText(millis: Long): String {
    val tenths = millis / (HOUR_MILLIS / 10)
    val fraction = tenths % 10
    return if (fraction == 0L) "${tenths / 10}" else "${tenths / 10}.$fraction"
}

internal fun injectionDeviceTime(nowMillis: Long, zone: ZoneId): String =
    DateTimeFormatter.ISO_ZONED_DATE_TIME.format(Instant.ofEpochMilli(nowMillis).atZone(zone).withNano(0))
