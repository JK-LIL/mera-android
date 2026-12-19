package io.github.nanomuse.ui.avatar

import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.openminis.app.R
import com.openminis.app.config.confirm.ConfigConfirmationGate
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.service.ToolOutcome
import kotlinx.coroutines.delay

/**
 * What the agent is doing. The header now draws Mera regardless of this value; the enum and
 * [rememberAgentMood] remain for existing callers and the older picture/clip flows.
 */
enum class AgentMood(@DrawableRes val drawable: Int, @RawRes val motion: Int?) {
    IDLE(R.drawable.nm_avatar_idle, R.raw.nm_motion_idle),
    WORKING(R.drawable.nm_avatar_working, R.raw.nm_motion_working),
    WAITING(R.drawable.nm_avatar_waiting, R.raw.nm_motion_waiting),
    HAPPY(R.drawable.nm_avatar_happy, R.raw.nm_motion_happy),
    ERROR(R.drawable.nm_avatar_error, null),
}

private const val HAPPY_AFTERGLOW_MS = 3_000L
private const val ERROR_AFTERGLOW_MS = 4_000L

/**
 * How a run ended. The header's afterglow and the Mera capsule share this classification: a
 * normal reply is [Completed] even when it used no tools, a failed/timed-out run is [Failed],
 * and a Stop is [Cancelled] (quiet, and takes precedence over an accompanying error).
 */
enum class AgentRunEnd { Completed, Failed, Cancelled }

/** The single reading of the existing mood rules, used by the afterglow and the capsule. */
internal fun agentRunEnd(outcome: ToolOutcome?, error: String?): AgentRunEnd = when {
    outcome == ToolOutcome.Cancelled -> AgentRunEnd.Cancelled
    error != null || outcome == ToolOutcome.Error || outcome == ToolOutcome.Timeout -> AgentRunEnd.Failed
    else -> AgentRunEnd.Completed
}

/**
 * The outcome of the run that just stopped. A session-scoped entry is reset by the new run's
 * setActive(), so a no-tool reply reads Unknown rather than the previous turn's result. The
 * global outcome is only the fallback for the legacy `sessionId == null` callers.
 */
internal fun agentRunOutcome(sessionId: String?): ToolOutcome? =
    if (sessionId == null) {
        SessionActivityTracker.lastToolOutcome.value
    } else {
        SessionActivityTracker.sessionTools.value[sessionId]?.lastOutcome
    }

/** The header's mood plus the outcome the capsule needs at the same work→idle edge. */
internal data class AgentMoodState(val mood: AgentMood, val runEnd: AgentRunEnd)

/**
 * The mood of the chat header, derived from the session's own streaming flag and the app-wide
 * "it needs you" gates. Nothing here is new state: waiting comes from the permission and config
 * confirmation queues, working from [isStreaming], and the short smile / wince after a turn ends
 * is the only thing remembered locally.
 */
@Composable
fun rememberAgentMood(isStreaming: Boolean, error: String?, sessionId: String? = null): AgentMood =
    rememberAgentMoodState(isStreaming, error, sessionId).mood

/**
 * The same mood together with the run-end result. [runSessionId] scopes the tracker outcome
 * independently of [sessionId], whose null value keeps the home header's older global "needs you"
 * waiting state intact.
 */
