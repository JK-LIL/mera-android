package io.github.nanomuse.ui.avatar

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.webkit.WebView
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.artRes
import io.github.nanomuse.ui.home.avatarDiscColor
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The unified Mera header scene for a header that has a care drink.
 *
 * The page's own SVG still renders the character. While the scene is available, a rectangular
 * transparent WebView (W by D, centred) lets the injected script clip the working square to the
 * same circle and draw the resting cup, the original laptop and the original drawing paws in a
 * second, unclipped layer. Compose keeps only the round disc background and the tap target on
 * the disc. Before the script/cup data is ready, and whenever the script cannot be installed or
 * the renderer dies, the old round avatar plus [MeraCareCup] remain the fallback; no Compose
 * path draws paws. The only sip clock is the one-shot 4.6 s scene action scheduled here for a
 * visible, resumed, working header with a drink.
 */
internal const val MERA_CARE_SIP_SCRIPT_ASSET = "mera-avatar-sip.js"
internal const val MERA_CARE_SIP_TOTAL_MS = 4_600L
internal const val MERA_CARE_SIP_BUBBLE_IN_MS = 1_970L
internal const val MERA_CARE_SIP_BUBBLE_OUT_MS = 3_230L
internal const val MERA_CARE_SCENE_MAX_WIDTH_RATIO = 1.5f
private const val MERA_CARE_FRAME_FIRST_DELAY_MS = 80L
private const val MERA_CARE_FRAME_RETRY_DELAY_MS = 90L

/**
 * A scene viewport in CSS (dp) pixels. The square workspace is [height] wide, centred in the
 * rectangle; the host scales the rectangle between the normal and working capsule sizes.
 */
internal data class MeraCareSceneViewport(val width: Dp, val height: Dp)

/**
 * The scene is laid out at its largest (working) size so the WebView viewport never changes
 * while the capsule scale animates or while a sip runs. The capsule's scale/2 graphics layer
 * shrinks it back to the rendered disc at normal sizes; the working face therefore gets the
 * native working resolution, like the previous 2x sampling.
 */
internal fun meraCareSceneViewport(slotWidth: Dp, discSize: Dp): MeraCareSceneViewport {
    val height = discSize * WORKING_CAPSULE_SCALE
    return MeraCareSceneViewport(
        width = minOf(height * MERA_CARE_SCENE_MAX_WIDTH_RATIO, slotWidth),
        height = height,
    )
}

/** A PNG data URL for the existing 256x256 drink drawable, read as its original raw bytes. */
internal fun meraCarePngDataUrl(png: ByteArray): String =
    "data:image/png;base64," + Base64.getEncoder().encodeToString(png)

/** A JS single-quoted string literal. Kept local so no user text is interpolated unescaped. */
internal fun meraCareJsStringLiteral(value: String): String {
    val out = StringBuilder(value.length + 8)
    out.append('\'')
    for (ch in value) {
        when (ch) {
            '\\' -> out.append("\\\\")
            '\'' -> out.append("\\'")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            '\u2028' -> out.append("\\u2028")
            '\u2029' -> out.append("\\u2029")
            else -> if (ch.code < 0x20) {
                out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            } else {
                out.append(ch)
            }
        }
    }
    out.append('\'')
    return out.toString()
}

/** The only way the host installs or clears a cup; [dataUrl] is local PNG data, never user text. */
internal fun meraCareCupSetupExpression(dataUrl: String?): String =
    "(typeof window.__meraCareSetCup === 'function' ? window.__meraCareSetCup(" +
        (dataUrl?.let(::meraCareJsStringLiteral) ?: "null") + ") : false)"

/** The only way the host starts or cancels a sip. The JS returns the boolean we read back. */
internal fun meraCareSipExpression(active: Boolean): String =
    "(typeof window.__meraCareSip === 'function' && window.__meraCareSip(" +
        (if (active) "true" else "false") + ") === true)"

/**
 * The bundled sip scene is a small script asset injected after the page is ready. Read it once
 * off the UI thread (and cache it for every header); a missing asset means the caller keeps the
 * old round header and the static Compose cup, with no new paws.
 */
private object MeraSipScriptCache {
    @Volatile private var loaded = false
    @Volatile private var value: String? = null

    fun peek(): String? = if (loaded) value else null

