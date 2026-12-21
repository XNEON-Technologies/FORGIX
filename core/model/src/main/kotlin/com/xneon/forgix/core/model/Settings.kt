package com.xneon.forgix.core.model

enum class ThemeMode(val label: String) {
    SYSTEM("System Default"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class AccentColor(val label: String) {
    XNEON_ORANGE("XNEON Orange"),
    BLUE("Blue"),
    PURPLE("Purple"),
    GREEN("Green"),
    RED("Red")
}

enum class InterfaceDensity(val label: String, val scaleFactor: Float) {
    COMPACT("Compact", 0.90f),
    COMFORTABLE("Comfortable", 1.0f)
}

enum class FileOpenBehavior(val label: String) {
    INSPECT_IN_FORGIX("Inspect in FORGIX"),
    HEX_VIEWER("Open in Hex Viewer"),
    SYSTEM_APP("Ask / Open with System App")
}

enum class StartupScreen(val label: String, val route: String) {
    HOME("Home Dashboard", "home"),
    TOOLS("Tools", "tools"),
    WORKSPACE("Workspace", "workspace"),
    ACTIVITY("Activity", "activity")
}

enum class SettingsSection(val key: String, val title: String, val subtitle: String) {
    APPEARANCE("appearance", "Appearance", "Theme mode, accent color, density, animations"),
    GENERAL("general", "General", "Language, defaults, startup screen, confirmations"),
    PROCESSING("processing", "Processing", "Concurrency, temp files, verification, originals"),
    STORAGE("storage", "Storage", "Internal usage, cache, temp directory, permissions"),
    NOTIFICATIONS("notifications", "Notifications", "Completion, failure, and long-running task alerts"),
    PRIVACY_SECURITY("privacy", "Privacy & Security", "Permissions, local storage, data cleanup"),
    ABOUT("about", "About", "Version, license, updates, credits, official links");

    companion object {
        fun fromKey(key: String?): SettingsSection? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

data class ForgixSettings(
    // Appearance
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentColor: AccentColor = AccentColor.XNEON_ORANGE,
    val dynamicColor: Boolean = false,
    val interfaceDensity: InterfaceDensity = InterfaceDensity.COMFORTABLE,
    val animationsEnabled: Boolean = true,

    // General
    val languageTag: String = "en",
    val defaultFileOpenBehavior: FileOpenBehavior = FileOpenBehavior.INSPECT_IN_FORGIX,
    val defaultOutputTreeUri: String? = null,
    val defaultOutputDisplayName: String? = null,
    val recentFilesLimit: Int = 25,
    val confirmDestructiveOperations: Boolean = true,
    val startupScreen: StartupScreen = StartupScreen.HOME,
    val rememberLastWorkspace: Boolean = true,
    val lastWorkspaceId: String? = null,

    // Processing
    val maxConcurrentTasks: Int = 2,
    val autoTempCleanup: Boolean = true,
    val processingNotifications: Boolean = true,
    val preserveOriginalFiles: Boolean = true,
    val verifyOutputs: Boolean = true,

    // Notifications
    val notifyOnCompletion: Boolean = true,
    val notifyOnFailure: Boolean = true,
    val notifyLongRunning: Boolean = true,

    // Onboarding
    val onboardingCompleted: Boolean = false
)
