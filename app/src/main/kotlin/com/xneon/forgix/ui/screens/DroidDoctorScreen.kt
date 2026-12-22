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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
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
import com.xneon.forgix.core.engine.DroidDoctorEngine
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.DiagnosticReport
import com.xneon.forgix.core.model.DiagnosticSeverity
import com.xneon.forgix.ui.ForgixActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DroidDoctorScreen(
    container: ForgixContainer,
    initialUri: String?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic

    var activeUri by remember(initialUri) { mutableStateOf(initialUri) }
    var loadNonce by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<DiagnosticReport?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val openFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistTreePermission(treeUri)
        val label = container.fileRepository.describeTreeLabel(treeUri)
        isLoading = true
        errorMessage = null
        report = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val root = container.fileRepository.treeRootDocumentUri(treeUri)
                    val (entries, _) = container.fileRepository.collectTreeEntriesRecursively(treeUri, root)
                    val rels = entries.map { it.relativePath }
                    val bootHdrs = entries.filter { !it.isDirectory && it.relativePath.lowercase().endsWith("boot.img") }
                        .take(3)
                        .mapNotNull { e ->
                            runCatching {
                                e.relativePath to container.fileRepository.readFileBytesBounded(e.uri, 4096)
                            }.getOrNull()
                        }
                    val propEntry = entries.firstOrNull { !it.isDirectory && it.relativePath.lowercase().endsWith("build.prop") }
                    val propText = propEntry?.let {
                        runCatching { container.fileRepository.readFileBytesBounded(it.uri, 64 * 1024).toString(Charsets.UTF_8) }.getOrNull()
                    }
                    DroidDoctorEngine.diagnoseRomDirectory(label, rels, bootHdrs, propText)
                }
            }.onSuccess { report = it }
                .onFailure { errorMessage = it.message ?: "Folder diagnostic scan failed." }
            isLoading = false
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            container.fileRepository.persistDocumentPermission(uri)
            activeUri = uri.toString()
            loadNonce++
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { destUri ->
        val rep = report ?: return@rememberLauncherForActivityResult
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    container.fileRepository.openOutputStream(destUri).use { out ->
                        out.write(DroidDoctorEngine.formatMarkdownReport(rep).toByteArray(Charsets.UTF_8))
                    }
                }
            }.onSuccess {
                Toast.makeText(context, "Diagnostic report exported.", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(activeUri, loadNonce) {
        val uriStr = activeUri ?: return@LaunchedEffect
        isLoading = true
        errorMessage = null
        report = null
        runCatching {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(uriStr)
                val (name, size) = container.fileRepository.queryBasicMeta(uri)
                DroidDoctorEngine.diagnoseRomZip(
                    openStream = { container.fileRepository.openInputStream(uri) },
                    fileName = name,
                    fileSizeBytes = size
                )
            }
        }.onSuccess { report = it }
            .onFailure { errorMessage = it.message ?: "Diagnostic scan failed." }
        isLoading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "DroidDoctor",
            subtitle = report?.fileName ?: "ROM ZIP Diagnostics & Reports",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 6.dp, spacing.screenHorizontal, 24.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            item(key = "actions", contentType = "action_panel") {
                ForgixModuleActionPanel(
                    description = "Run streaming integrity, layout, Zip-Slip, boot.img header, and SHA-256 diagnostics on any ROM ZIP.",
                    primaryActions = buildList {
                        add(
                            ForgixModuleAction(
                                label = "Diagnose ROM ZIP",
                                icon = Icons.Outlined.Search,
                                primary = true,
                                onClick = { openLauncher.launch(arrayOf("*/*")) }
                            )
                        )
                        val currentRep = report
                        if (currentRep != null) {
                            add(
                                ForgixModuleAction(
                                    label = "Export Report",
                                    icon = Icons.Outlined.Save,
                                    onClick = {
                                        exportLauncher.launch("${currentRep.fileName.substringBeforeLast('.')}_doctor_report.md")
                                    }
                                )
                            )
                        }
                    },
                    secondaryActions = listOf(
                        ForgixModuleAction(
                            label = "Diagnose Folder",
                            icon = Icons.Outlined.FolderOpen,
                            onClick = { openFolderLauncher.launch(null) }
                        )
                    ),
                    capabilityNote = "Static diagnostics only • Never claims a ROM is safe to flash"
                )
            }

            if (isLoading) {
                item(key = "loading", contentType = "state") {
                    ForgixLoadingState("Running streaming ROM diagnostics…")
                }
            } else if (errorMessage != null) {
                item(key = "error", contentType = "state") {
                    ForgixErrorState("DroidDoctor error", errorMessage!!)
                }
            } else if (report != null) {
                val r = report!!
                item(key = "summary", contentType = "card") {
                    ForgixCard {
                        Text(r.detectedLayout, style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(6.dp))
                        ForgixMetricRow("File Size", Formatters.formatBytes(r.fileSizeBytes), monospaceValue = true)
                        ForgixMetricRow("Entries Scanned", r.entryCount.toString(), monospaceValue = true)
                        ForgixMetricRow("Errors / Warnings", "${r.errorCount} / ${r.warningCount}", monospaceValue = true)
                        ForgixMetricRow("SHA-256", r.sha256.take(24) + "…", monospaceValue = true)
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { exportLauncher.launch("${r.fileName.substringBeforeLast('.')}_doctor_report.md") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export Report")
                            }
                            OutlinedButton(onClick = {
                                ForgixActions.copyToClipboard(context, "Diagnostic report", DroidDoctorEngine.formatMarkdownReport(r))
                            }) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copy")
                            }
                        }
                    }
                }

                if (r.androidMetadata.isNotEmpty()) {
                    item(key = "ota_meta", contentType = "card") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ForgixSectionHeader("Android OTA Metadata")
                            ForgixCard {
                                r.androidMetadata.forEach { (k, v) ->
                                    ForgixMetricRow(k, v, monospaceValue = true)
                                }
                            }
                        }
                    }
                }

                item(key = "findings_hdr", contentType = "header") {
                    ForgixSectionHeader("Diagnostic Findings (${r.findings.size})")
                }
                items(r.findings, contentType = { "finding" }) { f ->
                    val (fg, bg) = when (f.severity) {
                        DiagnosticSeverity.ERROR -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
                        DiagnosticSeverity.WARNING -> sem.warning to sem.warningContainer
                        DiagnosticSeverity.INFO -> sem.info to sem.infoContainer
                        DiagnosticSeverity.UNSUPPORTED -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    ForgixCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(f.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Spacer(modifier = Modifier.width(8.dp))
                            ForgixStatusPill(f.severity.label, fg, bg)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(f.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        f.location?.let { loc ->
                            Text("Location: $loc", style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.primary)
                        }
                        f.evidence?.let { ev ->
                            Text("Evidence: $ev", style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        f.suggestion?.let { sug ->
                            Text("Next: $sug", style = MaterialTheme.typography.labelSmall, color = sem.info)
                        }
                    }
                }
            } else {
                item(key = "idle", contentType = "empty") {
                    ForgixEmptyState(
                        icon = Icons.Outlined.HealthAndSafety,
                        title = "Ready to diagnose a ROM package",
                        message = "Tap Diagnose ROM ZIP to inspect structure, Zip-Slip safety, OTA metadata, and embedded boot.img headers."
                    )
                }
            }
        }
    }
}
