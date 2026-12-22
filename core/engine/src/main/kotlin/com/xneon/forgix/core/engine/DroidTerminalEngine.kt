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
                  man <cmd>            Detailed help for a command
                  about                Product identity & credits
                  pwd                  Show current linked workspace
                  ls                   List files in active workspace
                  stat <file>          Show size, modified date & format
                  inspect <file>       Run magic-byte header inspection
                  boot <file>          Parse ANDROID! / VNDRBOOT header summary
                  dtb <file>           Inspect Device Tree Blob (.dtb) summary
                  elf <file>           Inspect ELF32/ELF64 header summary
                  prop <file>          Parse Android .prop key=value file
                  cat <file> [lines]   Read bounded UTF-8 text lines
                  head <file> [lines]  Show first N lines (default 20)
                  grep <pat> <file>    Search lines inside UTF-8 text file
                  cmp <f1> <f2>        Compare sizes and SHA-256 of 2 files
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
            "man" -> {
                val topic = args.firstOrNull()?.lowercase(Locale.US)
                    ?: return TerminalExecResult("Usage: man <command>", isError = true)
                val desc = when (topic) {
                    "boot" -> "boot <file> — Reads first 4 KiB and validates ANDROID! v0–v4 or VNDRBOOT v3–v4 layout."
                    "dtb" -> "dtb <file> — Parses FDT header, nodes, and property count (up to 4 MiB)."
                    "elf" -> "elf <file> — Parses ELF32/ELF64 architecture, entry point, program & section headers."
                    "prop" -> "prop <file> — Parses key=value Android properties (ignoring comments)."
                    "grep" -> "grep <pattern> <file> — Case-insensitive search across up to 512 KiB of text."
                    "cmp" -> "cmp <file1> <file2> — Compares byte length and streaming SHA-256 checksums."
                    else -> "Non-root controlled workspace command \"$topic\". Type \"help\" for summary."
                }
                TerminalExecResult(desc)
            }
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
            "stat", "inspect", "boot", "dtb", "elf", "prop", "cat", "head", "hash", "hex", "strings", "unzip-list" -> {
                val targetName = args.firstOrNull()
                    ?: return TerminalExecResult("Usage: $cmd <filename>", isError = true)
                val target = workspaceFiles.firstOrNull { it.name == targetName }
                    ?: workspaceFiles.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
                    ?: return TerminalExecResult("File not found in active workspace: $targetName", isError = true)
                if (target.isDirectory) {
                    return TerminalExecResult("$targetName is a directory.", isError = true)
                }
                when (cmd) {
                    "boot" -> {
                        val hdr = target.openInput().use { readBounded(it, 4096) }
                        val p = BootForgeEngine.analyzeHeader(hdr, target.sizeBytes, target.name, checkPayloadBounds = false)
                        if (!p.valid) TerminalExecResult(p.warnings.joinToString("\n"), isError = true)
                        else TerminalExecResult(
                            "${p.variant} (${p.magic}) page=${p.pageSize}B\n" +
                                p.components.joinToString("\n") { "  ${it.fileName}: ${Formatters.formatBytes(it.sizeBytes)} @ 0x${it.offsetBytes.toString(16)}" }
                        )
                    }
                    "dtb" -> {
                        val bytes = target.openInput().use { readBounded(it, 4 * 1024 * 1024) }
                        val rep = FirmwareParsers.parseDtb(bytes, target.sizeBytes)
                        if (!rep.valid) TerminalExecResult(rep.warnings.joinToString("\n"), isError = true)
                        else TerminalExecResult("DTB v${rep.version}: ${rep.nodes.size} nodes, ${rep.properties.size} props, total=${rep.totalSize} B")
                    }
                    "elf" -> {
                        val bytes = target.openInput().use { readBounded(it, 2 * 1024 * 1024) }
                        val rep = FirmwareParsers.parseElf(bytes, target.sizeBytes, target.name)
                        if (!rep.valid) TerminalExecResult(rep.warnings.joinToString("\n"), isError = true)
                        else TerminalExecResult("${rep.elfClass} ${rep.endianness} | ${rep.machine} | ${rep.objectType} | entry=0x${rep.entryPoint.toString(16)} | PH=${rep.programHeaderCount} SH=${rep.sectionHeaderCount}")
                    }
                    "prop" -> {
                        val txt = target.openInput().use { readBounded(it, 512 * 1024).toString(Charsets.UTF_8) }
                        val props = VendorConfigEngine.parseBuildProp(txt)
                        TerminalExecResult(
                            if (props.isEmpty()) "(no properties found)"
                            else props.entries.take(80).joinToString("\n") { "${it.key}=${it.value}" }
                        )
                    }
                    "cat", "head" -> {
                        val maxLines = args.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 300) ?: if (cmd == "head") 20 else 120
                        val txt = target.openInput().use { readBounded(it, 256 * 1024).toString(Charsets.UTF_8) }
                        val linesList = txt.lines()
                        val shown = linesList.take(maxLines).joinToString("\n")
                        val tail = if (linesList.size > maxLines) "\n… (${linesList.size - maxLines} more lines)" else ""
                        TerminalExecResult(shown + tail)
                    }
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
            "grep" -> {
                if (args.size < 2) return TerminalExecResult("Usage: grep <pattern> <filename>", isError = true)
                val pat = args[0]
                val targetName = args[1]
                val target = workspaceFiles.firstOrNull { it.name == targetName }
                    ?: workspaceFiles.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
                    ?: return TerminalExecResult("File not found: $targetName", isError = true)
                if (target.isDirectory) return TerminalExecResult("$targetName is a directory.", isError = true)
                val txt = target.openInput().use { readBounded(it, 512 * 1024).toString(Charsets.UTF_8) }
                val hits = txt.lines().mapIndexedNotNull { idx, line ->
                    if (line.contains(pat, ignoreCase = true)) "${idx + 1}: $line" else null
                }
                TerminalExecResult(
                    if (hits.isEmpty()) "(no matches for \"$pat\")"
                    else hits.take(80).joinToString("\n")
                )
            }
            "cmp" -> {
                if (args.size < 2) return TerminalExecResult("Usage: cmp <file1> <file2>", isError = true)
                val f1 = workspaceFiles.firstOrNull { it.name.equals(args[0], ignoreCase = true) }
                    ?: return TerminalExecResult("File not found: ${args[0]}", isError = true)
                val f2 = workspaceFiles.firstOrNull { it.name.equals(args[1], ignoreCase = true) }
                    ?: return TerminalExecResult("File not found: ${args[1]}", isError = true)
                val sha1 = f1.openInput().use { Sha256Hasher.compute(it) }
                val sha2 = f2.openInput().use { Sha256Hasher.compute(it) }
                val identical = f1.sizeBytes == f2.sizeBytes && sha1 == sha2
                TerminalExecResult(
                    "Identical: ${if (identical) "YES (byte-for-byte)" else "NO"}\n" +
                        "  ${f1.name}: ${f1.sizeBytes} B | $sha1\n" +
                        "  ${f2.name}: ${f2.sizeBytes} B | $sha2"
                )
            }
            else -> TerminalExecResult("Unknown command: \"$cmd\". Type \"help\" for available commands.", isError = true)
        }
    }

    private fun readBounded(inp: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var pos = 0
        while (pos < maxBytes) {
            val r = inp.read(out, pos, maxBytes - pos)
            if (r <= 0) break
            pos += r
        }
        return if (pos == maxBytes) out else out.copyOf(pos)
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
