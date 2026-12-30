// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.ui.chat.ChatScreen
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModelStore
import com.openminis.app.ui.settings.KEY_NM_SHOW_STEPS
import com.openminis.app.ui.settings.getAppearancePrefs
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.chat.hasInteractionTool
import io.github.nanomuse.chat.replyId
import io.github.nanomuse.interactions.InteractionModelFixture.Tool
import io.github.nanomuse.plugins.store.PluginStores
import io.github.nanomuse.ui.chat.NmHomeChrome
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run on a fresh disposable emulator. Stage the independently packed starlight-v1.meraplugin
 * in cache/share/plugin-qa before running. The wallet is the real local wallet of that emulator.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class InteractionChatInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val account = PluginStores.accountKey(context)
    private val providers = ProviderRepository(context)
    private val repositoryId = "interaction-provider-${UUID.randomUUID()}"
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val first = "interaction-chat-${UUID.randomUUID()}"
    private val second = "interaction-other-${UUID.randomUUID()}"
    private val session = mutableStateOf<String?>(null)
    private val prefs = getAppearancePrefs(context)
    private val previousSteps = prefs.all[KEY_NM_SHOW_STEPS] as? Boolean
    private lateinit var model: InteractionModelFixture
    private var installedPlugin = false
    private var providerAdded = false

    @After fun closeFixture() {
        try {
            compose.runOnUiThread { session.value = null }
            compose.waitForIdle()
        } finally {
            try {
                compose.runOnUiThread {
                    ChatViewModelStore.release(first)
                    ChatViewModelStore.release(second)
                }
            } finally {
                database.close()
                try {
                    if (providerAdded) providers.removeInstance(repositoryId)
                    if (installedPlugin) PluginStores.get(context).uninstall(STARLIGHT, true, account)
                    prefs.edit().apply {
                        if (previousSteps == null) remove(KEY_NM_SHOW_STEPS)
                        else putBoolean(KEY_NM_SHOW_STEPS, previousSteps)
                    }.commit()
                } finally {
                    if (::model.isInitialized) model.close()
                }
            }
        }
    }

    @Test fun legacyGameAndDrinkUseRealChatToolAndEventPaths() {
        installStarlight()
        runBlocking { MeraCare.pet(context) }
        val balance = wallet()
        assertTrue("Fresh fixture requires enough gold for orange juice", balance >= Drink.ORANGE.price)
        assertTrue(prefs.edit().putBoolean(KEY_NM_SHOW_STEPS, false).commit())

        model = InteractionModelFixture()
        val failEvent = AtomicBoolean(true)
        model.respondWith { request ->
            val latest = messages(request).last()
            val content = latest.optString("content")
            when {
                latest.optString("role") == "tool" && latest.optString("tool_call_id") == "call_list" ->
                    InteractionModelFixture.tools(
                        Tool("call_game", "mera_invite_game", JSONObject().put("game_id", STARLIGHT)),
                        Tool("call_ignored", "mera_request_drink", JSONObject().put("drink_id", "orange")),
                    )
                content == START -> InteractionModelFixture.tools(Tool("call_list", "mera_list_games"))
                content == OTHER -> InteractionModelFixture.text(OTHER_REPLY)
                content == DRINK -> InteractionModelFixture.tools(
                    Tool("call_drink", "mera_request_drink", JSONObject().put("drink_id", "orange")),
                )
                content == CONTINUE -> InteractionModelFixture.text(CONTINUED)
                failEvent.get() -> InteractionModelFixture.interrupted("Partial fixture reply.")
                else -> InteractionModelFixture.text(EVENT_REPLY)
            }
        }
        setUpChats()
        open(first)
        send(START)
        val game = awaitCard("call_game")
        assertEquals(STARLIGHT, game.game?.id)
        assertEquals(InteractionStatus.PENDING, game.status)
        awaitTag("mera_interaction_card_${game.id}").assertIsDisplayed()
        assertEquals(balance, wallet())
        assertFalse(cards(first).any { it.anchor.toolCallId == "call_ignored" })
        val listing = model.requests.flatMap(::messages).first {
            it.optString("role") == "tool" && it.optString("tool_call_id") == "call_list"
        }
        assertTrue("The actual list output must identify the installed game", listing.getString("content").contains(STARLIGHT))

        click("mera_interaction_accept_${game.id}")
        awaitTag("plugin_game_screen").assertIsDisplayed()
        compose.waitUntil(15_000) { script("document.querySelector('#status')?.dataset.state") == "ready" }
        for (id in listOf("star-1", "star-2", "star-3", "finish")) {
            assertEquals("true", script("""
                (() => {
                    const element = document.getElementById(${JSONObject.quote(id)});
                    if (!element || element.disabled) return false;
                    element.click();
                    return true;
                })()
            """.trimIndent()))
        }
        val failed = awaitEvent(game.id, InteractionDelivery.FAILED)
        assertEquals(balance + 3, wallet())
        val failedOutbound = eventRequests(failed)
        assertTrue("A failed delivery must have attempted the original text", failedOutbound.isNotEmpty())
        assertEventMessage(first, failed)
        assertTrue(rows(first).none { it.id == failed.replyId() })

        open(second)
        send(OTHER)
        awaitReply(OTHER_REPLY)
        assertTrue(cards(second).isEmpty())
        assertTrue(rows(second).none { it.id == failed.id })
        val otherRequest = model.requests.single { messages(it).last().optString("content") == OTHER }
        assertTrue(messages(otherRequest).none { it.optString("content") == failed.originalText })
        compose.onNodeWithTag("mera_interaction_event_${failed.id}").assertDoesNotExist()

        open(first)
        click("mera_interaction_event_${failed.id}")
        val details = awaitTag("mera_interaction_event_original", unmerged = true)
        details.assertIsDisplayed()
        compose.onNodeWithText(failed.originalText, useUnmergedTree = true).assertIsDisplayed()
        failEvent.set(false)
        click("mera_interaction_retry_${failed.id}")
        val sent = awaitEvent(game.id, InteractionDelivery.SENT)
        assertEquals(failed.id, sent.id)
        assertEquals(failed.originalText, sent.originalText)
        assertEquals(failedOutbound.size + 1, eventRequests(sent).size)
        assertEventMessage(first, sent)
        val reply = rows(first).single { it.id == sent.replyId() }
        assertEquals("assistant", reply.role)
        assertTrue(reply.partsJson.contains(EVENT_REPLY))
        assertEquals(balance + 3, wallet())
        compose.onNodeWithTag("mera_interaction_retry_${failed.id}").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.common_close)).performClick()
        awaitReply(EVENT_REPLY)

        send(DRINK)
        val drink = awaitCard("call_drink")
        assertEquals(Drink.ORANGE, drink.quote?.drink)
        awaitTag("mera_interaction_card_${drink.id}").assertIsDisplayed()
        assertEquals(balance + 3, wallet())
        send(CONTINUE)
        awaitReply(CONTINUED)
        assertEquals(InteractionStatus.PENDING, cards(first).single { it.id == drink.id }.status)
        assertEquals(balance + 3, wallet())
        assertTrue("Drink tool anchor must still be saved after the continuation", rows(first).any {
            it.id == drink.anchor.messageId && it.hasInteractionTool(drink.anchor.toolCallId)
        })
        clickDrinkApproval(drink)
        // CI reports source lines only. Keep each post-tap checkpoint on its own line.
        fun drinkCard() = cards(first).single { it.id == drink.id }
        compose.waitUntil("Drink approval leaves pending", 15_000) {
            drinkCard().status != InteractionStatus.PENDING
        }
        compose.waitUntil("Drink settlement ends", 15_000) {
            drinkCard().status != InteractionStatus.RUNNING
        }
        val settled = drinkCard()
        assertEquals("Drink settlement (${settled.failure})", InteractionStatus.COMPLETED, settled.status)
        val event = checkNotNull(settled.events.singleOrNull()) { "Drink settlement must create one event" }
        compose.waitUntil("Original drink event is saved to the transcript", 30_000) {
            model.checkHealthy()
            rows(first).any { it.id == event.id }
        }
        compose.waitUntil("Original drink event reaches the local model", 30_000) {
            model.checkHealthy()
            eventRequests(event).isNotEmpty()
        }
        compose.waitUntil("Drink event delivery reaches a terminal state", 90_000) {
            model.checkHealthy()
            val status = drinkCard().events.single().status
            status == InteractionDelivery.SENT || status == InteractionDelivery.FAILED
        }
        val served = drinkCard().events.single()
        assertEquals("Drink event delivery succeeds", InteractionDelivery.SENT, served.status)
        assertTrue("Drink event has a durable model reply", rows(first).any {
            it.id == served.replyId() && it.role == "assistant" && it.partsJson.contains(EVENT_REPLY)
        })
        assertEventMessage(first, served)
        assertEquals(1, eventRequests(served).size)
        assertEquals(balance + 3 - Drink.ORANGE.price, wallet())
        model.checkHealthy()
    }

    private fun installStarlight() {
        val plugins = PluginStores.get(context)
        check(plugins.list(account).none { it.manifest.id == STARLIGHT }) { "Use a fresh disposable emulator" }
        val archive = File(context.cacheDir, "share/plugin-qa/starlight-v1.meraplugin")
        check(archive.isFile) { "Stage the unmodified starlight-v1 package at ${archive.name} in cache/share/plugin-qa" }
        val candidate = archive.inputStream().use { plugins.inspect(it, account) }
        check(candidate.manifest.id == STARLIGHT && candidate.manifest.version == "1.0.0")
        plugins.install(candidate, candidate.manifest.permissions, account)
        installedPlugin = true
    }

    private fun setUpChats() {
        val entry = ModelEntry(
            repositoryId, LLMModel(InteractionModelFixture.MODEL_ID, "Local fixture", "OpenAI"),
            isCustom = true,
        )
        runBlocking { providers.awaitConfigLoaded() }
        providers.addInstance(ProviderInstance(repositoryId, "Local fixture", ProviderType.openAI,
            ProviderCredential.apiKey, customBaseURL = model.baseUrl))
        providerAdded = true
        providers.addEntry(entry)
        runBlocking {
            for (id in listOf(first, second)) {
                database.chatDao().insertSession(
                    ChatSessionEntity(id, title = id, modelId = entry.model.id,
                        createdAt = 0, updatedAt = 0, memoryEnabled = 0,
                        modelBinding = JSONObject().put("type", "entry").put("entryId", entry.id).toString()),
                )
            }
        }
        val repo = ChatRepository(database.chatDao())
        compose.setContent {
            session.value?.let { id ->
                key(id) {
                    MinisTheme {
                        ChatScreen(id, repo, providers, onBack = {}, nmHome = NmHomeChrome(false) {})
                    }
                }
            }
        }
    }

    private fun open(id: String) {
        compose.runOnUiThread { session.value = id }
        compose.waitUntil(15_000) {
            val owner = ChatViewModelStore.ownerFor(id)
            compose.onNode(hasSetTextAction()).isDisplayed() &&
                compose.runOnUiThread {
                    ViewModelProvider(owner)[ChatViewModel::class.java].nmSessionReady
                }
        }
    }

    private fun send(text: String) {
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNodeWithContentDescription("Send").performClick()
    }

    private fun awaitReply(text: String) {
        compose.waitUntil(15_000) {
            model.checkHealthy()
            compose.onNodeWithText(text).isDisplayed()
        }
    }

    private fun rows(id: String) = runBlocking { database.chatDao().loadMessages(id) }

    private fun cards(id: String): List<InteractionCard> = runBlocking {
        InteractionStore.get(context).observe(InteractionScope(account, id)).first()
    }

    private fun awaitCard(call: String): InteractionCard {
        compose.waitUntil(30_000) {
            model.checkHealthy()
            cards(first).any { it.anchor.toolCallId == call }
        }
        return cards(first).single { it.anchor.toolCallId == call }
    }

    private fun awaitEvent(card: String, status: InteractionDelivery): InteractionEvent {
        compose.waitUntil(90_000) {
            model.checkHealthy()
            cards(first).single { it.id == card }.events.singleOrNull()?.status == status
        }
        return cards(first).single { it.id == card }.events.single()
    }

    private fun wallet(): Int = checkNotNull(runBlocking { MeraCare.snapshot(context) }).coins

    private fun messages(request: JSONObject): List<JSONObject> {
        val messages = request.getJSONArray("messages")
        return List(messages.length()) { messages.getJSONObject(it) }
    }

    private fun eventRequests(event: InteractionEvent) = model.requests.filter { request ->
        messages(request).last().let {
            it.optString("role") == "user" && it.optString("content") == event.originalText
        }
    }

    private fun assertEventMessage(id: String, event: InteractionEvent) {
        val row = rows(id).single { it.id == event.id }
        assertEquals("user", row.role)
        val text = JSONArray(row.partsJson).getJSONObject(0).getString("value")
        assertEquals(event.originalText, text)
        assertTrue(messages(eventRequests(event).last()).count {
            it.optString("role") == "user" && it.optString("content") == event.originalText
        } == 1)
    }

    private fun awaitTag(tag: String, unmerged: Boolean = false): SemanticsNodeInteraction {
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag(tag), useUnmergedTree = unmerged).fetchSemanticsNodes().size == 1
        }
        return compose.onNodeWithTag(tag, useUnmergedTree = unmerged)
    }

    private fun click(tag: String) {
        val matcher = hasTestTag(tag) and hasClickAction() and isEnabled()
        compose.waitUntil(15_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
        val node = compose.onNode(matcher)
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    private fun clickDrinkApproval(drink: InteractionCard) {
        val tag = hasTestTag("mera_interaction_accept_${drink.id}")
        val list = compose.onNode(hasScrollToIndexAction())
        if (!compose.onNode(tag).isDisplayed()) list.performScrollToNode(tag)
        val matcher = tag and hasClickAction() and isEnabled()
        compose.waitUntil("Drink approval button is enabled", 15_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
        }
        val button = compose.onNode(matcher)
        val header = compose.onNodeWithTag("mera_chat_top_chrome", useUnmergedTree = true).assertIsDisplayed()
        val footer = compose.onNodeWithTag("mera_chat_bottom_chrome", useUnmergedTree = true).assertIsDisplayed()

        // The list extends behind the floating chrome. Measure the actual opening in root coordinates.
        fun unobstructedRows(): ClosedFloatingPointRange<Float> {
            val viewport = list.fetchSemanticsNode().boundsInRoot
            val top = maxOf(viewport.top, header.fetchSemanticsNode().boundsInRoot.bottom)
            val bottom = minOf(viewport.bottom, footer.fetchSemanticsNode().boundsInRoot.top)
            return (top + 1f)..(bottom - 1f)
        }

        fun Rect.fitsIn(rows: ClosedFloatingPointRange<Float>): Boolean =
            width > 0f && height > 0f && top in rows && bottom in rows

        val initialRows = unobstructedRows()
        assertFalse("Top and bottom chrome leave no unobstructed transcript", initialRows.isEmpty())
        val initialButton = button.fetchSemanticsNode().boundsInRoot
        if (!initialButton.fitsIn(initialRows)) {
            val targetCenter = (initialRows.start + initialRows.endInclusive) / 2f
            val delta = initialButton.center.y - targetCenter
            val reversed = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].reverseScrolling
            list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll ->
                scroll(0f, if (reversed) -delta else delta)
            }
        }
        compose.waitUntil("Drink approval button is between the visible top and bottom chrome", 15_000) {
            val bounds = compose.onAllNodes(matcher).fetchSemanticsNodes().singleOrNull()?.boundsInRoot
            bounds != null && bounds.fitsIn(unobstructedRows())
        }
        button.performClick()
    }

    private fun script(source: String): String? {
        var value: String? = null
        val done = CountDownLatch(1)
        compose.runOnUiThread {
            val view = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::findWebView)
            if (view == null) done.countDown()
            else view.evaluateJavascript(source) { value = it; done.countDown() }
        }
        assertTrue("Plugin WebView did not respond", done.await(3, TimeUnit.SECONDS))
        return value?.let { JSONTokener(it).nextValue().toString() }
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView && view.url?.let { it.startsWith("https://mera-") && ".invalid/" in it } == true) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findWebView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private companion object {
        const val STARLIGHT = "dev.mera.starlight"
        const val START = "Show me the games we can play."
        const val OTHER = "A message in the other chat."
        const val OTHER_REPLY = "Only the other chat."
        const val DRINK = "Offer me orange juice."
        const val CONTINUE = "Keep talking while I decide."
        const val CONTINUED = "The chat can keep going."
        const val EVENT_REPLY = "I received the interaction."
    }
}
