package com.xneon.forgix.ui

import android.net.Uri
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.SettingsSection

object ForgixRoutes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val TOOLS = "tools"
    const val WORKSPACE = "workspace"
    const val ACTIVITY = "activity"
    const val SETTINGS = "settings"
    const val SETTINGS_DETAIL = "settings/{section}"
    const val SEARCH = "search"
    const val ABOUT = "about"
    const val LICENSES = "licenses"
    const val FORMATS = "formats"
    const val MODULE_DETAIL = "module/{moduleId}"
    const val FILE_MANAGER = "file_manager?treeUri={treeUri}&workspaceId={workspaceId}"
    const val INSPECTOR = "inspector?uri={uri}&tab={tab}"
    const val ARCHIVE_FORGE = "archiveforge?uri={uri}"
    const val FIRMWARE_FORGE = "firmwareforge?uri={uri}"

    fun settingsDetail(section: SettingsSection): String = "settings/${section.key}"
    fun moduleDetail(id: ModuleId): String = "module/${id.routeKey}"

    fun fileManager(treeUri: String? = null, workspaceId: String? = null): String {
        val params = mutableListOf<String>()
        if (!treeUri.isNullOrBlank()) params += "treeUri=${Uri.encode(treeUri)}"
        if (!workspaceId.isNullOrBlank()) params += "workspaceId=${Uri.encode(workspaceId)}"
        return if (params.isEmpty()) "file_manager" else "file_manager?${params.joinToString("&")}"
    }

    fun inspector(uriString: String, tab: String = "overview"): String =
        "inspector?uri=${Uri.encode(uriString)}&tab=${Uri.encode(tab)}"

    fun archiveForge(uriString: String? = null): String =
        if (uriString.isNullOrBlank()) "archiveforge" else "archiveforge?uri=${Uri.encode(uriString)}"

    fun firmwareForge(uriString: String? = null): String =
        if (uriString.isNullOrBlank()) "firmwareforge" else "firmwareforge?uri=${Uri.encode(uriString)}"
}
