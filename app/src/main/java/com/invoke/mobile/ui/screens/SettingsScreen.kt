package com.invoke.mobile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invoke.mobile.R
import com.invoke.mobile.data.AppLanguage
import com.invoke.mobile.data.ServerProfile
import com.invoke.mobile.data.ThemeMode
import com.invoke.mobile.ui.UiSettings

/** In-app settings. Opens as a full overlay above the WebView (which stays alive underneath). */
@Composable
fun SettingsScreen(
    uiSettings: UiSettings,
    profiles: List<ServerProfile>,
    activeId: String?,
    onSetTheme: (ThemeMode) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetAutoSwitch: (Boolean) -> Unit,
    onSetZoom: (Boolean) -> Unit,
    onSetDesktopWidth: (Boolean) -> Unit,
    onSetLandscape: (Boolean) -> Unit,
    onSetKeepScreenOn: (Boolean) -> Unit,
    onSetBiometric: (Boolean) -> Unit,
    onSetNotifications: (Boolean) -> Unit,
    onSetBackgroundMonitor: (Boolean) -> Unit,
    onSetActiveProfile: (String) -> Unit,
    onTestAll: () -> Unit,
    onDeleteProfile: (String) -> Unit,
    onOpenServers: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text(stringResource(R.string.common_close)) }
        }

        // Servers
        SectionHeader(stringResource(R.string.settings_servers))
        profiles.forEach { profile ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSetActiveProfile(profile.id) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = profile.id == activeId, onClick = { onSetActiveProfile(profile.id) })
                Column(modifier = Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleSmall)
                    Text(profile.baseUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                OutlinedButton(onClick = { onDeleteProfile(profile.id) }) {
                    Text(stringResource(R.string.setup_delete))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onOpenServers) { Text(stringResource(R.string.setup_add_profile)) }
            OutlinedButton(onClick = onTestAll) { Text(stringResource(R.string.settings_test_all)) }
        }
        SwitchRow(
            title = stringResource(R.string.setup_auto_switch),
            checked = uiSettings.autoSwitch,
            onChecked = onSetAutoSwitch,
        )

        HorizontalDivider()

        // Appearance
        SectionHeader(stringResource(R.string.settings_appearance))
        RadioRow(stringResource(R.string.settings_follow_system), uiSettings.theme == ThemeMode.SYSTEM) { onSetTheme(ThemeMode.SYSTEM) }
        RadioRow(stringResource(R.string.settings_light), uiSettings.theme == ThemeMode.LIGHT) { onSetTheme(ThemeMode.LIGHT) }
        RadioRow(stringResource(R.string.settings_dark), uiSettings.theme == ThemeMode.DARK) { onSetTheme(ThemeMode.DARK) }
        SwitchRow(
            title = stringResource(R.string.settings_dynamic_color),
            description = stringResource(R.string.settings_dynamic_color_desc),
            checked = uiSettings.dynamicColor,
            onChecked = onSetDynamicColor,
        )
        SectionHeader(stringResource(R.string.settings_language))
        RadioRow(stringResource(R.string.settings_system), uiSettings.language == AppLanguage.SYSTEM) { onSetLanguage(AppLanguage.SYSTEM) }
        RadioRow(stringResource(R.string.settings_english), uiSettings.language == AppLanguage.ENGLISH) { onSetLanguage(AppLanguage.ENGLISH) }
        RadioRow(stringResource(R.string.settings_arabic), uiSettings.language == AppLanguage.ARABIC) { onSetLanguage(AppLanguage.ARABIC) }

        HorizontalDivider()

        // Display
        SectionHeader(stringResource(R.string.settings_display))
        SwitchRow(
            title = stringResource(R.string.settings_zoom_mode),
            description = stringResource(R.string.settings_zoom_mode_desc),
            checked = uiSettings.webViewZoom,
            onChecked = onSetZoom,
        )
        SwitchRow(
            title = stringResource(R.string.settings_desktop_width),
            description = stringResource(R.string.settings_desktop_width_desc),
            checked = uiSettings.desktopWidth,
            onChecked = onSetDesktopWidth,
        )
        SwitchRow(
            title = stringResource(R.string.settings_landscape),
            checked = uiSettings.landscape,
            onChecked = onSetLandscape,
        )
        SwitchRow(
            title = stringResource(R.string.settings_keep_screen_on),
            description = stringResource(R.string.settings_keep_screen_on_desc),
            checked = uiSettings.keepScreenOn,
            onChecked = onSetKeepScreenOn,
        )

        HorizontalDivider()

        // Security
        SectionHeader(stringResource(R.string.settings_security))
        SwitchRow(
            title = stringResource(R.string.settings_biometric),
            description = stringResource(R.string.settings_biometric_desc),
            checked = uiSettings.biometricLock,
            onChecked = onSetBiometric,
        )
        SwitchRow(
            title = stringResource(R.string.settings_notifications),
            description = stringResource(R.string.settings_notifications_desc),
            checked = uiSettings.generationNotifications,
            onChecked = onSetNotifications,
        )
        SwitchRow(
            title = stringResource(R.string.settings_background_monitor),
            description = stringResource(R.string.settings_background_monitor_desc),
            checked = uiSettings.backgroundMonitor,
            onChecked = onSetBackgroundMonitor,
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.settings_battery_note),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
        Text(stringResource(R.string.settings_save_location), style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()

        SectionHeader(stringResource(R.string.settings_about))
        Text(stringResource(R.string.settings_about_desc), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, description: String? = null) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
