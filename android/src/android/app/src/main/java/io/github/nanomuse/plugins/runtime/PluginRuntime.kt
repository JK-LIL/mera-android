// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.runtime

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.nanomuse.interactions.InteractionGameOutcome
import io.github.nanomuse.interactions.InteractionGameResult
import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginException
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.api.PluginSession
import io.github.nanomuse.plugins.store.PluginGameSession
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class PluginRuntimeFailure {
    WEBVIEW_UNAVAILABLE, ENTRY_LOAD_FAILED, READY_TIMEOUT, RENDERER_GONE, SESSION_INVALID,
}

/** Owns one native launch. Back, loading UI, retry, and character feedback belong to the host. */
@Composable
internal fun PluginRuntime(
    session: PluginSession,
    mood: () -> String,
    onReady: () -> Unit,
    onFeedback: (PluginRuntimeFeedback) -> Unit,
    onFailure: (PluginRuntimeFailure) -> Unit,
    modifier: Modifier = Modifier,
    onGameResult: ((InteractionGameResult) -> Unit)? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentMood by rememberUpdatedState(mood)
    val currentReady by rememberUpdatedState(onReady)
    val currentFeedback by rememberUpdatedState(onFeedback)
    val currentFailure by rememberUpdatedState(onFailure)
    val currentGameResult by rememberUpdatedState(onGameResult)
    key(session) {
        val launch = remember {
            OfflinePluginLaunch(session, { currentMood() }, { currentReady() },
                { currentFeedback(it) }, { currentFailure(it) }, { currentGameResult?.invoke(it) })
        }
        DisposableEffect(lifecycle, launch) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> launch.setForeground(true)
                    Lifecycle.Event.ON_PAUSE -> launch.setForeground(false)
                    Lifecycle.Event.ON_DESTROY -> launch.dispose()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        AndroidView(
            factory = { context -> FrameLayout(context).also(launch::attach) },
            modifier = modifier,
            onRelease = { launch.dispose() },
            update = {},
        )
        DisposableEffect(launch) { onDispose { launch.dispose() } }
    }
}

