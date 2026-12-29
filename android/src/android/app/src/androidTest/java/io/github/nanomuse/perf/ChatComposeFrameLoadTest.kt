package io.github.nanomuse.perf

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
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
import com.openminis.app.ui.settings.getAppearancePrefs
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.ui.avatar.AvatarSize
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
 * Copy this unchanged onto all revisions. Keep emulator image,
 * density, renderer, animation scales and build type identical; compare repeated runs.
 * These are window TOTAL_DURATION diagnostics, not FPS or a device performance gate.
 * Discrete scroll-to-key actions deliberately exercise layout, not continuous flings.
 * The built-in Hidden avatar preference isolates the list from the separate, continuously
 * animated WebView. The preference is restored, and other animations remain unchanged.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class ChatComposeFrameLoadTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val sessionId = "compose-frame-${UUID.randomUUID()}"
    private val chatMounted = CountDownLatch(1)
    private val chatDisposed = CountDownLatch(1)
    private var changedAvatarPreference = false
    private var originalAvatarPreference: String? = null
    private var fixtureContent: ViewGroup? = null
    private var frames: WindowFrames? = null

    @After fun closeFixture() {
        stage("teardown_recorder")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            frames?.close()
        } finally {
            try {
                stage("teardown_composition")
                fixtureContent?.let { root ->
                    // Tear down this Activity's content without waiting for a new composition frame.
                    instrumentation.runOnMainSync {
                        root.removeAllViews()
                    }
                }
                check(chatMounted.count != 0L || chatDisposed.count == 0L) {
                    "Mounted chat fixture was not disposed"
                }
            } finally {
                try {
                    stage("teardown_store")
                    instrumentation.runOnMainSync { ChatViewModelStore.release(sessionId) }
                } finally {
                    try {
                        db.close()
                    } finally {
                        if (changedAvatarPreference) {
                            stage("teardown_preference")
                            val prefs = getAppearancePrefs(context).edit()
                            val original = originalAvatarPreference
                            if (original == null) prefs.remove(AvatarSize.KEY) else prefs.putString(AvatarSize.KEY, original)
                            check(prefs.commit()) { "Could not restore the avatar preference" }
                        }
                    }
                }
            }
        }
    }

    @Test fun shortMessagesScrollThroughHistoryAndBack() {
        stage("prepare_fixture")
        val appearance = getAppearancePrefs(context)
        originalAvatarPreference = appearance.getString(AvatarSize.KEY, null)
        changedAvatarPreference = true
        check(appearance.edit().putString(AvatarSize.KEY, AvatarSize.HIDDEN.id).commit()) {
            "Could not isolate the chat list from the animated avatar"
        }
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
        stage("install_chat_content")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = compose.activity
        var root: ViewGroup? = null
        var childCount: Int? = null
        instrumentation.runOnMainSync {
            root = activity.findViewById<ViewGroup>(android.R.id.content)
            childCount = root?.childCount
        }
        val emptyRoot = checkNotNull(root) { "Fixture Activity has no content root" }
        check(childCount == 0) { "Fixture Activity content was not empty" }
        fixtureContent = emptyRoot
        compose.setContent {
            MinisTheme {
                DisposableEffect(Unit) {
                    chatMounted.countDown()
                    onDispose { chatDisposed.countDown() }
                }
                ChatScreen(sessionId, repo, providers, onBack = {}, nmHome = NmHomeChrome(false) {})
            }
        }
        stage("wait_for_latest_reply")
        compose.waitUntil(30_000) {
            compose.onAllNodesWithText("Fixture reply ${TURNS - 1}. A short local response.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val list = compose.onNode(hasScrollToIndexAction())
        // Initial restore/autoscroll and first-use composition are warmup, not measured.
        stage("warmup_scroll")
        list.performScrollToKey("user:user-${TURNS - 1}")
        compose.onNodeWithText(userText(TURNS - 1)).assertIsDisplayed()
        stage("install_frame_listener")
        val recorder = WindowFrames(compose.activity.window)
        frames = recorder
        instrumentation.runOnMainSync { recorder.install() }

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
        stage("collect_frame_metrics")
        instrumentation.runOnMainSync { recorder.uninstall() }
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
        stage("before_$name")
        awaitWindowVsyncs(name)
        recorder.drain()
        stage(name)
        val start = System.nanoTime()
        action() // The final assertIsDisplayed already synchronizes the target layout.
        val end = System.nanoTime()
        stage("after_$name")
        // A handler barrier alone cannot fence a RenderThread callback that has
        // not been enqueued yet. Allow two real vsync turns, outside the measured
        // interval, then drain callbacks. Classification uses frame vsync time,
        // never callback delivery time, so late delivery cannot switch phases.
        awaitWindowVsyncs(name)
        recorder.drain()
        return Phase(name, start, end)
    }

    private fun awaitWindowVsyncs(phase: String) {
        val settled = CountDownLatch(1)
        Handler(android.os.Looper.getMainLooper()).post {
            Choreographer.getInstance().postFrameCallback {
                Choreographer.getInstance().postFrameCallback { settled.countDown() }
            }
        }
        check(settled.await(10, TimeUnit.SECONDS)) { "Window vsync fence timed out: $phase" }
    }

    private fun runLabel(): String = (InstrumentationRegistry.getArguments().getString("runLabel") ?: "unspecified")
        .replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)

    private fun stage(label: String) {
        Log.i(TAG, "run=${runLabel()} stage=$label avatar=hidden")
    }

    private fun report(phase: Phase, all: List<Sample>) {
        val selected = all.filter { phase.contains(it) }
        val sorted = selected.map { it.durationNs }.sorted()
        val unknown = selected.map { it.unknownDelayNs }.filter { it >= 0 }.sorted()
        // FrameMetrics uses negative values for unavailable data. Zero duration is a valid sample.
        val layout = selected.map { it.layoutMeasureNs }.filter { it >= 0 }.sorted()
        val draw = selected.map { it.drawNs }.filter { it >= 0 }.sorted()
        fun ms(ns: Long) = String.format(Locale.US, "%.3f", ns / 1_000_000.0)
        fun percentile(percent: Int, durations: List<Long> = sorted): String = if (durations.isEmpty()) "NA" else {
            ms(durations[(ceil(percent / 100.0 * durations.size).toInt() - 1).coerceIn(durations.indices)])
        }
        Log.i(TAG, "run=${runLabel()} phase=${phase.name} workload=discrete_scroll_to_key turns=$TURNS " +
            "avatar=hidden sdk=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.joinToString(",")} " +
            "window_ms=${ms(phase.endNs - phase.startNs)} count=${sorted.size} " +
            "p50_ms=${percentile(50)} p90_ms=${percentile(90)} p95_ms=${percentile(95)} " +
            "max_ms=${sorted.lastOrNull()?.let { ms(it) } ?: "NA"} " +
            "unknown_delay_count=${unknown.size} " +
            "unknown_delay_p95_ms=${if (unknown.isEmpty()) "NA" else ms(unknown[(ceil(0.95 * unknown.size).toInt() - 1).coerceIn(unknown.indices)])} " +
            "listener_dropped=${selected.sumOf { it.droppedBefore }} valid=${sorted.isNotEmpty()} " +
            "layout_count=${layout.size} layout_p50_ms=${percentile(50, layout)} layout_p95_ms=${percentile(95, layout)} " +
            "draw_count=${draw.size} draw_p50_ms=${percentile(50, draw)} draw_p95_ms=${percentile(95, draw)}")
    }

    private data class Phase(val name: String, val startNs: Long, val endNs: Long) {
        fun contains(sample: Sample) = sample.vsyncNs >= startNs && sample.vsyncNs <= endNs
    }
    private data class Sample(
        val vsyncNs: Long,
        val durationNs: Long,
        val unknownDelayNs: Long,
        val droppedBefore: Int,
        val layoutMeasureNs: Long,
        val drawNs: Long,
    )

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
                values.add(
                    Sample(
                        vsync, duration, metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION), dropped,
                        metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
                        metrics.getMetric(FrameMetrics.DRAW_DURATION),
                    ),
                )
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
