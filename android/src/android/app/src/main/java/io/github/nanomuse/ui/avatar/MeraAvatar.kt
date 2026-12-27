package io.github.nanomuse.ui.avatar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import java.io.ByteArrayInputStream

internal const val MERA_AVATAR_URL = "file:///android_asset/mera/mera.html?embed=avatar&renderer=svg"
internal const val MERA_ASSET_PREFIX = "file:///android_asset/mera/"
internal const val MERA_READY_POLL_MS = 60L
internal const val MERA_READY_SLOW_POLL_MS = 400L
internal const val MERA_READY_TIMEOUT_MS = 12_000L
internal const val MERA_READY_QUERY = "window.__meraAndroidFramesReady === true"

// The page's boot() awaits its embedded parts, then renders once. onPageFinished can fire
// before that promise resolves, so wait for three animation frames after the first full render
// (and re-run fitCamera if the WebView's viewport changed) before revealing the WebView.
internal const val MERA_READY_WATCH_SCRIPT = """
(function () {
  if (window.__meraAvatarReadyWatch) return;
  window.__meraAvatarReadyWatch = true;
  var lastWidth = -1;
  var lastHeight = -1;
  var good = 0;
  function check() {
    var width = window.innerWidth;
    var height = window.innerHeight;
    if (width !== lastWidth || height !== lastHeight) {
      lastWidth = width;
      lastHeight = height;
      window.dispatchEvent(new Event('resize'));
      good = 0;
    }
    var stage = document.getElementById('stage');
    var loading = document.getElementById('assetLoading');
    var camera = stage && stage.querySelector('[data-mera-camera]');
    var ready = document.documentElement.dataset.meraAvatarReady === 'true' || !!(stage && loading && loading.hidden && camera &&
      camera.getAttribute('transform') && stage.getAttribute('viewBox') &&
      stage.querySelectorAll('[data-part]').length >= 15);
    if (ready) good++; else good = 0;
    if (good >= 3) {
      window.__meraAndroidFramesReady = true;
      return;
    }
    requestAnimationFrame(check);
  }
  requestAnimationFrame(check);
})()
"""

// Installed only in the dedicated, non-interactive avatar WebView, after its first frame.
// Keep the Lab bundle unchanged. Hold the next callback without scheduling a VSYNC; a callback
// already queued before a pause may finish normally. The page retains its rendered SVG and
// clock, and its existing frame loop caps dt when the callback runs again.
internal const val MERA_FRAME_GATE_SCRIPT = """
(function () {
  if (window.__meraSetFramePaused) return;
  var request = window.requestAnimationFrame.bind(window);
  var cancel = window.cancelAnimationFrame.bind(window);
  var paused = false;
  var nextId = -1;
  var parked = new Map();
  window.requestAnimationFrame = function (callback) {
    if (!paused) return request(callback);
    var id = nextId--;
    parked.set(id, callback);
    return id;
  };
  window.cancelAnimationFrame = function (id) {
    if (id >= 0) cancel(id);
    else parked.delete(id);
  };
  var settleFrame = 0;
  var wakeFrame = 0;
  function resume(now) {
    wakeFrame = 0;
    if (paused) return;
    var callbacks = Array.from(parked.entries());
    callbacks.forEach(function (entry) {
      if (parked.delete(entry[0])) entry[1](now);
    });
  }
  window.__meraSetFramePaused = function (value, settle) {
    if (settleFrame) cancel(settleFrame);
    settleFrame = 0;
    paused = value && !settle;
    if (!paused && !wakeFrame && parked.size) wakeFrame = request(resume);
    if (value && settle) {
      // The avatar throttles at 30 Hz. Allow a full render interval after its first callback
      // so the newly requested idle face is drawn before parking, even after a slow frame.
      settleFrame = request(function (first) {
        function finish(now) {
          if (now - first < 1000 / 30) {
            settleFrame = request(finish);
          } else {
            settleFrame = 0;
            paused = true;
          }
        }
        settleFrame = request(finish);
      });
    }
  };
})()
"""

// The single-file page carries its modules as data: URLs; blob: is local as well.
internal fun isLocalAssetUrl(url: String): Boolean =
    url.startsWith(MERA_ASSET_PREFIX) || url.startsWith("data:") || url.startsWith("blob:")

