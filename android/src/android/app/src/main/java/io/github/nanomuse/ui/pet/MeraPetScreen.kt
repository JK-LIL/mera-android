package io.github.nanomuse.ui.pet

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.care.CareOverlay
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.care.PET_REWARD
import io.github.nanomuse.ui.home.MuseTones
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The full Mera pet page: the native GLES pet over a Compose light or dark base, with the offline WebView as fallback. */
const val ROUTE_MERA_PET = "nanomuse/mera"

private const val MERA_PET_BASE_URL = "file:///android_asset/mera/mera.html"
private const val MERA_PET_ASSET_PREFIX = "file:///android_asset/mera/"
private const val MERA_PET_READY_TIMEOUT_MS = 10_000L
private const val MERA_PET_HOST_NAME = "MeraPetHost"
private const val MERA_PET_STOP_WATCH =
    "window.__meraPetReadyWatch && window.__meraPetReadyWatch.stop && window.__meraPetReadyWatch.stop()"

// The page already owns the readiness contract: dataset.meraReady flips after its first full
// frame and window dispatches mera-ready. A watcher installed in the page reports that once
// through the tiny host bridge, so the app waits on the event instead of polling JavaScript
// every 100ms. The immediate check closes the install race (ready before the watcher existed);
// the event closes the other one. No per-frame loop is needed on the native side.
private const val MERA_PET_WATCH_SCRIPT = """
(function () {
  var key = '__meraPetReadyWatch';
  if (window[key] && !window[key].stopped) return;
  var stopped = false;
  function stop() {
    stopped = true;
    window[key] = { stopped: true, stop: function () {} };
    window.removeEventListener('mera-ready', ready);
  }
  function ready() {
    if (stopped) return;
    if (!document.documentElement || document.documentElement.dataset.meraReady !== 'true') return;
    stop();
    try { window.MeraPetHost.onReady(); } catch (error) {}
  }
  window[key] = { stopped: false, stop: stop };
  window.addEventListener('mera-ready', ready);
  ready();
})()
"""

/**
 * embed=pet fills the WebView; the theme only selects the native base behind it.
 * The interactive stage asks for its WebGL2 renderer and its prebuilt expression atlases; the
 * bundled page falls back to its SVG renderer when WebGL2 is unavailable, so the request cannot
 * leave the stage blank.
 */
internal fun meraPetUrl(dark: Boolean): String =
    "$MERA_PET_BASE_URL?embed=pet&theme=${if (dark) "dark" else "light"}" +
        "&renderer=gpu&gpuAtlas=prebuilt"

private enum class PetPageState { LOADING, READY, FAILED }

private class MeraPetWebViewHolder {
    var view: WebView? = null
    var observer: LifecycleEventObserver? = null
    var timeout: Runnable? = null
    var pageCommitted = false
    var paused = false
    var state by mutableStateOf(PetPageState.LOADING)

    fun cancelTimeout(view: WebView) {
        timeout?.let { view.removeCallbacks(it) }
        timeout = null
    }
}

private fun showPetToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun blockedPetResponse() = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

// Same single-file offline document as the header avatar: only its own asset tree, inline
// data: modules and local blob: URLs may load.
internal fun isLocalPetAsset(url: String): Boolean =
    url.startsWith(MERA_PET_ASSET_PREFIX) || url.startsWith("data:") || url.startsWith("blob:")

private fun failPet(view: WebView, holder: MeraPetWebViewHolder, pause: Boolean) {
    holder.cancelTimeout(view)
    holder.state = PetPageState.FAILED
    view.alpha = 0f
    stopPetReadyWatch(view)
    if (pause) runCatching { view.onPause() }
}

private fun stopPetReadyWatch(view: WebView) {
    runCatching { view.evaluateJavascript(MERA_PET_STOP_WATCH, null) }
}

private fun markPetReady(view: WebView, holder: MeraPetWebViewHolder) {
    if (holder.view !== view || holder.paused || holder.state != PetPageState.LOADING) return
    holder.cancelTimeout(view)
    holder.state = PetPageState.READY
    view.alpha = 1f
}

/** The page's only way back to the app: say the first full frame is on screen. */
private class MeraPetReadyHost(
    private val view: WebView,
    private val holder: MeraPetWebViewHolder,
) {
    @JavascriptInterface
    fun onReady() {
        view.post { markPetReady(view, holder) }
    }
}

private fun armPetTimeout(view: WebView, holder: MeraPetWebViewHolder) {
    if (holder.view !== view || holder.paused || holder.state != PetPageState.LOADING ||
        holder.timeout != null
    ) return
    val timeout = Runnable {
        if (holder.view === view && holder.state == PetPageState.LOADING) {
            failPet(view, holder, pause = true)
        }
    }
    holder.timeout = timeout
    view.postDelayed(timeout, MERA_PET_READY_TIMEOUT_MS)
}

