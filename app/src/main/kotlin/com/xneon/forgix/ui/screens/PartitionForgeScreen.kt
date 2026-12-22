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
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import com.xneon.forgix.core.engine.FormatDetector
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.ImageForgeEngine
import com.xneon.forgix.core.engine.PartitionForgeEngine
import com.xneon.forgix.core.model.FormatDetectionResult
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.SuperImageReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class PartitionFileIntent { INSPECT, UNPACK_ALL }

@Composable
fun PartitionForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenModule: (ModuleId, String?) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic
    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var pendingIntent by remember { mutableStateOf(PartitionFileIntent.INSPECT) }
    var fileName by remember { mutableStateOf("super.img") }
    var report by remember { mutableStateOf<SuperImageReport?>(null) }
    var wrongFormatHint by remember { mutableStateOf<FormatDetectionResult?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingPartitions by remember { mutableStateOf<List<String>>(emptyList()) }
    val replacements = remember { mutableStateMapOf<String, Pair<String, Uri>>() }
    var pendingReplaceTarget by remember { mutableStateOf<String?>(null) }
    var sparseRepackOutput by remember { mutableStateOf(false) }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            replacements.clear()
            activeUri = uri.toString()
            loadNonce++
        }
    }

    val replacePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pName = pendingReplaceTarget ?: return@rememberLauncherForActivityResult
        pendingReplaceTarget = null
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            val (rName, _) = container.fileRepository.queryBasicMeta(uri)
            replacements[pName] = rName to uri
        }
    }

    val repackDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcStr = activeUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val repsSnapshot = replacements.toMap()
        val sparseFlag = sparseRepackOutput
        val baseName = fileName.substringBeforeLast('.').ifBlank { "super" }

        container.taskManager.submit(
            name = "Repack ${baseName}_repacked.img",
            inputLabel = fileName,
            outputLocation = destLabel,
            totalBytes = report?.partitions?.sumOf { it.sizeBytes }
        ) { ctx ->
            val tempDir = container.systemInfo.tempWorkspaceDir()
            val srcTemp = container.fileRepository.stageUriToTempFile(Uri.parse(srcStr), tempDir, "super_src_")
            val stagedReps = mutableMapOf<String, File>()
            val tmpOut = File.createTempFile("super_out_", ".img", tempDir)
            try {
                for ((pName, pair) in repsSnapshot) {
                    stagedReps[pName] = container.fileRepository.stageUriToTempFile(pair.second, tempDir, "lp_rep_")
                }
                val res = PartitionForgeEngine.repackSuper(
                    originalSuperFile = srcTemp,
                    replacements = stagedReps,
                    outputFile = tmpOut,
                    sparseOutput = sparseFlag,
                    tempDir = tempDir,
                    onProgress = { written, total -> ctx.reportProgress(written, total) }
                )
                val (_, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, "${baseName}_repacked.img")
                tmpOut.inputStream().use { inp ->
                    container.fileRepository.writeStreamToRelativePath(treeUri, rootDoc, actualName, inp)
                }
                "Verified repack $actualName (${res.partitionsPacked} partitions, ${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…"
            } finally {
                tmpOut.delete()
                stagedReps.values.forEach { it.delete() }
                srcTemp.delete()
            }
        }
        Toast.makeText(context, "Super.img repack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val destLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcStr = activeUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null || pendingPartitions.isEmpty()) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val targets = pendingPartitions.toList()
        pendingPartitions = emptyList()

        targets.forEach { partName ->
            val info = report?.partitions?.firstOrNull { it.name == partName }
            container.taskManager.submit(
                name = "Extract Logical $partName.img",
                inputLabel = fileName,
                outputLocation = destLabel,
                totalBytes = info?.sizeBytes?.takeIf { it > 0L }
            ) { ctx ->
                val srcTemp = container.fileRepository.stageUriToTempFile(Uri.parse(srcStr), container.systemInfo.tempWorkspaceDir(), "super_")
                try {
                    val (outUri, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, "$partName.img")
                    val res = container.fileRepository.openOutputStream(outUri).use { out ->
                        PartitionForgeEngine.extractLogicalPartition(srcTemp, partName, out) { done, total ->
                            ctx.reportProgress(done, total)
                        }
                    }
                    "Wrote $actualName (${Formatters.formatBytes(res.outputSizeBytes)}) SHA-256: ${res.sha256.take(12)}…"
                } finally {
                    srcTemp.delete()
                }
            }
        }
        Toast.makeText(context, "Queued ${targets.size} logical partition extraction(s).", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    LaunchedEffect(activeUri, loadNonce) {
        val uriStr = activeUri ?: return@LaunchedEffect
        val intent = pendingIntent
        pendingIntent = PartitionFileIntent.INSPECT
        isLoading = true
        errorMessage = null
        report = null
        wrongFormatHint = null
        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uriStr)
                val (name, sz) = container.fileRepository.queryBasicMeta(uri)
                val det = container.fileRepository.openInputStream(uri).use { inp ->
                    FormatDetector.detect(inp, name, sz.takeIf { it > 0L })
                }
                val isSparse = container.fileRepository.openInputStream(uri).use { inp ->
                    ImageForgeEngine.inspectSparse(inp, sz).valid
                }
                if (isSparse) {
                    wrongFormatHint = det
                    throw IllegalArgumentException(
                        "\"$name\" is an Android sparse image. Convert it to a raw image first using ImageForge (Sparse → Raw)."
                    )
                }
                val temp = container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "super_")
                val rep = try {
                    PartitionForgeEngine.inspectSuper(temp)
                } finally {
                    temp.delete()
                }
                Triple(name, rep, det)
            }
        }.onSuccess { (n, r, det) ->
            fileName = n
            report = r
            isLoading = false
            if (!r.valid) {
                wrongFormatHint = det
                val routeHint = det.suggestedModule?.takeIf { it != ModuleId.PARTITIONFORGE }?.let {
                    "\nDetected: ${det.displayName}. Recommended module: ${it.routeKey.replaceFirstChar { ch -> ch.uppercase() }}."
                }.orEmpty()
                errorMessage = (r.warnings.joinToString("\n").ifBlank { "Invalid or unsupported super.img." }) + routeHint
            } else if (intent == PartitionFileIntent.UNPACK_ALL) {
                val extractable = r.partitions.filter { it.sizeBytes > 0L }.map { it.name }
                if (extractable.isEmpty()) {
                    errorMessage = "LP metadata loaded, but no non-empty logical partitions were found."
                } else {
                    pendingPartitions = extractable
                    destLauncher.launch(null)
                }
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to parse super.img."
            isLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "PartitionForge",
            subtitle = if (activeUri != null) fileName else "Dynamic super.img liblp inspector & extractor",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 6.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item(key = "actions", contentType = "action_panel") {
                ForgixModuleActionPanel(
                    description = "Select a raw super.img to extract logical partitions (system, vendor, product, system_ext, odm) or inspect liblp v10.x metadata.",
                    primaryActions = listOf(
                        ForgixModuleAction(
                            label = "Unpack",
                            icon = Icons.Outlined.Unarchive,
                            primary = true,
                            onClick = {
                                pendingIntent = PartitionFileIntent.UNPACK_ALL
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "Inspect",
                            icon = Icons.Outlined.Search,
                            onClick = {
                                pendingIntent = PartitionFileIntent.INSPECT
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        )
                    ),
                    capabilityNote = "Inspect & extract super.img • Replace logical partitions & rebuild aligned raw/sparse super.img (read-only on device)"
                )
            }

            if (isLoading) {
                item(key = "loading", contentType = "state") {
                    ForgixLoadingState("Reading liblp metadata tables…")
                }
            } else if (errorMessage != null) {
                item(key = "error", contentType = "state") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ForgixErrorState("PartitionForge validation failed", errorMessage!!)
                        val hintMod = wrongFormatHint?.suggestedModule?.takeIf { it != ModuleId.PARTITIONFORGE }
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
            } else if (report != null) {
                val r = report!!
                item(key = "summary", contentType = "card") {
                    ForgixCard {
                        ForgixStatusPill(
                            if (r.valid) "LP Metadata v${r.majorVersion}.${r.minorVersion}" else "Invalid super.img",
                            if (r.valid) sem.success else MaterialTheme.colorScheme.error,
                            if (r.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixMetricRow("Geometry Offset", "0x${r.geometryOffset.toString(16)}", monospaceValue = true)
                        ForgixMetricRow("Slots / Block Size", "${r.metadataSlotCount} / ${r.logicalBlockSize} B", monospaceValue = true)
                        ForgixMetricRow("Groups", r.groups.joinToString(", ") { g ->
                            val used = r.partitions.filter { it.groupName == g.name }.sumOf { it.sizeBytes }
                            if (g.maximumSize > 0L) "${g.name} (${Formatters.formatBytes(used)}/${Formatters.formatBytes(g.maximumSize)})"
                            else g.name
                        }.ifBlank { "None" })
                        r.warnings.forEach { w ->
                            Text(w, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                        }
                        if (r.partitions.any { it.sizeBytes > 0L }) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    pendingPartitions = r.partitions.filter { it.sizeBytes > 0L }.map { it.name }
                                    destLauncher.launch(null)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Extract Non-Empty Partitions")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Wrap repacked super.img as Android Sparse", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = sparseRepackOutput, onCheckedChange = { sparseRepackOutput = it })
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { repackDestLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (replacements.isEmpty()) "Rebuild super.img" else "Repack super.img (${replacements.size} replaced)")
                            }
                        }
                    }
                }
                item(key = "part_hdr", contentType = "header") {
                    ForgixSectionHeader("Logical Partitions (${r.partitions.size})")
                }
                items(r.partitions, key = { it.name }, contentType = { "partition" }) { p ->
                    val rep = replacements[p.name]
                    ForgixCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${p.groupName} • ${Formatters.formatBytes(p.sizeBytes)} • ${p.numExtents} extent(s)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                rep?.let { (rn, _) ->
                                    Text("Replacement: $rn", style = MaterialTheme.typography.labelSmall, color = sem.info)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pendingReplaceTarget = p.name
                                        replacePicker.launch(arrayOf("*/*"))
                                    }
                                ) {
                                    Icon(Icons.Outlined.SwapHoriz, contentDescription = "Replace ${p.name}", modifier = Modifier.size(16.dp))
                                }
                                OutlinedButton(
                                    enabled = p.sizeBytes > 0L,
                                    onClick = {
                                        pendingPartitions = listOf(p.name)
                                        destLauncher.launch(null)
                                    }
                                ) {
                                    Text(if (p.sizeBytes > 0L) "Extract" else "Empty")
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "idle", contentType = "empty") {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Layers,
                        title = "Ready to unpack raw super.img",
                        message = "Sparse super.img files are detected automatically; convert sparse images to raw first in ImageForge."
                    )
                }
            }
        }
    }
}
