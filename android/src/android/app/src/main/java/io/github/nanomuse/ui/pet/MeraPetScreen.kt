package io.github.nanomuse.ui.pet

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.ui.home.MuseTones
import java.io.ByteArrayInputStream

/** The full Mera pet page: the offline interaction embed over a native light or dark base. */
const val ROUTE_MERA_PET = "nanomuse/mera"

private const val MERA_PET_BASE_URL = "file:///android_asset/mera/mera.html"
private const val MERA_PET_ASSET_PREFIX = "file:///android_asset/mera/"
private const val MERA_PET_READY_QUERY = "document.documentElement.dataset.meraReady === 'true'"
private const val MERA_PET_POLL_MS = 100L
private const val MERA_PET_READY_TIMEOUT_MS = 10_000L

/** embed=pet fills the WebView; the theme only selects the native base behind it. */
internal fun meraPetUrl(dark: Boolean): String =
    "$MERA_PET_BASE_URL?embed=pet&theme=${if (dark) "dark" else "light"}"

private enum class PetPageState { LOADING, READY, FAILED }

private class MeraPetWebViewHolder {
    var view: WebView? = null
    var observer: LifecycleEventObserver? = null
    var poll: Runnable? = null
    var timeout: Runnable? = null
    var pageFinished = false
    var paused = false
    var state by mutableStateOf(PetPageState.LOADING)

    fun cancelCallbacks(view: WebView) {
        poll?.let { view.removeCallbacks(it) }
        timeout?.let { view.removeCallbacks(it) }
        poll = null
        timeout = null
    }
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
private fun isLocalPetAsset(url: String): Boolean =
    url.startsWith(MERA_PET_ASSET_PREFIX) || url.startsWith("data:") || url.startsWith("blob:")

private fun failPet(view: WebView, holder: MeraPetWebViewHolder, pause: Boolean) {
    holder.cancelCallbacks(view)
    holder.state = PetPageState.FAILED
    view.alpha = 0f
    if (pause) runCatching { view.onPause() }
}

/**
 * Wait for the page to finish and then for `dataset.meraReady`. Polling ends on the first ready
 * frame, the timeout, a lifecycle pause or a dead renderer, so a failed page is never queried
 * again; the visible retry button recreates the WebView instead.
 */
private fun startPetReadyPoll(view: WebView, holder: MeraPetWebViewHolder) {
    if (holder.view !== view || holder.paused || holder.state != PetPageState.LOADING) return
    holder.cancelCallbacks(view)
    val check = object : Runnable {
        override fun run() {
            if (holder.view !== view || holder.paused || holder.state != PetPageState.LOADING) {
                holder.poll = null
                return
            }
            view.evaluateJavascript(MERA_PET_READY_QUERY) { value ->
                if (holder.view !== view || holder.paused || holder.state != PetPageState.LOADING) {
                    holder.poll = null
                    return@evaluateJavascript
                }
                if (value == "true" && holder.pageFinished) {
                    holder.cancelCallbacks(view)
                    holder.state = PetPageState.READY
                    view.alpha = 1f
                } else {
                    view.postDelayed(this, MERA_PET_POLL_MS)
                }
            }
        }
    }
    holder.poll = check
    val timeout = Runnable {
        if (holder.view === view && holder.state == PetPageState.LOADING) {
            failPet(view, holder, pause = true)
        }
    }
    holder.timeout = timeout
    view.postDelayed(check, MERA_PET_POLL_MS)
    view.postDelayed(timeout, MERA_PET_READY_TIMEOUT_MS)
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
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .statusBarsPadding(),
            )
            MeraPetActions(
                dark = dark,
                onBack = onBack,
                onOpenSettings = onOpenSettings,
            )
        }
    }
}

@Composable
private fun MeraPetStage(dark: Boolean, modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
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
                holder.pageFinished = false
                if (view != null) {
                    holder.cancelCallbacks(view)
                    runCatching { view.stopLoading() }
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
                    createMeraPetWebView(viewContext, lifecycleOwner, holder, meraPetUrl(dark))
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

@SuppressLint("SetJavaScriptEnabled")
private fun createMeraPetWebView(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    holder: MeraPetWebViewHolder,
    url: String,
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
                    holder.cancelCallbacks(view)
                    holder.pageFinished = false
                    holder.state = PetPageState.LOADING
                    view.alpha = 0f
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view != null && url != null && url.startsWith(MERA_PET_ASSET_PREFIX)) {
                    holder.pageFinished = true
                    startPetReadyPoll(view, holder)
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
                        holder.cancelCallbacks(this)
                        onPause()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        holder.paused = false
                        if (holder.state != PetPageState.FAILED) {
                            onResume()
                            if (holder.state == PetPageState.LOADING && holder.pageFinished) {
                                startPetReadyPoll(this, holder)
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
        if (!holder.paused) {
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
        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier.weight(1f).heightIn(min = 50.dp),
            shape = shape,
            border = BorderStroke(1.dp, secondaryBorder),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = secondaryContainer,
                contentColor = secondaryContent,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = stringResource(R.string.nm_mera_character_settings),
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}
