package io.github.nanomuse.injection

import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.CancellationException

internal const val REVISIT_TOOL = "nm_injection_revisit"
internal const val TIME_TOOL = "nm_current_time"
internal const val WEATHER_TOOL = "nm_city_weather"

internal val InjectionTool.definition: AgentToolDefinition
    get() = when (this) {
        InjectionTool.DEVICE_TIME -> deviceTimeDefinition
        InjectionTool.CITY_WEATHER -> cityWeatherDefinition
    }

private val deviceTimeDefinition = AgentToolDefinition(
    name = TIME_TOOL,
    description = "Read the current local device time, UTC offset, and time zone.",
    parameters = emptyMap(),
)

private val cityWeatherDefinition = AgentToolDefinition(
    name = WEATHER_TOOL,
    description = "Read current weather for the city the user configured in Prompt Injection Assistant. Takes no location or city argument.",
    parameters = emptyMap(),
)

internal fun injectionToolNamed(name: String): InjectionTool? = when (name) {
    TIME_TOOL -> InjectionTool.DEVICE_TIME
    WEATHER_TOOL -> InjectionTool.CITY_WEATHER
    else -> null
}

internal suspend fun executeInjectionTool(
    tool: InjectionTool,
    allowed: Set<InjectionTool>,
    deviceTime: () -> String?,
    cityWeather: suspend () -> String?,
): ToolExecutionResult {
    if (tool !in allowed) return ToolExecutionResult("This tool is not enabled for this turn.", false)
    val result = try {
        when (tool) {
            InjectionTool.DEVICE_TIME -> deviceTime()
            InjectionTool.CITY_WEATHER -> cityWeather()
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
    return if (result.isNullOrBlank()) ToolExecutionResult("Current data is unavailable.", false)
        else ToolExecutionResult(result, true)
}
