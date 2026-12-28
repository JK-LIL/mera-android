package io.github.nanomuse.injection

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Device-local, independent of existing prompt/memory settings. */
object InjectionSettings {
    private const val PREFS = "nm_prompt_injection"
    private var store: Store? = null

    private class Store(val prefs: SharedPreferences) {
        val config = MutableStateFlow(InjectionConfig(
            revisitEnabled = prefs.getBoolean("revisitEnabled", false),
            revisitHours = prefs.getInt("revisitHours", 3),
            timeMode = enumValue(prefs, "timeMode", InjectionMode.OFF),
            weatherMode = enumValue(prefs, "weatherMode", InjectionMode.OFF),
            weatherCity = prefs.getString("weatherCity", "").orEmpty(),
            customEnabled = prefs.getBoolean("customEnabled", false),
            customPrompt = prefs.getString("customPrompt", "").orEmpty(),
            customPosition = enumValue(prefs, "customPosition", InjectionPosition.CONTEXT_BOTTOM),
        ).normalized())
        val observable = config.asStateFlow()
    }

    private inline fun <reified T : Enum<T>> enumValue(prefs: SharedPreferences, key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == prefs.getString(key, null) } ?: default

    @Synchronized
    private fun store(context: Context): Store = store ?: Store(
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
    ).also { store = it }

    fun observe(context: Context): StateFlow<InjectionConfig> = store(context).observable

    @Synchronized
    fun update(context: Context, transform: (InjectionConfig) -> InjectionConfig) {
        val s = store(context)
        val config = transform(s.config.value).normalized()
        if (config == s.config.value) return
        s.prefs.edit()
            .putBoolean("revisitEnabled", config.revisitEnabled)
            .putInt("revisitHours", config.revisitHours)
            .putString("timeMode", config.timeMode.name)
            .putString("weatherMode", config.weatherMode.name)
            .putString("weatherCity", config.weatherCity)
            .putBoolean("customEnabled", config.customEnabled)
            .putString("customPrompt", config.customPrompt)
            .putString("customPosition", config.customPosition.name)
            .apply()
        s.config.value = config
    }

    internal fun revisitStore(context: Context): SharedPreferences = store(context).prefs
}
