package com.xneon.forgix.core.model

enum class DiagnosticSeverity(val label: String) {
    ERROR("Error"),
    WARNING("Warning"),
    INFO("Information"),
    UNSUPPORTED("Unsupported")
}

data class DiagnosticFinding(
    val severity: DiagnosticSeverity,
    val code: String,
    val title: String,
    val detail: String,
    val location: String? = null,
    val evidence: String? = null,
    val suggestion: String? = null
)

data class DiagnosticReport(
    val fileName: String,
    val fileSizeBytes: Long,
    val sha256: String,
    val detectedLayout: String,
    val entryCount: Int,
    val androidMetadata: Map<String, String>,
    val findings: List<DiagnosticFinding>,
    val generatedAtMillis: Long
) {
    val errorCount: Int get() = findings.count { it.severity == DiagnosticSeverity.ERROR }
    val warningCount: Int get() = findings.count { it.severity == DiagnosticSeverity.WARNING }
    val infoCount: Int get() = findings.count { it.severity == DiagnosticSeverity.INFO }
    val unsupportedCount: Int get() = findings.count { it.severity == DiagnosticSeverity.UNSUPPORTED }
}

data class TerminalEntry(
    val id: String,
    val command: String,
    val output: String,
    val isError: Boolean,
    val timestampMillis: Long
)