    fun get(assets: AssetManager): String? {
        if (loaded) return value
        synchronized(this) {
            if (loaded) return value
            value = runCatching {
                assets.open(MERA_CARE_SIP_SCRIPT_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()?.takeIf { it.isNotBlank() }
            loaded = true
            return value
        }
    }
}

/** The existing drink drawables, encoded once off the UI thread and reused per header. */
private object MeraCupDataCache {
    private val urls = ConcurrentHashMap<Int, String>()

    fun peek(@DrawableRes artRes: Int): String? = urls[artRes]

    fun get(resources: Resources, @DrawableRes artRes: Int): String? {
        urls[artRes]?.let { return it }
        val bytes = runCatching {
            resources.openRawResource(artRes).use { it.readBytes() }
        }.getOrNull() ?: return null
        return meraCarePngDataUrl(bytes).also { urls[artRes] = it }
    }
}

/**
 * The header-only composable used while a header has a drink. The no-drink path in
 * [MeraCapsule] still calls [AgentAvatarDisc] and [MeraCelebration] exactly as before.
 */
@Composable
internal fun MeraCareHeader(
    mood: AgentMood,
    discSize: Dp,
    scale: Float,
    avatarState: MeraAvatarVisualState,
    drink: Drink,
    onClick: (() -> Unit)?,
    contentDescription: String?,
    avatarVisible: Boolean,
    deferAvatarIdleMotion: Boolean,
    sipRequested: Boolean,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    preloadMeraForepawsScript()

    val cachedScript = remember { MeraSipScriptCache.peek() }
    var scriptLoaded by remember { mutableStateOf(cachedScript != null) }
    var sipScript by remember { mutableStateOf(cachedScript) }
    LaunchedEffect(appContext) {
        if (scriptLoaded) return@LaunchedEffect
        sipScript = withContext(Dispatchers.IO) { MeraSipScriptCache.get(appContext.assets) }
        scriptLoaded = true
    }

    val cachedCup = remember(drink) { MeraCupDataCache.peek(drink.artRes) }
    var cupLoaded by remember(drink) { mutableStateOf(cachedCup != null) }
    var cupUrl by remember(drink) { mutableStateOf(cachedCup) }
    LaunchedEffect(appContext, drink) {
        if (cupLoaded) return@LaunchedEffect
        cupUrl = withContext(Dispatchers.IO) { MeraCupDataCache.get(appContext.resources, drink.artRes) }
        cupLoaded = true
    }

    var sceneFailed by remember(drink, lifecycleOwner) { mutableStateOf(false) }
    val workArt = if (Build.VERSION.SDK_INT == 36) rememberMeraCareWorkArt() else null

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val viewport = remember(maxWidth, discSize) { meraCareSceneViewport(maxWidth, discSize) }
        val renderedDiameter = discSize * scale
        val activeScript = sipScript
        val cupData = cupUrl
        val staticFallback = activeScript == null || cupData == null || sceneFailed
        // Work takes precedence even if the idle page failed or never finished loading.
        // This branch owns the only pair of paws and cup and leaves no live WebView behind.
        if (workArt != null && meraCareNativeWork(Build.VERSION.SDK_INT, avatarState)) {
            MeraCareRoundBackdrop(viewport, scale, drink, avatarVisible, false, false)
            val bubble = key(drink, lifecycleOwner) {
                MeraCareWorkScene(workArt, drink, viewport, scale, active = sipRequested)
            }
            MeraCareDiscInteraction(viewport, scale, onClick, contentDescription)
            MeraCelebration(state = avatarState, discSize = renderedDiameter, sipBubble = bubble)
        } else if (!scriptLoaded || !cupLoaded ||
            (meraCareFrameVerificationRequired(Build.VERSION.SDK_INT) && staticFallback)
        ) {
            MeraCareRoundBackdrop(
                viewport = viewport,
                scale = scale,
                drink = drink,
                avatarVisible = avatarVisible,
                showPlaceholder = true,
                showCup = true,
            )
            MeraCareDiscInteraction(viewport, scale, onClick, contentDescription)
            MeraCelebration(state = avatarState, discSize = renderedDiameter, sipBubble = false)
        } else if (staticFallback) {
            MeraCareLegacyHeader(
                mood = mood,
                discSize = discSize,
                scale = scale,
                avatarState = avatarState,
                drink = drink,
                viewport = viewport,
                onClick = onClick,
                contentDescription = contentDescription,
                avatarVisible = avatarVisible,
                deferAvatarIdleMotion = deferAvatarIdleMotion,
            )
        } else {
            key(lifecycleOwner, drink, activeScript, cupData) {
                val holder = remember {
                    MeraCareSceneHolder(
                        sipScript = activeScript,
                        cupUrl = cupData,
                        onFailed = { sceneFailed = true },
                    )
                }
                DisposableEffect(lifecycleOwner, holder) {
                    onDispose { holder.dispose(lifecycleOwner) }
                }
                SideEffect {
                    holder.requestedState = avatarState
                    holder.visible = avatarVisible
                    holder.deferIdleMotion = deferAvatarIdleMotion
                    holder.sipRequested = sipRequested
                    holder.syncState()
                }
                val sipBubble = remember { mutableStateOf(false) }
                LaunchedEffect(holder, holder.ready, sipRequested, holder.forepawsInjected) {
                    runSipSchedule(holder, sipRequested, sipBubble)
                }

                // Background, then the fallback face/cup until the scene has revealed itself,
                // then the WebView and finally the Compose disc tap target and celebration.
                MeraCareRoundBackdrop(
                    viewport = viewport,
                    scale = scale,
                    drink = drink,
                    avatarVisible = avatarVisible,
                    showPlaceholder = !holder.ready,
                    showCup = !holder.ready,
                )
                AndroidView(
                    modifier = Modifier
                        .requiredSize(viewport.width, viewport.height)
                        .graphicsLayer {
                            val layerScale = scale / WORKING_CAPSULE_SCALE
                            scaleX = layerScale
                            scaleY = layerScale
                            transformOrigin = TransformOrigin.Center
                        },
                    factory = { viewContext -> createMeraCareSceneWebView(viewContext, lifecycleOwner, holder) },
                )
                MeraCareDiscInteraction(viewport, scale, onClick, contentDescription)
                MeraCelebration(state = avatarState, discSize = renderedDiameter, sipBubble = sipBubble.value)
            }
        }
    }
}

/**
 * Waits the header's 5-12 s / 40-90 s rhythm, starts one self-finishing 4.6 s JS sip and mirrors
 * its 1.97-3.23 s bubble. Disabling the scene cancels a pending wait or an active sip; the
 * holder also cancels in its state sync so the cancel is evaluated before the state change.
 */
private suspend fun runSipSchedule(
    holder: MeraCareSceneHolder,
    sipRequested: Boolean,
    sink: MutableState<Boolean>,
) {
    sink.value = false
    if (!holder.ready || !sipRequested) return
    val rhythm = MeraSipRhythm()
    try {
        while (true) {
            delay(rhythm.nextDelay())
            rhythm.onSipStarted()
            val token = holder.startSipAndAwait() ?: break
            try {
                coroutineScope {
                    val bubbleJob = launch {
                        delay(MERA_CARE_SIP_BUBBLE_IN_MS)
                        sink.value = true
                        delay(MERA_CARE_SIP_BUBBLE_OUT_MS - MERA_CARE_SIP_BUBBLE_IN_MS)
                        sink.value = false
                    }
                    try {
                        delay(MERA_CARE_SIP_TOTAL_MS)
                    } finally {
                        bubbleJob.cancel()
                        sink.value = false
                    }
                }
                holder.finishSip(token)
            } finally {
                sink.value = false
            }
        }
    } finally {
        sink.value = false
        holder.cancelSipIfActive()
    }
}

/** The round disc background and, before the scene reveals, its static face and cup fallback. */
@Composable
private fun BoxScope.MeraCareRoundBackdrop(
    viewport: MeraCareSceneViewport,
    scale: Float,
    drink: Drink,
    avatarVisible: Boolean,
    showPlaceholder: Boolean,
    showCup: Boolean,
) {
    val layerScale = scale / WORKING_CAPSULE_SCALE
    val discModifier = Modifier
        .requiredSize(viewport.height)
        .graphicsLayer {
            scaleX = layerScale
            scaleY = layerScale
            transformOrigin = TransformOrigin.Center
        }
    Box(discModifier.clip(CircleShape).background(avatarDiscColor()))
    if (showPlaceholder) {
        Image(
            painter = painterResource(R.drawable.nm_avatar_idle),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = discModifier.clip(CircleShape),
        )
    }
    if (showCup) MeraCareCupLayer(viewport, scale, drink, avatarVisible)
}

/**
 * The fallback cup is drawn at the scene's fixed working viewport (W x D) and scaled with the
 * capsule, exactly like the rectangular WebView. Its rest geometry therefore matches the JS
 * scene at every capsule scale, and the Compose cup never draws the paws.
 */
@Composable
private fun BoxScope.MeraCareCupLayer(
    viewport: MeraCareSceneViewport,
    scale: Float,
    drink: Drink,
    avatarVisible: Boolean,
) {
    if (!avatarVisible) return
    val layerScale = scale / WORKING_CAPSULE_SCALE
    Box(
        Modifier
            .requiredSize(viewport.width, viewport.height)
            .graphicsLayer {
                scaleX = layerScale
                scaleY = layerScale
                transformOrigin = TransformOrigin.Center
            },
    ) {
        MeraCareCup(drink)
    }
}

/**
 * The tap target and semantics stay on the rendered disc, never on the rectangular cup layer.
 * A null click keeps the old decorative touch block on the disc.
 */
@Composable
internal fun MeraCareDiscInteraction(
    viewport: MeraCareSceneViewport,
    scale: Float,
    onClick: (() -> Unit)?,
    contentDescription: String?,
    onPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    val layerScale = scale / WORKING_CAPSULE_SCALE
    val interaction = if (onClick != null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
        }
    }
    Box(
        Modifier
            .requiredSize(viewport.height)
            .graphicsLayer {
                scaleX = layerScale
                scaleY = layerScale
                transformOrigin = TransformOrigin.Center
            }
            .clip(CircleShape)
            .then(if (onPositioned != null) Modifier.onGloballyPositioned(onPositioned) else Modifier)
            .then(interaction)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ),
    )
}

