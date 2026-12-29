package io.github.nanomuse.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatRowMetadataTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mapUpdatesOnlyRecomposeRowsWithChangedValues() {
        val source = mutableStateOf(mapOf("b" to Caption("Tablet")))
        var aCommits = 0
        var bCommits = 0

        compose.setContent {
            Column {
                RowCaption(source, "a", "a") { aCommits++ }
                RowCaption(source, "b", "b") { bCommits++ }
            }
        }

        assertCaption("a", null)
        assertCaption("b", "Tablet")
        val (initialA, initialB) = compose.runOnIdle { aCommits to bCommits }

        // Rebuilding the map creates a distinct but equal Caption for the same row.
        compose.runOnIdle {
            source.value = mapOf("b" to Caption("Tablet"), "other" to Caption("Phone"))
        }
        assertCaption("a", null)
        assertCaption("b", "Tablet")
        compose.runOnIdle {
            assertEquals(initialA, aCommits)
            assertEquals(initialB, bCommits)
        }

        compose.runOnIdle { source.value += "a" to Caption("Laptop") }
        assertCaption("a", "Laptop")
        val insertedA = compose.runOnIdle {
            assertTrue(aCommits > initialA)
            assertEquals(initialB, bCommits)
            aCommits
        }

        compose.runOnIdle {
            source.value = source.value - "a" + ("b" to Caption("Desktop"))
        }
        assertCaption("a", null)
        assertCaption("b", "Desktop")
        compose.runOnIdle {
            assertTrue(aCommits > insertedA)
            assertTrue(bCommits > initialB)
        }
    }

    @Test fun aReusedRowReadsItsNewMessageAndSource() {
        val first = mutableStateOf(mapOf("a" to Caption("Tablet"), "b" to Caption("Phone")))
        val second = mutableStateOf(mapOf("b" to Caption("Laptop")))
        val key = mutableStateOf("a")
        val source = mutableStateOf<State<Map<String, Caption>>>(first)

        compose.setContent { RowCaption(source.value, key.value, "row") {} }

        assertCaption("row", "Tablet")
        compose.runOnIdle { key.value = "b" }
        assertCaption("row", "Phone")
        compose.runOnIdle { source.value = second }
        assertCaption("row", "Laptop")
        compose.runOnIdle { first.value = mapOf("b" to Caption("Old source")) }
        assertCaption("row", "Laptop")
        compose.runOnIdle { second.value = emptyMap() }
        assertCaption("row", null)
    }

    private fun assertCaption(tag: String, device: String?) {
        compose.onNodeWithTag(tag).assertTextEquals(device ?: "no caption")
    }
}

private data class Caption(val device: String)

@Composable
private fun RowCaption(source: State<Map<String, Caption>>, key: String, tag: String, onCommit: () -> Unit) {
    val value = rememberChatRowValue(source, key).value
    SideEffect(onCommit)
    Text(value?.device ?: "no caption", modifier = Modifier.testTag(tag))
}
