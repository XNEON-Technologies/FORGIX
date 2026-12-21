package com.xneon.forgix.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import com.xneon.forgix.core.designsystem.ForgixAnimatedEntrance
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixMotionSpecs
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

@Composable
fun ToolsScreen(
    onOpenModule: (ModuleId) -> Unit,
    onOpenFormatsReference: () -> Unit,
    onOpenFilePicker: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    val motionEnabled = ForgixThemeTokens.motionEnabled
    var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }

    val modulesById = remember { ModuleRegistry.modules.associateBy { it.id } }
    val visibleCategories = remember(selectedCategory) {
        if (selectedCategory == null) ToolCategory.entries else listOf(selectedCategory!!)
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
        item(key = "tools_header") {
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

        item(key = "tools_quick_cards") {
            ForgixAnimatedEntrance(index = 0) {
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
                            "Magic bytes & hex preview",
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

        item(key = "tools_category_chips") {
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

        item(key = "tools_categories_content") {
            AnimatedContent(
                targetState = visibleCategories,
                transitionSpec = {
                    if (motionEnabled) {
                        fadeIn(tween(180, easing = ForgixMotionSpecs.StandardEase)) togetherWith
                            fadeOut(tween(120, easing = ForgixMotionSpecs.StandardEase))
                    } else {
                        EnterTransition.None togetherWith ExitTransition.None
                    }
                },
                label = "toolsCategoryFilter"
            ) { categories ->
                Column(verticalArrangement = Arrangement.spacedBy(spacing.itemGap)) {
                    var animIdx = 1
                    categories.forEach { category ->
                        ForgixSectionHeader(title = category.title)
                        category.moduleIds.forEach { modId ->
                            val module = modulesById[modId] ?: return@forEach
                            val currentIdx = animIdx++
                            ForgixAnimatedEntrance(index = currentIdx) {
                                ToolModuleRowCard(
                                    module = module,
                                    onClick = { onOpenModule(module.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolModuleRowCard(
    module: EngineeringModuleDescriptor,
    onClick: () -> Unit
) {
    ForgixCard(onClick = onClick) {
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
                    text = if (module.supportedExtensions.isNotEmpty()) {
                        module.supportedExtensions.joinToString("  •  ") { ".$it" }
                    } else {
                        "Internal FORGIX workspace"
                    },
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