private class OfflinePluginLaunch(
    private val session: PluginSession,
    private val mood: () -> String,
    private val onReady: () -> Unit,
    private val onFeedback: (PluginRuntimeFeedback) -> Unit,
    private val onFailure: (PluginRuntimeFailure) -> Unit,
    private val onGameResult: (InteractionGameResult) -> Unit,
) {
    private val gameSession = session as? PluginGameSession
    private val assets = PluginAssets(session.manifest.entry)
    private val handler = Handler(Looper.getMainLooper())
    // Keep final close/fail alive until the store finishes even after Compose disposal.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val storeOrder = Mutex()
    private var root: FrameLayout? = null
    private var web: WebView? = null
    private var script: ScriptHandler? = null
    private var bridgeAttached = false
    private var foreground = false
    private var foregroundSynced = false
    private var foregroundGeneration = 0L
    private var viewIsResumed = false
    private var loading = false
    private var entryStarted = false
    private var ready = false
    private var busy = false
    private var replyProxy: JavaScriptReplyProxy? = null
    private var disposed = false
    @Volatile private var terminal = false
    @Volatile private var assetLoading = false
    private var remainingReadyMs = 8_000L
    private var timeoutStartedAt: Long? = null
    private val timeout = Runnable { finish(PluginRuntimeFailure.READY_TIMEOUT) }

    fun attach(container: FrameLayout) {
        root = container
        // AndroidView factories run during composition. Do not deliver callbacks from them.
        handler.post { start() }
        gameSession?.let { game ->
            scope.launch {
                game.valid.first { !it }
                finish(PluginRuntimeFailure.SESSION_INVALID)
            }
        }
    }

    fun setForeground(active: Boolean) {
        if (terminal || foreground == active) return
        foreground = active
        foregroundSynced = false
        val generation = ++foregroundGeneration
        if (!active) {
            pauseDeadline()
            notifyPage(false)
            if (viewIsResumed) web?.onPause()
            viewIsResumed = false
        }
        scope.launch {
            try {
                storeOrder.withLock {
                    if (terminal || generation != foregroundGeneration) return@withLock
                    withContext(Dispatchers.IO) { session.setForeground(active) }
                    if (terminal || generation != foregroundGeneration) return@withLock
                    foregroundSynced = active
                    if (active) {
                        if (web == null) start()
                        else if (!viewIsResumed) {
                            web?.onResume()
                            viewIsResumed = true
                            startDeadline()
                            notifyPage(true)
                        }
                    }
                }
            } catch (_: PluginException) {
                finish(PluginRuntimeFailure.SESSION_INVALID)
            }
        }
    }

    private fun start() {
        val container = root ?: return
        if (terminal || !foregroundSynced || loading) return
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
                !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            ) {
                finish(PluginRuntimeFailure.WEBVIEW_UNAVAILABLE)
                return
            }
            if (assets.resolve(assets.entryUrl, "GET", true) == null) {
                finish(PluginRuntimeFailure.ENTRY_LOAD_FAILED)
                return
            }
            val view = WebView(container.context)
            web = view
            configure(view)
            container.addView(view, FrameLayout.LayoutParams(-1, -1))
            loading = true
            assetLoading = true
            viewIsResumed = true
            startDeadline()
            view.loadUrl(assets.entryUrl)
        } catch (_: RuntimeException) {
            finish(PluginRuntimeFailure.WEBVIEW_UNAVAILABLE)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun configure(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            databaseEnabled = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            safeBrowsingEnabled = false // Synthetic origin; never query remote reputation services.
        }
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.importantForAutofill = WebView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.setDownloadListener { _, _, _, _, _ -> } // No browser, intents, or file exports.
        view.setOnLongClickListener { true }
        view.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean =
                cancelDialog(result)

            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean =
                cancelDialog(result)

            override fun onJsPrompt(view: WebView, url: String, message: String, value: String?, result: JsPromptResult): Boolean =
                cancelDialog(result)

            override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.confirm()
                return true
            }

            private fun cancelDialog(result: JsResult): Boolean {
                result.cancel()
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, false, false)
            }
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                callback.onReceiveValue(null)
                return true
            }
        }
        view.webViewClient = OfflineClient()
        script = WebViewCompat.addDocumentStartJavaScript(view, disableNonResourceServices, setOf(assets.origin))
        WebViewCompat.addWebMessageListener(view, PluginBridgeProtocol.objectName, setOf(assets.origin)) {
                source, message, origin, mainFrame, reply ->
            if (!terminal && source === web && entryStarted && mainFrame && assets.isBridgeOrigin(origin.toString())) {
                if (message.type == WebMessageCompat.TYPE_STRING && message.ports.isNullOrEmpty()) {
                    receive(message.data, reply)
                } else {
                    send(reply, PluginBridgeProtocol.error(null, "INVALID_REQUEST"))
                }
            }
        }
        bridgeAttached = true
    }

    private inner class OfflineClient : WebViewClient() {
        // The only document load is the initial native loadUrl (which does not invoke this hook).
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            if (!assetLoading) return blockedResponse()
            val asset = assets.resolve(request.url.toString(), request.method, request.isForMainFrame)
                ?: return blockedResponse()
            return try {
                val stream = session.openAsset(asset.path)
                WebResourceResponse(asset.mime, asset.encoding, 200, "OK", offlineHeaders, stream)
            } catch (_: PluginException) {
                missingResponse()
            } catch (_: IOException) {
                missingResponse()
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (terminal) return
            if (url != assets.entryUrl || entryStarted) finish(PluginRuntimeFailure.ENTRY_LOAD_FAILED)
            else entryStarted = true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) finish(PluginRuntimeFailure.ENTRY_LOAD_FAILED)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
            if (request.isForMainFrame) finish(PluginRuntimeFailure.ENTRY_LOAD_FAILED)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            finish(PluginRuntimeFailure.RENDERER_GONE, rendererGone = true)
            return true
        }
    }

    private fun receive(payload: String?, reply: JavaScriptReplyProxy) {
        if (!foregroundSynced || !viewIsResumed || busy) {
            val code = if (!foregroundSynced || !viewIsResumed) "BACKGROUNDED" else "BUSY"
            send(reply, PluginBridgeProtocol.error(PluginBridgeProtocol.idOf(payload), code))
            return
        }
        when (val request = PluginBridgeProtocol.decode(payload)) {
            is BridgeRequest.Rejected -> send(reply, PluginBridgeProtocol.error(request.id, request.code))
            is BridgeRequest.Accepted -> {
                if (!ready && request.call != BridgeCall.Ready) {
                    send(reply, PluginBridgeProtocol.error(request.id, "NOT_READY"))
                    return
                }
                busy = true
                scope.launch { dispatch(request, reply) }
            }
        }
    }

    private suspend fun dispatch(request: BridgeRequest.Accepted, reply: JavaScriptReplyProxy) {
        try {
            val generation = foregroundGeneration
            val result = storeOrder.withLock {
                if (terminal || !foregroundSynced || generation != foregroundGeneration) return@withLock null
                withContext(Dispatchers.IO) { execute(request.call) }
            }
            if (terminal) return
            val sameForeground = foregroundSynced && generation == foregroundGeneration
            val call = request.call
            val gameResult = result?.game
            if (gameResult != null && (!sameForeground || gameSession?.valid?.value != true)) {
                finish(PluginRuntimeFailure.SESSION_INVALID)
                return
            }
            if (result == null || (!sameForeground && (call == BridgeCall.GetSave || call == BridgeCall.ReadMood))) {
                send(reply, PluginBridgeProtocol.error(request.id, "BACKGROUNDED"))
                return
            }
            val value = when (call) {
                BridgeCall.Ready -> {
                    didBecomeReady(reply)
                    // A ready request may have committed just before ON_PAUSE.
                    if (!foregroundSynced) notifyPage(false)
                    if (gameSession?.activityChat == true) "chat" else null
                }
                BridgeCall.GetSave -> result.value
                BridgeCall.ReadMood -> if (mood() == "happy") "happy" else "normal"
                is BridgeCall.Report -> {
                    if (gameResult == null) onFeedback(call.feedback)
                    null
                }
                else -> null
            }
            send(reply, PluginBridgeProtocol.success(request.id, value))
            if (gameResult != null) {
                try {
                    onGameResult(gameResult)
                } finally {
                    finish()
                }
            }
        } catch (error: PluginException) {
            if (!terminal) {
                send(reply, PluginBridgeProtocol.error(request.id, error.code.name))
                if (error.code == PluginError.STALE_SESSION || error.code == PluginError.DISABLED) {
                    finish(PluginRuntimeFailure.SESSION_INVALID)
                }
            }
        } finally {
            busy = false
        }
    }

    private data class StoreResult(val value: String? = null, val game: InteractionGameResult? = null)

    private fun execute(call: BridgeCall): StoreResult = when (call) {
        BridgeCall.Ready -> { session.ready(); StoreResult() }
        BridgeCall.GetSave -> StoreResult(session.readSave())
        is BridgeCall.SetSave -> { session.writeSave(call.value); StoreResult() }
        BridgeCall.RemoveSave -> { session.removeSave(); StoreResult() }
        BridgeCall.ReadMood -> { session.requirePermission(PluginPermission.CHARACTER_MOOD_READ); StoreResult() }
        is BridgeCall.Report -> {
            if (gameSession != null) {
                val outcome = when (call.feedback) {
                    PluginRuntimeFeedback.COMPLETED -> InteractionGameOutcome.COMPLETED
                    PluginRuntimeFeedback.ABANDONED -> InteractionGameOutcome.ABANDONED
                }
                StoreResult(game = gameSession.report(outcome, call.starsLit, call.focusSeconds, call.score))
            } else {
                if (call.starsLit != null || call.focusSeconds != null || call.score != null) throw PluginException(PluginError.INVALID_REPORT)
                session.acceptInteraction()
                session.requirePermission(PluginPermission.INTERACTION_REPORT)
                StoreResult()
            }
        }
    }

    private fun didBecomeReady(reply: JavaScriptReplyProxy) {
        replyProxy = reply
        if (ready) return
        ready = true
        pauseDeadline()
        onReady()
    }

    private fun notifyPage(active: Boolean) {
        replyProxy?.let { send(it, PluginBridgeProtocol.foregroundEvent(active)) }
    }

    private fun send(reply: JavaScriptReplyProxy, payload: String) {
        // The proxy belongs to the original document; a dead renderer cannot receive a response.
        if (!terminal) runCatching { reply.postMessage(payload) }
    }

    private fun startDeadline() {
        if (!loading || ready || terminal || timeoutStartedAt != null) return
        timeoutStartedAt = SystemClock.uptimeMillis()
        handler.postDelayed(timeout, remainingReadyMs)
    }

    private fun pauseDeadline() {
        timeoutStartedAt?.let { remainingReadyMs = (remainingReadyMs - (SystemClock.uptimeMillis() - it)).coerceAtLeast(0) }
        timeoutStartedAt = null
        handler.removeCallbacks(timeout)
    }

    fun dispose() {
        disposed = true
        finish()
    }

    private fun finish(failure: PluginRuntimeFailure? = null, rendererGone: Boolean = false) {
        if (terminal) return
        terminal = true
        assetLoading = false
        pauseDeadline()
        replyProxy = null
        val view = web
        web = null
        root = null
        if (view != null) {
            if (!rendererGone) {
                if (bridgeAttached) runCatching { WebViewCompat.removeWebMessageListener(view, PluginBridgeProtocol.objectName) }
                runCatching { script?.remove() }
                runCatching { view.stopLoading() }
            }
            (view.parent as? ViewGroup)?.removeView(view)
            runCatching { view.destroy() }
        }
        script = null
        val rollback = failure == PluginRuntimeFailure.ENTRY_LOAD_FAILED ||
            failure == PluginRuntimeFailure.READY_TIMEOUT || failure == PluginRuntimeFailure.RENDERER_GONE
        scope.launch {
            try {
                val settled = storeOrder.withLock {
                    withContext(Dispatchers.IO) {
                        try {
                            if (rollback) session.fail() else session.close()
                            true
                        } catch (_: PluginException) {
                            runCatching { session.close() }
                            false
                        }
                    }
                }
                if (!disposed && failure != null) {
                    onFailure(if (settled) failure else PluginRuntimeFailure.SESSION_INVALID)
                }
            } finally {
                scope.cancel()
            }
        }
    }
}

private fun blockedResponse() = emptyResponse(403, "Forbidden")
private fun missingResponse() = emptyResponse(404, "Not Found")
private fun emptyResponse(status: Int, reason: String) = WebResourceResponse(
    "text/plain", "UTF-8", status, reason, offlineHeaders, ByteArrayInputStream(ByteArray(0)),
)

// CSP covers resource fetches; these browser services do not belong to that resource pipeline.
private val disableNonResourceServices = """
    (() => {
      const deny = (obj, key) => Object.defineProperty(obj, key, {
        value: undefined, writable: false, configurable: false
      });
      for (const key of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel',
        'WebTransport', 'Worker', 'SharedWorker', 'indexedDB', 'caches']) deny(window, key);
      for (const key of ['sendBeacon', 'serviceWorker', 'storage', 'mediaDevices', 'geolocation',
        'clipboard', 'share', 'canShare']) deny(Navigator.prototype, key);
      Object.defineProperty(Document.prototype, 'cookie', {
        get: () => '', set: () => {}, configurable: false
      });
    })();
""".trimIndent()