/** The old round avatar with only the static Compose cup; no new paws and no sip are drawn. */
@Composable
private fun BoxScope.MeraCareLegacyHeader(
    mood: AgentMood,
    discSize: Dp,
    scale: Float,
    avatarState: MeraAvatarVisualState,
    drink: Drink,
    viewport: MeraCareSceneViewport,
    onClick: (() -> Unit)?,
    contentDescription: String?,
    avatarVisible: Boolean,
    deferAvatarIdleMotion: Boolean,
) {
    AgentAvatarDisc(
        mood = mood,
        discSize = discSize,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        contentDescription = contentDescription,
        avatarState = avatarState,
        onClick = onClick,
        avatarVisible = avatarVisible,
        deferAvatarIdleMotion = deferAvatarIdleMotion,
    )
    MeraCareCupLayer(viewport, scale, drink, avatarVisible)
    MeraCelebration(state = avatarState, discSize = discSize * scale, sipBubble = false)
}

/**
 * The scene WebView's page/lifecycle state. The activity lifecycle observer is installed with
 * the WebView. All JS calls happen on the main thread; only the asset/cup reads are done on IO
 * by the composable before this holder is created. Frame gating and state order match the old
 * avatar: a sip is cancelled before any state change, and hides/pauses cancel before parking
 * the frame gate.
 */
