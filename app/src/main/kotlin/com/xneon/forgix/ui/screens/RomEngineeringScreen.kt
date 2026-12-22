package com.xneon.forgix.ui.screens

import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import com.xneon.forgix.core.engine.ArchiveEngine
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.RomEngineeringEngine
import com.xneon.forgix.core.engine.RomPortingEngine
import com.xneon.forgix.core.engine.VendorConfigEngine
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.PortingAnalysisReport
import com.xneon.forgix.core.model.PortingFindingStatus
import com.xneon.forgix.core.model.RomDeviceProfile
import com.xneon.forgix.core.model.RomInspectionReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun RomEngineeringScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenModule: (ModuleId, String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic

    var selectedTab by remember { mutableIntStateOf(0) }

    // ROM Modification tab state
    var romUri by remember(initialUri) { mutableStateOf(initialUri) }
    var romName by remember { mutableStateOf("ROM.zip") }
    var romReport by remember { mutableStateOf<RomInspectionReport?>(null) }
    var isLoadingRom by remember { mutableStateOf(false) }
    var romError by remember { mutableStateOf<String?>(null) }

    var propKeyInput by remember { mutableStateOf("") }
    var propValInput by remember { mutableStateOf("") }
    val propOverrides = remember { mutableStateMapOf<String, String>() }
    val zipReplacements = remember { mutableStateMapOf<String, Pair<String, Uri>>() }
    var pendingTargetPath by remember { mutableStateOf("system/build.prop") }
    var zipTargetPathInput by remember { mutableStateOf("") }

    // Porting Analyzer tab state
    var sourceProfile by remember { mutableStateOf<RomDeviceProfile?>(null) }
    var targetProfile by remember { mutableStateOf<RomDeviceProfile?>(null) }
    var portingReport by remember { mutableStateOf<PortingAnalysisReport?>(null) }
    var isAnalyzingPort by remember { mutableStateOf(false) }
    var pickingTargetSide by remember { mutableStateOf(false) } // false = source, true = target

    LaunchedEffect(sourceProfile, targetProfile) {
        val s = sourceProfile
        val t = targetProfile
        portingReport = if (s != null && t != null) RomPortingEngine.compareProfiles(s, t) else null
    }

    val romZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            zipReplacements.clear()
            propOverrides.clear()
            romUri = uri.toString()
        }
    }

    val addOrReplaceEntryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val relPath = pendingTargetPath.trim().trimStart('/')
        if (uri != null && relPath.isNotEmpty()) {
            container.fileRepository.persistDocumentPermission(uri)
            val (n, _) = container.fileRepository.queryBasicMeta(uri)
            zipReplacements[relPath] = n to uri
        }
    }

    val rebuildDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcStr = romUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val repSnap = zipReplacements.toMap()
        val propSnap = propOverrides.toMap()
        val srcName = romName
        val outFileName = srcName.substringBeforeLast('.').ifBlank { "rom" } + "_modified.zip"

        container.taskManager.submit(
            name = "Rebuild ROM ZIP",
            inputLabel = srcName,
            outputLocation = "$destLabel / $outFileName",
            totalBytes = romReport?.totalSizeBytes
        ) { ctx ->
            val tempDir = container.systemInfo.tempWorkspaceDir()
            val srcTemp = container.fileRepository.stageUriToTempFile(Uri.parse(srcStr), tempDir, "rom_src_")
            val stagedFiles = mutableMapOf<String, File>()
            val outTemp = File.createTempFile("rom_out_", ".zip", tempDir)
            try {
                for ((rel, pair) in repSnap) {
                    stagedFiles[rel] = container.fileRepository.stageUriToTempFile(pair.second, tempDir, "rom_rep_")
                }
                if (propSnap.isNotEmpty()) {
                    // Find build.prop inside source zip if present and patch it cleanly
                    var origProp = ""
                    val propEntryName = romReport?.profile?.buildProperties?.let { "system/build.prop" } ?: "system/build.prop"
                    runCatching {
                        origProp = ArchiveEngine.previewTextEntry(
                            openStream = { srcTemp.inputStream() },
                            fileName = srcName,
                            targetPath = propEntryName
                        ).first
                    }
                    val patched = RomEngineeringEngine.modifyBuildProp(origProp, propSnap)
                    val pf = File.createTempFile("patched_prop_", ".prop", tempDir)
                    pf.writeText(patched, Charsets.UTF_8)
                    stagedFiles[propEntryName] = pf
                }
                val res = RomEngineeringEngine.rebuildModifiedRomZip(
                    originalZipFile = srcTemp,
                    outputZipFile = outTemp,
                    replacements = stagedFiles,
                    onProgress = { n -> ctx.reportProgress(n.toLong(), null) }
                )
                if (!res.verifiedOk) {
                    throw IllegalStateException("Rebuilt ROM ZIP verification failed: ${res.warnings.joinToString(" ")}")
                }
                val (_, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, outFileName)
                outTemp.inputStream().use { inp ->
                    container.fileRepository.writeStreamToRelativePath(treeUri, rootDoc, actualName, inp)
                }
                "Verified $actualName (${res.entriesWritten} entries, ${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…"
            } finally {
                outTemp.delete()
                stagedFiles.values.forEach { it.delete() }
                srcTemp.delete()
            }
        }
        Toast.makeText(context, "ROM rebuild queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val profileFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistDocumentPermission(uri)
        val isTarget = pickingTargetSide
        isAnalyzingPort = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (name, size) = container.fileRepository.queryBasicMeta(uri)
                    if (name.lowercase(Locale.US).endsWith(".zip")) {
                        RomEngineeringEngine.inspectRomZip(
                            openStream = { container.fileRepository.openInputStream(uri) },
                            fileName = name,
                            fileSizeBytes = size
                        ).profile
                    } else {
                        val tmp = container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "prof_")
                        try {
                            VendorConfigEngine.buildProfileFromSingleFile(tmp, name)
                        } finally {
                            tmp.delete()
                        }
                    }
                }
            }.onSuccess { prof ->
                if (isTarget) targetProfile = prof else sourceProfile = prof
            }.onFailure { err ->
                Toast.makeText(context, "Profile read failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
            isAnalyzingPort = false
        }
    }

    val profileFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val isTarget = pickingTargetSide
        val label = container.fileRepository.describeTreeLabel(treeUri)
        isAnalyzingPort = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val root = container.fileRepository.treeRootDocumentUri(treeUri)
                    val (tree, _) = container.fileRepository.collectTreeEntriesRecursively(treeUri, root)
                    val textMap = linkedMapOf<String, String>()
                    val relPaths = tree.map { it.relativePath }
                    for (e in tree) {
                        if (e.isDirectory || textMap.size >= 80) continue
                        val lp = e.relativePath.lowercase(Locale.US)
                        val base = lp.substringAfterLast('/')
                        if ((base.endsWith(".prop") || base.startsWith("fstab") || base.endsWith(".rc") ||
                                base.endsWith(".mk") || base.contains("contexts") ||
                                (base.endsWith(".xml") && ("vintf" in lp || "manifest" in base || "matrix" in base))) &&
                            e.sizeBytes in 1L..512_000L
                        ) {
                            runCatching {
                                textMap[e.relativePath] = container.fileRepository.readFileBytesBounded(e.uri, 256 * 1024).toString(Charsets.UTF_8)
                            }
                        }
                    }
                    val partNames = relPaths.map { it.substringBefore('/').substringBeforeLast('.') }
                        .filter { it in setOf("system", "system_ext", "product", "vendor", "odm", "boot", "vendor_boot", "dtbo", "super") }
                    VendorConfigEngine.buildProfileFromArtifacts(
                        label = label,
                        sourceKind = "Extracted Directory / Vendor Tree",
                        relativePaths = relPaths,
                        textFiles = textMap,
                        detectedPartitions = partNames
                    )
                }
            }.onSuccess { prof ->
                if (isTarget) targetProfile = prof else sourceProfile = prof
            }.onFailure { err ->
                Toast.makeText(context, "Folder inspect failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
            isAnalyzingPort = false
        }
    }

    val exportPortingLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { destUri ->
        val rep = portingReport ?: return@rememberLauncherForActivityResult
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    container.fileRepository.openOutputStream(destUri).use { out ->
                        out.write(RomPortingEngine.formatMarkdownReport(rep).toByteArray(Charsets.UTF_8))
                    }
                }
            }.onSuccess { Toast.makeText(context, "Porting report exported.", Toast.LENGTH_SHORT).show() }
        }
    }

    LaunchedEffect(romUri) {
        val uriStr = romUri ?: return@LaunchedEffect
        isLoadingRom = true
        romError = null
        romReport = null
        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uriStr)
                val (name, sz) = container.fileRepository.queryBasicMeta(uri)
                RomEngineeringEngine.inspectRomZip(
                    openStream = { container.fileRepository.openInputStream(uri) },
                    fileName = name,
                    fileSizeBytes = sz
                )
            }
        }.onSuccess { rep ->
            romName = rep.fileName
            romReport = rep
        }.onFailure { err ->
            romError = err.message ?: "Failed to analyze ROM package."
        }
        isLoadingRom = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "ROM Engineering & Porting",
            subtitle = if (selectedTab == 0) "Inspect, Modify & Rebuild ROMs" else "Source vs Target Compatibility Analyzer",
            onBack = onBack
        )

        TabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("ROM Modifier") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Porting Analyzer") })
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 10.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            if (selectedTab == 0) {
                item(key = "rom_actions", contentType = "action_panel") {
                    ForgixModuleActionPanel(
                        description = "Inspect ROM ZIP installer structure, edit build.prop / files non-destructively, and rebuild verified ZIP packages.",
                        primaryActions = listOf(
                            ForgixModuleAction(
                                label = "Open ROM ZIP",
                                icon = Icons.Outlined.Search,
                                primary = true,
                                onClick = { romZipPicker.launch(arrayOf("*/*")) }
                            ),
                            ForgixModuleAction(
                                label = "Porting Tool",
                                icon = Icons.Outlined.CompareArrows,
                                onClick = { selectedTab = 1 }
                            )
                        ),
                        capabilityNote = "Never overwrites source ZIP • A/B payload.bin & EROFS editing limitations reported explicitly"
                    )
                }

                if (isLoadingRom) {
                    item(key = "rom_load") { ForgixLoadingState("Inspecting ROM layout & vendor metadata…") }
                } else if (romError != null) {
                    item(key = "rom_err") { ForgixErrorState("ROM inspection failed", romError!!) }
                } else if (romReport != null) {
                    val rep = romReport!!
                    item(key = "rom_summary") {
                        ForgixCard {
                            ForgixStatusPill(rep.installerType, sem.info, sem.infoContainer)
                            Spacer(modifier = Modifier.height(8.dp))
                            ForgixMetricRow("Package Size", Formatters.formatBytes(rep.totalSizeBytes), monospaceValue = true)
                            ForgixMetricRow("Partitions", rep.partitionsDetected.joinToString(", ").ifBlank { "None detected" })
                            rep.bootImageVariant?.let { ForgixMetricRow("Boot Image", it, monospaceValue = true) }
                            rep.profile.androidVersion?.let { ForgixMetricRow("Android Version", "$it (API ${rep.profile.sdkLevel ?: "?"})", monospaceValue = true) }
                            rep.profile.deviceCodename?.let { ForgixMetricRow("Device / SoC", "$it / ${rep.profile.socPlatform ?: "?"}", monospaceValue = true) }
                            rep.profile.abiList.takeIf { it.isNotEmpty() }?.let {
                                ForgixMetricRow("ABIs", it.joinToString(", "), monospaceValue = true)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(rep.editableWorkflowNote, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                            if (rep.hasPayloadBin) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { onOpenModule(ModuleId.PAYLOADFORGE, romUri) },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Extract payload.bin Partitions in PayloadForge") }
                            }
                        }
                    }

                    if (rep.supportsDirectZipRebuild) {
                        item(key = "rom_mod") {
                            ForgixCard {
                                ForgixSectionHeader("Non-Destructive ROM Modifications")
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = propKeyInput,
                                        onValueChange = { propKeyInput = it },
                                        label = { Text("build.prop key") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = propValInput,
                                        onValueChange = { propValInput = it },
                                        label = { Text("value") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = {
                                        if (propKeyInput.isNotBlank()) {
                                            propOverrides[propKeyInput.trim()] = propValInput.trim()
                                            propKeyInput = ""
                                            propValInput = ""
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Queue build.prop Override (${propOverrides.size})") }

                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = zipTargetPathInput,
                                    onValueChange = { zipTargetPathInput = it },
                                    label = { Text("ZIP path to add/replace (e.g. boot.img)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = {
                                        pendingTargetPath = zipTargetPathInput.ifBlank { "boot.img" }
                                        addOrReplaceEntryPicker.launch(arrayOf("*/*"))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pick File for Entry (${zipReplacements.size} queued)")
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                Button(
                                    onClick = { rebuildDestLauncher.launch(null) },
                                    enabled = propOverrides.isNotEmpty() || zipReplacements.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Rebuild Verified ROM ZIP")
                                }
                            }
                        }
                    }
                } else {
                    item(key = "rom_idle") {
                        ForgixEmptyState(
                            icon = Icons.Outlined.FolderOpen,
                            title = "No ROM package loaded",
                            message = "Select a custom ROM ZIP or OTA package to inspect installer layout, properties, and supported modification workflows."
                        )
                    }
                }
            } else {
                item(key = "port_pickers") {
                    ForgixCard {
                        ForgixSectionHeader("Load Profiles to Compare")
                        Spacer(modifier = Modifier.height(6.dp))
                        ForgixMetricRow("Source ROM / Device", sourceProfile?.label ?: "(Not loaded)")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { pickingTargetSide = false; profileFilePicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Source File/ZIP") }
                            OutlinedButton(
                                onClick = { pickingTargetSide = false; profileFolderPicker.launch(null) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Source Folder") }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        ForgixMetricRow("Target Device / ROM", targetProfile?.label ?: "(Not loaded)")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { pickingTargetSide = true; profileFilePicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Target File/ZIP") }
                            OutlinedButton(
                                onClick = { pickingTargetSide = true; profileFolderPicker.launch(null) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Target Folder") }
                        }
                    }
                }

                if (isAnalyzingPort) {
                    item(key = "port_load") { ForgixLoadingState("Extracting build.prop, fstab, VINTF, SELinux & hardware configs…") }
                } else if (portingReport != null) {
                    val pr = portingReport!!
                    item(key = "port_summary") {
                        ForgixCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ForgixStatusPill(
                                    "Risk: ${pr.overallRisk}",
                                    if (pr.conflictCount == 0 && pr.missingCount == 0) sem.success else sem.warning,
                                    if (pr.conflictCount == 0 && pr.missingCount == 0) sem.successContainer else sem.warningContainer
                                )
                                OutlinedButton(onClick = { exportPortingLauncher.launch("porting_report.md") }) {
                                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Export")
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            ForgixMetricRow("Summary", "${pr.compatibleCount} Compat • ${pr.conflictCount} Conflict • ${pr.missingCount} Missing • ${pr.manualCount} Manual", monospaceValue = true)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = sem.warning, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(pr.disclaimer, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                            }
                        }
                    }
                    items(pr.findings, key = { it.category }) { f ->
                        val (fg, bg) = when (f.status) {
                            PortingFindingStatus.COMPATIBLE -> sem.success to sem.successContainer
                            PortingFindingStatus.POTENTIAL_CONFLICT, PortingFindingStatus.UNSUPPORTED_COMPONENT -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
                            PortingFindingStatus.MISSING_DEPENDENCY -> sem.warning to sem.warningContainer
                            PortingFindingStatus.MANUAL_INVESTIGATION -> sem.info to sem.infoContainer
                        }
                        ForgixCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(f.category, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                ForgixStatusPill(f.status.label, fg, bg)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            ForgixMetricRow("Source", f.sourceValue, monospaceValue = true)
                            ForgixMetricRow("Target", f.targetValue, monospaceValue = true)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(f.summary, style = MaterialTheme.typography.bodySmall)
                            Text("Next: ${f.actionRequired}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else {
                    item(key = "port_idle") {
                        ForgixEmptyState(
                            icon = Icons.Outlined.CompareArrows,
                            title = "Select Source and Target",
                            message = "Load a Source ROM ZIP / directory / build.prop and a Target Device ROM / folder / boot / super / DTB to analyze compatibility honestly."
                        )
                    }
                }
            }
        }
    }
}
