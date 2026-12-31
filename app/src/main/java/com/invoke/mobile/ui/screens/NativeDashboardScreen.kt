package com.invoke.mobile.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invoke.mobile.R
import com.invoke.mobile.data.api.GalleryItem
import com.invoke.mobile.data.api.ModelInfo
import com.invoke.mobile.ui.InvokeViewModel
import com.invoke.mobile.ui.components.MediaThumb

private data class QuickAction(val labelRes: Int, val hash: String, val icon: ImageVector)

private val quickActions = listOf(
    QuickAction(R.string.nav_generate, "#/app?intent=generate", Icons.Filled.AutoAwesome),
    QuickAction(R.string.nav_canvas, "#/app?intent=canvas", Icons.Filled.Brush),
    QuickAction(R.string.nav_upscale, "#/app?intent=upscale", Icons.Filled.PhotoSizeSelectLarge),
    QuickAction(R.string.nav_video, "#/app?intent=video", Icons.Filled.Movie),
    QuickAction(R.string.nav_workflows, "#/app?intent=workflow", Icons.Filled.AccountTree),
    QuickAction(R.string.nav_models, "#/models", Icons.Filled.Memory),
)

/**
 * Native dashboard: server status, live queue summary, recent outputs and quick actions
 * that jump into the full Invoke web UI at a specific tool.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NativeDashboardScreen(
    viewModel: InvokeViewModel,
    onOpenSettings: () -> Unit,
) {
    val dashboard by viewModel.dashboard.collectAsState()
    val profile by viewModel.activeProfile.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    var viewerIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) { viewModel.refreshDashboard() }

    viewerIndex?.let { index ->
        GalleryViewerDialog(
            items = dashboard.recent,
            initialIndex = index,
            viewModel = viewModel,
            onDismiss = { viewerIndex = null },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = { viewModel.refreshDashboard() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.gallery_refresh))
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.nav_settings))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Server card
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (isOnline) Icons.Filled.Language else Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = if (isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            profile?.name ?: stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            profile?.baseUrl?.removePrefix("https://")?.trimEnd('/')
                                ?: stringResource(R.string.home_no_server),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        if (isOnline) stringResource(R.string.home_status_online) else stringResource(R.string.home_status_offline),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }

            // Queue summary card
            val status = dashboard.status
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.setAppTab(com.invoke.mobile.ui.AppTab.QUEUE) },
            ) {
                Column(modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.ReceiptLong, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.home_queue_card_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (status?.processorPaused == true) {
                            Text(
                                stringResource(R.string.queue_processor_paused),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (dashboard.loading && status == null) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp))
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            QueueCountChip(stringResource(R.string.queue_status_in_progress), status?.inProgress ?: 0)
                            QueueCountChip(stringResource(R.string.queue_status_pending), status?.pending ?: 0)
                            QueueCountChip(stringResource(R.string.queue_status_completed), status?.completed ?: 0)
                            QueueCountChip(stringResource(R.string.queue_status_failed), status?.failed ?: 0)
                        }
                    }
                }
            }

            // Quick actions
            Text(stringResource(R.string.home_quick_actions), style = MaterialTheme.typography.titleMedium)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickActions.forEach { action ->
                    AssistChip(
                        onClick = { viewModel.openWebRoute(action.hash) },
                        label = { Text(stringResource(action.labelRes)) },
                        leadingIcon = { Icon(action.icon, contentDescription = null, Modifier.size(18.dp)) },
                    )
                }
            }

            // Recent outputs
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.home_recent),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            if (dashboard.recent.isEmpty() && !dashboard.loading) {
                Text(
                    stringResource(R.string.home_recent_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(dashboard.recent, key = { it.name }) { item ->
                        Card(
                            modifier = Modifier
                                .size(120.dp)
                                .clickable { viewerIndex = dashboard.recent.indexOf(item) },
                        ) {
                            MediaThumb(
                                url = item.thumbnailUrl,
                                client = viewModel.apiClient,
                                isVideo = item.isVideo,
                                contentDescription = item.name,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }

            // Models
            Text(stringResource(R.string.home_models), style = MaterialTheme.typography.titleMedium)
            if (dashboard.models.isEmpty() && !dashboard.loading) {
                Text(
                    stringResource(R.string.home_models_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (dashboard.models.isNotEmpty()) {
                Text(
                    stringResource(R.string.home_models_count, listOf(dashboard.models.size.toString())),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    dashboard.models.take(12).forEach { model ->
                        AssistChip(
                            onClick = { viewModel.openWebRoute("#/models") },
                            label = { Text(model.name) },
                        )
                    }
                }
            }

            if (dashboard.error != null) {
                Text(
                    stringResource(R.string.gallery_error, listOf(dashboard.error ?: "")),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun QueueCountChip(label: String, count: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(count.toString(), style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
