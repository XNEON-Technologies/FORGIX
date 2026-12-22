package com.xneon.forgix.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.designsystem.ForgixMotionSpecs
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.SettingsSection
import com.xneon.forgix.core.model.StorageSnapshot
import com.xneon.forgix.core.model.TaskStatus
import com.xneon.forgix.ui.screens.AboutScreen
import com.xneon.forgix.ui.screens.ActivityScreen
import com.xneon.forgix.ui.screens.ArchiveForgeScreen
import com.xneon.forgix.ui.screens.BootForgeScreen
import com.xneon.forgix.ui.screens.DroidDoctorScreen
import com.xneon.forgix.ui.screens.DroidTerminalScreen
import com.xneon.forgix.ui.screens.FileInspectorScreen
import com.xneon.forgix.ui.screens.FileManagerScreen
import com.xneon.forgix.ui.screens.FirmwareForgeScreen
import com.xneon.forgix.ui.screens.FormatsReferenceScreen
import com.xneon.forgix.ui.screens.GeneralImageScreen
import com.xneon.forgix.ui.screens.GlobalSearchScreen
import com.xneon.forgix.ui.screens.HelpCenterScreen
import com.xneon.forgix.ui.screens.HomeDashboardScreen
import com.xneon.forgix.ui.screens.ImageForgeScreen
import com.xneon.forgix.ui.screens.ModuleDetailScreen
import com.xneon.forgix.ui.screens.OnboardingScreen
import com.xneon.forgix.ui.screens.OpenSourceLicensesScreen
import com.xneon.forgix.ui.screens.PartitionForgeScreen
import com.xneon.forgix.ui.screens.PayloadForgeScreen
import com.xneon.forgix.ui.screens.RomEngineeringScreen
import com.xneon.forgix.ui.screens.SettingsDetailScreen
import com.xneon.forgix.ui.screens.SettingsScreen
import com.xneon.forgix.ui.screens.ToolsScreen
import com.xneon.forgix.ui.screens.WorkspaceScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class BottomNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

private val bottomNavItems = listOf(
    BottomNavItem(ForgixRoutes.HOME, "Home", Icons.Outlined.Home, Icons.Filled.Home),
    BottomNavItem(ForgixRoutes.TOOLS, "Tools", Icons.Outlined.Build, Icons.Filled.Build),
    BottomNavItem(ForgixRoutes.WORKSPACE, "Workspace", Icons.Outlined.FolderOpen, Icons.Filled.Folder),
    BottomNavItem(ForgixRoutes.ACTIVITY, "Activity", Icons.Outlined.History, Icons.Filled.History),
    BottomNavItem(ForgixRoutes.SETTINGS, "Settings", Icons.Outlined.Settings, Icons.Filled.Settings)
)

private val bottomNavRouteSet = bottomNavItems.map { it.route }.toSet()

