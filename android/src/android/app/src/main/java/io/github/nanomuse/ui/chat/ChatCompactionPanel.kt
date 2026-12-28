package io.github.nanomuse.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.openminis.app.R
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.ChatViewModel.CompactInterruption
import com.openminis.app.ui.chat.ChatViewModel.CompactInterruptionReason
import com.openminis.app.ui.chat.ChatViewModel.CompactPhase
import com.openminis.app.ui.chat.ChatViewModel.CompactProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** The footer owns the subscription so a stream delta never invalidates the transcript. */
@Composable
internal fun ChatCompactionHost(
    sessionId: String,
    progress: StateFlow<CompactProgress?>,
    interruption: StateFlow<CompactInterruption?>,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    key(sessionId, progress, interruption) {
        val active by progress.collectAsState()
        val stopped by interruption.collectAsState()
        if (active != null || stopped != null) {
            ChatCompactionPanel(active, stopped, onStop, onResume, onDismiss, modifier)
        }
    }
}

@Composable
private fun ChatCompactionPanel(
    active: CompactProgress?,
    interruption: CompactInterruption?,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    val progress = active ?: interruption?.progress
    val rejection = interruption?.takeIf { active == null && it.reason == CompactInterruptionReason.NO_REDUCTION }
    // Keep details open if this run stops, but start a new run collapsed.
    var expanded by remember(progress?.startedAtMs) { mutableStateOf(false) }
    val status = when {
        active != null -> when (active.phase) {
            CompactPhase.PREPARING -> R.string.nm_compact_preparing
            CompactPhase.STREAMING -> R.string.nm_compact_streaming
            CompactPhase.CONTINUING -> R.string.nm_compact_continuing
            CompactPhase.SAVING -> R.string.nm_compact_saving
        }
        else -> when (interruption?.reason) {
            CompactInterruptionReason.CANCELED -> R.string.nm_compact_canceled
            CompactInterruptionReason.INCOMPLETE -> R.string.nm_context_compact_incomplete
            CompactInterruptionReason.NO_REDUCTION -> R.string.nm_compact_summary_not_used
            CompactInterruptionReason.FAILED -> R.string.nm_compact_failed
            CompactInterruptionReason.INTERRUPTED, null -> R.string.nm_compact_interrupted
        }
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(status),
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelLarge,
                )
                if (progress != null) {
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(
                            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = stringResource(
                                if (expanded) R.string.nm_compact_hide_details else R.string.nm_compact_show_details,
                            ),
                        )
                    }
                }
                if (active != null) {
                    IconButton(onClick = onStop) {
                        Icon(Icons.Filled.Stop, contentDescription = stringResource(R.string.nm_compact_stop))
                    }
                } else {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close))
                    }
                }
            }
            val expandedProgress = if (expanded) progress else null
            if (rejection != null || expandedProgress != null) {
                // Keep controls outside the scroll area and start a new rejection at its explanation.
                key(rejection != null) {
                    ChatCompactionDetails(expandedProgress, running = active != null, rejection = rejection)
                }
            }
            if (active == null && interruption?.canResume == true) {
                TextButton(onClick = onResume, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.nm_compact_resume))
                }
            }
        }
    }
}

@Composable
private fun ChatCompactionDetails(
    progress: CompactProgress?,
    running: Boolean,
    rejection: CompactInterruption?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 144.dp)
            .verticalScroll(rememberScrollState()).padding(end = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (rejection != null) {
            ChatCompactionMetric(stringResource(R.string.nm_context_compact_no_gain))
            val before = rejection.beforeTokens
            val after = rejection.afterTokens
            if (before != null && after != null) {
                ChatCompactionMetric(stringResource(R.string.nm_compact_context_token_estimates, before, after))
            }
        }
        if (progress != null) {
            progress.segmentIndex?.let { segment ->
                val total = progress.segmentCount
                ChatCompactionMetric(
                    if (total == null) stringResource(R.string.nm_compact_segment, segment)
                    else stringResource(R.string.nm_compact_segment_total, segment, total),
                )
            }
            ChatCompactionMetric(stringResource(R.string.nm_compact_chars, progress.receivedChars))
            if (running) {
                val lastDeltaAt = progress.lastDeltaAtMillis
                if (lastDeltaAt == null) {
                    ChatCompactionMetric(stringResource(R.string.nm_compact_no_delta))
                } else {
                    ChatCompactionDeltaAge(lastDeltaAt)
                }
            }
            ChatCompactionMetric(stringResource(R.string.nm_compact_attempts, progress.continuationAttempts))
            ChatCompactionMetric(stringResource(R.string.nm_compact_retries, progress.retryCount))
        }
    }
}

@Composable
private fun ChatCompactionMetric(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ChatCompactionDeltaAge(lastDeltaAt: Long) {
    var now by remember(lastDeltaAt) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lastDeltaAt) {
        while (true) {
            val age = (now - lastDeltaAt).coerceAtLeast(0L)
            delay(1_000L - age % 1_000L)
            now = System.currentTimeMillis()
        }
    }
    ChatCompactionMetric(stringResource(R.string.nm_compact_delta_age, (now - lastDeltaAt).coerceAtLeast(0L) / 1_000L))
}

@Composable
internal fun ChatCompactBeforeSendHost(viewModel: ChatViewModel) {
    val show by viewModel.showCompactBeforeSendPrompt.collectAsState()
    if (!show) return
    val directAllowed by viewModel.pendingDirectSendAllowed.collectAsState()
    ChatCompactBeforeSendDialog(
        directAllowed = directAllowed,
        onCancel = viewModel::cancelCompactBeforeSend,
        onCompact = { viewModel.compactAndSendPending(alsoEnableAutoCompact = false) },
        onEnableAuto = { viewModel.compactAndSendPending(alsoEnableAutoCompact = true) },
        onDirect = viewModel::sendPendingWithoutCompacting,
    )
}

@Composable
internal fun ChatCompactBeforeSendDialog(
    directAllowed: Boolean,
    onCancel: () -> Unit,
    onCompact: () -> Unit,
    onEnableAuto: () -> Unit,
    onDirect: () -> Unit,
) {
    Dialog(onDismissRequest = onCancel) {
        Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 6.dp) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text(
                    text = stringResource(R.string.context_near_capacity_title),
                    modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(
                        if (directAllowed) R.string.nm_compact_send_estimated else R.string.nm_compact_send_blocked,
                    ),
                    modifier = Modifier.padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (directAllowed) {
                    ChatCompactionDialogAction(stringResource(R.string.nm_compact_send_once), onDirect)
                }
                ChatCompactionDialogAction(stringResource(R.string.context_compact_and_send), onCompact)
                ChatCompactionDialogAction(stringResource(R.string.context_compact_and_enable_auto), onEnableAuto)
                ChatCompactionDialogAction(stringResource(R.string.cancel), onCancel)
            }
        }
    }
}

@Composable
private fun ChatCompactionDialogAction(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label, textAlign = TextAlign.Center)
    }
}