@Composable
internal fun rememberAgentMoodState(
    isStreaming: Boolean,
    error: String?,
    sessionId: String? = null,
    runSessionId: String? = sessionId,
): AgentMoodState {
    val pendingPermission by OffloadPermissionManager.pendingRequest.collectAsState()
    val pendingAndroidPermission by OffloadPermissionManager.pendingAndroidPermission.collectAsState()
    val pendingSettingsGate by OffloadPermissionManager.pendingSettingsGate.collectAsState()
    val pendingConfig by ConfigConfirmationGate.pending.collectAsState()
    val pendingRiskRaw by io.github.nanomuse.guard.RiskGate.pending.collectAsState()
    val pendingRisk = pendingRiskRaw?.takeIf { sessionId == null || it.sessionId == sessionId }
    val globalWaiting = (sessionId == null || isStreaming) && (
        pendingPermission != null || pendingAndroidPermission != null ||
            pendingSettingsGate != null || pendingConfig != null
        )
    val waiting = globalWaiting || pendingRisk != null

    // Re-read the actual tracker at the stop edge; nothing sticky is copied into this state.
    val runEnd = if (isStreaming) AgentRunEnd.Completed else agentRunEnd(agentRunOutcome(runSessionId), error)

    var afterglow by remember(sessionId) { mutableStateOf<AgentMood?>(null) }
    var previousStreaming by remember(sessionId) { mutableStateOf(isStreaming) }
    LaunchedEffect(isStreaming, sessionId, runSessionId) {
        if (isStreaming) {
            // A fresh run must not inherit an unfinished afterglow from the previous stop.
            afterglow = null
        } else if (previousStreaming) {
            // A run the user stopped ends quietly: no smile, no wince.
            if (runEnd != AgentRunEnd.Cancelled) {
                afterglow = if (runEnd == AgentRunEnd.Failed) AgentMood.ERROR else AgentMood.HAPPY
                delay(if (runEnd == AgentRunEnd.Failed) ERROR_AFTERGLOW_MS else HAPPY_AFTERGLOW_MS)
                afterglow = null
            }
        }
        previousStreaming = isStreaming
    }

    // Drawing a new face is work too (the chat's "change your avatar" flow).
    val avatarStage by io.github.nanomuse.avatar.AvatarFlow.stage.collectAsState()
    val avatarSlots by io.github.nanomuse.avatar.AvatarStudio.slots.collectAsState()
    val drawing = (sessionId == null || isStreaming) && (
        avatarStage is io.github.nanomuse.avatar.AvatarFlow.Stage.Finalizing ||
            (avatarStage is io.github.nanomuse.avatar.AvatarFlow.Stage.Choosing && avatarSlots.any { it is io.github.nanomuse.avatar.AvatarStudio.Slot.Loading })
        )

    val mood = when {
        waiting -> AgentMood.WAITING
        isStreaming || drawing -> AgentMood.WORKING
        else -> afterglow ?: AgentMood.IDLE
    }
    return AgentMoodState(mood, runEnd)
}

/**
 * Mera at [size], clipped to a circle. The old per-mood dragon, custom picture sets and looping
 * clips stay in the store for existing flows, but the character on the header and profile page
 * is now the offline Mera page. [mood] and [onClick] keep their existing call sites intact.
 */
@Composable
fun AgentAvatar(
    mood: AgentMood,
    size: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    avatarState: MeraAvatarVisualState = MeraAvatarVisualState.IDLE,
    onClick: (() -> Unit)? = null,
    avatarVisible: Boolean = true,
    deferAvatarIdleMotion: Boolean = false,
) {
    MeraAvatar(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(io.github.nanomuse.ui.home.avatarDiscColor()),
        contentDescription = contentDescription,
        avatarState = avatarState,
        onClick = onClick,
        avatarVisible = avatarVisible,
        deferAvatarIdleMotion = deferAvatarIdleMotion,
    )
}

/**
 * Mera on the pale disc both headers and the profile page show. The disc owns the circle and
 * background; [AgentAvatar] supplies the transparent character view inside it.
 */
@Composable
fun AgentAvatarDisc(
    mood: AgentMood,
    discSize: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    avatarState: MeraAvatarVisualState = MeraAvatarVisualState.IDLE,
    onClick: (() -> Unit)? = null,
    avatarVisible: Boolean = true,
    deferAvatarIdleMotion: Boolean = false,
) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier
            .size(discSize)
            .clip(CircleShape)
            .background(io.github.nanomuse.ui.home.avatarDiscColor()),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        AgentAvatar(
            mood = mood,
            size = discSize,
            contentDescription = contentDescription,
            avatarState = avatarState,
            onClick = onClick,
            avatarVisible = avatarVisible,
            deferAvatarIdleMotion = deferAvatarIdleMotion,
        )
    }
}

/**
 * A muted, looping MP4 on a [android.view.TextureView] — the platform player, no extra
 * dependency; the clips are small H.264 files the video model made. Transparent until the first
 * frame renders, paused while the app is in the background, released with the surface.
 */
@Composable
internal fun LoopingClip(key: String, modifier: Modifier = Modifier, open: (android.media.MediaPlayer) -> Unit) {
    var ready by remember(key) { mutableStateOf(false) }
    val player = remember(key) { android.media.MediaPlayer() }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(key) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            runCatching {
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> if (player.isPlaying) player.pause()
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> if (ready && !player.isPlaying) player.start()
                    else -> {}
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            runCatching { player.release() }
        }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.view.TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                        runCatching {
                            player.reset()
                            open(player)
                            player.setSurface(android.view.Surface(surface))
                            player.isLooping = true
                            player.setVolume(0f, 0f)
                            player.setVideoScalingMode(android.media.MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                            player.setOnPreparedListener { it.start() }
                            player.setOnInfoListener { _, what, _ ->
                                if (what == android.media.MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) ready = true
                                false
                            }
                            player.setOnErrorListener { _, _, _ -> true }
                            player.prepareAsync()
                        }
                    }
                    override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {}
                    override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
                    override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                        runCatching { player.setSurface(null) }
                        return true
                    }
                }
            }
        },
        modifier = modifier.graphicsLayer { alpha = if (ready) 1f else 0f },
    )
}
