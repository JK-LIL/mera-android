package io.github.nanomuse.ui.plugins

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ui.settings.SettingsRow
import com.openminis.app.ui.settings.SettingsScaffold
import com.openminis.app.ui.settings.SettingsSection
import io.github.nanomuse.care.CareMood
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.plugins.api.InstalledPlugin
import io.github.nanomuse.plugins.api.PluginSession
import io.github.nanomuse.plugins.runtime.PluginRuntime
import io.github.nanomuse.plugins.runtime.PluginRuntimeFailure
import io.github.nanomuse.plugins.runtime.PluginRuntimeFeedback
import io.github.nanomuse.plugins.store.PluginStores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PluginActivitiesScreen(
    feedbackResult: String?,
    onFeedbackConsumed: () -> Unit,
    onBack: () -> Unit,
    onManage: () -> Unit,
    onActivity: (String) -> Unit,
) {
    val account = pluginAccount()
    SettingsScaffold(
        title = stringResource(R.string.nm_plugin_activities),
        navigation = { PluginBackButton(onBack) },
    ) {
        Column(Modifier.testTag("plugin_activities")) {
            TextButton(onClick = onManage, modifier = Modifier.padding(start = 16.dp).testTag("plugin_activities_manage")) {
                Text(stringResource(R.string.nm_plugin_manage))
            }
            if (account == null) PluginProgress() else key(account) {
                Activities(account, feedbackResult, onFeedbackConsumed, onManage, onActivity)
            }
        }
    }
}

