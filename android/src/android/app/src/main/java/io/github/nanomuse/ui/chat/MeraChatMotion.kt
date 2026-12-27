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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.nanomuse.ui.pet.MeraDisplayRefresh
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/** The chat's visible scroll/IME motion demand (lifecycle gates collection below). */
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
    val motion = remember(listState, visible, source, target, density) {
        derivedStateOf {
            chatInMotion(
                visible,
                listState.isScrollInProgress,
                source.getBottom(density),
                target.getBottom(density),
            )
        }
    }
    // Observe the motion inside the effect, not in composition: scroll offsets stay out of
    // the whole chat's recomposition path and flings remain boosted after the finger is up.
    rememberMeraChatHighRefresh(motion)
    return motion
}

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

/** Chat supplies motion demand; the Activity owns refresh, lifecycle and the transition tail. */
@Composable
internal fun rememberMeraChatHighRefresh(motion: State<Boolean>) {
    val currentMotion by rememberUpdatedState(motion)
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
    LaunchedEffect(window, resumed) {
        if (!resumed) return@LaunchedEffect
        val refresh = MeraDisplayRefresh(window, null)
        collectChatRefreshLeases(
            snapshotFlow { ChatRefreshDemand(currentMotion.value) }.distinctUntilChanged(),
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
