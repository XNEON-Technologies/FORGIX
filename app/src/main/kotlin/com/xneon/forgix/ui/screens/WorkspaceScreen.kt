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
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.xneon.forgix.core.data.WorkspaceEntity
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixConfirmDialog
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixModuleAction
import com.xneon.forgix.core.designsystem.ForgixModuleActionPanel
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.StorageSnapshot
import com.xneon.forgix.core.model.WorkspaceRecord
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun WorkspaceScreen(
    container: ForgixContainer,
    workspaces: List<WorkspaceRecord>,
    lastWorkspaceId: String?,
    storageSnapshot: StorageSnapshot,
    onOpenWorkspaceFiles: (WorkspaceRecord) -> Unit,
    onOpenFileManager: () -> Unit,
    onOpenRomEngineering: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing

    var pendingTreeUri by remember { mutableStateOf<Uri?>(null) }
    var newWsName by remember { mutableStateOf("") }
    var newWsDescription by remember { mutableStateOf("") }
    var workspaceToRemove by remember { mutableStateOf<WorkspaceRecord?>(null) }
    var workspaceToEdit by remember { mutableStateOf<WorkspaceRecord?>(null) }
    var editWsName by remember { mutableStateOf("") }
    var editWsDesc by remember { mutableStateOf("") }
    var exportTargetWs by remember { mutableStateOf<WorkspaceRecord?>(null) }
    var importTargetWs by remember { mutableStateOf<WorkspaceRecord?>(null) }

    val exportManifestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { destUri ->
        val ws = exportTargetWs ?: return@rememberLauncherForActivityResult
        exportTargetWs = null
        if (destUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = """
                    {
                      "product": "XNEON FORGIX",
                      "workspaceId": "${ws.id}",
                      "name": "${ws.name.replace("\"", "\\\"")}",
                      "description": "${ws.description.replace("\"", "\\\"")}",
                      "folderLabel": "${ws.treeDisplayLabel.replace("\"", "\\\"")}",
                      "createdAtMillis": ${ws.createdAtMillis},
                      "lastOpenedMillis": ${ws.lastOpenedMillis}
                    }
                """.trimIndent()
                container.fileRepository.openOutputStream(destUri).use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Project manifest exported.", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { srcUri ->
        val ws = importTargetWs ?: return@rememberLauncherForActivityResult
        importTargetWs = null
        if (srcUri == null) return@rememberLauncherForActivityResult
        container.fileRepository.persistDocumentPermission(srcUri)
        val (srcName, srcSize) = container.fileRepository.queryBasicMeta(srcUri)
        val treeUri = Uri.parse(ws.treeUriString)
        val rootDoc = container.fileRepository.treeRootDocumentUri(treeUri)
        container.taskManager.submit(
            name = "Import to ${ws.name}",
            inputLabel = srcName,
            outputLocation = ws.treeDisplayLabel,
            totalBytes = srcSize.takeIf { it > 0L }
        ) { ctx ->
            container.fileRepository.copyFileToDirectory(
                sourceUri = srcUri,
                sourceName = srcName,
                targetParentDocUri = rootDoc,
                targetTreeRootUri = treeUri,
                verifySize = true
            ) { copied, total -> ctx.reportProgress(copied, total) }
            "Imported $srcName to ${ws.name}"
        }
        Toast.makeText(context, "Import queued in Activity.", Toast.LENGTH_SHORT).show()
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            container.fileRepository.persistTreePermission(uri)
            pendingTreeUri = uri
            newWsName = container.fileRepository.describeTreeLabel(uri)
            newWsDescription = ""
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = 12.dp,
            bottom = 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item(key = "ws_header", contentType = "header") {
            Column {
                Text("ROMWorkspace", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Manage scoped-storage engineering project folders.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "ws_actions", contentType = "action_panel") {
            ForgixModuleActionPanel(
                description = "Create a workspace from any SAF folder, browse files, or import/export project metadata directly.",
                primaryActions = listOf(
                    ForgixModuleAction(
                        label = "New Workspace",
                        icon = Icons.Outlined.Add,
                        primary = true,
                        onClick = { folderPicker.launch(null) }
                    ),
                    ForgixModuleAction(
                        label = "File Manager",
                        icon = Icons.Outlined.FolderOpen,
                        onClick = onOpenFileManager
                    )
                ),
                secondaryActions = listOf(
                    ForgixModuleAction(
                        label = "ROM Modifier & Porting",
                        icon = Icons.Outlined.CompareArrows,
                        onClick = onOpenRomEngineering
                    )
                ),
                capabilityNote = "Scoped-storage SAF folders • Removing a project never deletes files on disk"
            )
        }

        item(key = "ws_storage", contentType = "card") {
            ForgixCard {
                ForgixMetricRow("Linked Workspaces", workspaces.size.toString(), monospaceValue = true)
                ForgixMetricRow("Device Available", Formatters.formatBytes(storageSnapshot.deviceAvailableBytes), monospaceValue = true)
                ForgixMetricRow(
                    "FORGIX Cache / Temp",
                    "${Formatters.formatBytes(storageSnapshot.cacheBytes)} / ${Formatters.formatBytes(storageSnapshot.tempBytes)}",
                    monospaceValue = true
                )
            }
        }

        item(key = "ws_list_hdr", contentType = "header") {
            ForgixSectionHeader(title = "Projects (${workspaces.size})")
        }

        if (workspaces.isEmpty()) {
            item(key = "ws_empty", contentType = "empty") {
                ForgixEmptyState(
                    icon = Icons.Outlined.Workspaces,
                    title = "No workspaces created",
                    message = "Tap New Workspace above to link a folder via Android Storage Access Framework."
                )
            }
        } else {
            items(workspaces, key = { it.id }, contentType = { "workspace" }) { ws ->
                val isLast = ws.id == lastWorkspaceId
                ForgixCard(onClick = { onOpenWorkspaceFiles(ws) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isLast) "${ws.name} (Last Opened)" else ws.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (ws.description.isNotBlank()) {
                                Text(
                                    text = ws.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${ws.treeDisplayLabel} • Updated ${Formatters.formatTimestampShort(ws.lastOpenedMillis)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                importTargetWs = ws
                                importFileLauncher.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Import", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                workspaceToEdit = ws
                                editWsName = ws.name
                                editWsDesc = ws.description
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Edit", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = {
                            exportTargetWs = ws
                            exportManifestLauncher.launch("${ws.name.replace(' ', '_')}_forgix_workspace.json")
                        }) {
                            Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Export JSON")
                        }
                        TextButton(onClick = { workspaceToRemove = ws }) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    pendingTreeUri?.let { treeUri ->
        AlertDialog(
            onDismissRequest = { pendingTreeUri = null },
            title = { Text("Create Workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Folder: ${container.fileRepository.describeTreeLabel(treeUri)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newWsName,
                        onValueChange = { newWsName = it },
                        label = { Text("Workspace name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newWsDescription,
                        onValueChange = { newWsDescription = it },
                        label = { Text("Description / notes (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = newWsName.isNotBlank(),
                    onClick = {
                        val now = System.currentTimeMillis()
                        val record = WorkspaceRecord(
                            id = UUID.randomUUID().toString(),
                            name = newWsName.trim(),
                            description = newWsDescription.trim(),
                            treeUriString = treeUri.toString(),
                            treeDisplayLabel = container.fileRepository.describeTreeLabel(treeUri),
                            createdAtMillis = now,
                            lastOpenedMillis = now
                        )
                        pendingTreeUri = null
                        scope.launch {
                            container.database.workspaceDao().upsert(WorkspaceEntity.fromDomain(record))
                            container.preferences.setLastWorkspaceId(record.id)
                            Toast.makeText(context, "Workspace created.", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { pendingTreeUri = null }) { Text("Cancel") }
            }
        )
    }

    workspaceToEdit?.let { ws ->
        AlertDialog(
            onDismissRequest = { workspaceToEdit = null },
            title = { Text("Edit Workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editWsName,
                        onValueChange = { editWsName = it },
                        label = { Text("Workspace name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editWsDesc,
                        onValueChange = { editWsDesc = it },
                        label = { Text("Description / notes") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = editWsName.isNotBlank(),
                    onClick = {
                        val updated = ws.copy(
                            name = editWsName.trim(),
                            description = editWsDesc.trim(),
                            lastOpenedMillis = System.currentTimeMillis()
                        )
                        workspaceToEdit = null
                        scope.launch {
                            container.database.workspaceDao().upsert(WorkspaceEntity.fromDomain(updated))
                            Toast.makeText(context, "Workspace updated.", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { workspaceToEdit = null }) { Text("Cancel") }
            }
        )
    }

    workspaceToRemove?.let { ws ->
        ForgixConfirmDialog(
            title = "Remove \"${ws.name}\"?",
            message = "This only removes the workspace reference from XNEON FORGIX. Your actual files and folders are never deleted.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                workspaceToRemove = null
                scope.launch {
                    container.database.workspaceDao().deleteById(ws.id)
                }
            },
            onDismiss = { workspaceToRemove = null }
        )
    }
}
