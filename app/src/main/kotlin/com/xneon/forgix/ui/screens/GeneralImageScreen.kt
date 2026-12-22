package com.xneon.forgix.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.data.ForgixDiagnosticsLog
import com.xneon.forgix.core.data.RelativeTreeEntry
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
import com.xneon.forgix.core.engine.ExtImageEngine
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.GeneralImageEngine
import com.xneon.forgix.core.engine.ImageForgeEngine
import com.xneon.forgix.core.engine.Sha256Hasher
import com.xneon.forgix.core.model.ExtEntryType
import com.xneon.forgix.core.model.GeneralImageInspection
import com.xneon.forgix.core.model.GeneralImageKind
import com.xneon.forgix.core.model.ModuleId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class GeneralImgIntent { INSPECT, UNPACK }

@Composable
fun GeneralImageScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenModule: (ModuleId, String?) -> Unit,
    onOpenHexViewer: (String) -> Unit,
    onOpenFileManager: (String?) -> Unit,
    onOpenActivity: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic

    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var pendingIntent by remember { mutableStateOf(GeneralImgIntent.INSPECT) }
    var inspection by remember { mutableStateOf<GeneralImageInspection?>(null) }
    var pictureBitmap by remember { mutableStateOf<Bitmap?>(null) }

    // Directory repack state
    var repackDirTreeUri by remember { mutableStateOf<Uri?>(null) }
    var repackDirLabel by remember { mutableStateOf("") }
    var repackEntries by remember { mutableStateOf<List<RelativeTreeEntry>>(emptyList()) }
    var repackManifest by remember { mutableStateOf<ExtImageEngine.ParsedExtManifest?>(null) }
    var repackWarnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var repackOutputName by remember { mutableStateOf("partition_repacked.img") }
    var repackSparseOutput by remember { mutableStateOf(false) }

    var lastUnpackedTreeUri by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var loadingMessage by remember { mutableStateOf("Inspecting image header…") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val openImgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            repackDirTreeUri = null
            repackEntries = emptyList()
            repackManifest = null
            activeUri = uri.toString()
            loadNonce++
        }
    }

    val unpackDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcStr = activeUri ?: return@rememberLauncherForActivityResult
        val insp = inspection ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val wasSparse = insp.kind == GeneralImageKind.SPARSE_EXT_FILESYSTEM
        val fileName = insp.fileName

        container.taskManager.submit(
            name = "Unpack ${insp.formatTitle}",
            inputLabel = fileName,
            outputLocation = destLabel,
            totalBytes = insp.sparseReport?.estimatedRawSizeBytes ?: insp.fileSizeBytes
        ) { ctx ->
            val srcUri = Uri.parse(srcStr)
            val tempDir = container.systemInfo.tempWorkspaceDir()
            val srcTemp = container.fileRepository.stageUriToTempFile(srcUri, tempDir, "gen_src_")
            var rawTemp: File? = null
            try {
                val targetExtFile = if (wasSparse) {
                    val unsparsed = File.createTempFile("gen_raw_", ".img", tempDir)
                    rawTemp = unsparsed
                    srcTemp.inputStream().use { inp ->
                        unsparsed.outputStream().use { out ->
                            ImageForgeEngine.sparseToRaw(inp, out)
                        }
                    }
                    unsparsed
                } else {
                    srcTemp
                }

                val folderName = fileName.substringBeforeLast('.').ifBlank { "image" } + "_unpacked"
                val outDirDoc = container.fileRepository.ensureSubDirectory(treeUri, rootDoc, folderName)
                lastUnpackedTreeUri = treeUri.toString()

                val unpackRes = ExtImageEngine.unpackExt(
                    imageFile = targetExtFile,
                    wasSparse = wasSparse,
                    onCreateDirectory = { relDir ->
                        container.fileRepository.ensureSubDirectory(treeUri, outDirDoc, relDir)
                    },
                    onWriteFile = { relPath, stream, _ ->
                        val tmpChunk = File.createTempFile("extf_", ".bin", tempDir)
                        try {
                            tmpChunk.outputStream().use { out -> stream.copyTo(out, 64 * 1024) }
                            val sha = tmpChunk.inputStream().use { Sha256Hasher.compute(it) }
                            tmpChunk.inputStream().use { inp ->
                                container.fileRepository.writeStreamToRelativePath(treeUri, outDirDoc, relPath, inp)
                            }
                            sha
                        } finally {
                            tmpChunk.delete()
                        }
                    },
                    onProgress = { done, total -> ctx.reportProgress(done, total) }
                )
                container.fileRepository.writeStreamToRelativePath(
                    treeRootUri = treeUri,
                    baseDirDocUri = outDirDoc,
                    relativePath = ExtImageEngine.MANIFEST_FILE_NAME,
                    input = unpackRes.metadataJson.byteInputStream(Charsets.UTF_8),
                    mimeType = "application/json"
                )
                "Unpacked ${unpackRes.extractedFiles} file(s), ${unpackRes.createdDirectories} folder(s), ${unpackRes.symlinksRecorded} symlink(s) to $folderName"
            } finally {
                srcTemp.delete()
                rawTemp?.delete()
            }
        }
        Toast.makeText(context, "Filesystem unpack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val repackSourceDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val label = container.fileRepository.describeTreeLabel(treeUri)
        activeUri = null
        inspection = null
        pictureBitmap = null
        errorMessage = null
        isLoading = true
        loadingMessage = "Scanning directory \"$label\" for EXT4 repack…"
        repackDirTreeUri = treeUri
        repackDirLabel = label

        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (entries, warnings) = container.fileRepository.collectTreeEntriesRecursively(treeUri)
                    val manifestEntry = entries.firstOrNull { !it.isDirectory && it.relativePath == ExtImageEngine.MANIFEST_FILE_NAME }
                    val manifest = manifestEntry?.let { me ->
                        val text = container.fileRepository.readFileBytesBounded(me.uri, 4 * 1024 * 1024).toString(Charsets.UTF_8)
                        ExtImageEngine.parseMetadataManifest(text)
                    }
                    Triple(entries.filter { it.relativePath != ExtImageEngine.MANIFEST_FILE_NAME }, manifest, warnings)
                }
            }.onSuccess { (entries, manifest, warnings) ->
                repackEntries = entries
                repackManifest = manifest
                repackWarnings = warnings
                repackSparseOutput = manifest?.wasSparse ?: false
                val baseName = label.removeSuffix("_unpacked").ifBlank { "partition" }
                repackOutputName = "${baseName}_repacked.img"
                if (entries.isEmpty()) {
                    errorMessage = "Selected directory \"$label\" contains no files or subdirectories to pack."
                }
            }.onFailure { err ->
                ForgixDiagnosticsLog.warn("GeneralImage", "Folder scan failed", err)
                errorMessage = err.message ?: "Failed to scan folder."
            }
            isLoading = false
        }
    }

    val repackSaveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { outTreeUri ->
        if (outTreeUri == null || repackEntries.isEmpty()) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(outTreeUri)
        val outRootDoc = container.fileRepository.treeRootDocumentUri(outTreeUri)
        val destLabel = container.fileRepository.describeTreeLabel(outTreeUri)
        val desiredName = repackOutputName.trim().let {
            if (it.isBlank()) "partition_repacked.img"
            else if (it.lowercase().endsWith(".img")) it else "$it.img"
        }
        val entriesSnapshot = repackEntries.toList()
        val manifestSnapshot = repackManifest
        val sparseWrap = repackSparseOutput

        container.taskManager.submit(
            name = "Repack EXT4 IMG",
            inputLabel = repackDirLabel,
            outputLocation = "$destLabel / $desiredName",
            totalBytes = entriesSnapshot.sumOf { it.sizeBytes }.takeIf { it > 0L }
        ) { ctx ->
            val tempDir = container.systemInfo.tempWorkspaceDir()
            val finalTemp = File.createTempFile("ext_final_", ".img", tempDir)
            try {
                val packSources = buildList {
                    val existingPaths = entriesSnapshot.map { it.relativePath }.toSet()
                    // Preserve symlinks from manifest
                    manifestSnapshot?.entriesByPath?.values?.filter { it.type == ExtEntryType.SYMLINK }?.forEach { sym ->
                        if (sym.path !in existingPaths) {
                            add(
                                ExtImageEngine.ExtPackSource(
                                    relativePath = sym.path,
                                    type = ExtEntryType.SYMLINK,
                                    mode = sym.modeOctal.toIntOrNull(8) ?: 0b111_111_111,
                                    uid = sym.uid,
                                    gid = sym.gid,
                                    selinuxContext = sym.selinuxContext,
                                    symlinkTarget = sym.symlinkTarget
                                )
                            )
                        }
                    }
                    for (entry in entriesSnapshot) {
                        val m = manifestSnapshot?.entriesByPath?.get(entry.relativePath)
                        val defaultMode = if (entry.isDirectory) 0b111_101_101 else 0b110_100_100
                        add(
                            ExtImageEngine.ExtPackSource(
                                relativePath = entry.relativePath,
                                type = if (entry.isDirectory) ExtEntryType.DIRECTORY else ExtEntryType.REGULAR,
                                mode = m?.modeOctal?.toIntOrNull(8) ?: defaultMode,
                                uid = m?.uid ?: 0,
                                gid = m?.gid ?: 0,
                                selinuxContext = m?.selinuxContext,
                                sizeBytes = entry.sizeBytes,
                                openInput = if (entry.isDirectory) null else ({ container.fileRepository.openInputStream(entry.uri) })
                            )
                        )
                    }
                }

                val res = ExtImageEngine.repackExtFromEntries(
                    sources = packSources,
                    outputRawOrTempFile = finalTemp,
                    finalOutputFile = finalTemp,
                    volumeName = manifestSnapshot?.volumeName.orEmpty(),
                    sparseOutput = sparseWrap,
                    tempDir = tempDir,
                    onProgress = { done, total -> ctx.reportProgress(done, total) }
                )

                val (_, actualName) = container.fileRepository.createOutputFileNonColliding(outTreeUri, outRootDoc, desiredName)
                finalTemp.inputStream().use { inp ->
                    container.fileRepository.writeStreamToRelativePath(outTreeUri, outRootDoc, actualName, inp)
                }
                "Repacked $actualName (${Formatters.formatBytes(res.outputSizeBytes)}, verified=${res.verifiedOk}) SHA-256: ${res.sha256.take(12)}…"
            } finally {
                finalTemp.delete()
            }
        }
        Toast.makeText(context, "EXT4 repack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    LaunchedEffect(activeUri, loadNonce) {
        val uriStr = activeUri ?: return@LaunchedEffect
        val intent = pendingIntent
        pendingIntent = GeneralImgIntent.INSPECT
        isLoading = true
        loadingMessage = "Detecting image format & headers…"
        errorMessage = null
        inspection = null
        pictureBitmap = null

        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uriStr)
                val (name, _) = container.fileRepository.queryBasicMeta(uri)
                val temp = container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "gen_")
                val result = try {
                    GeneralImageEngine.inspectFile(temp, name)
                } finally {
                    temp.delete()
                }
                val bmp = if (result.kind == GeneralImageKind.PICTURE_MEDIA) {
                    decodeSampledPicture(container, uri, maxDim = 1024)
                } else {
                    null
                }
                result to bmp
            }
        }.onSuccess { (result, bmp) ->
            inspection = result
            pictureBitmap = bmp
            isLoading = false
            if (intent == GeneralImgIntent.UNPACK &&
                (result.kind == GeneralImageKind.EXT_FILESYSTEM || result.kind == GeneralImageKind.SPARSE_EXT_FILESYSTEM)
            ) {
                unpackDestLauncher.launch(null)
            }
        }.onFailure { err ->
            ForgixDiagnosticsLog.warn("GeneralImage", "Inspection failed", err)
            errorMessage = err.message ?: "Unable to inspect selected file."
            isLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "General Image Unpacker",
            subtitle = when {
                repackDirTreeUri != null -> "Folder: $repackDirLabel"
                inspection != null -> "${inspection!!.fileName} • ${inspection!!.formatTitle}"
                else -> "Auto-detect, unpack & repack EXT images safely"
            },
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 6.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item(key = "gen_actions", contentType = "action_panel") {
                ForgixModuleActionPanel(
                    description = "Import .img files to detect container/filesystem format, unpack EXT2/3/4 (preserving permissions & SELinux), or repack a folder.",
                    primaryActions = listOf(
                        ForgixModuleAction(
                            label = "Unpack IMG",
                            icon = Icons.Outlined.Unarchive,
                            primary = true,
                            onClick = {
                                pendingIntent = GeneralImgIntent.UNPACK
                                openImgLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "Repack Folder",
                            icon = Icons.Outlined.CreateNewFolder,
                            onClick = { repackSourceDirLauncher.launch(null) }
                        )
                    ),
                    secondaryActions = listOf(
                        ForgixModuleAction(
                            label = "Inspect File",
                            icon = Icons.Outlined.Search,
                            onClick = {
                                pendingIntent = GeneralImgIntent.INSPECT
                                openImgLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "File Manager",
                            icon = Icons.Outlined.FolderOpen,
                            onClick = { onOpenFileManager(lastUnpackedTreeUri) }
                        )
                    ),
                    capabilityNote = "Auto-routes boot.img → BootForge • Supports EXT2/3/4 & Sparse-EXT4 • Preview for PNG/JPEG/WebP/GIF/BMP"
                )
            }

            if (isLoading) {
                item(key = "loading", contentType = "state") {
                    ForgixLoadingState(loadingMessage)
                }
            } else if (errorMessage != null) {
                item(key = "error", contentType = "state") {
                    ForgixErrorState("General Image Unpacker", errorMessage!!)
                }
            } else if (repackDirTreeUri != null && repackEntries.isNotEmpty()) {
                item(key = "repack_card", contentType = "card") {
                    val fileCount = repackEntries.count { !it.isDirectory }
                    val dirCount = repackEntries.count { it.isDirectory }
                    ForgixCard {
                        ForgixStatusPill("EXT4 Repack Ready", sem.success, sem.successContainer)
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixMetricRow("Source Folder", repackDirLabel)
                        ForgixMetricRow("Files / Directories", "$fileCount / $dirCount", monospaceValue = true)
                        ForgixMetricRow(
                            "Metadata Manifest",
                            if (repackManifest != null) "${ExtImageEngine.MANIFEST_FILE_NAME} (${repackManifest!!.entriesByPath.size} entries)"
                            else "None (using default 0755/0644)",
                            monospaceValue = false
                        )
                        if (repackManifest?.volumeName?.isNotBlank() == true) {
                            ForgixMetricRow("Volume Label", repackManifest!!.volumeName, monospaceValue = true)
                        }
                        repackWarnings.forEach { w ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(w, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = repackOutputName,
                            onValueChange = { repackOutputName = it },
                            label = { Text("Output .img filename") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Wrap output as Android Sparse", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Recommended if the original partition image was sparse.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = repackSparseOutput, onCheckedChange = { repackSparseOutput = it })
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { repackSaveLauncher.launch(null) },
                            enabled = repackOutputName.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Choose Output Folder & Repack EXT4")
                        }
                    }
                }
            } else if (inspection != null) {
                val insp = inspection!!
                item(key = "insp_summary", contentType = "card") {
                    if (insp.kind == GeneralImageKind.BOOT_IMAGE) {
                        // CRITICAL BOOT.IMG GUARD CARD
                        ForgixCard(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                            borderColor = MaterialTheme.colorScheme.error
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "Boot Image Guard • Wrong Tool Blocked",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        GeneralImageEngine.BOOT_WARNING_MESSAGE,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            ForgixMetricRow("Detected Variant", insp.formatTitle, monospaceValue = true)
                            ForgixMetricRow("File Name", insp.fileName)
                            insp.readOnlyFsDetails.take(4).forEach { f ->
                                ForgixMetricRow(f.key, f.value, monospaceValue = true)
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { onOpenModule(ModuleId.BOOTFORGE, activeUri) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open in BootForge (Keep Selected File)")
                            }
                        }
                    } else if (insp.kind == GeneralImageKind.PICTURE_MEDIA) {
                        ForgixCard {
                            ForgixStatusPill("Picture Media", sem.success, sem.successContainer)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(insp.formatTitle, style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(8.dp))
                            pictureBitmap?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = insp.fileName,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .clip(MaterialTheme.shapes.small)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                            insp.readOnlyFsDetails.forEach { f ->
                                ForgixMetricRow(f.key, f.value, monospaceValue = true)
                            }
                            insp.notes.forEach { n ->
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else if (insp.kind == GeneralImageKind.EXT_FILESYSTEM || insp.kind == GeneralImageKind.SPARSE_EXT_FILESYSTEM) {
                        ForgixCard {
                            ForgixStatusPill(
                                if (insp.kind == GeneralImageKind.SPARSE_EXT_FILESYSTEM) "Sparse EXT Filesystem" else insp.formatTitle,
                                sem.success,
                                sem.successContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            ForgixMetricRow("File Name", insp.fileName)
                            ForgixMetricRow("File Size", Formatters.formatBytes(insp.fileSizeBytes), monospaceValue = true)
                            insp.extReport?.let { ext ->
                                if (ext.volumeName.isNotBlank()) ForgixMetricRow("Volume Name", ext.volumeName, monospaceValue = true)
                                ForgixMetricRow("Block Size", "${ext.blockSize} B", monospaceValue = true)
                                ForgixMetricRow("Files / Dirs / Symlinks", "${ext.regularFileCount} / ${ext.directoryCount} / ${ext.symlinkCount}", monospaceValue = true)
                            }
                            insp.readOnlyFsDetails.forEach { f ->
                                ForgixMetricRow(f.key, f.value, monospaceValue = true)
                            }
                            insp.notes.forEach { n ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { unpackDestLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Unpack Filesystem to Folder")
                            }
                        }
                    } else {
                        ForgixCard(
                            containerColor = sem.warningContainer.copy(alpha = 0.4f),
                            borderColor = sem.warning.copy(alpha = 0.6f)
                        ) {
                            ForgixStatusPill(insp.formatTitle, sem.warning, sem.warningContainer)
                            Spacer(modifier = Modifier.height(8.dp))
                            insp.warningBanner?.let { warn ->
                                Text(warn, style = MaterialTheme.typography.bodyMedium)
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            insp.readOnlyFsDetails.forEach { f ->
                                ForgixMetricRow(f.key, f.value, monospaceValue = true)
                            }
                            insp.notes.forEach { n ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                insp.recommendedModule?.let { targetMod ->
                                    Button(
                                        onClick = { onOpenModule(targetMod, activeUri) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Open ${targetMod.routeKey.replaceFirstChar { it.uppercase() }}")
                                    }
                                }
                                activeUri?.let { uri ->
                                    OutlinedButton(
                                        onClick = { onOpenHexViewer(uri) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Hex Viewer")
                                    }
                                }
                            }
                        }
                    }
                }

                val extEntries = insp.extReport?.entries.orEmpty()
                if (extEntries.isNotEmpty()) {
                    item(key = "ext_hdr", contentType = "header") {
                        ForgixSectionHeader(
                            if (insp.extReport?.truncatedListing == true) "Filesystem Entries (${extEntries.size} shown)"
                            else "Filesystem Entries (${extEntries.size})"
                        )
                    }
                    items(extEntries, key = { it.path }, contentType = { "ext_entry" }) { entry ->
                        ForgixCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (entry.type == ExtEntryType.DIRECTORY) Icons.Outlined.Folder else Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.path, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val meta = buildString {
                                        append(entry.modeOctal)
                                        append(" • ${entry.uid}:${entry.gid}")
                                        if (entry.type == ExtEntryType.REGULAR) append(" • ${Formatters.formatBytes(entry.sizeBytes)}")
                                        entry.symlinkTarget?.let { append(" -> $it") }
                                        entry.selinuxContext?.let { append(" • $it") }
                                    }
                                    Text(
                                        meta,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "idle", contentType = "empty") {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Storage,
                        title = "General Image Unpacker & Repacker",
                        message = "Supports EXT2/EXT3/EXT4 raw & sparse partition images (preserving POSIX permissions, UID/GID, symlinks & SELinux contexts), plus automatic BootForge routing for boot.img and visual previews for pictures."
                    )
                }
            }
        }
    }
}

private fun decodeSampledPicture(container: ForgixContainer, uri: Uri, maxDim: Int): Bitmap? {
    return runCatching {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        container.fileRepository.openInputStream(uri).use { inp ->
            BitmapFactory.decodeStream(inp, null, boundsOpts)
        }
        val w = boundsOpts.outWidth
        val h = boundsOpts.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while ((w / sample) > maxDim || (h / sample) > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        container.fileRepository.openInputStream(uri).use { inp ->
            BitmapFactory.decodeStream(inp, null, decodeOpts)
        }
    }.getOrNull()
}
