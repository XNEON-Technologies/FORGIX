package com.xneon.forgix.ui.components

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xneon.forgix.BuildConfig
import com.xneon.forgix.core.data.ForgixDiagnosticsLog
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.BugReportDraft
import com.xneon.forgix.core.engine.ForgixBugReportBuilder
import com.xneon.forgix.ui.ForgixActions

@Composable
fun ForgixBugReportDialog(
    onDismiss: () -> Unit,
    initialTitle: String = "",
    initialActualBehavior: String = ""
) {
    val context = LocalContext.current
    val appVer = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) • ${BuildConfig.RELEASE_CHANNEL}"
    val androidVer = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"})"

    var title by remember { mutableStateOf(initialTitle) }
    var description by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf("1. \n2. \n3. ") }
    var expected by remember { mutableStateOf("") }
    var actual by remember { mutableStateOf(initialActualBehavior) }
    var includeLogs by remember { mutableStateOf(false) }

    val logsSnapshot = remember { ForgixDiagnosticsLog.snapshot() }
    val draft = BugReportDraft(
        title = title,
        description = description,
        stepsToReproduce = steps,
        expectedBehavior = expected,
        actualBehavior = actual,
        appVersion = appVer,
        androidVersion = androidVer,
        deviceInfo = deviceInfo,
        includeLogs = includeLogs,
        diagnosticLogs = logsSnapshot
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Report a Bug on GitHub") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Opens github.com/XNEON-Technologies/FORGIX/issues/new in your browser with the template pre-filled. GitHub sign-in may be required to submit. Nothing is uploaded automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Bug title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = steps,
                    onValueChange = { steps = it },
                    label = { Text("Steps to reproduce") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = expected,
                    onValueChange = { expected = it },
                    label = { Text("Expected behaviour") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = actual,
                    onValueChange = { actual = it },
                    label = { Text("Actual behaviour") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                ForgixCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    ForgixMetricRow("FORGIX Version", BuildConfig.VERSION_NAME, monospaceValue = true)
                    ForgixMetricRow("Android", androidVer, monospaceValue = true)
                    ForgixMetricRow("Device", deviceInfo, monospaceValue = true)
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Include sanitized diagnostic logs", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (logsSnapshot.isEmpty()) "No error events recorded in current session."
                            else "${logsSnapshot.size} event(s) — URIs & paths stripped before review.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = includeLogs && logsSnapshot.isNotEmpty(),
                        enabled = logsSnapshot.isNotEmpty(),
                        onCheckedChange = { includeLogs = it }
                    )
                }

                if (includeLogs && logsSnapshot.isNotEmpty()) {
                    ForgixCard(containerColor = ForgixThemeTokens.semantic.codeSurface) {
                        Text(
                            logsSnapshot.takeLast(8).joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val url = ForgixBugReportBuilder.buildGitHubIssueUrl(draft)
                    ForgixActions.openExternalUrl(context, url)
                    onDismiss()
                }
            ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Open GitHub")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = {
                        val md = "# ${draft.title.ifBlank { "Bug Report" }}\n\n${ForgixBugReportBuilder.formatMarkdownBody(draft)}"
                        ForgixActions.copyToClipboard(context, "Bug report", md)
                    }
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy")
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
