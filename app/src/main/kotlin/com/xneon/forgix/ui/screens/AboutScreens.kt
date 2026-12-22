package com.xneon.forgix.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xneon.forgix.BuildConfig
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixLogo
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.ui.ForgixActions
import com.xneon.forgix.ui.components.ForgixBugReportDialog

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit
) {
    val context = LocalContext.current
    val spacing = ForgixThemeTokens.spacing
    var showLicenseDialog by remember { mutableStateOf(false) }
    var showBugReportDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = spacing.screenHorizontal,
            end = spacing.screenHorizontal,
            top = 8.dp,
            bottom = 32.dp
        ),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                Text("About FORGIX", style = MaterialTheme.typography.headlineSmall)
            }
        }

        item {
            ForgixCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ForgixLogo(size = 84.dp)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "XNEON FORGIX",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Engineer Without Limits.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Developed By Shivansh Ranjan Tripathi",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "An XNEON Technologies Product.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        item {
            ForgixSectionHeader(title = "About")
            Spacer(modifier = Modifier.height(6.dp))
            ForgixCard {
                Text(
                    text = "XNEON FORGIX is an Android Engineering Toolkit developed to make Android firmware analysis, ROM engineering and development workflows more accessible directly from Android devices.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Built with a modular architecture, FORGIX aims to bring practical engineering utilities into one unified Android application.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "An independent product of XNEON Technologies.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        item {
            ForgixSectionHeader(title = "Product Details")
            Spacer(modifier = Modifier.height(6.dp))
            ForgixCard {
                ForgixMetricRow("Product", "XNEON FORGIX")
                ForgixMetricRow("Product Type", "Android Engineering Toolkit")
                ForgixMetricRow("Developer", "Shivansh Ranjan Tripathi")
                ForgixMetricRow("Organization", "XNEON Technologies")
                ForgixMetricRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", monospaceValue = true)
                ForgixMetricRow("Release Channel", BuildConfig.RELEASE_CHANNEL)
                ForgixMetricRow("License", "GNU General Public License v3.0")
                ForgixMetricRow("Application ID", "com.xneon.forgix", monospaceValue = true)
            }
        }

        item {
            ForgixSectionHeader(title = "Official Links & Licensing")
            Spacer(modifier = Modifier.height(6.dp))
            ForgixCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { ForgixActions.openExternalUrl(context, "https://xneon.store") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Official Website • xneon.store")
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                    }
                    OutlinedButton(
                        onClick = { ForgixActions.openExternalUrl(context, "https://github.com/XNEON-Technologies/FORGIX") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("GitHub • XNEON-Technologies/FORGIX")
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                    }
                    OutlinedButton(
                        onClick = { showBugReportDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Report a Bug on GitHub")
                    }
                    OutlinedButton(
                        onClick = { showLicenseDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("License Information (GPLv3)")
                    }
                    OutlinedButton(
                        onClick = onOpenLicenses,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open-Source Acknowledgements")
                    }
                }
            }
        }
    }

    if (showLicenseDialog) {
        AlertDialog(
            onDismissRequest = { showLicenseDialog = false },
            title = { Text("GNU General Public License v3.0") },
            text = {
                Text(
                    "XNEON FORGIX is free software licensed under the GNU General Public License v3.0 (GPL-3.0). You may run, study, share, and modify the software under the terms of the GPLv3. The full license text is included in the repository LICENSE file.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = {
                    showLicenseDialog = false
                    ForgixActions.openExternalUrl(context, "https://github.com/XNEON-Technologies/FORGIX/blob/main/LICENSE")
                }) { Text("View Full LICENSE") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showLicenseDialog = false }) { Text("Close") }
            }
        )
    }

    if (showBugReportDialog) {
        ForgixBugReportDialog(onDismiss = { showBugReportDialog = false })
    }
}

private data class LibraryNotice(val name: String, val license: String, val purpose: String)

private val openSourceLibraries = listOf(
    LibraryNotice("Kotlin & Kotlinx Coroutines / Serialization", "Apache 2.0", "Language runtime, structured concurrency, JSON parsing."),
    LibraryNotice("Jetpack Compose & Material 3", "Apache 2.0", "Declarative Android UI toolkit and Material Design 3 components."),
    LibraryNotice("AndroidX Navigation Compose", "Apache 2.0", "Single-activity screen routing and back stack preservation."),
    LibraryNotice("AndroidX Lifecycle & Activity Compose", "Apache 2.0", "Lifecycle-aware state collection and edge-to-edge integration."),
    LibraryNotice("AndroidX DataStore Preferences", "Apache 2.0", "Persistent typed settings storage."),
    LibraryNotice("AndroidX Room", "Apache 2.0", "Local SQLite persistence for tasks, recent files, and workspaces."),
    LibraryNotice("AndroidX WorkManager", "Apache 2.0", "Background scheduling for automatic temp-file cleanup."),
    LibraryNotice("AndroidX DocumentFile & Core KTX", "Apache 2.0", "Storage Access Framework utilities and Android platform extensions."),
    LibraryNotice("Apache Commons Compress (1.27.1)", "Apache 2.0", "Streaming archive browsing, extraction, and ZIP creation."),
    LibraryNotice("XZ for Java (1.10)", "Public Domain / 0BSD", "XZ and 7-Zip LZMA2 decompression backend."),
    LibraryNotice("Google Brotli Decoder (0.1.2)", "MIT", "Pure-Java Brotli stream decompression."),
    LibraryNotice("zstd-jni (1.5.6-6)", "BSD 2-Clause", "Zstandard native compression/decompression binding for ARM64."),
    LibraryNotice("JUnit 4", "EPL 1.0", "JVM unit testing framework.")
)

@Composable
fun OpenSourceLicensesScreen(onBack: () -> Unit) {
    val spacing = ForgixThemeTokens.spacing
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.screenHorizontal, 8.dp, spacing.screenHorizontal, 24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                Text("Open-Source Acknowledgements", style = MaterialTheme.typography.titleLarge)
            }
        }
        items(openSourceLibraries) { lib ->
            ForgixCard {
                Text(lib.name, style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    lib.license,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(lib.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
