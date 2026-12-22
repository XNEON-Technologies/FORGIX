package com.xneon.forgix.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xneon.forgix.BuildConfig
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.data.GitHubUpdateChecker
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixConfirmDialog
import com.xneon.forgix.core.designsystem.ForgixLogo
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixStatusPill
import com.xneon.forgix.core.designsystem.ForgixTheme
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.designsystem.accentPaletteFor
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.AccentColor
import com.xneon.forgix.core.model.FileOpenBehavior
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.InterfaceDensity
import com.xneon.forgix.core.model.SettingsSection
import com.xneon.forgix.core.model.StartupScreen
import com.xneon.forgix.core.model.StorageSnapshot
import com.xneon.forgix.core.model.ThemeMode
import com.xneon.forgix.core.model.UpdateCheckResult
import com.xneon.forgix.ui.ForgixActions
import com.xneon.forgix.ui.components.ForgixBugReportDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    settings: ForgixSettings,
    onOpenSection: (SettingsSection) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenHelp: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    var showBugReportDialog by remember { mutableStateOf(false) }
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
        item {
            Column {
                Text("Settings", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Preferences persist locally via Jetpack DataStore.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(SettingsSection.entries) { section ->
            val icon = when (section) {
                SettingsSection.APPEARANCE -> Icons.Outlined.Palette
                SettingsSection.GENERAL -> Icons.Outlined.Tune
                SettingsSection.PROCESSING -> Icons.Outlined.Memory
                SettingsSection.STORAGE -> Icons.Outlined.Storage
                SettingsSection.NOTIFICATIONS -> Icons.Outlined.Notifications
                SettingsSection.PRIVACY_SECURITY -> Icons.Outlined.Security
                SettingsSection.ABOUT -> Icons.Outlined.Info
            }
            ForgixCard(
                onClick = { onOpenSection(section) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(section.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            section.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            ForgixCard(onClick = { showBugReportDialog = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Report a Bug / Send Feedback", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Open XNEON-Technologies/FORGIX issues with pre-filled device info",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                }
            }
        }

        item {
            ForgixCard(onClick = onOpenHelp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Help & Documentation", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Module guides, troubleshooting, permissions & safety",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                }
            }
        }

        item {
            ForgixCard(onClick = onOpenAbout) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ForgixLogo(size = 34.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("About XNEON FORGIX", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "v${BuildConfig.VERSION_NAME} • ${BuildConfig.RELEASE_CHANNEL} • GPLv3",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                }
            }
        }
    }

    if (showBugReportDialog) {
        ForgixBugReportDialog(onDismiss = { showBugReportDialog = false })
    }
}

@Composable
fun SettingsDetailScreen(
    section: SettingsSection,
    container: ForgixContainer,
    settings: ForgixSettings,
    onBack: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenLicenses: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    var showBugReportDialog by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(section.title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    section.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(spacing.screenHorizontal, 10.dp, spacing.screenHorizontal, 28.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
        ) {
            when (section) {
                SettingsSection.APPEARANCE -> item { AppearanceSettingsContent(container, settings) }
                SettingsSection.GENERAL -> item { GeneralSettingsContent(container, settings) }
                SettingsSection.PROCESSING -> item { ProcessingSettingsContent(container, settings) }
                SettingsSection.STORAGE -> item { StorageSettingsContent(container, settings) }
                SettingsSection.NOTIFICATIONS -> item { NotificationsSettingsContent(container, settings) }
                SettingsSection.PRIVACY_SECURITY -> item { PrivacySettingsContent(container, settings) }
                SettingsSection.ABOUT -> item { AboutSettingsContent(onOpenAbout, onOpenLicenses) }
            }
        }
    }
}

@Composable
private fun AppearanceSettingsContent(container: ForgixContainer, settings: ForgixSettings) {
    val scope = rememberCoroutineScope()
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Live Preview Card
        ForgixSectionHeader(title = "Live Appearance Preview")
        ForgixTheme(
            themeMode = settings.themeMode,
            accentColor = settings.accentColor,
            dynamicColor = settings.dynamicColor,
            interfaceDensity = settings.interfaceDensity,
            animationsEnabled = settings.animationsEnabled
        ) {
            ForgixCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ForgixLogo(size = 28.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("XNEON FORGIX", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${settings.themeMode.label} • ${settings.accentColor.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    ForgixStatusPill(
                        label = settings.interfaceDensity.label,
                        foreground = MaterialTheme.colorScheme.onPrimaryContainer,
                        background = MaterialTheme.colorScheme.primaryContainer
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {}) { Text("Primary") }
                    OutlinedButton(onClick = {}) { Text("Secondary") }
                }
            }
        }

        ForgixSectionHeader(title = "Theme Mode")
        ForgixCard {
            ThemeMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { scope.launch { container.preferences.setThemeMode(mode) } }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.themeMode == mode,
                        onClick = { scope.launch { container.preferences.setThemeMode(mode) } }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }

        ForgixSectionHeader(title = "Accent Color")
        ForgixCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AccentColor.entries.forEach { accent ->
                    val palette = accentPaletteFor(accent)
                    val selected = settings.accentColor == accent
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable { scope.launch { container.preferences.setAccentColor(accent) } }
                            .padding(6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = palette.swatch,
                            border = if (selected) BorderStroke(2.5.dp, MaterialTheme.colorScheme.onSurface) else null,
                            modifier = Modifier.size(34.dp)
                        ) {
                            if (selected) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            accent.label.replace("XNEON ", ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        ForgixSectionHeader(title = "Layout & Motion")
        ForgixCard {
            SettingsToggleRow(
                title = "Dynamic Color (Material You)",
                subtitle = if (dynamicSupported) "Use system wallpaper palette (Android 12+)." else "Requires Android 12 (API 31) or newer.",
                checked = settings.dynamicColor && dynamicSupported,
                enabled = dynamicSupported,
                onCheckedChange = { scope.launch { container.preferences.setDynamicColor(it) } }
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text("Interface Density", style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InterfaceDensity.entries.forEach { density ->
                    FilterChip(
                        selected = settings.interfaceDensity == density,
                        onClick = { scope.launch { container.preferences.setInterfaceDensity(density) } },
                        label = { Text(density.label) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            SettingsToggleRow(
                title = "Animations & Transitions",
                subtitle = "Disable for instant screen switching on low-end hardware.",
                checked = settings.animationsEnabled,
                onCheckedChange = { scope.launch { container.preferences.setAnimationsEnabled(it) } }
            )
        }
    }
}

@Composable
private fun GeneralSettingsContent(container: ForgixContainer, settings: ForgixSettings) {
    val scope = rememberCoroutineScope()
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            container.fileRepository.persistTreePermission(uri)
            val label = container.fileRepository.describeTreeLabel(uri)
            scope.launch { container.preferences.setDefaultOutputDirectory(uri.toString(), label) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgixCard {
            ForgixMetricRow("Application Language", "English (additional locales planned)")
            Spacer(modifier = Modifier.height(10.dp))
            Text("Default File Opening Behavior", style = MaterialTheme.typography.titleSmall)
            FileOpenBehavior.entries.forEach { behavior ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { scope.launch { container.preferences.setDefaultFileOpenBehavior(behavior) } }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.defaultFileOpenBehavior == behavior,
                        onClick = { scope.launch { container.preferences.setDefaultFileOpenBehavior(behavior) } }
                    )
                    Text(behavior.label, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        ForgixCard {
            Text("Default Output Directory", style = MaterialTheme.typography.titleSmall)
            Text(
                settings.defaultOutputDisplayName ?: "Not configured (prompts on demand)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { folderPicker.launch(null) }) {
                    Text("Select Folder")
                }
                if (settings.defaultOutputTreeUri != null) {
                    OutlinedButton(onClick = { scope.launch { container.preferences.setDefaultOutputDirectory(null, null) } }) {
                        Text("Clear")
                    }
                }
            }
        }

        ForgixCard {
            Text("Recent Files Limit: ${settings.recentFilesLimit}", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 25, 50, 100).forEach { limit ->
                    FilterChip(
                        selected = settings.recentFilesLimit == limit,
                        onClick = { scope.launch { container.preferences.setRecentFilesLimit(limit) } },
                        label = { Text(limit.toString()) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text("Startup Screen", style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StartupScreen.entries.forEach { screen ->
                    FilterChip(
                        selected = settings.startupScreen == screen,
                        onClick = { scope.launch { container.preferences.setStartupScreen(screen) } },
                        label = { Text(screen.name.lowercase().replaceFirstChar { it.uppercase() }) }
                    )
                }
            }
        }

        ForgixCard {
            SettingsToggleRow(
                title = "Confirm Destructive File Operations",
                subtitle = "Require confirmation before deleting files or clearing history.",
                checked = settings.confirmDestructiveOperations,
                onCheckedChange = { scope.launch { container.preferences.setConfirmDestructive(it) } }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleRow(
                title = "Remember Last Workspace",
                subtitle = "Highlight the most recently opened ROMWorkspace project.",
                checked = settings.rememberLastWorkspace,
                onCheckedChange = { scope.launch { container.preferences.setRememberLastWorkspace(it) } }
            )
        }
    }
}

@Composable
private fun ProcessingSettingsContent(container: ForgixContainer, settings: ForgixSettings) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgixCard {
            Text("Maximum Concurrent Tasks: ${settings.maxConcurrentTasks}", style = MaterialTheme.typography.titleSmall)
            Text(
                "Limits parallel disk-heavy operations to protect RAM and battery.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                value = settings.maxConcurrentTasks.toFloat(),
                onValueChange = { scope.launch { container.preferences.setMaxConcurrentTasks(it.toInt()) } },
                valueRange = 1f..4f,
                steps = 2
            )
            ForgixMetricRow("Temporary Workspace", container.systemInfo.tempWorkspaceDir().name, monospaceValue = true)
        }

        ForgixCard {
            SettingsToggleRow(
                title = "Automatic Temporary-File Cleanup",
                subtitle = "Clean app temp cache automatically via WorkManager on startup.",
                checked = settings.autoTempCleanup,
                onCheckedChange = { scope.launch { container.preferences.setAutoTempCleanup(it) } }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleRow(
                title = "Processing Notifications",
                subtitle = "Master switch for background task notifications.",
                checked = settings.processingNotifications,
                onCheckedChange = { scope.launch { container.preferences.setProcessingNotifications(it) } }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleRow(
                title = "Preserve Original Files",
                subtitle = "Blocks destructive Move source deletion and enforces non-destructive copies.",
                checked = settings.preserveOriginalFiles,
                onCheckedChange = { scope.launch { container.preferences.setPreserveOriginalFiles(it) } }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleRow(
                title = "Verify Output Sizes",
                subtitle = "Verify destination byte counts match source after copy operations.",
                checked = settings.verifyOutputs,
                onCheckedChange = { scope.launch { container.preferences.setVerifyOutputs(it) } }
            )
        }
    }
}

@Composable
private fun StorageSettingsContent(container: ForgixContainer, settings: ForgixSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<StorageSnapshot?>(null) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    suspend fun refresh() {
        snapshot = withContext(Dispatchers.IO) {
            container.systemInfo.collectStorageSnapshot(container.fileRepository.persistedTreeUris().size)
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgixCard {
            val snap = snapshot
            if (snap == null) {
                Text("Calculating storage usage…", style = MaterialTheme.typography.bodySmall)
            } else {
                ForgixMetricRow("Device Available", Formatters.formatBytes(snap.deviceAvailableBytes), monospaceValue = true)
                ForgixMetricRow("Device Total", Formatters.formatBytes(snap.deviceTotalBytes), monospaceValue = true)
                ForgixMetricRow("App Data Files", Formatters.formatBytes(snap.appFilesBytes), monospaceValue = true)
                ForgixMetricRow("Application Cache", Formatters.formatBytes(snap.cacheBytes), monospaceValue = true)
                ForgixMetricRow("Temp Workspace", Formatters.formatBytes(snap.tempBytes), monospaceValue = true)
                ForgixMetricRow("Persisted SAF Grants", "${snap.persistedTreeGrants} folder(s)", monospaceValue = true)
                ForgixMetricRow("Default Output Folder", settings.defaultOutputDisplayName ?: "Not set")
            }
        }

        ForgixCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (settings.confirmDestructiveOperations) showClearCacheConfirm = true
                        else scope.launch {
                            val freed = withContext(Dispatchers.IO) { container.systemInfo.clearCache() }
                            Toast.makeText(context, "Cleared ${Formatters.formatBytes(freed)} cache.", Toast.LENGTH_SHORT).show()
                            refresh()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Clear Cache")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) { container.systemInfo.clearTempFiles() }
                            Toast.makeText(context, "Cleaned ${Formatters.formatBytes(freed)} temp files.", Toast.LENGTH_SHORT).show()
                            refresh()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clean Temp")
                }
            }
        }
    }

    if (showClearCacheConfirm) {
        ForgixConfirmDialog(
            title = "Clear application cache?",
            message = "Deletes temporary files and caches stored inside FORGIX private cache storage. User files and workspaces are untouched.",
            confirmLabel = "Clear Cache",
            destructive = true,
            onConfirm = {
                showClearCacheConfirm = false
                scope.launch {
                    val freed = withContext(Dispatchers.IO) { container.systemInfo.clearCache() }
                    Toast.makeText(context, "Cleared ${Formatters.formatBytes(freed)} cache.", Toast.LENGTH_SHORT).show()
                    refresh()
                }
            },
            onDismiss = { showClearCacheConfirm = false }
        )
    }
}

@Composable
private fun NotificationsSettingsContent(container: ForgixContainer, settings: ForgixSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgixCard {
            ForgixMetricRow(
                "System Notification Status",
                if (hasNotificationPermission) "Allowed" else "Disabled / Not Granted"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Button(onClick = { permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Grant Permission")
                    }
                }
                OutlinedButton(onClick = {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                    runCatching { context.startActivity(intent) }
                }) {
                    Text("System Settings")
                }
            }
        }

        ForgixCard {
            SettingsToggleRow(
                title = "Processing Completion Alerts",
                subtitle = "Notify when SHA-256 or file copy tasks finish.",
                checked = settings.notifyOnCompletion,
                onCheckedChange = { scope.launch { container.preferences.setNotifyOnCompletion(it) } }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleRow(
                title = "Processing Failure Alerts",
                subtitle = "Notify when a background task encounters an error.",
                checked = settings.notifyOnFailure,
                onCheckedChange = { scope.launch { container.preferences.setNotifyOnFailure(it) } }
            )
            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleRow(
                title = "Long-Running Task Indicators",
                subtitle = "Show ongoing notification while processing large files.",
                checked = settings.notifyLongRunning,
                onCheckedChange = { scope.launch { container.preferences.setNotifyLongRunning(it) } }
            )
        }
    }
}

@Composable
private fun PrivacySettingsContent(container: ForgixContainer, settings: ForgixSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showSecurityDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgixCard {
            ForgixSectionHeader(title = "Declared Permissions")
            Spacer(modifier = Modifier.height(6.dp))
            ForgixMetricRow("POST_NOTIFICATIONS", "Optional (Android 13+ alerts)")
            ForgixMetricRow("INTERNET", "Only for manual update checks")
            ForgixMetricRow("MANAGE_EXTERNAL_STORAGE", "Not requested (SAF only)")
            ForgixMetricRow("Root / Superuser", "Not required")
        }

        ForgixCard {
            Text("Local Data Management", style = MaterialTheme.typography.titleSmall)
            Text(
                "All preferences, recent file entries, task records, and workspace links stay exclusively on this device.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (settings.confirmDestructiveOperations) showClearHistoryDialog = true
                        else scope.launch {
                            container.database.recentFileDao().clearAll()
                            container.taskManager.clearTerminalTasks()
                            Toast.makeText(context, "Recent history cleared.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clear Recent History")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val freed = withContext(Dispatchers.IO) { container.systemInfo.clearCache() }
                            Toast.makeText(context, "Cleared ${Formatters.formatBytes(freed)} cache.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clear Cache")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showPrivacyDialog = true }, modifier = Modifier.weight(1f)) {
                    Text("Privacy Info")
                }
                OutlinedButton(onClick = { showSecurityDialog = true }, modifier = Modifier.weight(1f)) {
                    Text("Security Info")
                }
            }
        }
    }

    if (showClearHistoryDialog) {
        ForgixConfirmDialog(
            title = "Clear recent history?",
            message = "Removes recent file entries and finished task records. Your files and linked workspaces remain untouched.",
            confirmLabel = "Clear",
            destructive = true,
            onConfirm = {
                showClearHistoryDialog = false
                scope.launch {
                    container.database.recentFileDao().clearAll()
                    container.taskManager.clearTerminalTasks()
                    Toast.makeText(context, "Recent history cleared.", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showClearHistoryDialog = false }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy Summary") },
            text = {
                Text(
                    "XNEON FORGIX collects zero analytics, telemetry, or crash uploads. Files you open are processed strictly on your device via Android Storage Access Framework. Network access happens solely when you tap Check for Updates.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = { Button(onClick = { showPrivacyDialog = false }) { Text("OK") } }
        )
    }

    if (showSecurityDialog) {
        AlertDialog(
            onDismissRequest = { showSecurityDialog = false },
            title = { Text("Security Posture") },
            text = {
                Text(
                    "FORGIX operates without root privileges, enforces scoped storage, performs no automatic partition flashing or bootloader bypasses, preserves original files by default, and uses bounded streaming reads to avoid memory exhaustion.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = { Button(onClick = { showSecurityDialog = false }) { Text("OK") } }
        )
    }
}

@Composable
private fun AboutSettingsContent(
    onOpenAbout: () -> Unit,
    onOpenLicenses: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateCheckResult>(UpdateCheckResult.Idle) }
    var showBugDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ForgixCard {
            ForgixMetricRow("Application Version", BuildConfig.VERSION_NAME, monospaceValue = true)
            ForgixMetricRow("Build Version Code", BuildConfig.VERSION_CODE.toString(), monospaceValue = true)
            ForgixMetricRow("Release Channel", BuildConfig.RELEASE_CHANNEL)
            ForgixMetricRow("License", BuildConfig.LICENSE_NAME)
        }

        ForgixCard {
            Text("Updates", style = MaterialTheme.typography.titleSmall)
            Text(
                "Checks GitHub Releases for XNEON-Technologies/FORGIX only when you tap below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                enabled = updateState !is UpdateCheckResult.Checking,
                onClick = {
                    updateState = UpdateCheckResult.Checking
                    scope.launch {
                        updateState = GitHubUpdateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)
                    }
                }
            ) {
                Text(if (updateState is UpdateCheckResult.Checking) "Checking…" else "Check for Updates")
            }
            when (val res = updateState) {
                UpdateCheckResult.Idle, UpdateCheckResult.Checking -> Unit
                is UpdateCheckResult.NoReleasesPublished -> {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("No GitHub Releases are published yet for this repository.", style = MaterialTheme.typography.bodySmall)
                }
                is UpdateCheckResult.UpToDate -> {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Up to date (${res.latestTag ?: res.currentVersion}).", style = MaterialTheme.typography.bodySmall, color = ForgixThemeTokens.semantic.success)
                }
                is UpdateCheckResult.UpdateAvailable -> {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("New release available: ${res.latestVersion}", style = MaterialTheme.typography.bodySmall, color = ForgixThemeTokens.semantic.info)
                    OutlinedButton(onClick = { ForgixActions.openExternalUrl(context, res.releaseUrl) }) {
                        Text("Open Release")
                    }
                }
                is UpdateCheckResult.Error -> {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(res.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        ForgixCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpenAbout, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Full About FORGIX Screen")
                }
                OutlinedButton(onClick = onOpenLicenses, modifier = Modifier.fillMaxWidth()) {
                    Text("Open-Source Acknowledgements")
                }
                OutlinedButton(
                    onClick = { ForgixActions.openExternalUrl(context, BuildConfig.OFFICIAL_WEBSITE) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Official Website (xneon.store)")
                }
                OutlinedButton(
                    onClick = { showBugDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Report a Bug on GitHub")
                }
                OutlinedButton(
                    onClick = { ForgixActions.openExternalUrl(context, BuildConfig.GITHUB_REPOSITORY) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("GitHub Repository")
                }
            }
        }
    }

    if (showBugDialog) {
        ForgixBugReportDialog(onDismiss = { showBugDialog = false })
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
