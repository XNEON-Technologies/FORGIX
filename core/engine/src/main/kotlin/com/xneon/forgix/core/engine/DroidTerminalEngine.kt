package com.xneon.forgix.core.engine

import java.io.InputStream
import java.util.Locale

data class TerminalFileHandle(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val openInput: () -> InputStream
)

data class TerminalEnvSnapshot(
    val workspaceLabel: String?,
    val androidVersion: String,
    val abi: String,
    val device: String,
    val availableStorageBytes: Long,
    val totalStorageBytes: Long,
    val appVersion: String
)

data class TerminalExecResult(
    val output: String,
    val isError: Boolean = false,
    val clearRequested: Boolean = false
)

/**
 * Controlled, non-root, workspace-aware developer terminal interpreter.
 * Rejects privileged/destructive system commands (su, sudo, dd, fastboot, etc.) explicitly.
 */
object DroidTerminalEngine {

    private val blockedCommands = setOf(
        "su", "sudo", "dd", "fastboot", "flash", "rm", "mkfs", "reboot", "setprop", "chmod", "chown"
    )

    suspend fun execute(
        rawCommand: String,
        env: TerminalEnvSnapshot,
        workspaceFiles: List<TerminalFileHandle>,
        history: List<String>
    ): TerminalExecResult {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return TerminalExecResult("")
        val parts = tokenize(trimmed)
        val cmd = parts[0].lowercase(Locale.US)
        val args = parts.drop(1)

        if (cmd in blockedCommands) {
            return TerminalExecResult(
                "BLOCKED: \"$cmd\" is disallowed in DroidTerminal (non-root controlled environment; no privileged or destructive operations).",
                isError = true
            )
        }

        return when (cmd) {
            "help" -> TerminalExecResult(
                """
                XNEON FORGIX DroidTerminal (controlled non-root workspace shell)
                Commands:
                  help                 Show this command reference
                  about                Product identity & credits
                  pwd                  Show current linked workspace
                  ls                   List files in active workspace
                  stat <file>          Show size, modified date & format
                  inspect <file>       Run magic-byte header inspection
                  hash <file>          Compute SHA-256 digest
                  hex <file> [offset]  Dump 256 bytes in hex/ASCII
                  strings <file>       Extract printable ASCII strings (first 64 KiB)
                  unzip-list <file>    List archive entries safely
                  uname                Show device OS / ABI summary
                  df                   Show device storage summary
                  echo <text>          Print text
                  history              Show command history
                  clear                Clear terminal output
                """.trimIndent()
            )
            "about" -> TerminalExecResult(
                "XNEON FORGIX v${env.appVersion}\nEngineer Without Limits.\nDeveloped By Shivansh Ranjan Tripathi\nAn XNEON Technologies Product.\nLicense: GNU GPL-3.0"
            )
            "clear" -> TerminalExecResult("", clearRequested = true)
            "pwd" -> TerminalExecResult(env.workspaceLabel ?: "(No workspace linked — select one in Workspace tab)")
            "echo" -> TerminalExecResult(args.joinToString(" "))
            "uname" -> TerminalExecResult("Android ${env.androidVersion} | ${env.abi} | ${env.device}")
            "df" -> TerminalExecResult(
                "Storage: ${Formatters.formatBytes(env.availableStorageBytes)} free / ${Formatters.formatBytes(env.totalStorageBytes)} total"
            )
            "history" -> TerminalExecResult(
                if (history.isEmpty()) "(history empty)"
                else history.mapIndexed { idx, line -> "${idx + 1}  $line" }.joinToString("\n")
            )
            "ls" -> {
                if (env.workspaceLabel == null) {
                    TerminalExecResult("No workspace linked. Open Workspace tab to link a folder.", isError = true)
                } else if (workspaceFiles.isEmpty()) {
                    TerminalExecResult("(empty directory)")
                } else {
                    TerminalExecResult(
                        workspaceFiles.sortedWith(compareByDescending<TerminalFileHandle> { it.isDirectory }.thenBy { it.name.lowercase() })
                            .joinToString("\n") { f ->
                                val tag = if (f.isDirectory) "DIR " else "FILE"
                                "$tag  ${Formatters.formatBytes(f.sizeBytes).padStart(10)}  ${f.name}"
                            }
                    )
                }
            }
            "stat", "inspect", "hash", "hex", "strings", "unzip-list" -> {
                val targetName = args.firstOrNull()
                    ?: return TerminalExecResult("Usage: $cmd <filename>", isError = true)
                val target = workspaceFiles.firstOrNull { it.name == targetName }
                    ?: workspaceFiles.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
                    ?: return TerminalExecResult("File not found in active workspace: $targetName", isError = true)
                if (target.isDirectory) {
                    return TerminalExecResult("$targetName is a directory.", isError = true)
                }
                when (cmd) {
                    "stat" -> {
                        val det = target.openInput().use { FormatDetector.detect(it, target.name, target.sizeBytes) }
                        TerminalExecResult(
                            "Name: ${target.name}\nSize: ${Formatters.formatBytes(target.sizeBytes)} (${target.sizeBytes} B)\nModified: ${Formatters.formatTimestamp(target.lastModifiedMillis)}\nDetected: ${det.displayName} (${det.confidence.label})"
                        )
                    }
                    "inspect" -> {
                        val det = target.openInput().use { FormatDetector.detect(it, target.name, target.sizeBytes) }
                        val lines = buildString {
                            appendLine("${det.displayName} [${det.confidence.label}]")
                            det.magicHex?.let { appendLine("Magic: $it") }
                            det.headerFields.forEach { f -> appendLine("  ${f.key}: ${f.value}") }
                            append(det.summary)
                        }
                        TerminalExecResult(lines)
                    }
                    "hash" -> {
                        val sha = target.openInput().use { Sha256Hasher.compute(it) }
                        TerminalExecResult("$sha  ${target.name}")
                    }
                    "hex" -> {
                        val offRaw = args.getOrNull(1) ?: "0"
                        val offset = if (offRaw.startsWith("0x", ignoreCase = true)) {
                            offRaw.substring(2).toLongOrNull(16)
                        } else {
                            offRaw.toLongOrNull(10)
                        } ?: return TerminalExecResult("Invalid offset: $offRaw", isError = true)
                        val lines = target.openInput().use { BinaryPreviewReader.readHexSlice(it, offset.coerceAtLeast(0L), 256) }
                        if (lines.isEmpty()) TerminalExecResult("(no bytes at offset $offRaw)")
                        else TerminalExecResult(lines.joinToString("\n") {
                            "${Formatters.formatHexOffset(it.offset)}  ${it.bytesHex.padEnd(47)}  |${it.ascii}|"
                        })
                    }
                    "strings" -> {
                        val sample = target.openInput().use { s ->
                            val buf = ByteArray(64 * 1024)
                            var n = 0
                            while (n < buf.size) {
                                val r = s.read(buf, n, buf.size - n)
                                if (r <= 0) break
                                n += r
                            }
                            buf.copyOf(n)
                        }
                        val found = extractAsciiStrings(sample, minLen = 5, maxItems = 60)
                        TerminalExecResult(
                            if (found.isEmpty()) "(no printable ASCII strings >= 5 chars in first 64 KiB)"
                            else found.joinToString("\n")
                        )
                    }
                    "unzip-list" -> {
                        val meta = ArchiveEngine.inspectStream(target.openInput, target.name, target.sizeBytes)
                        if (meta.entries.isEmpty()) TerminalExecResult("No entries (${meta.format.displayName}).")
                        else TerminalExecResult(
                            buildString {
                                appendLine("${meta.format.displayName} — ${meta.entryCount} entry(ies)")
                                meta.entries.take(80).forEach { e ->
                                    appendLine("  ${if (e.isDirectory) "D" else "F"}  ${e.path}")
                                }
                                if (meta.entries.size > 80) append("  … (${meta.entries.size - 80} more)")
                            }
                        )
                    }
                    else -> TerminalExecResult("Unknown command: $cmd", isError = true)
                }
            }
            else -> TerminalExecResult("Unknown command: \"$cmd\". Type \"help\" for available commands.", isError = true)
        }
    }

    private fun extractAsciiStrings(bytes: ByteArray, minLen: Int, maxItems: Int): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v in 32..126) {
                sb.append(v.toChar())
            } else {
                if (sb.length >= minLen) {
                    out += sb.toString()
                    if (out.size >= maxItems) return out
                }
                sb.setLength(0)
            }
        }
        if (sb.length >= minLen && out.size < maxItems) out += sb.toString()
        return out
    }

    private fun tokenize(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in input) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens
    }
}
