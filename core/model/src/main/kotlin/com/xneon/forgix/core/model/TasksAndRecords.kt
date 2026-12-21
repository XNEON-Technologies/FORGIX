package com.xneon.forgix.core.model

enum class TaskStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled");

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

data class TaskRecord(
    val id: String,
    val name: String,
    val inputLabel: String,
    val outputLocation: String?,
    val status: TaskStatus,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long? = null,
    val startedAtMillis: Long,
    val completedAtMillis: Long? = null,
    val errorDetails: String? = null,
    val resultSummary: String? = null
) {
    /**
     * Exact progress derived solely from measured bytes, or null when total size is unknown.
     * Never fabricated.
     */
    val progressFraction: Float?
        get() = if (totalBytes != null && totalBytes > 0L) {
            (bytesProcessed.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}

data class RecentFileRecord(
    val uriString: String,
    val displayName: String,
    val extension: String,
    val sizeBytes: Long,
    val formatId: String,
    val formatName: String,
    val category: FormatCategory,
    val moduleId: ModuleId?,
    val lastOpenedMillis: Long,
    val lastSha256: String? = null
)

data class WorkspaceRecord(
    val id: String,
    val name: String,
    val description: String,
    val treeUriString: String,
    val treeDisplayLabel: String,
    val createdAtMillis: Long,
    val lastOpenedMillis: Long
)