/**
 * Install the page-side watcher. It reports the first ready frame through [MeraPetReadyHost];
 * it is idempotent and ends on readiness, timeout, lifecycle pause or disposal, so a failed
 * page is never queried again; the visible retry button recreates the WebView instead.
 */
private fun startPetReadyWatch(view: WebView, holder: MeraPetWebViewHolder) {
    if (holder.view !== view || holder.paused || holder.state != PetPageState.LOADING) return
    armPetTimeout(view, holder)
    runCatching { view.evaluateJavascript(MERA_PET_WATCH_SCRIPT, null) }
}

/**
 * The full interaction page. A transparent, network-blocked WebView fills everything between the
 * status bar and the native button bar; the Compose background is painted underneath from the
 * first frame. The embed only takes over once it reports ready, so loading leaves the soft base
 * alone; if it times out or dies, the static character is shown with a retry button that builds
 * a fresh WebView.
 *
 * Touches are left entirely to the page (unlike the decorative header avatar), so petting the
 * head, ears and tail and pulling the paws works anywhere on the character.
 */
@Composable
fun MeraPetScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = MuseTones.isDark
    var diagnosticsVisible by remember { mutableStateOf(false) }
    val base = if (dark) {
        Brush.verticalGradient(listOf(ComposeColor(0xFF241C31), ComposeColor(0xFF110E17)))
    } else {
        Brush.verticalGradient(listOf(ComposeColor(0xFFFBF7FE), ComposeColor(0xFFE7DDF6)))
    }
    val glow = if (dark) {
        Brush.radialGradient(listOf(ComposeColor(0x663B2B57), ComposeColor(0x003B2B57)))
    } else {
        Brush.radialGradient(listOf(ComposeColor(0xCCFFFFFF), ComposeColor(0x00FFFFFF)))
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(base)
            .background(glow),
    ) {
        Column(Modifier.fillMaxSize()) {
            MeraPetStage(
                dark = dark,
                diagnosticsVisible = diagnosticsVisible,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .statusBarsPadding(),
            )
            MeraPetActions(
                dark = dark,
                onBack = onBack,
                onOpenSettings = onOpenSettings,
                onToggleDiagnostics = { diagnosticsVisible = !diagnosticsVisible },
            )
        }
    }
}

/**
 * The full stage. Native EGL is the default; the original WebView is mounted only after the
 * native host reports a startup failure or its ten second first-frame timeout. The Compose
 * background and the two native action buttons stay outside the renderer in both paths.
 */
