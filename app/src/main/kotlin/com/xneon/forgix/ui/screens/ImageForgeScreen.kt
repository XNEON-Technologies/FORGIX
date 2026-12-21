package com.xneon.forgix.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixErrorState
import com.xneon.forgix.core.designsystem.ForgixLoadingState
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixStatusPill
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.DatBrEngine
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.ImageForgeEngine
import com.xneon.forgix.core.model.SparseImageReport
import com.xneon.forgix.core.model.TransferListReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ImageForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit
) {
    val context = LocalContext.current
    val spacing = ForgixThemeTokens.spacing
    var tab by remember { mutableIntStateOf(0) }

    // Sparse / Raw state
    var imgUri by remember(initialUri) { mutableStateOf(initialUri) }
    var imgName by remember { mutableStateOf("image.img") }
    var imgSize by remember { mutableStateOf(0L) }
    var sparseReport by remember { mutableStateOf<SparseImageReport?>(null) }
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
    var pendingDatAction by remember { mutableStateOf("reconstruct") }

    val openImgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            imgUri = uri.toString()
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

    val pickDatLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            datUri = uri
            datName = container.fileRepository.queryBasicMeta(uri).first
        }
    }

    val pickTransferLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            transferUri = uri
            transferName = container.fileRepository.queryBasicMeta(uri).first
        }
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

    LaunchedEffect(imgUri) {
        val uStr = imgUri ?: return@LaunchedEffect
        imgLoading = true
        imgError = null
        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uStr)
                val (name, sz) = container.fileRepository.queryBasicMeta(uri)
                val rep = container.fileRepository.openInputStream(uri).use { inp ->
                    ImageForgeEngine.inspectSparse(inp, sz)
                }
                Triple(name, sz, rep)
            }
        }.onSuccess { (n, s, r) ->
            imgName = n; imgSize = s; sparseReport = r
        }.onFailure { err ->
            imgError = err.message ?: "Unable to inspect image."
        }
        imgLoading = false
    }

    LaunchedEffect(transferUri) {
        val u = transferUri ?: return@LaunchedEffect
        runCatching {
            withContext(Dispatchers.IO) {
                val txt = container.fileRepository.openInputStream(u).use { it.bufferedReader().readText() }
                txt to DatBrEngine.parseTransferList(txt)
            }
        }.onSuccess { (t, r) ->
            transferText = t; transferReport = r
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("ImageForge", style = MaterialTheme.typography.titleLarge)
                Text("Sparse ↔ Raw & DAT.BR Reconstruction", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (tab == 0) {
                IconButton(onClick = { openImgLauncher.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = "Select image")
                }
            }
        }

        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sparse / Raw IMG") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("DAT.BR + Transfer") })
        }

        if (tab == 0) {
            when {
                imgUri == null -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 16.dp)) {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Storage,
                        title = "Select a partition image",
                        message = "Inspect sparse chunk tables (RAW, FILL, DONT_CARE, CRC32) or stream-convert sparse ↔ raw images safely.",
                        actionLabel = "Select IMG File",
                        onActionClick = { openImgLauncher.launch(arrayOf("*/*")) }
                    )
                }
                imgLoading -> ForgixLoadingState("Scanning sparse image chunks…")
                imgError != null -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 12.dp)) {
                    ForgixErrorState("ImageForge error", imgError!!)
                }
                sparseReport != null -> {
                    val rep = sparseReport!!
                    val sem = ForgixThemeTokens.semantic
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(spacing.screenHorizontal, 12.dp, spacing.screenHorizontal, 24.dp),
                        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
                    ) {
                        item {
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
                            item { ForgixSectionHeader("Chunk Table (${rep.chunks.size}${if (rep.truncatedChunkList) ", truncated" else ""})") }
                            items(rep.chunks, key = { it.index }) { c ->
                                ForgixCard {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("#${c.index} ${c.type.label}", style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily))
                                        Text("${c.chunkBlocks} blks", style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(
                                        "Out offset: 0x${c.outputOffsetBytes.toString(16)} • Payload: ${Formatters.formatBytes(c.dataBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(spacing.screenHorizontal, 12.dp, spacing.screenHorizontal, 24.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
            ) {
                item {
                    ForgixCard {
                        Text("Step 1 — Select *.new.dat.br (or .new.dat)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            datName.ifBlank { "No DAT/BR file selected yet." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pickDatLauncher.launch(arrayOf("*/*")) }) {
                                Text("Choose DAT/BR")
                            }
                            if (datUri != null && datName.lowercase().endsWith(".br")) {
                                OutlinedButton(onClick = {
                                    pendingDatAction = "decompressOnly"
                                    datDestLauncher.launch(null)
                                }) {
                                    Text("Decompress Only (.dat)")
                                }
                            }
                        }
                    }
                }
                item {
                    ForgixCard {
                        Text("Step 2 — Select matching *.transfer.list", style = MaterialTheme.typography.titleSmall)
                        Text(
                            transferName.ifBlank { "Required to reconstruct a raw partition IMG (Brotli alone only yields raw .new.dat)." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = { pickTransferLauncher.launch(arrayOf("*/*")) }) {
                            Text("Choose transfer.list")
                        }
                        transferReport?.let { tr ->
                            Spacer(modifier = Modifier.height(8.dp))
                            ForgixMetricRow("Format Version", "v${tr.version}", monospaceValue = true)
                            ForgixMetricRow("Total Blocks / Size", "${tr.totalBlocks} (${Formatters.formatBytes(tr.totalBlocks * DatBrEngine.BLOCK_SIZE)})", monospaceValue = true)
                            ForgixMetricRow("new / zero / erase", "${tr.newBlockCount} / ${tr.zeroBlockCount} / ${tr.eraseBlockCount}", monospaceValue = true)
                            tr.warnings.forEach { w ->
                                Text(w, style = MaterialTheme.typography.bodySmall, color = ForgixThemeTokens.semantic.warning)
                            }
                        }
                    }
                }
                item {
                    Button(
                        enabled = datUri != null && transferReport?.valid == true && transferReport?.unsupportedCommands?.isEmpty() == true,
                        onClick = {
                            pendingDatAction = "reconstruct"
                            datDestLauncher.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Reconstruct Raw Partition IMG")
                    }
                }
            }
        }
    }
}
