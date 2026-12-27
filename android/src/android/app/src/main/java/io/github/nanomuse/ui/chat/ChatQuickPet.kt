package io.github.nanomuse.ui.chat

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.care.artRes
import io.github.nanomuse.ui.avatar.MeraAvatarTransitionCapture
import io.github.nanomuse.ui.avatar.MeraPortraitEyes
import io.github.nanomuse.ui.home.avatarDiscColor
import io.github.nanomuse.ui.pet.MeraPetTouchGeometry
import io.github.nanomuse.ui.pet.QuickPetScene
import kotlin.math.roundToInt

@Stable
internal class ChatQuickPetState(val capturePortrait: MeraAvatarTransitionCapture) {
    private var coordinates: LayoutCoordinates? = null
    private var resumed = false
    var origin by mutableStateOf<QuickPetBounds?>(null)
        private set
    var avatarTaken by mutableStateOf(false)
        private set
    val transitionCapture: MeraAvatarTransitionCapture? get() = if (origin != null && !avatarTaken) capturePortrait else null

    val onAvatarPositioned: (LayoutCoordinates) -> Unit = { coordinates = it }
    val onAvatarClick: () -> Unit = {
        if (resumed && origin == null) {
            capturePortrait.recorded = false
            origin = currentAnchor()
        }
    }

    fun currentAnchor(): QuickPetBounds? = coordinates?.screenBounds()

    fun takeAvatar() {
        if (origin != null) avatarTaken = true
    }

    fun setResumed(value: Boolean) {
        resumed = value
        if (!value) clear()
    }

    fun clear() {
        avatarTaken = false
        origin = null
    }
}

