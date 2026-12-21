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
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.xneon.forgix.core.engine.BootForgeEngine
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.engine.Sha256Hasher
import com.xneon.forgix.core.model.BootImagePlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun BootForgeScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit,
    onOpenActivity: () -> Unit
) {
    val context = LocalContext.current
    val spacing = ForgixThemeTokens.spacing
    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var fileName by remember { mutableStateOf("boot.img") }
    var stagedFile by remember { mutableStateOf<File?>(null) }
    var plan by remember { mutableStateOf<BootImagePlan?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val replacements = remember { mutableStateMapOf<String, Pair<String, Uri>>() }
    var pendingReplaceId by remember { mutableStateOf<String?>(null) }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            activeUri = uri.toString()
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
            val srcTemp = stagedFile?.takeIf { it.exists() }
                ?: container.fileRepository.stageUriToTempFile(Uri.parse(srcUriStr), container.systemInfo.tempWorkspaceDir(), "boot_")
            val folderName = currentName.substringBeforeLast('.') + "_unpacked"
            val outDirDoc = container.fileRepository.ensureSubDirectory(treeUri, rootDoc, folderName)
            val unpackRes = BootForgeEngine.unpack(
                sourceFile = srcTemp,
                displayName = currentName,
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
                relativePath = "boot_metadata.txt",
                input = unpackRes.metadataJson.byteInputStream(Charsets.UTF_8),
                mimeType = "text/plain"
            )
            if (srcTemp != stagedFile) srcTemp.delete()
            "Unpacked ${unpackRes.extractedComponents.size} component(s) to $folderName"
        }
        Toast.makeText(context, "Boot unpack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    val repackDestLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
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
            val srcTemp = stagedFile?.takeIf { it.exists() }
                ?: container.fileRepository.stageUriToTempFile(Uri.parse(srcUriStr), container.systemInfo.tempWorkspaceDir(), "boot_")
            val stagedReps = mutableMapOf<String, File>()
            try {
                for ((compId, pair) in replSnapshot) {
                    stagedReps[compId] = container.fileRepository.stageUriToTempFile(pair.second, container.systemInfo.tempWorkspaceDir(), "rep_")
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
                if (srcTemp != stagedFile) srcTemp.delete()
            }
        }
        Toast.makeText(context, "Boot repack queued in Activity.", Toast.LENGTH_SHORT).show()
        onOpenActivity()
    }

    LaunchedEffect(activeUri) {
        val uriStr = activeUri ?: return@LaunchedEffect
        isLoading = true
        errorMessage = null
        replacements.clear()
        stagedFile?.delete()
        stagedFile = null
        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uriStr)
                val (name, _) = container.fileRepository.queryBasicMeta(uri)
                val temp = container.fileRepository.stageUriToTempFile(uri, container.systemInfo.tempWorkspaceDir(), "boot_")
                val p = BootForgeEngine.analyzeFile(temp, name)
                Triple(name, temp, p)
            }
        }.onSuccess { (name, temp, p) ->
            fileName = name
            stagedFile = temp
            plan = p
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to inspect boot image."
        }
        isLoading = false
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
                Text("BootForge", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (activeUri != null) fileName else "Unpack & repack boot/vendor_boot/init_boot",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = { openLauncher.launch(arrayOf("*/*")) }) {
                Icon(Icons.Outlined.UploadFile, contentDescription = "Select boot image")
            }
        }

        when {
            activeUri == null -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 16.dp)) {
                ForgixEmptyState(
                    icon = Icons.Outlined.Memory,
                    title = "Select a boot or vendor_boot image",
                    message = "Supports boot.img (v0–v4), init_boot.img (v4), recovery.img (v0–v2), and vendor_boot.img (v3–v4). Originals are never overwritten.",
                    actionLabel = "Select Image",
                    onActionClick = { openLauncher.launch(arrayOf("*/*")) }
                )
            }
            isLoading -> ForgixLoadingState("Analyzing boot image layout…")
            errorMessage != null -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 12.dp)) {
                ForgixErrorState("BootForge error", errorMessage!!)
            }
            plan != null -> {
                val p = plan!!
                val sem = ForgixThemeTokens.semantic
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(spacing.screenHorizontal, 8.dp, spacing.screenHorizontal, 24.dp),
                    verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
                ) {
                    item {
                        ForgixCard {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                ForgixStatusPill(
                                    p.variant,
                                    if (p.valid) sem.success else MaterialTheme.colorScheme.error,
                                    if (p.valid) sem.successContainer else MaterialTheme.colorScheme.errorContainer
                                )
                                if (p.magic.isNotEmpty()) {
                                    Text(p.magic, style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily))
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
                                    Button(onClick = { unpackDestLauncher.launch(null) }, modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Outlined.Unarchive, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Unpack")
                                    }
                                    OutlinedButton(
                                        onClick = { repackDestLauncher.launch(null) },
                                        enabled = p.supportsRepack,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(if (replacements.isEmpty()) "Repack" else "Repack (${replacements.size})")
                                    }
                                }
                            }
                        }
                    }
                    if (p.components.isNotEmpty()) {
                        item { ForgixSectionHeader("Components (${p.components.size})") }
                        items(p.components, key = { it.id }) { comp ->
                            val rep = replacements[comp.id]
                            ForgixCard {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(comp.fileName, style = MaterialTheme.typography.titleSmall.copy(fontFamily = ForgixThemeTokens.monoFamily))
                                        Text(
                                            "${comp.description} • ${Formatters.formatBytes(comp.sizeBytes)} @ 0x${comp.offsetBytes.toString(16)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        rep?.let { (repName, _) ->
                                            Text("Replacement: $repName", style = MaterialTheme.typography.labelSmall, color = sem.info)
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
                }
            }
        }
    }
}
