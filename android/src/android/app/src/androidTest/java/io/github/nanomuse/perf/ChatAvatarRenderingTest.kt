package io.github.nanomuse.perf

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.data.db.MessageEntity
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.settings.getAppearancePrefs
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.care.Drink
import io.github.nanomuse.ideas.Ideas
import io.github.nanomuse.ui.avatar.AgentMood
import io.github.nanomuse.ui.avatar.AvatarSize
import io.github.nanomuse.ui.avatar.MeraAvatarVisualState
import io.github.nanomuse.ui.avatar.MeraCareWorkArt
import io.github.nanomuse.ui.avatar.MeraChatAvatarHeader
import io.github.nanomuse.ui.avatar.WORKING_CAPSULE_SCALE
import io.github.nanomuse.ui.chat.NmHomeChrome
import io.github.nanomuse.ui.home.MuseHeader
import io.github.nanomuse.ui.ideas.IdeasTab
import io.github.nanomuse.ui.pet.MeraPetTouchGeometry
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Renderer and interaction regression on a disposable instrumentation installation, not a benchmark. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class ChatAvatarRenderingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val avatarDescription get() = compose.activity.getString(R.string.nm_avatar_content_description)

    @Test fun chatAvatarRetainsHistoryAndOpensAModalQuickPet() {
        val sessionId = "chat-avatar-${UUID.randomUUID()}"
        val prefs = getAppearancePrefs(context)
        val oldSize = prefs.getString(AvatarSize.KEY, null)
        val activity = compose.activity
        val root = checkNotNull(compose.runOnUiThread { activity.findViewById<ViewGroup>(android.R.id.content) })
        check(compose.runOnUiThread { root.childCount } == 0) { "Expected an empty fixture Activity" }
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            check(prefs.edit().putString(AvatarSize.KEY, AvatarSize.EXTRA_LARGE.id).commit())
            runBlocking {
                db.chatDao().insertSession(
                    ChatSessionEntity(sessionId, title = CHAT_NAME, modelId = "fixture", createdAt = 0, updatedAt = 0),
                )
                repeat(TURNS) { turn ->
                    db.chatDao().insertMessage(fixtureMessage(sessionId, turn, "user", question(turn), 2 * turn))
                    db.chatDao().insertMessage(fixtureMessage(sessionId, turn, "assistant", "Local reply $turn", 2 * turn + 1))
                }
            }
            val repo = ChatRepository(db.chatDao())
            val providers = ProviderRepository(context)
            var opens = 0
            var chatBacks = 0
            val chatVisible = mutableStateOf(true)
            compose.setContent {
                MinisTheme {
                    BackHandler { chatBacks++ }
                    ChatScreen(
                        sessionId, repo, providers,
                        onBack = {},
                        nmHome = NmHomeChrome(isMainChat = false, onOpenDrawer = {}),
                        nmOpenPet = { opens++ },
                        nmConversationVisible = chatVisible.value,
                    )
                }
            }
            compose.waitUntil(30_000) {
                compose.onAllNodesWithText("Local reply ${TURNS - 1}").fetchSemanticsNodes().isNotEmpty()
            }
            val avatar = compose.onNodeWithContentDescription(activity.getString(R.string.nm_quick_pet_open))
            val list = compose.onNode(hasScrollToIndexAction())
            for (turn in listOf(TURNS - 1, 0, TURNS - 1)) {
                list.performScrollToKey("user:user-$turn")
                compose.onNodeWithText(question(turn)).assertIsDisplayed()
                avatar.assertIsDisplayed()
                compose.onNodeWithText(CHAT_NAME).assertIsDisplayed()
                assertNoWebView(root)
            }
            val layer = compose.onNodeWithTag(QUICK_PET_LAYER, useUnmergedTree = true)
            val scene = compose.onNodeWithTag(QUICK_PET_SCENE, useUnmergedTree = true)
            val full = compose.onNodeWithTag(QUICK_PET_FULL, useUnmergedTree = true)
            val avatarCenter = activityScreenCenter(avatar)
            val avatarWidth = avatar.fetchSemanticsNode().size.width
            val composer = compose.onNode(hasSetTextAction())
            composer.assertIsNotFocused()
            val composerCenter = activityScreenCenter(composer)
            fun openQuickPet() {
                avatar.performTouchInput { click() }
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithTag(QUICK_PET_FULL, useUnmergedTree = true)
                        .fetchSemanticsNodes().size == 1
                }
                full.assertIsDisplayed()
            }
            fun assertClosed() {
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithTag(QUICK_PET_LAYER, useUnmergedTree = true)
                        .fetchSemanticsNodes().isEmpty()
                }
                layer.assertDoesNotExist()
                compose.onNodeWithTag(QUICK_PET_NATIVE, useUnmergedTree = true).assertDoesNotExist()
            }

            // Interrupt the flight before the full-page action can appear. The first Back must
            // reverse the current animation, not finish opening or reach the Activity.
            val clock = compose.mainClock
            clock.autoAdvance = false
            val openingSceneWidth = try {
                fun tick() {
                    clock.advanceTimeByFrame()
                    // Android's separate dialog window needs a real measure/layout between test frames.
                    compose.waitForIdle()
                }
                fun sceneWidth() = scene.fetchSemanticsNode().boundsInRoot.width
                fun geometry(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true)
                    .fetchSemanticsNodes().map { "size=${it.size}, bounds=${it.boundsInRoot}" }

                avatar.performTouchInput { click() }
                var frames = 0
                while (!scene.isDisplayed() && frames < 48) {
                    tick()
                    frames++
                }
                assertTrue("No visible opening scene after $frames frames: " +
                    "layer=${geometry(QUICK_PET_LAYER)}, scene=${geometry(QUICK_PET_SCENE)}", scene.isDisplayed())
                layer.assertIsDisplayed()
                val initialWidth = sceneWidth()
                repeat(7) { tick() }
                full.assertDoesNotExist()
                val width = scene.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width
                assertTrue("Opening must grow before Back: $initialWidth -> $width", width > initialWidth)

                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                var shrinkingWidth: Float? = null
                repeat(8) {
                    if (shrinkingWidth == null) {
                        tick()
                        full.assertDoesNotExist()
                        if (scene.isDisplayed()) {
                            shrinkingWidth = sceneWidth().takeIf { it < width }
                        }
                    }
                }
                assertNotNull("Back must visibly shrink the scene before teardown: " +
                    "openingWidth=$width, layer=${geometry(QUICK_PET_LAYER)}, scene=${geometry(QUICK_PET_SCENE)}",
                    shrinkingWidth)
                layer.assertIsDisplayed()
                width
            } finally {
                clock.autoAdvance = true
            }
            assertClosed()
            avatar.assertIsDisplayed()
            compose.runOnIdle {
                assertEquals("Back during opening must stay in the modal", 0, chatBacks)
                assertEquals("Interrupted opening must not navigate", 0, opens)
            }

            openQuickPet()
            compose.runOnIdle { assertEquals("Touching the avatar must not navigate", 0, opens) }
            val bounds = layer.fetchSemanticsNode().boundsInRoot
            val petBounds = scene.fetchSemanticsNode().boundsInRoot
            val fullBounds = full.fetchSemanticsNode().boundsInRoot
            assertTrue("The full-body scene must still be growing during the flight",
                openingSceneWidth > 0f && openingSceneWidth < petBounds.width)
            assertTrue("The scene must expand beyond the avatar", petBounds.width > avatarWidth)
            assertTrue("The scene must not fill the modal", petBounds.height < bounds.height)
            assertTrue("The scene must be horizontally centered", abs(petBounds.center.x - bounds.center.x) < bounds.width * 0.05f)
            assertTrue("The scene must be vertically centered", abs(petBounds.center.y - bounds.center.y) < bounds.height * 0.05f)
            assertTrue("The full-page action must be to the right of the scene center", fullBounds.center.x > petBounds.center.x)
            assertTrue("The full-page action must be above the scene center", fullBounds.center.y < petBounds.center.y)

            // Use absolute screen input at the obscured avatar, not its direct semantics action.
            tapOnScreen(avatarCenter)
            assertClosed()
            avatar.assertIsDisplayed()
            compose.runOnIdle { assertEquals(0, opens) }

            openQuickPet()
            val sceneSize = scene.fetchSemanticsNode().size
            val geometry = checkNotNull(MeraPetTouchGeometry.forNative(sceneSize.width, sceneSize.height))
            // The chest-ruff sample is a BODY hit, not an award-triggering head hit.
            val body = Offset(
                (geometry.translateX + 264.0 * geometry.scale).toFloat(),
                (geometry.translateY + 672.0 * geometry.scale).toFloat(),
            )
            scene.performTouchInput { click(body) }
            layer.assertIsDisplayed()
            compose.runOnIdle { assertEquals(0, opens) }
            tapOnScreen(composerCenter)
            assertClosed()
            composer.assertIsNotFocused()
            compose.onNodeWithText(question(TURNS - 1)).assertIsDisplayed()

            openQuickPet()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            assertClosed()
            compose.runOnIdle {
                assertEquals("The first Back must not reach the Activity's chat handler", 0, chatBacks)
                assertEquals(0, opens)
            }

            openQuickPet()
            compose.runOnIdle { chatVisible.value = false }
            assertClosed()
            compose.runOnIdle { chatVisible.value = true }
            layer.assertDoesNotExist()

            openQuickPet()
            full.performTouchInput { click() }
            assertClosed()
            compose.waitUntil(5_000) { compose.runOnUiThread { opens == 1 } }
            compose.runOnIdle { assertEquals(1, opens) }
            assertNoWebView(root)

            // The real preference is observed without a relaunch. Hiding only removes the artwork.
            compose.runOnUiThread { AvatarSize.save(context, AvatarSize.HIDDEN) }
            avatar.assertDoesNotExist()
            compose.onNodeWithText(CHAT_NAME).assertIsDisplayed().performTouchInput { click() }
            compose.runOnIdle { assertEquals(2, opens) }
            layer.assertDoesNotExist()
            compose.runOnUiThread { AvatarSize.save(context, AvatarSize.EXTRA_LARGE) }
            avatar.assertIsDisplayed()
            assertNoWebView(root)
        } finally {
            // Detach before releasing the per-chat store and Room database.
            try {
                instrumentation.runOnMainSync { root.removeAllViews() }
            } finally {
                try {
                    instrumentation.runOnMainSync { ChatViewModelStore.release(sessionId) }
                } finally {
                    try {
                        db.close()
                    } finally {
                        val edit = prefs.edit()
                        if (oldSize == null) edit.remove(AvatarSize.KEY) else edit.putString(AvatarSize.KEY, oldSize)
                        check(edit.commit()) { "Could not restore the avatar size" }
                    }
                }
            }
        }
    }

    @Test fun ideasTabRestoresTheVisibleNativeHeaderAfterScrolling() {
        val prefs = getAppearancePrefs(context)
        val oldSize = prefs.getString(AvatarSize.KEY, null)
        val root = compose.activity.findViewById<ViewGroup>(android.R.id.content)
        val lastIdea = Ideas.load(compose.activity).last { it.ideas.isNotEmpty() }.ideas.last()
        try {
            check(prefs.edit().putString(AvatarSize.KEY, AvatarSize.EXTRA_LARGE.id).commit())
            var opens = 0
            compose.setContent {
                MinisTheme {
                    IdeasTab(
                        header = {
                            MuseHeader(
                                mood = AgentMood.IDLE,
                                name = CHAT_NAME,
                                onAvatarClick = { opens++ },
                                onNameClick = { opens++ },
                            )
                        },
                        onSendToChat = {},
                        onCreateRoutine = {},
                        onStartGoal = { _, _ -> },
                    )
                }
            }
            val avatar = compose.onNodeWithContentDescription(avatarDescription)
            val list = compose.onNode(hasScrollToIndexAction())
            avatar.assertIsDisplayed()
            assertNoWebView(root)
            list.performScrollToKey(lastIdea.id)
            compose.onNodeWithText(lastIdea.title).assertIsDisplayed()
            avatar.assertIsNotDisplayed()
            assertNoWebView(root)
            list.performScrollToKey("header")
            avatar.assertIsDisplayed().performTouchInput { click() }
            compose.runOnIdle { assertEquals(1, opens) }
            compose.onNodeWithText(CHAT_NAME).assertIsDisplayed().performTouchInput { click() }
            compose.runOnIdle { assertEquals(2, opens) }
            assertNoWebView(root)
        } finally {
            try {
                instrumentation.runOnMainSync { root.removeAllViews() }
            } finally {
                val edit = prefs.edit()
                if (oldSize == null) edit.remove(AvatarSize.KEY) else edit.putString(AvatarSize.KEY, oldSize)
                check(edit.commit()) { "Could not restore the avatar size" }
            }
        }
    }

    @Test fun nativeWorkingAvatarDrawsDistinctDrinksAndStopsWhenIneligible() {
        // Require the actual layered work scene, not just its loading fallback.
        assertNotNull("The packaged work art must load", MeraCareWorkArt.load(context.assets))
        val root = compose.activity.findViewById<ViewGroup>(android.R.id.content)
        val description = avatarDescription
        val drink = mutableStateOf<Drink?>(null)
        val visible = mutableStateOf(true)
        val resumed = mutableStateOf(false)
        var taps = 0
        compose.setContent {
            MinisTheme {
                Box(Modifier.size(200.dp, 152.dp).testTag(RENDER_SLOT), contentAlignment = Alignment.Center) {
                    MeraChatAvatarHeader(
                        discSize = 76.dp,
                        scale = WORKING_CAPSULE_SCALE,
                        state = MeraAvatarVisualState.WORKING,
                        drink = drink.value,
                        onClick = { taps++ },
                        contentDescription = description,
                        avatarVisible = visible.value,
                        deferIdleMotion = true,
                        lifecycleResumed = resumed.value,
                    )
                }
            }
        }
        val avatar = compose.onNodeWithContentDescription(avatarDescription)
        val slot = compose.onNodeWithTag(RENDER_SLOT)
        val noCup = slot.captureToImage().asAndroidBitmap()
        assertNoWebView(root)
        avatar.assertIsDisplayed()

        // PNG resources are decoded on IO. Wait for each visible resting cup, not a loading frame.
        compose.runOnIdle { drink.value = Drink.ORANGE }
        compose.waitUntil(5_000) { !noCup.sameAs(slot.captureToImage().asAndroidBitmap()) }
        val orange = slot.captureToImage().asAndroidBitmap()
        compose.runOnIdle { drink.value = Drink.MATCHA }
        compose.waitUntil(5_000) {
            val frame = slot.captureToImage().asAndroidBitmap()
            !orange.sameAs(frame) && !noCup.sameAs(frame)
        }
        val paused = slot.captureToImage().asAndroidBitmap()
        assertNoWebView(root)
        advanceWorkTime()
        assertTrue("Lifecycle-paused work must hold its resting pose", paused.sameAs(slot.captureToImage().asAndroidBitmap()))

        // Compare the paws/cup area so a letterbox or a working quote alone cannot pass this check.
        val restingPaws = lowerHalf(paused)
        compose.runOnIdle { resumed.value = true }
        compose.waitUntil(5_000) { !restingPaws.sameAs(lowerHalf(slot.captureToImage().asAndroidBitmap())) }
        assertNoWebView(root)
        compose.runOnIdle { visible.value = false }
        val invisible = slot.captureToImage().asAndroidBitmap()
        advanceWorkTime()
        assertTrue("An offscreen work scene must hold its resting pose", invisible.sameAs(slot.captureToImage().asAndroidBitmap()))
        assertTrue("An offscreen work scene must retain the resting drink", paused.sameAs(invisible))
        compose.runOnIdle { visible.value = true }
        compose.waitUntil(5_000) { !restingPaws.sameAs(lowerHalf(slot.captureToImage().asAndroidBitmap())) }
        compose.runOnIdle { resumed.value = false }
        avatar.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, taps) }
        assertNoWebView(root)
    }

    private fun activityScreenCenter(node: SemanticsNodeInteraction): Offset {
        val info = node.fetchSemanticsNode()
        return compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            val screen = IntArray(2).also(decor::getLocationOnScreen)
            val window = IntArray(2).also(decor::getLocationInWindow)
            info.boundsInWindow.center + Offset(
                (screen[0] - window[0]).toFloat(),
                (screen[1] - window[1]).toFloat(),
            )
        }
    }

    private fun tapOnScreen(point: Offset) {
        val downTime = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun advanceWorkTime() {
        // The animator delays in the Compose coroutine but samples real uptime.
        compose.mainClock.advanceTimeBy(500)
        SystemClock.sleep(500)
    }

    private fun lowerHalf(frame: Bitmap): Bitmap {
        val top = frame.height / 2
        return Bitmap.createBitmap(frame, 0, top, frame.width, frame.height - top)
    }

    private fun fixtureMessage(sessionId: String, turn: Int, role: String, text: String, order: Int): MessageEntity {
        val id = if (role == "user") "user-$turn" else "reply-$turn"
        val parts = JSONArray().put(JSONObject().put("type", "text").put("value", text))
        return MessageEntity(id, sessionId, role, parts.toString(), 0, sortOrder = order)
    }

    private fun assertNoWebView(root: View) {
        assertFalse("The visible chat header must not mount a WebView", compose.runOnUiThread { hasWebView(root) })
    }

    private fun hasWebView(view: View): Boolean = view is WebView ||
        (view is ViewGroup && (0 until view.childCount).any { hasWebView(view.getChildAt(it)) })

    private fun question(turn: Int) = "Local avatar fixture message $turn"

    private companion object {
        const val CHAT_NAME = "Avatar fixture chat"
        const val RENDER_SLOT = "avatar-render-slot"
        const val QUICK_PET_LAYER = "nm_quick_pet_layer"
        const val QUICK_PET_SCENE = "nm_quick_pet_scene"
        const val QUICK_PET_FULL = "nm_quick_pet_full"
        const val QUICK_PET_NATIVE = "quick_pet_native"
        const val TURNS = 24
    }
}
