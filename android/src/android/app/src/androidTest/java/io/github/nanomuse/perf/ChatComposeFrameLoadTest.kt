package io.github.nanomuse.perf

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.ui.chat.NmHomeChrome
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * Real ChatScreen/window regression, with no send action, agent loop or backend fixture.
 * Run only on a fresh disposable emulator: the normal Application still initializes.
 *
 * Minimum command (from android/src/android, with the emulator running):
 * ./gradlew :app:connectedDebugAndroidTest -Pnm.abi=x86_64 \
 *   -Pandroid.testInstrumentationRunnerArguments.class=io.github.nanomuse.perf.ChatComposeFrameLoadTest
 *
 * Copy this unchanged onto baseline 01200950 and the candidate. Keep emulator image,
 * density, renderer, animation scales and build type identical; compare repeated runs.
 * These are window TOTAL_DURATION diagnostics, not FPS or a device performance gate.
 * Discrete scroll-to-key actions deliberately exercise layout, not continuous flings.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class ChatComposeFrameLoadTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val sessionId = "compose-frame-${UUID.randomUUID()}"
    private val showChat = mutableStateOf(true)
    private var contentInstalled = false
    private var frames: WindowFrames? = null

    @After fun closeFixture() {
        try {
            frames?.close()
        } finally {
            try {
                compose.runOnIdle {
                    if (contentInstalled) showChat.value = false
                }
                compose.runOnIdle { ChatViewModelStore.release(sessionId) }
            } finally {
                db.close()
            }
        }
    }

    @Test fun shortMessagesScrollThroughHistoryAndBack() {
        runBlocking {
            db.chatDao().insertSession(
                ChatSessionEntity(sessionId, modelId = "fixture", createdAt = 0, updatedAt = 0),
            )
            repeat(TURNS) { turn ->
                insertText("user-$turn", "user", userText(turn), turn * 2)
                insertText("reply-$turn", "assistant", "Fixture reply $turn. A short local response.", turn * 2 + 1)
            }
        }
        val repo = ChatRepository(db.chatDao())
        val providers = ProviderRepository(context)
        compose.setContent {
            if (showChat.value) MinisTheme {
                ChatScreen(sessionId, repo, providers, onBack = {}, nmHome = NmHomeChrome(false) {})
            }
        }
        contentInstalled = true
        compose.waitUntil(30_000) {
            compose.onAllNodesWithText("Fixture reply ${TURNS - 1}. A short local response.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        val list = compose.onNode(hasScrollToIndexAction())
        // Initial restore/autoscroll and first-use composition are warmup, not measured.
        list.performScrollToKey("user:user-${TURNS - 1}")
        compose.onNodeWithText(userText(TURNS - 1)).assertIsDisplayed()
        val recorder = WindowFrames(compose.activity.window)
        frames = recorder
        compose.runOnIdle { recorder.install() }

        val history = measurePhase("scroll_to_history", recorder) {
            for (turn in TURNS - 2 downTo 0) {
                list.performScrollToKey("user:user-$turn")
                compose.onNodeWithText(userText(turn)).assertIsDisplayed()
            }
        }
        compose.onNodeWithText(userText(0)).assertIsDisplayed()
        val latest = measurePhase("scroll_to_latest", recorder) {
            for (turn in 1 until TURNS) {
                list.performScrollToKey("user:user-$turn")
                compose.onNodeWithText(userText(turn)).assertIsDisplayed()
            }
        }
        compose.onNodeWithText(userText(TURNS - 1)).assertIsDisplayed()
        compose.runOnIdle { recorder.uninstall() }
        val samples = recorder.snapshot()
        report(history, samples)
        report(latest, samples)
        // Zero samples means this environment did not measure the workload. This is
        // an instrumentation-validity check, not a frame-time/count target.
        for (phase in listOf(history, latest)) {
            assertTrue("No real window frames for ${phase.name}; comparison is invalid", samples.any { phase.contains(it) })
        }
    }

    private suspend fun insertText(id: String, role: String, value: String, order: Int) {
        val parts = JSONArray().put(JSONObject().put("type", "text").put("value", value))
        db.chatDao().insertMessage(MessageEntity(id, sessionId, role, parts.toString(), 0, sortOrder = order))
    }

    private fun userText(turn: Int) = "Fixture question $turn. Scroll this short message."

    private fun measurePhase(name: String, recorder: WindowFrames, action: () -> Unit): Phase {
        compose.waitForIdle()
        recorder.drain()
        val start = System.nanoTime()
        action()
        compose.waitForIdle()
        val end = System.nanoTime()
        // A handler barrier alone cannot fence a RenderThread callback that has
        // not been enqueued yet. Allow two real vsync turns, outside the measured
        // interval, then drain callbacks. Classification uses frame vsync time,
        // never callback delivery time, so late delivery cannot switch phases.
        val settled = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Choreographer.getInstance().postFrameCallback {
                Choreographer.getInstance().postFrameCallback { settled.countDown() }
            }
        }
        check(settled.await(10, TimeUnit.SECONDS)) { "Window vsync fence timed out" }
        recorder.drain()
        return Phase(name, start, end)
    }

    private fun report(phase: Phase, all: List<Sample>) {
        val selected = all.filter { phase.contains(it) }
        val sorted = selected.map { it.durationNs }.sorted()
        val unknown = selected.map { it.unknownDelayNs }.filter { it >= 0 }.sorted()
        fun ms(ns: Long) = String.format(Locale.US, "%.3f", ns / 1_000_000.0)
        fun percentile(percent: Int): String = if (sorted.isEmpty()) "NA" else {
            ms(sorted[(ceil(percent / 100.0 * sorted.size).toInt() - 1).coerceIn(sorted.indices)])
        }
        val runLabel = (InstrumentationRegistry.getArguments().getString("runLabel") ?: "unspecified")
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        Log.i(TAG, "run=$runLabel phase=${phase.name} workload=discrete_scroll_to_key turns=$TURNS " +
            "sdk=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.joinToString(",")} " +
            "window_ms=${ms(phase.endNs - phase.startNs)} count=${sorted.size} " +
            "p50_ms=${percentile(50)} p90_ms=${percentile(90)} p95_ms=${percentile(95)} " +
            "max_ms=${sorted.lastOrNull()?.let { ms(it) } ?: "NA"} " +
            "unknown_delay_count=${unknown.size} " +
            "unknown_delay_p95_ms=${if (unknown.isEmpty()) "NA" else ms(unknown[(ceil(0.95 * unknown.size).toInt() - 1).coerceIn(unknown.indices)])} " +
            "listener_dropped=${selected.sumOf { it.droppedBefore }} valid=${sorted.isNotEmpty()}")
    }

    private data class Phase(val name: String, val startNs: Long, val endNs: Long) {
        fun contains(sample: Sample) = sample.vsyncNs >= startNs && sample.vsyncNs <= endNs
    }
    private data class Sample(val vsyncNs: Long, val durationNs: Long, val unknownDelayNs: Long, val droppedBefore: Int)

    private class WindowFrames(private val window: Window) {
        private val thread = HandlerThread("chat-fixture-frame-metrics").apply { start() }
        private val handler = Handler(thread.looper)
        private val values = mutableListOf<Sample>()
        private var installed = false
        private var closed = false
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
            // FrameMetrics is reused by Android. Copy primitive values in the callback.
            val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val vsync = metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            if (duration > 0 && vsync > 0) synchronized(values) {
                values.add(Sample(vsync, duration, metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION), dropped))
            }
        }

        // Call install/uninstall on the instrumentation Activity's main thread.
        fun install() {
            window.addOnFrameMetricsAvailableListener(listener, handler)
            installed = true
        }
        fun uninstall() {
            if (installed) window.removeOnFrameMetricsAvailableListener(listener)
            installed = false
        }
        fun drain() {
            val done = CountDownLatch(1)
            check(handler.post { done.countDown() }) { "Frame callback thread stopped" }
            check(done.await(10, TimeUnit.SECONDS)) { "Frame callback drain timed out" }
        }
        fun snapshot(): List<Sample> {
            drain()
            return synchronized(values) { values.toList() }
        }
        fun close() {
            if (closed) return
            InstrumentationRegistry.getInstrumentation().runOnMainSync { uninstall() }
            drain()
            thread.quitSafely()
            thread.join(10_000)
            check(!thread.isAlive) { "Frame callback thread did not stop" }
            closed = true
        }
    }

    private companion object {
        const val TURNS = 24
        const val TAG = "ChatComposeFrameLoad"
    }
}
