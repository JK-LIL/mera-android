package io.github.nanomuse.ui.avatar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.openminis.app.R
import io.github.nanomuse.ui.home.MuseNamePill
import io.github.nanomuse.ui.home.PILL_AREA_HEIGHT
import io.github.nanomuse.ui.home.PILL_OVERLAP
import io.github.nanomuse.ui.home.pullUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val NORMAL_CAPSULE_SCALE = 1.13f
private const val WORKING_CAPSULE_SCALE = 2f

enum class MeraAvatarVisualState(val jsName: String) {
    IDLE("idle"), WORKING("working"), HAPPY("happy"), SHY("shy"),
}

// The main chat remains composed behind other tabs. Side conversations have their own run.
private val mainCapsule = CapsuleState()

private class CapsuleState {
    var state by mutableStateOf(MeraAvatarVisualState.IDLE)
        private set
    private var settle: Job? = null

    fun observeWorking(working: Boolean) {
        if (working) {
            settle?.cancel()
            settle = null
            state = MeraAvatarVisualState.WORKING
        } else if (state == MeraAvatarVisualState.WORKING) {
            state = MeraAvatarVisualState.HAPPY
        }
    }

    fun tap(open: () -> Unit) {
        when (state) {
            MeraAvatarVisualState.IDLE -> open()
            MeraAvatarVisualState.HAPPY -> {
                state = MeraAvatarVisualState.SHY
                settle = CoroutineScope(Dispatchers.Main.immediate).launch {
                    delay(1_700L)
                    state = MeraAvatarVisualState.IDLE
                }
            }
            MeraAvatarVisualState.WORKING, MeraAvatarVisualState.SHY -> Unit
        }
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
 * size and normal text and moves below the enlarged face.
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
) {
    val capsule = if (mainChat) mainCapsule else remember { CapsuleState() }
    SideEffect { capsule.observeWorking(working) }
    fun guarded(open: (() -> Unit)?): (() -> Unit)? = open?.let {
        { if (!working) capsule.tap(it) }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.zIndex(1f),
    ) {
        if (discSize != null) {
            // Reserve the scaled footprint; the disc itself is scaled and clipped by its layer.
            Box(
                modifier = Modifier.requiredSize(discSize * scale).zIndex(1f),
                contentAlignment = Alignment.Center,
            ) {
                AgentAvatarDisc(
                    mood = mood,
                    discSize = discSize,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                    avatarState = if (working) MeraAvatarVisualState.WORKING else capsule.state,
                    contentDescription = if (onAvatarClick != null) stringResource(R.string.nm_avatar_content_description) else null,
                    onClick = guarded(onAvatarClick),
                )
            }
        } else {
            Spacer(Modifier.height(10.dp))
        }
        Box(
            modifier = Modifier
                .heightIn(min = PILL_AREA_HEIGHT)
                .then(pullUp(if (discSize != null) meraCapsuleOverlap(scale) else 0.dp)),
            contentAlignment = Alignment.TopCenter,
        ) {
            MuseNamePill(name, statusLine, statusColor, onClick = guarded(onNameClick ?: onAvatarClick))
        }
    }
}
