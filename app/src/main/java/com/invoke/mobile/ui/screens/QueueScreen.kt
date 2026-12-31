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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invoke.mobile.R
import com.invoke.mobile.data.api.QueueItem
import com.invoke.mobile.ui.InvokeViewModel
import kotlinx.coroutines.delay

/**
 * Native queue: live statuses from GET /api/v1/queue/default/list_all + /status,
 * polled every 5 seconds while visible, with cancel / clear / pause / resume.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(viewModel: InvokeViewModel) {
    val queue by viewModel.queue.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }

    // Poll while the screen is visible; the effect is cancelled automatically on dispose.
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.refreshQueue()
            delay(5000)
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.queue_clear_confirm_title)) },
            text = { Text(stringResource(R.string.queue_clear_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.clearQueue()
                }) {
                    Text(stringResource(R.string.queue_clear_ok), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_queue)) },
                actions = {
                    IconButton(onClick = { viewModel.refreshQueue() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.queue_refresh))
                    }
                    IconButton(onClick = { viewModel.setQueueProcessorPaused(queue.status?.processorPaused != true) }) {
                        val paused = queue.status?.processorPaused == true
                        Icon(
                            if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = stringResource(if (paused) R.string.queue_resume else R.string.queue_pause),
                        )
                    }
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.queue_clear))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            val status = queue.status
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(onClick = {}, label = { Text(stringResource(R.string.queue_status_in_progress) + ": " + (status?.inProgress ?: 0)) })
                AssistChip(onClick = {}, label = { Text(stringResource(R.string.queue_status_pending) + ": " + (status?.pending ?: 0)) })
                AssistChip(onClick = {}, label = { Text(stringResource(R.string.queue_status_completed) + ": " + (status?.completed ?: 0)) })
                AssistChip(onClick = {}, label = { Text(stringResource(R.string.queue_status_failed) + ": " + (status?.failed ?: 0)) })
            }
            if (status?.processorPaused == true) {
                Text(
                    stringResource(R.string.queue_processor_paused),
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            when {
                queue.loading && queue.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                queue.error != null && queue.items.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            queue.error ?: "",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { viewModel.refreshQueue() }) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
                queue.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.queue_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(queue.items, key = { it.itemId }) { item ->
                        QueueRow(item, viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueRow(item: QueueItem, viewModel: InvokeViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.queue_item_label, listOf(item.itemId.toString())),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (item.batchId.isNotBlank()) {
                    Text(
                        stringResource(R.string.queue_batch_label, listOf(item.batchId)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val statusColor = when (item.status) {
                "completed" -> MaterialTheme.colorScheme.primary
                "error" -> MaterialTheme.colorScheme.error
                "in_progress" -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                queueStatusLabel(item.status),
                style = MaterialTheme.typography.labelMedium,
                color = statusColor,
            )
            if (item.status == "pending" || item.status == "in_progress") {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { viewModel.cancelQueueItem(item.itemId) }) {
                    Text(stringResource(R.string.queue_cancel))
                }
            }
        }
    }
}

@Composable
private fun queueStatusLabel(status: String): String = stringResource(
    when (status) {
        "pending" -> R.string.queue_status_pending
        "in_progress" -> R.string.queue_status_in_progress
        "completed" -> R.string.queue_status_completed
        "error" -> R.string.queue_status_failed
        "canceled" -> R.string.queue_status_canceled
        else -> R.string.queue_status_pending
    },
)
