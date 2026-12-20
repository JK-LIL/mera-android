package io.github.nanomuse.ui.chat

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

// Physical screen coordinates, independent of LazyColumn.reverseLayout. The signed extension
// is in pixels so spring visibility thresholds are sub-pixel, not percentages of the viewport.
internal class MeraChatStretch(private val scope: CoroutineScope) : NestedScrollConnection {
    // The empty-area scrollable owns this source, so only a real finger drag can arm the old
    // system's window refresh without treating stretch.active as user intent.
    val fallbackInteractions = MutableInteractionSource()
    var height = 0
    var extension by mutableFloatStateOf(0f)
        private set
    var active by mutableStateOf(false)
        private set
    private var rebound: Job? = null

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!active || source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        // A fling can be caught before its first nonzero frame.
        if (extension == 0f) {
            reset()
            return Offset.Zero
        }
        rebound?.cancel()
        rebound = null
        // Unwind only the existing stretch. Pass the rest to the list in this very event.
        if (available.y * extension >= 0f) return Offset.Zero
        val used = minOf(abs(available.y), abs(extension) / RESPONSE) * available.y.sign
        extension = if (abs(used) < abs(available.y)) 0f else extension + used * RESPONSE
        if (abs(extension) < 0.01f) reset()
        return Offset(0f, used)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // Ignore rounding noise, fling steps and automatic scrolling. Let Compose run the
        // normal fling to its real boundary, then absorb its remaining velocity once below.
        if (source != NestedScrollSource.UserInput || height == 0 || abs(available.y) <= 0.5f) {
            return Offset.Zero
        }
        val limit = height * MAX_STRETCH
        // Integrate resistance over the whole delta. A single batched move and several
        // smaller moves of the same distance should produce the same extension.
        val room = (1f - abs(extension) / limit).coerceAtLeast(0f)
        val step = available.y * RESPONSE * room
        extension = (extension + step * room / (1f + abs(step) / limit)).coerceIn(-limit, limit)
        active = true
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!active) return Velocity.Zero
        val outward = available.y * extension > 0f
        release(if (outward) available.y else 0f)
        return if (outward) Velocity(0f, available.y) else Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (height == 0 || abs(available.y) < 1f) return Velocity.Zero
        release(available.y)
        return Velocity(0f, available.y)
    }

    fun release(velocity: Float = 0f) {
        if (rebound?.isActive == true || (extension == 0f && velocity == 0f)) return
        val limit = height * MAX_STRETCH
        // Bound the impact even on a very fast fling. A critically damped spring returns
        // to identity without switching the pivot to the other end of the transcript.
        val speed = (velocity * RESPONSE).coerceIn(-limit * 32f, limit * 32f)
        active = true
        rebound = scope.launch {
            animate(
                initialValue = extension,
                targetValue = 0f,
                initialVelocity = speed,
                animationSpec = spring(stiffness = 625f, visibilityThreshold = 0.25f),
            ) { value, _ -> extension = value.coerceIn(-limit, limit) }
            extension = 0f
            active = false
        }
    }

    fun reset() {
        rebound?.cancel()
        rebound = null
        extension = 0f
        active = false
    }

    private companion object {
        const val MAX_STRETCH = 0.055f
        const val RESPONSE = 0.22f
    }
}

// The empty area around a short transcript must still accept drags. This parent must NOT run a
// second decay animation on the velocity left over by the real list.
private object PassThroughFling : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float) = initialVelocity
}

@Composable
internal fun rememberMeraChatStretch(list: LazyListState, visible: Boolean): MeraChatStretch? {
    val scope = rememberCoroutineScope()
    if (!visible || LocalOverscrollFactory.current == null || !ValueAnimator.areAnimatorsEnabled()) return null
    return remember(list, scope) { MeraChatStretch(scope) }
}

@Composable
internal fun MeraChatStretchBox(
    stretch: MeraChatStretch?,
    list: LazyListState,
    content: @Composable () -> Unit,
) {
    val fallback = rememberScrollableState { 0f }
    val modifier = Modifier.fillMaxSize()
    val viewport = if (stretch == null) modifier else {
        DisposableEffect(stretch) { onDispose { stretch.reset() } }
        // A cancelled gesture or a wheel / keyboard scroll may have no fling callback.
        LaunchedEffect(list, fallback, stretch) {
            snapshotFlow { stretch.active && !list.isScrollInProgress && !fallback.isScrollInProgress }
                .collect { if (it) stretch.release() }
        }
        modifier
            .onSizeChanged { stretch.height = it.height }
            .nestedScroll(stretch)
            .scrollable(
                fallback,
                Orientation.Vertical,
                overscrollEffect = null,
                flingBehavior = PassThroughFling,
                interactionSource = if (Build.VERSION.SDK_INT < 35) stretch.fallbackInteractions else null,
            )
            .clipToBounds()
            .graphicsLayer {
                val extra = stretch.extension
                transformOrigin = TransformOrigin(0.5f, if (extra >= 0f) 0f else 1f)
                scaleY = if (size.height > 0f) 1f + abs(extra) / size.height else 1f
            }
    }
    Box(viewport) { content() }
}
