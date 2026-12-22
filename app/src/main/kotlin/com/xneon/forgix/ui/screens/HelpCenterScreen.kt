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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.xneon.forgix.core.designsystem.ForgixFrameDiagnostics
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.ModuleAvailabilityPill
import com.xneon.forgix.core.engine.ModuleRegistry
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.ui.components.ForgixBugReportDialog
import java.util.Locale

private data class FaqItem(val title: String, val body: String)

private val troubleshootingItems = listOf(
    FaqItem(
        "super.img reports LpMetadataGeometry not found",
        "Many ROMs ship super.img in Android Sparse format (magic 0xED26FF3A). Open it in ImageForge first, convert Sparse → Raw IMG, then open the raw output in PartitionForge."
    ),
    FaqItem(
        "Brotli .new.dat.br alone doesn't make an IMG",
        "Decompressing *.new.dat.br produces raw block payload data (.new.dat), not a mounted filesystem image. Pair it with the matching *.transfer.list in ImageForge's DAT.BR tab to reconstruct a raw partition IMG."
    ),
    FaqItem(
        "PayloadForge marks a partition as Delta / Unsupported",
        "Incremental OTAs use delta ops (SOURCE_COPY, BSDIFF, BROTLI_BSDIFF, PUFFDIFF) that require old source partitions from a running device. Full-OTA ops (REPLACE, REPLACE_BZ, REPLACE_XZ, REPLACE_ZSTD, ZERO, DISCARD) are supported and SHA-256 verified."
    ),
    FaqItem(
        "ArchiveForge rejected an entry or stopped extraction",
        "For safety, Zip-Slip paths (../, leading /, Windows drives, NUL bytes) are rejected, symlinks/special devices are skipped, and configurable size/entry limits prevent archive bombs."
    ),
    FaqItem(
        "Move is blocked when Preserve Original Files is on",
        "Processing Settings enables Preserve Original Files by default to prevent accidental source deletion. Use Copy, or toggle it off explicitly if you want Move to remove sources after verified copy."
    ),
    FaqItem(
        "BootForge warns about AVB boot signature",
        "Replacing kernel or ramdisk payloads inside a signed boot.img (v4) invalidates the original cryptographic AVB boot signature. Re-signing is required for locked/enforcing verified boot targets."
    )
)

@Composable
fun HelpCenterScreen(
    onBack: () -> Unit,
    onOpenFormats: () -> Unit,
    onOpenModule: (ModuleId) -> Unit,
    onOpenAbout: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    var showBugDialog by remember { mutableStateOf(false) }
    var frameSnapshot by remember { mutableStateOf(ForgixFrameDiagnostics.snapshot()) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text("Help & Documentation", style = MaterialTheme.typography.titleLarge)
                Text("Guides, troubleshooting, permissions & safety", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 8.dp, spacing.screenHorizontal, 28.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item {
                ForgixCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Safety & Permissions", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "XNEON FORGIX runs without root privileges, uses Android Storage Access Framework (no MANAGE_EXTERNAL_STORAGE), never flashes partitions or modifies bootloaders, and uses INTERNET solely for manual GitHub update checks. Static checks in DroidDoctor never guarantee a ROM is safe to flash.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onOpenFormats, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.FormatListBulleted, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Format Matrix")
                        }
                        OutlinedButton(onClick = onOpenAbout, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.HelpOutline, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("About")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { showBugDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.BugReport, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Report a Bug on GitHub")
                    }
                }
            }

            item {
                ForgixCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("UI Frame Timing Diagnostics", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    ForgixMetricRow("Display Refresh Rate", "${frameSnapshot.refreshRateHz.toInt()} Hz", monospaceValue = true)
                    ForgixMetricRow("Measured Frames / Slow", "${frameSnapshot.totalFrames} / ${frameSnapshot.jankyFrames} (${String.format(Locale.US, "%.1f", frameSnapshot.jankPercent)}%)", monospaceValue = true)
                    ForgixMetricRow("Last / Max Frame Time", "${String.format(Locale.US, "%.2f", frameSnapshot.lastFrameMs)} / ${String.format(Locale.US, "%.2f", frameSnapshot.maxFrameMs)} ms", monospaceValue = true)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { frameSnapshot = ForgixFrameDiagnostics.snapshot() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Refresh Frame Timing Sample")
                    }
                }
            }

            item { ForgixSectionHeader("Engineering Modules (${ModuleRegistry.modules.size})") }
            items(ModuleRegistry.modules, key = { it.id.name }) { m ->
                ForgixCard(onClick = { onOpenModule(m.id) }) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(m.name, style = MaterialTheme.typography.titleSmall)
                        ModuleAvailabilityPill(m.availability)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(m.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            item { ForgixSectionHeader("Troubleshooting & Common Errors") }
            items(troubleshootingItems) { item ->
                ForgixCard {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = ForgixThemeTokens.semantic.warning)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(item.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showBugDialog) {
        ForgixBugReportDialog(onDismiss = { showBugDialog = false })
    }
}
