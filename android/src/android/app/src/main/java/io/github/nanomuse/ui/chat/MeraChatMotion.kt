package io.github.nanomuse.ui.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.nanomuse.ui.pet.MeraDisplayRefresh
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/** Keeps a brief drag-to-fling gap from turning one scroll into two window updates. */
internal const val MERA_CHAT_SCROLL_RELEASE_MS = 180L

/** What the old-system window request is allowed to react to at one moment. */
internal data class ChatScrollDemand(
    val dragging: Boolean,
    val scrolling: Boolean,
    val imeAnimating: Boolean,
)

// Only a drag proves that a person is scrolling; focus, hover and press must not arm the old
// system's window refresh. Started and finished drags become a boolean edge per source.
internal fun InteractionSource.dragStates(): Flow<Boolean> =
    interactions.mapNotNull { interaction ->
        when (interaction) {
            is DragInteraction.Start -> true
            is DragInteraction.Stop, is DragInteraction.Cancel -> false
            else -> null
        }
    }

// The two endpoints coincide at rest, including when the keyboard stays open. A rebound after
// the list stops keeps moving, so it votes on a visible tab even though scrolling is false.
internal fun chatInMotion(
    visible: Boolean,
    scrolling: Boolean,
    stretching: Boolean,
    from: Int,
    to: Int,
): Boolean = visible && (scrolling || stretching || from != to)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberMeraChatMotion(
    listState: LazyListState,
    visible: Boolean,
    stretch: MeraChatStretch?,
): State<Boolean> {
    val source = WindowInsets.imeAnimationSource
    val target = WindowInsets.imeAnimationTarget
    val density = LocalDensity.current
    if (visible && Build.VERSION.SDK_INT < 35) {
        LegacyChatScrollRefresh(listState, source, target, density, stretch)
    }
    // Observe endpoints, never the per-frame keyboard height or list offset in composition.
    return remember(listState, visible, source, target, density, stretch) {
        derivedStateOf(structuralEqualityPolicy()) {
            chatInMotion(
                visible,
                listState.isScrollInProgress,
                stretch?.active == true,
                source.getBottom(density),
                target.getBottom(density),
            )
        }
    }
}

// Compose 1.9.1's FrameRateCategory.High votes through the layer, aggregated with the rest of
// the UI on Android 15+. The composed modifier reads the motion state in its own scope, so a
// scroll starting or stopping changes the vote without recomposing the chat screen. It stays in
// place when resting, keeping the list's layer and gesture nodes stable.
internal fun meraChatFrameRate(motion: State<Boolean>): Modifier =
    if (Build.VERSION.SDK_INT >= 35) {
        Modifier.composed {
            Modifier.preferredFrameRate(
                if (motion.value) FrameRateCategory.High else FrameRateCategory.Default,
            )
        }
    } else Modifier

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

@Composable
private fun LegacyChatScrollRefresh(
    listState: LazyListState,
    imeSource: WindowInsets,
    imeTarget: WindowInsets,
    density: Density,
    stretch: MeraChatStretch?,
) {
    val owner = LocalLifecycleOwner.current
    val window = LocalContext.current.hostActivity()?.window ?: return
    LaunchedEffect(owner, listState, window, imeSource, imeTarget, density, stretch) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Older systems expose a window preference only. Drag interactions from the list or
            // its empty-area fallback distinguish a person scrolling the transcript from IME-driven
            // layout and the streaming auto-follow, both of which set isScrollInProgress without
            // asking for a new window.
            val refresh = MeraDisplayRefresh(window, null)
            val listDragging = mutableStateOf(false)
            val fallbackDragging = mutableStateOf(false)
            val listDrag = launch {
                listState.interactionSource.dragStates().collect { listDragging.value = it }
            }
            val fallbackDrag = launch {
                stretch?.fallbackInteractions?.dragStates()?.collect { fallbackDragging.value = it }
            }
            try {
                runMeraChatScrollRefresh(
                    signals = snapshotFlow {
                        ChatScrollDemand(
                            dragging = listDragging.value || fallbackDragging.value,
                            scrolling = listState.isScrollInProgress || stretch?.active == true,
                            // Keep the window untouched while the keyboard animates in either
                            // direction; the endpoints settle together when the animation ends.
                            imeAnimating = imeSource.getBottom(density) !=
                                imeTarget.getBottom(density),
                        )
                    },
                    acquire = refresh::acquire,
                    restore = refresh::restore,
                )
            } finally {
                listDrag.cancel()
                fallbackDrag.cancel()
                refresh.restore()
            }
        }
    }
}

/**
 * Drives the old-system window preference from the chat's scroll signals. A high rate is held
 * only while a finger-initiated scroll (including its fling) is running and no IME animation is
 * in progress. Programmatic scrolls never arm it, and a release waits [MERA_CHAT_SCROLL_RELEASE_MS]
 * so the short gap between a drag and its fling, or two consecutive scrolls, causes no window
 * write. Cancellation always releases whatever this runner acquired.
 */
internal suspend fun runMeraChatScrollRefresh(
    signals: Flow<ChatScrollDemand>,
    acquire: () -> Unit,
    restore: () -> Unit,
    releaseDelayMs: Long = MERA_CHAT_SCROLL_RELEASE_MS,
) {
    var userScrolling = false
    var held = false
    try {
        signals.collectLatest { signal ->
            if (signal.dragging) userScrolling = true
            // IME animations are layout, not scrolling intent: neither acquire nor release
            // the window while one runs. The next signal after it settles decides.
            if (!userScrolling || signal.imeAnimating) return@collectLatest
            if (signal.scrolling) {
                if (!held) {
                    acquire()
                    held = true
                }
            } else {
                delay(releaseDelayMs)
                if (held) {
                    restore()
                    held = false
                }
                userScrolling = false
            }
        }
    } finally {
        if (held) restore()
    }
}
