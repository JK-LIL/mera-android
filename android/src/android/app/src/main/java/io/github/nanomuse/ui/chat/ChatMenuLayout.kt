package io.github.nanomuse.ui.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.openminis.app.R
import com.openminis.app.ui.settings.getAppearancePrefs

internal enum class ChatMenuGroup(@StringRes val labelRes: Int) {
    TOOLS(R.string.nm_chat_menu_group_tools),
    CONTEXT(R.string.nm_chat_menu_group_context),
    ADVANCED(R.string.nm_chat_menu_group_advanced),
}

internal sealed interface ChatMenuNode {
    val key: String

    data class Item(val id: ChatMenuItemId) : ChatMenuNode {
        override val key: String get() = id.name
    }

    data class Group(val group: ChatMenuGroup) : ChatMenuNode {
        override val key: String get() = "group:${group.name}"
    }
}

internal data class ChatMenuLayout(
    val roots: List<ChatMenuNode>,
    val children: Map<ChatMenuGroup, List<ChatMenuItemId>>,
    val collapsed: Set<ChatMenuGroup>,
) {
    fun items(group: ChatMenuGroup): List<ChatMenuItemId> = children[group].orEmpty()

    fun parentOf(id: ChatMenuItemId): ChatMenuGroup? =
        ChatMenuGroup.entries.firstOrNull { id in items(it) }

    fun assign(id: ChatMenuItemId, group: ChatMenuGroup?): ChatMenuLayout {
        val parent = parentOf(id)
        if (parent == group) return this
        val nextChildren = children.mapValues { (_, ids) -> ids - id }.toMutableMap()
        if (group != null) nextChildren[group] = nextChildren[group].orEmpty() + id
        val nextRoots = roots.filterNot { it is ChatMenuNode.Item && it.id == id }.toMutableList()
        if (group == null) nextRoots += ChatMenuNode.Item(id)
        return copy(roots = nextRoots, children = nextChildren)
    }

    fun move(fromKey: String, toKey: String): ChatMenuLayout {
        if (fromKey == toKey) return this
        val fromRootIndex = roots.indexOfFirst { it.key == fromKey }
        val toRootIndex = roots.indexOfFirst { it.key == toKey }
        if (fromRootIndex >= 0 || toRootIndex >= 0) {
            if (fromRootIndex < 0 || toRootIndex < 0) return this
            return copy(roots = roots.toMutableList().apply { add(toRootIndex, removeAt(fromRootIndex)) })
        }
        val fromId = ChatMenuItemId.entries.firstOrNull { it.name == fromKey } ?: return this
        val toId = ChatMenuItemId.entries.firstOrNull { it.name == toKey } ?: return this
        val parent = parentOf(fromId)
        if (parent != parentOf(toId)) return this
        if (parent != null) {
            val ids = items(parent)
            val fromIndex = ids.indexOf(fromId)
            val toIndex = ids.indexOf(toId)
            if (fromIndex < 0 || toIndex < 0) return this
            val changed = ids.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
            return copy(children = children + (parent to changed))
        }
        val fromIndex = roots.indexOfFirst { it is ChatMenuNode.Item && it.id == fromId }
        val toIndex = roots.indexOfFirst { it is ChatMenuNode.Item && it.id == toId }
        if (fromIndex < 0 || toIndex < 0) return this
        return copy(roots = roots.toMutableList().apply { add(toIndex, removeAt(fromIndex)) })
    }

    fun toggleDefault(group: ChatMenuGroup): ChatMenuLayout =
        copy(collapsed = if (group in collapsed) collapsed - group else collapsed + group)

    fun visibleRoots(isVisible: (ChatMenuItemId) -> Boolean): List<ChatMenuNode> =
        roots.mapNotNull { node ->
            when (node) {
                is ChatMenuNode.Item -> node.takeIf { isVisible(it.id) }
                is ChatMenuNode.Group -> node.takeIf { items(it.group).any(isVisible) }
            }
        }
}

internal object ChatOverflowMenuOrderStore {
    const val PREF_KEY = "nm.chat_menu_order"
    private const val LAYOUT_PREF_KEY = "nm.chat_menu_layout"

    val defaultOrder: List<ChatMenuItemId> = ChatMenuItemId.entries.toList()

    val defaultLayout: ChatMenuLayout
        get() = ChatMenuLayout(
            roots = listOf(
                ChatMenuNode.Item(ChatMenuItemId.SESSION_LOCK),
                ChatMenuNode.Item(ChatMenuItemId.NEW_CHAT),
                ChatMenuNode.Item(ChatMenuItemId.RENAME),
                ChatMenuNode.Item(ChatMenuItemId.MODEL),
                ChatMenuNode.Item(ChatMenuItemId.COMPACT_NOW),
                ChatMenuNode.Item(ChatMenuItemId.CLEAR_CHAT),
                ChatMenuNode.Group(ChatMenuGroup.TOOLS),
                ChatMenuNode.Group(ChatMenuGroup.CONTEXT),
                ChatMenuNode.Group(ChatMenuGroup.ADVANCED),
            ),
            children = mapOf(
                ChatMenuGroup.TOOLS to listOf(ChatMenuItemId.TERMINAL, ChatMenuItemId.BROWSER, ChatMenuItemId.CHAT_FILES),
                ChatMenuGroup.CONTEXT to listOf(ChatMenuItemId.SKILLS, ChatMenuItemId.MCPS, ChatMenuItemId.MEMORY),
                ChatMenuGroup.ADVANCED to listOf(
                    ChatMenuItemId.READ_REPLIES, ChatMenuItemId.TOKEN_USAGE, ChatMenuItemId.ENHANCED_CACHE,
                    ChatMenuItemId.FAST_MODE, ChatMenuItemId.AUTO_COMPACT, ChatMenuItemId.REVISIT_REMINDER,
                ),
            ),
            collapsed = ChatMenuGroup.entries.toSet(),
        )

