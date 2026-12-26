package io.github.nanomuse.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ChatMenuLayoutTest {
    private val default = ChatOverflowMenuOrderStore.defaultLayout

    @Test
    fun `default layout contains every item once in grouped order`() {
        assertEquals(
            listOf("SESSION_LOCK", "NEW_CHAT", "RENAME", "MODEL", "COMPACT_NOW", "CLEAR_CHAT",
                "group:TOOLS", "group:CONTEXT", "group:ADVANCED"),
            default.roots.map { it.key },
        )
        assertEquals(ChatMenuItemId.entries.toSet(),
            default.roots.filterIsInstance<ChatMenuNode.Item>().map { it.id }.toSet() +
                ChatMenuGroup.entries.flatMap { default.items(it) })
        assertEquals(ChatMenuGroup.entries.toSet(), default.collapsed)
    }

    @Test
    fun `assign moves items between root and group`() {
        val moved = default.assign(ChatMenuItemId.MODEL, ChatMenuGroup.CONTEXT)
        assertEquals(ChatMenuGroup.CONTEXT, moved.parentOf(ChatMenuItemId.MODEL))
        assertEquals(false, moved.roots.any {
            it is ChatMenuNode.Item && it.id == ChatMenuItemId.MODEL
        })
        val back = moved.assign(ChatMenuItemId.MODEL, null)
        assertEquals(null, back.parentOf(ChatMenuItemId.MODEL))
        assertEquals(ChatMenuNode.Item(ChatMenuItemId.MODEL), back.roots.last())
        assertSame(back, back.assign(ChatMenuItemId.MODEL, null))
    }

    @Test
    fun `move reorders root blocks and same group children only`() {
        val movedGroup = default.move("group:ADVANCED", "SESSION_LOCK")
        assertEquals("group:ADVANCED", movedGroup.roots.first().key)
        val movedChild = default.move("BROWSER", "TERMINAL")
        assertEquals(listOf(ChatMenuItemId.BROWSER, ChatMenuItemId.TERMINAL, ChatMenuItemId.CHAT_FILES),
            movedChild.items(ChatMenuGroup.TOOLS))
        assertSame(default, default.move("TERMINAL", "SKILLS"))
        assertSame(default, default.move("missing", "SESSION_LOCK"))
    }

    @Test
    fun `visible roots omit unavailable items and empty groups`() {
        val visible = default.visibleRoots {
            it == ChatMenuItemId.NEW_CHAT || it == ChatMenuItemId.MEMORY
        }
        assertEquals(listOf("NEW_CHAT", "group:CONTEXT"), visible.map { it.key })
    }

    @Test
    fun `legacy custom ordering stays flat and appends editable group placeholders`() {
        val migrated = ChatOverflowMenuOrderStore.parse("COMPACT_NOW, NEW_CHAT, UNKNOWN_ITEM, NEW_CHAT")
        assertEquals(ChatMenuItemId.COMPACT_NOW, migrated.first())
        assertEquals(ChatMenuItemId.NEW_CHAT, migrated[1])
        assertEquals(ChatMenuItemId.entries.toSet(), migrated.toSet())
    }

    @Test
    fun `default toggle is immutable and flips one group`() {
        val expanded = default.toggleDefault(ChatMenuGroup.TOOLS)
        assertNotSame(default, expanded)
        assertEquals(false, ChatMenuGroup.TOOLS in expanded.collapsed)
        assertEquals(true, ChatMenuGroup.CONTEXT in expanded.collapsed)
    }
}
