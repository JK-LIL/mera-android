package io.github.nanomuse.injection.weather

import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.round
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject

/** Local-only validation for a manually entered city. Blank input is an unset city. */
fun normalizeWeatherCity(input: String): String? {
    if (input.length > MAX_CITY_LENGTH) return null
    val normalized = Normalizer.normalize(input, Normalizer.Form.NFC)
    val city = StringBuilder(normalized.length)
    var hasLetter = false
    var offset = 0
    while (offset < normalized.length) {
        val point = normalized.codePointAt(offset)
        val type = Character.getType(point)
        when {
            // Only horizontal spaces. Reject tabs, line breaks and invisible format controls.
            type == Character.SPACE_SEPARATOR.toInt() -> {
                if (city.isNotEmpty() && city.last() != ' ') city.append(' ')
            }
            Character.isLetter(point) -> {
                hasLetter = true
                city.appendCodePoint(point)
            }
            Character.isDigit(point) || type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() || point in CITY_PUNCTUATION -> {
                city.appendCodePoint(point)
            }
            else -> return null
        }
        offset += Character.charCount(point)
    }
    val result = city.toString().trimEnd(' ')
    if (!hasLetter || result.length > MAX_CITY_LENGTH || result.codePointCount(0, result.length) < 2) return null
    return result
}

/** Shared, in-memory source for the injection tool and the non-blocking pinned context. */
object InjectionWeather {
    private val source = InjectionWeatherSource()

    /** Call on settings/account changes. Null city or scope disables the source. Never fetches. */
    fun configure(scopeKey: String?, city: String?) = source.configure(scopeKey, city)

    /** Only a fresh result for the configured city and, if supplied, the expected scope. No I/O. */
    fun cached(city: String, scopeKey: String? = null): String? = source.cached(city, scopeKey)

    /** Bounded, cancellable lookup. A failed lookup is null; caller cancellation still propagates. */
    suspend fun lookup(city: String, scopeKey: String? = null): String? = source.lookup(city, scopeKey)
}

