package com.xneon.forgix.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.xneon.forgix.core.designsystem.ForgixConfirmDialog
import com.xneon.forgix.core.designsystem.ForgixEmptyState
import com.xneon.forgix.core.designsystem.ForgixErrorState
import com.xneon.forgix.core.designsystem.ForgixLoadingState
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.FileEntry
import com.xneon.forgix.core.model.FileSortField
import com.xneon.forgix.core.model.FileSortOption
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.ui.ForgixActions
import kotlinx.coroutines.launch

private data class DirFrame(val docUri: Uri, val label: String)

private sealed interface PendingClipboard {
    data class Copy(val entries: List<FileEntry>) : PendingClipboard
    data class Move(val entries: List<FileEntry>) : PendingClipboard
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileManagerScreen(
    container: ForgixContainer,
    settings: ForgixSettings,
    initialTreeUri: String?,
    onBack: () -> Unit,
    onOpenInspector: (String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing

    var treeRootUri by remember(initialTreeUri) {
        mutableStateOf(
            initialTreeUri?.let { Uri.parse(it) }
                ?: container.fileRepository.persistedTreeUris().firstOrNull()
        )
    }

    val dirStack = remember { mutableStateListOf<DirFrame>() }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var searchQuery by remember { mutableStateOf("") }
    var sortOption by remember { mutableStateOf(FileSortOption()) }
    var showSortMenu by remember { mutableStateOf(false) }

    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clipboard by remember { mutableStateOf<PendingClipboard?>(null) }

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteTargets by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var infoTarget by remember { mutableStateOf<FileEntry?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            container.fileRepository.persistTreePermission(uri)
            treeRootUri = uri
            dirStack.clear()
            selectedUris = emptySet()
            reloadNonce++
        }
    }

    LaunchedEffect(treeRootUri) {
        val root = treeRootUri
        if (root != null && dirStack.isEmpty()) {
            val label = container.fileRepository.describeTreeLabel(root)
            dirStack += DirFrame(container.fileRepository.treeRootDocumentUri(root), label)
        }
    }

    LaunchedEffect(treeRootUri, dirStack.size, reloadNonce) {
        val root = treeRootUri ?: return@LaunchedEffect
        val current = dirStack.lastOrNull() ?: return@LaunchedEffect
        isLoading = true
        errorMessage = null
        runCatching {
            container.fileRepository.listChildrenFromDocument(root, current.docUri)
        }.onSuccess {
            entries = it
        }.onFailure {
            errorMessage = it.message ?: "Unable to browse directory."
        }
        isLoading = false
    }

    val displayed = remember(entries, searchQuery, sortOption) {
        val filtered = if (searchQuery.isBlank()) {
            entries
        } else {
            val q = searchQuery.trim().lowercase()
            entries.filter { it.name.lowercase().contains(q) }
        }
        val comparator = when (sortOption.field) {
            FileSortField.NAME -> compareBy<FileEntry> { it.name.lowercase() }
            FileSortField.SIZE -> compareBy<FileEntry> { it.sizeBytes }
            FileSortField.DATE -> compareBy<FileEntry> { it.lastModifiedMillis }
        }
        val oriented = if (sortOption.ascending) comparator else comparator.reversed()
        filtered.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.then(oriented))
    }

    fun executeDelete(targets: List<FileEntry>) {
        scope.launch {
            var deleted = 0
            var failed = 0
            targets.forEach { entry ->
                val ok = runCatching { container.fileRepository.deleteDocument(Uri.parse(entry.uriString)) }
                    .getOrDefault(false)
                if (ok) deleted++ else failed++
            }
            Toast.makeText(
                context,
                if (failed == 0) "Deleted $deleted item(s)." else "Deleted $deleted, failed $failed.",
                Toast.LENGTH_SHORT
            ).show()
            selectedUris = emptySet()
            reloadNonce++
        }
    }