@Composable
fun ForgixAppRoot(
    container: ForgixContainer,
    initialSettings: ForgixSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    val motionEnabled = ForgixThemeTokens.motionEnabled

    val settings by container.preferences.settingsFlow.collectAsStateWithLifecycle(initialValue = initialSettings)
    val recentDomainFlow = remember(container) {
        container.database.recentFileDao().observeAll().map { list -> list.map { it.toDomain() } }
    }
    val workspaceDomainFlow = remember(container) {
        container.database.workspaceDao().observeAll().map { list -> list.map { it.toDomain() } }
    }
    val activeTaskCountFlow = remember(container) {
        container.taskManager.tasksFlow
            .map { list -> list.count { it.status == TaskStatus.RUNNING || it.status == TaskStatus.QUEUED } }
            .distinctUntilChanged()
    }
    val activeTaskCount by activeTaskCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val systemSnapshot = remember { container.systemInfo.collectSystemSnapshot() }
    var storageSnapshot by remember {
        mutableStateOf(StorageSnapshot(0L, 0L, 0L, 0L, 0L, 0))
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in bottomNavRouteSet

    LaunchedEffect(Unit) {
        storageSnapshot = withContext(Dispatchers.IO) {
            container.systemInfo.collectStorageSnapshot(container.fileRepository.persistedTreeUris().size)
        }
    }

    LaunchedEffect(currentRoute) {
        if (currentRoute == ForgixRoutes.WORKSPACE) {
            storageSnapshot = withContext(Dispatchers.IO) {
                container.systemInfo.collectStorageSnapshot(container.fileRepository.persistedTreeUris().size)
            }
        }
    }

    var nextPickerTab by remember { mutableStateOf("overview") }
    val globalFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ForgixActions.recordAndOpenPickedFile(
                scope = scope,
                container = container,
                uri = uri,
                recentFilesLimit = settings.recentFilesLimit
            ) { uriString ->
                navController.navigate(ForgixRoutes.inspector(uriString, nextPickerTab))
            }
        }
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigateToModule(id: ModuleId, uri: String? = null) {
        when (id) {
            ModuleId.ROMWORKSPACE -> navigateTopLevel(ForgixRoutes.WORKSPACE)
            ModuleId.ARCHIVEFORGE -> navController.navigate(ForgixRoutes.archiveForge(uri))
            ModuleId.FIRMWAREFORGE -> navController.navigate(ForgixRoutes.firmwareForge(uri))
            ModuleId.BOOTFORGE -> navController.navigate(ForgixRoutes.bootForge(uri))
            ModuleId.IMAGEFORGE -> navController.navigate(ForgixRoutes.imageForge(uri))
            ModuleId.PAYLOADFORGE -> navController.navigate(ForgixRoutes.payloadForge(uri))
            ModuleId.PARTITIONFORGE -> navController.navigate(ForgixRoutes.partitionForge(uri))
            ModuleId.DROIDDOCTOR -> navController.navigate(ForgixRoutes.droidDoctor(uri))
            ModuleId.DROIDTERMINAL -> navController.navigate(ForgixRoutes.DROID_TERMINAL)
        }
    }

    val startDestination = remember {
        if (!initialSettings.onboardingCompleted) ForgixRoutes.ONBOARDING
        else initialSettings.startupScreen.route
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomNavItems.forEach { item ->
                        val selected = currentRoute == item.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTopLevel(item.route) },
                            icon = {
                                val iconVector = if (selected) item.selectedIcon else item.icon
                                if (item.route == ForgixRoutes.ACTIVITY && activeTaskCount > 0) {
                                    BadgedBox(badge = { Badge { Text(activeTaskCount.toString()) } }) {
                                        Icon(iconVector, contentDescription = item.label)
                                    }
                                } else {
                                    Icon(iconVector, contentDescription = item.label)
                                }
                            },
                            label = { Text(item.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding),
            enterTransition = {
                if (!motionEnabled) EnterTransition.None
                else {
                    val isTabSwitch = initialState.destination.route in bottomNavRouteSet &&
                        targetState.destination.route in bottomNavRouteSet
                    if (isTabSwitch) {
                        fadeIn(tween(ForgixMotionSpecs.TAB_DURATION_MS, easing = ForgixMotionSpecs.StandardEase))
                    } else {
                        fadeIn(tween(ForgixMotionSpecs.SCREEN_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)) +
                            slideInHorizontally(
                                tween(ForgixMotionSpecs.SCREEN_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)
                            ) { (it * 0.045f).toInt() }
                    }
                }
            },
            exitTransition = {
                if (!motionEnabled) ExitTransition.None
                else {
                    val isTabSwitch = initialState.destination.route in bottomNavRouteSet &&
                        targetState.destination.route in bottomNavRouteSet
                    if (isTabSwitch) {
                        fadeOut(tween(90, easing = ForgixMotionSpecs.ExitEase))
                    } else {
                        fadeOut(tween(120, easing = ForgixMotionSpecs.ExitEase)) +
                            slideOutHorizontally(
                                tween(ForgixMotionSpecs.SCREEN_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)
                            ) { -(it * 0.03f).toInt() }
                    }
                }
            },
            popEnterTransition = {
                if (!motionEnabled) EnterTransition.None
                else {
                    fadeIn(tween(ForgixMotionSpecs.SCREEN_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)) +
                        slideInHorizontally(
                            tween(ForgixMotionSpecs.SCREEN_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)
                        ) { -(it * 0.03f).toInt() }
                }
            },
            popExitTransition = {
                if (!motionEnabled) ExitTransition.None
                else {
                    fadeOut(tween(120, easing = ForgixMotionSpecs.ExitEase)) +
                        slideOutHorizontally(
                            tween(ForgixMotionSpecs.SCREEN_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)
                        ) { (it * 0.045f).toInt() }
                }
            }
        ) {
            composable(ForgixRoutes.ONBOARDING) {
                OnboardingScreen(
                    onFinish = {
                        scope.launch {
                            container.preferences.setOnboardingCompleted(true)
                        }
                        navController.navigate(settings.startupScreen.route) {
                            popUpTo(ForgixRoutes.ONBOARDING) { inclusive = true }
                        }
                    }
                )
            }

            composable(ForgixRoutes.HOME) {
                val recentDomain by recentDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val tasks by container.taskManager.tasksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val workspaces by workspaceDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                HomeDashboardScreen(
                    systemSnapshot = systemSnapshot,
                    recentFiles = recentDomain,
                    tasks = tasks,
                    workspaceCount = workspaces.size,
                    onOpenFilePicker = {
                        nextPickerTab = "overview"
                        globalFilePicker.launch(arrayOf("*/*"))
                    },
                    onInspectImagePicker = {
                        navController.navigate(ForgixRoutes.generalImage())
                    },
                    onOpenHexViewerPicker = {
                        nextPickerTab = "hex"
                        globalFilePicker.launch(arrayOf("*/*"))
                    },
                    onOpenFirmwareModule = {
                        navController.navigate(ForgixRoutes.firmwareForge())
                    },
                    onOpenWorkspace = { navigateTopLevel(ForgixRoutes.WORKSPACE) },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) },
                    onOpenSearch = { navController.navigate(ForgixRoutes.SEARCH) },
                    onOpenSettings = { navigateTopLevel(ForgixRoutes.SETTINGS) },
                    onOpenAllTools = { navigateTopLevel(ForgixRoutes.TOOLS) },
                    onOpenModule = { id -> navigateToModule(id) },
                    onOpenRecentFile = { record ->
                        ForgixActions.openFileRespectingPreference(
                            context = context,
                            uriString = record.uriString,
                            mimeType = null,
                            settings = settings,
                            onNavigateInspector = { uriStr, tab ->
                                navController.navigate(ForgixRoutes.inspector(uriStr, tab))
                            }
                        )
                    },
                    onOpenFileManager = { navController.navigate(ForgixRoutes.fileManager()) }
                )
            }

            composable(ForgixRoutes.TOOLS) {
                ToolsScreen(
                    onOpenModule = { id -> navigateToModule(id) },
                    onOpenGeneralImage = { navController.navigate(ForgixRoutes.generalImage()) },
                    onOpenRomEngineering = { navController.navigate(ForgixRoutes.romEngineering()) },
                    onOpenFormatsReference = { navController.navigate(ForgixRoutes.FORMATS) },
                    onOpenFilePicker = {
                        nextPickerTab = "overview"
                        globalFilePicker.launch(arrayOf("*/*"))
                    },
                    onOpenSearch = { navController.navigate(ForgixRoutes.SEARCH) }
                )
            }

            composable(ForgixRoutes.WORKSPACE) {
                val workspaceDomain by workspaceDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                WorkspaceScreen(
                    container = container,
                    workspaces = workspaceDomain,
                    lastWorkspaceId = if (settings.rememberLastWorkspace) settings.lastWorkspaceId else null,
                    storageSnapshot = storageSnapshot,
                    onOpenWorkspaceFiles = { ws ->
                        scope.launch {
                            container.database.workspaceDao().touchLastOpened(ws.id, System.currentTimeMillis())
                            container.preferences.setLastWorkspaceId(ws.id)
                        }
                        navController.navigate(ForgixRoutes.fileManager(ws.treeUriString, ws.id))
                    },
                    onOpenFileManager = { navController.navigate(ForgixRoutes.fileManager()) },
                    onOpenRomEngineering = { navController.navigate(ForgixRoutes.romEngineering()) }
                )
            }

            composable(ForgixRoutes.ACTIVITY) {
                val tasks by container.taskManager.tasksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                ActivityScreen(
                    container = container,
                    tasks = tasks,
                    confirmDestructive = settings.confirmDestructiveOperations
                )
            }

            composable(ForgixRoutes.SETTINGS) {
                SettingsScreen(
                    settings = settings,
                    onOpenSection = { section -> navController.navigate(ForgixRoutes.settingsDetail(section)) },
                    onOpenAbout = { navController.navigate(ForgixRoutes.ABOUT) },
                    onOpenHelp = { navController.navigate(ForgixRoutes.HELP_CENTER) }
                )
            }

            composable(
                route = ForgixRoutes.SETTINGS_DETAIL,
                arguments = listOf(navArgument("section") { type = NavType.StringType })
            ) { entry ->
                val section = SettingsSection.fromKey(entry.arguments?.getString("section")) ?: SettingsSection.APPEARANCE
                SettingsDetailScreen(
                    section = section,
                    container = container,
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onOpenAbout = { navController.navigate(ForgixRoutes.ABOUT) },
                    onOpenLicenses = { navController.navigate(ForgixRoutes.LICENSES) }
                )
            }

            composable(ForgixRoutes.SEARCH) {
                val recentDomain by recentDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val workspaceDomain by workspaceDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                GlobalSearchScreen(
                    recentFiles = recentDomain,
                    workspaces = workspaceDomain,
                    onBack = { navController.popBackStack() },
                    onOpenModule = { id -> navigateToModule(id) },
                    onOpenSetting = { section -> navController.navigate(ForgixRoutes.settingsDetail(section)) },
                    onOpenRecentFile = { record ->
                        navController.navigate(ForgixRoutes.inspector(record.uriString, "overview"))
                    },
                    onOpenWorkspace = { ws ->
                        navController.navigate(ForgixRoutes.fileManager(ws.treeUriString, ws.id))
                    },
                    onOpenFormats = { navController.navigate(ForgixRoutes.FORMATS) },
                    onOpenAbout = { navController.navigate(ForgixRoutes.ABOUT) }
                )
            }

            composable(ForgixRoutes.ABOUT) {
                AboutScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLicenses = { navController.navigate(ForgixRoutes.LICENSES) }
                )
            }

            composable(ForgixRoutes.LICENSES) {
                OpenSourceLicensesScreen(onBack = { navController.popBackStack() })
            }

            composable(ForgixRoutes.HELP_CENTER) {
                HelpCenterScreen(
                    onBack = { navController.popBackStack() },
                    onOpenFormats = { navController.navigate(ForgixRoutes.FORMATS) },
                    onOpenModule = { id -> navigateToModule(id) },
                    onOpenAbout = { navController.navigate(ForgixRoutes.ABOUT) }
                )
            }

            composable(ForgixRoutes.FORMATS) {
                FormatsReferenceScreen(
                    onBack = { navController.popBackStack() },
                    onOpenModule = { id -> navigateToModule(id) }
                )
            }

            composable(
                route = ForgixRoutes.MODULE_DETAIL,
                arguments = listOf(navArgument("moduleId") { type = NavType.StringType })
            ) { entry ->
                val recentDomain by recentDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val moduleId = ModuleId.fromRouteKey(entry.arguments?.getString("moduleId")) ?: ModuleId.BOOTFORGE
                ModuleDetailScreen(
                    moduleId = moduleId,
                    recentFiles = recentDomain,
                    onBack = { navController.popBackStack() },
                    onPickFileToInspect = {
                        nextPickerTab = "overview"
                        globalFilePicker.launch(arrayOf("*/*"))
                    },
                    onOpenWorkspace = { navigateTopLevel(ForgixRoutes.WORKSPACE) },
                    onOpenFileManager = { navController.navigate(ForgixRoutes.fileManager()) },
                    onOpenRecentFile = { record ->
                        navController.navigate(ForgixRoutes.inspector(record.uriString, "overview"))
                    }
                )
            }

            composable(
                route = ForgixRoutes.FILE_MANAGER,
                arguments = listOf(
                    navArgument("treeUri") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("workspaceId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                val treeUri = entry.arguments?.getString("treeUri")
                FileManagerScreen(
                    container = container,
                    settings = settings,
                    initialTreeUri = treeUri,
                    onBack = { navController.popBackStack() },
                    onOpenInspector = { uriStr, tab ->
                        navController.navigate(ForgixRoutes.inspector(uriStr, tab))
                    }
                )
            }

            composable(
                route = ForgixRoutes.INSPECTOR,
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("tab") {
                        type = NavType.StringType
                        defaultValue = "overview"
                    }
                )
            ) { entry ->
                val recentDomain by recentDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val uri = entry.arguments?.getString("uri").orEmpty()
                val tab = entry.arguments?.getString("tab") ?: "overview"
                FileInspectorScreen(
                    container = container,
                    uriString = uri,
                    initialTab = tab,
                    recentFiles = recentDomain,
                    onBack = { navController.popBackStack() },
                    onOpenModule = { id -> navigateToModule(id, uri) },
                    onOpenGeneralImage = { targetUri -> navController.navigate(ForgixRoutes.generalImage(targetUri)) },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) }
                )
            }

            composable(
                route = ForgixRoutes.ARCHIVE_FORGE,
                arguments = listOf(
                    navArgument("uri") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                ArchiveForgeScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) }
                )
            }

            composable(
                route = ForgixRoutes.FIRMWARE_FORGE,
                arguments = listOf(
                    navArgument("uri") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                FirmwareForgeScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenHexViewer = { targetUri ->
                        navController.navigate(ForgixRoutes.inspector(targetUri, "hex"))
                    }
                )
            }

            composable(
                route = ForgixRoutes.BOOT_FORGE,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                BootForgeScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) },
                    onOpenModule = { id, uriStr -> navigateToModule(id, uriStr) }
                )
            }

            composable(
                route = ForgixRoutes.IMAGE_FORGE,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                ImageForgeScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) },
                    onOpenGeneralImage = { targetUri -> navController.navigate(ForgixRoutes.generalImage(targetUri)) },
                    onOpenModule = { id, uriStr -> navigateToModule(id, uriStr) }
                )
            }

            composable(
                route = ForgixRoutes.GENERAL_IMAGE,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                GeneralImageScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenModule = { id, uriStr -> navigateToModule(id, uriStr) },
                    onOpenHexViewer = { targetUri -> navController.navigate(ForgixRoutes.inspector(targetUri, "hex")) },
                    onOpenFileManager = { treeUri -> navController.navigate(ForgixRoutes.fileManager(treeUri)) },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) }
                )
            }

            composable(
                route = ForgixRoutes.ROM_ENGINEERING,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                RomEngineeringScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) },
                    onOpenModule = { id, uriStr -> navigateToModule(id, uriStr) }
                )
            }

            composable(
                route = ForgixRoutes.PAYLOAD_FORGE,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                PayloadForgeScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) },
                    onOpenModule = { id, uriStr -> navigateToModule(id, uriStr) }
                )
            }

            composable(
                route = ForgixRoutes.PARTITION_FORGE,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                PartitionForgeScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() },
                    onOpenActivity = { navigateTopLevel(ForgixRoutes.ACTIVITY) },
                    onOpenModule = { id, uriStr -> navigateToModule(id, uriStr) }
                )
            }

            composable(
                route = ForgixRoutes.DROID_DOCTOR,
                arguments = listOf(navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null })
            ) { entry ->
                DroidDoctorScreen(
                    container = container,
                    initialUri = entry.arguments?.getString("uri"),
                    onBack = { navController.popBackStack() }
                )
            }

            composable(ForgixRoutes.DROID_TERMINAL) {
                val workspaceDomain by workspaceDomainFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                DroidTerminalScreen(
                    container = container,
                    workspaces = workspaceDomain,
                    lastWorkspaceId = if (settings.rememberLastWorkspace) settings.lastWorkspaceId else null,
                    onBack = { navController.popBackStack() },
                    onOpenWorkspace = { navigateTopLevel(ForgixRoutes.WORKSPACE) }
                )
            }
        }
    }
}