@Composable
internal fun rememberChatQuickPet(sessionId: String): ChatQuickPetState {
    val owner = LocalLifecycleOwner.current
    val portrait = rememberGraphicsLayer()
    val capture = remember(portrait) { MeraAvatarTransitionCapture(portrait) }
    val state = remember(sessionId, owner, capture) { ChatQuickPetState(capture) }
    DisposableEffect(owner, state) {
        val observer = LifecycleEventObserver { _, _ ->
            state.setResumed(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        state.setResumed(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            state.setResumed(false)
        }
    }
    return state
}

private fun LayoutCoordinates.screenBounds(): QuickPetBounds? {
    if (!isAttached || size.width <= 0 || size.height <= 0) return null
    // Both a pane inside the Activity and the edge-to-edge Dialog resolve into the same
    // physical screen coordinates, including the capsule's working scale and any insets.
    val start = localToScreen(Offset.Zero)
    val end = localToScreen(Offset(size.width.toFloat(), size.height.toFloat()))
    if (!start.x.isFinite() || !start.y.isFinite() || !end.x.isFinite() || !end.y.isFinite()) return null
    if (end.x <= start.x || end.y <= start.y) return null
    return QuickPetBounds(start.x, start.y, end.x - start.x, end.y - start.y)
}

private fun QuickPetBounds.relativeTo(viewport: QuickPetBounds): QuickPetBounds =
    copy(left = left - viewport.left, top = top - viewport.top)

private enum class QuickPetPhase { Opening, Open, Closing, OpeningFullPage }

@Composable
internal fun ChatQuickPetDialog(state: ChatQuickPetState, onOpenFull: () -> Unit) {
    val origin = state.origin ?: return
    val navigate by rememberUpdatedState(onOpenFull)
    val progress = remember(state) { Animatable(0f) }
    var phase by remember(state) { mutableStateOf(QuickPetPhase.Opening) }
    var viewport by remember(state) { mutableStateOf<QuickPetBounds?>(null) }
    var destination by remember(state) { mutableStateOf(origin) }
    var liveReady by remember(state) { mutableStateOf(false) }
    var liveFailed by remember(state) { mutableStateOf(false) }
    var closeWithLive by remember(state) { mutableStateOf(false) }
    var returnStart by remember(state) { mutableStateOf(1f) }
    val dismissModal = {
        when (phase) {
            QuickPetPhase.OpeningFullPage -> state.clear()
            QuickPetPhase.Closing -> Unit
            QuickPetPhase.Opening, QuickPetPhase.Open -> {
                destination = state.currentAnchor() ?: origin
                returnStart = progress.value
                closeWithLive = liveReady && !liveFailed
                phase = QuickPetPhase.Closing
            }
        }
    }
    Dialog(
        onDismissRequest = dismissModal,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ConfigureQuickPetWindow()
        val title = stringResource(R.string.nm_quick_pet_title)
        val dismissLabel = stringResource(R.string.nm_quick_pet_close)
        val openFullLabel = stringResource(R.string.nm_quick_pet_full)
        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned { viewport = it.screenBounds() }
                .drawBehind { drawRect(Color.Black.copy(alpha = 0.28f * progress.value)) }
                .testTag("nm_quick_pet_layer")
                .semantics {
                    paneTitle = title
                    dismiss(dismissLabel) { dismissModal(); true }
                },
        ) {
            val screen = viewport
            LaunchedEffect(phase, screen != null) {
                when (phase) {
                    QuickPetPhase.Opening -> if (screen != null) {
                        // Let the header record a draw before the modal takes over its pixels.
                        withFrameNanos { }
                        withFrameNanos { }
                        state.takeAvatar()
                        progress.animateTo(1f, tween(QUICK_PET_OPEN_MS, easing = FastOutSlowInEasing))
                        phase = QuickPetPhase.Open
                    }
                    QuickPetPhase.Open -> Unit
                    QuickPetPhase.Closing -> {
                        val remaining = (QUICK_PET_CLOSE_MS * progress.value).roundToInt()
                        progress.animateTo(0f, tween(remaining, easing = FastOutSlowInEasing))
                        state.clear()
                    }
                    QuickPetPhase.OpeningFullPage -> {
                        // The stage has left this composition. Keep the modal consuming input during
                        // handoff, so a Back or lifecycle loss can still cancel navigation.
                        withFrameNanos { }
                        if (state.origin != null) {
                            state.clear()
                            navigate()
                        }
                    }
                }
            }
            val target = remember(screen) {
                screen?.let { quickPetTarget(it.width, it.height) }?.let {
                    QuickPetBounds(
                        it.left.roundToInt().toFloat(), it.top.roundToInt().toFloat(),
                        it.width.roundToInt().toFloat(), it.height.roundToInt().toFloat(),
                    )
                }?.takeIf { it.width >= 1f && it.height >= 1f }
            }
            val camera = remember(target) {
                target?.let { MeraPetTouchGeometry.forNative(it.width.toInt(), it.height.toInt()) }
                    ?.let(::QuickPetCamera)
            }
            val occupiedBounds by rememberUpdatedState<(Float) -> QuickPetBounds?>({ fraction ->
                val start = screen?.let { origin.relativeTo(it) }
                when {
                    !state.avatarTaken -> start
                    start != null && target != null && camera != null ->
                        quickPetSceneBounds(start, target, fraction, state.capturePortrait.eyes.inAvatar(start), camera.eyes)
                    else -> target
                }
            })
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { at ->
                    if (phase == QuickPetPhase.Opening || phase == QuickPetPhase.Open) {
                        val occupied = occupiedBounds(progress.value)
                        if (occupied == null || at.x < occupied.left || at.x > occupied.left + occupied.width ||
                            at.y < occupied.top || at.y > occupied.top + occupied.height
                        ) dismissModal()
                    }
                }
            })
            if (phase != QuickPetPhase.OpeningFullPage && state.avatarTaken && screen != null &&
                target != null && camera != null
            ) {
                val from = origin.relativeTo(screen)
                val to = destination.relativeTo(screen)
                val returning = phase == QuickPetPhase.Closing
                val anchor: (Float) -> QuickPetBounds = { fraction ->
                    if (returning && returnStart > 0f) to.interpolateTo(from, fraction / returnStart) else from
                }
                val nativeEligible = quickPetUsesNativeFrame(liveReady, liveFailed, returning, closeWithLive)
                QuickPetFlight(
                    capture = state.capturePortrait,
                    camera = camera,
                    target = target,
                    anchor = anchor,
                    progress = progress,
                    useLive = nativeEligible,
                    failed = liveFailed,
                    interactive = phase == QuickPetPhase.Open && nativeEligible,
                    onFailure = { liveFailed = true },
                    onFirstFrame = { liveReady = true },
                )
            }
            if (phase == QuickPetPhase.Open) {
                IconButton(
                    onClick = {
                        if (phase == QuickPetPhase.Open) phase = QuickPetPhase.OpeningFullPage
                    },
                    modifier = Modifier.align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = 2.dp, end = 6.dp)
                        .testTag("nm_quick_pet_full"),
                ) {
                    Icon(Icons.Filled.OpenInFull, contentDescription = openFullLabel, tint = Color.White)
                }
            }
        }
    }
}

// Native QA frame 0: 768 x 1278 at scale .830429 and translation (.895185, 250.358978).
// The cup-free WebP uses the original pixels from (0, 300) to (768, 970).
private class QuickPetCamera(camera: MeraPetTouchGeometry) {
    private val ratio = (camera.scale / .830429).toFloat()
    val still = QuickPetBounds(
        camera.translateX.toFloat() - .895185f * ratio,
        camera.translateY.toFloat() + 49.641022f * ratio,
        768f * ratio,
        670f * ratio,
    )
    val eyes = QuickPetBounds(still.left + 211f * ratio, still.top + 331f * ratio, 186f * ratio, 0f)
    private val cupSize = (200.0 * camera.scale).roundToInt().coerceAtLeast(1).toFloat()
    val cup = QuickPetCupPose(
        (camera.translateX + 588.0 * camera.scale).toFloat() + cupSize / 2f,
        (camera.translateY + 620.0 * camera.scale).toFloat() + cupSize / 2f,
        cupSize,
    )
}