/** Mera's offline page is a single embedded document; only its own asset tree may load. */
internal class MeraWebViewHolder {
    var view: WebView? = null
    var observer: LifecycleEventObserver? = null
    var readinessCheck: Runnable? = null
    var pageFinished = false
    var paused = false
    var ready by mutableStateOf(false)
    var requested = MeraAvatarVisualState.IDLE
    var applied: MeraAvatarVisualState? = null
    var visible = true
    var deferIdleMotion = false
    var appliedVisibility = false
    var appliedFramePause: Boolean? = null
    private val pauseDebounce = MeraIdlePauseDebounce()
    private var pendingPauseRunnable: Runnable? = null

    private fun cancelPendingPause(view: WebView) {
        pauseDebounce.cancelPending()
        pendingPauseRunnable?.let { view.removeCallbacks(it) }
        pendingPauseRunnable = null
    }

    fun cancelPendingPause() {
        view?.let { cancelPendingPause(it) } ?: pauseDebounce.cancelPending()
        pendingPauseRunnable = null
    }

    fun syncState() {
        val webView = view ?: return
        if (!pageFinished || !ready) return
        val showing = visible && !paused
        val stateChanged = showing && requested != applied
        val firstGate = appliedFramePause == null
        val wantPause = !showing || (deferIdleMotion && requested == MeraAvatarVisualState.IDLE)
        // Immediate on init, state change, visibility change or explicit sync; debounced only
        // for a pure idle-defer transition on an already-synced visible view.
        val decision = pauseDebounce.request(
            appliedPause = appliedFramePause,
            wantPause = wantPause,
            showing = showing,
            immediate = firstGate || stateChanged || showing != appliedVisibility,
        )
        val shouldSendPause = decision is MeraIdlePauseDebounce.Action.Send
        // None can mean either "keep the armed timer" or "nothing left to schedule".
        if (decision !is MeraIdlePauseDebounce.Action.Schedule && !pauseDebounce.hasPending) {
            cancelPendingPause(webView)
        }
        if (decision is MeraIdlePauseDebounce.Action.Schedule) {
            val token = decision.token
            val runnable = Runnable {
                pendingPauseRunnable = null
                if (holderDeadOrHidden()) return@Runnable
                if (!ready || !pageFinished || !visible || paused || !deferIdleMotion ||
                    requested != MeraAvatarVisualState.IDLE
                ) {
                    pauseDebounce.cancelPending()
                    return@Runnable
                }
                val fired = pauseDebounce.onTimer(token) ?: return@Runnable
                webView.evaluateJavascript(
                    "window.__meraSetFramePaused && window.__meraSetFramePaused(${fired.targetPause}, false);",
                    null,
                )
                appliedFramePause = fired.targetPause
            }
            pendingPauseRunnable = runnable
            webView.postDelayed(runnable, decision.delayMillis)
        }
        if (!stateChanged && !firstGate && showing == appliedVisibility && !shouldSendPause) return
        val script = buildString {
            if (firstGate) {
                appendLine("$MERA_FRAME_GATE_SCRIPT;")
                // The first gate script also replaces the page's typing paws, before the avatar
                // is revealed. A runtime error is contained so it cannot block the gate or the
                // state; a missing asset (null or blank) leaves the original paws.
                val forepaws = peekMeraForepawsScript().script
                if (!forepaws.isNullOrBlank()) {
                    appendLine("try {")
                    appendLine(meraForepawsInjection(forepaws))
                    appendLine("} catch (error) { }")
                }
            }
            if (stateChanged) {
                appendLine("typeof window.meraAvatarSetState === 'function' && window.meraAvatarSetState('${requested.jsName}');")
            }
            if (shouldSendPause) {
                val targetPause = (decision as MeraIdlePauseDebounce.Action.Send).targetPause
                val settle = targetPause && showing && (stateChanged || !appliedVisibility)
                append("window.__meraSetFramePaused($targetPause, $settle);")
            }
        }
        webView.evaluateJavascript(script, null)
        if (stateChanged) applied = requested
        appliedVisibility = showing
        if (shouldSendPause) appliedFramePause = (decision as MeraIdlePauseDebounce.Action.Send).targetPause
    }

    private fun holderDeadOrHidden(): Boolean = view == null || disposed

    var disposed = false
        private set

    fun markDisposed() {
        disposed = true
        cancelPendingPause()
    }

    fun resetPageState() {
        cancelPendingPause()
        pageFinished = false
        ready = false
        applied = null
        appliedVisibility = false
        appliedFramePause = null
    }
}

