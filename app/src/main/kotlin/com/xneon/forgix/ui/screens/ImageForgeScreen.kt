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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.xneon.forgix.core.engine.DatBrEngine
import com.xneon.forgix.core.engine.FormatDetector
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.ImageForgeEngine
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.FormatDetectionResult
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.SparseImageReport
import com.xneon.forgix.core.model.TransferListReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class ImgFileIntent { INSPECT, SPARSE_TO_RAW, RAW_TO_SPARSE }
private enum class DatPickIntent { NONE, DECOMPRESS, RECONSTRUCT }

@Composable
fun ImageForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenGeneralImage: (String?) -> Unit = {},
    onOpenModule: (ModuleId, String?) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic
    var tab by remember { mutableIntStateOf(0) }

    // Sparse / Raw state
    var imgUri by remember(initialUri) { mutableStateOf(initialUri) }
    var imgLoadNonce by remember { mutableIntStateOf(0) }
    var pendingImgIntent by remember { mutableStateOf(ImgFileIntent.INSPECT) }
    var imgName by remember { mutableStateOf("image.img") }
    var imgSize by remember { mutableStateOf(0L) }
    var sparseReport by remember { mutableStateOf<SparseImageReport?>(null) }
    var detectedHint by remember { mutableStateOf<FormatDetectionResult?>(null) }
    var imgLoading by remember { mutableStateOf(false) }
    var imgError by remember { mutableStateOf<String?>(null) }
    var pendingConvertDirection by remember { mutableStateOf("toRaw") }

    // DAT.BR state
    var datUri by remember { mutableStateOf<Uri?>(null) }
    var datName by remember { mutableStateOf("") }
    var transferUri by remember { mutableStateOf<Uri?>(null) }
    var transferName by remember { mutableStateOf("") }
    var transferReport by remember { mutableStateOf<TransferListReport?>(null) }
    var transferText by remember { mutableStateOf<String?>(null) }
    var transferError by remember { mutableStateOf<String?>(null) }
    var pendingDatAction by remember { mutableStateOf("reconstruct") }
    var datPickIntent by remember { mutableStateOf(DatPickIntent.NONE) }
    var transferPickIntent by remember { mutableStateOf(DatPickIntent.NONE) }

    val openImgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            imgUri = uri.toString()
            imgLoadNonce++
        }
    }

    val convertDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcStr = imgUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val srcName = imgName
        val srcUri = Uri.parse(srcStr)

        if (pendingConvertDirection == "toRaw") {
            container.taskManager.submit(
                name = "Sparse → Raw",
                inputLabel = srcName,
                outputLocation = destLabel,
                totalBytes = sparseReport?.estimatedRawSizeBytes?.takeIf { it > 0L }
            ) { ctx ->
                val outName = srcName.substringBeforeLast('.') + "_raw.img"
                val (outUri, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, outName)
                val res = container.fileRepository.openInputStream(srcUri).use { inp ->
                    container.fileRepository.openOutputStream(outUri).use { out ->
                        ImageForgeEngine.sparseToRaw(inp, out) { done, total ->
                            ctx.reportProgress(done, total.takeIf { it > 0L })
                        }
                    }
                }
                "Wrote $actualName (${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…"
            }
        } else {
            container.taskManager.submit(
                name = "Raw → Sparse",
                inputLabel = srcName,
                outputLocation = destLabel,
                totalBytes = imgSize.takeIf { it > 0L }
            ) { ctx ->
                val tempRaw = container.fileRepository.stageUriToTempFile(srcUri, container.systemInfo.tempWorkspaceDir(), "raw_")
                try {
                    val outName = srcName.substringBeforeLast('.') + "_sparse.img"
                    val (outUri, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, outName)
                    val res = container.fileRepository.openOutputStream(outUri).use { out ->
                        ImageForgeEngine.rawToSparse(tempRaw, out, container.systemInfo.tempWorkspaceDir()) { done, total ->
                            ctx.reportProgress(done, total.takeIf { it > 0L })
                        }
                    }
                    "Wrote $actualName (${Formatters.formatBytes(res.outputSizeBytes)}, ${res.chunksProcessed} chunks) SHA-256: ${res.sha256.take(12)}…"
                } finally {
                    tempRaw.delete()
                }
            }
        }
        Toast.makeText(context, "Conversion queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val datDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcDat = datUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val dName = datName
        val isBr = dName.lowercase().endsWith(".br")

        if (pendingDatAction == "decompressOnly") {
            container.taskManager.submit(
                name = "Brotli Decompress (.dat.br → .dat)",
                inputLabel = dName,
                outputLocation = destLabel,
                totalBytes = null
            ) { ctx ->
                val outName = dName.removeSuffix(".br").removeSuffix(".BR").let { if (it == dName) "$dName.out" else it }
                val tempOut = File.createTempFile("dat_", ".dat", container.systemInfo.tempWorkspaceDir())
                try {
                    val written = container.fileRepository.openInputStream(srcDat).use { inp ->
                        DatBrEngine.decompressBrotli(inp, tempOut) { b -> ctx.reportProgress(b, null) }
                    }
                    val (_, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, outName)
                    tempOut.inputStream().use { inp ->
                        container.fileRepository.writeStreamToRelativePath(treeUri, rootDoc, actualName, inp)
                    }
                    "Decompressed $actualName (${Formatters.formatBytes(written)} — NOT yet a reconstructed IMG)"
                } finally {
                    tempOut.delete()
                }
            }
        } else {
            val tText = transferText ?: return@rememberLauncherForActivityResult
            val totalExp = (transferReport?.totalBlocks ?: 0L) * DatBrEngine.BLOCK_SIZE
            container.taskManager.submit(
                name = "DAT.BR → Reconstructed IMG",
                inputLabel = "$dName + $transferName",
                outputLocation = destLabel,
                totalBytes = totalExp.takeIf { it > 0L }
            ) { ctx ->
                val basePart = dName.substringBefore(".new.dat").ifBlank { dName.substringBeforeLast('.') }
                val tempImg = File.createTempFile("recon_", ".img", container.systemInfo.tempWorkspaceDir())
                try {
                    val res = container.fileRepository.openInputStream(srcDat).use { inp ->
                        DatBrEngine.reconstructImage(tText, inp, isBr, tempImg) { done, total ->
                            ctx.reportProgress(done, total.takeIf { it > 0L })
                        }
                    }
                    val (_, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, "${basePart}_reconstructed.img")
                    tempImg.inputStream().use { inp ->
                        container.fileRepository.writeStreamToRelativePath(treeUri, rootDoc, actualName, inp)
                    }
                    "Reconstructed $actualName (${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…"
                } finally {
                    tempImg.delete()
                }
            }
        }
        Toast.makeText(context, "DAT.BR job queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val pickTransferLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            transferUri = uri
            transferName = container.fileRepository.queryBasicMeta(uri).first
        } else {
            transferPickIntent = DatPickIntent.NONE
        }
    }

    val pickDatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val intent = datPickIntent
        datPickIntent = DatPickIntent.NONE
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            val metaName = container.fileRepository.queryBasicMeta(uri).first
            datUri = uri
            datName = metaName
            when (intent) {
                DatPickIntent.DECOMPRESS -> {
                    if (!metaName.lowercase().endsWith(".br")) {
                        transferError = "\"$metaName\" does not have a .br extension. Select a Brotli-compressed *.new.dat.br file to decompress."
                    } else {
                        transferError = null
                        pendingDatAction = "decompressOnly"
                        datDestLauncher.launch(null)
                    }
                }
                DatPickIntent.RECONSTRUCT -> {
                    if (transferReport?.valid == true && transferReport?.unsupportedCommands?.isEmpty() == true) {
                        pendingDatAction = "reconstruct"
                        datDestLauncher.launch(null)
                    } else {
                        transferPickIntent = DatPickIntent.RECONSTRUCT
                        Toast.makeText(context, "Now select matching *.transfer.list", Toast.LENGTH_SHORT).show()
                        pickTransferLauncher.launch(arrayOf("*/*"))
                    }
                }
                DatPickIntent.NONE -> Unit
            }
        }
    }

    LaunchedEffect(imgUri, imgLoadNonce) {
        val uStr = imgUri ?: return@LaunchedEffect
        val intent = pendingImgIntent
        pendingImgIntent = ImgFileIntent.INSPECT
        imgLoading = true
        imgError = null
        sparseReport = null
        detectedHint = null
        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uStr)
                val (name, sz) = container.fileRepository.queryBasicMeta(uri)
                val det = container.fileRepository.openInputStream(uri).use { inp ->
                    FormatDetector.detect(inp, name, sz.takeIf { it > 0L })
                }
                val rep = container.fileRepository.openInputStream(uri).use { inp ->
                    ImageForgeEngine.inspectSparse(inp, sz)
                }
                Triple(name, sz, rep to det)
            }
        }.onSuccess { (n, s, pair) ->
            val (r, det) = pair
            imgName = n
            imgSize = s
            sparseReport = r
            detectedHint = det
            imgLoading = false
            if (det.category == FormatCategory.BOOT_IMAGE) {
                imgError = "Android Boot Image (${det.displayName}) detected. Do not sparse-convert boot images — open BootForge instead."
                return@onSuccess
            }
            when (intent) {
                ImgFileIntent.SPARSE_TO_RAW -> {
                    if (!r.valid) {
                        imgError = "Selected file is not a valid Android sparse image (${r.warnings.joinToString(" ")}). Detected: ${det.displayName}."
                    } else {
                        pendingConvertDirection = "toRaw"
                        convertDestLauncher.launch(null)
                    }
                }
                ImgFileIntent.RAW_TO_SPARSE -> {
                    if (s <= 0L) {
                        imgError = "Selected image file is empty (0 bytes)."
                    } else if (r.valid) {
                        imgError = "Selected file is already an Android sparse image (v${r.majorVersion}.${r.minorVersion}). Use Sparse → Raw instead."
                    } else {
                        pendingConvertDirection = "toSparse"
                        convertDestLauncher.launch(null)
                    }
                }
                ImgFileIntent.INSPECT -> Unit
            }
        }.onFailure { err ->
            imgError = err.message ?: "Unable to inspect image."
            imgLoading = false
        }
    }

    LaunchedEffect(transferUri) {
        val u = transferUri ?: return@LaunchedEffect
        val intent = transferPickIntent
        transferPickIntent = DatPickIntent.NONE
        transferError = null
        runCatching {
            withContext(Dispatchers.IO) {
                val txt = container.fileRepository.openInputStream(u).use { it.bufferedReader().readText() }
                txt to DatBrEngine.parseTransferList(txt)
            }
        }.onSuccess { (t, r) ->
            transferText = t
            transferReport = r
            if (!r.valid) {
                transferError = r.warnings.joinToString("\n").ifBlank { "Invalid transfer.list file." }
            } else if (intent == DatPickIntent.RECONSTRUCT && datUri != null && r.unsupportedCommands.isEmpty()) {
                pendingDatAction = "reconstruct"
                datDestLauncher.launch(null)
            }
        }.onFailure { err ->
            transferError = err.message ?: "Unable to read transfer.list."
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "ImageForge",
            subtitle = "Sparse ↔ Raw & DAT.BR Reconstruction",
            onBack = onBack
        )

        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sparse / Raw IMG") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("DAT.BR + Transfer") })
        }

        if (tab == 0) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(spacing.screenHorizontal, 10.dp, spacing.screenHorizontal, 24.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
            ) {
                item(key = "img_actions", contentType = "action_panel") {
                    ForgixModuleActionPanel(
                        description = "Convert or inspect partition images directly. Originals are never overwritten.",
                        primaryActions = listOf(
                            ForgixModuleAction(
                                label = "Sparse → Raw",
                                icon = Icons.Outlined.Unarchive,
                                primary = true,
                                onClick = {
                                    pendingImgIntent = ImgFileIntent.SPARSE_TO_RAW
                                    openImgLauncher.launch(arrayOf("*/*"))
                                }
                            ),
                            ForgixModuleAction(
                                label = "Raw → Sparse",
                                icon = Icons.Outlined.SwapHoriz,
                                onClick = {
                                    pendingImgIntent = ImgFileIntent.RAW_TO_SPARSE
                                    openImgLauncher.launch(arrayOf("*/*"))
                                }
                            )
                        ),
                        secondaryActions = listOf(
                            ForgixModuleAction(
                                label = "Inspect Image",
                                icon = Icons.Outlined.Search,
                                onClick = {
                                    pendingImgIntent = ImgFileIntent.INSPECT
                                    openImgLauncher.launch(arrayOf("*/*"))
                                }
                            ),
                            ForgixModuleAction(
                                label = "General IMG",
                                icon = Icons.Outlined.Storage,
                                onClick = { onOpenGeneralImage(imgUri) }
                            )
                        ),
                        capabilityNote = "Single-file streaming conversion • Use General IMG for EXT2/3/4 unpack & repack"
                    )
                }

                if (imgLoading) {
                    item(key = "img_loading", contentType = "state") {
                        ForgixLoadingState("Scanning sparse image chunks…")
                    }
                } else if (imgError != null) {
                    item(key = "img_error", contentType = "state") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ForgixErrorState("ImageForge validation error", imgError!!)
                            val hintMod = detectedHint?.suggestedModule?.takeIf { it != ModuleId.IMAGEFORGE }
                            if (hintMod != null && imgUri != null) {
                                Button(
                                    onClick = { onOpenModule(hintMod, imgUri) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Open in ${hintMod.routeKey.replaceFirstChar { it.uppercase() }}")
                                }
                            }
                        }
                    }
                } else if (sparseReport != null) {
                    val rep = sparseReport!!
                    item(key = "img_report", contentType = "card") {
                        ForgixCard {
                            ForgixStatusPill(
                                if (rep.valid) "Android Sparse v${rep.majorVersion}.${rep.minorVersion}" else "Raw / Non-Sparse Image",
                                if (rep.valid) sem.success else sem.info,
                                if (rep.valid) sem.successContainer else sem.infoContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            ForgixMetricRow("File Name", imgName)
                            ForgixMetricRow("File Size", Formatters.formatBytes(imgSize), monospaceValue = true)
                            if (rep.valid) {
                                ForgixMetricRow("Block Size", "${rep.blockSize} B", monospaceValue = true)
                                ForgixMetricRow("Total Blocks / Chunks", "${rep.totalBlocks} / ${rep.totalChunks}", monospaceValue = true)
                                ForgixMetricRow("Estimated Raw Size", Formatters.formatBytes(rep.estimatedRawSizeBytes), monospaceValue = true)
                            }
                            rep.warnings.forEach { w ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = sem.warning, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(w, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            if (rep.valid) {
                                Button(
                                    onClick = {
                                        pendingConvertDirection = "toRaw"
                                        convertDestLauncher.launch(null)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Convert Sparse → Raw IMG")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        pendingConvertDirection = "toSparse"
                                        convertDestLauncher.launch(null)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Outlined.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Convert Raw → Sparse IMG")
                                }
                            }
                        }
                    }
                    if (rep.chunks.isNotEmpty()) {
                        item(key = "chunk_hdr", contentType = "header") {
                            ForgixSectionHeader("Chunk Table (${rep.chunks.size}${if (rep.truncatedChunkList) ", truncated" else ""})")
                        }
                        items(rep.chunks, key = { it.index }, contentType = { "chunk" }) { c ->
                            ForgixCard {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        "#${c.index} ${c.type.label}",
                                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily)
                                    )
                                    Text(
                                        "${c.chunkBlocks} blks",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    "Out offset: 0x${c.outputOffsetBytes.toString(16)} • Payload: ${Formatters.formatBytes(c.dataBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    item(key = "img_idle", contentType = "empty") {
                        ForgixEmptyState(
                            icon = Icons.Outlined.Storage,
                            title = "Ready for partition image operations",
                            message = "Tap Sparse → Raw to unpack a sparse image, Raw → Sparse to encode a raw image, or Inspect Image to view its chunk table."
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(spacing.screenHorizontal, 10.dp, spacing.screenHorizontal, 24.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
            ) {
                item(key = "dat_actions", contentType = "action_panel") {
                    ForgixModuleActionPanel(
                        description = "Decompress *.new.dat.br to raw .dat, or combine with *.transfer.list (v1–v4) to reconstruct a raw partition IMG.",
                        primaryActions = listOf(
                            ForgixModuleAction(
                                label = "Reconstruct IMG",
                                icon = Icons.Outlined.SwapHoriz,
                                primary = true,
                                onClick = {
                                    when {
                                        datUri == null -> {
                                            datPickIntent = DatPickIntent.RECONSTRUCT
                                            pickDatLauncher.launch(arrayOf("*/*"))
                                        }
                                        transferReport?.valid != true || transferReport?.unsupportedCommands?.isNotEmpty() == true -> {
                                            transferPickIntent = DatPickIntent.RECONSTRUCT
                                            pickTransferLauncher.launch(arrayOf("*/*"))
                                        }
                                        else -> {
                                            pendingDatAction = "reconstruct"
                                            datDestLauncher.launch(null)
                                        }
                                    }
                                }
                            ),
                            ForgixModuleAction(
                                label = "Decompress .br",
                                icon = Icons.Outlined.Unarchive,
                                onClick = {
                                    if (datUri != null && datName.lowercase().endsWith(".br")) {
                                        pendingDatAction = "decompressOnly"
                                        datDestLauncher.launch(null)
                                    } else {
                                        datPickIntent = DatPickIntent.DECOMPRESS
                                        pickDatLauncher.launch(arrayOf("*/*"))
                                    }
                                }
                            )
                        ),
                        secondaryActions = listOf(
                            ForgixModuleAction(
                                label = "Pick DAT/BR",
                                icon = Icons.Outlined.UploadFile,
                                onClick = {
                                    datPickIntent = DatPickIntent.NONE
                                    pickDatLauncher.launch(arrayOf("*/*"))
                                }
                            ),
                            ForgixModuleAction(
                                label = "Pick transfer.list",
                                icon = Icons.Outlined.Description,
                                onClick = {
                                    transferPickIntent = DatPickIntent.NONE
                                    pickTransferLauncher.launch(arrayOf("*/*"))
                                }
                            )
                        ),
                        capabilityNote = "Brotli decompression alone yields raw .new.dat — NOT a mountable/reconstructed partition IMG."
                    )
                }

                if (transferError != null) {
                    item(key = "tr_error", contentType = "state") {
                        ForgixErrorState("transfer.list validation failed", transferError!!)
                    }
                }

                item(key = "dat_card", contentType = "card") {
                    ForgixCard {
                        Text("Selected DAT/BR Input", style = MaterialTheme.typography.titleSmall)
                        Text(
                            datName.ifBlank { "No *.new.dat.br or *.new.dat selected yet." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (datUri != null && datName.lowercase().endsWith(".br")) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(onClick = {
                                pendingDatAction = "decompressOnly"
                                datDestLauncher.launch(null)
                            }) {
                                Text("Decompress Only (.dat)")
                            }
                        }
                    }
                }

                item(key = "tr_card", contentType = "card") {
                    ForgixCard {
                        Text("Selected transfer.list", style = MaterialTheme.typography.titleSmall)
                        Text(
                            transferName.ifBlank { "Required for full partition IMG reconstruction (v1–v4 new/zero/erase)." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        transferReport?.let { tr ->
                            Spacer(modifier = Modifier.height(8.dp))
                            ForgixMetricRow("Format Version", "v${tr.version}", monospaceValue = true)
                            ForgixMetricRow(
                                "Total Blocks / Size",
                                "${tr.totalBlocks} (${Formatters.formatBytes(tr.totalBlocks * DatBrEngine.BLOCK_SIZE)})",
                                monospaceValue = true
                            )
                            ForgixMetricRow(
                                "new / zero / erase",
                                "${tr.newBlockCount} / ${tr.zeroBlockCount} / ${tr.eraseBlockCount}",
                                monospaceValue = true
                            )
                            tr.warnings.forEach { w ->
                                Text(w, style = MaterialTheme.typography.bodySmall, color = ForgixThemeTokens.semantic.warning)
                            }
                        }
                    }
                }
            }
        }
    }
}