internal class MeraCareSceneHolder(
    private val sipScript: String,
    private val cupUrl: String,
    private val onFailed: () -> Unit,
) {
    var view: WebView? = null
    var observer: LifecycleEventObserver? = null
    var readinessCheck: Runnable? = null
    var frameCheck: Runnable? = null
    var frameCheckAttempts = 0
    var verifyingFrame = false
    var forepawsInjected by mutableStateOf(false)
    var pageFinished = false
    var paused = false
    var installed = false
    var installing = false
    var pageEpoch = 0L
    var ready by mutableStateOf(false)
    var requestedState = MeraAvatarVisualState.IDLE
    var appliedState: MeraAvatarVisualState? = null
    var visible = true
    var deferIdleMotion = false
    var sipRequested = false
    var appliedVisibility = false
    var appliedFramePause: Boolean? = null
    var sipActive = false
    var sipEpoch = 0L
    private val pauseDebounce = MeraIdlePauseDebounce()
    private var pendingPauseRunnable: Runnable? = null
    var disposed = false
        private set
    var failed = false
        private set

    private fun cancelPendingPause(view: WebView) {
        pauseDebounce.cancelPending()
        pendingPauseRunnable?.let { view.removeCallbacks(it) }
        pendingPauseRunnable = null
    }

    fun resetPageState() {
        view?.let { cancelPendingPause(it) } ?: pauseDebounce.cancelPending()
        pageFinished = false
        pageEpoch += 1
        installing = false
        installed = false
        appliedState = null
        appliedVisibility = false
        appliedFramePause = null
        sipActive = false
        sipEpoch += 1
        ready = false
        cancelFrameCheck()
        verifyingFrame = false
        frameCheckAttempts = 0
        forepawsInjected = false
        view?.alpha = 0f
    }

    /** Called when the page reports its first complete frame; installs the scene and cup once. */
    fun installScene(webView: WebView) {
        if (disposed || failed || installing || installed) return
        installing = true
        val epoch = pageEpoch
        val verifyFrame = meraCareFrameVerificationRequired(Build.VERSION.SDK_INT)
        // Keep Android 16's cup setup independent of forepaw DOM mutations, even on a
        // cold start into WORKING. The following state sync installs the art before typing.
        val deferForepaws = verifyFrame
        if (verifyFrame) Log.d(MERA_CARE_FRAME_LOG_TAG, "install")
        val script = buildString {
            append(MERA_FRAME_GATE_SCRIPT)
            append("\n;\n")
            if (!deferForepaws) {
                // Replace the typing paws once, before the sip script, so the same nodes carry
                // the new art through a sip. A runtime error is contained and a missing asset
                // leaves the original paws; the scene still installs.
                val forepaws = peekMeraForepawsScript().script
                if (!forepaws.isNullOrBlank()) {
                    append("try {\n")
                    append(meraForepawsInjection(forepaws))
                    append("\n} catch (error) { }\n")
                }
            }
            if (verifyFrame) append("window.__meraCareSimpleClip = true;\n")
            append(sipScript)
            append("\n;\n")
            append(meraCareCupSetupExpression(cupUrl))
        }
        webView.evaluateJavascript(script) { value ->
            if (disposed || view !== webView || epoch != pageEpoch) return@evaluateJavascript
            installing = false
            if (failed) return@evaluateJavascript
            if (value == "true") {
                installed = true
                syncState(force = true, reveal = true)
            } else {
                if (verifyFrame) Log.d(MERA_CARE_FRAME_LOG_TAG, "install-fail")
                fail()
            }
        }
    }

    fun syncState(force: Boolean = false, reveal: Boolean = false) {
        if (disposed || failed) return
        val webView = view ?: return
        if (!installed) return
        val showing = visible && !paused
        if (!showing) cancelFrameCheck()
        val verifyFrame = meraCareFrameVerificationRequired(Build.VERSION.SDK_INT)
        val forepawsScript = if (verifyFrame && showing &&
            requestedState == MeraAvatarVisualState.WORKING && !forepawsInjected
        ) {
            // The page readiness check already waited for the shared asset read.
            forepawsInjected = true
            peekMeraForepawsScript().script
        } else null
        val activeWanted = sipRequested && showing && requestedState == MeraAvatarVisualState.WORKING
        val cancelSip = sipActive && !activeWanted
        val stateChanged = showing && requestedState != appliedState
        val wantPause = !showing ||
            (ready && !verifyingFrame && deferIdleMotion && requestedState == MeraAvatarVisualState.IDLE)
        val visibilityChanged = showing != appliedVisibility
        // Never delay initial reveal, frame verification, state changes or lifecycle pauses.
        val pureIdleDefer = ready && !verifyingFrame && !stateChanged &&
            !visibilityChanged && appliedFramePause == false && wantPause
        val decision = if (force || cancelSip || stateChanged || forepawsScript != null) {
            MeraIdlePauseDebounce.Action.Send(wantPause)
        } else {
            pauseDebounce.request(appliedFramePause, wantPause, showing, immediate = !pureIdleDefer)
        }
        val targetPause: Boolean? = when (decision) {
            is MeraIdlePauseDebounce.Action.None -> null
            is MeraIdlePauseDebounce.Action.Send -> {
                cancelPendingPause(webView)
                decision.targetPause
            }
            is MeraIdlePauseDebounce.Action.Schedule -> {
                val token = decision.token
                val runnable = Runnable {
                    pendingPauseRunnable = null
                    if (disposed || failed || view !== webView || !ready || verifyingFrame) {
                        pauseDebounce.cancelPending()
                        return@Runnable
                    }
                    if (requestedState != MeraAvatarVisualState.IDLE || !deferIdleMotion || !visible || paused) {
                        pauseDebounce.cancelPending()
                        return@Runnable
                    }
                    val fired = pauseDebounce.onTimer(token) ?: return@Runnable
                    appliedFramePause = fired.targetPause
                    webView.evaluateJavascript(
                        "window.__meraSetFramePaused && window.__meraSetFramePaused(${fired.targetPause}, false);",
                        null,
                    )
                }
                pendingPauseRunnable = runnable
                webView.postDelayed(runnable, decision.delayMillis)
                null
            }
        }
        val frameChanged = targetPause != null && targetPause != appliedFramePause
        if (!force && !cancelSip && !stateChanged && !frameChanged && !visibilityChanged &&
            forepawsScript == null
        ) {
            if (reveal) reveal(webView) else continueFrameCheck(webView)
            return
        }
        val epoch = pageEpoch
        val script = buildString {
            if (!forepawsScript.isNullOrBlank()) {
                append("try {\n")
                append(meraForepawsInjection(forepawsScript))
                append("\n} catch (error) { }\n")
            }
            if (cancelSip) append(meraCareSipExpression(false)).append(";\n")
            if (stateChanged) {
                append("typeof window.meraAvatarSetState === 'function' && ")
                append("window.meraAvatarSetState('")
                append(requestedState.jsName)
                append("');\n")
            }
            if (targetPause != null) {
                val settle = targetPause && showing && (stateChanged || !appliedVisibility || !ready)
                append("window.__meraSetFramePaused && window.__meraSetFramePaused(")
                append(targetPause)
                append(", ")
                append(settle)
                append(");")
            }
        }
        if (cancelSip) {
            sipActive = false
            sipEpoch += 1
        }
        if (stateChanged) appliedState = requestedState
        appliedVisibility = showing
        if (targetPause != null) appliedFramePause = targetPause
        webView.evaluateJavascript(script) {
            if (disposed || failed || view !== webView || epoch != pageEpoch) {
                return@evaluateJavascript
            }
            if (reveal) reveal(webView) else continueFrameCheck(webView)
        }
    }

    private fun reveal(webView: WebView) {
        if (disposed || failed || view !== webView || !installed) return
        if (!meraCareFrameVerificationRequired(Build.VERSION.SDK_INT)) {
            webView.alpha = 1f
            if (!ready) ready = true
            return
        }
        if (ready || verifyingFrame) return
        verifyingFrame = true
        continueFrameCheck(webView)
    }

    fun continueFrameCheck() {
        val webView = view ?: return
        continueFrameCheck(webView)
    }

    private fun continueFrameCheck(webView: WebView) {
        if (disposed || failed || !installed || !verifyingFrame || ready) return
        if (frameCheck != null) return
        if (!canSampleFrame(webView)) return
        val delay = if (frameCheckAttempts == 0) {
            MERA_CARE_FRAME_FIRST_DELAY_MS
        } else {
            MERA_CARE_FRAME_RETRY_DELAY_MS
        }
        val epoch = pageEpoch
        val check = object : Runnable {
            override fun run() {
                if (frameCheck !== this) return
                frameCheck = null
                checkFrame(webView, epoch)
            }
        }
        frameCheck = check
        webView.postDelayed(check, delay)
    }

    private fun canSampleFrame(webView: WebView): Boolean =
        view === webView &&
            visible && !paused &&
            webView.isAttachedToWindow &&
            webView.windowVisibility == View.VISIBLE &&
            webView.isShown &&
            webView.width > 0 && webView.height > 0

    private fun checkFrame(webView: WebView, epoch: Long) {
        if (disposed || failed || !installed || !verifyingFrame || ready ||
            view !== webView || epoch != pageEpoch || !canSampleFrame(webView)
        ) return
        val attempt = frameCheckAttempts + 1
        frameCheckAttempts = attempt
        val sample = sampleMeraCareSceneFrame(webView)
        val verdict = if (sample == null) {
            MeraCareFrameVerdict.EMPTY
        } else {
            meraCareFrameVerdict(sample.argb, sample.width, sample.height)
        }
        Log.d(MERA_CARE_FRAME_LOG_TAG, "sample attempt=$attempt verdict=$verdict")
        when (meraCareFrameNextAction(Build.VERSION.SDK_INT, verdict, attempt)) {
            MeraCareFrameAction.REVEAL -> {
                verifyingFrame = false
                webView.alpha = 1f
                ready = true
                Log.d(MERA_CARE_FRAME_LOG_TAG, "success attempts=$attempt")
            }
            MeraCareFrameAction.RETRY -> continueFrameCheck(webView)
            MeraCareFrameAction.FALLBACK -> {
                Log.w(MERA_CARE_FRAME_LOG_TAG, "fallback attempts=$attempt verdict=$verdict")
                fail()
            }
        }
    }

    fun cancelFrameCheck() {
        val webView = view
        frameCheck?.let { webView?.removeCallbacks(it) }
        frameCheck = null
    }

    /** Starts one sip if all conditions still hold; the callback receives its epoch or null. */
    private fun startSip(onResult: (Long?) -> Unit) {
        val webView = view
        if (disposed || failed || webView == null || !installed || !ready) {
            onResult(null)
            return
        }
        val pawsReady = !meraCareFrameVerificationRequired(Build.VERSION.SDK_INT) || forepawsInjected
        val allowed = sipRequested && !paused && visible &&
            requestedState == MeraAvatarVisualState.WORKING && pawsReady
        if (!allowed || sipActive) {
            onResult(null)
            return
        }
        sipActive = true
        val token = ++sipEpoch
        webView.evaluateJavascript(meraCareSipExpression(true)) { value ->
            if (disposed || failed) {
                onResult(null)
                return@evaluateJavascript
            }
            if (token != sipEpoch || !sipActive) {
                onResult(null)
                return@evaluateJavascript
            }
            if (value == "true") {
                onResult(token)
            } else {
                sipActive = false
                fail()
                onResult(null)
            }
        }
    }

    suspend fun startSipAndAwait(): Long? = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancelSipIfActive() }
        startSip { token -> if (continuation.isActive) continuation.resume(token) }
    }

    fun finishSip(token: Long) {
        if (!sipActive || token != sipEpoch) return
        sipActive = false
        sipEpoch += 1
        // The script self-finishes at 4.6 s, but a delayed rAF can leave its final frame
        // unexecuted. Cancel once more so the scene always returns to the resting cup.
        val webView = view
        if (webView != null && installed && !failed) {
            runCatching { webView.evaluateJavascript(meraCareSipExpression(false), null) }
        }
    }

    /** Cancels a running or pending sip without changing the avatar state. */
    fun cancelSipIfActive() {
        if (disposed) return
        val wasActive = sipActive
        sipEpoch += 1
        sipActive = false
        if (!wasActive) return
        val webView = view ?: return
        if (installed && !failed) {
            runCatching { webView.evaluateJavascript(meraCareSipExpression(false), null) }
        }
    }

    fun rendererGone() {
        fail()
    }

    private fun fail() {
        if (failed || disposed) return
        view?.let { cancelPendingPause(it) }
        failed = true
        installing = false
        sipEpoch += 1
        val wasActive = sipActive
        sipActive = false
        ready = false
        installed = false
        cancelFrameCheck()
        verifyingFrame = false
        forepawsInjected = false
        readinessCheck?.let { view?.removeCallbacks(it) }
        readinessCheck = null
        val webView = view
        webView?.alpha = 0f
        if (webView != null) {
            val cleanup = buildString {
                if (wasActive) append(meraCareSipExpression(false)).append(";\n")
                append(meraCareCupSetupExpression(null)).append(";")
            }
            runCatching { webView.evaluateJavascript(cleanup, null) }
        }
        onFailed()
    }

    fun dispose(lifecycleOwner: LifecycleOwner) {
        if (disposed) return
        view?.let { cancelPendingPause(it) } ?: pauseDebounce.cancelPending()
        val webView = view
        val wasActive = sipActive
        val wasInstalled = installed
        disposed = true
        cancelFrameCheck()
        view = null
        readinessCheck?.let { webView?.removeCallbacks(it) }
        readinessCheck = null
        observer?.let { lifecycleOwner.lifecycle.removeObserver(it) }
        observer = null
        sipEpoch += 1
        sipActive = false
        ready = false
        installed = false
        verifyingFrame = false
        forepawsInjected = false
        if (webView != null) {
            if (wasActive || wasInstalled) {
                val cleanup = buildString {
                    append(meraCareSipExpression(false)).append(";\n")
                    append(meraCareCupSetupExpression(null)).append(";")
                }
                runCatching { webView.evaluateJavascript(cleanup, null) }
            }
            runCatching { webView.alpha = 0f }
            runCatching { webView.stopLoading() }
            runCatching { webView.removeAllViews() }
            runCatching { webView.destroy() }
        }
    }
}

