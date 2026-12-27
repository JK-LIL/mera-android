package io.github.nanomuse.ui.avatar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openminis.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MeraCapsuleHeaderTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun extraLargeAvatarKeepsTitleVisibleThroughWorkAndReturnToIdle() {
        val working = mutableStateOf(false)
        var renderedScale = Float.NaN
        var receipt = ""
        val clock = compose.mainClock
        clock.autoAdvance = false
        compose.setContent {
            val scale = meraCapsuleScale(working.value)
            val localizedReceipt = stringResource(R.string.nm_mera_task_received)
            SideEffect {
                renderedScale = scale
                receipt = localizedReceipt
            }
            Header(discSize = 76.dp, working = working.value, scale = scale)
        }
        clock.advanceTimeByFrame()
        assertLabels("before work", working = false)

        compose.runOnIdle { working.value = true }
        clock.advanceTimeBy(120)
        assertInTransition("growing", compose.runOnIdle { renderedScale })
        assertLabels("growing", working = true)
        clock.advanceTimeBy(320)
        assertEquals(WORKING_CAPSULE_SCALE, compose.runOnIdle { renderedScale }, 0.001f)
        assertLabels("working", working = true)

        compose.runOnIdle { working.value = false }
        clock.advanceTimeBy(96)
        assertInTransition("shrinking", compose.runOnIdle { renderedScale })
        assertLabels("shrinking", working = false, title = receipt)
        clock.advanceTimeBy(300)
        assertEquals(NORMAL_CAPSULE_SCALE, compose.runOnIdle { renderedScale }, 0.001f)
        assertLabels("after work", working = false, title = receipt)
    }

    @Test
    fun chatAvatarDoesNotSpendReceiptAndNameAcknowledgesWithoutNavigating() {
        val working = mutableStateOf(true)
        var quickOpens = 0
        var nameOpens = 0
        var receipt = ""
        compose.setContent {
            val localizedReceipt = stringResource(R.string.nm_mera_task_received)
            SideEffect { receipt = localizedReceipt }
            Header(
                discSize = 76.dp,
                working = working.value,
                scale = if (working.value) WORKING_CAPSULE_SCALE else NORMAL_CAPSULE_SCALE,
                statusLine = STATUS,
                onAvatarClick = { quickOpens++ },
                onNameClick = { nameOpens++ },
                chatAvatar = true,
            )
        }
        compose.onNodeWithText(STATUS).assertIsDisplayed()
        compose.runOnIdle { working.value = false }
        compose.waitForIdle()

        compose.onNodeWithText(NAME).assertDoesNotExist()
        compose.onNodeWithText(STATUS).assertDoesNotExist()
        compose.onNodeWithText(receipt).assertHasClickAction().assertIsDisplayed()
        compose.onNodeWithContentDescription(AVATAR).performClick()
        compose.onNodeWithText(receipt).assertIsDisplayed().performClick()
        compose.onNodeWithText(receipt).assertDoesNotExist()
        compose.onNodeWithText(NAME).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, quickOpens)
            assertEquals(0, nameOpens)
        }
    }

    @Test
    fun hiddenAvatarKeepsNameNavigationAfterWork() {
        val working = mutableStateOf(true)
        var nameOpens = 0
        compose.setContent {
            Header(
                discSize = null,
                working = working.value,
                scale = if (working.value) WORKING_CAPSULE_SCALE else NORMAL_CAPSULE_SCALE,
                onNameClick = { nameOpens++ },
            )
        }
        assertLabels("hidden avatar during work", working = true)
        compose.runOnIdle { working.value = false }
        compose.waitForIdle()
        assertLabels("hidden avatar after work", working = false)
        compose.onNodeWithText(NAME).performClick()
        compose.runOnIdle { assertEquals(1, nameOpens) }
    }

    private fun assertInTransition(phase: String, scale: Float) {
        assertTrue("$phase: expected an intermediate scale, got $scale",
            scale > NORMAL_CAPSULE_SCALE && scale < WORKING_CAPSULE_SCALE)
    }

    private fun assertLabels(phase: String, working: Boolean, title: String = NAME) {
        val bar = compose.onNodeWithTag(BAR_TAG).getBoundsInRoot()
        val name = assertEntireLabelInBar(phase, title, bar)
        if (working) {
            val status = assertEntireLabelInBar(phase, STATUS, bar)
            assertTrue("$phase: status overlaps the name: $status / $name", status.top >= name.bottom)
        } else {
            compose.onNodeWithText(STATUS, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    private fun assertEntireLabelInBar(phase: String, text: String, bar: DpRect): DpRect {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        val full = node.getUnclippedBoundsInRoot()
        val visible = node.getBoundsInRoot()
        assertEquals("$phase: '$text' is clipped by an ancestor", full, visible)
        assertTrue("$phase: '$text' has empty bounds: $full",
            full.right > full.left && full.bottom > full.top)
        assertTrue("$phase: '$text' $full is outside the bar $bar",
            full.left >= bar.left && full.right <= bar.right &&
                full.top >= bar.top && full.bottom <= bar.bottom)

        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val semantics = layouts.single()
        val input = semantics.layoutInput
        // In Compose 1.9.1 the String Text semantics mix a paragraph laid out at the
        // parent's max width with the actual Text size. Check fit inside that actual size.
        val fitted = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection).measure(
            text = input.text,
            style = input.style,
            overflow = input.overflow,
            softWrap = input.softWrap,
            maxLines = input.maxLines,
            placeholders = input.placeholders,
            constraints = Constraints(maxWidth = semantics.size.width, maxHeight = semantics.size.height),
        )
        assertFalse(
            "$phase: '$text' is clipped or ellipsized within ${semantics.size}",
            fitted.hasVisualOverflow || (0 until fitted.lineCount).any { fitted.isLineEllipsized(it) },
        )
        return full
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Header(
        discSize: Dp?,
        working: Boolean,
        scale: Float,
        statusLine: String? = if (working) STATUS else null,
        onAvatarClick: () -> Unit = {},
        onNameClick: (() -> Unit)? = null,
        chatAvatar: Boolean = false,
    ) {
        // Match ChatScreen's constrained title slot and padding with model rows hidden.
        // The test Activity needs no account or MainActivity; the avatar uses local assets.
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
            MaterialTheme {
                TopAppBar(
                    modifier = Modifier.testTag(BAR_TAG),
                    windowInsets = WindowInsets(0),
                    expandedHeight = meraCapsuleHeight(discSize, working, scale) + 12.dp,
                    navigationIcon = { Box(Modifier.size(48.dp)) },
                    actions = { Box(Modifier.size(48.dp)) },
                    title = {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            MeraCapsule(
                                mood = if (working) AgentMood.WORKING else AgentMood.IDLE,
                                discSize = discSize,
                                name = NAME,
                                statusLine = statusLine,
                                statusColor = Color.DarkGray,
                                working = working,
                                onAvatarClick = onAvatarClick,
                                onNameClick = onNameClick,
                                mainChat = false,
                                scale = scale,
                                avatarVisible = false,
                                onAvatarPositioned = if (chatAvatar) ({ _ -> }) else null,
                                avatarClickDescription = AVATAR,
                            )
                        }
                    },
                )
            }
        }
    }

    private companion object {
        const val BAR_TAG = "chat title app bar"
        const val AVATAR = "Mera avatar"
        const val NAME = "Mera"
        const val STATUS = "Writing the reply"
    }
}
