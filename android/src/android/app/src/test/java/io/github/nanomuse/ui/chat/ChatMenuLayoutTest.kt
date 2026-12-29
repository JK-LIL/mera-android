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
    fun `default layout places reminder directly below auto compact`() {
        val layout = ChatOverflowMenuOrderStore.restore(stored = null, legacy = null)
        val advanced = layout.items(ChatMenuGroup.ADVANCED)
        assertEquals(ChatMenuItemId.REVISIT_REMINDER, advanced[advanced.indexOf(ChatMenuItemId.AUTO_COMPACT) + 1])
        assertEquals(1, reminderCount(layout))
    }

    @Test
    fun `legacy custom layout gains one grouped reminder without reordering its items`() {
        val legacy = "AUTO_COMPACT,NEW_CHAT,READ_REPLIES"
        val layout = ChatOverflowMenuOrderStore.restore(stored = null, legacy = legacy)
        assertEquals(ChatOverflowMenuOrderStore.parse(legacy) - ChatMenuItemId.REVISIT_REMINDER,
            layout.roots.filterIsInstance<ChatMenuNode.Item>().map { it.id })
        assertEquals(listOf(ChatMenuItemId.REVISIT_REMINDER), layout.items(ChatMenuGroup.ADVANCED))
        assertEquals(1, reminderCount(layout))
    }

    @Test
    fun `saved v2 layout gains the reminder below auto compact and keeps customization`() {
        val layout = ChatOverflowMenuOrderStore.restore(
            stored = "v2|group:ADVANCED,NEW_CHAT|ADVANCED:READ_REPLIES,AUTO_COMPACT,TOKEN_USAGE|TOOLS",
            legacy = null,
        )
        assertEquals(listOf("group:ADVANCED", "NEW_CHAT"), layout.roots.take(2).map { it.key })
        assertEquals(listOf(ChatMenuItemId.READ_REPLIES, ChatMenuItemId.AUTO_COMPACT,
            ChatMenuItemId.REVISIT_REMINDER, ChatMenuItemId.TOKEN_USAGE), layout.items(ChatMenuGroup.ADVANCED))
        assertEquals(setOf(ChatMenuGroup.TOOLS), layout.collapsed)
        assertEquals(1, reminderCount(layout))
    }

    @Test
    fun `saved v2 layout keeps an explicitly regrouped reminder`() {
        val layout = ChatOverflowMenuOrderStore.restore(
            stored = "v2|group:ADVANCED,group:TOOLS|TOOLS:REVISIT_REMINDER,TERMINAL;ADVANCED:AUTO_COMPACT|ADVANCED",
            legacy = null,
        )
        assertEquals(listOf(ChatMenuItemId.REVISIT_REMINDER, ChatMenuItemId.TERMINAL), layout.items(ChatMenuGroup.TOOLS))
        assertEquals(listOf(ChatMenuItemId.AUTO_COMPACT), layout.items(ChatMenuGroup.ADVANCED))
        assertEquals(1, reminderCount(layout))
    }

    @Test
    fun `saved v2 layout keeps an explicit root reminder and drops duplicate entries`() {
        val layout = ChatOverflowMenuOrderStore.restore(
            stored = "v2|REVISIT_REMINDER,group:ADVANCED|ADVANCED:AUTO_COMPACT,REVISIT_REMINDER|ADVANCED",
            legacy = null,
        )
        assertEquals(ChatMenuNode.Item(ChatMenuItemId.REVISIT_REMINDER), layout.roots.first())
        assertEquals(1, reminderCount(layout))
    }

    private fun reminderCount(layout: ChatMenuLayout): Int =
        (layout.roots.filterIsInstance<ChatMenuNode.Item>().map { it.id } +
            ChatMenuGroup.entries.flatMap { layout.items(it) }).count { it == ChatMenuItemId.REVISIT_REMINDER }

    @Test
    fun `default toggle is immutable and flips one group`() {
        val expanded = default.toggleDefault(ChatMenuGroup.TOOLS)
        assertNotSame(default, expanded)
        assertEquals(false, ChatMenuGroup.TOOLS in expanded.collapsed)
        assertEquals(true, ChatMenuGroup.CONTEXT in expanded.collapsed)
    }
}
