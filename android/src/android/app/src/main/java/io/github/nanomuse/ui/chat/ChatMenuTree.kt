package io.github.nanomuse.ui.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.openminis.app.R

/**
 * Renders the saved chat menu layout as a compact, in-place expandable tree.
 * Expansion state is intentionally local to this menu composition, so each
 * opening starts from the user's configured defaults.
 */
@Composable
internal fun ChatMenuTree(
    layout: ChatMenuLayout,
    isVisible: (ChatMenuItemId) -> Boolean,
    content: @Composable (ChatMenuItemId) -> Unit,
) {
    var expandedGroups by remember(layout) { mutableStateOf(layout.collapsed.toSet().let { collapsed ->
        ChatMenuGroup.entries.filterNot { it in collapsed }.toSet()
    }) }
    val roots = layout.visibleRoots(isVisible)

    roots.forEach { node ->
        when (node) {
            is ChatMenuNode.Item -> content(node.id)
            is ChatMenuNode.Group -> {
                val group = node.group
                val expanded = group in expandedGroups
                val label = stringResource(group.labelRes)
                val stateLabel = stringResource(
                    if (expanded) R.string.nm_chat_menu_expanded else R.string.nm_chat_menu_collapsed,
                )
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = when (group) {
                                    ChatMenuGroup.TOOLS -> Icons.Filled.Folder
                                    ChatMenuGroup.CONTEXT -> Icons.Filled.AccountTree
                                    ChatMenuGroup.ADVANCED -> Icons.Filled.MoreHoriz
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = label,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Icon(
                                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        expandedGroups = if (expanded) expandedGroups - group else expandedGroups + group
                    },
                    modifier = Modifier
                        .testTag("chat-menu-group-${group.name}")
                        .semantics {
                            contentDescription = label
                            stateDescription = stateLabel
                        },
                )
                if (expanded) {
                    Column(
                        modifier = Modifier
                            .padding(start = 20.dp, end = 8.dp, bottom = 4.dp)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(topStart = 1.dp, bottomStart = 1.dp),
                            )
                            .padding(start = 5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                    ) {
                        layout.items(group).filter(isVisible).forEach { id -> content(id) }
                    }
                }
            }
        }
    }
}
