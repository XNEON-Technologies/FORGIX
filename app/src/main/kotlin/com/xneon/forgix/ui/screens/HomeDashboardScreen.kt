package com.xneon.forgix.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xneon.forgix.core.designsystem.ForgixAnimatedCounter
import com.xneon.forgix.core.designsystem.ForgixAnimatedProgressBar
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixLogo
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixStatusPill
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.ModuleAvailabilityPill
import com.xneon.forgix.core.designsystem.TaskStatusPill
import com.xneon.forgix.core.designsystem.moduleIconFor
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.ModuleRegistry
import com.xneon.forgix.core.model.EngineeringModuleDescriptor
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.RecentFileRecord
import com.xneon.forgix.core.model.SystemSnapshot
import com.xneon.forgix.core.model.TaskRecord
import com.xneon.forgix.core.model.TaskStatus

private data class QuickActionItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

@Composable
fun HomeDashboardScreen(
    systemSnapshot: SystemSnapshot,
    recentFiles: List<RecentFileRecord>,
    tasks: List<TaskRecord>,
    workspaceCount: Int,
    onOpenFilePicker: () -> Unit,
    onInspectImagePicker: () -> Unit,
    onOpenHexViewerPicker: () -> Unit,
    onOpenFirmwareModule: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAllTools: () -> Unit,
    onOpenModule: (ModuleId) -> Unit,
    onOpenRecentFile: (RecentFileRecord) -> Unit,
    onOpenFileManager: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    val runningCount = remember(tasks) {
        tasks.count { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED }
    }
    val completedCount = remember(tasks) { tasks.count { it.status == TaskStatus.COMPLETED } }
    val failedCount = remember(tasks) { tasks.count { it.status == TaskStatus.FAILED } }
    val modulePairs = remember { ModuleRegistry.modules.chunked(2) }

    val quickActions = remember(workspaceCount, tasks.size) {
        listOf(
            QuickActionItem("Open File", "Inspect any file", Icons.Outlined.Description, onOpenFilePicker),
            QuickActionItem("Image Unpacker", "EXT4 & boot guard", Icons.Outlined.Memory, onInspectImagePicker),
            QuickActionItem("Hex Viewer", "Stream raw bytes", Icons.Outlined.Code, onOpenHexViewerPicker),
            QuickActionItem("Analyze Firmware", "DTB / DTBO / ELF", Icons.Outlined.Build, onOpenFirmwareModule),
            QuickActionItem("Open Workspace", "$workspaceCount linked", Icons.Outlined.FolderOpen, onOpenWorkspace),
            QuickActionItem("Recent Operations", "${tasks.size} recorded", Icons.Outlined.History, onOpenActivity)
        )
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
        // A. Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    ForgixLogo(size = 38.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "XNEON FORGIX",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Engineer Without Limits.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Outlined.Search, contentDescription = "Global Search")
                    }
                    IconButton(onClick = onOpenActivity) {
                        BadgedBox(
                            badge = {
                                if (runningCount > 0) {
                                    Badge { Text(runningCount.toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Outlined.Notifications, contentDescription = "Task Activity")
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                }
            }
        }

        // B. Welcome Section
        item(key = "home_welcome", contentType = "welcome") {
            ForgixCard(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ForgixStatusPill(
                        label = if (runningCount > 0) "$runningCount active task(s)" else "Offline-First Ready",
                        foreground = if (runningCount > 0) ForgixThemeTokens.semantic.info else ForgixThemeTokens.semantic.success,
                        background = if (runningCount > 0) ForgixThemeTokens.semantic.infoContainer else ForgixThemeTokens.semantic.successContainer
                    )
                    Text(
                        text = "v${systemSnapshot.appVersionName}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Welcome to XNEON FORGIX",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Inspect Android boot images, sparse partitions, OTA payload headers, firmware binaries, and scoped project folders directly on your device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onOpenFileManager) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("File Manager", style = MaterialTheme.typography.labelLarge)
                    }
                    FilledTonalButton(onClick = onOpenFilePicker) {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Inspect File", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // Live Task & Storage Summary
        item(key = "home_summary", contentType = "summary") {
            ForgixCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        ForgixAnimatedCounter(
                            value = runningCount,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Active", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        ForgixAnimatedCounter(
                            value = completedCount,
                            style = MaterialTheme.typography.titleLarge,
                            color = ForgixThemeTokens.semantic.success
                        )
                        Text("Completed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        ForgixAnimatedCounter(
                            value = failedCount,
                            style = MaterialTheme.typography.titleLarge,
                            color = if (failedCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                        Text("Failed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        ForgixAnimatedCounter(
                            value = workspaceCount,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text("Projects", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // C. Quick Actions
        item(key = "home_quick_actions", contentType = "quick_actions") {
            ForgixSectionHeader(title = "Quick Actions")
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(quickActions, key = { it.title }) { action ->
                    ForgixCard(
                        modifier = Modifier.width(146.dp),
                        onClick = action.onClick
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = action.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = action.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // D. Engineering Modules
        item(key = "home_modules_header", contentType = "section_header") {
            ForgixSectionHeader(
                title = "Engineering Modules (${ModuleRegistry.modules.size})",
                actionLabel = "View All",
                onActionClick = onOpenAllTools
            )
        }
        items(modulePairs, key = { pair -> pair.joinToString("_") { it.id.name } }) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.itemGap)
            ) {
                pair.forEach { module ->
                    DashboardModuleCard(
                        module = module,
                        onClick = { onOpenModule(module.id) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        // E. Recent Activity
        item(key = "home_recent_header", contentType = "section_header") {
            ForgixSectionHeader(
                title = "Recent Activity",
                actionLabel = if (tasks.isNotEmpty() || recentFiles.isNotEmpty()) "Activity Log" else null,
                onActionClick = if (tasks.isNotEmpty() || recentFiles.isNotEmpty()) onOpenActivity else null
            )
        }
        if (recentFiles.isEmpty() && tasks.isEmpty()) {
            item(key = "home_recent_empty", contentType = "empty") {
                ForgixEmptyState(
                    icon = Icons.Outlined.History,
                    title = "No recent activity yet",
                    message = "Inspect a boot image, firmware binary, or open a file via SAF to see recent files and task history here.",
                    actionLabel = "Open File",
                    onActionClick = onOpenFilePicker
                )
            }
        } else {
            items(tasks.take(3), key = { "task_${it.id}" }, contentType = { "recent_task" }) { task ->
                ForgixCard(onClick = onOpenActivity) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = task.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = task.inputLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TaskStatusPill(task.status)
                    }
                    if (task.status == TaskStatus.RUNNING) {
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixAnimatedProgressBar(progressFraction = task.progressFraction)
                    }
                    task.resultSummary?.let { summary ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            items(recentFiles.take(4), key = { "file_${it.uriString}" }, contentType = { "recent_file" }) { file ->
                ForgixCard(onClick = { onOpenRecentFile(file) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (file.moduleId != null) moduleIconFor(file.moduleId!!) else Icons.Outlined.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${file.formatName} • ${Formatters.formatBytes(file.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = Formatters.formatTimestampShort(file.lastOpenedMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // F. System Information
        item {
            ForgixSectionHeader(title = "System Information")
            Spacer(modifier = Modifier.height(8.dp))
            ForgixCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Storage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${systemSnapshot.manufacturer} ${systemSnapshot.model}",
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                ForgixMetricRow("Android Version", "${systemSnapshot.androidVersion} (API ${systemSnapshot.apiLevel})", monospaceValue = true)
                ForgixMetricRow("CPU Architecture", systemSnapshot.supportedAbis.joinToString(", "), monospaceValue = true)
                ForgixMetricRow("Device / Hardware", "${systemSnapshot.deviceCodename} / ${systemSnapshot.hardware}", monospaceValue = true)
                ForgixMetricRow(
                    "Available Storage",
                    "${Formatters.formatBytes(systemSnapshot.availableStorageBytes)} / ${Formatters.formatBytes(systemSnapshot.totalStorageBytes)}",
                    monospaceValue = true
                )
                ForgixMetricRow(
                    "Memory (Available)",
                    "${Formatters.formatBytes(systemSnapshot.availableRamBytes)} / ${Formatters.formatBytes(systemSnapshot.totalRamBytes)}",
                    monospaceValue = true
                )
                ForgixMetricRow(
                    "Application Version",
                    "${systemSnapshot.appVersionName} (${systemSnapshot.appVersionCode})",
                    monospaceValue = true
                )
                if (systemSnapshot.securityPatch != null) {
                    ForgixMetricRow("Security Patch", systemSnapshot.securityPatch!!, monospaceValue = true)
                }
            }
        }
    }
}

@Composable
private fun DashboardModuleCard(
    module: EngineeringModuleDescriptor,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    ForgixCard(
        modifier = modifier,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = moduleIconFor(module.id),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
            ModuleAvailabilityPill(module.availability)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = module.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = module.shortDescription,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 2,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Open module",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
