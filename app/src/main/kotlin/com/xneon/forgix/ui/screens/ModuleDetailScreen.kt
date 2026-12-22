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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixStatusPill
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.ModuleAvailabilityPill
import com.xneon.forgix.core.designsystem.moduleIconFor
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.ModuleRegistry
import com.xneon.forgix.core.model.CapabilityState
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.RecentFileRecord

@Composable
fun ModuleDetailScreen(
    moduleId: ModuleId,
    recentFiles: List<RecentFileRecord>,
    onBack: () -> Unit,
    onPickFileToInspect: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenFileManager: () -> Unit,
    onOpenRecentFile: (RecentFileRecord) -> Unit
) {
    val module = ModuleRegistry.byId(moduleId)
    val spacing = ForgixThemeTokens.spacing
    val relatedRecent = recentFiles.filter { it.moduleId == moduleId }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = 8.dp,
            bottom = 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = module.name,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f)
                )
                ModuleAvailabilityPill(module.availability)
            }
        }

        item {
            ForgixCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = moduleIconFor(module.id),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(module.targetPhase, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        if (module.supportedExtensions.isNotEmpty()) {
                            Text(
                                "Extensions: ${module.supportedExtensions.joinToString(", ") { ".$it" }}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = module.purpose,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(14.dp))
                if (module.id == ModuleId.ROMWORKSPACE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onOpenWorkspace, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Workspaces")
                        }
                        OutlinedButton(onClick = onOpenFileManager, modifier = Modifier.weight(1f)) {
                            Text("File Manager")
                        }
                    }
                } else if (module.supportsDirectInspect) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onPickFileToInspect, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Select File to Inspect")
                        }
                        OutlinedButton(onClick = onOpenFileManager) {
                            Text("Browse")
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenFileManager,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Browse Files in File Manager")
                    }
                }
            }
        }

        item {
            ForgixSectionHeader(title = "Capability Matrix")
        }

        items(module.capabilities) { capability ->
            val sem = ForgixThemeTokens.semantic
            ForgixCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = if (capability.implemented) Icons.Outlined.CheckCircle else Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = if (capability.implemented) sem.success else sem.warning,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val (pillFg, pillBg) = when (capability.state) {
                            CapabilityState.AVAILABLE -> sem.success to sem.successContainer
                            CapabilityState.INSPECT_ONLY -> sem.info to sem.infoContainer
                            CapabilityState.PARTIAL -> sem.warning to sem.warningContainer
                            CapabilityState.PLANNED -> sem.warning to sem.warningContainer
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = capability.title,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            ForgixStatusPill(
                                label = capability.state.label,
                                foreground = pillFg,
                                background = pillBg
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = capability.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        capability.limitationNote?.let { note ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Limitation: $note",
                                style = MaterialTheme.typography.labelSmall,
                                color = sem.warning
                            )
                        }
                    }
                }
            }
        }

        if (relatedRecent.isNotEmpty()) {
            item {
                ForgixSectionHeader(title = "Recent Files for ${module.name}")
            }
            items(relatedRecent) { file ->
                ForgixCard(onClick = { onOpenRecentFile(file) }) {
                    Text(file.displayName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${file.formatName} • ${Formatters.formatBytes(file.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
