package io.github.nanomuse.ui.avatar

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.ui.home.MuseNamePill
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The finished face and its bubble stay for this long, measured on the real-time clock. */
internal const val MERA_HAPPY_WINDOW_MS = 60_000L

/** How long the shy reaction (and its single particle burst) plays before another tap can open. */
internal const val MERA_SHY_PLAYBACK_MS = 1_700L

enum class MeraAvatarVisualState(val jsName: String) {
    IDLE("idle"), WORKING("working"), HAPPY("happy"), SHY("shy"),
}

// The main chat remains composed behind other tabs. Side conversations have their own run.
private val mainCapsule: CapsuleState by lazy { CapsuleState() }

/**
 * One capsule's visual lifecycle. Every successful work completion gets a fresh
 * [MERA_HAPPY_WINDOW_MS] window and every happy first tap a fresh [MERA_SHY_PLAYBACK_MS]
 * playback; a failed, timed-out or cancelled run ends quietly in idle instead. A generation
 * ticket retires any older coroutine so a late tick or a new work run cannot overwrite the
 * current reaction. Expiry is compared against [now] (the elapsed-realtime clock), so a phone
 * that slept through the window still treats the next tap as idle instead of eating it.
 */
internal class CapsuleState(
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var state by mutableStateOf(MeraAvatarVisualState.IDLE)
        private set
    private var expiry: Job? = null
    private var expiryGeneration = 0L
    private var deadline = 0L
    private var closed = false

    /**
     * Called once per composition frame (and again behind other tabs). Only a transition into
     * WORKING clears timers; repeated reports from other headers cannot extend a window or
     * replay a reaction. The [runEnd] is consulted only on the WORKING → idle edge, so a stale
     * report arriving after another header already finished this work is ignored.
     */
    fun observeWorking(working: Boolean, runEnd: AgentRunEnd = AgentRunEnd.Completed) {
        if (closed) return
        if (working) {
            if (state != MeraAvatarVisualState.WORKING) {
                invalidateExpiry()
                state = MeraAvatarVisualState.WORKING
            }
            return
        }
        when (state) {
            MeraAvatarVisualState.WORKING -> {
                if (runEnd == AgentRunEnd.Completed) {
                    state = MeraAvatarVisualState.HAPPY
                    armExpiry(MERA_HAPPY_WINDOW_MS)
                } else {
                    invalidateExpiry()
                    state = MeraAvatarVisualState.IDLE
                }
            }
            MeraAvatarVisualState.HAPPY, MeraAvatarVisualState.SHY -> refreshExpiry(reschedule = false)
            MeraAvatarVisualState.IDLE -> Unit
        }
    }

    /**
     * Acknowledging the happy state plays the shy reaction in place. A stale happy or shy
     * window expires on this same read before dispatching an idle action.
     */
    fun tap(open: () -> Unit) {
        if (closed) return
        refreshExpiry(reschedule = false)
        when (state) {
            MeraAvatarVisualState.IDLE -> open()
            MeraAvatarVisualState.HAPPY -> {
                state = MeraAvatarVisualState.SHY
                armExpiry(MERA_SHY_PLAYBACK_MS)
            }
            MeraAvatarVisualState.WORKING, MeraAvatarVisualState.SHY -> Unit
        }
    }

    /** Only the name acknowledges a finish; an old receipt callback can never navigate. */
    fun tapName(receiptShown: Boolean, open: () -> Unit) {
        if (receiptShown) {
            // Reuse the original HAPPY → SHY reaction and its one-shot playback guard.
            // Even if this callback outlives the happy deadline, it must not open a page.
            tap { }
        } else {
            openWhenIdle(open)
        }
    }

    /** Non-chat faces keep their idle navigation, but never spend the name's receipt. */
    fun tapAvatar(open: () -> Unit) = openWhenIdle(open)

    private fun openWhenIdle(open: () -> Unit) {
        if (closed) return
        refreshExpiry(reschedule = false)
        if (state == MeraAvatarVisualState.IDLE) open()
    }

    /**
     * Re-check the real-time deadline. On resume, re-arm a live window for the time left:
     * coroutine delays count uptime, which stops during deep sleep. A recomposition or tap
     * only checks the deadline. The deadline itself never moves.
     */
    fun refreshExpiry(reschedule: Boolean = true) {
        if (closed) return
        val current = state
        if (current != MeraAvatarVisualState.HAPPY && current != MeraAvatarVisualState.SHY) return
        if (now() >= deadline) {
            invalidateExpiry()
            state = MeraAvatarVisualState.IDLE
        } else if (reschedule) {
            scheduleExpiry()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        invalidateExpiry()
        timerScope.cancel()
    }

    private fun armExpiry(windowMs: Long) {
        deadline = now() + windowMs
        scheduleExpiry()
    }

    /** Start a fresh coroutine for the current deadline; callers never change the deadline. */
    private fun scheduleExpiry() {
        expiry?.cancel()
        val ticket = ++expiryGeneration
        expiry = timerScope.launch {
            while (true) {
                val remaining = deadline - now()
                if (remaining <= 0L) break
                delay(remaining)
            }
            if (closed || ticket != expiryGeneration) return@launch
            val current = state
            if (current == MeraAvatarVisualState.HAPPY || current == MeraAvatarVisualState.SHY) {
                expiry = null
                deadline = 0L
                state = MeraAvatarVisualState.IDLE
            }
        }
    }

    private fun invalidateExpiry() {
        expiryGeneration += 1
        expiry?.cancel()
        expiry = null
        deadline = 0L
    }
}

@Composable
fun meraCapsuleScale(working: Boolean): Float {
    val scale by animateFloatAsState(
        targetValue = if (working) WORKING_CAPSULE_SCALE else NORMAL_CAPSULE_SCALE,
        animationSpec = tween(if (working) 300 else 260),
        label = "meraCapsuleScale",
    )
    return scale
}

/**
 * The header's Mera capsule. Only the face grows when the agent works; the name pill keeps its
 * size and moves below the enlarged face. A successful finish replaces the name and status with
 * a receipt for at most [MERA_HAPPY_WINDOW_MS]. Tapping that name plays the existing shy reaction;
 * repeated taps during playback cannot navigate or replay it. Chat faces still open quick
 * interaction without spending the receipt. A failed or cancelled [runEnd] returns to idle.
 * [avatarVisible] stops frame work when the chat is kept alive under another tab.
 * [deferAvatarIdleMotion] holds the idle face during a scroll or IME transition.
 */
@Composable
internal fun MeraCapsule(
    @Suppress("UNUSED_PARAMETER") mood: AgentMood,
    discSize: Dp?,
    name: String,
    statusLine: String?,
    statusColor: Color,
    working: Boolean,
    onAvatarClick: (() -> Unit)?,
    onNameClick: (() -> Unit)? = onAvatarClick,
    modifier: Modifier = Modifier,
    mainChat: Boolean = true,
    scale: Float = meraCapsuleScale(working),
    runEnd: AgentRunEnd = AgentRunEnd.Completed,
    avatarVisible: Boolean = true,
    deferAvatarIdleMotion: Boolean = false,
    // Only chat opts into the shared avatar transition; ordinary headers keep their tap guard.
    avatarTransitionCapture: MeraAvatarTransitionCapture? = null,
    avatarTransitionActive: Boolean = false,
    onAvatarPositioned: ((LayoutCoordinates) -> Unit)? = null,
    avatarClickDescription: String? = null,
) {
    val capsule = if (mainChat) mainCapsule else remember { CapsuleState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var lifecycleResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner, capsule) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) capsule.refreshExpiry()
            lifecycleResumed =
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // The side-chat capsule belongs to this composition, not to the lifecycle owner: a new
    // owner (rotation) must keep using the same state after the observer re-registers.
    DisposableEffect(capsule) {
        onDispose { if (!mainChat) capsule.close() }
    }
    SideEffect { capsule.observeWorking(working, runEnd) }
    val visualState = if (working) MeraAvatarVisualState.WORKING else capsule.state
    // The care record is read even in a retained/hidden header so its presentation follows
    // midnight and serve changes; only the visible, resumed header's work schedules a sip.
    val todayDrink = MeraCare.state().todayDrink
    val receiptShown = !working && discSize != null && visualState == MeraAvatarVisualState.HAPPY
    val receipt = if (receiptShown) stringResource(R.string.nm_mera_task_received) else null
    val nameRoute = onNameClick ?: onAvatarClick
    val nameClick: (() -> Unit)? = if (working || (nameRoute == null && !receiptShown)) null else {
        {
            if (discSize == null) nameRoute?.invoke()
            else capsule.tapName(receiptShown) { nameRoute?.invoke() }
        }
    }
    fun guardedAvatar(open: (() -> Unit)?): (() -> Unit)? = open?.let { callback ->
        { if (!working) capsule.tapAvatar(callback) }
    }
    val discClick = when {
        avatarTransitionActive -> null
        onAvatarPositioned != null -> onAvatarClick
        else -> guardedAvatar(onAvatarClick)
    }
    val avatarDescription = if (discClick != null) {
        avatarClickDescription ?: stringResource(R.string.nm_avatar_content_description)
    } else {
        null
    }

    Layout(
        modifier = modifier.fillMaxWidth().zIndex(1f),
        content = {
            if (discSize != null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    MeraChatAvatarHeader(
                        discSize = discSize,
                        scale = scale,
                        state = visualState,
                        drink = todayDrink,
                        onClick = discClick,
                        contentDescription = avatarDescription,
                        avatarVisible = avatarVisible,
                        deferIdleMotion = deferAvatarIdleMotion,
                        lifecycleResumed = lifecycleResumed,
                        modifier = Modifier.matchParentSize(),
                        transitionCapture = avatarTransitionCapture,
                        transitionOwnsAvatar = avatarTransitionActive,
                        onDiscPositioned = onAvatarPositioned,
                    )
                }
            }
            MuseNamePill(
                name = receipt ?: name,
                statusLine = if (receiptShown) null else statusLine,
                statusColor = statusColor,
                onClick = nameClick,
                onClickLabel = if (receiptShown) stringResource(R.string.nm_mera_task_receive_action) else null,
            )
        },
    ) { measurables, constraints ->
        val reservedPillTop = meraCapsuleReservedPillTop(discSize, working, scale).roundToPx()
        val pillConstraints = constraints.copy(
            minWidth = 0,
            minHeight = 0,
            maxHeight = if (constraints.hasBoundedHeight) {
                (constraints.maxHeight - reservedPillTop).coerceAtLeast(0)
            } else {
                constraints.maxHeight
            },
        )
        val pill = measurables.last().measure(pillConstraints)
        val height = constraints.constrainHeight(maxOf(
            meraCapsuleHeight(discSize, working, scale).roundToPx(),
            reservedPillTop + pill.height,
        ))
        val disc = discSize?.let {
            val diameter = (it * scale).roundToPx().coerceIn(0, height)
            measurables.first().measure(constraints.copy(minHeight = diameter, maxHeight = diameter))
        }
        val width = constraints.constrainWidth(maxOf(disc?.width ?: 0, pill.width))
        // Both children stay inside the capsule's hit bounds. Only the disc's size and the
        // pill's placement animate; the height seen by the bar and transcript is discrete.
        val pillTop = meraCapsulePillTop(discSize, scale).roundToPx().coerceIn(0, height - pill.height)
        layout(width, height) {
            disc?.placeRelative((width - disc.width) / 2, 0)
            pill.placeRelative((width - pill.width) / 2, pillTop)
        }
    }
}
