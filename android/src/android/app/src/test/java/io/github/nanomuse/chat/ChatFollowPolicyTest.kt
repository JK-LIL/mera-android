package io.github.nanomuse.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFollowPolicyTest {
    private var nearBottom = true
    private var followingCallback: Boolean? = null
    private val policy = ChatFollowPolicy(
        isNearBottom = { nearBottom },
        onFollowingChange = { followingCallback = it },
    )

    @Test
    fun `content follow allowed at bottom when idle`() {
        assertTrue(policy.canAutoScroll)
        assertTrue(policy.following)
    }

    @Test
    fun `holding finger without moving blocks all auto scroll immediately`() {
        policy.onPointerPressed()
        assertTrue(policy.userTouchActive)
        assertFalse(policy.canAutoScroll)
        // Policy keeps following intent so lifting without scrolling resumes follow,
        // while every scroll during touch is blocked.
        assertTrue(policy.following)
        policy.onPointerReleased()
        assertTrue(policy.canAutoScroll)
    }

    @Test
    fun `drag away detaches immediately even inside 32dp near-bottom threshold`() {
        policy.onPointerPressed()
        policy.onDragStart()
        nearBottom = true // still within 32dp visually
        policy.onUserScrollDelta(1f) // 1px finger-down movement toward older rows
        assertFalse(policy.following)
        assertEquals(false, followingCallback)
        policy.onDragEnd()
        policy.onPointerReleased()
        assertFalse(policy.canAutoScroll)

        // Streaming content growth while reading history does nothing.
        repeat(20) {
            assertFalse(policy.canAutoScroll)
        }
    }

    @Test
    fun `stream end or layout change cannot reattach while finger held after scrolling`() {
        policy.onPointerPressed()
        policy.onDragStart()
        policy.onUserScrollDelta(12f)
        nearBottom = false
        policy.onUserScrollDelta(40f)
        assertFalse(policy.canAutoScroll)
        // Finger stays held down (long press) -> still false.
        assertTrue(policy.pointerPressed)
        assertFalse(policy.canAutoScroll)
    }

    @Test
    fun `explicit send or jump-to-bottom reattaches but later touch cancels delayed settle epoch`() {
        policy.onUserScrollDelta(50f)
        nearBottom = false
        assertFalse(policy.following)

        policy.onExplicitJumpToBottom()
        assertTrue(policy.following)
        assertTrue(policy.canAutoScroll)
        val sendEpoch = policy.epoch

        // User touches list before 100ms settle fires -> epoch changes, canAutoScroll false.
        policy.onPointerPressed()
        assertFalse(policy.epoch == sendEpoch)
        assertFalse(policy.canAutoScroll)

        // Explicit send initial pin already ran; if user moved away meanwhile, settle stays off.
        policy.onUserScrollDelta(10f)
        policy.onPointerReleased()
        assertFalse(policy.following)
        assertFalse(policy.canAutoScroll)
    }

    @Test
    fun `user fling away blocks follow for entire fling and after settling`() {
        policy.onPointerPressed()
        policy.onUserFlingStart(1200f) // finger moving down = toward older
        assertTrue(policy.userFlingActive)
        assertFalse(policy.canAutoScroll)
        policy.onPointerReleased()
        assertFalse(policy.canAutoScroll)
        nearBottom = false
        policy.onUserFlingEnd()
        assertFalse(policy.userFlingActive)
        assertFalse(policy.canAutoScroll)
    }

    @Test
    fun `explicit scroll away via up button disables follow until bottom reached`() {
        policy.onExplicitScrollAway()
        assertFalse(policy.following)
        assertFalse(policy.canAutoScroll)
        policy.onExplicitJumpToBottom()
        assertTrue(policy.canAutoScroll)
    }
}
