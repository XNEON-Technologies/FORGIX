package com.xneon.forgix.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.designsystem.ForgixModuleTopBar
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.DroidTerminalEngine
import com.xneon.forgix.core.engine.TerminalEnvSnapshot
import com.xneon.forgix.core.engine.TerminalFileHandle
import com.xneon.forgix.core.model.TerminalEntry
import com.xneon.forgix.core.model.WorkspaceRecord
import com.xneon.forgix.ui.ForgixActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private val quickTerminalCmds = listOf("help", "ls", "pwd", "df", "uname", "history", "about")

@Composable
fun DroidTerminalScreen(
    container: ForgixContainer,
    workspaces: List<WorkspaceRecord>,
    lastWorkspaceId: String?,
    onBack: () -> Unit,
    onOpenWorkspace: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val spacing = ForgixThemeTokens.spacing
    val listState = rememberLazyListState()

    val activeWorkspace = remember(workspaces, lastWorkspaceId) {
        workspaces.firstOrNull { it.id == lastWorkspaceId } ?: workspaces.firstOrNull()
    }
    val sysSnap = remember { container.systemInfo.collectSystemSnapshot() }

    var input by remember { mutableStateOf("") }
    var isRunning by remember { mutableStateOf(false) }
    val history = remember { mutableStateListOf<String>() }
    val entries = remember {
        mutableStateListOf(
            TerminalEntry(
                id = UUID.randomUUID().toString(),
                command = "banner",
                output = "XNEON FORGIX DroidTerminal — controlled non-root environment.\n" +
                    "Privileged commands (su, sudo, dd, fastboot, flash, rm, chmod) are blocked.\n" +
                    "Workspace: ${activeWorkspace?.name ?: "None linked (tap folder icon to link)"}\n" +
                    "Type \"help\" for available commands.",
                isError = false,
                timestampMillis = System.currentTimeMillis()
            )
        )
    }

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) listState.animateScrollToItem(entries.lastIndex)
    }

    fun runCommand(cmdText: String) {
        val clean = cmdText.trim()
        if (clean.isEmpty() || isRunning) return
        input = ""
        history += clean
        isRunning = true
        scope.launch {
            val env = TerminalEnvSnapshot(
                workspaceLabel = activeWorkspace?.let { "${it.name} (${it.treeDisplayLabel})" },
                androidVersion = sysSnap.androidVersion,
                abi = sysSnap.primaryAbi,
                device = "${sysSnap.manufacturer} ${sysSnap.model}",
                availableStorageBytes = sysSnap.availableStorageBytes,
                totalStorageBytes = sysSnap.totalStorageBytes,
                appVersion = sysSnap.appVersionName
            )
            val result = withContext(Dispatchers.IO) {
                val handles = activeWorkspace?.let { ws ->
                    runCatching {
                        val tree = Uri.parse(ws.treeUriString)
                        val rootDoc = container.fileRepository.treeRootDocumentUri(tree)
                        container.fileRepository.listChildrenFromDocument(tree, rootDoc).map { entry ->
                            TerminalFileHandle(
                                name = entry.name,
                                isDirectory = entry.isDirectory,
                                sizeBytes = entry.sizeBytes,
                                lastModifiedMillis = entry.lastModifiedMillis,
                                openInput = { container.fileRepository.openInputStream(Uri.parse(entry.uriString)) }
                            )
                        }
                    }.getOrDefault(emptyList())
                }.orEmpty()
                DroidTerminalEngine.execute(clean, env, handles, history.toList())
            }
            if (result.clearRequested) {
                entries.clear()
            } else {
                entries += TerminalEntry(
                    id = UUID.randomUUID().toString(),
                    command = clean,
                    output = result.output,
                    isError = result.isError,
                    timestampMillis = System.currentTimeMillis()
                )
            }
            isRunning = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ForgixModuleTopBar(
            title = "DroidTerminal",
            subtitle = activeWorkspace?.let { "Workspace: ${it.name} (non-root)" } ?: "Non-root controlled environment",
            onBack = onBack,
            actions = {
                IconButton(onClick = onOpenWorkspace) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = "Manage workspaces")
                }
                IconButton(onClick = {
                    val transcript = entries.joinToString("\n\n") { "$ ${it.command}\n${it.output}" }
                    ForgixActions.copyToClipboard(context, "Terminal output", transcript)
                }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy terminal output")
                }
                IconButton(onClick = { entries.clear() }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear terminal")
                }
            }
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(quickTerminalCmds) { cmd ->
                AssistChip(onClick = { runCommand(cmd) }, label = { Text(cmd) })
            }
            if (activeWorkspace == null) {
                item(key = "link_ws") {
                    AssistChip(onClick = onOpenWorkspace, label = { Text("Link Workspace") })
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = 6.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(ForgixThemeTokens.semantic.codeSurface)
                .padding(12.dp)
        ) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(entries, key = { it.id }) { item ->
                    Column {
                        if (item.command != "banner") {
                            Text(
                                text = "forgix> ${item.command}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = ForgixThemeTokens.monoFamily,
                                    fontSize = 12.sp
                                ),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                        }
                        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            Text(
                                text = item.output,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = ForgixThemeTokens.monoFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.5.sp
                                ),
                                color = if (item.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Enter command (help, ls, hash file)…") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { runCommand(input) }),
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(enabled = input.isNotBlank() && !isRunning, onClick = { runCommand(input) }) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Execute command")
            }
        }
    }
}
