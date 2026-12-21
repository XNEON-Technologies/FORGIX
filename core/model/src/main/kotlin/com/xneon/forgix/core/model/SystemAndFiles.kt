package com.xneon.forgix.core.model

enum class FileSortField(val label: String) {
    NAME("Name"),
    SIZE("Size"),
    DATE("Date")
}

data class FileSortOption(
    val field: FileSortField = FileSortField.NAME,
    val ascending: Boolean = true
)

data class FileEntry(
    val uriString: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val mimeType: String?,
    val extension: String,
    val canRead: Boolean,
    val canWrite: Boolean
)

data class SystemSnapshot(
    val androidVersion: String,
    val apiLevel: Int,
    val securityPatch: String?,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val manufacturer: String,
    val model: String,
    val deviceCodename: String,
    val hardware: String,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val totalStorageBytes: Long,
    val availableStorageBytes: Long,
    val appVersionName: String,
    val appVersionCode: Long
)

data class StorageSnapshot(
    val appFilesBytes: Long,
    val cacheBytes: Long,
    val tempBytes: Long,
    val deviceTotalBytes: Long,
    val deviceAvailableBytes: Long,
    val persistedTreeGrants: Int
)

sealed interface UpdateCheckResult {
    data object Idle : UpdateCheckResult
    data object Checking : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestTag: String?) : UpdateCheckResult
    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val releaseUrl: String,
        val notes: String?
    ) : UpdateCheckResult
    data class NoReleasesPublished(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}
