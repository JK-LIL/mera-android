package io.github.nanomuse.ui.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.nanomuse.ui.pet.MeraDisplayRefresh
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow

/** What the window refresh lease reacts to: chat visibility and resumed lifecycle, nothing else. */
internal data class ChatRefreshDemand(val active: Boolean)

internal fun chatInMotion(
    visible: Boolean,
    scrolling: Boolean,
    from: Int,
    to: Int,
): Boolean = visible && (scrolling || from != to)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberMeraChatMotion(
    listState: LazyListState,
    visible: Boolean,
): State<Boolean> {
    val source = WindowInsets.imeAnimationSource
    val target = WindowInsets.imeAnimationTarget
    val density = LocalDensity.current
    rememberMeraChatHighRefresh(visible)
    return remember(listState, visible, source, target, density) {
        derivedStateOf {
            chatInMotion(
                visible,
                listState.isScrollInProgress,
                source.getBottom(density),
                target.getBottom(density),
            )
        }
    }
}

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

/**
 * Holds the window's highest refresh rate for as long as the chat is visible and resumed.
 *
 * nanoMuse: deliberately avoids Compose's `preferredFrameRate` (which wraps the chat in a
 * graphicsLayer and alternates `High` with `NaN` Default, voting 60 Hz in intermittent states).
 * Holding one window lease for the visible lifetime keeps refresh and frame clocks steady
 * through drags, flings, keyboard transitions and rebound. The lease is shared with the
 * full-screen native pet through [MeraDisplayRefresh]'s reference-counted table.
 */
@Composable
internal fun rememberMeraChatHighRefresh(visible: Boolean) {
    val owner = LocalLifecycleOwner.current
    val window = LocalContext.current.hostActivity()?.window ?: return
    var resumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_START ||
                event == Lifecycle.Event.ON_CREATE
            ) {
                resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            } else if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                resumed = false
            }
        }
        resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            resumed = false
        }
    }
    val active = visible && resumed
    LaunchedEffect(window, active) {
        if (!active) return@LaunchedEffect
        val refresh = MeraDisplayRefresh(window, null)
        // The flow stays open so the lease is held until this effect leaves the composition.
        collectChatRefreshLeases(
            flow {
                emit(ChatRefreshDemand(active = true))
                awaitCancellation()
            },
            refresh::acquire,
            refresh::restore,
        )
    }
}

/** Acquires once for a true demand, restores on false or cancellation, never thrashes. */
internal suspend fun collectChatRefreshLeases(
    demands: Flow<ChatRefreshDemand>,
    acquire: () -> Unit,
    restore: () -> Unit,
) {
    var held = false
    try {
        demands.collectLatest { demand ->
            if (demand.active && !held) {
                acquire()
                held = true
            } else if (!demand.active && held) {
                restore()
                held = false
            }
        }
    } finally {
        if (held) restore()
    }
}
