package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.DiagnosticFinding
import com.xneon.forgix.core.model.DiagnosticReport
import com.xneon.forgix.core.model.DiagnosticSeverity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import java.io.BufferedInputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Static ROM ZIP diagnostic analyzer.
 * Validates archive readability, identifies ROM layout, parses metadata & boot headers via streaming,
 * computes SHA-256, and classifies findings honestly as ERROR / WARNING / INFO / UNSUPPORTED.
 * Never claims a ROM is safe to flash from static checks alone.
 */
object DroidDoctorEngine {

    suspend fun diagnoseRomZip(
        openStream: () -> InputStream,
        fileName: String,
        fileSizeBytes: Long,
        onProgress: suspend (bytesProcessed: Long) -> Unit = {}
    ): DiagnosticReport {
        val findings = mutableListOf<DiagnosticFinding>()
        val entryNames = mutableSetOf<String>()
        val androidMeta = linkedMapOf<String, String>()
        var foundPayloadBin = false
        var foundSuperImg = false
        var foundDatBr = false
        var foundTransferList = false
        var foundUpdaterScript = false
        var foundBootImg = false
        var inspectedBootHeader = false
        var suspiciousCount = 0
        var totalEntries = 0

        val digest = MessageDigest.getInstance("SHA-256")
        var bytesRead = 0L

        try {
            openStream().use { raw ->
                val counting = CountingDigestStream(DigestInputStream(BufferedInputStream(raw, 64 * 1024), digest)) { n ->
                    bytesRead = n
                    if (n % (512 * 1024L) < 64 * 1024L) onProgress(n)
                }
                ZipArchiveInputStream(counting).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        totalEntries++
                        if (totalEntries > 50_000) {
                            findings += DiagnosticFinding(
                                DiagnosticSeverity.WARNING,
                                "ENTRY_LIMIT",
                                "Archive entry count capped",
                                "Stopped scanning past 50,000 entries to protect memory."
                            )
                            break
                        }
                        val safeResult = ArchiveEngine.sanitizeEntryPath(entry.name)
                        if (safeResult.isFailure) {
                            suspiciousCount++
                            findings += DiagnosticFinding(
                                DiagnosticSeverity.ERROR,
                                "UNSAFE_PATH",
                                "Suspicious archive entry path",
                                safeResult.exceptionOrNull()?.message ?: entry.name
                            )
                            continue
                        }
                        val path = safeResult.getOrThrow()
                        val lower = path.lowercase(Locale.US)
                        entryNames += lower

                        when {
                            lower.endsWith("payload.bin") -> foundPayloadBin = true
                            lower.endsWith("super.img") -> foundSuperImg = true
                            lower.endsWith(".new.dat.br") -> foundDatBr = true
                            lower.endsWith(".transfer.list") -> foundTransferList = true
                            lower.endsWith("meta-inf/com/google/android/updater-script") -> foundUpdaterScript = true
                            lower.endsWith("meta-inf/com/android/metadata") -> {
                                val text = readBounded(zis, 16 * 1024).toString(Charsets.UTF_8)
                                text.lineSequence().forEach { line ->
                                    val idx = line.indexOf('=')
                                    if (idx > 0) {
                                        androidMeta[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                                    }
                                }
                            }
                            lower == "boot.img" || lower.endsWith("/boot.img") -> {
                                foundBootImg = true
                                if (!inspectedBootHeader) {
                                    inspectedBootHeader = true
                                    val hdr = readBounded(zis, 4096)
                                    val plan = BootForgeEngine.analyzeHeader(hdr, maxOf(entry.size, hdr.size.toLong()), path)
                                    if (plan.valid) {
                                        findings += DiagnosticFinding(
                                            DiagnosticSeverity.INFO,
                                            "BOOT_HEADER_OK",
                                            "Boot image header verified",
                                            "$path matched ${plan.variant}, page size ${plan.pageSize} B."
                                        )
                                    } else {
                                        findings += DiagnosticFinding(
                                            DiagnosticSeverity.ERROR,
                                            "BOOT_HEADER_INVALID",
                                            "Boot image header check failed",
                                            "$path: ${plan.warnings.joinToString(" ")}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // Drain remaining bytes for accurate whole-file SHA-256
                    val drain = ByteArray(64 * 1024)
                    while (counting.read(drain) > 0) {
                        currentCoroutineContext().ensureActive()
                    }
                }
            }
        } catch (t: Throwable) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.ERROR,
                "ZIP_READ_ERROR",
                "Archive stream could not be fully read",
                t.message ?: t::class.java.simpleName
            )
        }

        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        onProgress(maxOf(bytesRead, fileSizeBytes))

        val layout = when {
            foundPayloadBin -> "A/B Seamless OTA (payload.bin)"
            foundSuperImg -> "Dynamic Partition Image (super.img)"
            foundDatBr -> "Block-based OTA (*.new.dat.br)"
            foundUpdaterScript -> "Recovery Flashable ZIP (updater-script)"
            else -> "Unrecognized / Non-standard Archive"
        }

        if (totalEntries == 0) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.ERROR,
                "EMPTY_ARCHIVE",
                "No readable ZIP entries found",
                "This file may be corrupted, truncated, or not a ZIP archive."
            )
        } else {
            findings += DiagnosticFinding(
                DiagnosticSeverity.INFO,
                "LAYOUT_DETECTED",
                "ROM layout identified",
                "Detected structure: $layout ($totalEntries entries)."
            )
        }

        if (foundDatBr && !foundTransferList) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.WARNING,
                "MISSING_TRANSFER_LIST",
                "DAT.BR found without transfer.list",
                "Brotli decompression alone cannot reconstruct partition images without matching *.transfer.list files."
            )
        }
        if (foundPayloadBin && !entryNames.any { it.endsWith("payload_properties.txt") }) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.WARNING,
                "MISSING_PAYLOAD_PROPS",
                "Missing payload_properties.txt",
                "Standard A/B OTA packages normally include payload_properties.txt alongside payload.bin."
            )
        }
        if (!foundBootImg && !foundPayloadBin && totalEntries > 0) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.WARNING,
                "NO_BOOT_IMAGE",
                "No standalone boot.img found",
                "Expected boot.img (or payload.bin containing boot) in typical ROM packages."
            )
        }
        if (androidMeta.isNotEmpty()) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.INFO,
                "METADATA_FOUND",
                "Android OTA metadata present",
                "Keys parsed: ${androidMeta.keys.joinToString(", ")}."
            )
        }
        if (suspiciousCount == 0 && totalEntries > 0) {
            findings += DiagnosticFinding(
                DiagnosticSeverity.INFO,
                "PATHS_CLEAN",
                "No path-traversal entries detected",
                "All scanned ZIP paths passed Zip-Slip normalization checks."
            )
        }

        findings += DiagnosticFinding(
            DiagnosticSeverity.UNSUPPORTED,
            "STATIC_ONLY_LIMIT",
            "Runtime compatibility & flashing safety NOT verified",
            "Static archive checks cannot verify device bootloader state, cryptographic OTA signatures, AVB chain of trust, or hardware compatibility. Do not assume a ROM is safe to flash solely from this report."
        )

        return DiagnosticReport(
            fileName = fileName,
            fileSizeBytes = fileSizeBytes,
            sha256 = sha,
            detectedLayout = layout,
            entryCount = totalEntries,
            androidMetadata = androidMeta,
            findings = findings,
            generatedAtMillis = System.currentTimeMillis()
        )
    }

    fun formatMarkdownReport(report: DiagnosticReport): String = buildString {
        appendLine("# XNEON FORGIX — DroidDoctor Diagnostic Report")
        appendLine()
        appendLine("- **File**: `${report.fileName}`")
        appendLine("- **Size**: ${Formatters.formatBytes(report.fileSizeBytes)} (${report.fileSizeBytes} bytes)")
        appendLine("- **SHA-256**: `${report.sha256}`")
        appendLine("- **Detected Layout**: ${report.detectedLayout}")
        appendLine("- **Entries Scanned**: ${report.entryCount}")
        appendLine("- **Summary**: ${report.errorCount} error(s), ${report.warningCount} warning(s), ${report.infoCount} info, ${report.unsupportedCount} unsupported")
        appendLine("- **Generated**: ${Formatters.formatTimestamp(report.generatedAtMillis)}")
        appendLine()
        if (report.androidMetadata.isNotEmpty()) {
            appendLine("## Android Metadata")
            report.androidMetadata.forEach { (k, v) -> appendLine("- `$k` = `$v`") }
            appendLine()
        }
        appendLine("## Findings")
        report.findings.forEach { f ->
            appendLine("- **[${f.severity.label.uppercase(Locale.US)}]** `${f.code}` — **${f.title}**: ${f.detail}")
        }
        appendLine()
        appendLine("_Generated by XNEON FORGIX (XNEON Technologies). Static diagnostics do not guarantee flashing safety._")
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val buf = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(buf, total, maxBytes - total)
            if (n <= 0) break
            total += n
        }
        return if (total == maxBytes) buf else buf.copyOf(total)
    }

    private class CountingDigestStream(
        private val inner: InputStream,
        private val onBytes: suspend (Long) -> Unit
    ) : InputStream() {
        private var total = 0L
        override fun read(): Int {
            val b = inner.read()
            if (b != -1) total++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = inner.read(b, off, len)
            if (n > 0) total += n
            return n
        }
    }
}
