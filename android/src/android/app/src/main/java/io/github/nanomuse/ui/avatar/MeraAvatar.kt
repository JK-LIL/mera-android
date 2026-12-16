package io.github.nanomuse.ui.avatar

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayInputStream

private const val MERA_AVATAR_URL = "file:///android_asset/mera/mera.html?embed=avatar&renderer=svg"
private const val MERA_ASSET_PREFIX = "file:///android_asset/mera/"

// The single-file page carries its modules as data: URLs; blob: is local as well.
private fun isLocalAssetUrl(url: String): Boolean =
    url.startsWith(MERA_ASSET_PREFIX) || url.startsWith("data:") || url.startsWith("blob:")

/** Mera's offline page is a single embedded document; only its own asset tree may load. */
private class MeraWebViewHolder {
    var view: WebView? = null
    var observer: LifecycleEventObserver? = null
}

private fun blockedResponse() = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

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
    onClick: (() -> Unit)? = null,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // A new owner means a new Activity/lifecycle: recreate the view and its observer together.
    key(lifecycleOwner) {
        val holder = remember { MeraWebViewHolder() }
        DisposableEffect(lifecycleOwner) {
            onDispose {
                holder.observer?.let { lifecycleOwner.lifecycle.removeObserver(it) }
                holder.observer = null
                val view = holder.view
                holder.view = null
                if (view != null) {
                    runCatching { view.stopLoading() }
                    runCatching { view.removeAllViews() }
                    runCatching { view.destroy() }
                }
            }
        }

        Box(modifier = modifier.clip(CircleShape)) {
            AndroidView(
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                factory = { viewContext ->
                    createMeraAvatarWebView(viewContext, lifecycleOwner, holder)
                },
            )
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

@SuppressLint("SetJavaScriptEnabled")
private fun createMeraAvatarWebView(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    holder: MeraWebViewHolder,
): WebView {
    val view = WebView(context)
    val lifecycle = lifecycleOwner.lifecycle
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

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString()
                return if (url != null && isLocalAssetUrl(url)) null else blockedResponse()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null && url.startsWith(MERA_ASSET_PREFIX)) {
                    view?.let { it.alpha = 1f }
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // Keep the host app alive if the renderer is killed; the disc stays empty.
                if (view != null) view.alpha = 0f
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
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_DESTROY -> onPause()
                    Lifecycle.Event.ON_RESUME -> onResume()
                    else -> Unit
                }
            }
        }
        lifecycle.addObserver(observer)
        holder.observer = observer
        holder.view = this
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            runCatching { onResume() }
        }
        loadUrl(MERA_AVATAR_URL)
    }
    return view
}
