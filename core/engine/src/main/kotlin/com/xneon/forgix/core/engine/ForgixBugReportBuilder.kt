package com.xneon.forgix.core.engine

import java.net.URLEncoder

data class BugReportDraft(
    val title: String,
    val description: String,
    val stepsToReproduce: String,
    val expectedBehavior: String,
    val actualBehavior: String,
    val appVersion: String,
    val androidVersion: String,
    val deviceInfo: String,
    val includeLogs: Boolean = false,
    val diagnosticLogs: List<String> = emptyList()
)

/**
 * Formats user bug reports and opens the official XNEON FORGIX GitHub New Issue page.
 * Never transmits reports silently or attaches files without explicit user review.
 */
object ForgixBugReportBuilder {

    const val OFFICIAL_NEW_ISSUE_URL = "https://github.com/XNEON-Technologies/FORGIX/issues/new"
    private const val MAX_LOG_CHARS = 1800

    fun formatMarkdownBody(draft: BugReportDraft): String = buildString {
        appendLine("### Description")
        appendLine(draft.description.trim().ifBlank { "_Describe the issue_" })
        appendLine()
        appendLine("### Steps to Reproduce")
        appendLine(draft.stepsToReproduce.trim().ifBlank { "1. \n2. " })
        appendLine()
        appendLine("### Expected Behaviour")
        appendLine(draft.expectedBehavior.trim().ifBlank { "_What should have happened?_" })
        appendLine()
        appendLine("### Actual Behaviour")
        appendLine(draft.actualBehavior.trim().ifBlank { "_What happened instead?_" })
        appendLine()
        appendLine("### Environment")
        appendLine("- **XNEON FORGIX Version**: ${draft.appVersion}")
        appendLine("- **Android Version**: ${draft.androidVersion}")
        appendLine("- **Device**: ${draft.deviceInfo}")
        if (draft.includeLogs && draft.diagnosticLogs.isNotEmpty()) {
            appendLine()
            appendLine("### Optional Sanitized Diagnostic Logs")
            appendLine("```text")
            var used = 0
            for (line in draft.diagnosticLogs.takeLast(25)) {
                val safe = sanitizeLogLine(line)
                if (used + safe.length > MAX_LOG_CHARS) break
                appendLine(safe)
                used += safe.length + 1
            }
            appendLine("```")
        }
    }

    fun buildGitHubIssueUrl(draft: BugReportDraft): String {
        val cleanTitle = draft.title.trim().ifBlank { "Bug report (${draft.appVersion})" }
        val encodedTitle = URLEncoder.encode(cleanTitle, "UTF-8")
        val encodedBody = URLEncoder.encode(formatMarkdownBody(draft), "UTF-8")
        return "$OFFICIAL_NEW_ISSUE_URL?title=$encodedTitle&body=$encodedBody"
    }

    fun sanitizeLogLine(line: String): String =
        line.replace(Regex("content://[^\\s]+"), "<saf-uri>")
            .replace(Regex("/storage/[^\\s]+"), "<storage-path>")
            .take(220)
}