private fun waitForMeraCareReady(view: WebView, holder: MeraCareSceneHolder) {
    holder.readinessCheck?.let { view.removeCallbacks(it) }
    view.evaluateJavascript(MERA_READY_WATCH_SCRIPT, null)
    val started = SystemClock.uptimeMillis()
    val first = Runnable { checkMeraCareReady(view, holder, started) }
    holder.readinessCheck = first
    view.postDelayed(first, MERA_READY_POLL_MS)
}

private fun checkMeraCareReady(view: WebView, holder: MeraCareSceneHolder, started: Long) {
    if (holder.view !== view || holder.paused || holder.disposed || holder.failed) {
        holder.readinessCheck = null
        return
    }
    view.evaluateJavascript(MERA_READY_QUERY) { value ->
        if (holder.view !== view || holder.paused || holder.disposed || holder.failed) {
            holder.readinessCheck = null
            return@evaluateJavascript
        }
        val pageReady = value == "true"
        if (pageReady && !holder.pageFinished) return@evaluateJavascript
        if (pageReady && peekMeraForepawsScript().loaded) {
            holder.readinessCheck = null
            holder.installScene(view)
        } else {
            // The page is not ready yet, or its small forepaw asset is still loading.
            val next = Runnable { checkMeraCareReady(view, holder, started) }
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
 * Android 16 draws the rectangular care scene through HWUI's WebView GL functor, whose
 * unclipped-saveLayer path can dereference a null temporary SkSurface. A software layer on
 * that one WebView avoids the functor; the round no-drink avatar and other Android releases
 * keep hardware acceleration. This policy is reached only from the dedicated care scene
 * WebView, which exists only while the header has a drink.
 */
internal fun meraCareSceneUsesSoftwareLayer(sdkInt: Int): Boolean = sdkInt == 36

/**
 * Applies the local compatibility layer to a newly created care WebView before it loads the
 * page. Callers outside that scene must not invoke this for their round avatar.
 */
internal fun applyMeraCareSceneLayer(view: WebView, sdkInt: Int) {
    if (meraCareSceneUsesSoftwareLayer(sdkInt)) {
        view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    }
}

internal fun createMeraCareSceneWebView(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    holder: MeraCareSceneHolder,
): WebView {
    val view = WebView(context)
    val lifecycle = lifecycleOwner.lifecycle
    applyMeraAvatarWebViewSettings(view)
    applyMeraCareSceneLayer(view, Build.VERSION.SDK_INT)
    view.webViewClient = meraAvatarWebViewClient(
        onAvatarPageStarted = { webView, _ ->
            holder.resetPageState()
            holder.readinessCheck?.let { webView.removeCallbacks(it) }
            holder.readinessCheck = null
            webView.alpha = 0f
        },
        onAvatarPageFinished = { webView, _ ->
            holder.pageFinished = true
            if (!holder.paused) waitForMeraCareReady(webView, holder)
        },
        onAvatarRendererGone = { webView ->
            // A dead renderer cannot animate the scene; the composable falls back to the old
            // round avatar and the static Compose cup instead of showing a half-initialised page.
            holder.readinessCheck?.let { webView.removeCallbacks(it) }
            holder.readinessCheck = null
            holder.rendererGone()
        },
    )
    applyMeraAvatarWebChromePolicy(view)
    view.apply {
        val observer = LifecycleEventObserver { _, event ->
            runCatching {
                when (event) {
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_DESTROY -> {
                        holder.paused = true
                        holder.cancelFrameCheck()
                        holder.readinessCheck?.let { removeCallbacks(it) }
                        holder.readinessCheck = null
                        holder.syncState()
                        onPause()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        holder.paused = false
                        onResume()
                        if (holder.installed) {
                            holder.syncState()
                            holder.continueFrameCheck()
                        } else if (holder.pageFinished && !holder.installing) {
                            waitForMeraCareReady(this, holder)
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
        loadUrl(MERA_AVATAR_URL)
    }
    return view
}
