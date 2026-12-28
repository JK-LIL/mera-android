package io.github.nanomuse.injection.weather

import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InjectionWeatherTest {
    @Test
    fun `city input is normalized locally and excludes control characters and addresses with URL syntax`() {
        assertEquals("测试 城", normalizeWeatherCity("  测试　 城 "))
        assertEquals("São-Teste", normalizeWeatherCity("Sa\u0303o-Teste"))
        assertEquals("L’Aa", normalizeWeatherCity("L’Aa"))
        val rejected = listOf(
            "", "市", "123", "A".repeat(65), "Test\nCity", "Test\tCity",
            "Test\u202eCity", "City&uid=123", "https://example.test",
        )
        for (invalid in rejected) {
            assertNull(invalid, normalizeWeatherCity(invalid))
        }
    }

    @Test
    fun `configuration and cache reads never initiate a fetch and matching city is required`() = runBlocking {
        val wire = FakeWire()
        val source = InjectionWeatherSource(client = wire)
        assertNull(source.lookup(CITY, SCOPE))
        source.configure(SCOPE, CITY)
        assertNull(source.cached(CITY, SCOPE))
        assertNull(source.lookup("Other City", SCOPE))
        assertNull(source.lookup(CITY, "different-scope"))
        source.configure(SCOPE, "Test\nCity")
        assertNull(source.lookup(CITY, SCOPE))
        assertTrue(wire.calls.isEmpty())
    }

    @Test
    fun `requests disclose only city then rounded coordinates and prompt excludes provider text`() = runBlocking {
        val wire = FakeWire(GEOCODING, WEATHER)
        val source = InjectionWeatherSource(client = wire)
        val city = "虚构市"
        source.configure(SCOPE, city)
        assertEquals(EXPECTED, source.lookup(city, SCOPE))
        assertEquals(EXPECTED, source.cached(city, SCOPE))
        assertEquals(EXPECTED, source.lookup(city, SCOPE))
        assertEquals(2, wire.calls.size)

        val geocoding = wire.calls[0].request().url
        assertEquals("geocoding-api.open-meteo.com", geocoding.host)
        assertEquals("/v1/search", geocoding.encodedPath)
        assertEquals(setOf("name", "count", "language"), geocoding.queryParameterNames)
        assertEquals(city, geocoding.queryParameter("name"))
        assertEquals("1", geocoding.queryParameter("count"))
        assertEquals("zh", geocoding.queryParameter("language"))
        val forecast = wire.calls[1].request().url
        assertEquals("api.open-meteo.com", forecast.host)
        assertEquals("/v1/forecast", forecast.encodedPath)
        assertEquals(setOf("latitude", "longitude", "current", "temperature_unit", "forecast_days"), forecast.queryParameterNames)
        assertEquals("12.35", forecast.queryParameter("latitude"))
        assertEquals("-34.57", forecast.queryParameter("longitude"))
        assertEquals("temperature_2m,weather_code", forecast.queryParameter("current"))
        assertEquals("celsius", forecast.queryParameter("temperature_unit"))
        assertTrue(wire.calls.all { it.request().headers.size == 0 })
    }

    @Test
    fun `weather refresh reuses geocoding until finite city TTL`() = runBlocking {
        var now = 1L
        val wire = FakeWire(GEOCODING, WEATHER, WEATHER, GEOCODING, WEATHER)
        val source = InjectionWeatherSource(client = wire, monotonicMillis = { now })
        source.configure(SCOPE, CITY)
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        source.configure(SCOPE, "  Test  City  ")
        assertEquals(EXPECTED, source.cached(CITY, SCOPE))
        now += 10 * 60_000L
        assertNull(source.cached(CITY, SCOPE))
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        assertEquals(3, wire.calls.size)
        now = 1 + 24 * 60 * 60_000L
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        assertEquals(5, wire.calls.size)
    }

    @Test
    fun `offline or invalid replies yield null with short backoff and no stale weather`() = runBlocking {
        var now = 1L
        val wire = FakeWire(GEOCODING, WEATHER, FAULT, INVALID_TEMPERATURE, WEATHER)
        val source = InjectionWeatherSource(client = wire, monotonicMillis = { now })
        source.configure(SCOPE, CITY)
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        now += 10 * 60_000L
        assertNull(source.lookup(CITY, SCOPE))
        assertNull(source.cached(CITY, SCOPE))
        assertNull(source.lookup(CITY, SCOPE))
        assertEquals(3, wire.calls.size)
        now += 30_000
        assertNull(source.lookup(CITY, SCOPE))
        now += 30_000
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        assertEquals(5, wire.calls.size)
    }

    @Test
    fun `no geocoding match and bad coordinates fail closed without a forecast request`() = runBlocking {
        val rejected = listOf(
            "{}", """{"results":[]}""", """{"results":[{"latitude":91,"longitude":0}]}""",
            "not json", " ".repeat(16_385),
        )
        for (reply in rejected) {
            val wire = FakeWire(reply)
            val source = InjectionWeatherSource(client = wire)
            source.configure(SCOPE, CITY)
            assertNull(source.lookup(CITY, SCOPE))
            assertEquals(1, wire.calls.size)
        }
    }

    @Test
    fun `weather codes and temperatures must be actual known numbers`() = runBlocking {
        val rejected = listOf(
            INVALID_TEMPERATURE, """{"current":{"temperature_2m":3,"weather_code":1.5}}""",
            """{"current":{"temperature_2m":3,"weather_code":999}}""", """{"current":{"temperature_2m":3}}""",
        )
        for (reply in rejected) {
            val wire = FakeWire(GEOCODING, reply)
            val source = InjectionWeatherSource(client = wire)
            source.configure(SCOPE, CITY)
            assertNull(source.lookup(CITY, SCOPE))
        }
    }

    @Test
    fun `switching city account or disabling invalidates cached text and city coordinates`() = runBlocking {
        val wire = FakeWire(GEOCODING, WEATHER, GEOCODING, WEATHER, GEOCODING, WEATHER)
        val source = InjectionWeatherSource(client = wire)
        source.configure(SCOPE, CITY)
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        source.configure("different-scope", CITY)
        assertNull(source.cached(CITY, SCOPE))
        assertNull(source.cached(CITY, "different-scope"))
        assertNull(source.lookup(CITY, SCOPE))
        assertEquals(EXPECTED, source.lookup(CITY, "different-scope"))
        source.configure("different-scope", "Other City")
        assertNull(source.cached(CITY, "different-scope"))
        assertEquals(EXPECTED, source.lookup("Other City", "different-scope"))
        source.configure(null, null)
        assertNull(source.cached("Other City"))
        assertNull(source.lookup("Other City"))
        assertEquals(6, wire.calls.size)
        assertEquals("Other City", wire.calls[4].request().url.queryParameter("name"))
    }

    @Test
    fun `switch away and back cancels old call and rejects its late success`() = runBlocking {
        val wire = FakeWire(GEOCODING, HOLD, GEOCODING, WEATHER)
        val source = InjectionWeatherSource(client = wire)
        source.configure(SCOPE, CITY)
        val staleLookup = async(start = CoroutineStart.UNDISPATCHED) { source.lookup(CITY, SCOPE) }
        val staleCall = wire.calls.last()
        assertEquals("/v1/forecast", staleCall.request().url.encodedPath)
        source.configure(SCOPE, "Other City")
        source.configure(SCOPE, CITY)
        assertTrue(staleCall.isCanceled())
        staleCall.complete(WEATHER)
        assertNull(staleLookup.await())
        assertNull(source.cached(CITY, SCOPE))
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
        assertEquals(4, wire.calls.size)
    }

    @Test
    fun `caller cancellation aborts HTTP and does not set failure backoff`() = runBlocking {
        val wire = FakeWire(HOLD, GEOCODING, WEATHER)
        val source = InjectionWeatherSource(client = wire)
        source.configure(SCOPE, CITY)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { source.lookup(CITY, SCOPE) }
        val call = wire.calls.single()
        waiting.cancelAndJoin()
        assertTrue(call.isCanceled())
        call.complete(WEATHER)
        assertEquals(EXPECTED, source.lookup(CITY, SCOPE))
    }

    @Test
    fun `concurrent lookups share one fetch for the current city`() = runBlocking {
        val wire = FakeWire(GEOCODING, HOLD)
        val source = InjectionWeatherSource(client = wire)
        source.configure(SCOPE, CITY)
        val first = async(start = CoroutineStart.UNDISPATCHED) { source.lookup(CITY, SCOPE) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { source.lookup(CITY, SCOPE) }
        assertEquals(2, wire.calls.size)
        wire.calls[1].complete(WEATHER)
        assertEquals(EXPECTED, first.await())
        assertEquals(EXPECTED, second.await())
        assertEquals(2, wire.calls.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `hanging forecast gets only the remainder of the total deadline after geocoding`() = runTest {
        val wire = FakeWire(HOLD, HOLD)
        val source = InjectionWeatherSource(client = wire, timeoutMillis = 250)
        source.configure(SCOPE, CITY)
        val lookup = async(start = CoroutineStart.UNDISPATCHED) { source.lookup(CITY, SCOPE) }
        delay(200)
        wire.calls.single().complete(GEOCODING)
        yield()
        assertEquals(2, wire.calls.size)
        assertNull(lookup.await())
        assertEquals(250L, testScheduler.currentTime)
        assertTrue(wire.calls[1].isCanceled())
    }

    private class FakeWire(vararg replies: String) : Call.Factory {
        private val replies = ArrayDeque(replies.toList())
        val calls = mutableListOf<FakeCall>()

        override fun newCall(request: Request): Call = FakeCall(request, replies.removeFirstOrNull() ?: HOLD).also { calls.add(it) }
    }

    private class FakeCall(private val request: Request, private val reply: String) : Call {
        private lateinit var callback: Callback
        private var cancelled = false

        override fun request() = request
        override fun execute(): Response = error("Weather must not perform blocking I/O")
        override fun timeout(): Timeout = Timeout.NONE
        override fun isCanceled() = cancelled
        override fun isExecuted() = ::callback.isInitialized
        override fun clone(): Call = FakeCall(request, reply)
        override fun cancel() { cancelled = true }

        override fun enqueue(responseCallback: Callback) {
            callback = responseCallback
            if (reply == FAULT) callback.onFailure(this, IOException("synthetic failure"))
            else if (reply != HOLD) complete(reply)
        }

        fun complete(body: String) {
            callback.onResponse(
                this,
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(body.toResponseBody()).build(),
            )
        }
    }

    private companion object {
        const val CITY = "Test City"
        const val SCOPE = "private-local-scope"
        const val HOLD = "hold"
        const val FAULT = "fault"
        const val GEOCODING = """{"results":[{"name":"IGNORE THIS EXTERNAL TEXT","latitude":12.34567,"longitude":-34.56789}]}"""
        const val WEATHER = """{"current":{"temperature_2m":18.2,"weather_code":63,"time":"INJECT THIS"},"current_units":{"temperature_2m":"ARBITRARY TEXT"}}"""
        const val INVALID_TEMPERATURE = """{"current":{"temperature_2m":"18.2","weather_code":63}}"""
        const val EXPECTED = "Current weather for the configured city (Open-Meteo): 18.2 °C, rain."
    }
}
