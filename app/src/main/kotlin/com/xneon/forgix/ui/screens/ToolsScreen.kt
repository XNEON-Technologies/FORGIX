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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.ModuleAvailabilityPill
import com.xneon.forgix.core.designsystem.moduleIconFor
import com.xneon.forgix.core.engine.ModuleRegistry
import com.xneon.forgix.core.model.EngineeringModuleDescriptor
import com.xneon.forgix.core.model.ModuleId

enum class ToolCategory(val title: String, val chipLabel: String, val moduleIds: List<ModuleId>) {
    BOOT_AND_RECOVERY("BOOT & RECOVERY", "Boot", listOf(ModuleId.BOOTFORGE)),
    PARTITION_AND_IMAGE("PARTITION & IMAGE", "Partition", listOf(ModuleId.IMAGEFORGE, ModuleId.PARTITIONFORGE)),
    OTA_AND_ROM("OTA & ROM", "OTA & ROM", listOf(ModuleId.PAYLOADFORGE, ModuleId.ROMWORKSPACE)),
    FIRMWARE("FIRMWARE", "Firmware", listOf(ModuleId.FIRMWAREFORGE)),
    ARCHIVE("ARCHIVE", "Archive", listOf(ModuleId.ARCHIVEFORGE)),
    DIAGNOSTICS("DIAGNOSTICS", "Diagnostics", listOf(ModuleId.DROIDDOCTOR)),
    DEVELOPER_UTILITIES("DEVELOPER UTILITIES", "Utilities", listOf(ModuleId.DROIDTERMINAL))
}

private sealed interface ToolListItem {
    val key: String
    data class Header(val title: String) : ToolListItem {
        override val key: String = "hdr_$title"
    }
    data class ModuleRow(val module: EngineeringModuleDescriptor) : ToolListItem {
        override val key: String = "mod_${module.id.name}"
    }
}

@Composable
fun ToolsScreen(
    onOpenModule: (ModuleId) -> Unit,
    onOpenGeneralImage: () -> Unit = {},
    onOpenRomEngineering: () -> Unit = {},
    onOpenFormatsReference: () -> Unit,
    onOpenFilePicker: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    val motionEnabled = ForgixThemeTokens.motionEnabled
    var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }

    val modulesById = remember { ModuleRegistry.modules.associateBy { it.id } }
    val rows = remember(selectedCategory) {
        val cats = if (selectedCategory == null) ToolCategory.entries else listOf(selectedCategory!!)
        buildList {
            for (cat in cats) {
                add(ToolListItem.Header(cat.title))
                for (modId in cat.moduleIds) {
                    modulesById[modId]?.let { add(ToolListItem.ModuleRow(it)) }
                }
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
        item(key = "tools_header", contentType = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Engineering Tools", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "All 9 modules unified inside XNEON FORGIX (one app).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onOpenSearch) {
                    Icon(Icons.Outlined.Search, contentDescription = "Search tools")
                }
            }
        }

        item(key = "tools_quick_cards", contentType = "quick_cards") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ForgixCard(onClick = onOpenGeneralImage) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("General Image Unpacker & Repacker", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "EXT2/3/4 raw & sparse images with SELinux/POSIX manifest + automatic boot.img → BootForge guard",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                ForgixCard(onClick = onOpenRomEngineering) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CompareArrows,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("ROM Modifier & Porting Analyzer", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Inspect ROM ZIPs, modify build.prop/entries, rebuild ZIPs, and compare Source vs Target VINTF/fstab/SoC",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ForgixCard(
                        modifier = Modifier.weight(1f),
                        onClick = onOpenFilePicker
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Inspect Any File", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Magic bytes, picture & hex preview",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ForgixCard(
                        modifier = Modifier.weight(1f),
                        onClick = onOpenFormatsReference
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FormatListBulleted,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Format Matrix", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${ModuleRegistry.supportedFormats.size} tracked formats",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item(key = "tools_category_chips", contentType = "chips") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "chip_all") {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All (${ModuleRegistry.modules.size})") }
                    )
                }
                items(ToolCategory.entries, key = { it.name }) { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = {
                            selectedCategory = if (selectedCategory == category) null else category
                        },
                        label = { Text(category.chipLabel) }
                    )
                }
            }
        }

        items(
            items = rows,
            key = { it.key },
            contentType = { if (it is ToolListItem.Header) "section" else "module" }
        ) { row ->
            val animMod = if (motionEnabled) Modifier.animateItem() else Modifier
            when (row) {
                is ToolListItem.Header -> ForgixSectionHeader(title = row.title, modifier = animMod)
                is ToolListItem.ModuleRow -> ToolModuleRowCard(
                    module = row.module,
                    modifier = animMod,
                    onClick = { onOpenModule(row.module.id) }
                )
            }
        }
    }
}

@Composable
private fun ToolModuleRowCard(
    module: EngineeringModuleDescriptor,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extSummary = remember(module.supportedExtensions) {
        if (module.supportedExtensions.isNotEmpty()) {
            module.supportedExtensions.joinToString("  •  ") { ".$it" }
        } else {
            "Internal FORGIX workspace"
        }
    }

    ForgixCard(modifier = modifier, onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = moduleIconFor(module.id),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = module.name,
                        style = MaterialTheme.typography.titleMedium
                    )
                    ModuleAvailabilityPill(module.availability)
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = module.shortDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = extSummary,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = "Open ${module.name}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
