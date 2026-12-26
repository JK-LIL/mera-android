package io.github.nanomuse.ui.chat

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatMenuTreeTest {
    @get:Rule val compose = createComposeRule()

    private val collapsedLayout = ChatOverflowMenuOrderStore.defaultLayout

    @Test
    fun groupsStartCollapsedAndToggleWithoutDismissingMenuOrInvokingLeaf() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var leafClicks = 0
        compose.setContent {
            MenuHost(layout = collapsedLayout) {
                leafClicks++
            }
        }

        compose.onNodeWithTag("chat-menu-group-TOOLS").assertIsDisplayed()
        compose.onAllNodesWithText(context.getString(ChatMenuItemId.TERMINAL.labelRes)).assertCountEquals(0)
        compose.onNodeWithTag("chat-menu-group-TOOLS").performClick()

        compose.onNodeWithText(context.getString(ChatMenuItemId.TERMINAL.labelRes)).assertIsDisplayed()
        compose.onNodeWithTag("chat-menu-group-TOOLS").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, leafClicks) }
    }

    @Test
    fun configuredExpandedGroupStartsExpanded() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expandedLayout = collapsedLayout.toggleDefault(ChatMenuGroup.TOOLS)
        compose.setContent {
            MenuHost(layout = expandedLayout) { }
        }

        compose.onNodeWithText(context.getString(ChatMenuItemId.TERMINAL.labelRes)).assertIsDisplayed()
    }

    @Test
    fun visibleChildCallsOnlyItsCallbackAndInvisibleChildrenAndEmptyGroupsAreHidden() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var clicked: ChatMenuItemId? = null
        val layout = collapsedLayout.toggleDefault(ChatMenuGroup.TOOLS)
        compose.setContent {
            MenuHost(
                layout = layout,
                isVisible = { it == ChatMenuItemId.SESSION_LOCK },
            ) { clicked = it }
        }

        compose.onAllNodesWithTag("chat-menu-group-TOOLS").assertCountEquals(0)
        compose.onAllNodesWithTag("chat-menu-group-CONTEXT").assertCountEquals(0)
        val visibleItem = context.getString(ChatMenuItemId.SESSION_LOCK.labelRes)
        compose.onNodeWithText(visibleItem).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(ChatMenuItemId.SESSION_LOCK, clicked) }
    }

    @Test
    fun reopeningMenuRestoresConfiguredDefaultExpansion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var leafClicks = 0
        compose.setContent {
            var menuOpen by androidx.compose.runtime.remember { mutableStateOf(true) }
            androidx.compose.material3.TextButton(onClick = { menuOpen = !menuOpen }) {
                Text("toggle menu")
            }
            if (menuOpen) {
                MenuHost(layout = collapsedLayout) { leafClicks++ }
            }
        }

        val toolsTag = "chat-menu-group-TOOLS"
        compose.onNodeWithTag(toolsTag).performClick()
        compose.onNodeWithText(context.getString(ChatMenuItemId.TERMINAL.labelRes)).assertIsDisplayed()

        compose.onNodeWithText("toggle menu").performClick()
        compose.onAllNodesWithTag(toolsTag).assertCountEquals(0)
        compose.onNodeWithText("toggle menu").performClick()
        compose.onNodeWithTag(toolsTag).assertIsDisplayed()
        compose.onAllNodesWithText(context.getString(ChatMenuItemId.TERMINAL.labelRes)).assertCountEquals(0)
        compose.runOnIdle { assertEquals(0, leafClicks) }
    }
}

@Composable
private fun MenuHost(
    layout: ChatMenuLayout,
    isVisible: (ChatMenuItemId) -> Boolean = { true },
    onLeafClick: (ChatMenuItemId) -> Unit,
) {
    DropdownMenu(expanded = true, onDismissRequest = {}) {
        ChatMenuTree(layout = layout, isVisible = isVisible) { item ->
            DropdownMenuItem(
                text = { Text(androidx.compose.ui.res.stringResource(item.labelRes)) },
                onClick = { onLeafClick(item) },
            )
        }
    }
}
