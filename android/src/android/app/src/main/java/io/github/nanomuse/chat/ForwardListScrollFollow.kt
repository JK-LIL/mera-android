package io.github.nanomuse.chat

/**
 * Pure follow-bottom policy for a normal (top-to-bottom, non-reversed) forward list.
 *
 * Only user-originated gestures (`userScrollActive`, or an explicit away-scroll) can detach
 * follow intent. Position changes produced by our own programmatic scroll (`SideEffect` or
 * layout growth) never detach it, because programmatic motion does not report user deltas
 * and is not treated as a user leaving the bottom.
 */
class ForwardListScrollFollow(
    private val userQuietMs: Long = 300L,
) {
    init {
        require(userQuietMs >= 0) { "userQuietMs must be >= 0" }
    }

    var following: Boolean = true
        private set

    /** True while a finger drag is active (fed by DragInteraction.Start/Stop/Cancel). */
    var userDragging: Boolean = false
        private set

    /** Active user fling sessions (user fling deltas observed during the fling). */
    private var userScrollSessions: Int = 0
    private var lastUserInputAtMs: Long = Long.MIN_VALUE

    /** Finger down or fling in flight: content growth must never start an auto-scroll. */
    val userScrollActive: Boolean
        get() = userDragging || userScrollSessions > 0

    private var lastObservedNearBottom: Boolean? = null

    fun onUserDragStarted(nowMs: Long) {
        userDragging = true
        lastUserInputAtMs = maxOf(lastUserInputAtMs, nowMs)
    }

    fun onUserDragEnded(nowMs: Long, nearBottom: Boolean? = null) {
        userDragging = false
        lastUserInputAtMs = maxOf(lastUserInputAtMs, nowMs)
        if ((nearBottom ?: lastObservedNearBottom) == true) following = true
    }

    fun onUserScrollStart(nowMs: Long) {
        userScrollSessions += 1
        lastUserInputAtMs = maxOf(lastUserInputAtMs, nowMs)
    }

    /**
     * Feed a user scroll delta: `NestedScrollSource.UserInput` drag/wheel or a fling delta
     * during a user scroll session. [awayDeltaPx] > 0 moves toward older (earlier) items.
     */
    fun onUserScrollDelta(nowMs: Long, awayDeltaPx: Float) {
        lastUserInputAtMs = maxOf(lastUserInputAtMs, nowMs)
        if (awayDeltaPx > 0f) following = false
    }

    fun onUserScrollEnd(nowMs: Long, nearBottom: Boolean? = null) {
        userScrollSessions = (userScrollSessions - 1).coerceAtLeast(0)
        lastUserInputAtMs = maxOf(lastUserInputAtMs, nowMs)
        if (nearBottom == true) following = true
    }

    /**
     * Reconcile from measured position (`SideEffect`). [nearBottom] is null before layout
     * has produced visible items. Returning to the bottom restores follow when the finger
     * is up; programmatic positions never detach following.
     */
    fun onPositionObserved(nearBottom: Boolean?, nowMs: Long) {
        if (nearBottom == null) return
        lastObservedNearBottom = nearBottom
        if (userScrollActive) {
            if (nearBottom && !userDragging) following = true
            return
        }
        if (nearBottom) following = true
    }

    /**
     * Whether streaming growth may scroll to bottom right now: only when following, not
     * in a user gesture, within the bottom threshold, and past the post-gesture quiet window.
     */
    fun shouldFollowStream(nearBottom: Boolean?, nowMs: Long): Boolean =
        following && !userScrollActive && nearBottom == true && !isRecentUserInput(nowMs)

    /**
     * User sent a message: whether to start the send-scroll right now. Returns false only
     * while the finger is actively touching/dragging; the caller defers and retries after
     * release via [canRunPendingSend]. Re-arms `following` immediately.
     */
    fun onSend(nowMs: Long): Boolean {
        lastUserInputAtMs = nowMs
        following = true
        if (userDragging) return false
        return true
    }

    /** Deferred send scroll is allowed once the finger has lifted and quiet window passed. */
    fun canRunPendingSend(nowMs: Long): Boolean = !userScrollActive && !isRecentUserInput(nowMs)

    private fun isRecentUserInput(nowMs: Long): Boolean =
        nowMs - lastUserInputAtMs in 0 until userQuietMs
}

/**
 * Pure bottom-threshold check for a forward (non-reversed) `LazyListLayoutInfo`.
 *
 * Compose's `viewportEndOffset` already includes `afterContentPadding`, so the visible
 * content bottom is `viewportEndOffset - afterContentPadding`. If the last item is not
 * composed yet (`lastVisibleIndex < totalItemsCount - 1`), we are away from the bottom.
 * Returns null before any item has been measured so callers do not act on a blank pass.
 */
fun forwardListNearBottom(
    lastVisibleIndex: Int,
    lastVisibleOffset: Int,
    lastVisibleSize: Int,
    totalItemsCount: Int,
    viewportEndOffset: Int,
    afterContentPadding: Int,
    thresholdPx: Int,
): Boolean? {
    if (totalItemsCount <= 0 || lastVisibleIndex < 0 || lastVisibleIndex >= totalItemsCount) return null
    if (lastVisibleIndex < totalItemsCount - 1) return false
    val contentEnd = viewportEndOffset - afterContentPadding
    val lastBottom = lastVisibleOffset + lastVisibleSize
    return lastBottom - contentEnd <= thresholdPx.coerceAtLeast(0)
}
