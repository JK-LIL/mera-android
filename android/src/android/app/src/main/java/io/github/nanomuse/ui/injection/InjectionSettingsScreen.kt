package io.github.nanomuse.ui.injection

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ui.settings.SettingsChoiceRow
import com.openminis.app.ui.settings.SettingsScaffold
import com.openminis.app.ui.settings.SettingsSection
import com.openminis.app.ui.settings.SettingsSwitchRow
import com.openminis.app.ui.util.bringIntoViewOnFocus
import io.github.nanomuse.injection.InjectionMode
import io.github.nanomuse.injection.InjectionPosition
import io.github.nanomuse.injection.InjectionSettings
import io.github.nanomuse.injection.weather.normalizeWeatherCity

const val ROUTE_INJECTION_SETTINGS = "settings/injection"

@Composable
fun InjectionSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val configFlow = remember(context) { InjectionSettings.observe(context) }
    val config by configFlow.collectAsState()
    var hoursInput by rememberSaveable { mutableStateOf(config.revisitHours.toString()) }
    var cityInput by rememberSaveable { mutableStateOf(config.weatherCity) }
    var customInput by rememberSaveable { mutableStateOf(config.customPrompt) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val hours = hoursInput.trim().toIntOrNull()?.takeIf { it in 1..168 }
    val city = if (cityInput.length <= 64 && cityInput.all { Character.isSpaceChar(it) }) ""
    else normalizeWeatherCity(cityInput)
    val dirty = hoursInput != config.revisitHours.toString() ||
        cityInput != config.weatherCity || customInput != config.customPrompt
    val requestBack = { if (dirty) confirmDiscard = true else onBack() }
    BackHandler(enabled = dirty, onBack = requestBack)
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.soul_discard_confirm_title)) },
            confirmButton = {
                TextButton(onClick = onBack) { Text(stringResource(R.string.soul_discard_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(stringResource(R.string.soul_discard_cancel))
                }
            },
        )
    }

    SettingsScaffold(title = stringResource(R.string.nm_injection_title), onBack = requestBack) {
        SettingsSection(footer = stringResource(R.string.nm_injection_revisit_description)) {
            SettingsSwitchRow(
                title = stringResource(R.string.nm_injection_revisit_title),
                checked = config.revisitEnabled,
                onCheckedChange = { checked ->
                    InjectionSettings.update(context) { it.copy(revisitEnabled = checked) }
                },
            )
            InjectionEditor(
                value = hoursInput,
                onValueChange = { hoursInput = it },
                label = stringResource(R.string.nm_injection_revisit_hours),
                error = if (hours == null) stringResource(R.string.nm_injection_revisit_hours_error) else null,
                edited = hoursInput != config.revisitHours.toString(),
                keyboardType = KeyboardType.Number,
                onSave = {
                    if (hours != null) {
                        InjectionSettings.update(context) { it.copy(revisitHours = hours) }
                        hoursInput = hours.toString()
                        focus.clearFocus()
                    }
                },
            )
        }
        SettingsSection(header = stringResource(R.string.nm_injection_device_time_title)) {
            InjectionModeChoices(config.timeMode) { mode ->
                InjectionSettings.update(context) { it.copy(timeMode = mode) }
            }
        }
        SettingsSection(
            header = stringResource(R.string.nm_injection_weather_title),
            footer = stringResource(R.string.nm_injection_weather_privacy),
        ) {
            InjectionModeChoices(config.weatherMode, dividerAfterLast = true) { mode ->
                InjectionSettings.update(context) { it.copy(weatherMode = mode) }
            }
            InjectionEditor(
                value = cityInput,
                onValueChange = { cityInput = it },
                label = stringResource(R.string.nm_injection_weather_city),
                error = if (city == null) stringResource(R.string.nm_injection_city_error) else null,
                edited = cityInput != config.weatherCity,
                onSave = {
                    if (city != null) {
                        InjectionSettings.update(context) { it.copy(weatherCity = city) }
                        cityInput = city
                        focus.clearFocus()
                    }
                },
            )
        }
        SettingsSection {
            SettingsSwitchRow(
                title = stringResource(R.string.nm_injection_custom_title),
                checked = config.customEnabled,
                onCheckedChange = { checked ->
                    InjectionSettings.update(context) { it.copy(customEnabled = checked) }
                },
            )
            InjectionEditor(
                value = customInput,
                onValueChange = { if (it.length <= 2_000) customInput = it },
                label = stringResource(R.string.nm_injection_custom_label),
                edited = customInput != config.customPrompt,
                multiline = true,
                onSave = {
                    InjectionSettings.update(context) { it.copy(customPrompt = customInput) }
                    focus.clearFocus()
                },
            )
        }
        SettingsSection(
            header = stringResource(R.string.nm_injection_position),
            footer = stringResource(
                if (config.customPosition == InjectionPosition.AFTER_PERSONA) R.string.nm_injection_after_persona_hint
                else R.string.nm_injection_bottom_hint,
            ),
        ) {
            Column(Modifier.selectableGroup()) {
                SettingsChoiceRow(
                    title = stringResource(R.string.nm_injection_after_persona),
                    selected = config.customPosition == InjectionPosition.AFTER_PERSONA,
                    onSelect = {
                        InjectionSettings.update(context) { it.copy(customPosition = InjectionPosition.AFTER_PERSONA) }
                    },
                )
                SettingsChoiceRow(
                    title = stringResource(R.string.nm_injection_bottom),
                    selected = config.customPosition == InjectionPosition.CONTEXT_BOTTOM,
                    onSelect = {
                        InjectionSettings.update(context) { it.copy(customPosition = InjectionPosition.CONTEXT_BOTTOM) }
                    },
                    showDivider = false,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun InjectionModeChoices(
    selected: InjectionMode,
    dividerAfterLast: Boolean = false,
    onSelect: (InjectionMode) -> Unit,
) {
    Column(Modifier.selectableGroup()) {
        for (mode in InjectionMode.entries) {
            SettingsChoiceRow(
                title = stringResource(when (mode) {
                    InjectionMode.OFF -> R.string.nm_injection_off
                    InjectionMode.TOOL -> R.string.nm_injection_tool
                    InjectionMode.ALWAYS -> R.string.nm_injection_always
                }),
                selected = mode == selected,
                onSelect = { onSelect(mode) },
                showDivider = mode != InjectionMode.ALWAYS || dividerAfterLast,
            )
        }
    }
}

@Composable
private fun InjectionEditor(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    edited: Boolean,
    onSave: () -> Unit,
    error: String? = null,
    multiline: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            isError = error != null,
            supportingText = error?.let { message -> @Composable { Text(message) } },
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            maxLines = if (multiline) 6 else 1,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = if (multiline) ImeAction.Default else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (edited && error == null) onSave() }),
            modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
        )
        TextButton(
            onClick = onSave,
            enabled = edited && error == null,
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(stringResource(R.string.nm_save))
        }
    }
}