internal fun blockedResponse() = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

/** Shared WebView policy for the round avatar and the rectangular care scene. */
@SuppressLint("SetJavaScriptEnabled")
internal fun applyMeraAvatarWebViewSettings(view: WebView) {
    view.apply {
        setBackgroundColor(Color.TRANSPARENT)
        alpha = 0f
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isNestedScrollingEnabled = false
        isLongClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnLongClickListener { true }
        setOnTouchListener { _, _ -> true }

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = true
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            setBlockNetworkLoads(true)
            setBlockNetworkImage(true)
            cacheMode = WebSettings.LOAD_NO_CACHE
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            setGeolocationEnabled(false)
            textZoom = 100
            loadsImagesAutomatically = true
        }
    }
}

/** Navigation stays blocked; only Mera's own asset tree and local data/blob URLs may load. */
internal fun meraAvatarWebViewClient(
    onAvatarPageStarted: (WebView, String) -> Unit,
    onAvatarPageFinished: (WebView, String) -> Unit,
    onAvatarRendererGone: (WebView) -> Unit,
): WebViewClient = object : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val url = request?.url?.toString()
        return if (url != null && isLocalAssetUrl(url)) null else blockedResponse()
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
        if (view != null && url != null && url.startsWith(MERA_ASSET_PREFIX)) {
            onAvatarPageStarted(view, url)
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        if (view != null && url != null && url.startsWith(MERA_ASSET_PREFIX)) {
            onAvatarPageFinished(view, url)
        }
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        if (view != null) onAvatarRendererGone(view)
        return true
    }
}

/** The page never gets camera/microphone permission or a download prompt. */
internal fun applyMeraAvatarWebChromePolicy(view: WebView) {
    view.webChromeClient = object : WebChromeClient() {
        override fun onPermissionRequest(request: PermissionRequest?) {
            request?.deny()
        }
    }
    view.setDownloadListener(DownloadListener { _, _, _, _, _ -> })
}

private fun waitForMeraReady(view: WebView, holder: MeraWebViewHolder) {
    holder.readinessCheck?.let { view.removeCallbacks(it) }
    view.evaluateJavascript(MERA_READY_WATCH_SCRIPT, null)
    val started = SystemClock.uptimeMillis()
    val first = Runnable { checkMeraReady(view, holder, started) }
    holder.readinessCheck = first
    view.postDelayed(first, MERA_READY_POLL_MS)
}

private fun checkMeraReady(view: WebView, holder: MeraWebViewHolder, started: Long) {
    if (holder.view !== view || holder.paused) {
        holder.readinessCheck = null
        return
    }
    view.evaluateJavascript(MERA_READY_QUERY) { value ->
        if (holder.view !== view || holder.paused) {
            holder.readinessCheck = null
            return@evaluateJavascript
        }
        val pageReady = value == "true"
        if (pageReady && !holder.pageFinished) return@evaluateJavascript
        if (pageReady && peekMeraForepawsScript().loaded) {
            holder.readinessCheck = null
            holder.ready = true
            holder.syncState()
            view.alpha = 1f
        } else {
            // The page is not ready, or its small forepaw asset is still loading.
            val next = Runnable { checkMeraReady(view, holder, started) }
            holder.readinessCheck = next
            val delay = if (SystemClock.uptimeMillis() - started < MERA_READY_TIMEOUT_MS) {
                MERA_READY_POLL_MS
            } else {
                MERA_READY_SLOW_POLL_MS
            }
            view.postDelayed(next, delay)
        }
    }
}

