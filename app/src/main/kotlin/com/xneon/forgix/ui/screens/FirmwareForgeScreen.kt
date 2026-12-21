package com.xneon.forgix.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixErrorState
import com.xneon.forgix.core.designsystem.ForgixLoadingState
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixModuleAction
import com.xneon.forgix.core.designsystem.ForgixModuleActionPanel
import com.xneon.forgix.core.designsystem.ForgixModuleTopBar
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixStatusPill
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.FirmwareParsers
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.DtbReport
import com.xneon.forgix.core.model.DtboReport
import com.xneon.forgix.core.model.ElfReport
import com.xneon.forgix.core.model.MbnReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface FirmwareAnalysis {
    data class Dtb(val report: DtbReport, val truncatedRead: Boolean) : FirmwareAnalysis
    data class Dtbo(val report: DtboReport, val truncatedRead: Boolean) : FirmwareAnalysis
    data class Elf(val report: ElfReport, val truncatedRead: Boolean) : FirmwareAnalysis
    data class Mbn(val report: MbnReport, val truncatedRead: Boolean) : FirmwareAnalysis
    data class Unsupported(val reason: String) : FirmwareAnalysis
}

@Composable
fun FirmwareForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenHexViewer: (String) -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var fileName by remember { mutableStateOf("FirmwareForge") }
    var fileSize by remember { mutableStateOf(0L) }
    var analysis by remember { mutableStateOf<FirmwareAnalysis?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            activeUri = uri.toString()
            loadNonce++
        }
    }

    val hexPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            onOpenHexViewer(uri.toString())
        }
    }

    LaunchedEffect(activeUri, loadNonce) {
        val uriStr = activeUri ?: return@LaunchedEffect
        val uri = Uri.parse(uriStr)
        isLoading = true
        errorMessage = null
        selectedTab = 0
        runCatching {
            withContext(Dispatchers.IO) {
                val (name, size) = container.fileRepository.queryBasicMeta(uri)
                val (bytes, trunc) = container.fileRepository.openInputStream(uri).use { stream ->
                    FirmwareParsers.readBoundedSample(stream)
                }
                val result = when {
                    bytes.size >= 4 && bytes[0] == 0xD0.toByte() && bytes[1] == 0x0D.toByte() && bytes[2] == 0xFE.toByte() && bytes[3] == 0xED.toByte() ->
                        FirmwareAnalysis.Dtb(FirmwareParsers.parseDtb(bytes, size), trunc)
                    bytes.size >= 4 && bytes[0] == 0xD7.toByte() && bytes[1] == 0xB7.toByte() && bytes[2] == 0xAB.toByte() && bytes[3] == 0x1E.toByte() ->
                        FirmwareAnalysis.Dtbo(FirmwareParsers.parseDtbo(bytes, size), trunc)
                    bytes.size >= 4 && bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte() -> {
                        if (name.lowercase().endsWith(".mbn")) {
                            FirmwareAnalysis.Mbn(FirmwareParsers.parseMbn(bytes, size, name), trunc)
                        } else {
                            FirmwareAnalysis.Elf(FirmwareParsers.parseElf(bytes, size, name), trunc)
                        }
                    }
                    name.lowercase().endsWith(".mbn") ->
                        FirmwareAnalysis.Mbn(FirmwareParsers.parseMbn(bytes, size, name), trunc)
                    else -> FirmwareAnalysis.Unsupported("No DTB, DTBO, ELF, or plausible MBN header matched. Open Hex Viewer to inspect raw bytes.")
                }
                Triple(name, size, result)
            }
        }.onSuccess { (name, size, result) ->
            fileName = name
            fileSize = size
            analysis = result
        }.onFailure { err ->
            errorMessage = err.message ?: "Firmware analysis failed."
        }
        isLoading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "FirmwareForge",
            subtitle = if (activeUri != null) "$fileName • ${Formatters.formatBytes(fileSize)}" else "DTB, DTBO, ELF & MBN Analyzer",
            onBack = onBack,
            actions = activeUri?.let { uri ->
                {
                    IconButton(onClick = { onOpenHexViewer(uri) }) {
                        Icon(Icons.Outlined.Code, contentDescription = "Open Hex Viewer")
                    }
                }
            }
        )

        Column(modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 4.dp)) {
            ForgixModuleActionPanel(
                description = "Inspect DTB, DTBO, ELF32/ELF64, or Qualcomm MBN headers, or jump straight into the streaming Hex Viewer.",
                primaryActions = listOf(
                    ForgixModuleAction(
                        label = "Inspect",
                        icon = Icons.Outlined.Search,
                        primary = true,
                        onClick = { picker.launch(arrayOf("*/*")) }
                    ),
                    ForgixModuleAction(
                        label = "Hex Viewer",
                        icon = Icons.Outlined.Code,
                        onClick = {
                            val current = activeUri
                            if (current != null) onOpenHexViewer(current)
                            else hexPicker.launch(arrayOf("*/*"))
                        }
                    )
                ),
                capabilityNote = "Read-only bounded 16 MiB parser • Repacking DTB/DTBO/ELF/MBN not supported"
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        when {
            activeUri == null -> Column(modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 8.dp)) {
                ForgixEmptyState(
                    icon = Icons.Outlined.Build,
                    title = "Ready to analyze firmware binaries",
                    message = "Select a DTB, DTBO, ELF, or MBN file via Inspect, or open any binary directly in the Hex Viewer."
                )
            }
            isLoading -> ForgixLoadingState("Parsing firmware structure…")
            errorMessage != null -> Column(modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 8.dp)) {
                ForgixErrorState("Analysis failed", errorMessage!!)
            }
            analysis != null -> when (val res = analysis!!) {
                is FirmwareAnalysis.Unsupported -> Column(modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 8.dp)) {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Code,
                        title = "Not a recognized firmware format",
                        message = res.reason,
                        actionLabel = "Open Hex Viewer",
                        onActionClick = { onOpenHexViewer(activeUri!!) }
                    )
                }
                is FirmwareAnalysis.Dtb -> DtbReportView(res.report, selectedTab) { selectedTab = it }
                is FirmwareAnalysis.Dtbo -> DtboReportView(res.report)
                is FirmwareAnalysis.Elf -> ElfReportView(res.report, selectedTab) { selectedTab = it }
                is FirmwareAnalysis.Mbn -> MbnReportView(res.report, selectedTab) { selectedTab = it }
            }
        }
    }
}