    fun pasteIntoCurrentDir() {
        val clip = clipboard ?: return
        val root = treeRootUri ?: return
        val destFrame = dirStack.lastOrNull() ?: return
        val itemsToProcess = when (clip) {
            is PendingClipboard.Copy -> clip.entries
            is PendingClipboard.Move -> clip.entries
        }
        val isMove = clip is PendingClipboard.Move
        if (isMove && settings.preserveOriginalFiles) {
            Toast.makeText(
                context,
                "Preserve Original Files is enabled in Processing Settings — disable it to move/delete sources, or use Copy.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        itemsToProcess.forEach { entry ->
            container.taskManager.submit(
                name = if (isMove) "Move File" else "Copy File",
                inputLabel = entry.name,
                outputLocation = destFrame.label,
                totalBytes = entry.sizeBytes.takeIf { it > 0L }
            ) { ctx ->
                container.fileRepository.copyFileToDirectory(
                    sourceUri = Uri.parse(entry.uriString),
                    sourceName = entry.name,
                    targetParentDocUri = destFrame.docUri,
                    targetTreeRootUri = root,
                    verifySize = settings.verifyOutputs
                ) { copied, total ->
                    ctx.reportProgress(copied, total)
                }
                if (isMove) {
                    val deleted = container.fileRepository.deleteDocument(Uri.parse(entry.uriString))
                    if (!deleted) {
                        "Copied safely, but provider did not remove original."
                    } else {
                        "Moved to ${destFrame.label}"
                    }
                } else {
                    "Copied to ${destFrame.label}"
                }
            }
        }
        clipboard = null
        selectedUris = emptySet()
        Toast.makeText(context, "Queued ${itemsToProcess.size} file operation(s) in Activity.", Toast.LENGTH_SHORT).show()
        reloadNonce++
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header bar (switches to selection bar when multi-selecting)
        if (selectedUris.isNotEmpty()) {
            val selectedEntries = entries.filter { it.uriString in selectedUris }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { selectedUris = emptySet() }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                }
                Text(
                    "${selectedEntries.size} selected",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        clipboard = PendingClipboard.Copy(selectedEntries.filter { !it.isDirectory })
                        selectedUris = emptySet()
                        Toast.makeText(context, "Ready to copy — open destination folder and tap Paste.", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy selected files")
                }
                IconButton(
                    onClick = {
                        clipboard = PendingClipboard.Move(selectedEntries.filter { !it.isDirectory })
                        selectedUris = emptySet()
                        Toast.makeText(context, "Ready to move — open destination folder and tap Paste.", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = "Move selected files")
                }
                IconButton(
                    onClick = {
                        if (settings.confirmDestructiveOperations) {
                            deleteTargets = selectedEntries
                        } else {
                            executeDelete(selectedEntries)
                        }
                    }
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete selected")
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (dirStack.size > 1) {
                            dirStack.removeAt(dirStack.lastIndex)
                        } else {
                            onBack()
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = dirStack.lastOrNull()?.label ?: "File Manager",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (dirStack.size > 1) dirStack.joinToString(" / ") { it.label } else "Scoped Storage (SAF)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (treeRootUri != null) {
                    IconButton(onClick = { showCreateFolderDialog = true }) {
                        Icon(Icons.Outlined.CreateNewFolder, contentDescription = "Create folder")
                    }
                    Box {
                        IconButton(onClick = { showSortMenu = true }) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "Sort")
                        }
                        DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                            FileSortField.entries.forEach { field ->
                                DropdownMenuItem(
                                    text = {
                                        val dirArrow = if (sortOption.field == field) {
                                            if (sortOption.ascending) " (Asc)" else " (Desc)"
                                        } else ""
                                        Text("${field.label}$dirArrow")
                                    },
                                    onClick = {
                                        sortOption = if (sortOption.field == field) {
                                            sortOption.copy(ascending = !sortOption.ascending)
                                        } else {
                                            FileSortOption(field = field, ascending = true)
                                        }
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                    IconButton(onClick = { reloadNonce++ }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
                IconButton(onClick = { folderPicker.launch(null) }) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = "Choose SAF folder")
                }
            }
        }

        if (clipboard != null) {
            ForgixCard(
                modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = 4.dp),
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val count = when (val c = clipboard) {
                        is PendingClipboard.Copy -> c.entries.size
                        is PendingClipboard.Move -> c.entries.size
                        null -> 0
                    }
                    val mode = if (clipboard is PendingClipboard.Move) "Move" else "Copy"
                    Text(
                        "$mode $count file(s) here?",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Row {
                        TextButton(onClick = { clipboard = null }) { Text("Cancel") }
                        Button(onClick = { pasteIntoCurrentDir() }) { Text("Paste") }
                    }
                }
            }
        }

        if (treeRootUri == null) {
            Box(modifier = Modifier.padding(spacing.screenHorizontal, 16.dp)) {
                ForgixEmptyState(
                    icon = Icons.Outlined.FolderOpen,
                    title = "Select a folder to browse",
                    message = "XNEON FORGIX uses Android Storage Access Framework (SAF) and never requests unrestricted filesystem access.",
                    actionLabel = "Select Folder",
                    onActionClick = { folderPicker.launch(null) }
                )
            }
        } else {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Filter current directory…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal, vertical = 6.dp)
            )

            when {
                isLoading -> ForgixLoadingState("Listing directory…")
                errorMessage != null -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 12.dp)) {
                    ForgixErrorState(
                        title = "Directory error",
                        message = errorMessage!!,
                        retryLabel = "Retry",
                        onRetry = { reloadNonce++ }
                    )
                }
                displayed.isEmpty() -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 16.dp)) {
                    ForgixEmptyState(
                        icon = Icons.Outlined.Folder,
                        title = if (searchQuery.isBlank()) "Folder is empty" else "No matching items",
                        message = if (searchQuery.isBlank()) "Create a folder or switch directories using the folder icon above." else "Try a different filter query."
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.screenHorizontal,
                        end = spacing.screenHorizontal,
                        top = 4.dp,
                        bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(displayed, key = { it.uriString }) { entry ->
                        val isSelected = entry.uriString in selectedUris
                        var menuExpanded by remember { mutableStateOf(false) }

                        ForgixCard(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (selectedUris.isNotEmpty()) {
                                        selectedUris = if (isSelected) selectedUris - entry.uriString else selectedUris + entry.uriString
                                    } else if (entry.isDirectory) {
                                        dirStack += DirFrame(Uri.parse(entry.uriString), entry.name)
                                    } else {
                                        ForgixActions.recordAndOpenPickedFile(
                                            scope = scope,
                                            container = container,
                                            uri = Uri.parse(entry.uriString),
                                            recentFilesLimit = settings.recentFilesLimit
                                        ) { uriStr ->
                                            ForgixActions.openFileRespectingPreference(
                                                context = context,
                                                uriString = uriStr,
                                                mimeType = entry.mimeType,
                                                settings = settings,
                                                onNavigateInspector = onOpenInspector
                                            )
                                        }
                                    }
                                },
                                onLongClick = {
                                    selectedUris = if (isSelected) selectedUris - entry.uriString else selectedUris + entry.uriString
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (selectedUris.isNotEmpty()) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { checked ->
                                            selectedUris = if (checked) selectedUris + entry.uriString else selectedUris - entry.uriString
                                        }
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                                        contentDescription = null,
                                        tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val metaLine = if (entry.isDirectory) {
                                        "Folder • ${Formatters.formatTimestampShort(entry.lastModifiedMillis)}"
                                    } else {
                                        "${Formatters.formatBytes(entry.sizeBytes)} • ${Formatters.formatTimestampShort(entry.lastModifiedMillis)}"
                                    }
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(Icons.Outlined.MoreVert, contentDescription = "Item actions")
                                    }
                                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                        if (!entry.isDirectory) {
                                            DropdownMenuItem(
                                                text = { Text("Inspect Header") },
                                                onClick = {
                                                    menuExpanded = false
                                                    onOpenInspector(entry.uriString, "overview")
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Open in Hex Viewer") },
                                                onClick = {
                                                    menuExpanded = false
                                                    onOpenInspector(entry.uriString, "hex")
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Compute SHA-256") },
                                                onClick = {
                                                    menuExpanded = false
                                                    ForgixActions.startSha256Task(container, entry.uriString, entry.name, entry.sizeBytes)
                                                    Toast.makeText(context, "SHA-256 task queued in Activity.", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Copy") },
                                                onClick = {
                                                    menuExpanded = false
                                                    clipboard = PendingClipboard.Copy(listOf(entry))
                                                    Toast.makeText(context, "Open target folder and tap Paste.", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Move") },
                                                onClick = {
                                                    menuExpanded = false
                                                    clipboard = PendingClipboard.Move(listOf(entry))
                                                    Toast.makeText(context, "Open target folder and tap Paste.", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Properties") },
                                            onClick = {
                                                menuExpanded = false
                                                infoTarget = entry
                                            }
                                        )
                                        if (entry.canWrite) {
                                            DropdownMenuItem(
                                                text = { Text("Rename") },
                                                leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    renameTarget = entry
                                                    renameValue = entry.name
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete") },
                                                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    if (settings.confirmDestructiveOperations) {
                                                        deleteTargets = listOf(entry)
                                                    } else {
                                                        executeDelete(listOf(entry))
                                                    }
                                                }
                                            )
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

    if (showCreateFolderDialog && dirStack.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = { Text("Create Folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = newFolderName.isNotBlank(),
                    onClick = {
                        val parent = dirStack.last().docUri
                        val name = newFolderName
                        showCreateFolderDialog = false
                        newFolderName = ""
                        scope.launch {
                            runCatching { container.fileRepository.createFolder(parent, name) }
                                .onSuccess { reloadNonce++ }
                                .onFailure {
                                    Toast.makeText(context, it.message ?: "Failed to create folder.", Toast.LENGTH_SHORT).show()
                                }
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = renameValue.isNotBlank(),
                    onClick = {
                        val newName = renameValue
                        renameTarget = null
                        scope.launch {
                            runCatching { container.fileRepository.renameDocument(Uri.parse(target.uriString), newName) }
                                .onSuccess { reloadNonce++ }
                                .onFailure {
                                    Toast.makeText(context, it.message ?: "Rename failed.", Toast.LENGTH_SHORT).show()
                                }
                        }
                    }
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (deleteTargets.isNotEmpty()) {
        ForgixConfirmDialog(
            title = "Delete ${deleteTargets.size} item(s)?",
            message = "This permanently removes the selected item(s) through your storage provider and cannot be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                val batch = deleteTargets
                deleteTargets = emptyList()
                executeDelete(batch)
            },
            onDismiss = { deleteTargets = emptyList() }
        )
    }

    infoTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = { infoTarget = null },
            title = { Text(entry.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Type: ${if (entry.isDirectory) "Directory" else (entry.mimeType ?: "Binary / Unknown")}", style = MaterialTheme.typography.bodySmall)
                    if (!entry.isDirectory) {
                        Text("Size: ${Formatters.formatBytes(entry.sizeBytes)} (${entry.sizeBytes} bytes)", style = MaterialTheme.typography.bodySmall)
                        Text("Extension: ${if (entry.extension.isEmpty()) "None" else ".${entry.extension}"}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Modified: ${Formatters.formatTimestamp(entry.lastModifiedMillis)}", style = MaterialTheme.typography.bodySmall)
                    Text("Writable: ${if (entry.canWrite) "Yes" else "Read-only"}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = { infoTarget = null }) { Text("Close") }
            }
        )
    }
}
