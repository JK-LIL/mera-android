// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.openminis.app.MainActivity
import com.openminis.app.R
import io.github.nanomuse.care.MeraCare
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run on a clean offline emulator with the fixture files supplied separately from both APKs. */
@RunWith(AndroidJUnit4::class)
class PluginFixedHostInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var host: MainActivity

    @Test fun sameHostImportsUpdatesRecoversAndSeparatesTwoActivities() {
        host = compose.activity
        compose.runOnUiThread {
            val provider = checkNotNull(WebViewCompat.getCurrentWebViewPackage(context)) { "No WebView provider" }
            Log.i("MeraPluginQA", "WebView ${provider.packageName} ${provider.versionName}")
            for (feature in listOf(WebViewFeature.WEB_MESSAGE_LISTENER, WebViewFeature.DOCUMENT_START_SCRIPT)) {
                assertTrue("${provider.packageName} ${provider.versionName} lacks $feature", WebViewFeature.isFeatureSupported(feature))
            }
        }

        Log.i("MeraPluginQA", "WebView supports WEB_MESSAGE_LISTENER and DOCUMENT_START_SCRIPT")
        val careBefore = checkNotNull(runBlocking { MeraCare.snapshot(context) })
        openManagementFromWelcome()
        import("starlight-v1", STARLIGHT, "1.0.0", requested = STAR_PERMISSIONS, grant = emptySet())
        openActivities()
        open(STARLIGHT)
        pageState("error")
        assertTrue(js("document.querySelector('#status').textContent").contains("PERMISSION_DENIED"))
        leaveRuntime(expectFeedback = false)
        milestone("Welcome route, real package import and permission denial verified")

        manageActivities()
        click("plugin_permissions_$STARLIGHT")
        permissions(STAR_PERMISSIONS, GAME_PERMISSIONS)
        click("plugin_permissions_save")
        waitForAction("plugin_permissions_$STARLIGHT")
        backFromManagement()
        open(STARLIGHT)
        pageState("ready", rounds = 0)
        assertEquals("1", js("document.body.dataset.edition"))
        val firstOrigin = js("location.origin")
        assertTrue(firstOrigin.startsWith("https://") && firstOrigin.endsWith(".invalid"))
        finishStars(rounds = 1)
        leaveRuntime(expectFeedback = true)
        open(STARLIGHT)
        pageState("ready", rounds = 1)
        assertFalse("Each launch must have a fresh origin", firstOrigin == js("location.origin"))
        leaveRuntime(expectFeedback = false)
        milestone("Starlight v1 saved, emitted native feedback and reopened with retained progress")

        manageActivities()
        import("starlight-v2", STARLIGHT, "1.1.0", requested = STAR_PERMISSIONS, grant = GAME_PERMISSIONS)
        import("focus", FOCUS, "1.0.0", requested = GAME_PERMISSIONS, grant = GAME_PERMISSIONS)
        backFromManagement()
        awaitTag(activityTag(STARLIGHT)).assertIsDisplayed()
        awaitTag(activityTag(FOCUS)).assertIsDisplayed()
        open(STARLIGHT)
        pageState("ready", rounds = 1)
        assertEquals("2", js("document.body.dataset.edition"))
        finishStars(rounds = 2, constellations = true)
        leaveRuntime(expectFeedback = true)

        open(FOCUS)
        pageState("ready", rounds = 0)
        clickInPage("start")
        pageState("running")
        val secondsBefore = js("document.querySelector('#seconds').textContent").toInt()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        try {
            SystemClock.sleep(3_500) // A stopped activity must not consume these timer seconds.
        } finally {
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        }
        pageState("running")
        val secondsAfter = js("document.querySelector('#seconds').textContent").toInt()
        assertTrue("Focus charged background time: $secondsBefore -> $secondsAfter", secondsAfter >= secondsBefore - 2)
        pageState("finishable", timeout = 20_000)
        clickInPage("finish")
        pageState("complete", rounds = 1)
        leaveRuntime(expectFeedback = true)
        open(FOCUS)
        pageState("ready", rounds = 1)
        leaveRuntime(expectFeedback = false)
        milestone("Starlight update retained its save; Focus paused and persisted independently")

        manageActivities()
        pick("starlight-incompatible")
        waitForText(context.getString(R.string.nm_plugin_error_code, "UNSUPPORTED_API"))
        compose.onNodeWithTag("plugin_import_confirm").assertDoesNotExist()
        waitForText(versionText(STARLIGHT, "1.1.0"))
        import("starlight-no-ready", STARLIGHT, "1.2.0", requested = STAR_PERMISSIONS, grant = GAME_PERMISSIONS)
        backFromManagement()
        open(STARLIGHT)
        awaitTag("plugin_runtime_error", timeout = 20_000).assertIsDisplayed()
        waitForText(context.getString(R.string.nm_plugin_error_code, "READY_TIMEOUT"))
        compose.waitUntil(5_000) { activityWebView() == null }
        leaveRuntime(expectFeedback = false)
        open(STARLIGHT)
        pageState("ready", rounds = 2)
        assertEquals("2", js("document.body.dataset.edition"))
        leaveRuntime(expectFeedback = false)

        manageActivities()
        click("plugin_enable_$STARLIGHT")
        waitForManagedAction(STARLIGHT, R.string.nm_plugin_enable)
        uninstall(FOCUS, deleteSave = true)
        backFromManagement()
        waitForText(context.getString(R.string.nm_plugin_no_activities))
        compose.onNodeWithTag(activityTag(STARLIGHT)).assertDoesNotExist()
        compose.onNodeWithTag(activityTag(FOCUS)).assertDoesNotExist()

        manageActivities()
        click("plugin_enable_$STARLIGHT")
        waitForManagedAction(STARLIGHT, R.string.nm_plugin_disable)
        import("focus", FOCUS, "1.0.0", requested = GAME_PERMISSIONS, grant = GAME_PERMISSIONS)
        backFromManagement()
        open(FOCUS)
        pageState("ready", rounds = 0)
        leaveRuntime(expectFeedback = false)
        open(STARLIGHT)
        pageState("ready", rounds = 2)
        leaveRuntime(expectFeedback = false)

        back()
        awaitRoute("plugin_management", previous = "plugin_activities")
        back()
        awaitRoute("plugin_management_open", previous = "plugin_management")
        back()
        awaitWelcome()
        val careAfter = checkNotNull(runBlocking { MeraCare.snapshot(context) })
        assertEquals(careBefore.coins, careAfter.coins)
        assertEquals(careBefore.stock, careAfter.stock)
        assertEquals(careBefore.lastRewardDay, careAfter.lastRewardDay)
        milestone("Returned to Welcome with original care data")
    }

    private fun awaitWelcome(): SemanticsNodeInteraction {
        val settings = hasContentDescription(context.getString(R.string.nm_setup_settings)) and hasClickAction()
        val title = hasText(context.getString(R.string.nm_welcome_tagline))
        compose.waitUntil(15_000) {
            compose.onNode(settings).isDisplayed() && compose.onNode(title).isDisplayed()
        }
        compose.waitForIdle()
        return compose.onNode(settings)
    }

    private fun openManagementFromWelcome() {
        awaitWelcome().performClick()
        click("plugin_management_open")
        awaitRoute("plugin_management", previous = "plugin_management_open")
    }

    private fun openActivities() {
        click("plugin_management_activities")
        awaitRoute("plugin_activities", previous = "plugin_management")
    }

    private fun manageActivities() {
        click("plugin_activities_manage")
        awaitRoute("plugin_management", previous = "plugin_activities")
    }

    private fun backFromManagement() = openActivities()

    private fun open(id: String) {
        click(activityTag(id))
        awaitRoute("plugin_runtime", previous = "plugin_activities")
    }

    private fun leaveRuntime(expectFeedback: Boolean) {
        click("plugin_runtime_back")
        awaitRoute("plugin_activities", previous = "plugin_runtime")
        compose.waitUntil(5_000) { activityWebView() == null }
        if (expectFeedback) {
            awaitTag("plugin_feedback").assertIsDisplayed()
            waitForText(context.getString(R.string.nm_plugin_feedback_completed))
            val close = hasAnyAncestor(hasTestTag("plugin_feedback")) and
                hasText(context.getString(R.string.common_close)) and hasClickAction()
            compose.onNode(close).performClick()
            compose.onNodeWithTag("plugin_feedback").assertDoesNotExist()
        } else {
            compose.onNodeWithTag("plugin_feedback").assertDoesNotExist()
        }
    }

    private fun finishStars(rounds: Int, constellations: Boolean = false) {
        for (star in 1..3) clickInPage("star-$star")
        pageState("finishable")
        if (constellations) {
            for (line in 1..2) assertEquals("true", js("document.querySelector('#line-$line').dataset.lit"))
        }
        clickInPage("finish")
        pageState("complete", rounds)
    }

    private fun import(file: String, id: String, version: String, requested: Set<String>, grant: Set<String>) {
        pick(file)
        awaitTag("plugin_import_confirm")
        permissions(requested, grant)
        click("plugin_import_confirm")
        waitForText(versionText(id, version))
        waitForAction("plugin_import")
    }

    private fun pick(file: String) {
        val archive = File(context.cacheDir, "share/plugin-qa/$file.meraplugin")
        assertTrue("Missing separately staged package: ${archive.name}", archive.isFile && archive.length() > 0)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", archive)
        val reply = ActivityResult(Activity.RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        val filter = IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("*/*")
        }
        val picker = instrumentation.addMonitor(filter, reply, true)
        try {
            click("plugin_import")
            compose.waitUntil(5_000) { picker.hits == 1 }
        } finally {
            instrumentation.removeMonitor(picker)
        }
    }

    private fun permissions(requested: Set<String>, grant: Set<String>) {
        for (permission in requested) {
            val node = awaitTag("plugin_permission_$permission").assertIsOff()
            if (permission in grant) {
                if (!node.isDisplayed()) node.performScrollTo()
                node.performClick().assertIsOn()
            }
        }
    }

    private fun uninstall(id: String, deleteSave: Boolean) {
        click("plugin_uninstall_$id")
        click(if (deleteSave) "plugin_uninstall_delete" else "plugin_uninstall_keep")
        click("plugin_uninstall_confirm")
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("plugin_installed_$id")).fetchSemanticsNodes().isEmpty() }
    }

    private fun clickInPage(id: String) {
        assertEquals("true", js("""(() => {
            const element = document.getElementById(${JSONObject.quote(id)});
            if (!element || element.disabled) return false;
            element.click();
            return true;
        })()"""))
    }

    private fun pageState(state: String, rounds: Int? = null, timeout: Long = 10_000) {
        var last = ""
        try {
            compose.waitUntil(timeout) {
                last = js("document.querySelector('#status')?.dataset.state", requireView = false)
                last == state
            }
        } catch (failure: AssertionError) {
            throw AssertionError("Expected page state $state, last observed $last", failure)
        }
        if (rounds != null) assertEquals(rounds.toString(), js("document.querySelector('#rounds').textContent"))
    }

    private fun js(script: String, requireView: Boolean = true): String {
        var result: String? = null
        val complete = CountDownLatch(1)
        compose.runOnUiThread {
            val webView = activityWebViewOnMain()
            if (webView == null) {
                check(!requireView) { "Plugin WebView is not present" }
                complete.countDown()
            } else {
                webView.evaluateJavascript(script) { value -> result = value; complete.countDown() }
            }
        }
        assertTrue("WebView did not return JavaScript result", complete.await(3, TimeUnit.SECONDS))
        return result?.let { JSONTokener(it).nextValue().toString() }.orEmpty()
    }

    private fun activityWebView(): WebView? = compose.runOnUiThread { activityWebViewOnMain() }

    private fun activityWebViewOnMain(): WebView? {
        fun seek(view: View): WebView? {
            if (view is WebView && view.url?.let { it.startsWith("https://mera-") && ".invalid/" in it } == true) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) seek(view.getChildAt(index))?.let { return it }
            return null
        }
        return seek(host.window.decorView)
    }

    private fun back() = compose.runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }

    private fun awaitRoute(tag: String, previous: String) {
        awaitTag(tag)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag(previous)).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
    }

    private fun milestone(message: String) {
        Log.i("MeraPluginQA", message)
    }

    private fun awaitTag(tag: String, timeout: Long = 10_000): SemanticsNodeInteraction {
        compose.waitUntil(timeout) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size == 1 }
        return compose.onNodeWithTag(tag)
    }

    private fun waitForAction(tag: String): SemanticsNodeInteraction {
        val target = hasTestTag(tag)
        val matcher = (target or hasAnyAncestor(target)) and hasClickAction() and isEnabled()
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
        return compose.onNode(matcher)
    }

    private fun click(tag: String) {
        val node = waitForAction(tag)
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForManagedAction(id: String, label: Int) {
        val tag = hasTestTag("plugin_enable_$id")
        val target = (tag or hasAnyAncestor(tag)) and hasText(context.getString(label)) and hasClickAction()
        compose.waitUntil(10_000) { compose.onAllNodes(target).fetchSemanticsNodes().size == 1 }
    }

    private fun versionText(id: String, version: String) = context.getString(R.string.nm_plugin_version, version, id)
    private fun activityTag(id: String) = "plugin_activity_$id"

    private companion object {
        const val STARLIGHT = "dev.mera.starlight"
        const val FOCUS = "dev.mera.focus"
        val GAME_PERMISSIONS = setOf("storage.private", "interaction.report")
        val STAR_PERMISSIONS = GAME_PERMISSIONS + "character.mood.read"
    }
}
