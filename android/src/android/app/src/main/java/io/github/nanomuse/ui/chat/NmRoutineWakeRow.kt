package io.github.nanomuse.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import io.github.nanomuse.chat.RoutineWakes

/**
 * A user row that a routine sent (`RoutineWakes`) is one quiet line on the person's side,
 * "Routine · Morning brief · 08:00", not a bubble in their voice; any other row is [bubble].
 * [messageId] is the database row's id.
 */
@Composable
internal fun NmRoutineWakeRow(
    wakes: State<Map<String, RoutineWakes.Wake>>,
    messageId: String,
    bubble: @Composable () -> Unit,
) {
    val wake = rememberChatRowValue(wakes, messageId).value
    if (wake == null) {
        bubble()
        return
    }
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(
            text = stringResource(R.string.nm_routine_wake_caption, wake.label, wake.time),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}