@Composable
private fun DtbReportView(report: DtbReport, tab: Int, onTab: (Int) -> Unit) {
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic
    TabRow(selectedTabIndex = tab.coerceIn(0, 2)) {
        Tab(selected = tab == 0, onClick = { onTab(0) }, text = { Text("Header") })
        Tab(selected = tab == 1, onClick = { onTab(1) }, text = { Text("Nodes (${report.nodes.size})") })
        Tab(selected = tab == 2, onClick = { onTab(2) }, text = { Text("Props (${report.properties.size})") })
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.screenHorizontal, 12.dp, spacing.screenHorizontal, 24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        when (tab.coerceIn(0, 2)) {
            0 -> item {
                ForgixCard {
                    ForgixStatusPill(
                        if (report.valid) "Valid FDT Header" else "Invalid DTB",
                        if (report.valid) sem.success else MaterialTheme.colorScheme.error,
                        if (report.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ForgixMetricRow("Declared Total Size", Formatters.formatBytes(report.totalSize), monospaceValue = true)
                    ForgixMetricRow("FDT Version", "${report.version} (compat ${report.lastCompVersion})", monospaceValue = true)
                    ForgixMetricRow("Struct Offset / Size", "0x${report.offDtStruct.toString(16)} / ${report.sizeDtStruct} B", monospaceValue = true)
                    ForgixMetricRow("Strings Offset / Size", "0x${report.offDtStrings.toString(16)} / ${report.sizeDtStrings} B", monospaceValue = true)
                    ForgixMetricRow("Mem Reserve Entries", report.memReserveEntries.toString(), monospaceValue = true)
                    ForgixMetricRow("Boot CPUID Phys", report.bootCpuidPhys.toString(), monospaceValue = true)
                    if (report.truncated) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Tree output truncated at safety cap.", style = MaterialTheme.typography.bodySmall, color = sem.warning)
                    }
                    WarningsBlock(report.warnings)
                }
            }
            1 -> items(report.nodes) { node ->
                ForgixCard {
                    Text(node.path, style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily))
                    Text("${node.propertyCount} property(ies)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            2 -> items(report.properties) { prop ->
                ForgixCard {
                    Text(prop.nodePath, style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.primary)
                    Text("${prop.name} (${prop.lengthBytes} B)", style = MaterialTheme.typography.titleSmall)
                    Text(prop.previewValue, style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DtboReportView(report: DtboReport) {
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.screenHorizontal, 12.dp, spacing.screenHorizontal, 24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item {
            ForgixCard {
                ForgixStatusPill(
                    if (report.valid) "Valid DTBO Table" else "Invalid DTBO",
                    if (report.valid) sem.success else MaterialTheme.colorScheme.error,
                    if (report.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                )
                Spacer(modifier = Modifier.height(8.dp))
                ForgixMetricRow("Table Version", report.tableVersion.toString(), monospaceValue = true)
                ForgixMetricRow("Total Size", Formatters.formatBytes(report.totalSize), monospaceValue = true)
                ForgixMetricRow("Entry Count", report.dtEntryCount.toString(), monospaceValue = true)
                ForgixMetricRow("Entry Size / Offset", "${report.dtEntrySize} B @ 0x${report.dtEntriesOffset.toString(16)}", monospaceValue = true)
                ForgixMetricRow("Page Size", "${report.pageSize} B", monospaceValue = true)
                WarningsBlock(report.warnings)
            }
        }
        item { ForgixSectionHeader("DTBO Entries (${report.entries.size})") }
        items(report.entries, key = { it.index }) { e ->
            ForgixCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Entry #${e.index}", style = MaterialTheme.typography.titleSmall)
                    ForgixStatusPill(
                        if (e.withinBounds && e.hasValidFdtMagic) "FDT Valid" else if (e.withinBounds) "Bounds OK" else "Out of Bounds",
                        if (e.withinBounds && e.hasValidFdtMagic) sem.success else sem.warning,
                        if (e.withinBounds && e.hasValidFdtMagic) sem.successContainer else sem.warningContainer
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                ForgixMetricRow("Offset / Size", "0x${e.dtOffset.toString(16)} / ${Formatters.formatBytes(e.dtSize)}", monospaceValue = true)
                ForgixMetricRow("ID / Rev", "0x${e.id.toString(16)} / 0x${e.rev.toString(16)}", monospaceValue = true)
                ForgixMetricRow("Custom[0..3]", e.customFields.joinToString(", ") { "0x${it.toString(16)}" }, monospaceValue = true)
            }
        }
    }
}

@Composable
private fun ElfReportView(report: ElfReport, tab: Int, onTab: (Int) -> Unit) {
    val spacing = ForgixThemeTokens.spacing
    TabRow(selectedTabIndex = tab.coerceIn(0, 3)) {
        Tab(selected = tab == 0, onClick = { onTab(0) }, text = { Text("Info") })
        Tab(selected = tab == 1, onClick = { onTab(1) }, text = { Text("PH (${report.programHeaders.size})") })
        Tab(selected = tab == 2, onClick = { onTab(2) }, text = { Text("SH (${report.sectionHeaders.size})") })
        Tab(selected = tab == 3, onClick = { onTab(3) }, text = { Text("Syms (${report.symbols.size})") })
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.screenHorizontal, 12.dp, spacing.screenHorizontal, 24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        when (tab.coerceIn(0, 3)) {
            0 -> item {
                ForgixCard {
                    ForgixMetricRow("Class / Endian", "${report.elfClass} / ${report.endianness}", monospaceValue = true)
                    ForgixMetricRow("Architecture", report.machine)
                    ForgixMetricRow("Object Type", report.objectType)
                    ForgixMetricRow("OS/ABI", report.abi)
                    ForgixMetricRow("Entry Point", "0x${report.entryPoint.toString(16).uppercase()}", monospaceValue = true)
                    ForgixMetricRow("Program Headers", "${report.programHeaderCount} @ 0x${report.programHeaderOffset.toString(16)}", monospaceValue = true)
                    ForgixMetricRow("Section Headers", "${report.sectionHeaderCount} @ 0x${report.sectionHeaderOffset.toString(16)}", monospaceValue = true)
                    WarningsBlock(report.warnings)
                }
            }
            1 -> items(report.programHeaders, key = { it.index }) { ph ->
                ForgixCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("#${ph.index} ${ph.type}", style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily))
                        Text(ph.flags, style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.primary)
                    }
                    ForgixMetricRow("Offset / FileSz", "0x${ph.offset.toString(16)} / ${Formatters.formatBytes(ph.fileSize)}", monospaceValue = true)
                    ForgixMetricRow("VirtAddr / MemSz", "0x${ph.virtualAddress.toString(16)} / ${Formatters.formatBytes(ph.memorySize)}", monospaceValue = true)
                }
            }
            2 -> items(report.sectionHeaders, key = { it.index }) { sh ->
                ForgixCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(sh.name.ifBlank { "<sec #${sh.index}>" }, style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily))
                        Text("${sh.type} [${sh.flags}]", style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.primary)
                    }
                    ForgixMetricRow("Offset / Size", "0x${sh.offset.toString(16)} / ${Formatters.formatBytes(sh.size)}", monospaceValue = true)
                }
            }
            3 -> if (report.symbols.isEmpty()) {
                item {
                    Text("No .symtab or .dynsym symbols found in sampled binary.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                items(report.symbols) { sym ->
                    ForgixCard {
                        Text(sym.name, style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${sym.table} • ${sym.binding} ${sym.type} • 0x${sym.value.toString(16)} (${sym.size} B)",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MbnReportView(report: MbnReport, tab: Int, onTab: (Int) -> Unit) {
    val spacing = ForgixThemeTokens.spacing
    val elf = report.embeddedElfReport
    if (elf != null) {
        TabRow(selectedTabIndex = tab.coerceIn(0, 1)) {
            Tab(selected = tab == 0, onClick = { onTab(0) }, text = { Text("MBN Header") })
            Tab(selected = tab == 1, onClick = { onTab(1) }, text = { Text("Embedded ELF") })
        }
    }
    if (elf != null && tab == 1) {
        ElfReportView(elf, 0) {}
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 12.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item {
                ForgixCard {
                    Text(report.variant, style = MaterialTheme.typography.headlineSmall)
                    Spacer(modifier = Modifier.height(8.dp))
                    report.fields.forEach { f ->
                        ForgixMetricRow(f.key, f.value, monospaceValue = true)
                    }
                    WarningsBlock(report.warnings)
                }
            }
        }
    }
}

@Composable
private fun WarningsBlock(warnings: List<String>) {
    if (warnings.isEmpty()) return
    val sem = ForgixThemeTokens.semantic
    Spacer(modifier = Modifier.height(8.dp))
    warnings.forEach { warn ->
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 2.dp)) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = sem.warning, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(warn, style = MaterialTheme.typography.bodySmall, color = sem.warning)
        }
    }
}
