package com.xneon.forgix.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import com.xneon.forgix.core.engine.ArchiveEngine
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.ArchiveEntryInfo
import com.xneon.forgix.core.model.ArchiveFormat
import com.xneon.forgix.core.model.ArchiveMetadata
import com.xneon.forgix.core.model.ArchiveSecurityPolicy
import com.xneon.forgix.ui.ForgixActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class ArchiveOpenIntent { BROWSE, UNPACK }

@Composable
fun ArchiveForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic

    var activeUriString by remember(initialUri) { mutableStateOf(initialUri) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var pendingOpenIntent by remember { mutableStateOf(ArchiveOpenIntent.BROWSE) }
    var metadata by remember { mutableStateOf<ArchiveMetadata?>(null) }
    var stagedFile by remember { mutableStateOf<File?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var loadingMessage by remember { mutableStateOf("Inspecting archive entries…") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var previewTitle by remember { mutableStateOf<String?>(null) }
    var previewText by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }

    var pendingExtractAll by remember { mutableStateOf(false) }
    var showCreateZipDialog by remember { mutableStateOf(false) }
    var createSources by remember { mutableStateOf<List<Pair<String, Uri>>>(emptyList()) }
    var createSourceLabel by remember { mutableStateOf("") }
    var createWarnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var zipOutputName by remember { mutableStateOf("archive.zip") }
    var zipCompressionLevel by remember { mutableIntStateOf(6) }
    var createFormat by remember { mutableStateOf(ArchiveFormat.ZIP) }

    DisposableEffect(Unit) {
        onDispose { stagedFile?.delete() }
    }

    val openArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            activeUriString = uri.toString()
            loadNonce++
        }
    }

    val extractDestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val srcUriStr = activeUriString ?: return@rememberLauncherForActivityResult
        val meta = metadata ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDocUri = container.fileRepository.treeRootDocumentUri(treeUri)
        val selection = if (pendingExtractAll || selectedPaths.isEmpty()) null else selectedPaths
        val srcUri = Uri.parse(srcUriStr)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)

        container.taskManager.submit(
            name = "Extract ${meta.format.displayName}",
            inputLabel = meta.fileName,
            outputLocation = destLabel,
            totalBytes = meta.totalUncompressedBytes.takeIf { it > 0L }
        ) { ctx ->
            var temp: File? = null
            try {
                if (meta.format.requiresSeekableFile) {
                    temp = container.fileRepository.stageUriToTempFile(srcUri, container.systemInfo.tempWorkspaceDir(), "7z_")
                }
                val result = ArchiveEngine.extractArchive(
                    openStream = { container.fileRepository.openInputStream(srcUri) },
                    fileName = meta.fileName,
                    fileSizeBytes = meta.fileSizeBytes,
                    selectedPaths = selection,
                    seekableFileProvider = temp?.let { f -> { f } },
                    policy = ArchiveSecurityPolicy(),
                    onCreateDirectory = { relDir ->
                        container.fileRepository.ensureSubDirectory(treeUri, rootDocUri, relDir)
                    },
                    onWriteEntry = { relPath, stream, _, onChunk ->
                        container.fileRepository.writeStreamToRelativePath(
                            treeRootUri = treeUri,
                            baseDirDocUri = rootDocUri,
                            relativePath = relPath,
                            input = stream,
                            onProgress = onChunk
                        )
                    },
                    onProgress = { written, _ ->
                        ctx.reportProgress(written, meta.totalUncompressedBytes.takeIf { it > 0L })
                    }
                )
                val warnNote = if (result.warnings.isNotEmpty()) " (${result.warnings.size} warning(s))" else ""
                "Extracted ${result.extractedFiles} file(s), ${Formatters.formatBytes(result.totalBytesWritten)}$warnNote"
            } finally {
                temp?.delete()
            }
        }
        Toast.makeText(context, "Extraction queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val createZipFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val mapped = uris.map { uri ->
                container.fileRepository.persistDocumentPermission(uri)
                val (name, _) = container.fileRepository.queryBasicMeta(uri)
                name to uri
            }
            createSources = mapped
            createSourceLabel = "${mapped.size} file(s)"
            createWarnings = emptyList()
            zipOutputName = "archive.zip"
            showCreateZipDialog = true
        }
    }

    val createZipFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val folderLabel = container.fileRepository.describeTreeLabel(treeUri)
        isLoading = true
        loadingMessage = "Scanning folder \"$folderLabel\"…"
        errorMessage = null
        scope.launch {
            runCatching {
                container.fileRepository.collectFilesRecursively(treeUri)
            }.onSuccess { (entries, warnings) ->
                if (entries.isEmpty()) {
                    errorMessage = "Selected folder \"$folderLabel\" contains no readable files to archive."
                } else {
                    createSources = entries.map { it.relativePath to it.uri }
                    createSourceLabel = "$folderLabel (${entries.size} file(s))"
                    createWarnings = warnings
                    val safeBase = folderLabel.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "archive" }
                    zipOutputName = "$safeBase.zip"
                    showCreateZipDialog = true
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "Failed to scan folder."
            }
            isLoading = false
        }
    }

    val createZipDestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri == null || createSources.isEmpty()) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDocUri = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val chosenExt = when (createFormat) {
            ArchiveFormat.ZIP -> ".zip"
            ArchiveFormat.TAR -> ".tar"
            ArchiveFormat.TAR_GZ -> ".tar.gz"
            ArchiveFormat.TAR_XZ -> ".tar.xz"
            ArchiveFormat.TAR_BZ2 -> ".tar.bz2"
            ArchiveFormat.TAR_ZST -> ".tar.zst"
            else -> ".zip"
        }
        val chosenName = zipOutputName.trim().let {
            if (it.isBlank()) "archive$chosenExt"
            else if (it.lowercase().endsWith(chosenExt)) it else "${it.substringBeforeLast('.')}$chosenExt"
        }
        val targetFmt = createFormat
        val sourcesSnapshot = createSources.toList()
        val labelSnapshot = createSourceLabel
        val level = zipCompressionLevel
        createSources = emptyList()

        container.taskManager.submit(
            name = "Create ${targetFmt.displayName}",
            inputLabel = labelSnapshot.ifBlank { "${sourcesSnapshot.size} file(s)" },
            outputLocation = "$destLabel / $chosenName",
            totalBytes = null
        ) { ctx ->
            val (outUri, actualName) = container.fileRepository.createOutputFileNonColliding(
                treeRootUri = treeUri,
                parentDocUri = rootDocUri,
                desiredName = chosenName,
                mimeType = "application/octet-stream"
            )
            val sizesMap = sourcesSnapshot.associate { (relPath, uri) ->
                relPath to container.fileRepository.queryBasicMeta(uri).second
            }
            val sourcePairs = sourcesSnapshot.map { (relPath, uri) ->
                relPath to { container.fileRepository.openInputStream(uri) }
            }
            val totalExpected = sizesMap.values.filter { it > 0L }.sum()
            val result = try {
                container.fileRepository.openOutputStream(outUri).use { out ->
                    ArchiveEngine.createArchive(
                        outputName = actualName,
                        format = targetFmt,
                        outputStream = out,
                        compressionLevel = level,
                        sources = sourcePairs,
                        knownSizes = sizesMap,
                        tempDir = container.systemInfo.tempWorkspaceDir(),
                        onProgress = { processed, _ ->
                            ctx.reportProgress(processed, totalExpected.takeIf { it > 0L })
                        }
                    )
                }
            } catch (t: Throwable) {
                runCatching { container.fileRepository.deleteDocument(outUri) }
                throw t
            }
            "Created ${result.outputName} (${Formatters.formatBytes(result.outputSizeBytes)}) SHA-256: ${result.sha256.take(12)}…"
        }
        Toast.makeText(context, "Archive creation queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    LaunchedEffect(activeUriString, loadNonce) {
        val uriStr = activeUriString ?: return@LaunchedEffect
        val intent = pendingOpenIntent
        pendingOpenIntent = ArchiveOpenIntent.BROWSE
        val uri = Uri.parse(uriStr)
        isLoading = true
        loadingMessage = "Inspecting archive entries…"
        errorMessage = null
        metadata = null
        selectedPaths = emptySet()
        stagedFile?.delete()
        stagedFile = null
        runCatching {
            withContext(Dispatchers.IO) {
                val (name, size) = container.fileRepository.queryBasicMeta(uri)
                val header = container.fileRepository.openInputStream(uri).use { stream ->
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < buf.size) {
                        val r = stream.read(buf, total, buf.size - total)
                        if (r <= 0) break
                        total += r
                    }
                    buf.copyOf(total)
                }
                val detected = ArchiveEngine.detectFormat(name, header)
                val temp = if (detected == ArchiveFormat.SEVEN_Z) {
                    container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "7z_")
                } else {
                    null
                }
                val meta = ArchiveEngine.inspectStream(
                    openStream = { container.fileRepository.openInputStream(uri) },
                    fileName = name,
                    fileSizeBytes = size,
                    seekableFileProvider = temp?.let { f -> { f } }
                )
                meta to temp
            }
        }.onSuccess { (meta, temp) ->
            metadata = meta
            stagedFile = temp
            isLoading = false
            if (intent == ArchiveOpenIntent.UNPACK) {
                if (!meta.format.supportsExtraction) {
                    errorMessage = "Unsupported or non-extractable archive format (${meta.format.displayName})."
                } else {
                    pendingExtractAll = true
                    extractDestLauncher.launch(null)
                }
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to inspect archive."
            isLoading = false
        }
    }

    val filteredEntries = remember(metadata, searchQuery) {
        val all = metadata?.entries.orEmpty()
        if (searchQuery.isBlank()) all
        else {
            val q = searchQuery.trim().lowercase()
            all.filter { it.path.lowercase().contains(q) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "ArchiveForge",
            subtitle = metadata?.fileName ?: "Unpack archives & pack ZIPs safely",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 6.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item(key = "actions", contentType = "action_panel") {
                ForgixModuleActionPanel(
                    description = "Pick an archive to unpack directly, or pick a folder / multiple files to pack a ZIP preserving relative paths.",
                    primaryActions = listOf(
                        ForgixModuleAction(
                            label = "Unpack",
                            icon = Icons.Outlined.Unarchive,
                            primary = true,
                            onClick = {
                                pendingOpenIntent = ArchiveOpenIntent.UNPACK
                                openArchiveLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "Pack Folder",
                            icon = Icons.Outlined.CreateNewFolder,
                            onClick = { createZipFolderLauncher.launch(null) }
                        )
                    ),
                    secondaryActions = listOf(
                        ForgixModuleAction(
                            label = "Browse Archive",
                            icon = Icons.Outlined.Search,
                            onClick = {
                                pendingOpenIntent = ArchiveOpenIntent.BROWSE
                                openArchiveLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "Pack Files",
                            icon = Icons.Outlined.UploadFile,
                            onClick = { createZipFilesLauncher.launch(arrayOf("*/*")) }
                        )
                    ),
                    capabilityNote = "Unpacks ZIP/TAR/GZ/XZ/BZ2/BR/ZST/LZ4/7Z • Creates ZIP only (Zip-Slip & bomb protected)"
                )
            }

            if (isLoading) {
                item(key = "loading", contentType = "state") {
                    ForgixLoadingState(loadingMessage)
                }
            } else if (errorMessage != null) {
                item(key = "error", contentType = "state") {
                    ForgixErrorState("ArchiveForge error", errorMessage!!)
                }
            } else if (metadata != null) {
                val meta = metadata!!

                item(key = "meta_summary", contentType = "card") {
                    ForgixCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ForgixStatusPill(meta.format.displayName, sem.info, sem.infoContainer)
                            Text(
                                "${meta.entryCount} entry(ies)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixMetricRow("Archive Size", Formatters.formatBytes(meta.fileSizeBytes), monospaceValue = true)
                        if (meta.totalUncompressedBytes >= 0L) {
                            ForgixMetricRow("Declared Uncompressed", Formatters.formatBytes(meta.totalUncompressedBytes), monospaceValue = true)
                        }
                        if (meta.suspiciousEntryCount > 0 || meta.unsupportedEntryCount > 0) {
                            ForgixMetricRow("Suspicious / Skipped", "${meta.suspiciousEntryCount} / ${meta.unsupportedEntryCount}", monospaceValue = true)
                        }
                        meta.warnings.forEach { warn ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = sem.warning, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(warn, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                            }
                        }
                        if (meta.format.supportsExtraction) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        pendingExtractAll = true
                                        extractDestLauncher.launch(null)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Extract All")
                                }
                                if (selectedPaths.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = {
                                            pendingExtractAll = false
                                            extractDestLauncher.launch(null)
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Extract (${selectedPaths.size})")
                                    }
                                }
                            }
                        }
                    }
                }

                if (meta.entries.size > 1) {
                    item(key = "filter_field", contentType = "filter") {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Filter archive entries…") },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                item(key = "contents_hdr", contentType = "header") {
                    ForgixSectionHeader(
                        title = if (meta.truncatedListing) "Contents (${filteredEntries.size} shown, truncated)" else "Contents (${filteredEntries.size})"
                    )
                }

                items(filteredEntries, key = { it.path }, contentType = { "entry" }) { entry ->
                    ArchiveEntryCard(
                        entry = entry,
                        selected = entry.path in selectedPaths,
                        onToggleSelect = {
                            if (!entry.isSymlinkOrSpecial && !entry.isSuspicious) {
                                selectedPaths = if (entry.path in selectedPaths) {
                                    selectedPaths - entry.path
                                } else {
                                    selectedPaths + entry.path
                                }
                            }
                        },
                        onPreview = {
                            val srcUri = Uri.parse(activeUriString!!)
                            previewTitle = entry.name
                            previewLoading = true
                            previewText = null
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        ArchiveEngine.previewTextEntry(
                                            openStream = { container.fileRepository.openInputStream(srcUri) },
                                            fileName = meta.fileName,
                                            targetPath = entry.path,
                                            seekableFileProvider = stagedFile?.let { f -> { f } }
                                        )
                                    }
                                }.onSuccess { (text, truncated) ->
                                    previewText = if (truncated) "$text\n\n[Truncated at 16 KiB preview cap]" else text
                                }.onFailure { err ->
                                    previewText = "Preview failed: ${err.message}"
                                }
                                previewLoading = false
                            }
                        }
                    )
                }
            } else {
                item(key = "idle", contentType = "empty") {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Archive,
                        title = "Ready to unpack or pack archives",
                        message = "Tap Unpack to extract an archive, Pack Folder to zip a directory tree, Browse Archive to inspect/preview entries, or Pack Files for individual files."
                    )
                }
            }
        }
    }

    if (previewTitle != null) {
        AlertDialog(
            onDismissRequest = { previewTitle = null },
            title = { Text(previewTitle!!, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                if (previewLoading) {
                    ForgixLoadingState("Reading entry…")
                } else {
                    Text(
                        previewText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                        maxLines = 20
                    )
                }
            },
            confirmButton = {
                Button(onClick = { previewTitle = null }) { Text("Close") }
            },
            dismissButton = {
                val content = previewText
                if (!content.isNullOrEmpty()) {
                    TextButton(onClick = { ForgixActions.copyToClipboard(context, "Entry text", content) }) {
                        Text("Copy")
                    }
                }
            }
        )
    }

    if (showCreateZipDialog) {
        AlertDialog(
            onDismissRequest = { showCreateZipDialog = false },
            title = { Text("Create Archive (${createSources.size} file(s))") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (createSourceLabel.isNotBlank()) {
                        Text(
                            "Source: $createSourceLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = zipOutputName,
                        onValueChange = { zipOutputName = it },
                        label = { Text("Output archive name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Archive Format (Real Creation)", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            ArchiveFormat.ZIP,
                            ArchiveFormat.TAR,
                            ArchiveFormat.TAR_GZ,
                            ArchiveFormat.TAR_XZ,
                            ArchiveFormat.TAR_BZ2,
                            ArchiveFormat.TAR_ZST
                        ).forEach { fmt ->
                            FilterChip(
                                selected = createFormat == fmt,
                                onClick = { createFormat = fmt },
                                label = { Text(fmt.displayName) }
                            )
                        }
                    }
                    Text("Compression Level: $zipCompressionLevel (0=Store, 9=Max)", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = zipCompressionLevel.toFloat(),
                        onValueChange = { zipCompressionLevel = it.toInt() },
                        valueRange = 0f..9f,
                        steps = 8
                    )
                    createWarnings.forEach { warn ->
                        Text(warn, style = MaterialTheme.typography.labelSmall, color = ForgixThemeTokens.semantic.warning)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = zipOutputName.isNotBlank(),
                    onClick = {
                        showCreateZipDialog = false
                        createZipDestLauncher.launch(null)
                    }
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Choose Output Folder")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateZipDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ArchiveEntryCard(
    entry: ArchiveEntryInfo,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPreview: () -> Unit
) {
    val sem = ForgixThemeTokens.semantic
    ForgixCard(
        containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = selected,
                enabled = !entry.isSymlinkOrSpecial && !entry.isSuspicious,
                onCheckedChange = { onToggleSelect() }
            )
            Icon(
                imageVector = if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                contentDescription = null,
                tint = if (entry.isSuspicious) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.path,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val sizeInfo = buildString {
                    if (entry.isDirectory) {
                        append("Directory")
                    } else if (entry.uncompressedSize >= 0L) {
                        append(Formatters.formatBytes(entry.uncompressedSize))
                    } else {
                        append("Stream")
                    }
                    entry.compressionRatioPercent?.let { append(" • $it% saved") }
                    entry.compressionMethod?.let { append(" • $it") }
                    if (entry.isNestedArchiveCandidate) append(" • Nested archive")
                }
                Text(
                    text = sizeInfo,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                entry.warning?.let { warn ->
                    Text(warn, style = MaterialTheme.typography.labelSmall, color = sem.warning)
                }
            }
            if (!entry.isDirectory && !entry.isSymlinkOrSpecial && !entry.isSuspicious) {
                TextButton(onClick = onPreview) {
                    Text("Preview")
                }
            }
        }
    }
}
