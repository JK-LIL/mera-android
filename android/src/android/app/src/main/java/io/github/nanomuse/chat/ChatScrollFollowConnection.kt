package io.github.nanomuse.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity

/**
 * Bridges user-input nested scroll deltas and flings into [ChatFollowPolicy].
 *
 * Only `NestedScrollSource.UserInput` deltas affect follow intent: programmatic
 * `scrollToItem` / `ScrollScope.scrollBy` use `SideEffect` (or bypass nested-scroll
 * dispatch altogether) and never detach the user from the bottom.
 */
class ChatScrollFollowConnection(
    private val policy: ChatFollowPolicy,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput) policy.onUserScrollDelta(available.y)
        return Offset.Zero
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        // onPreScroll already saw the gesture delta; pass nonzero remaining/pre deltas
        // only when pre did not fire (e.g. inner child consumed pre-delta). Avoid
        // double-counting by ignoring zero deltas in the policy itself.
        if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
            policy.onUserScrollDelta(consumed.y)
        }
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (available.y != 0f) policy.onUserFlingStart(available.y)
        return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        policy.onUserFlingEnd()
        return Velocity.Zero
    }
}