@Composable
private fun MeraPetStage(
    dark: Boolean,
    diagnosticsVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }
    val scope = rememberCoroutineScope()
    val petting = remember { AtomicBoolean(false) }
    val petContext = remember(context) { context.applicationContext ?: context }
    val petHead: () -> Unit = remember(scope, context) {
        {
            if (petting.compareAndSet(false, true)) {
                scope.launch {
                    try {
                        when (meraPetTouchFeedback(MeraCare.pet(context))) {
                            MeraPetTouchFeedback.REWARD -> showPetToast(
                                petContext,
                                petContext.getString(R.string.nm_care_pet_reward, PET_REWARD),
                            )
                            MeraPetTouchFeedback.ERROR -> showPetToast(
                                petContext,
                                petContext.getString(R.string.nm_care_error),
                            )
                            null -> Unit
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        showPetToast(petContext, petContext.getString(R.string.nm_care_error))
                    } finally {
                        petting.set(false)
                    }
                }
            }
        }
    }
    val currentPetHead by rememberUpdatedState(petHead)
    var useWebView by remember(lifecycleOwner) { mutableStateOf(false) }
    var nativeView by remember(lifecycleOwner) { mutableStateOf<MeraNativePetView?>(null) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (useWebView) {
            MeraPetWebViewStage(
                dark = dark,
                onHeadPet = { currentPetHead() },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            key(lifecycleOwner) {
                DisposableEffect(lifecycleOwner) {
                    onDispose {
                        nativeView?.let { view ->
                            view.dispose()
                            if (nativeView === view) nativeView = null
                        }
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        MeraNativePetView(viewContext, lifecycleOwner, window).also { view ->
                            view.onFailed = { useWebView = true }
                            view.setDiagnosticsVisible(diagnosticsVisible)
                            view.setOnTouchListener(
                                MeraPetHeadTouchDetector(
                                    ready = { view.touchReady },
                                    geometry = { width, height ->
                                        MeraPetTouchGeometry.forNative(width, height)
                                    },
                                    onHeadPet = { currentPetHead() },
                                ),
                            )
                            nativeView = view
                        }
                    },
                    update = { view -> view.setDiagnosticsVisible(diagnosticsVisible) },
                )
            }
        }
        CareOverlay(Modifier.fillMaxSize())
        if (diagnosticsVisible) {
            val view = nativeView
            if (useWebView || view == null) {
                MeraPerformanceFallbackPanel(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .fillMaxWidth(0.94f),
                )
            } else {
                val performance by view.performance.collectAsState()
                MeraPerformancePanel(
                    performance = performance,
                    updateRate = view.updatesPerSecond,
                    displayHz = view.display?.refreshRate,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .fillMaxWidth(0.94f),
                )
            }
        }
    }
}

/** The existing offline page, kept as the failure fallback for the native renderer. */
@Composable
private fun MeraPetWebViewStage(
    dark: Boolean,
    onHeadPet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnHeadPet by rememberUpdatedState(onHeadPet)
    var attempt by remember { mutableIntStateOf(0) }
    // A new owner, theme or retry means a fresh document and a fresh set of callbacks.
    key(lifecycleOwner, dark, attempt) {
        val holder = remember { MeraPetWebViewHolder() }
        DisposableEffect(lifecycleOwner) {
            onDispose {
                holder.observer?.let { lifecycleOwner.lifecycle.removeObserver(it) }
                holder.observer = null
                val view = holder.view
                holder.view = null
                holder.pageCommitted = false
                if (view != null) {
                    holder.cancelTimeout(view)
                    runCatching { view.stopLoading() }
                    stopPetReadyWatch(view)
                    runCatching { view.removeJavascriptInterface(MERA_PET_HOST_NAME) }
                    runCatching { view.removeAllViews() }
                    (view.parent as? ViewGroup)?.removeView(view)
                    runCatching { view.destroy() }
                }
            }
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    createMeraPetWebView(
                        context = viewContext,
                        lifecycleOwner = lifecycleOwner,
                        holder = holder,
                        url = meraPetUrl(dark),
                        onHeadPet = { currentOnHeadPet() },
                    )
                },
            )
            if (holder.state == PetPageState.FAILED) {
                Image(
                    painter = painterResource(R.drawable.nm_avatar_idle),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Button(
                    onClick = { attempt += 1 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (dark) ComposeColor(0xFFEADFFB) else ComposeColor(0xFF4A3A67),
                        contentColor = if (dark) ComposeColor(0xFF2B2038) else ComposeColor(0xFFFFFFFF),
                    ),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.nm_avatar_retry),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * Renderer details. FPS and P95 come from the Choreographer frame timestamps this host sees,
 * which is the callback cadence, not a scanout or on-screen measurement. The engine numbers are
 * its own per-frame simulation and GL submission costs. `eglSwapBuffers` is the wall time of
 * that call, including any buffer wait, and is collected only while this panel is open. The
 * panel is only shown while the user has long-pressed Character settings.
 */
@Composable
private fun MeraPerformancePanel(
    performance: MeraPetPerformance,
    updateRate: Double?,
    displayHz: Float?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val locale = Locale.getDefault()
    val fps = String.format(locale, "%.1f", performance.fps)
    val p95 = String.format(locale, "%.1f", performance.p95FrameMs)
    val simulation = String.format(locale, "%.1f", performance.simulationMs)
    val submit = String.format(locale, "%.1f", performance.submitMs)
    val touchDelay = String.format(locale, "%.1f", performance.touchDelayMs)
    Column(
        modifier = modifier
            .clip(shape)
            .background(ComposeColor(0xD9110D1D))
            .border(1.dp, ComposeColor(0x33FFFFFF), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.nm_mera_perf_title),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(
                R.string.nm_mera_perf_surface,
                updateRate?.let { String.format(locale, "%.1f", it) } ?: "…",
                displayHz?.let { String.format(locale, "%.1f", it) } ?: "…",
            ),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = stringResource(R.string.nm_mera_perf_fps, fps, p95),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(top = 3.dp),
        )
        Text(
            text = stringResource(
                R.string.nm_mera_perf_sim,
                simulation,
                submit,
                performance.simulationSteps,
                performance.drawCalls,
            ),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = "eglSwapBuffers " +
                (performance.swapMs?.let { String.format(locale, "%.1f", it) } ?: "…") + " ms",
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = stringResource(
                R.string.nm_mera_perf_touch,
                performance.touchEvents,
                touchDelay,
            ),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = stringResource(
                R.string.nm_mera_perf_gl,
                performance.glInfo.ifBlank { "…" },
            ),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = stringResource(R.string.nm_mera_perf_hint),
            color = ComposeColor(0xB3FFFFFF),
            fontSize = 10.sp,
            lineHeight = 14.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun MeraPerformanceFallbackPanel(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(ComposeColor(0xD9110D1D))
            .border(1.dp, ComposeColor(0x33FFFFFF), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.nm_mera_perf_title),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.nm_mera_perf_fallback),
            color = ComposeColor(0xFFF4ECFF),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            modifier = Modifier.padding(top = 3.dp),
        )
        Text(
            text = stringResource(R.string.nm_mera_perf_hint),
            color = ComposeColor(0xB3FFFFFF),
            fontSize = 10.sp,
            lineHeight = 14.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
private fun createMeraPetWebView(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    holder: MeraPetWebViewHolder,
    url: String,
    onHeadPet: () -> Unit,
): WebView {
    val view = WebView(context)
    val lifecycle = lifecycleOwner.lifecycle
    view.apply {
        // Transparent and hidden until the embed has a full frame, so nothing white can flash.
        setBackgroundColor(Color.TRANSPARENT)
        alpha = 0f
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isNestedScrollingEnabled = false
        isLongClickable = false
        setOnLongClickListener { true }
        setOnTouchListener(
            MeraPetHeadTouchDetector(
                ready = { holder.state == PetPageState.READY && !holder.paused },
                geometry = { width, height ->
                    MeraPetTouchGeometry.forWebView(
                        width,
                        height,
                        view.resources.displayMetrics.density,
                    )
                },
                onHeadPet = onHeadPet,
            ),
        )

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

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val requestUrl = request?.url?.toString()
                return if (requestUrl != null && isLocalPetAsset(requestUrl)) null else blockedPetResponse()
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (view != null && url != null && url.startsWith(MERA_PET_ASSET_PREFIX)) {
                    holder.cancelTimeout(view)
                    holder.pageCommitted = false
                    holder.state = PetPageState.LOADING
                    view.alpha = 0f
                    armPetTimeout(view, holder)
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                if (url != null && url.startsWith(MERA_PET_ASSET_PREFIX)) {
                    holder.pageCommitted = true
                    startPetReadyWatch(view, holder)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view != null && url != null && url.startsWith(MERA_PET_ASSET_PREFIX)) {
                    holder.pageCommitted = true
                    startPetReadyWatch(view, holder)
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // Keep the host alive; the retry button builds a fresh WebView.
                if (view != null) failPet(view, holder, pause = false)
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.deny()
            }
        }
        setDownloadListener(DownloadListener { _, _, _, _, _ -> })

        val observer = LifecycleEventObserver { _, event ->
            runCatching {
                when (event) {
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                        holder.paused = true
                        holder.cancelTimeout(this)
                        stopPetReadyWatch(this)
                        onPause()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        holder.paused = false
                        if (holder.state != PetPageState.FAILED) {
                            onResume()
                            if (holder.state == PetPageState.LOADING) {
                                armPetTimeout(this, holder)
                                if (holder.pageCommitted) startPetReadyWatch(this, holder)
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        lifecycle.addObserver(observer)
        holder.observer = observer
        holder.view = this
        holder.paused = !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        addJavascriptInterface(MeraPetReadyHost(this, holder), MERA_PET_HOST_NAME)
        if (!holder.paused) {
            armPetTimeout(this, holder)
            runCatching { onResume() }
        }
        loadUrl(url)
    }
    return view
}

/** The two actions under the stage: back to the window that opened the page, or the full profile. */
@Composable
private fun MeraPetActions(
    dark: Boolean,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleDiagnostics: () -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    val primaryContainer = if (dark) ComposeColor(0xFFEADFFB) else ComposeColor(0xFF4A3A67)
    val primaryContent = if (dark) ComposeColor(0xFF2B2038) else ComposeColor(0xFFFFFFFF)
    val secondaryContainer = if (dark) ComposeColor(0x33FFFFFF) else ComposeColor(0xCCFFFFFF)
    val secondaryContent = if (dark) ComposeColor(0xFFF0E7FC) else ComposeColor(0xFF4A3A67)
    val secondaryBorder = if (dark) ComposeColor(0x40FFFFFF) else ComposeColor(0x334A3A67)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = onBack,
            modifier = Modifier.weight(1f).heightIn(min = 50.dp),
            shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = primaryContainer,
                contentColor = primaryContent,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = stringResource(R.string.nm_mera_back_home),
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
        // Combined click keeps the usual tap on Character settings and adds a long-press
        // long-click action for the renderer details. The accessibility long-click label says
        // what it does; the button remains a native-size touch target in the same style.
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 50.dp)
                .clip(shape)
                .background(secondaryContainer)
                .border(BorderStroke(1.dp, secondaryBorder), shape)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.nm_mera_perf_toggle),
                    onLongClick = onToggleDiagnostics,
                    onClick = onOpenSettings,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.nm_mera_character_settings),
                color = secondaryContent,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}