/**
 * Mera in the app: the offline character page with the transparent avatar embed, rendered in a
 * circular WebView. The page has no network access, navigation, zoom or long-press menu; the
 * Compose overlay owns the tap so the character can sit in a header or on the profile page.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MeraAvatar(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    avatarState: MeraAvatarVisualState = MeraAvatarVisualState.IDLE,
    onClick: (() -> Unit)? = null,
    avatarVisible: Boolean = true,
    deferAvatarIdleMotion: Boolean = false,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    preloadMeraForepawsScript()
    // A new owner means a new Activity/lifecycle: recreate the view and its observer together.
    key(lifecycleOwner) {
        val holder = remember { MeraWebViewHolder() }
        DisposableEffect(lifecycleOwner) {
            onDispose {
                holder.markDisposed()
                holder.observer?.let { lifecycleOwner.lifecycle.removeObserver(it) }
                holder.observer = null
                val view = holder.view
                holder.view = null
                if (view != null) {
                    holder.readinessCheck?.let { view.removeCallbacks(it) }
                    holder.readinessCheck = null
                    runCatching { view.stopLoading() }
                    runCatching { view.removeAllViews() }
                    runCatching { view.destroy() }
                }
            }
        }

        // Render the page and its fallback at twice the display size, then shrink the layer
        // back. The capsule's 2x working scale then samples native pixels instead of stretching
        // a display-size bitmap. The doubled layer is placed at the top-left explicitly: letting
        // an oversized child centre itself would show only one quadrant of the character.
        BoxWithConstraints(modifier = modifier.clip(CircleShape)) {
            val doubled = constraints.hasBoundedWidth && constraints.hasBoundedHeight
            val layerModifier = if (doubled) {
                val faceWidth = maxWidth
                val faceHeight = maxHeight
                Modifier
                    .layout { measurable, incoming ->
                        val placeable = measurable.measure(
                            Constraints.fixed(
                                (faceWidth * 2f).roundToPx(),
                                (faceHeight * 2f).roundToPx(),
                            ),
                        )
                        layout(incoming.maxWidth, incoming.maxHeight) { placeable.place(0, 0) }
                    }
                    .graphicsLayer {
                        scaleX = 0.5f
                        scaleY = 0.5f
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
            } else {
                Modifier.fillMaxSize()
            }
            Box(modifier = layerModifier.clip(CircleShape)) {
                if (!holder.ready) {
                    Image(
                        painter = painterResource(R.drawable.nm_avatar_idle),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        createMeraAvatarWebView(viewContext, lifecycleOwner, holder)
                    },
                    update = {
                        holder.requested = avatarState
                        holder.visible = avatarVisible
                        holder.deferIdleMotion = deferAvatarIdleMotion
                        holder.syncState()
                    },
                )
            }
            val click = onClick
            val overlay = Modifier
                .matchParentSize()
                .then(
                    if (click != null) {
                        Modifier.clickable(onClick = click)
                    } else {
                        // The embed is decorative: consume touches so the page never scrolls or
                        // receives a long press, even when the host does not supply a click action.
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                )
                .then(
                    if (contentDescription != null) {
                        val description = contentDescription
                        Modifier.semantics { this.contentDescription = description }
                    } else {
                        Modifier
                    },
                )
            Box(modifier = overlay) {}
        }
    }
}

private fun createMeraAvatarWebView(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    holder: MeraWebViewHolder,
): WebView {
    val view = WebView(context)
    val lifecycle = lifecycleOwner.lifecycle
    applyMeraAvatarWebViewSettings(view)
    view.webViewClient = meraAvatarWebViewClient(
        onAvatarPageStarted = { webView, _ ->
            holder.resetPageState()
            holder.readinessCheck?.let { webView.removeCallbacks(it) }
            holder.readinessCheck = null
            webView.alpha = 0f
        },
        onAvatarPageFinished = { webView, _ ->
            holder.pageFinished = true
            if (!holder.paused) waitForMeraReady(webView, holder)
        },
        onAvatarRendererGone = { webView ->
            // Keep the host app alive if the renderer is killed; restore the static face.
            holder.resetPageState()
            holder.readinessCheck?.let { webView.removeCallbacks(it) }
            holder.readinessCheck = null
            webView.alpha = 0f
        },
    )
    applyMeraAvatarWebChromePolicy(view)
    view.apply {
        val observer = LifecycleEventObserver { _, event ->
            runCatching {
                when (event) {
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_DESTROY -> {
                        holder.paused = true
                        holder.readinessCheck?.let { removeCallbacks(it) }
                        holder.readinessCheck = null
                        if (event == Lifecycle.Event.ON_PAUSE) holder.syncState()
                        onPause()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        holder.paused = false
                        onResume()
                        if (holder.ready) holder.syncState()
                        else if (holder.pageFinished) waitForMeraReady(this, holder)
                    }
                    else -> Unit
                }
            }
        }
        lifecycle.addObserver(observer)
        holder.observer = observer
        holder.view = this
        holder.paused = !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (!holder.paused) {
            runCatching { onResume() }
        }
        loadUrl(MERA_AVATAR_URL)
    }
    return view
}
