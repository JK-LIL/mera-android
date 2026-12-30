package io.github.nanomuse.ui.plugins

import android.content.SharedPreferences
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.cloud.NanoMuseCloud
import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginException
import io.github.nanomuse.plugins.store.PluginStores
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

const val ROUTE_PLUGIN_MANAGEMENT = "settings/plugins"
const val ROUTE_PLUGIN_ACTIVITIES = "nanomuse/activities"
const val ROUTE_PLUGIN_RUNTIME = "$ROUTE_PLUGIN_ACTIVITIES/{pluginId}"
const val PLUGIN_FEEDBACK_RESULT = "mera_plugin_feedback"

fun pluginRuntimeRoute(id: String): String = "$ROUTE_PLUGIN_ACTIVITIES/${Uri.encode(id)}"

// Disposal must finish even when the navigation destination's coroutine scope is cancelled.
internal val pluginCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Composable
internal fun pluginAccount(): String? {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val signedIn by NanoMuseCloud.signedIn.collectAsState()
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context, owner) {
        val prefs = context.getSharedPreferences("nanomuse", 0)
        val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in setOf("cloud.hint", "cloud.account_id", "cloud.instance_id")) revision++
        }
        val lifecycleListener = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
        owner.lifecycle.addObserver(lifecycleListener)
        onDispose {
            owner.lifecycle.removeObserver(lifecycleListener)
            prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        }
    }
    val account by produceState<String?>(null, context, signedIn, revision) {
        value = withContext(Dispatchers.IO) { PluginStores.accountKey(context) }
    }
    return account
}

@Composable
internal fun PluginBackButton(onBack: () -> Unit, tag: String = "plugin_back") {
    IconButton(onClick = onBack, modifier = Modifier.testTag(tag)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.nm_back))
    }
}

internal sealed interface PluginUiResult<out T> {
    data class Value<T>(val value: T) : PluginUiResult<T>
    data class Error(@StringRes val message: Int, val code: String) : PluginUiResult<Nothing>
}

internal suspend fun <T> pluginResult(operation: suspend () -> T): PluginUiResult<T> = try {
    PluginUiResult.Value(operation())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: PluginException) {
    PluginUiResult.Error(failure.code.message(), failure.code.name)
} catch (_: Exception) {
    PluginUiResult.Error(R.string.nm_plugin_error_io, "IO")
}

@StringRes
private fun PluginError.message(): Int = when (this) {
    PluginError.INVALID_PACKAGE, PluginError.INVALID_MANIFEST, PluginError.INVALID_REPORT -> R.string.nm_plugin_error_package
    PluginError.UNSUPPORTED_API -> R.string.nm_plugin_error_api
    PluginError.UNSUPPORTED_SAVE_VERSION -> R.string.nm_plugin_error_save
    PluginError.LIMIT_EXCEEDED -> R.string.nm_plugin_error_limit
    PluginError.VERSION_NOT_NEWER -> R.string.nm_plugin_error_version
    PluginError.NOT_FOUND, PluginError.DISABLED -> R.string.nm_plugin_error_unavailable
    PluginError.STALE_IMPORT, PluginError.STALE_SESSION, PluginError.NO_PREVIOUS_VERSION -> R.string.nm_plugin_error_stale
    PluginError.PERMISSION_DENIED -> R.string.nm_plugin_error_permission
    PluginError.NOT_READY, PluginError.BACKGROUNDED, PluginError.ALREADY_REPORTED -> R.string.nm_plugin_error_stale
    PluginError.IO -> R.string.nm_plugin_error_io
}
