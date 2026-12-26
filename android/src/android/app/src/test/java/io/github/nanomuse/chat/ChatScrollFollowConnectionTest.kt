package io.github.nanomuse.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatScrollFollowConnectionTest {
    private var nearBottom = true
    private val policy = ChatFollowPolicy(isNearBottom = { nearBottom })
    private val connection = ChatScrollFollowConnection(policy)

    @Test
    fun `reading older content detaches before scroll consumption even within bottom threshold`() {
        connection.onPreScroll(Offset(0f, 1f), NestedScrollSource.UserInput)
        assertFalse(policy.following)
        assertFalse(policy.canAutoScroll)
    }

    @Test
    fun `programmatic follow and layout side effects never change follow intent`() {
        connection.onPreScroll(Offset(0f, 80f), NestedScrollSource.UserInput)
        nearBottom = false
        repeat(5) {
            connection.onPreScroll(Offset(0f, -30f), NestedScrollSource.SideEffect)
            connection.onPostScroll(Offset(0f, -30f), Offset.Zero, NestedScrollSource.SideEffect)
        }
        nearBottom = true
        connection.onPostScroll(Offset.Zero, Offset.Zero, NestedScrollSource.SideEffect)
        assertFalse(policy.following)
        assertFalse(policy.canAutoScroll)
    }

    @Test
    fun `scrolling back toward latest reattaches once near bottom`() {
        connection.onPreScroll(Offset(0f, 80f), NestedScrollSource.UserInput)
        nearBottom = false
        connection.onPreScroll(Offset(0f, -20f), NestedScrollSource.UserInput)
        assertFalse(policy.following)
        nearBottom = true
        connection.onPostScroll(Offset(0f, -20f), Offset.Zero, NestedScrollSource.UserInput)
        assertTrue(policy.following)
    }

    @Test
    fun `fling toward bottom reattaches only after landing near bottom and fling end`() = runTest {
        policy.onUserScrollDelta(80f)
        nearBottom = false
        connection.onPreFling(Velocity(0f, -800f))
        assertTrue(policy.userFlingActive)
        assertFalse(policy.canAutoScroll)
        nearBottom = true
        // Still mid-fling: must not auto-scroll yet.
        assertFalse(policy.canAutoScroll)
        connection.onPostFling(Velocity(0f, -800f), Velocity.Zero)
        assertTrue(policy.canAutoScroll)
    }

    @Test
    fun `fling away keeps detached after fling end`() = runTest {
        connection.onPreFling(Velocity(0f, 800f))
        nearBottom = true
        connection.onPostFling(Velocity(0f, 800f), Velocity.Zero)
        assertFalse(policy.following)
        assertFalse(policy.canAutoScroll)
    }

    @Test
    fun `new finger press cancels an in-flight return fling from reattaching on late completion`() = runTest {
        policy.onUserScrollDelta(80f)
        nearBottom = false
        connection.onPreFling(Velocity(0f, -800f))
        policy.onPointerPressed()
        nearBottom = true
        connection.onPostFling(Velocity(0f, -800f), Velocity.Zero)
        policy.onPointerReleased()
        assertFalse(policy.following)
        assertFalse(policy.userFlingActive)
    }
}
