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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.ui.home.avatarDiscColor
import io.github.nanomuse.ui.pet.QuickPetScene
import kotlin.math.roundToInt

@Stable
internal class ChatQuickPetState(val portrait: GraphicsLayer) {
    private var coordinates: LayoutCoordinates? = null
    private var resumed = false
    var origin by mutableStateOf<QuickPetBounds?>(null)
        private set
    var avatarTaken by mutableStateOf(false)
        private set
    val capturePortrait: GraphicsLayer? get() = if (origin != null && !avatarTaken) portrait else null

    val onAvatarPositioned: (LayoutCoordinates) -> Unit = { coordinates = it }
    val onAvatarClick: () -> Unit = {
        if (resumed && origin == null) origin = currentAnchor()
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
    val state = remember(sessionId, owner, portrait) { ChatQuickPetState(portrait) }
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

private val QuickPetBounds.centerX: Float get() = left + width / 2f
private val QuickPetBounds.centerY: Float get() = top + height / 2f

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
                closeWithLive = phase == QuickPetPhase.Open && liveReady && !liveFailed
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
            val target = screen?.let { quickPetTarget(it.width, it.height) }
            val latestTarget by rememberUpdatedState(target)
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { at ->
                    val stage = latestTarget
                    if (phase == QuickPetPhase.Opening || phase == QuickPetPhase.Open) {
                        val occupied = if (stage != null && phase == QuickPetPhase.Opening) {
                            val start = viewport?.let { origin.relativeTo(it) }
                            start?.interpolateTo(stage, progress.value) ?: stage
                        } else stage
                        if (occupied == null || at.x < occupied.left || at.x > occupied.left + occupied.width ||
                            at.y < occupied.top || at.y > occupied.top + occupied.height
                        ) dismissModal()
                    }
                }
            })
            if (phase != QuickPetPhase.OpeningFullPage && state.avatarTaken && screen != null &&
                target != null && target.width >= 1f && target.height >= 1f
            ) {
                val from = origin.relativeTo(screen)
                val to = destination.relativeTo(screen)
                val returning = phase == QuickPetPhase.Closing
                val anchor: (Float) -> QuickPetBounds = { fraction ->
                    if (returning && returnStart > 0f) to.interpolateTo(from, fraction / returnStart) else from
                }
                // Keep the TextureView at a stable render size. Only its composed layer moves.
                // One representation is visible at a time; the live stage starts at centre only
                // after the flight and after TextureView reports a usable first frame.
                val retainLiveDuringReturn by remember(progress) {
                    derivedStateOf { progress.value > LIVE_RETURN_CUTOVER }
                }
                val useLive = liveReady && !liveFailed &&
                    (phase == QuickPetPhase.Open || returning && closeWithLive && retainLiveDuringReturn)
                val density = LocalDensity.current
                if (!liveFailed) {
                    QuickPetScene(
                        modifier = Modifier
                            .absoluteOffset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
                            .requiredSize(with(density) { target.width.toDp() }, with(density) { target.height.toDp() })
                            .testTag("nm_quick_pet_scene")
                            .graphicsLayer {
                                if (returning) {
                                    val fraction = progress.value
                                    val bounds = anchor(fraction).interpolateTo(target, fraction)
                                    scaleX = bounds.width / target.width
                                    scaleY = bounds.height / target.height
                                    translationX = bounds.centerX - target.centerX
                                    translationY = bounds.centerY - target.centerY
                                }
                            },
                        interactive = phase == QuickPetPhase.Open && useLive,
                        visible = useLive,
                        onFailure = { liveFailed = true },
                        onFirstFrame = { if (phase != QuickPetPhase.Closing) liveReady = true },
                    )
                }
                if (!useLive) {
                    QuickPetPortrait(state.portrait, anchor, target, progress)
                }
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

private const val LIVE_RETURN_CUTOVER = 0.38f

@Composable
private fun QuickPetPortrait(
    portrait: GraphicsLayer,
    anchor: (Float) -> QuickPetBounds,
    target: QuickPetBounds,
    progress: Animatable<Float, *>,
) {
    val plain = painterResource(R.drawable.mera_header_idle)
    val disc = avatarDiscColor()
    // The recorded header layer includes extra width for the cup, so the circular face is
    // its centred, height-sized square. Fade only its disc, not the person.
    val landing = target.copy(
        left = target.centerX - target.height / 2f,
        width = target.height,
    )
    Canvas(Modifier.fillMaxSize()) {
        val fraction = progress.value
        val box = anchor(fraction).interpolateTo(landing, fraction)
        if (fraction < 0.55f) {
            drawCircle(
                disc.copy(alpha = (1f - fraction / 0.55f).coerceIn(0f, 1f)),
                radius = box.height / 2f,
                center = Offset(box.centerX, box.centerY),
            )
        }
        if (portrait.size.height > 0) {
            val factor = box.height / portrait.size.height
            translate(box.centerX - portrait.size.width * factor / 2f, box.top) {
                scale(factor, factor, pivot = Offset.Zero) { drawLayer(portrait) }
            }
        } else {
            translate(box.left, box.top) { with(plain) { draw(Size(box.width, box.height)) } }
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