internal class InjectionWeatherSource(
    private val client: Call.Factory = weatherClient(),
    private val geocodingUrl: HttpUrl = GEOCODING_URL,
    private val forecastUrl: HttpUrl = FORECAST_URL,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val timeoutMillis: Long = 2_500,
) {
    // Identity distinguishes two configurations even after an A -> B -> A switch.
    private class Config(val scope: String, val city: String) {
        val fetchMutex = Mutex()
        var entry: CacheEntry? = null
        var geocode: Geocode? = null
        var call: Call? = null
    }

    private data class CacheEntry(val text: String?, val fetchedAt: Long)
    private data class Coordinates(val latitude: Double, val longitude: Double)
    private data class Geocode(val coordinates: Coordinates, val fetchedAt: Long)

    private val lock = Any()
    private var active: Config? = null

    fun configure(scopeKey: String?, city: String?) {
        val normalized = city?.let(::normalizeWeatherCity)
        val obsolete = synchronized(lock) {
            val previous = active
            if (previous?.scope == scopeKey && previous?.city == normalized) return
            active = if (scopeKey != null && normalized != null) Config(scopeKey, normalized) else null
            previous?.call
        }
        obsolete?.cancel()
    }

    fun cached(city: String, scopeKey: String? = null): String? {
        val normalized = normalizeWeatherCity(city) ?: return null
        return synchronized(lock) { matchingConfig(normalized, scopeKey)?.let(::cachedEntry)?.text }
    }

    suspend fun lookup(city: String, scopeKey: String? = null): String? {
        currentCoroutineContext().ensureActive()
        val normalized = normalizeWeatherCity(city) ?: return null
        val config = synchronized(lock) { matchingConfig(normalized, scopeKey) } ?: return null
        return withTimeoutOrNull(timeoutMillis) {
            config.fetchMutex.withLock {
                val entry = synchronized(lock) {
                    if (active !== config) return@withLock null
                    cachedEntry(config)
                }
                if (entry != null) return@withLock entry.text
                // The outer deadline bounds queueing and both HTTP calls together. Caller cancellation
                // skips this cache write, as does expiration of the lookup's shared deadline.
                val text = fetch(config)
                currentCoroutineContext().ensureActive()
                synchronized(lock) {
                    if (active !== config) return@withLock null
                    config.entry = CacheEntry(text, monotonicMillis())
                    text
                }
            }
        }
    }

    private fun matchingConfig(city: String, scopeKey: String?): Config? = active?.takeIf {
        it.city == city && (scopeKey == null || it.scope == scopeKey)
    }

    private fun cachedEntry(config: Config): CacheEntry? = config.entry?.takeIf {
        val ttl = if (it.text == null) FAILURE_TTL_MS else WEATHER_TTL_MS
        monotonicMillis() - it.fetchedAt in 0 until ttl
    }

    private suspend fun fetch(config: Config): String? {
        val cachedCoordinates = synchronized(lock) {
            if (active !== config) return null
            config.geocode?.takeIf { monotonicMillis() - it.fetchedAt in 0 until GEOCODE_TTL_MS }?.coordinates
        }
        val coordinates = cachedCoordinates ?: run {
            val hasHan = config.city.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }
            val url = geocodingUrl.newBuilder()
                .addQueryParameter("name", config.city)
                .addQueryParameter("count", "1")
                .addQueryParameter("language", if (hasHan) "zh" else "en")
                .build()
            val coordinates = requestJson(config, url)?.let(::parseCoordinates) ?: return null
            synchronized(lock) {
                if (active !== config) return null
                config.geocode = Geocode(coordinates, monotonicMillis())
            }
            coordinates
        }
        val url = forecastUrl.newBuilder()
            .addQueryParameter("latitude", coordinates.latitude.toString())
            .addQueryParameter("longitude", coordinates.longitude.toString())
            .addQueryParameter("current", "temperature_2m,weather_code")
            .addQueryParameter("temperature_unit", "celsius")
            .addQueryParameter("forecast_days", "1")
            .build()
        return requestJson(config, url)?.let(::parseWeather)
    }

    private suspend fun requestJson(config: Config, url: HttpUrl): JSONObject? {
        currentCoroutineContext().ensureActive()
        val call = client.newCall(Request.Builder().url(url).build())
        synchronized(lock) {
            if (active !== config) return null
            config.call = call
        }
        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

                    override fun onResponse(call: Call, response: Response) {
                        val json = try {
                            response.use {
                                val source = it.body?.source()
                                if (!it.isSuccessful || source == null || source.request(MAX_BODY_BYTES + 1)) null
                                else JSONObject(source.readUtf8())
                            }
                        } catch (_: IOException) {
                            null
                        } catch (_: JSONException) {
                            null
                        }
                        continuation.resume(json)
                    }
                })
            }
        } finally {
            synchronized(lock) {
                if (config.call === call) config.call = null
            }
        }
    }

    private fun parseCoordinates(json: JSONObject): Coordinates? {
        val first = json.optJSONArray("results")?.optJSONObject(0) ?: return null
        val latitude = first.number("latitude")?.takeIf { it in -90.0..90.0 } ?: return null
        val longitude = first.number("longitude")?.takeIf { it in -180.0..180.0 } ?: return null
        // Only city-level coordinates, rounded to roughly one kilometer, go to the forecast API.
        return Coordinates(round(latitude * 100) / 100, round(longitude * 100) / 100)
    }

    private fun parseWeather(json: JSONObject): String? {
        val current = json.optJSONObject("current") ?: return null
        val temperature = current.number("temperature_2m")?.takeIf { it in -100.0..70.0 } ?: return null
        val code = current.number("weather_code")?.takeIf { it == it.toInt().toDouble() }?.toInt() ?: return null
        val condition = when (code) {
            0 -> "clear sky"
            1 -> "mainly clear"
            2 -> "partly cloudy"
            3 -> "overcast"
            45, 48 -> "fog"
            51, 53, 55 -> "drizzle"
            56, 57 -> "freezing drizzle"
            61, 63, 65 -> "rain"
            66, 67 -> "freezing rain"
            71, 73, 75, 77 -> "snow"
            80, 81, 82 -> "rain showers"
            85, 86 -> "snow showers"
            95 -> "thunderstorm"
            96, 99 -> "thunderstorm with hail"
            else -> return null
        }
        // Only typed numbers and fixed labels. In particular no provider names, timestamps or errors.
        val roundedTemperature = round(temperature * 10) / 10
        return "Current weather for the configured city (Open-Meteo): $roundedTemperature °C, $condition."
    }

    private fun JSONObject.number(key: String): Double? = (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }
}

private const val MAX_CITY_LENGTH = 64
private val CITY_PUNCTUATION = setOf('-'.code, '\''.code, '’'.code, '.'.code, ','.code, '，'.code, '·'.code)
private const val MAX_BODY_BYTES = 16_384L
private const val FAILURE_TTL_MS = 30_000L
private const val WEATHER_TTL_MS = 10 * 60_000L
private const val GEOCODE_TTL_MS = 24 * 60 * 60_000L
private val GEOCODING_URL = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl()
private val FORECAST_URL = "https://api.open-meteo.com/v1/forecast".toHttpUrl()

private fun weatherClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(1_200, TimeUnit.MILLISECONDS)
    .callTimeout(2_000, TimeUnit.MILLISECONDS)
    .followRedirects(false)
    .retryOnConnectionFailure(false)
    .build()
