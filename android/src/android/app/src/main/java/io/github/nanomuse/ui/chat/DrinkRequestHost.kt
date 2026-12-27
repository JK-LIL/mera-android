package io.github.nanomuse.ui.chat

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.care.DrinkRequestGate
import io.github.nanomuse.care.DrinkRequestOutcome
import io.github.nanomuse.care.artRes
import io.github.nanomuse.care.nameRes
import io.github.nanomuse.ui.home.MuseTones

/** This checkout is part of the chat footer, never a remote or system approval. */
@Composable
internal fun DrinkRequestHost(gate: DrinkRequestGate, sessionId: String, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    val host = remember(gate, sessionId, owner) { DrinkRequestGate.ChatHost() }
    DisposableEffect(gate, host, owner) {
        val lifecycle = owner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> gate.showHost(host)
                Lifecycle.Event.ON_PAUSE -> gate.hideHost(host)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            gate.hideHost(host)
        }
    }
    val context = LocalContext.current
    LaunchedEffect(gate, host, context) {
        gate.checkoutFailure.collect { (source, outcome) ->
            if (source === host) {
                val message = when (outcome) {
                    DrinkRequestOutcome.TOO_POOR -> R.string.nm_drink_request_too_poor
                    DrinkRequestOutcome.QUOTE_CHANGED -> R.string.nm_drink_request_changed
                    else -> R.string.nm_drink_request_error
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val card by gate.card.collectAsState()
    val shown = card ?: return
    if (!gate.isShownTo(host, shown)) return
    val quote = shown.quote
    val balance = quote.balance ?: return
    val free = quote.price == 0
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        color = MuseTones.surface,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Image(painterResource(quote.drink.artRes), contentDescription = null, modifier = Modifier.size(44.dp))
                Column {
                    Text(stringResource(R.string.nm_drink_request_title), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(quote.drink.nameRes), style = MaterialTheme.typography.titleSmall)
                }
            }
            Text(
                text = if (free) stringResource(R.string.nm_drink_request_inventory)
                    else stringResource(R.string.nm_drink_request_price, quote.price),
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(stringResource(R.string.nm_care_balance, balance), style = MaterialTheme.typography.bodySmall)
            Button(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MuseTones.action),
                onClick = { gate.answer(host, shown, approve = true) },
            ) {
                Text(stringResource(if (free) R.string.nm_drink_request_serve else R.string.nm_drink_request_pay))
            }
            TextButton(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                onClick = { gate.answer(host, shown, approve = false) },
            ) {
                Text(stringResource(R.string.nm_drink_request_decline))
            }
        }
    }
}