    fun parse(raw: String?): List<ChatMenuItemId> {
        if (raw.isNullOrBlank()) return defaultOrder
        val known = ChatMenuItemId.entries.associateBy { it.name }
        val seen = LinkedHashSet<ChatMenuItemId>()
        raw.split(',').forEach { token -> known[token.trim()]?.let(seen::add) }
        defaultOrder.forEach(seen::add)
        return seen.toList()
    }

    fun load(context: Context): ChatMenuLayout {
        val prefs = getAppearancePrefs(context)
        return restore(prefs.getString(LAYOUT_PREF_KEY, null), prefs.getString(PREF_KEY, null))
    }

    fun restore(stored: String?, legacy: String?): ChatMenuLayout {
        if (!stored.isNullOrBlank()) decode(stored)?.let { return it }
        if (legacy.isNullOrBlank()) return defaultLayout
        val order = parse(legacy)
        if (order == defaultOrder) return defaultLayout
        // The flat format predates this item; parse's fallback order is not a saved placement.
        return normalize(ChatMenuLayout(
            roots = (order - ChatMenuItemId.REVISIT_REMINDER).map(ChatMenuNode::Item) +
                ChatMenuGroup.entries.map(ChatMenuNode::Group),
            children = emptyMap(),
            collapsed = ChatMenuGroup.entries.toSet(),
        ))
    }

    fun save(context: Context, layout: ChatMenuLayout) {
        getAppearancePrefs(context).edit()
            .putString(LAYOUT_PREF_KEY, encode(normalize(layout)))
            .apply()
    }

    fun reset(context: Context) {
        getAppearancePrefs(context).edit()
            .remove(PREF_KEY)
            .remove(LAYOUT_PREF_KEY)
            .apply()
    }

    private fun normalize(layout: ChatMenuLayout): ChatMenuLayout {
        val groups = ChatMenuGroup.entries.toSet()
        val seenItems = mutableSetOf<ChatMenuItemId>()
        val seenGroups = mutableSetOf<ChatMenuGroup>()
        val roots = mutableListOf<ChatMenuNode>()
        val children = ChatMenuGroup.entries.associateWith { mutableListOf<ChatMenuItemId>() }

        layout.roots.forEach { node ->
            when (node) {
                is ChatMenuNode.Item -> if (seenItems.add(node.id)) roots += node
                is ChatMenuNode.Group -> if (seenGroups.add(node.group)) roots += node
            }
        }
        ChatMenuGroup.entries.forEach { group ->
            layout.items(group).forEach { id ->
                if (seenItems.add(id)) children.getValue(group) += id
            }
        }
        // Add the reminder only when the saved layout does not place it already.
        if (seenItems.add(ChatMenuItemId.REVISIT_REMINDER)) {
            val advanced = children.getValue(ChatMenuGroup.ADVANCED)
            val autoCompactIndex = advanced.indexOf(ChatMenuItemId.AUTO_COMPACT)
            val insertionIndex = if (autoCompactIndex >= 0) autoCompactIndex + 1 else advanced.size
            advanced.add(insertionIndex, ChatMenuItemId.REVISIT_REMINDER)
        }
        ChatMenuItemId.entries.forEach { id ->
            if (seenItems.add(id)) roots += ChatMenuNode.Item(id)
        }
        ChatMenuGroup.entries.forEach { group ->
            if (seenGroups.add(group)) roots += ChatMenuNode.Group(group)
        }

        val grouped = children.values.flatten().toSet()
        return ChatMenuLayout(
            roots = roots.filterNot { it is ChatMenuNode.Item && it.id in grouped },
            children = children.mapValues { it.value.toList() },
            collapsed = layout.collapsed.intersect(groups),
        )
    }

    private fun encode(layout: ChatMenuLayout): String = buildString {
        append("v2|")
        append(layout.roots.joinToString(",") { it.key })
        append('|')
        append(ChatMenuGroup.entries.joinToString(";") { group ->
            "${group.name}:${layout.items(group).joinToString(",") { it.name }}"
        })
        append('|')
        append(layout.collapsed.joinToString(",") { it.name })
    }

    private fun decode(raw: String): ChatMenuLayout? = runCatching {
        val parts = raw.split('|')
        require(parts.size == 4 && parts[0] == "v2")
        val knownItems = ChatMenuItemId.entries.associateBy { it.name }
        val roots = parts[1].split(',').mapNotNull { key ->
            knownItems[key]?.let(ChatMenuNode::Item)
                ?: ChatMenuGroup.entries.firstOrNull { key == "group:${it.name}" }?.let(ChatMenuNode::Group)
        }.distinctBy { it.key }
        val children = ChatMenuGroup.entries.associateWith { group ->
            parts[2].split(';').firstOrNull { it.startsWith("${group.name}:") }
                ?.substringAfter(':')?.split(',')?.mapNotNull(knownItems::get)?.distinct().orEmpty()
        }
        val collapsed = parts[3].split(',').mapNotNull { token ->
            ChatMenuGroup.entries.firstOrNull { it.name == token }
        }.toSet()
        normalize(ChatMenuLayout(roots, children, collapsed))
    }.getOrNull()
}

@Composable
internal fun rememberChatMenuLayout(): ChatMenuLayout {
    val context = LocalContext.current
    var layout by remember(context) { mutableStateOf(ChatOverflowMenuOrderStore.load(context)) }
    DisposableEffect(context) {
        val prefs = getAppearancePrefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ChatOverflowMenuOrderStore.PREF_KEY || key == "nm.chat_menu_layout" || key == null) {
                layout = ChatOverflowMenuOrderStore.load(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return layout
}
