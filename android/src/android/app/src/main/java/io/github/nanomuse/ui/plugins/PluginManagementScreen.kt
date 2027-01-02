package io.github.nanomuse.ui.plugins

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ui.settings.SettingsRow
import com.openminis.app.ui.settings.SettingsScaffold
import com.openminis.app.ui.settings.SettingsSection
import io.github.nanomuse.plugins.api.InstalledPlugin
import io.github.nanomuse.plugins.api.PluginImport
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.store.PluginStore
import io.github.nanomuse.plugins.store.PluginStores
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PluginManagementRow(onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("plugin_management_open").clickable(role = Role.Button, onClick = onClick)) {
        SettingsRow(
            title = stringResource(R.string.nm_plugin_title),
            icon = Icons.Outlined.Extension,
            showChevron = true,
            showDivider = false,
        )
    }
}

@Composable
fun PluginManagementScreen(onBack: () -> Unit, onActivities: () -> Unit) {
    val account = pluginAccount()
    SettingsScaffold(
        title = stringResource(R.string.nm_plugin_title),
        navigation = { PluginBackButton(onBack) },
    ) {
        Column(Modifier.testTag("plugin_management")) {
            SettingsSection {
                PluginAction(
                    label = R.string.nm_plugin_activities, tag = "plugin_management_activities",
                    enabled = true, showDivider = false, onClick = onActivities,
                )
            }
            if (account == null) PluginProgress() else key(account) { PluginManager(account) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PluginManager(account: String) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<InstalledPlugin>?>(null) }
    var error by remember { mutableStateOf<PluginUiResult.Error?>(null) }
    var busy by remember { mutableStateOf(true) }
    var candidate by remember { mutableStateOf<PluginImport?>(null) }
    var permissionTarget by remember { mutableStateOf<InstalledPlugin?>(null) }
    var uninstallTarget by remember { mutableStateOf<InstalledPlugin?>(null) }
    var rollbackTarget by remember { mutableStateOf<InstalledPlugin?>(null) }

    suspend fun refresh() {
        when (val snapshot = pluginResult { withContext(Dispatchers.IO) {
            PluginStores.get(context).list(expectedAccountKey = account)
        } }) {
            is PluginUiResult.Value -> rows = snapshot.value
            is PluginUiResult.Error -> { rows = null; error = snapshot }
        }
    }

    LaunchedEffect(account) {
        refresh()
        busy = false
    }

    DisposableEffect(candidate) {
        val snapshot = candidate
        onDispose {
            if (snapshot != null) pluginCleanup.launch { PluginStores.get(context).discard(snapshot) }
        }
    }

    fun change(action: PluginStore.() -> Unit, onDone: () -> Unit = {}) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = pluginResult { withContext(Dispatchers.IO) { PluginStores.get(context).action() } }
                if (result is PluginUiResult.Error) error = result
                refresh()
            } finally {
                onDone()
                busy = false
            }
        }
    }

    // Providers commonly expose unknown extensions as application/octet-stream or application/zip.
    // The store validates the staged ZIP, not the provider's MIME type or display name.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || busy || candidate != null) return@rememberLauncherForActivityResult
        busy = true
        error = null
        scope.launch {
            var staged: PluginImport? = null
            try {
                val result = pluginResult { withContext(Dispatchers.IO) {
                    val store = PluginStores.get(context)
                    context.contentResolver.openInputStream(uri)?.use {
                        store.inspect(it, expectedAccountKey = account).also { imported -> staged = imported }
                    } ?: throw IOException("Document stream unavailable")
                } }
                when (result) {
                    is PluginUiResult.Value -> candidate = result.value
                    is PluginUiResult.Error -> error = result
                }
            } finally {
                // A cancelled withContext can discard its return value after inspect staged the ZIP.
                staged?.takeUnless { it === candidate }?.let { snapshot ->
                    pluginCleanup.launch { PluginStores.get(context).discard(snapshot) }
                }
                busy = false
            }
        }
    }

    SettingsSection(footer = stringResource(R.string.nm_plugin_import_hint)) {
        Column(
            Modifier.fillMaxWidth().testTag("plugin_import").clickable(enabled = !busy, role = Role.Button) {
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (_: ActivityNotFoundException) {
                    error = PluginUiResult.Error(R.string.nm_plugin_error_picker, "NO_DOCUMENT_PICKER")
                }
            },
        ) {
            SettingsRow(
                title = stringResource(R.string.nm_plugin_import),
                icon = Icons.Outlined.Description,
                showDivider = false,
                showChevron = true,
            )
        }
    }
    if (busy) PluginProgress()
    error?.let { PluginErrorNotice(it) }
    if (!busy && rows == null) {
        TextButton(onClick = { change(action = {}) }, modifier = Modifier.padding(start = 16.dp)) {
            Text(stringResource(R.string.nm_plugin_reload))
        }
    }
    if (rows?.isEmpty() == true && !busy) PluginNotice(stringResource(R.string.nm_plugin_empty))
    rows?.forEach { row ->
        val id = row.manifest.id
        key(id) {
            PluginInstalledSection(
                row = row,
                busy = busy,
                onEnable = { change(action = { setEnabled(id, !row.enabled, expectedAccountKey = account) }) },
                onPermissions = { permissionTarget = row },
                onRollback = { rollbackTarget = row },
                onUninstall = { uninstallTarget = row },
            )
        }
    }

    candidate?.takeUnless { busy }?.let { snapshot ->
        val isUpdate = snapshot.installed != null
        val title = if (isUpdate) R.string.nm_plugin_update else R.string.nm_plugin_install
        PermissionDialog(
            title = stringResource(title),
            name = snapshot.manifest.name,
            version = snapshot.manifest.version,
            id = snapshot.manifest.id,
            oldVersion = snapshot.installed?.manifest?.version,
            requested = snapshot.manifest.permissions,
            activity = snapshot.manifest,
            initial = emptySet(),
            confirmLabel = stringResource(title),
            confirmTag = "plugin_import_confirm",
            onDismiss = { candidate = null },
            onConfirm = { grants ->
                change(
                    action = { install(snapshot, grants, expectedAccountKey = account) },
                    onDone = { candidate = null },
                )
            },
        )
    }
    permissionTarget?.let { row ->
        PermissionDialog(
            title = stringResource(R.string.nm_plugin_permissions),
            name = row.manifest.name,
            version = row.manifest.version,
            id = row.manifest.id,
            requested = row.manifest.permissions,
            activity = row.manifest,
            initial = row.grants,
            confirmLabel = stringResource(R.string.nm_save),
            confirmTag = "plugin_permissions_save",
            onDismiss = { permissionTarget = null },
            onConfirm = { grants ->
                permissionTarget = null
                change(action = { setGrants(row.manifest.id, grants, expectedAccountKey = account) })
            },
        )
    }
    rollbackTarget?.let { row ->
        row.previousVersion?.let { previous ->
            AlertDialog(
                onDismissRequest = { rollbackTarget = null },
                title = { Text(stringResource(R.string.nm_plugin_rollback)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.nm_plugin_rollback_hint, previous))
                        if (row.previousGrants.isEmpty()) Text(stringResource(R.string.nm_plugin_permission_none))
                        PluginPermission.entries.filter { it in row.previousGrants }.forEach { permission ->
                            Text(stringResource(permission.label()), Modifier.padding(top = 8.dp))
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { rollbackTarget = null }) { Text(stringResource(R.string.nm_cancel)) } },
                confirmButton = {
                    TextButton(onClick = {
                        rollbackTarget = null
                        change(action = { rollback(row.manifest.id, expectedAccountKey = account) })
                    }) { Text(stringResource(R.string.nm_plugin_rollback)) }
                },
            )
        }
    }
    uninstallTarget?.let { row ->
        UninstallDialog(row.manifest.name, onDismiss = { uninstallTarget = null }) { deleteSave ->
            uninstallTarget = null
            change(action = { uninstall(row.manifest.id, deleteSave, expectedAccountKey = account) })
        }
    }
}