@Composable
private fun Activities(
    account: String,
    feedbackResult: String?,
    onFeedbackConsumed: () -> Unit,
    onManage: () -> Unit,
    onActivity: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    var list by remember { mutableStateOf<PluginUiResult<List<InstalledPlugin>>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(account, reload) {
        list = pluginResult { withContext(Dispatchers.IO) {
            PluginStores.get(context).list(expectedAccountKey = account).filter { it.enabled }
        } }
    }

    var feedback by remember { mutableStateOf<PluginRuntimeFeedback?>(null) }
    LaunchedEffect(feedbackResult, account) {
        if (feedbackResult == null) return@LaunchedEffect
        // The result contains a host enum only; reject results belonging to a different account.
        val kind = feedbackResult.substringBefore('\n')
        if (feedbackResult.substringAfter('\n', missingDelimiterValue = "\n") == account &&
            withContext(Dispatchers.IO) { PluginStores.accountKey(context) } == account
        ) {
            feedback = PluginRuntimeFeedback.entries.firstOrNull { it.name == kind }
        }
        onFeedbackConsumed()
    }
    feedback?.let { PluginFeedback(it, onDismiss = { feedback = null }) }

    when (val result = list) {
        null -> PluginProgress()
        is PluginUiResult.Error -> {
            PluginErrorNotice(result)
            TextButton(onClick = { list = null; reload++ }, modifier = Modifier.padding(start = 16.dp)) {
                Text(stringResource(R.string.nm_plugin_reload))
            }
        }
        is PluginUiResult.Value -> {
            if (result.value.isEmpty()) {
                PluginNotice(stringResource(R.string.nm_plugin_no_activities))
                TextButton(onClick = onManage, modifier = Modifier.padding(start = 16.dp)) {
                    Text(stringResource(R.string.nm_plugin_title))
                }
            } else {
                SettingsSection {
                    result.value.forEachIndexed { index, plugin ->
                        val id = plugin.manifest.id
                        key(id) {
                            Box(Modifier.fillMaxWidth().testTag("plugin_activity_$id")
                                .clickable(role = Role.Button) { onActivity(id) }) {
                                SettingsRow(
                                    title = plugin.manifest.name,
                                    subtitle = stringResource(R.string.nm_plugin_version, plugin.manifest.version, id),
                                    showDivider = index != result.value.lastIndex,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PluginActivityScreen(id: String, onBack: (String?) -> Unit) {
    val account = pluginAccount()
    if (account == null) {
        SettingsScaffold(
            title = stringResource(R.string.nm_plugin_activities),
            navigation = { PluginBackButton({ onBack(null) }, "plugin_runtime_back") },
            scrollable = false,
        ) { PluginProgress() }
        return
    }
    key(account, id) { ActivityRun(id, account, onBack) }
}

@Composable
private fun ActivityRun(id: String, account: String, onBack: (String?) -> Unit) {
    val context = LocalContext.current.applicationContext
    var launch by remember { mutableStateOf<PluginSession?>(null) }
    var failure by remember { mutableStateOf<PluginUiResult.Error?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<PluginRuntimeFeedback?>(null) }
    val mood by rememberUpdatedState(MeraCare.state().mood)
    val back: () -> Unit = {
        if (!closing) {
            closing = true
            launch = null
            onBack(feedback?.let { "${it.name}\n$account" })
        }
    }
    BackHandler(onBack = back)

    LaunchedEffect(id, account, reload) {
        var opened: PluginSession? = null
        try {
            when (val result = pluginResult { withContext(Dispatchers.IO) {
                PluginStores.get(context).open(id, expectedAccountKey = account).also { opened = it }
            } }) {
                is PluginUiResult.Value -> if (!closing) launch = result.value
                is PluginUiResult.Error -> failure = result
            }
        } finally {
            // From here PluginRuntime owns a mounted session, including teardown on navigation.
            opened?.takeUnless { it === launch }?.let { session -> pluginCleanup.launch { session.close() } }
        }
    }

    SettingsScaffold(
        title = launch?.manifest?.name ?: stringResource(R.string.nm_plugin_activities),
        navigation = { PluginBackButton(back, "plugin_runtime_back") },
        scrollable = false,
    ) {
        Box(Modifier.fillMaxSize().testTag("plugin_runtime")) {
            val problem = failure
            if (problem != null) {
                Column(
                    Modifier.align(Alignment.TopCenter).widthIn(max = 520.dp).fillMaxWidth()
                        .testTag("plugin_runtime_error"),
                ) {
                    PluginErrorNotice(problem)
                    TextButton(
                        onClick = { failure = null; reload++ },
                        modifier = Modifier.padding(start = 16.dp).testTag("plugin_runtime_reload"),
                    ) { Text(stringResource(R.string.nm_plugin_reload)) }
                }
            } else if (!closing) {
                launch?.let { session ->
                    key(session) {
                        PluginRuntime(
                            session = session,
                            mood = { when (mood) { CareMood.NORMAL -> "normal"; CareMood.HAPPY -> "happy" } },
                            onReady = { if (launch === session) ready = true },
                            onFeedback = { if (launch === session) feedback = it },
                            onFailure = {
                                if (launch === session) {
                                    launch = null
                                    ready = false
                                    failure = it.notice()
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (!ready) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}

private fun PluginRuntimeFailure.notice(): PluginUiResult.Error = PluginUiResult.Error(
    when (this) {
        PluginRuntimeFailure.WEBVIEW_UNAVAILABLE -> R.string.nm_plugin_error_webview
        PluginRuntimeFailure.ENTRY_LOAD_FAILED -> R.string.nm_plugin_error_entry
        PluginRuntimeFailure.READY_TIMEOUT -> R.string.nm_plugin_error_timeout
        PluginRuntimeFailure.RENDERER_GONE -> R.string.nm_plugin_error_renderer
        PluginRuntimeFailure.SESSION_INVALID -> R.string.nm_plugin_error_unavailable
    },
    name,
)

@Composable
internal fun PluginProgress() {
    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp))
    }
}

@Composable
internal fun PluginNotice(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp))
}

@Composable
internal fun PluginErrorNotice(error: PluginUiResult.Error) {
    Column(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(error.message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.nm_plugin_error_code, error.code), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PluginFeedback(feedback: PluginRuntimeFeedback, onDismiss: () -> Unit) {
    val (avatar, message) = when (feedback) {
        PluginRuntimeFeedback.COMPLETED -> R.drawable.nm_avatar_happy to R.string.nm_plugin_feedback_completed
        PluginRuntimeFeedback.ABANDONED -> R.drawable.nm_avatar_idle to R.string.nm_plugin_feedback_abandoned
    }
    Row(
        Modifier.fillMaxWidth().testTag("plugin_feedback").semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 16.dp, end = 8.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(painterResource(avatar), contentDescription = null, modifier = Modifier.size(48.dp))
        Text(stringResource(message), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.common_close), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