private fun MeraPortraitEyes.inAvatar(bounds: QuickPetBounds): QuickPetBounds = QuickPetBounds(
    (bounds.width - bounds.height) / 2f + leftX * bounds.height,
    y * bounds.height,
    width * bounds.height,
    0f,
)

@Composable
private fun QuickPetFlight(
    capture: MeraAvatarTransitionCapture,
    camera: QuickPetCamera,
    target: QuickPetBounds,
    anchor: (Float) -> QuickPetBounds,
    progress: Animatable<Float, *>,
    useLive: Boolean,
    failed: Boolean,
    interactive: Boolean,
    onFailure: () -> Unit,
    onFirstFrame: () -> Unit,
) {
    val handoff = remember { Animatable(0f) }
    LaunchedEffect(useLive) {
        if (useLive) handoff.animateTo(1f, tween(48)) else handoff.snapTo(0f)
    }
    val density = LocalDensity.current
    val still = painterResource(R.drawable.mera_quick_pet_idle)
    val plain = painterResource(R.drawable.mera_header_idle)
    val disc = avatarDiscColor()
    val drink = MeraCare.state().todayDrink
    val cup = if (drink == null) null else ImageBitmap.imageResource(drink.artRes)
    fun bounds(p: Float): QuickPetBounds {
        val from = anchor(p)
        return quickPetSceneBounds(from, target, p, capture.eyes.inAvatar(from), camera.eyes)
    }
    fun liveAlpha(mix: Float): Float = if (useLive) mix * handoff.value else 0f

    Box(
        Modifier.absoluteOffset { IntOffset(target.left.toInt(), target.top.toInt()) }
            .requiredSize(with(density) { target.width.toDp() }, with(density) { target.height.toDp() })
            .graphicsLayer {
                val scene = bounds(progress.value)
                scaleX = scene.width / target.width
                scaleY = scaleX
                translationX = scene.centerX - target.centerX
                translationY = scene.centerY - target.centerY
            }
            .testTag("nm_quick_pet_scene"),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val mix = quickPetHandoffMix(progress.value)
            val live = liveAlpha(mix)
            // Native is drawn above the still. Maintain the scene's opacity during their overlap.
            val alpha = if (live < 1f) ((mix - live) / (1f - live)).coerceIn(0f, 1f) else 0f
            if (alpha > 0f) translate(camera.still.left, camera.still.top) {
                with(still) { draw(Size(camera.still.width, camera.still.height), alpha = alpha) }
            }
        }
        if (!failed) QuickPetScene(
            modifier = Modifier.matchParentSize(),
            interactive = interactive,
            transitionAlpha = { liveAlpha(quickPetHandoffMix(progress.value)) },
            onFailure = onFailure,
            onFirstFrame = onFirstFrame,
        )
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        val mix = quickPetHandoffMix(p)
        val scene = bounds(p)
        val sceneScale = scene.width / target.width
        val eye = capture.eyes
        val diameter = camera.eyes.width * sceneScale / eye.width
        val left = scene.left + camera.eyes.centerX * sceneScale - eye.centerX * diameter
        val top = scene.top + camera.eyes.centerY * sceneScale - eye.y * diameter
        val portrait = capture.portrait
        val hasPortrait = capture.recorded && portrait.size.height > 0
        val factor = if (hasPortrait) diameter / portrait.size.height else 1f
        val portraitLeft = if (hasPortrait) left + (diameter - portrait.size.width * factor) / 2f else left
        if (mix < 1f) {
            val alpha = 1f - mix
            drawCircle(disc.copy(alpha = alpha), radius = diameter / 2f, center = Offset(left + diameter / 2f, top + diameter / 2f))
            if (hasPortrait) {
                portrait.alpha = alpha
                translate(portraitLeft, top) {
                    scale(factor, factor, pivot = Offset.Zero) { drawLayer(portrait) }
                }
            } else {
                translate(left, top) { with(plain) { draw(Size(diameter, diameter), alpha = alpha) } }
            }
        }
        if (cup != null) {
            val stageCup = camera.cup.transform(scene.left, scene.top, sceneScale)
            val headerCup = capture.cupPose?.takeIf { hasPortrait }
                ?.transform(portraitLeft, top, factor)
            val pose = if (headerCup != null) headerCup.interpolateTo(stageCup, mix) else stageCup
            val edge = pose.size.roundToInt().coerceAtLeast(1)
            rotate(pose.angle, Offset(pose.x, pose.y)) {
                translate(pose.x - pose.size / 2f, pose.y - pose.size / 2f) {
                    drawImage(cup, dstSize = IntSize(edge, edge), alpha = if (headerCup != null) 1f else mix)
                }
            }
        }
    }
}

@Composable
private fun ConfigureQuickPetWindow() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) {
            // Android delivers touches/back solely to this window. Sitting above the IME avoids
            // stealing the editor's text or explicitly clearing focus when the avatar is tapped.
            window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0f)
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            window.setWindowAnimations(0)
            window.setGravity(Gravity.CENTER)
            window.attributes = window.attributes.apply {
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        onDispose { }
    }
}