@Composable
private fun PluginInstalledSection(
    row: InstalledPlugin,
    busy: Boolean,
    onEnable: () -> Unit,
    onPermissions: () -> Unit,
    onRollback: () -> Unit,
    onUninstall: () -> Unit,
) {
    val id = row.manifest.id
    SettingsSection(
        modifier = Modifier.testTag("plugin_installed_$id"),
        footer = if (row.pending) stringResource(R.string.nm_plugin_pending) else null,
    ) {
        SettingsRow(
            title = row.manifest.name,
            subtitle = stringResource(R.string.nm_plugin_version, row.manifest.version, id),
        )
        PluginAction(
            label = if (row.enabled) R.string.nm_plugin_disable else R.string.nm_plugin_enable,
            tag = "plugin_enable_$id", enabled = !busy, onClick = onEnable,
        )
        PluginAction(
            label = R.string.nm_plugin_permissions, tag = "plugin_permissions_$id",
            enabled = !busy, onClick = onPermissions,
        )
        row.previousVersion?.let { version ->
            Column(Modifier.testTag("plugin_rollback_$id")) {
                SettingsRow(
                    title = stringResource(R.string.nm_plugin_rollback), subtitle = version,
                    onClick = onRollback.takeUnless { busy }, showChevron = false,
                )
            }
        }
        PluginAction(
            label = R.string.nm_plugin_uninstall, tag = "plugin_uninstall_$id", enabled = !busy,
            showDivider = false, onClick = onUninstall,
        )
    }
}

