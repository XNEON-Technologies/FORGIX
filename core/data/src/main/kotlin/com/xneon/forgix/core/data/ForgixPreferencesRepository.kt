package com.xneon.forgix.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.xneon.forgix.core.model.AccentColor
import com.xneon.forgix.core.model.FileOpenBehavior
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.InterfaceDensity
import com.xneon.forgix.core.model.StartupScreen
import com.xneon.forgix.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.forgixDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "xneon_forgix_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler {
        ForgixDiagnosticsLog.warn("Preferences", "Corrupted preferences file replaced with defaults.")
        emptyPreferences()
    }
)

class ForgixPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_COLOR = stringPreferencesKey("accent_color")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val INTERFACE_DENSITY = stringPreferencesKey("interface_density")
        val ANIMATIONS_ENABLED = booleanPreferencesKey("animations_enabled")

        val LANGUAGE_TAG = stringPreferencesKey("language_tag")
        val DEFAULT_FILE_OPEN = stringPreferencesKey("default_file_open")
        val DEFAULT_OUTPUT_URI = stringPreferencesKey("default_output_uri")
        val DEFAULT_OUTPUT_NAME = stringPreferencesKey("default_output_name")
        val RECENT_FILES_LIMIT = intPreferencesKey("recent_files_limit")
        val CONFIRM_DESTRUCTIVE = booleanPreferencesKey("confirm_destructive")
        val STARTUP_SCREEN = stringPreferencesKey("startup_screen")
        val REMEMBER_LAST_WORKSPACE = booleanPreferencesKey("remember_last_workspace")
        val LAST_WORKSPACE_ID = stringPreferencesKey("last_workspace_id")

        val MAX_CONCURRENT_TASKS = intPreferencesKey("max_concurrent_tasks")
        val AUTO_TEMP_CLEANUP = booleanPreferencesKey("auto_temp_cleanup")
        val PROCESSING_NOTIFICATIONS = booleanPreferencesKey("processing_notifications")
        val PRESERVE_ORIGINAL_FILES = booleanPreferencesKey("preserve_original_files")
        val VERIFY_OUTPUTS = booleanPreferencesKey("verify_outputs")

        val NOTIFY_COMPLETION = booleanPreferencesKey("notify_completion")
        val NOTIFY_FAILURE = booleanPreferencesKey("notify_failure")
        val NOTIFY_LONG_RUNNING = booleanPreferencesKey("notify_long_running")

        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    }

    val settingsFlow: Flow<ForgixSettings> = context.forgixDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            ForgixSettings(
                themeMode = enumOrDefault(prefs[Keys.THEME_MODE], ThemeMode.DARK),
                accentColor = enumOrDefault(prefs[Keys.ACCENT_COLOR], AccentColor.XNEON_ORANGE),
                dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
                interfaceDensity = enumOrDefault(prefs[Keys.INTERFACE_DENSITY], InterfaceDensity.COMFORTABLE),
                animationsEnabled = prefs[Keys.ANIMATIONS_ENABLED] ?: true,

                languageTag = prefs[Keys.LANGUAGE_TAG] ?: "en",
                defaultFileOpenBehavior = enumOrDefault(prefs[Keys.DEFAULT_FILE_OPEN], FileOpenBehavior.INSPECT_IN_FORGIX),
                defaultOutputTreeUri = prefs[Keys.DEFAULT_OUTPUT_URI],
                defaultOutputDisplayName = prefs[Keys.DEFAULT_OUTPUT_NAME],
                recentFilesLimit = (prefs[Keys.RECENT_FILES_LIMIT] ?: 25).coerceIn(5, 200),
                confirmDestructiveOperations = prefs[Keys.CONFIRM_DESTRUCTIVE] ?: true,
                startupScreen = enumOrDefault(prefs[Keys.STARTUP_SCREEN], StartupScreen.HOME),
                rememberLastWorkspace = prefs[Keys.REMEMBER_LAST_WORKSPACE] ?: true,
                lastWorkspaceId = prefs[Keys.LAST_WORKSPACE_ID],

                maxConcurrentTasks = (prefs[Keys.MAX_CONCURRENT_TASKS] ?: 2).coerceIn(1, 4),
                autoTempCleanup = prefs[Keys.AUTO_TEMP_CLEANUP] ?: true,
                processingNotifications = prefs[Keys.PROCESSING_NOTIFICATIONS] ?: true,
                preserveOriginalFiles = prefs[Keys.PRESERVE_ORIGINAL_FILES] ?: true,
                verifyOutputs = prefs[Keys.VERIFY_OUTPUTS] ?: true,

                notifyOnCompletion = prefs[Keys.NOTIFY_COMPLETION] ?: true,
                notifyOnFailure = prefs[Keys.NOTIFY_FAILURE] ?: true,
                notifyLongRunning = prefs[Keys.NOTIFY_LONG_RUNNING] ?: true,

                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false
            )
        }

    suspend fun setThemeMode(value: ThemeMode) = edit { it[Keys.THEME_MODE] = value.name }
    suspend fun setAccentColor(value: AccentColor) = edit { it[Keys.ACCENT_COLOR] = value.name }
    suspend fun setDynamicColor(value: Boolean) = edit { it[Keys.DYNAMIC_COLOR] = value }
    suspend fun setInterfaceDensity(value: InterfaceDensity) = edit { it[Keys.INTERFACE_DENSITY] = value.name }
    suspend fun setAnimationsEnabled(value: Boolean) = edit { it[Keys.ANIMATIONS_ENABLED] = value }

    suspend fun setLanguageTag(value: String) = edit { it[Keys.LANGUAGE_TAG] = value }
    suspend fun setDefaultFileOpenBehavior(value: FileOpenBehavior) = edit { it[Keys.DEFAULT_FILE_OPEN] = value.name }
    suspend fun setDefaultOutputDirectory(uri: String?, displayName: String?) = edit {
        if (uri == null) {
            it.remove(Keys.DEFAULT_OUTPUT_URI)
            it.remove(Keys.DEFAULT_OUTPUT_NAME)
        } else {
            it[Keys.DEFAULT_OUTPUT_URI] = uri
            it[Keys.DEFAULT_OUTPUT_NAME] = displayName ?: "Selected folder"
        }
    }
    suspend fun setRecentFilesLimit(value: Int) = edit { it[Keys.RECENT_FILES_LIMIT] = value.coerceIn(5, 200) }
    suspend fun setConfirmDestructive(value: Boolean) = edit { it[Keys.CONFIRM_DESTRUCTIVE] = value }
    suspend fun setStartupScreen(value: StartupScreen) = edit { it[Keys.STARTUP_SCREEN] = value.name }
    suspend fun setRememberLastWorkspace(value: Boolean) = edit { it[Keys.REMEMBER_LAST_WORKSPACE] = value }
    suspend fun setLastWorkspaceId(id: String?) = edit {
        if (id == null) it.remove(Keys.LAST_WORKSPACE_ID) else it[Keys.LAST_WORKSPACE_ID] = id
    }

    suspend fun setMaxConcurrentTasks(value: Int) = edit { it[Keys.MAX_CONCURRENT_TASKS] = value.coerceIn(1, 4) }
    suspend fun setAutoTempCleanup(value: Boolean) = edit { it[Keys.AUTO_TEMP_CLEANUP] = value }
    suspend fun setProcessingNotifications(value: Boolean) = edit { it[Keys.PROCESSING_NOTIFICATIONS] = value }
    suspend fun setPreserveOriginalFiles(value: Boolean) = edit { it[Keys.PRESERVE_ORIGINAL_FILES] = value }
    suspend fun setVerifyOutputs(value: Boolean) = edit { it[Keys.VERIFY_OUTPUTS] = value }

    suspend fun setNotifyOnCompletion(value: Boolean) = edit { it[Keys.NOTIFY_COMPLETION] = value }
    suspend fun setNotifyOnFailure(value: Boolean) = edit { it[Keys.NOTIFY_FAILURE] = value }
    suspend fun setNotifyLongRunning(value: Boolean) = edit { it[Keys.NOTIFY_LONG_RUNNING] = value }

    suspend fun setOnboardingCompleted(value: Boolean) = edit { it[Keys.ONBOARDING_COMPLETED] = value }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.forgixDataStore.edit(block)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
        if (raw.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }
}
