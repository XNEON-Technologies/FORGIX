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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.xneon.forgix.core.engine.BootForgeEngine
import com.xneon.forgix.core.engine.FormatDetector
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.Sha256Hasher
import com.xneon.forgix.core.model.BootDirectoryPlan
import com.xneon.forgix.core.model.BootImagePlan
import com.xneon.forgix.core.model.FormatDetectionResult
import com.xneon.forgix.core.model.ModuleId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class BootFileIntent { INSPECT, UNPACK }

@Composable
fun BootForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenModule: (ModuleId, String?) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic

    // Single-image mode state (Inspect / Unpack / Replace-and-Repack)
    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var fileLoadNonce by remember { mutableIntStateOf(0) }
    var pendingFileIntent by remember { mutableStateOf(BootFileIntent.INSPECT) }
    var fileName by remember { mutableStateOf("boot.img") }
    var stagedFile by remember { mutableStateOf<File?>(null) }
    var plan by remember { mutableStateOf<BootImagePlan?>(null) }
    var wrongFormatHint by remember { mutableStateOf<FormatDetectionResult?>(null) }

    // Directory-repack mode state (Repack directly from unpacked folder)
    var repackDirTreeUri by remember { mutableStateOf<Uri?>(null) }
    var repackDirLabel by remember { mutableStateOf("") }
    var repackDirHeaderBytes by remember { mutableStateOf<ByteArray?>(null) }
    var repackDirFiles by remember { mutableStateOf<Map<String, Uri>>(emptyMap()) }
    var repackDirPlan by remember { mutableStateOf<BootDirectoryPlan?>(null) }
    var repackOutputName by remember { mutableStateOf("boot_repacked.img") }

    var isLoading by remember { mutableStateOf(false) }
    var loadingMessage by remember { mutableStateOf("Analyzing boot image layout…") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val replacements = remember { mutableStateMapOf<String, Pair<String, Uri>>() }
    var pendingReplaceId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            stagedFile?.delete()
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            repackDirTreeUri = null
            repackDirPlan = null
            repackDirHeaderBytes = null
            repackDirFiles = emptyMap()
            activeUri = uri.toString()
            fileLoadNonce++
        }
    }

    val replaceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = pendingReplaceId ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            val (name, _) = container.fileRepository.queryBasicMeta(uri)
            replacements[id] = name to uri
        }
    }

    val unpackDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcUriStr = activeUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val currentName = fileName

        container.taskManager.submit(
            name = "BootForge Unpack",
            inputLabel = currentName,
            outputLocation = destLabel,
            totalBytes = plan?.components?.sumOf { it.sizeBytes }
        ) { ctx ->
            val srcTemp = container.fileRepository.stageUriToTempFile(
                Uri.parse(srcUriStr),
                container.systemInfo.tempWorkspaceDir(),
                "boot_"
            )
            try {
                val folderName = currentName.substringBeforeLast('.') + "_unpacked"
                val outDirDoc = container.fileRepository.ensureSubDirectory(treeUri, rootDoc, folderName)
                val unpackRes = BootForgeEngine.unpack(
                    sourceFile = srcTemp,
                    displayName = currentName,
                    onWriteHeader = { hdrName, hdrBytes ->
                        val sha = Sha256Hasher.compute(hdrBytes.inputStream())
                        container.fileRepository.writeStreamToRelativePath(
                            treeRootUri = treeUri,
                            baseDirDocUri = outDirDoc,
                            relativePath = hdrName,
                            input = hdrBytes.inputStream(),
                            mimeType = "application/octet-stream"
                        )
                        sha
                    },
                    onWriteComponent = { compFileName, stream, _ ->
                        val tempComp = File.createTempFile("comp_", ".bin", container.systemInfo.tempWorkspaceDir())
                        try {
                            tempComp.outputStream().use { out -> stream.copyTo(out, 64 * 1024) }
                            val sha = tempComp.inputStream().use { Sha256Hasher.compute(it) }
                            tempComp.inputStream().use { inp ->
                                container.fileRepository.writeStreamToRelativePath(treeUri, outDirDoc, compFileName, inp)
                            }
                            sha
                        } finally {
                            tempComp.delete()
                        }
                    },
                    onProgress = { done, total -> ctx.reportProgress(done, total) }
                )
                container.fileRepository.writeStreamToRelativePath(
                    treeRootUri = treeUri,
                    baseDirDocUri = outDirDoc,
                    relativePath = BootForgeEngine.METADATA_FILE_NAME,
                    input = unpackRes.metadataJson.byteInputStream(Charsets.UTF_8),
                    mimeType = "text/plain"
                )
                "Unpacked ${unpackRes.extractedComponents.size} component(s) + ${BootForgeEngine.HEADER_FILE_NAME} to $folderName"
            } finally {
                srcTemp.delete()
            }
        }
        Toast.makeText(context, "Boot unpack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val repackFromImageDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcUriStr = activeUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val currentName = fileName
        val replSnapshot = replacements.toMap()

        container.taskManager.submit(
            name = "BootForge Repack",
            inputLabel = currentName,
            outputLocation = destLabel,
            totalBytes = null
        ) { ctx ->
            val srcTemp = container.fileRepository.stageUriToTempFile(
                Uri.parse(srcUriStr),
                container.systemInfo.tempWorkspaceDir(),
                "boot_"
            )
            val stagedReps = mutableMapOf<String, File>()
            try {
                for ((compId, pair) in replSnapshot) {
                    stagedReps[compId] = container.fileRepository.stageUriToTempFile(
                        pair.second,
                        container.systemInfo.tempWorkspaceDir(),
                        "rep_"
                    )
                }
                val outName = currentName.substringBeforeLast('.') + "_repacked.img"
                val (outUri, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, outName)
                val res = container.fileRepository.openOutputStream(outUri).use { out ->
                    BootForgeEngine.repack(
                        originalFile = srcTemp,
                        outputStream = out,
                        outputName = actualName,
                        replacements = stagedReps,
                        displayName = currentName,
                        onProgress = { written -> ctx.reportProgress(written, null) }
                    )
                }
                val warnNote = if (res.warnings.isNotEmpty()) " (${res.warnings.size} warning)" else ""
                "Repacked ${res.outputName} (${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…$warnNote"
            } finally {
                stagedReps.values.forEach { it.delete() }
                srcTemp.delete()
            }
        }
        Toast.makeText(context, "Boot repack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val repackSourceDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val dirLabel = container.fileRepository.describeTreeLabel(treeUri)
        activeUri = null
        plan = null
        stagedFile?.delete()
        stagedFile = null
        replacements.clear()
        repackDirTreeUri = treeUri
        repackDirLabel = dirLabel
        repackDirPlan = null
        repackDirHeaderBytes = null
        repackDirFiles = emptyMap()
        errorMessage = null
        isLoading = true
        loadingMessage = "Validating unpacked folder \"$dirLabel\"…"

        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
                    val children = container.fileRepository.listChildrenFromDocument(treeUri, rootDoc)
                        .filter { !it.isDirectory }
                    val byName = children.associateBy { it.name }
                    val sizesByName = children.associate { it.name to it.sizeBytes }
                    val urisByName = children.associate { it.name to Uri.parse(it.uriString) }

                    var hdrBytes: ByteArray? = null
                    var hdrLabel = ""
                    val headerEntry = byName[BootForgeEngine.HEADER_FILE_NAME]
                    if (headerEntry != null) {
                        hdrBytes = container.fileRepository.readFileBytesBounded(
                            Uri.parse(headerEntry.uriString),
                            16 * 1024 * 1024
                        )
                        hdrLabel = BootForgeEngine.HEADER_FILE_NAME
                    } else {
                        val imgCandidates = children.filter {
                            it.name.lowercase().endsWith(".img") && it.sizeBytes >= 48L
                        }
                        for (imgCandidate in imgCandidates) {
                            val tempImg = container.fileRepository.stageUriToTempFile(
                                Uri.parse(imgCandidate.uriString),
                                container.systemInfo.tempWorkspaceDir(),
                                "hdr_"
                            )
                            try {
                                val candPlan = BootForgeEngine.analyzeFile(tempImg, imgCandidate.name)
                                if (candPlan.valid) {
                                    hdrBytes = BootForgeEngine.extractAlignedHeaderBytes(tempImg, imgCandidate.name)
                                    hdrLabel = "${imgCandidate.name} (header)"
                                    break
                                }
                            } finally {
                                tempImg.delete()
                            }
                        }
                    }

                    val metaText = byName[BootForgeEngine.METADATA_FILE_NAME]?.let { metaEntry ->
                        container.fileRepository.readFileBytesBounded(
                            Uri.parse(metaEntry.uriString),
                            256 * 1024
                        ).toString(Charsets.UTF_8)
                    }

                    val hashes = mutableMapOf<String, String>()
                    for (entry in children) {
                        if (entry.sizeBytes in 1L..(128L * 1024L * 1024L) &&
                            entry.name != BootForgeEngine.METADATA_FILE_NAME &&
                            entry.name != BootForgeEngine.HEADER_FILE_NAME &&
                            !entry.name.lowercase().endsWith(".img")
                        ) {
                            runCatching {
                                hashes[entry.name] = container.fileRepository.computeSha256(Uri.parse(entry.uriString)) {}
                            }
                        }
                    }

                    val dirPlan = BootForgeEngine.inspectUnpackedDirectory(
                        headerBytes = hdrBytes,
                        headerSourceLabel = hdrLabel,
                        metadataText = metaText,
                        fileSizes = sizesByName,
                        fileSha256 = hashes,
                        fallbackDisplayName = dirLabel.removeSuffix("_unpacked").ifBlank { "boot" } + ".img"
                    )
                    Triple(dirPlan, hdrBytes, urisByName)
                }
            }.onSuccess { (dirPlan, hdrBytes, urisByName) ->
                repackDirPlan = dirPlan
                repackDirHeaderBytes = hdrBytes
                repackDirFiles = urisByName
                val base = dirPlan.originalFileName.substringBeforeLast('.').ifBlank { "boot" }
                repackOutputName = "${base}_repacked.img"
                if (!dirPlan.valid) {
                    errorMessage = dirPlan.warnings.joinToString("\n")
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "Failed to inspect unpacked folder."
            }
            isLoading = false
        }
    }

    val repackDirSaveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { outTreeUri ->
        val dirPlan = repackDirPlan ?: return@rememberLauncherForActivityResult
        val hdrBytes = repackDirHeaderBytes ?: return@rememberLauncherForActivityResult
        if (outTreeUri == null || !dirPlan.valid) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(outTreeUri)
        val outRootDoc = container.fileRepository.treeRootDocumentUri(outTreeUri)
        val destLabel = container.fileRepository.describeTreeLabel(outTreeUri)
        val desiredName = repackOutputName.trim().let {
            if (it.isBlank()) "boot_repacked.img"
            else if (it.lowercase().endsWith(".img")) it else "$it.img"
        }
        val uriSnapshot = repackDirFiles.toMap()
        val compSnapshot = dirPlan.components.filter { it.present }

        container.taskManager.submit(
            name = "BootForge Folder Repack",
            inputLabel = repackDirLabel,
            outputLocation = "$destLabel / $desiredName",
            totalBytes = compSnapshot.sumOf { it.sizeBytes } + hdrBytes.size
        ) { ctx ->
            val tempDir = container.systemInfo.tempWorkspaceDir()
            val stagedComponents = mutableMapOf<String, File>()
            try {
                for (comp in compSnapshot) {
                    val uri = uriSnapshot[comp.fileName] ?: continue
                    stagedComponents[comp.id] = container.fileRepository.stageUriToTempFile(uri, tempDir, "bcomp_")
                }
                val (outUri, actualName) = container.fileRepository.createOutputFileNonColliding(
                    outTreeUri,
                    outRootDoc,
                    desiredName
                )
                val res = container.fileRepository.openOutputStream(outUri).use { out ->
                    BootForgeEngine.repackFromDirectory(
                        headerBytes = hdrBytes,
                        componentFiles = stagedComponents,
                        outputStream = out,
                        outputName = actualName,
                        displayName = dirPlan.originalFileName,
                        onProgress = { written -> ctx.reportProgress(written, null) }
                    )
                }
                val warnNote = if (res.warnings.isNotEmpty()) " (${res.warnings.size} warning)" else ""
                "Repacked ${res.outputName} (${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…$warnNote"
            } finally {
                stagedComponents.values.forEach { it.delete() }
            }
        }
        Toast.makeText(context, "Folder repack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    LaunchedEffect(activeUri, fileLoadNonce) {
        val uriStr = activeUri ?: return@LaunchedEffect
        isLoading = true
        loadingMessage = "Validating boot image header…"
        errorMessage = null
        plan = null
        wrongFormatHint = null
        replacements.clear()
        stagedFile?.delete()
        stagedFile = null
        val intentForRun = pendingFileIntent
        pendingFileIntent = BootFileIntent.INSPECT

        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uriStr)
                val (name, sz) = container.fileRepository.queryBasicMeta(uri)
                val det = container.fileRepository.openInputStream(uri).use { inp ->
                    FormatDetector.detect(inp, name, sz.takeIf { it > 0L })
                }
                val temp = container.fileRepository.stageUriToTempFile(
                    uri,
                    container.systemInfo.tempWorkspaceDir(),
                    "boot_"
                )
                val p = try {
                    BootForgeEngine.analyzeFile(temp, name)
                } finally {
                    temp.delete()
                }
                Triple(name, p, det)
            }
        }.onSuccess { (name, p, det) ->
            fileName = name
            plan = p
            isLoading = false
            if (!p.valid) {
                wrongFormatHint = det
                val routeHint = det.suggestedModule?.takeIf { it != ModuleId.BOOTFORGE }?.let {
                    "\nDetected: ${det.displayName}. Recommended module: ${it.routeKey.replaceFirstChar { ch -> ch.uppercase() }}."
                }.orEmpty()
                errorMessage = (p.warnings.joinToString("\n").ifBlank { "Unsupported or invalid boot image." }) + routeHint
            } else if (intentForRun == BootFileIntent.UNPACK) {
                unpackDestLauncher.launch(null)
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to inspect boot image."
            isLoading = false
        }
    }

    val subtitle = when {
        repackDirTreeUri != null -> "Folder: $repackDirLabel"
        activeUri != null -> fileName
        else -> "Unpack & repack boot, vendor_boot, init_boot"
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "BootForge",
            subtitle = subtitle,
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 6.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item(key = "actions", contentType = "action_panel") {
                ForgixModuleActionPanel(
                    description = "Pick a boot image to unpack directly, or select an unpacked folder containing boot_header.bin (or original .img) to repack.",
                    primaryActions = listOf(
                        ForgixModuleAction(
                            label = "Unpack",
                            icon = Icons.Outlined.Unarchive,
                            primary = true,
                            onClick = {
                                pendingFileIntent = BootFileIntent.UNPACK
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "Repack",
                            icon = Icons.Outlined.FolderOpen,
                            onClick = { repackSourceDirLauncher.launch(null) }
                        )
                    ),
                    secondaryActions = listOf(
                        ForgixModuleAction(
                            label = "Inspect Image",
                            icon = Icons.Outlined.Search,
                            onClick = {
                                pendingFileIntent = BootFileIntent.INSPECT
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        )
                    ),
                    capabilityNote = "boot/init_boot/recovery (v0–v4) & vendor_boot (v3–v4) • Originals never overwritten"
                )
            }

            if (isLoading) {
                item(key = "loading", contentType = "state") {
                    ForgixLoadingState(loadingMessage)
                }
            } else if (errorMessage != null) {
                item(key = "error", contentType = "state") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ForgixErrorState("BootForge validation failed", errorMessage!!)
                        val hintMod = wrongFormatHint?.suggestedModule?.takeIf { it != ModuleId.BOOTFORGE }
                        if (hintMod != null && activeUri != null) {
                            Button(
                                onClick = { onOpenModule(hintMod, activeUri) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Open in ${hintMod.routeKey.replaceFirstChar { it.uppercase() }}")
                            }
                        }
                    }
                }
            } else if (repackDirPlan != null) {
                val dp = repackDirPlan!!
                item(key = "dir_summary", contentType = "card") {
                    ForgixCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ForgixStatusPill(
                                dp.variant,
                                if (dp.valid) sem.success else MaterialTheme.colorScheme.error,
                                if (dp.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                            )
                            Text(
                                dp.magic,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixMetricRow("Header Source", dp.headerSourceLabel, monospaceValue = true)
                        ForgixMetricRow("Header Version", "v${dp.headerVersion}", monospaceValue = true)
                        ForgixMetricRow("Page / Header Size", "${dp.pageSize} B / ${dp.headerSize} B", monospaceValue = true)
                        if (dp.boardName.isNotEmpty()) ForgixMetricRow("Board Name", dp.boardName, monospaceValue = true)
                        if (dp.cmdline.isNotEmpty()) ForgixMetricRow("Cmdline", dp.cmdline.take(200), monospaceValue = true)
                        dp.warnings.forEach { w ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = sem.warning, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(w, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                            }
                        }
                        if (dp.valid) {
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedTextField(
                                value = repackOutputName,
                                onValueChange = { repackOutputName = it },
                                label = { Text("Output image filename") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { repackDirSaveLauncher.launch(null) },
                                enabled = repackOutputName.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Choose Output Folder & Repack")
                            }
                        }
                    }
                }
                if (dp.components.isNotEmpty()) {
                    item(key = "dir_comp_hdr", contentType = "header") {
                        ForgixSectionHeader("Folder Components (${dp.components.size})")
                    }
                    items(dp.components, key = { "dir_${it.id}" }, contentType = { "component" }) { comp ->
                        val (pillLabel, fg, bg) = when {
                            !comp.present -> Triple("MISSING", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.errorContainer)
                            comp.modified -> Triple("MODIFIED", sem.info, sem.infoContainer)
                            else -> Triple("OK", sem.success, sem.successContainer)
                        }
                        ForgixCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        comp.fileName,
                                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily)
                                    )
                                    Text(
                                        if (comp.present) "${comp.description} • ${Formatters.formatBytes(comp.sizeBytes)}"
                                        else "${comp.description} • Required file missing",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                ForgixStatusPill(pillLabel, fg, bg)
                            }
                        }
                    }
                }
            } else if (plan != null) {
                val p = plan!!
                item(key = "img_summary", contentType = "card") {
                    ForgixCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ForgixStatusPill(
                                p.variant,
                                if (p.valid) sem.success else MaterialTheme.colorScheme.error,
                                if (p.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                            )
                            if (p.magic.isNotEmpty()) {
                                Text(
                                    p.magic,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixMetricRow("Header Version", "v${p.headerVersion}", monospaceValue = true)
                        ForgixMetricRow("Page Size", "${p.pageSize} B", monospaceValue = true)
                        ForgixMetricRow("Header Size", "${p.headerSize} B", monospaceValue = true)
                        if (p.boardName.isNotEmpty()) ForgixMetricRow("Board Name", p.boardName, monospaceValue = true)
                        if (p.cmdline.isNotEmpty()) ForgixMetricRow("Cmdline", p.cmdline.take(200), monospaceValue = true)
                        p.warnings.forEach { w ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = sem.warning, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(w, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                            }
                        }
                        if (p.valid) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { unpackDestLauncher.launch(null) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Unpack to Folder")
                                }
                                OutlinedButton(
                                    onClick = { repackFromImageDestLauncher.launch(null) },
                                    enabled = p.supportsRepack,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (replacements.isEmpty()) "Repack Copy" else "Repack (${replacements.size})")
                                }
                            }
                        }
                    }
                }
                if (p.components.isNotEmpty()) {
                    item(key = "comp_hdr", contentType = "header") {
                        ForgixSectionHeader("Components (${p.components.size})")
                    }
                    items(p.components, key = { it.id }, contentType = { "component" }) { comp ->
                        val rep = replacements[comp.id]
                        ForgixCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        comp.fileName,
                                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily)
                                    )
                                    Text(
                                        "${comp.description} • ${Formatters.formatBytes(comp.sizeBytes)} @ 0x${comp.offsetBytes.toString(16)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    rep?.let { (repName, _) ->
                                        Text(
                                            "Replacement: $repName",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = sem.info
                                        )
                                    }
                                }
                                OutlinedButton(onClick = {
                                    pendingReplaceId = comp.id
                                    replaceLauncher.launch(arrayOf("*/*"))
                                }) {
                                    Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Replace")
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "idle", contentType = "empty") {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Memory,
                        title = "Ready to unpack or repack",
                        message = "Use Unpack to pick a boot, init_boot, recovery, or vendor_boot image. Use Repack to pick an unpacked folder and rebuild a page-aligned image."
                    )
                }
            }
        }
    }
}
