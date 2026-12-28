package io.github.nanomuse.injection

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.nanomuse.account.AccountData
import io.github.nanomuse.cloud.NanoMuseCloud
import io.github.nanomuse.injection.weather.InjectionWeather
import io.github.nanomuse.injection.weather.normalizeWeatherCity
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal object InjectionRuntime {
    private const val LAST = "lastLocalExchange"
    private const val CONSUMED = "consumedLocalExchange"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var weatherJob: Job? = null
    private var weatherKey: Pair<String, String>? = null
    private lateinit var tracker: RevisitTracker
    private lateinit var turnGate: RevisitTurnGate

    fun init(context: Context) {
        if (::tracker.isInitialized) return
        val app = context.applicationContext
        val prefs = InjectionSettings.revisitStore(app)
        tracker = RevisitTracker(
            { prefs.getLong(LAST, 0L) }, { prefs.edit().putLong(LAST, it).apply() },
            { prefs.getLong(CONSUMED, 0L) },
            { check(prefs.edit().putLong(CONSUMED, it).commit()) { "Could not store the revisit claim" } },
        )
        turnGate = RevisitTurnGate(tracker)
        val settings = InjectionSettings.observe(app)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                tracker.opened(System.currentTimeMillis())
                syncWeather(app, settings.value, prefetch = true)
            }
            override fun onStop(owner: LifecycleOwner) {
                tracker.closed()
            }
        })
        scope.launch {
            combine(settings, NanoMuseCloud.signedIn) { config, _ -> config }.collect {
                syncWeather(app, it, prefetch = isForeground())
            }
        }
    }

    // The account ID may change without changing the signed-in Boolean.
    fun accountChanged(context: Context) {
        if (!::tracker.isInitialized) return
        val app = context.applicationContext
        scope.launch { syncWeather(app, InjectionSettings.observe(app).value, prefetch = isForeground()) }
    }

    private fun isForeground(): Boolean = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun currentWeatherKey(context: Context, settings: InjectionConfig): Pair<String, String>? {
        if (settings.weatherMode == InjectionMode.OFF) return null
        val city = normalizeWeatherCity(settings.weatherCity) ?: return null
        // Local-only opaque namespace; not sent as a weather query.
        val account = when (NanoMuseCloud.signedIn.value) {
            true -> runCatching { AccountData.key(context) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
            false -> "_local"
            null -> return null // Do not fetch for a not-yet-restored account.
        }
        return "${settings.weatherMode.name}:$account" to city
    }

    private fun syncWeather(context: Context, settings: InjectionConfig, prefetch: Boolean = false) {
        val key = currentWeatherKey(context, settings)
        if (key != weatherKey) {
            weatherJob?.cancel()
            weatherJob = null
            weatherKey = key
            InjectionWeather.configure(key?.first, key?.second)
        }
        if (prefetch && key != null && settings.weatherMode == InjectionMode.ALWAYS &&
            weatherJob?.isActive != true && InjectionWeather.cached(key.second, key.first) == null) {
            weatherJob = scope.launch { InjectionWeather.lookup(key.second, key.first) }
        }
    }

    fun preview(context: Context, origin: InjectionOrigin): InjectionTurn? {
        if (origin != InjectionOrigin.LOCAL || !::tracker.isInitialized) return null
        val config = InjectionSettings.observe(context).value
        return snapshot(context, config, tracker.peek(origin, config)?.elapsedMillis)
    }

    /** Serialize a successful local row + claim across all sessions; rejected drafts don't consume. */
    suspend fun <T> saveTurn(
        context: Context,
        origin: InjectionOrigin,
        canStore: (Long) -> Boolean,
        save: suspend (Long?) -> T,
    ): Pair<T, InjectionTurn?> {
        if (origin != InjectionOrigin.LOCAL || !::tracker.isInitialized) return save(null) to null
        val settings = InjectionSettings.observe(context)
        var selected = settings.value
        val (row, revisit) = turnGate.save(origin, { settings.value.also { selected = it } }, canStore, save)
        return row to snapshot(context, selected, revisit)
    }

    private fun snapshot(context: Context, config: InjectionConfig, revisit: Long?): InjectionTurn {
        val key = currentWeatherKey(context, config)
        val safeConfig = config.copy(weatherCity = key?.second.orEmpty())
        val weather = key?.takeIf { config.weatherMode == InjectionMode.ALWAYS }
            ?.let { InjectionWeather.cached(it.second, it.first) }
        // Do not wait on weather in the send path. A miss refreshes for the next local turn.
        if (weather == null && key != null && config.weatherMode == InjectionMode.ALWAYS) scope.launch {
            syncWeather(context.applicationContext, InjectionSettings.observe(context).value, prefetch = true)
        }
        return InjectionTurn(
            InjectionOrigin.LOCAL, "", revisit, safeConfig, key?.first,
            if (config.timeMode == InjectionMode.ALWAYS) timeNow() else null, weather,
        )
    }

    /** Actual first request may start well after the DB write or preflight (slot wait). */
    fun refreshSnapshot(context: Context, turn: InjectionTurn): InjectionTurn {
        val liveWeather = currentWeatherKey(context, InjectionSettings.observe(context).value)
        val weather = liveWeather?.takeIf { it.first == turn.weatherScope && it.second == turn.config.weatherCity }
            ?.takeIf { turn.config.weatherMode == InjectionMode.ALWAYS }
            ?.let { InjectionWeather.cached(it.second, it.first) }
        return turn.copy(
            deviceTime = if (turn.config.timeMode == InjectionMode.ALWAYS) timeNow() else null,
            weather = weather,
        )
    }

    fun recordExchange(turn: InjectionTurn?) {
        if (::tracker.isInitialized && turn != null) tracker.recordExchange(System.currentTimeMillis(), turn.origin)
    }

    fun timeNow(): String = injectionDeviceTime(System.currentTimeMillis(), ZoneId.systemDefault())

    fun activeTools(context: Context, turn: InjectionTurn?): Set<InjectionTool> {
        if (turn == null) return emptySet()
        val live = InjectionSettings.observe(context).value
        val key = currentWeatherKey(context, live)
        return turn.request().tools.filterTo(mutableSetOf()) { tool ->
            when (tool) {
                InjectionTool.DEVICE_TIME -> live.timeMode == InjectionMode.TOOL
                InjectionTool.CITY_WEATHER -> key != null && live.weatherMode == InjectionMode.TOOL &&
                    key.first == turn.weatherScope && key.second == turn.config.weatherCity
            }
        }
    }

    suspend fun weatherNow(context: Context, turn: InjectionTurn): String? {
        val key = currentWeatherKey(context, InjectionSettings.observe(context).value) ?: return null
        if (key.first != turn.weatherScope || key.second != turn.config.weatherCity) return null
        val result = InjectionWeather.lookup(key.second, key.first)
        return result.takeIf { key == currentWeatherKey(context, InjectionSettings.observe(context).value) }
    }
}