@Composable
private fun PluginAction(label: Int, tag: String, enabled: Boolean, showDivider: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = onClick)) {
        SettingsRow(title = stringResource(label), showChevron = false, showDivider = showDivider)
    }
}

@Composable
private fun PermissionDialog(
    title: String,
    name: String,
    version: String,
    id: String,
    requested: Set<PluginPermission>,
    activity: io.github.nanomuse.plugins.api.PluginManifest,
    initial: Set<PluginPermission>,
    confirmLabel: String,
    confirmTag: String,
    onDismiss: () -> Unit,
    oldVersion: String? = null,
    onConfirm: (Set<PluginPermission>) -> Unit,
) {
    var grants by remember(requested, initial) { mutableStateOf(initial.intersect(requested)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.nm_plugin_version, version, id))
                activity.target?.let { target ->
                    Text(if (target == 0) stringResource(R.string.nm_game_task)
                        else stringResource(R.string.nm_game_target, target))
                    Text(activity.labels)
                }
                if (oldVersion != null) Text(stringResource(R.string.nm_plugin_current, oldVersion))
                Spacer(Modifier.height(12.dp))
                Text(stringResource(if (requested.isEmpty()) R.string.nm_plugin_permission_none else R.string.nm_plugin_permission_hint))
                PluginPermission.entries.filter { it in requested }.forEach { permission ->
                    val checked = permission in grants
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("plugin_permission_${permission.wireName}")
                            .toggleable(checked, role = Role.Checkbox) { selected ->
                                grants = if (selected) grants + permission else grants - permission
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                        Text(stringResource(permission.label()))
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.nm_cancel)) } },
        confirmButton = { TextButton(onClick = { onConfirm(grants) }, modifier = Modifier.testTag(confirmTag)) { Text(confirmLabel) } },
    )
}

private fun PluginPermission.label(): Int = when (this) {
    PluginPermission.CHAT_GAME -> R.string.nm_plugin_permission_game
    PluginPermission.STORAGE_PRIVATE -> R.string.nm_plugin_permission_save
    PluginPermission.CHARACTER_MOOD_READ -> R.string.nm_plugin_permission_mood
    PluginPermission.INTERACTION_REPORT -> R.string.nm_plugin_permission_report
}

@Composable
private fun UninstallDialog(name: String, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    var deleteSave by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nm_plugin_uninstall)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(stringResource(R.string.nm_plugin_uninstall_hint, name))
                listOf(false, true).forEach { delete ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag(if (delete) "plugin_uninstall_delete" else "plugin_uninstall_keep")
                            .selectable(selected = deleteSave == delete, role = Role.RadioButton) { deleteSave = delete },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(deleteSave == delete, onClick = null, modifier = Modifier.padding(end = 12.dp))
                        Text(stringResource(if (delete) R.string.nm_plugin_delete_save else R.string.nm_plugin_keep_save))
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.nm_cancel)) } },
        confirmButton = {
            TextButton(onClick = { onConfirm(deleteSave) }, modifier = Modifier.testTag("plugin_uninstall_confirm")) {
                Text(stringResource(R.string.nm_plugin_uninstall), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}
