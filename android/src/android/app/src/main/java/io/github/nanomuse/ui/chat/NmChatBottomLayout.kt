package io.github.nanomuse.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Shared by the composer's bottom padding and the navigation surround's upper edge.
internal val NM_CHAT_COMPOSER_BOTTOM_GAP = 8.dp

private enum class BottomSlot { Footer, Content }

/**
 * Keeps a subcomposed slot's content lambda identical while [key] stays the same.
 * A stable lambda lets SubcomposeLayout skip recomposition of the slot when the key has
 * not changed; callers must key by the semantic inputs of [create], never by an animated
 * per-frame size unless [create] truly captures it.
 */
internal class NmBottomSlotCache<K : Any, T : Any> {
    private var cachedKey: K? = null
    private var cachedSlot: T? = null

    fun getOrPut(key: K, create: () -> T): T {
        val current = cachedSlot
        if (current != null && cachedKey == key) return current
        val created = create()
        cachedKey = key
        cachedSlot = created
        return created
    }
}

/**
 * Overlays a footer above [bottomInset] without shortening the scrolling blur source.
 * The footer is measured first, so [content] receives its complete bottom obstruction
 * during the same layout pass, including tool previews and an expanded composer.
 * The caller supplies a bounded chat pane and handles its IME insets.
 */
@Composable
fun NmChatBottomLayout(
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(bottomChromeHeight: Dp) -> Unit,
    bottomContent: @Composable ColumnScope.() -> Unit,
) {
    // IME insets animate by remeasuring the pane every frame. Keep the slot lambdas
    // stable across those remeasures; new content is still read through the state.
    val currentContent = rememberUpdatedState(content)
    val currentBottomContent = rememberUpdatedState(bottomContent)
    val footerSlot: @Composable () -> Unit = remember {
        val slot: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().testTag("mera_chat_bottom_chrome")) {
                currentBottomContent.value.invoke(this)
            }
        }
        slot
    }

    val bodySlotCache = remember { NmBottomSlotCache<Dp, @Composable () -> Unit>() }

    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val inset = bottomInset.roundToPx().coerceIn(0, height)
        val footer = subcompose(BottomSlot.Footer, footerSlot).single().measure(
            Constraints(
                minWidth = width,
                maxWidth = width,
                maxHeight = height - inset,
            ),
        )
        val bottomChromeHeight = footer.height + inset
        val bottomChromeHeightDp = bottomChromeHeight.toDp()
        val bodySlot = bodySlotCache.getOrPut(bottomChromeHeightDp) {
            val slot: @Composable () -> Unit = {
                Box(Modifier.fillMaxSize()) {
                    currentContent.value.invoke(this, bottomChromeHeightDp)
                }
            }
            slot
        }
        val body = subcompose(BottomSlot.Content, bodySlot).single().measure(Constraints.fixed(width, height))

        layout(width, height) {
            body.placeRelative(0, 0)
            footer.placeRelative(0, height - bottomChromeHeight)
        }
    }
}
