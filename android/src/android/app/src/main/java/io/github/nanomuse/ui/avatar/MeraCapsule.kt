package io.github.nanomuse.ui.avatar

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredHeight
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.ui.home.MuseNamePill
import io.github.nanomuse.ui.home.PILL_AREA_HEIGHT
import io.github.nanomuse.ui.home.PILL_OVERLAP
import io.github.nanomuse.ui.home.pullUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val NORMAL_CAPSULE_SCALE = 1.13f
const val MERA_NORMAL_CAPSULE_SCALE: Float = NORMAL_CAPSULE_SCALE
internal const val WORKING_CAPSULE_SCALE = 2f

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
     * The first tap on the happy face spends the bubble and plays the shy reaction in place;
     * only a tap when idle opens the page. A stale happy/shy window expires on this same read.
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

/** The name pill rides up over the chin at rest and sits clear of the 2x working face. */
fun meraCapsuleOverlap(scale: Float): Dp = PILL_OVERLAP *
    ((WORKING_CAPSULE_SCALE - scale) / (WORKING_CAPSULE_SCALE - NORMAL_CAPSULE_SCALE)).coerceIn(0f, 1f)

/**
 * The header's Mera capsule. Only the face grows when the agent works; the name pill keeps its
 * size and normal text and moves below the enlarged face. A successfully finished run keeps its
 * happy face and bubble for at most [MERA_HAPPY_WINDOW_MS]; its first tap plays the shy reaction
 * in place, and only a later tap (or a tap after the window) opens the pet page through
 * [onAvatarClick]. A failed, timed-out or cancelled [runEnd] returns straight to idle.
 * [avatarVisible] stops frame work when the chat is kept alive under another tab.
 * [deferAvatarIdleMotion] holds the idle face during a scroll or IME transition.
 */
@Composable
fun MeraCapsule(
    mood: AgentMood,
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
    val careSipEnabled = meraSipEnabled(
        todayDrink = todayDrink,
        working = working,
        avatarVisible = avatarVisible,
        lifecycleResumed = lifecycleResumed,
        hasDisc = discSize != null,
    )
    fun guarded(open: (() -> Unit)?): (() -> Unit)? = open?.let { callback ->
        {
            if (!working) {
                // With the avatar hidden there is no bubble or shy face to show, so the work-end
                // reaction must not eat a tap that has no visual feedback.
                if (discSize == null) callback() else capsule.tap(callback)
            }
        }
    }
    val avatarDescription = if (onAvatarClick != null) {
        stringResource(R.string.nm_avatar_content_description)
    } else {
        null
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().zIndex(1f),
    ) {
        if (discSize != null) {
            // Fixed measurement slot (1.13x disc) so neither TopAppBar nor LazyColumn
            // remeasures on every frame of the capsule scale tween. Only placement and
            // graphicsLayer scale read `scale` below.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .requiredHeight(discSize * NORMAL_CAPSULE_SCALE)
                    .zIndex(1f),
                contentAlignment = Alignment.TopCenter,
            ) {
                // Place a rendered-disc-height box at the slot's top edge, just as the old
                // variable-height slot did. The face centre lands at 0.5 * scale * disc
                // (e.g. 1.0 * disc at working scale, above the pill at 2.0 * disc - overlap)
                // and MeraCelebration still measures against the rendered disc height.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .requiredHeight(discSize * scale),
                    contentAlignment = Alignment.Center,
                ) {
                    if (todayDrink != null) {
                        // With a drink the unified scene owns the resting cup, the original drawing
                        // paws and the sip, in a rectangular WebView around the same round disc.
                        MeraCareHeader(
                            mood = mood,
                            discSize = discSize,
                            scale = scale,
                            avatarState = visualState,
                            drink = todayDrink,
                            onClick = guarded(onAvatarClick),
                            contentDescription = avatarDescription,
                            avatarVisible = avatarVisible,
                            deferAvatarIdleMotion = deferAvatarIdleMotion,
                            sipRequested = careSipEnabled,
                            modifier = Modifier.matchParentSize(),
                        )
                    } else {
                        // No drink: keep the original round header path unchanged.
                        AgentAvatarDisc(
                            mood = mood,
                            discSize = discSize,
                            modifier = Modifier.graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            },
                            avatarState = visualState,
                            contentDescription = avatarDescription,
                            onClick = guarded(onAvatarClick),
                            avatarVisible = avatarVisible,
                            deferAvatarIdleMotion = deferAvatarIdleMotion,
                        )
                        MeraCelebration(
                            state = visualState,
                            discSize = discSize * scale,
                            sipBubble = false,
                        )
                    }
                }
            }
        } else {
            Spacer(Modifier.height(10.dp))
        }
        val pillBaseTop = if (discSize != null) discSize * NORMAL_CAPSULE_SCALE else 10.dp
        val pillTargetTop = if (discSize != null) {
            discSize * scale - meraCapsuleOverlap(scale)
        } else {
            10.dp
        }
        Box(
            modifier = Modifier
                .heightIn(min = PILL_AREA_HEIGHT)
                // Placement-only offset: the name pill lands on the exact pixel position of
                // the old layout for every scale, while measure/layout size never animates.
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val dy = (pillTargetTop - pillBaseTop).roundToPx()
                    layout(placeable.width, placeable.height) {
                        placeable.placeRelative(0, dy)
                    }
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            MuseNamePill(name, statusLine, statusColor, onClick = guarded(onNameClick ?: onAvatarClick))
        }
    }
}
