package io.github.nanomuse.chat

/**
 * Pure follow-intent state machine for the reverseLayout chat transcript.
 *
 * Bottom/newest is index 0 (visual bottom). Under reverseLayout:
 * - finger moving down (`deltaY > 0` in nested scroll) moves content down and reveals
 *   older rows above -> moving AWAY from bottom;
 * - finger moving up (`deltaY < 0`) moves toward the newest rows -> TOWARD bottom.
 *
 * Hard rule: while a finger is on the list (even before touch slop / without moving a
 * pixel), during a user fling, or after the user scrolled away from the bottom, NO
 * automatic streaming/layout/settle scroll may run. Programmatic `scrollToItem` and
 * `ScrollScope.scrollBy` never feed into this state (they neither emit
 * `DragInteraction` nor `NestedScrollSource.UserInput` deltas).
 */
class ChatFollowPolicy(
    private val isNearBottom: () -> Boolean,
    private val onFollowingChange: (Boolean) -> Unit = {},
) {
    var following: Boolean = true
        private set

    var pointerPressed: Boolean = false
        private set

    var dragInteractionActive: Boolean = false
        private set

    var userFlingActive: Boolean = false
        private set

    /** Increments whenever user input cancels/blocks auto-follow; invalidates pending settles. */
    var epoch: Long = 0L
        private set

    private var flingTowardBottom: Boolean = false
    private var lastUserDeltaY: Float = 0f

    val userTouchActive: Boolean
        get() = pointerPressed || dragInteractionActive

    val canAutoScroll: Boolean
        get() = following && !userTouchActive && !userFlingActive

    private fun setFollowing(value: Boolean) {
        if (following != value) {
            following = value
            onFollowingChange(value)
        }
    }

    fun onPointerPressed() {
        if (!pointerPressed) {
            pointerPressed = true
            // A new touch interrupts any previous fling's return-to-bottom intent
            // and invalidates delayed settle pins queued before the finger landed.
            flingTowardBottom = false
            userFlingActive = false
            lastUserDeltaY = 0f
            epoch++
        }
    }

    fun onPointerReleased() {
        if (pointerPressed) {
            pointerPressed = false
            maybeReattachOnRelease()
        }
    }

    fun onDragStart() {
        if (!dragInteractionActive) {
            dragInteractionActive = true
            flingTowardBottom = false
            userFlingActive = false
            lastUserDeltaY = 0f
            epoch++
        }
    }

    fun onDragEnd() {
        if (dragInteractionActive) {
            dragInteractionActive = false
            maybeReattachOnRelease()
        }
    }

    private fun maybeReattachOnRelease() {
        if (!userTouchActive && lastUserDeltaY < 0f && isNearBottom() && !following) {
            setFollowing(true)
            epoch++
        }
    }

    /** NestedScrollSource.UserInput delta (call from onPreScroll and onPostScroll). */
    fun onUserScrollDelta(deltaY: Float) {
        if (deltaY == 0f) return
        // Any real user scroll delta supersedes a previous return-fling intent.
        flingTowardBottom = false
        lastUserDeltaY = deltaY
        if (deltaY > 0f) {
            setFollowing(false)
            epoch++
        } else {
            // Moving toward newest/bottom; reattach only once actually near bottom.
            if (isNearBottom() && !following) {
                setFollowing(true)
                epoch++
            }
        }
    }

    /** User fling velocity at onPreFling (nonzero velocity only). */
    fun onUserFlingStart(velocityY: Float) {
        if (velocityY == 0f) return
        if (velocityY > 0f) {
            // Finger flinging down -> away from bottom toward older rows.
            flingTowardBottom = false
            userFlingActive = true
            setFollowing(false)
            epoch++
        } else {
            // Finger flinging up -> toward bottom/newest; keep detached until it lands.
            flingTowardBottom = true
            userFlingActive = true
        }
    }

    fun onUserFlingEnd() {
        if (!userFlingActive && !flingTowardBottom) return
        userFlingActive = false
        val towardBottom = flingTowardBottom
        flingTowardBottom = false
        if (towardBottom && isNearBottom() && !userTouchActive) {
            setFollowing(true)
            lastUserDeltaY = -1f
        }
        epoch++
    }

    /** Explicit user intent: send message, resume/retry/rerun, tap jump-to-bottom FAB. */
    fun onExplicitJumpToBottom() {
        setFollowing(true)
        userFlingActive = false
        flingTowardBottom = false
        lastUserDeltaY = -1f
        epoch++
    }

    /** Explicit user action away from bottom (e.g. turn-walk up button). */
    fun onExplicitScrollAway() {
        setFollowing(false)
        userFlingActive = false
        flingTowardBottom = false
        epoch++
    }
}
