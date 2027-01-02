// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.openminis.app.R
import io.github.nanomuse.care.CareResult
import io.github.nanomuse.care.artRes
import io.github.nanomuse.care.nameRes
import io.github.nanomuse.interactions.InteractionCard
import io.github.nanomuse.interactions.InteractionDelivery
import io.github.nanomuse.interactions.InteractionGameOutcome
import io.github.nanomuse.interactions.InteractionStatus

@Composable
internal fun ChatInteractionCard(
    card: InteractionCard,
    enabled: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .testTag("mera_interaction_card_${card.id}"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val game = card.game
            val quote = card.quote
            when {
                game != null -> {
                    Text(game.title, style = MaterialTheme.typography.titleSmall)
                    if (card.status == InteractionStatus.PENDING) {
                        Text(game.description, style = MaterialTheme.typography.bodyMedium)
                        InteractionNote(game.rules)
                    }
                }
                quote != null -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(quote.drink.artRes),
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                        )
                        Column {
                            InteractionNote(stringResource(R.string.nm_drink_request_title))
                            Text(stringResource(quote.drink.nameRes), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    if (card.status == InteractionStatus.PENDING) {
                        val price = if (quote.price == 0) R.string.nm_drink_request_inventory
                            else R.string.nm_drink_request_price
                        InteractionNote(stringResource(price, quote.price))
                        quote.balance?.let { InteractionNote(stringResource(R.string.nm_care_balance, it)) }
                    }
                }
            }

            val settlement = card.settlement
            if (card.status != InteractionStatus.PENDING) {
                val status = when (card.status) {
                    InteractionStatus.PENDING -> error("Pending cards have no result")
                    InteractionStatus.RUNNING -> R.string.nm_interaction_game_running
                    InteractionStatus.COMPLETED -> when {
                        quote != null -> R.string.nm_interaction_drink_served
                        settlement?.gameResult?.outcome == InteractionGameOutcome.ABANDONED ->
                            R.string.nm_interaction_game_ended
                        else -> R.string.nm_interaction_game_complete
                    }
                    InteractionStatus.DECLINED -> R.string.nm_interaction_declined
                    InteractionStatus.INVALIDATED -> when (card.failure) {
                        CareResult.QUOTE_CHANGED -> R.string.nm_drink_request_changed
                        CareResult.TOO_POOR -> R.string.nm_drink_request_too_poor
                        else -> if (quote != null) R.string.nm_drink_request_error
                            else R.string.nm_interaction_unavailable
                    }
                }
                InteractionNote(
                    stringResource(status),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (card.status == InteractionStatus.COMPLETED) {
                    settlement?.gameResult?.rally?.let { r ->
                        val level = when (r.level) {
                            1 -> R.string.nm_rally_normal
                            2 -> R.string.nm_rally_hard
                            else -> R.string.nm_rally_hell
                        }
                        InteractionNote(stringResource(R.string.nm_rally_score, stringResource(level),
                            r.player, r.mera, r.best, r.smashes, r.corners))
                    }
                    settlement?.gameResult?.starsLit?.let {
                        InteractionNote(stringResource(R.string.nm_interaction_event_stars, it))
                    }
                    settlement?.gameResult?.focusSeconds?.let {
                        InteractionNote(stringResource(R.string.nm_interaction_event_focus, it))
                    }
                    val delta = settlement?.coinDelta
                    val before = settlement?.coinsBefore
                    val after = settlement?.coinsAfter
                    if (delta != null && before != null && after != null) {
                        val change = if (delta > 0) "+$delta" else delta.toString()
                        InteractionNote(stringResource(R.string.nm_interaction_event_coins, change, before, after))
                    }
                }
            }

            when {
                card.status == InteractionStatus.PENDING -> {
                    val acceptLabel = when {
                        game != null -> R.string.nm_interaction_game_start
                        quote?.price == 0 -> R.string.nm_drink_request_serve
                        else -> R.string.nm_drink_request_pay
                    }
                    Button(
                        onClick = onAccept,
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("mera_interaction_accept_${card.id}"),
                    ) {
                        Text(stringResource(acceptLabel))
                    }
                    TextButton(
                        onClick = onDecline,
                        enabled = enabled,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                            .testTag("mera_interaction_decline_${card.id}"),
                    ) {
                        Text(stringResource(
                            if (game != null) R.string.nm_interaction_game_later else R.string.nm_drink_request_decline,
                        ))
                    }
                }
                game != null && card.status == InteractionStatus.COMPLETED -> {
                    TextButton(
                        onClick = onAccept,
                        enabled = enabled,
                        modifier = Modifier.align(Alignment.End).testTag("mera_interaction_replay_${card.id}"),
                    ) {
                        Text(stringResource(R.string.nm_interaction_game_replay))
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractionNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private val InteractionDelivery.label: Int
    get() = when (this) {
        InteractionDelivery.QUEUED -> R.string.nm_interaction_event_queued
        InteractionDelivery.SENDING -> R.string.nm_interaction_event_sending
        InteractionDelivery.SENT -> R.string.nm_interaction_event_sent
        InteractionDelivery.FAILED -> R.string.nm_interaction_event_failed
    }

@Composable
internal fun ChatInteractionEventRow(
    eventId: String,
    status: InteractionDelivery,
    onOpen: () -> Unit,
    enabled: Boolean,
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        TextButton(
            onClick = onOpen,
            enabled = enabled,
            modifier = Modifier.testTag("mera_interaction_event_$eventId")
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                text = stringResource(status.label),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                color = if (status == InteractionDelivery.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun ChatInteractionEventDialog(
    eventId: String,
    originalText: String,
    status: InteractionDelivery,
    retryEnabled: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nm_interaction_event_original)) },
        text = {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            // This event window leaves the conversation behind it at its usual opacity.
            SideEffect { window?.setDimAmount(0f) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status != InteractionDelivery.SENT) {
                    InteractionNote(
                        stringResource(status.label),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                SelectionContainer(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = originalText,
                        modifier = Modifier.testTag("mera_interaction_event_original"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        dismissButton = if (status == InteractionDelivery.FAILED) {
            {
                TextButton(
                    onClick = onRetry,
                    enabled = retryEnabled,
                    modifier = Modifier.testTag("mera_interaction_retry_$eventId"),
                ) {
                    Text(stringResource(R.string.nm_interaction_event_retry))
                }
            }
        } else null,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
    )
}
