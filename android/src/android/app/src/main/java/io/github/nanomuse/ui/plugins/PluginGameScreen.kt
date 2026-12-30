// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.plugins

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.nanomuse.care.CareMood
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.interactions.InteractionGameResult
import io.github.nanomuse.interactions.InteractionRun
import io.github.nanomuse.plugins.runtime.PluginRuntime
import io.github.nanomuse.plugins.store.PluginGameSession
import io.github.nanomuse.plugins.store.PluginStores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A chat run exists only after the user starts a game in the originating conversation. */
@Composable
internal fun PluginGameScreen(
    run: InteractionRun,
    onFinished: (InteractionGameResult) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val currentCancel by rememberUpdatedState(onCancel)
    val currentFinished by rememberUpdatedState(onFinished)
    val mood by rememberUpdatedState(MeraCare.state().mood)
    var ending by remember(run) { mutableStateOf(false) }
    var ready by remember(run) { mutableStateOf(false) }
    var session by remember(run) { mutableStateOf<PluginGameSession?>(null) }
    val mounting = remember(run) { mutableStateOf(false) }
    val cancel: () -> Unit = {
        if (!ending) {
            ending = true
            currentCancel()
        }
    }

    LaunchedEffect(context, run) {
        var opened: PluginGameSession? = null
        try {
            val operation = pluginResult {
                withContext(Dispatchers.IO) {
                    PluginStores.get(context).openGame(run.game, run.scope.account).also { opened = it }
                }
            }
            when (operation) {
                is PluginUiResult.Error -> cancel()
                is PluginUiResult.Value -> if (!ending) {
                    session = operation.value
                    awaitCancellation()
                }
            }
        } finally {
            // The runtime owns teardown once mounted, including rollback on startup failure.
            if (!mounting.value) opened?.let { pluginCleanup.launch { it.close() } }
        }
    }

    if (ending) return
    Dialog(
        onDismissRequest = cancel,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(modifier.fillMaxSize().testTag("plugin_game_screen")) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PluginBackButton(cancel, "plugin_game_back")
                    Text(run.game.title, style = MaterialTheme.typography.titleLarge)
                }
                Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                    session?.let { game ->
                        PluginRuntime(
                            session = game,
                            mood = { if (mood == CareMood.HAPPY) "happy" else "normal" },
                            onReady = { ready = true },
                            onFeedback = {},
                            onFailure = { cancel() },
                            modifier = Modifier.fillMaxSize(),
                            onGameResult = { result ->
                                if (!ending) {
                                    ending = true
                                    currentFinished(result)
                                }
                            },
                        )
                        SideEffect { mounting.value = true }
                    }
                    if (!ready) CircularProgressIndicator()
                }
            }
        }
    }
}
