package com.invoke.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invoke.mobile.R
import com.invoke.mobile.data.ServerProfile
import com.invoke.mobile.ui.ConnectionUi

/** First-launch (and later "Servers") screen: add profiles, test them, pick one. HTTPS only. */
@Composable
fun SetupScreen(
    profiles: List<ServerProfile>,
    activeId: String?,
    testing: Boolean,
    testResult: ConnectionUi,
    autoSwitch: Boolean,
    onAddProfile: (name: String, url: String, isTailscale: Boolean, loginUsername: String?, loginPassword: String?) -> Unit,
    onSetActive: (String) -> Unit,
    onDelete: (String) -> Unit,
    onTestAll: () -> Unit,
    onSetAutoSwitch: (Boolean) -> Unit,
    onContinue: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var isTailscale by remember { mutableStateOf(false) }
    var loginUsername by remember { mutableStateOf("") }
    var loginPassword by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.setup_subtitle), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.setup_https_only), style = MaterialTheme.typography.labelMedium)
        Text(stringResource(R.string.setup_ca_hint), style = MaterialTheme.typography.bodySmall)

        if (profiles.isNotEmpty()) {
            Text(stringResource(R.string.setup_profiles_title), style = MaterialTheme.typography.titleMedium)
            profiles.forEach { profile ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = profile.id == activeId,
                            onClick = { onSetActive(profile.id) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(profile.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                profile.baseUrl,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    when {
                                        profile.isTailscale -> stringResource(R.string.setup_tailscale)
                                        profile.id == activeId -> stringResource(R.string.setup_active)
                                        else -> ""
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                if (profile.lastCheckedAt > 0) {
                                    Text(
                                        if (profile.lastReachable) {
                                            stringResource(R.string.setup_reachable)
                                        } else {
                                            stringResource(R.string.setup_unreachable)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                        OutlinedButton(onClick = { onDelete(profile.id) }) {
                            Text(stringResource(R.string.setup_delete))
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = autoSwitch, onCheckedChange = onSetAutoSwitch)
                Text(stringResource(R.string.setup_auto_switch), style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(onClick = onTestAll) { Text(stringResource(R.string.settings_test_all)) }
            Spacer(Modifier.height(4.dp))
            Button(onClick = onContinue) { Text(stringResource(R.string.setup_save)) }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.setup_add_profile), style = MaterialTheme.typography.titleMedium)
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.setup_profile_name)) },
            placeholder = { Text(stringResource(R.string.setup_profile_name_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text(stringResource(R.string.setup_label)) },
            placeholder = { Text(stringResource(R.string.setup_placeholder)) },
            singleLine = true,
            supportingText = { Text(stringResource(R.string.setup_hint_subpath)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = isTailscale,
                onClick = { isTailscale = !isTailscale },
                label = { Text(stringResource(R.string.setup_tailscale)) },
            )
            Spacer(Modifier.width(12.dp))
        }

        Text(stringResource(R.string.setup_login_section), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.setup_login_helper), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = loginUsername,
            onValueChange = { loginUsername = it },
            label = { Text(stringResource(R.string.setup_username)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = loginPassword,
            onValueChange = { loginPassword = it },
            label = { Text(stringResource(R.string.setup_password)) },
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )

        if (testing) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp))
                Text(stringResource(R.string.setup_testing))
            }
        } else {
            when (testResult) {
                is ConnectionUi.Failed -> {
                    val message = stringResource(testResult.errorRes)
                    Text(
                        if (testResult.detail != null) "$message (${testResult.detail})" else message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                is ConnectionUi.Ok -> {
                    Text(
                        stringResource(R.string.common_test_result_ok),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                else -> {}
            }
        }

        Button(
            onClick = {
                onAddProfile(name, url, isTailscale, loginUsername.takeIf { it.isNotBlank() }, loginPassword.takeIf { it.isNotBlank() })
                name = ""
                url = ""
                loginUsername = ""
                loginPassword = ""
            },
            enabled = url.isNotBlank(),
        ) {
            Text(if (profiles.isEmpty()) stringResource(R.string.setup_test) else stringResource(R.string.setup_add_profile))
        }

        Spacer(Modifier.height(24.dp))
    }
}
