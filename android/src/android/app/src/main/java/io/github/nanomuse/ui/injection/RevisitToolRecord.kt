package io.github.nanomuse.ui.injection

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.openminis.app.ui.theme.ChatColors

/** A local user-turn tool record, never an executable pill or a standalone message. */
@Composable
internal fun RevisitToolRecord(notice: String, modifier: Modifier = Modifier) {
    if (notice.isBlank()) return
    val shape = RoundedCornerShape(12.dp)
    DisableSelection {
        Row(
            modifier = modifier
                .background(ChatColors.toolCapsuleBg, shape)
                .border(0.5.dp, ChatColors.toolBorder, shape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Schedule,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = ChatColors.secondaryText,
            )
            Text(
                text = notice,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodySmall,
                color = ChatColors.primaryText,
            )
        }
    }
}
