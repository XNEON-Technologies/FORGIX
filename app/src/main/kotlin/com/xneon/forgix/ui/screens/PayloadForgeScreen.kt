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
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.xneon.forgix.core.engine.PayloadForgeEngine
import com.xneon.forgix.core.model.FormatDetectionResult
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.PayloadManifestReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class PayloadFileIntent { INSPECT, UNPACK_ALL }

@Composable
fun PayloadForgeScreen(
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
    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var pendingIntent by remember { mutableStateOf(PayloadFileIntent.INSPECT) }
    var fileName by remember { mutableStateOf("payload.bin") }
    var report by remember { mutableStateOf<PayloadManifestReport?>(null) }
    var comparisonMarkdown by remember { mutableStateOf<String?>(null) }
    var wrongFormatHint by remember { mutableStateOf<FormatDetectionResult?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingPartitions by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingSourceCopyPartition by remember { mutableStateOf<String?>(null) }
    var basePartitionUri by remember { mutableStateOf<Uri?>(null) }
    var pendingExportMarkdown by remember { mutableStateOf<String?>(null) }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            activeUri = uri.toString()
            comparisonMarkdown = null
            loadNonce++
        }
    }

    val compareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val primary = report ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistDocumentPermission(uri)
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (otherName, _) = container.fileRepository.queryBasicMeta(uri)
                    val tmp = container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "pay_cmp_")
                    try {
                        val otherRep = PayloadForgeEngine.inspectPayload(tmp)
                        if (!otherRep.valid) throw IllegalArgumentException("Comparison file is not a valid CrAU payload.")
                        PayloadForgeEngine.comparePayloads(fileName, primary, otherName, otherRep)
                    } finally {
                        tmp.delete()
                    }
                }
            }.onSuccess { md -> comparisonMarkdown = md }
                .onFailure { err -> Toast.makeText(context, "Compare failed: ${err.message}", Toast.LENGTH_SHORT).show() }
        }
    }

    val exportReportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { destUri ->
        val text = pendingExportMarkdown ?: return@rememberLauncherForActivityResult
        pendingExportMarkdown = null
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    container.fileRepository.openOutputStream(destUri).use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess {
                Toast.makeText(context, "Payload report exported.", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val destLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        val srcStr = activeUri ?: return@rememberLauncherForActivityResult
        if (treeUri == null || pendingPartitions.isEmpty()) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        val destLabel = container.fileRepository.describeTreeLabel(treeUri)
        val targets = pendingPartitions.toList()
        val suppliedBase = basePartitionUri
        pendingPartitions = emptyList()
        basePartitionUri = null

        targets.forEach { partName ->
            val partInfo = report?.partitions?.firstOrNull { it.name == partName }
            container.taskManager.submit(
                name = "Extract $partName.img",
                inputLabel = fileName,
                outputLocation = destLabel,
                totalBytes = partInfo?.sizeBytes?.takeIf { it > 0L }
            ) { ctx ->
                val srcTemp = container.fileRepository.stageUriToTempFile(Uri.parse(srcStr), container.systemInfo.tempWorkspaceDir(), "payload_")
                val baseTemp = if (suppliedBase != null && targets.size == 1) {
                    container.fileRepository.stageUriToTempFile(suppliedBase, container.systemInfo.tempWorkspaceDir(), "base_")
                } else null
                val tempOut = File.createTempFile("part_${partName}_", ".img", container.systemInfo.tempWorkspaceDir())
                try {
                    val res = PayloadForgeEngine.extractPartition(srcTemp, partName, tempOut, baseTemp) { done, total ->
                        ctx.reportProgress(done, total)
                    }
                    val (_, actualName) = container.fileRepository.createOutputFileNonColliding(treeUri, rootDoc, "$partName.img")
                    tempOut.inputStream().use { inp ->
                        container.fileRepository.writeStreamToRelativePath(treeUri, rootDoc, actualName, inp)
                    }
                    val matchNote = when (res.hashMatched) {
                        true -> "SHA-256 VERIFIED"
                        false -> "SHA-256 MISMATCH"
                        null -> "SHA-256: ${res.actualSha256.take(12)}…"
                    }
                    "Wrote $actualName (${Formatters.formatBytes(res.bytesWritten)}) • $matchNote"
                } finally {
                    tempOut.delete()
                    baseTemp?.delete()
                    srcTemp.delete()
                }
            }
        }
        Toast.makeText(context, "Queued ${targets.size} partition extraction(s) in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val pickBasePartitionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pName = pendingSourceCopyPartition ?: return@rememberLauncherForActivityResult
        pendingSourceCopyPartition = null
        if (uri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistDocumentPermission(uri)
        basePartitionUri = uri
        pendingPartitions = listOf(pName)
        destLauncher.launch(null)
    }

    LaunchedEffect(activeUri, loadNonce) {
        val uriStr = activeUri ?: return@LaunchedEffect
        val intent = pendingIntent
        pendingIntent = PayloadFileIntent.INSPECT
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
                val temp = container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "payload_")
                val rep = try {
                    PayloadForgeEngine.inspectPayload(temp)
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
                val routeHint = det.suggestedModule?.takeIf { it != ModuleId.PAYLOADFORGE }?.let {
                    "\nDetected: ${det.displayName}. Recommended module: ${it.routeKey.replaceFirstChar { ch -> ch.uppercase() }}."
                }.orEmpty()
                errorMessage = (r.warnings.joinToString("\n").ifBlank { "Invalid CrAU payload.bin file." }) + routeHint
            } else if (intent == PayloadFileIntent.UNPACK_ALL) {
                val extractable = r.partitions.filter { it.fullySupportedForExtract }.map { it.name }
                if (extractable.isEmpty()) {
                    errorMessage = "Manifest decoded, but no partitions support full-OTA extraction (incremental delta ops only)."
                } else {
                    pendingPartitions = extractable
                    destLauncher.launch(null)
                }
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to parse payload.bin."
            isLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "PayloadForge",
            subtitle = if (activeUri != null) fileName else "OTA payload.bin manifest & extractor",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 6.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item(key = "actions", contentType = "action_panel") {
                ForgixModuleActionPanel(
                    description = "Select an Android A/B OTA payload.bin to extract supported full-OTA partitions or browse its protobuf manifest.",
                    primaryActions = listOf(
                        ForgixModuleAction(
                            label = "Unpack",
                            icon = Icons.Outlined.Unarchive,
                            primary = true,
                            onClick = {
                                pendingIntent = PayloadFileIntent.UNPACK_ALL
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        ),
                        ForgixModuleAction(
                            label = "Inspect",
                            icon = Icons.Outlined.Search,
                            onClick = {
                                pendingIntent = PayloadFileIntent.INSPECT
                                openLauncher.launch(arrayOf("*/*"))
                            }
                        )
                    ),
                    capabilityNote = "Extract-only • OTA payload signing & repacking are not supported"
                )
            }

            if (isLoading) {
                item(key = "loading", contentType = "state") {
                    ForgixLoadingState("Decoding CrAU protobuf manifest…")
                }
            } else if (errorMessage != null) {
                item(key = "error", contentType = "state") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ForgixErrorState("PayloadForge validation failed", errorMessage!!)
                        val hintMod = wrongFormatHint?.suggestedModule?.takeIf { it != ModuleId.PAYLOADFORGE }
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
                            if (r.valid) "CrAU v${r.fileFormatVersion}" else "Invalid Payload",
                            if (r.valid) sem.success else MaterialTheme.colorScheme.error,
                            if (r.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ForgixMetricRow("Manifest Size", Formatters.formatBytes(r.manifestSize), monospaceValue = true)
                        ForgixMetricRow("Block Size", "${r.blockSize} B", monospaceValue = true)
                        ForgixMetricRow("Minor Version", r.minorVersion.toString(), monospaceValue = true)
                        if (r.dynamicGroups.isNotEmpty()) {
                            ForgixMetricRow("Dynamic Groups", r.dynamicGroups.joinToString(", "))
                        }
                        if (r.partitions.any { it.fullySupportedForExtract }) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    pendingPartitions = r.partitions.filter { it.fullySupportedForExtract }.map { it.name }
                                    destLauncher.launch(null)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Extract All Supported (${r.partitions.count { it.fullySupportedForExtract }})")
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { compareLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Compare")
                            }
                            OutlinedButton(
                                onClick = {
                                    pendingExportMarkdown = PayloadForgeEngine.formatManifestReport(fileName, r)
                                    exportReportLauncher.launch("${fileName.substringBeforeLast('.')}_manifest.md")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export")
                            }
                        }
                    }
                }
                comparisonMarkdown?.let { cmpMd ->
                    item(key = "cmp_card", contentType = "card") {
                        ForgixCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ForgixSectionHeader("Payload Diff Report", modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = {
                                    pendingExportMarkdown = cmpMd
                                    exportReportLauncher.launch("payload_diff.md")
                                }) { Text("Save Diff") }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = cmpMd.take(2500),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                item(key = "part_hdr", contentType = "header") {
                    ForgixSectionHeader("Partitions (${r.partitions.size})")
                }
                items(r.partitions, key = { it.name }, contentType = { "partition" }) { p ->
                    ForgixCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${Formatters.formatBytes(p.sizeBytes)} • ${p.operations.size} ops",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                p.unsupportedOpsSummary?.let {
                                    Text(
                                        if (p.supportsWithSourceCopy) "Requires base partition for SOURCE_COPY"
                                        else "Delta ops: $it",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (p.supportsWithSourceCopy) sem.info else sem.warning
                                    )
                                }
                            }
                            when {
                                p.fullySupportedForExtract -> OutlinedButton(
                                    onClick = {
                                        pendingPartitions = listOf(p.name)
                                        destLauncher.launch(null)
                                    }
                                ) { Text("Extract") }
                                p.supportsWithSourceCopy -> OutlinedButton(
                                    onClick = {
                                        pendingSourceCopyPartition = p.name
                                        pickBasePartitionLauncher.launch(arrayOf("*/*"))
                                    }
                                ) { Text("Base + Extract") }
                                else -> OutlinedButton(enabled = false, onClick = {}) { Text("Delta") }
                            }
                        }
                    }
                }
            } else {
                item(key = "idle", contentType = "empty") {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Inventory2,
                        title = "Ready to unpack payload.bin",
                        message = "Supports REPLACE, REPLACE_BZ, REPLACE_XZ, REPLACE_ZSTD, ZERO, and DISCARD operations with SHA-256 verification."
                    )
                }
            }
        }
    }
}
