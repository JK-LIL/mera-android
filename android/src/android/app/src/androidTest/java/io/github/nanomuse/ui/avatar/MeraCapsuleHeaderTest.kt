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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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
        val clock = compose.mainClock
        clock.autoAdvance = false
        compose.setContent {
            val scale = meraCapsuleScale(working.value)
            SideEffect { renderedScale = scale }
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
        assertLabels("shrinking", working = false)
        clock.advanceTimeBy(300)
        assertEquals(NORMAL_CAPSULE_SCALE, compose.runOnIdle { renderedScale }, 0.001f)
        assertLabels("after work", working = false)
    }

    @Test
    fun hiddenAvatarStillShowsBothWorkingLabels() {
        compose.setContent {
            Header(discSize = null, working = true, scale = WORKING_CAPSULE_SCALE)
        }
        assertLabels("hidden avatar", working = true)
    }

    private fun assertInTransition(phase: String, scale: Float) {
        assertTrue("$phase: expected an intermediate scale, got $scale",
            scale > NORMAL_CAPSULE_SCALE && scale < WORKING_CAPSULE_SCALE)
    }

    private fun assertLabels(phase: String, working: Boolean) {
        val bar = compose.onNodeWithTag(BAR_TAG).getBoundsInRoot()
        val name = assertEntireLabelInBar(phase, NAME, bar)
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

        // The text itself can be constrained or ellipsized even when its node is not clipped.
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse("$phase: '$text' overflows its own text layout", layouts.single().hasVisualOverflow)
        return full
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Header(discSize: Dp?, working: Boolean, scale: Float) {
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
                                statusLine = if (working) STATUS else null,
                                statusColor = Color.DarkGray,
                                working = working,
                                onAvatarClick = {},
                                mainChat = false,
                                scale = scale,
                                avatarVisible = false,
                            )
                        }
                    },
                )
            }
        }
    }

    private companion object {
        const val BAR_TAG = "chat title app bar"
        const val NAME = "Mera"
        const val STATUS = "Writing the reply"
    }
}
