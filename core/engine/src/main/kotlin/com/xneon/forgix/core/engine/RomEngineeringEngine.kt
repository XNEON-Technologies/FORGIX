package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.RomDeviceProfile
import com.xneon.forgix.core.model.RomInspectionReport
import com.xneon.forgix.core.model.RomRebuildResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Deflater

/**
 * Real Android ROM inspection, build.prop modification, and non-destructive streaming ROM ZIP
 * reconstruction engine. Explicitly distinguishes editable ZIP/image workflows from A/B payload.bin
 * packages and read-only filesystems.
 */
object RomEngineeringEngine {

    private val configFileNames = setOf(
        "build.prop", "prop.default", "default.prop",
        "manifest.xml", "compatibility_matrix.xml",
        "file_contexts", "property_contexts", "service_contexts",
        "ueventd.rc", "boardconfig.mk", "device.mk"
    )

    private val knownPartitionStems = setOf(
        "system", "system_ext", "product", "vendor", "odm", "vendor_dlkm",
        "system_dlkm", "odm_dlkm", "boot", "init_boot", "vendor_boot",
        "recovery", "dtbo", "vbmeta", "super"
    )

    suspend fun inspectRomZip(
        openStream: () -> InputStream,
        fileName: String,
        fileSizeBytes: Long
    ): RomInspectionReport {
        val paths = mutableListOf<String>()
        val textFiles = linkedMapOf<String, String>()
        val otaMeta = linkedMapOf<String, String>()
        val partitions = linkedSetOf<String>()
        val warnings = mutableListOf<String>()

        var hasPayloadBin = false
        var hasSuperImg = false
        var hasDatBr = false
        var hasUpdaterScript = false
        var updaterPreview: String? = null
        var bootVariant: String? = null
        var bootPageSz: Long? = null
        var entryCount = 0

        openStream().use { raw ->
            ZipArchiveInputStream(BufferedInputStream(raw, 64 * 1024)).use { zis ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > 60_000) {
                        warnings += "Stopped scanning past 60,000 ZIP entries."
                        break
                    }
                    val safeRes = ArchiveEngine.sanitizeEntryPath(entry.name)
                    if (safeRes.isFailure) {
                        warnings += "Unsafe archive entry detected: ${entry.name}"
                        continue
                    }
                    val rel = safeRes.getOrThrow().trimEnd('/')
                    if (entry.isDirectory) continue
                    paths += rel
                    val lower = rel.lowercase(Locale.US)
                    val base = lower.substringAfterLast('/')

                    when {
                        lower.endsWith("payload.bin") -> hasPayloadBin = true
                        lower.endsWith("super.img") -> {
                            hasSuperImg = true
                            partitions += "super"
                        }
                        lower.endsWith(".new.dat.br") || lower.endsWith(".new.dat") -> {
                            hasDatBr = true
                            partitions += base.substringBefore(".new.dat")
                        }
                        lower == "meta-inf/com/google/android/updater-script" -> {
                            hasUpdaterScript = true
                            updaterPreview = readBoundedText(zis, 16 * 1024)
                        }
                        lower == "meta-inf/com/android/metadata" -> {
                            val txt = readBoundedText(zis, 16 * 1024)
                            textFiles[rel] = txt
                            otaMeta.putAll(VendorConfigEngine.parseBuildProp(txt))
                        }
                        lower == "dynamic_partitions_op_list" -> {
                            val txt = readBoundedText(zis, 32 * 1024)
                            txt.lineSequence().filter { it.startsWith("add ") || it.startsWith("resize ") }
                                .forEach { l -> l.split(' ').getOrNull(1)?.let { partitions += it } }
                        }
                        base == "boot.img" || base == "init_boot.img" || base == "vendor_boot.img" -> {
                            val stem = base.substringBeforeLast('.')
                            partitions += stem
                            if (bootVariant == null) {
                                val hdr = readBoundedBytes(zis, 4096)
                                val plan = BootForgeEngine.analyzeHeader(hdr, maxOf(entry.size, hdr.size.toLong()), rel, checkPayloadBounds = false)
                                if (plan.valid) {
                                    bootVariant = plan.variant
                                    bootPageSz = plan.pageSize
                                }
                            }
                        }
                        lower.endsWith(".img") -> {
                            val stem = base.substringBeforeLast('.')
                            if (stem in knownPartitionStems) partitions += stem
                        }
                        base in configFileNames || base.startsWith("fstab") || base.endsWith(".prop") ||
                            (base.endsWith(".rc") && textFiles.size < 40) ||
                            (base.endsWith(".xml") && "/vintf/" in lower && textFiles.size < 60) -> {
                            if ((entry.size < 0L || entry.size in 1L..512_000L) && textFiles.size < 80) {
                                textFiles[rel] = readBoundedText(zis, 256 * 1024)
                            }
                        }
                    }

                    // Detect folder-style unpacked partition roots in ROM ZIPs (e.g. system/build.prop)
                    val topSeg = lower.substringBefore('/')
                    if (topSeg in knownPartitionStems) partitions += topSeg
                }
            }
        }

        val installerType = when {
            hasPayloadBin -> "A/B Seamless OTA (payload.bin)"
            hasSuperImg -> "Dynamic Partition Image Bundle (super.img)"
            hasDatBr && hasUpdaterScript -> "Block-Based Recovery OTA (*.new.dat.br + updater-script)"
            hasUpdaterScript && partitions.isNotEmpty() -> "Flashable Recovery ROM ZIP (updater-script)"
            else -> "Custom / Unstructured Archive"
        }

        val supportsZipRebuild = !hasPayloadBin && entryCount > 0
        val workflowNote = when {
            hasPayloadBin -> "A/B OTA payload.bin packages cannot be modified in-place at ZIP level cleanly without full signed OTA generator; extract partitions in PayloadForge, edit boot/EXT4 images, and export individually."
            hasDatBr -> "ZIP structure is editable (replace boot.img, updater-script, configs, or *.new.dat.br rebuilt from IMG), and output ZIP re-verifies entries & SHA-256."
            hasUpdaterScript -> "Full recovery ZIP entry replacement/addition/removal supported (build.prop, boot.img, configs, overlays)."
            else -> "ZIP files can be modified non-destructively into a new verified archive."
        }

        val profile = VendorConfigEngine.buildProfileFromArtifacts(
            label = fileName,
            sourceKind = installerType,
            relativePaths = paths,
            textFiles = textFiles,
            detectedPartitions = partitions.toList(),
            bootHeaderVariant = bootVariant,
            bootPageSize = bootPageSz
        )

        return RomInspectionReport(
            fileName = fileName,
            totalSizeBytes = fileSizeBytes,
            installerType = installerType,
            editableWorkflowNote = workflowNote,
            supportsDirectZipRebuild = supportsZipRebuild,
            partitionsDetected = partitions.toList().sorted(),
            bootImageVariant = bootVariant,
            hasPayloadBin = hasPayloadBin,
            hasSuperImg = hasSuperImg,
            hasDatBr = hasDatBr,
            hasUpdaterScript = hasUpdaterScript,
            updaterScriptPreview = updaterPreview,
            otaMetadata = otaMeta,
            profile = profile,
            warnings = warnings
        )
    }

    /**
     * Safely edits Android build.prop text preserving comments and ordering while validating keys.
     */
    fun modifyBuildProp(
        originalText: String,
        overrides: Map<String, String>,
        removeKeys: Set<String> = emptySet()
    ): String {
        val cleanOverrides = overrides.entries.associate { (k, v) ->
            val key = k.trim()
            if (key.isEmpty() || key.contains('=') || key.contains('\n')) {
                throw IOException("Invalid property key: \"$k\"")
            }
            key to v.replace("\n", "").replace("\r", "")
        }
        val writtenKeys = mutableSetOf<String>()
        val lines = mutableListOf<String>()

        originalText.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                lines += line
                return@forEach
            }
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                val key = trimmed.substring(0, eq).trim()
                if (key in removeKeys) return@forEach
                val replacement = cleanOverrides[key]
                if (replacement != null) {
                    lines += "$key=$replacement"
                    writtenKeys += key
                } else {
                    lines += line
                }
            } else {
                lines += line
            }
        }
        cleanOverrides.forEach { (k, v) ->
            if (k !in writtenKeys && k !in removeKeys) {
                lines += "$k=$v"
            }
        }
        return lines.joinToString("\n") + "\n"
    }

    /**
     * Non-destructively streams [originalZipFile] to [outputZipFile], replacing matching entries in
     * [replacements], removing paths in [removals], and appending [additions], then re-verifies the
     * rebuilt ZIP via [ArchiveEngine.inspectStream].
     */
    suspend fun rebuildModifiedRomZip(
        originalZipFile: File,
        outputZipFile: File,
        replacements: Map<String, File> = emptyMap(),
        additions: Map<String, File> = emptyMap(),
        removals: Set<String> = emptySet(),
        compressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
        onProgress: suspend (entriesProcessed: Int) -> Unit = {}
    ): RomRebuildResult {
        if (!originalZipFile.exists()) throw IOException("Source ROM ZIP file missing.")
        val normRepl = replacements.mapKeys { ArchiveEngine.sanitizeEntryPath(it.key).getOrThrow().trimEnd('/') }
        val normAdd = additions.mapKeys { ArchiveEngine.sanitizeEntryPath(it.key).getOrThrow().trimEnd('/') }
        val normRem = removals.map { ArchiveEngine.sanitizeEntryPath(it).getOrThrow().trimEnd('/') }.toSet()

        outputZipFile.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var writtenCount = 0
        var replacedCount = 0
        var addedCount = 0
        var removedCount = 0
        val writtenPaths = mutableSetOf<String>()
        val warnings = mutableListOf<String>()

        outputZipFile.outputStream().use { rawOut ->
            val dos = DigestOutputStream(rawOut, digest)
            ZipArchiveOutputStream(dos).use { zos ->
                zos.setLevel(compressionLevel.coerceIn(0, 9))

                originalZipFile.inputStream().use { rawIn ->
                    ZipArchiveInputStream(BufferedInputStream(rawIn, 64 * 1024)).use { zis ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val srcEntry = zis.nextEntry ?: break
                            val safeRes = ArchiveEngine.sanitizeEntryPath(srcEntry.name)
                            if (safeRes.isFailure) {
                                warnings += "Skipped unsafe original entry: ${srcEntry.name}"
                                continue
                            }
                            val rawPath = safeRes.getOrThrow()
                            val normPath = rawPath.trimEnd('/')
                            if (normPath in normRem) {
                                removedCount++
                                continue
                            }
                            if (!writtenPaths.add(rawPath)) continue

                            val repFile = normRepl[normPath]
                            if (srcEntry.isDirectory && repFile == null) {
                                zos.putArchiveEntry(ZipArchiveEntry(rawPath))
                                zos.closeArchiveEntry()
                                writtenCount++
                            } else if (repFile != null) {
                                val newEntry = ZipArchiveEntry(normPath)
                                zos.putArchiveEntry(newEntry)
                                repFile.inputStream().buffered(64 * 1024).use { inp ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val r = inp.read(buf)
                                        if (r <= 0) break
                                        zos.write(buf, 0, r)
                                    }
                                }
                                zos.closeArchiveEntry()
                                replacedCount++
                                writtenCount++
                            } else {
                                val outEntry = ZipArchiveEntry(normPath)
                                zos.putArchiveEntry(outEntry)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val r = zis.read(buf)
                                    if (r <= 0) break
                                    zos.write(buf, 0, r)
                                }
                                zos.closeArchiveEntry()
                                writtenCount++
                            }
                            if (writtenCount % 50 == 0) onProgress(writtenCount)
                        }
                    }
                }

                // Append additions or replacements whose paths did not exist originally
                val pendingAdds = (normAdd + normRepl.filterKeys { it !in writtenPaths })
                for ((relPath, addFile) in pendingAdds) {
                    currentCoroutineContext().ensureActive()
                    if (relPath in normRem || relPath in writtenPaths) continue
                    val outEntry = ZipArchiveEntry(relPath)
                    zos.putArchiveEntry(outEntry)
                    addFile.inputStream().buffered(64 * 1024).use { inp ->
                        while (true) {
                            val r = inp.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                        }
                    }
                    zos.closeArchiveEntry()
                    writtenPaths += relPath
                    addedCount++
                    writtenCount++
                }
                zos.finish()
            }
            dos.flush()
        }
        onProgress(writtenCount)

        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        val verifyMeta = ArchiveEngine.inspectStream(
            openStream = { outputZipFile.inputStream() },
            fileName = outputZipFile.name,
            fileSizeBytes = outputZipFile.length()
        )
        val ok = verifyMeta.entryCount == writtenCount && verifyMeta.suspiciousEntryCount == 0
        if (!ok) {
            warnings += "Post-rebuild verification count (${verifyMeta.entryCount}) differed from written ($writtenCount) or detected warnings."
        }
        return RomRebuildResult(
            outputName = outputZipFile.name,
            outputSizeBytes = outputZipFile.length(),
            entriesWritten = writtenCount,
            replacedCount = replacedCount,
            addedCount = addedCount,
            removedCount = removedCount,
            verifiedOk = ok,
            sha256 = sha,
            warnings = warnings + verifyMeta.warnings
        )
    }

    private fun readBoundedText(s: InputStream, maxBytes: Int): String =
        readBoundedBytes(s, maxBytes).toString(Charsets.UTF_8)

    private fun readBoundedBytes(s: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var pos = 0
        while (pos < maxBytes) {
            val r = s.read(out, pos, maxBytes - pos)
            if (r <= 0) break
            pos += r
        }
        return if (pos == maxBytes) out else out.copyOf(pos)
    }
}
