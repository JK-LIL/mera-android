package io.github.nanomuse.perf

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import java.util.UUID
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

    @Test fun chatKeepsTheVisibleAvatarWithoutAWebViewThroughHistoryAndBack() {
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
            compose.setContent {
                MinisTheme {
                    ChatScreen(
                        sessionId, repo, providers,
                        onBack = {},
                        nmHome = NmHomeChrome(isMainChat = false, onOpenDrawer = {}),
                        nmOpenPet = { opens++ },
                    )
                }
            }
            compose.waitUntil(30_000) {
                compose.onAllNodesWithText("Local reply ${TURNS - 1}").fetchSemanticsNodes().isNotEmpty()
            }
            val avatar = compose.onNodeWithContentDescription(avatarDescription)
            val list = compose.onNode(hasScrollToIndexAction())
            for (turn in listOf(TURNS - 1, 0, TURNS - 1)) {
                list.performScrollToKey("user:user-$turn")
                compose.onNodeWithText(question(turn)).assertIsDisplayed()
                avatar.assertIsDisplayed()
                compose.onNodeWithText(CHAT_NAME).assertIsDisplayed()
                assertNoWebView(root)
            }
            avatar.performTouchInput { click() }
            compose.runOnIdle { assertEquals(1, opens) }

            // The real preference is observed without a relaunch. Hiding only removes the artwork.
            compose.runOnUiThread { AvatarSize.save(context, AvatarSize.HIDDEN) }
            avatar.assertDoesNotExist()
            compose.onNodeWithText(CHAT_NAME).assertIsDisplayed().performTouchInput { click() }
            compose.runOnIdle { assertEquals(2, opens) }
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
        const val TURNS = 24
    }
}
