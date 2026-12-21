package com.xneon.forgix.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.moduleIconFor
import com.xneon.forgix.core.engine.ModuleRegistry
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.RecentFileRecord
import com.xneon.forgix.core.model.SettingsSection
import com.xneon.forgix.core.model.WorkspaceRecord

private data class SearchEntry(
    val category: String,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit
)

private val searchSuggestions = listOf(
    "boot.img", "sparse", "payload.bin", "super.img", "DTB", "ELF", "Theme", "Storage", "Workspace"
)

@Composable
fun GlobalSearchScreen(
    recentFiles: List<RecentFileRecord>,
    workspaces: List<WorkspaceRecord>,
    onBack: () -> Unit,
    onOpenModule: (ModuleId) -> Unit,
    onOpenSetting: (SettingsSection) -> Unit,
    onOpenRecentFile: (RecentFileRecord) -> Unit,
    onOpenWorkspace: (WorkspaceRecord) -> Unit,
    onOpenFormats: () -> Unit,
    onOpenAbout: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    var query by remember { mutableStateOf("") }

    val results = remember(query, recentFiles, workspaces) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@remember emptyList<SearchEntry>()

        buildList {
            ModuleRegistry.modules.filter {
                it.name.lowercase().contains(q) ||
                    it.shortDescription.lowercase().contains(q) ||
                    it.supportedExtensions.any { ext -> ext.contains(q) }
            }.forEach { module ->
                add(SearchEntry("Module", module.name, "${module.availability.label} • ${module.shortDescription}") { onOpenModule(module.id) })
            }

            SettingsSection.entries.filter {
                it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
            }.forEach { section ->
                add(
                    SearchEntry("Settings", section.title, section.subtitle) {
                        if (section == SettingsSection.ABOUT) onOpenAbout() else onOpenSetting(section)
                    }
                )
            }

            recentFiles.filter {
                it.displayName.lowercase().contains(q) || it.formatName.lowercase().contains(q)
            }.forEach { file ->
                add(SearchEntry("Recent File", file.displayName, file.formatName) { onOpenRecentFile(file) })
            }

            workspaces.filter {
                it.name.lowercase().contains(q) || it.description.lowercase().contains(q)
            }.forEach { ws ->
                add(SearchEntry("Workspace", ws.name, ws.treeDisplayLabel) { onOpenWorkspace(ws) })
            }

            ModuleRegistry.supportedFormats.filter {
                it.formatName.lowercase().contains(q) || it.extensions.any { ext -> ext.contains(q) }
            }.forEach { fmt ->
                add(SearchEntry("Format", fmt.formatName, "${fmt.extensions.joinToString(", ") { ".$it" }} • ${fmt.phase1Support}") { onOpenFormats() })
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search modules, files, formats, settings…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 8.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            if (query.isBlank()) {
                item {
                    ForgixSectionHeader(title = "Suggestions")
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(searchSuggestions) { suggestion ->
                            AssistChip(
                                onClick = { query = suggestion },
                                label = { Text(suggestion) }
                            )
                        }
                    }
                }
                item {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Search,
                        title = "Search XNEON FORGIX",
                        message = "Find engineering modules, supported binary formats, recent files, workspaces, and configuration screens."
                    )
                }
            } else if (results.isEmpty()) {
                item {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Search,
                        title = "No results for \"$query\"",
                        message = "Try searching for a module name, file extension (e.g., img, dtb, elf), workspace, or settings category."
                    )
                }
            } else {
                item {
                    ForgixSectionHeader(title = "Matches (${results.size})")
                }
                items(results) { entry ->
                    val icon = when (entry.category) {
                        "Module" -> moduleIconFor(
                            ModuleRegistry.modules.firstOrNull { it.name == entry.title }?.id ?: ModuleId.BOOTFORGE
                        )
                        "Settings" -> Icons.Outlined.Settings
                        "Workspace" -> Icons.Outlined.FolderOpen
                        "Format" -> Icons.Outlined.Tune
                        else -> Icons.Outlined.Description
                    }
                    ForgixCard(onClick = entry.onClick) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.category.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(entry.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    entry.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
