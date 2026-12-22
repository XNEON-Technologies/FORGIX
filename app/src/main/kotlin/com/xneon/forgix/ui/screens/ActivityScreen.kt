package com.xneon.forgix.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.designsystem.ForgixAnimatedProgressBar
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixConfirmDialog
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.TaskStatusPill
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.TaskRecord
import com.xneon.forgix.core.model.TaskStatus
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class TaskFilter(val label: String) {
    ALL("All"),
    RUNNING("Active"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

@Composable
fun ActivityScreen(
    container: ForgixContainer,
    tasks: List<TaskRecord>,
    confirmDestructive: Boolean
) {
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    var filter by remember { mutableStateOf(TaskFilter.ALL) }
    var showClearDialog by remember { mutableStateOf(false) }

    val filtered = remember(tasks, filter) {
        tasks.filter { task ->
            when (filter) {
                TaskFilter.ALL -> true
                TaskFilter.RUNNING -> task.status == TaskStatus.RUNNING || task.status == TaskStatus.QUEUED
                TaskFilter.COMPLETED -> task.status == TaskStatus.COMPLETED
                TaskFilter.FAILED -> task.status == TaskStatus.FAILED
                TaskFilter.CANCELLED -> task.status == TaskStatus.CANCELLED
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = 12.dp,
            bottom = 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Activity & Tasks", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Real byte-measured progress and task history.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    enabled = tasks.any { it.status.isTerminal },
                    onClick = {
                        if (confirmDestructive) showClearDialog = true
                        else scope.launch { container.taskManager.clearTerminalTasks() }
                    }
                ) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear finished tasks")
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TaskFilter.entries) { entry ->
                    val count = when (entry) {
                        TaskFilter.ALL -> tasks.size
                        TaskFilter.RUNNING -> tasks.count { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED }
                        TaskFilter.COMPLETED -> tasks.count { it.status == TaskStatus.COMPLETED }
                        TaskFilter.FAILED -> tasks.count { it.status == TaskStatus.FAILED }
                        TaskFilter.CANCELLED -> tasks.count { it.status == TaskStatus.CANCELLED }
                    }
                    FilterChip(
                        selected = filter == entry,
                        onClick = { filter = entry },
                        label = { Text("${entry.label} ($count)") }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                ForgixEmptyState(
                    icon = Icons.Outlined.History,
                    title = "No tasks in this view",
                    message = "SHA-256 digests and SAF copy/move operations appear here with live progress, timestamps, and cancellation."
                )
            }
        } else {
            items(filtered, key = { it.id }) { task ->
                val motionEnabled = ForgixThemeTokens.motionEnabled
                ForgixCard(
                    animateSize = true,
                    modifier = if (motionEnabled) Modifier.animateItem() else Modifier
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = task.name,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        TaskStatusPill(task.status)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    ForgixMetricRow("Input", task.inputLabel)
                    task.outputLocation?.let { ForgixMetricRow("Output", it) }
                    ForgixMetricRow("Started", Formatters.formatTimestamp(task.startedAtMillis), monospaceValue = true)
                    task.completedAtMillis?.let { end ->
                        ForgixMetricRow("Finished", Formatters.formatTimestamp(end), monospaceValue = true)
                        val durMs = (end - task.startedAtMillis).coerceAtLeast(0L)
                        val durLabel = if (durMs < 1000L) "$durMs ms" else if (durMs < 60_000L) String.format(java.util.Locale.US, "%.1f s", durMs / 1000.0) else "${durMs / 60_000L}m ${(durMs % 60_000L) / 1000L}s"
                        ForgixMetricRow("Duration", durLabel, monospaceValue = true)
                    }

                    AnimatedVisibility(
                        visible = task.status == TaskStatus.RUNNING,
                        enter = if (ForgixThemeTokens.motionEnabled) fadeIn() + expandVertically() else fadeIn(),
                        exit = if (ForgixThemeTokens.motionEnabled) fadeOut() + shrinkVertically() else fadeOut()
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(8.dp))
                            val progress = task.progressFraction
                            ForgixAnimatedProgressBar(progressFraction = progress)
                            Spacer(modifier = Modifier.height(4.dp))
                            if (progress != null) {
                                val elapsedMs = (System.currentTimeMillis() - task.startedAtMillis).coerceAtLeast(0L)
                                val etaText = if (elapsedMs >= 1500L && task.bytesProcessed > 0L && (task.totalBytes ?: 0L) > task.bytesProcessed) {
                                    val remBytes = (task.totalBytes ?: 0L) - task.bytesProcessed
                                    val etaSec = ((elapsedMs.toDouble() / task.bytesProcessed.toDouble()) * remBytes / 1000.0).toLong().coerceAtLeast(1L)
                                    val m = etaSec / 60L
                                    val s = etaSec % 60L
                                    if (m > 0L) " • ETA ~${m}m ${s}s" else " • ETA ~${s}s"
                                } else ""
                                Text(
                                    "${(progress * 100f).roundToInt()}% • ${Formatters.formatBytes(task.bytesProcessed)} / ${Formatters.formatBytes(task.totalBytes ?: 0L)}$etaText",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    "${Formatters.formatBytes(task.bytesProcessed)} processed",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    task.resultSummary?.let { summary ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                            color = ForgixThemeTokens.semantic.success
                        )
                    }

                    task.errorDetails?.let { err ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (task.status == TaskStatus.CANCELLED) ForgixThemeTokens.semantic.warning else MaterialTheme.colorScheme.error
                        )
                    }

                    if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.QUEUED) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(onClick = { container.taskManager.cancel(task.id) }) {
                            Icon(Icons.Outlined.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel Task")
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        ForgixConfirmDialog(
            title = "Clear completed history?",
            message = "Removes completed, failed, and cancelled task records while keeping active tasks untouched.",
            confirmLabel = "Clear",
            destructive = true,
            onConfirm = {
                showClearDialog = false
                scope.launch { container.taskManager.clearTerminalTasks() }
            },
            onDismiss = { showClearDialog = false }
        )
    }
}
