package io.github.nanomuse.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private sealed interface OrderRow {
    val key: String
    data class RootItem(val id: ChatMenuItemId) : OrderRow { override val key = ChatMenuNode.Item(id).key }
    data class Group(val id: ChatMenuGroup) : OrderRow { override val key = ChatMenuNode.Group(id).key }
    data class Child(val id: ChatMenuItemId, val group: ChatMenuGroup) : OrderRow {
        override val key = ChatMenuNode.Item(id).key
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMenuOrderSheet(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var layout by remember { mutableStateOf(ChatOverflowMenuOrderStore.load(context)) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()

    fun update(next: ChatMenuLayout) {
        if (next == layout) return
        layout = next
        ChatOverflowMenuOrderStore.save(context, next)
    }

    fun rowsFor(current: ChatMenuLayout): List<OrderRow> = buildList {
        current.roots.forEach { node ->
            when (node) {
                is ChatMenuNode.Item -> add(OrderRow.RootItem(node.id))
                is ChatMenuNode.Group -> {
                    add(OrderRow.Group(node.group))
                    current.items(node.group).forEach { add(OrderRow.Child(it, node.group)) }
                }
            }
        }
        // Empty groups are still available for configuration and assignment.
        ChatMenuGroup.entries.filter { group -> current.roots.none { it.key == ChatMenuNode.Group(group).key } }
            .forEach { add(OrderRow.Group(it)) }
    }

    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val fromKey = from.key as? String ?: return@rememberReorderableLazyListState
        val toKey = to.key as? String ?: return@rememberReorderableLazyListState
        update(layout.move(fromKey, toKey))
    }

    fun move(row: OrderRow, delta: Int) {
        val siblings = when (row) {
            is OrderRow.Group -> layout.roots.map { it.key }
            is OrderRow.RootItem -> layout.roots.map { it.key }
            is OrderRow.Child -> layout.items(row.group).map { ChatMenuNode.Item(it).key }
        }
        val index = siblings.indexOf(row.key)
        if (index < 0) return
        val targetKey = siblings.getOrNull(index + delta) ?: return
        update(layout.move(row.key, targetKey))
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.nm_chat_menu_customize_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    modifier = Modifier.testTag("chat-menu-order-reset"),
                    onClick = {
                        ChatOverflowMenuOrderStore.reset(context)
                        layout = ChatOverflowMenuOrderStore.defaultLayout
                    },
                ) { Text(stringResource(R.string.nm_chat_menu_customize_reset)) }
                TextButton(
                    modifier = Modifier.testTag("chat-menu-order-done"),
                    onClick = onDismiss,
                ) { Text(stringResource(R.string.nm_a11y_done)) }
            }
            Text(
                text = stringResource(R.string.nm_chat_menu_customize_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(rowsFor(layout), key = { it.key }) { row ->
                    ReorderableItem(state = reorderState, key = row.key) { dragging ->
                        val dragHandleModifier = Modifier.draggableHandle()
                        when (row) {
                            is OrderRow.Group -> GroupRow(
                                group = row.id,
                                layout = layout,
                                dragging = dragging,
                                dragHandleModifier = dragHandleModifier,
                                onToggle = { update(layout.toggleDefault(row.id)) },
                                onMove = { move(row, it) },
                            )
                            is OrderRow.RootItem -> MenuItemRow(
                                item = row.id,
                                parent = null,
                                layout = layout,
                                dragging = dragging,
                                dragHandleModifier = dragHandleModifier,
                                onAssign = { update(layout.assign(row.id, it)) },
                                onMove = { move(row, it) },
                            )
                            is OrderRow.Child -> MenuItemRow(
                                item = row.id,
                                parent = row.group,
                                layout = layout,
                                dragging = dragging,
                                dragHandleModifier = dragHandleModifier,
                                onAssign = { update(layout.assign(row.id, it)) },
                                onMove = { move(row, it) },
                                indented = true,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun GroupRow(
    group: ChatMenuGroup,
    layout: ChatMenuLayout,
    dragging: Boolean,
    dragHandleModifier: Modifier,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = if (dragging) 3.dp else 1.dp,
        color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("chat-menu-order-group-${group.name}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DragGrip(dragHandleModifier)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(
                    stringResource(group.labelRes),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (layout.items(group).isEmpty()) {
                    Text(
                        stringResource(R.string.nm_chat_menu_group_empty),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.nm_chat_menu_fold_default),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
                Switch(
                    checked = group in layout.collapsed,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier
                        .size(width = 48.dp, height = 32.dp)
                        .testTag("chat-menu-order-default-collapsed-${group.name}"),
                )
            }
            MoveButtons(
                key = ChatMenuNode.Group(group).key,
                onMove = onMove,
            )
        }
    }
}

@Composable
private fun MenuItemRow(
    item: ChatMenuItemId,
    parent: ChatMenuGroup?,
    layout: ChatMenuLayout,
    dragging: Boolean,
    dragHandleModifier: Modifier,
    onAssign: (ChatMenuGroup?) -> Unit,
    onMove: (Int) -> Unit,
    indented: Boolean = false,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        tonalElevation = if (dragging) 3.dp else 0.dp,
        color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indented) 18.dp else 0.dp)
            .testTag("chat-menu-order-root-${item.name}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DragGrip(dragHandleModifier)
            Text(
                stringResource(item.labelRes),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp).clickable { menuOpen = true },
            )
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(34.dp).testTag("chat-menu-order-assign-${item.name}"),
            ) {
                Icon(
                    Icons.Outlined.Folder,
                    contentDescription = stringResource(R.string.nm_chat_menu_assign_group),
                    modifier = Modifier.size(19.dp),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.nm_chat_menu_root)) },
                    onClick = { menuOpen = false; onAssign(null) },
                    modifier = Modifier.testTag("chat-menu-order-assign-option-${item.name}-ROOT"),
                )
                ChatMenuGroup.entries.forEach { group ->
                    DropdownMenuItem(
                        text = { Text(stringResource(group.labelRes)) },
                        onClick = { menuOpen = false; onAssign(group) },
                        modifier = Modifier.testTag("chat-menu-order-assign-option-${item.name}-${group.name}"),
                    )
                }
            }
            MoveButtons(key = ChatMenuNode.Item(item).key, onMove = onMove)
        }
    }
}

@Composable
private fun DragGrip(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Filled.DragHandle,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .padding(6.dp)
            .size(20.dp),
    )
}

@Composable
private fun MoveButtons(key: String, onMove: (Int) -> Unit) {
    Row {
        IconButton(
            onClick = { onMove(-1) },
            modifier = Modifier.size(32.dp).testTag("chat-menu-order-move-up-$key"),
        ) {
            Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.nm_chat_menu_move_up))
        }
        IconButton(
            onClick = { onMove(1) },
            modifier = Modifier.size(32.dp).testTag("chat-menu-order-move-down-$key"),
        ) {
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.nm_chat_menu_move_down))
        }
    }
}
