package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.BootComponentSlice
import com.xneon.forgix.core.model.BootDirComponentStatus
import com.xneon.forgix.core.model.BootDirectoryPlan
import com.xneon.forgix.core.model.BootImagePlan
import com.xneon.forgix.core.model.BootRepackResult
import com.xneon.forgix.core.model.BootUnpackResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Android boot / init_boot / recovery / vendor_boot parser, unpacker, and aligned repacker.
 * Supports boot image headers v0–v4 and vendor_boot headers v3–v4.
 * Strictly validates bounds and preserves original headers/alignment.
 */
object BootForgeEngine {

    private const val BUF_SIZE = 64 * 1024
    private const val V3_V4_PAGE_SIZE = 4096L
    const val HEADER_FILE_NAME = "boot_header.bin"
    const val METADATA_FILE_NAME = "boot_metadata.txt"

    private val componentMetaById = mapOf(
        "kernel" to ("kernel" to "Kernel image"),
        "ramdisk" to ("ramdisk.cpio" to "Initial ramdisk"),
        "second" to ("second" to "Second-stage bootloader"),
        "recovery_dtbo" to ("recovery_dtbo.img" to "Recovery DTBO/ACPIO"),
        "dtb" to ("dtb.img" to "Device tree blob"),
        "boot_signature" to ("boot_signature.bin" to "AVB boot signature (v4)"),
        "vendor_ramdisk" to ("vendor_ramdisk.cpio" to "Vendor ramdisk"),
        "vendor_ramdisk_table" to ("vendor_ramdisk_table.bin" to "Vendor ramdisk table (v4)"),
        "bootconfig" to ("bootconfig.txt" to "Bootconfig (v4)")
    )

    fun analyzeFile(file: File, displayName: String = file.name): BootImagePlan {
        val totalLen = file.length()
        if (totalLen < 48L) {
            return invalidPlan("File too small (< 48 bytes) for an Android boot or vendor_boot header.")
        }
        val header = ByteArray(minOf(totalLen, 4096L).toInt())
        file.inputStream().use { readFully(it, header) }
        return analyzeHeader(header, totalLen, displayName, checkPayloadBounds = true)
    }

    fun analyzeHeader(
        header: ByteArray,
        totalFileSize: Long,
        displayName: String = "boot.img",
        checkPayloadBounds: Boolean = true
    ): BootImagePlan {
        val warnings = mutableListOf<String>()
        if (ByteReader.matchesAscii(header, 0, "VNDRBOOT") && header.size >= 2112) {
            val ver = ByteReader.u32Le(header, 8).toInt()
            if (ver != 3 && ver != 4) {
                return invalidPlan("Unsupported vendor_boot header version: v$ver (supported: v3, v4).")
            }
            val pageSize = ByteReader.u32Le(header, 12)
            if (pageSize == 0L || (pageSize and (pageSize - 1L)) != 0L) {
                return invalidPlan("Invalid vendor_boot page size: $pageSize")
            }
            val vendorRamdiskSize = ByteReader.u32Le(header, 24)
            val cmdline = ByteReader.asciiZ(header, 28, 2048)
            val name = ByteReader.asciiZ(header, 2080, 16)
            val headerSize = ByteReader.u32Le(header, 2096)
            val dtbSize = ByteReader.u32Le(header, 2100)
            val ramdiskTableSize = if (ver == 4 && header.size >= 2116) ByteReader.u32Le(header, 2112) else 0L
            val bootconfigSize = if (ver == 4 && header.size >= 2128) ByteReader.u32Le(header, 2124) else 0L

            val components = mutableListOf<BootComponentSlice>()
            var cursor = alignUp(headerSize.coerceAtLeast(if (ver == 4) 2128L else 2112L), pageSize)
            if (vendorRamdiskSize > 0L) {
                components += BootComponentSlice("vendor_ramdisk", "vendor_ramdisk.cpio", cursor, vendorRamdiskSize, "Vendor ramdisk")
                cursor += alignUp(vendorRamdiskSize, pageSize)
            }
            if (dtbSize > 0L) {
                components += BootComponentSlice("dtb", "dtb.img", cursor, dtbSize, "Device tree blob")
                cursor += alignUp(dtbSize, pageSize)
            }
            if (ver == 4 && ramdiskTableSize > 0L) {
                components += BootComponentSlice("vendor_ramdisk_table", "vendor_ramdisk_table.bin", cursor, ramdiskTableSize, "Vendor ramdisk table (v4)")
                cursor += alignUp(ramdiskTableSize, pageSize)
            }
            if (ver == 4 && bootconfigSize > 0L) {
                components += BootComponentSlice("bootconfig", "bootconfig.txt", cursor, bootconfigSize, "Bootconfig (v4)")
                cursor += alignUp(bootconfigSize, pageSize)
            }
            if (checkPayloadBounds && cursor > totalFileSize) warnings += "Declared vendor_boot components end ($cursor B) beyond file size ($totalFileSize B)."

            return BootImagePlan(
                valid = true,
                variant = "vendor_boot (v$ver)",
                magic = "VNDRBOOT",
                headerVersion = ver,
                pageSize = pageSize,
                headerSize = headerSize,
                osVersionRaw = 0L,
                boardName = name,
                cmdline = cmdline,
                components = components,
                supportsRepack = !checkPayloadBounds || components.all { it.offsetBytes + it.sizeBytes <= totalFileSize },
                warnings = warnings
            )
        }

        if (!ByteReader.matchesAscii(header, 0, "ANDROID!") || header.size < 64) {
            return invalidPlan("Missing ANDROID! or VNDRBOOT header magic.")
        }

        val ver = ByteReader.u32Le(header, 40).toInt()
        if (ver !in 0..4) {
            return invalidPlan("Unsupported boot image header version: v$ver (supported: v0–v4).")
        }

        val lower = displayName.lowercase(Locale.US)
        val role = when {
            "init_boot" in lower -> "init_boot"
            "recovery" in lower -> "recovery"
            else -> "boot"
        }

        val components = mutableListOf<BootComponentSlice>()
        if (ver in 0..2) {
            val kernelSize = ByteReader.u32Le(header, 8)
            val ramdiskSize = ByteReader.u32Le(header, 16)
            val secondSize = ByteReader.u32Le(header, 24)
            val pageSize = ByteReader.u32Le(header, 36)
            val osVersionRaw = ByteReader.u32Le(header, 44)
            val name = ByteReader.asciiZ(header, 48, 16)
            val cmdline = ByteReader.asciiZ(header, 64, 512)
            val recoveryDtboSize = if (ver >= 1 && header.size >= 1648) ByteReader.u32Le(header, 1632) else 0L
            val headerSize = if (ver >= 1 && header.size >= 1648) ByteReader.u32Le(header, 1644) else pageSize
            val dtbSize = if (ver == 2 && header.size >= 1660) ByteReader.u32Le(header, 1648) else 0L

            if (pageSize == 0L || (pageSize and (pageSize - 1L)) != 0L) {
                return invalidPlan("Invalid boot image page size: $pageSize")
            }

            var cursor = pageSize
            if (kernelSize > 0L) {
                components += BootComponentSlice("kernel", "kernel", cursor, kernelSize, "Kernel image")
                cursor += alignUp(kernelSize, pageSize)
            }
            if (ramdiskSize > 0L) {
                components += BootComponentSlice("ramdisk", "ramdisk.cpio", cursor, ramdiskSize, "Initial ramdisk")
                cursor += alignUp(ramdiskSize, pageSize)
            }
            if (secondSize > 0L) {
                components += BootComponentSlice("second", "second", cursor, secondSize, "Second-stage bootloader")
                cursor += alignUp(secondSize, pageSize)
            }
            if (recoveryDtboSize > 0L) {
                components += BootComponentSlice("recovery_dtbo", "recovery_dtbo.img", cursor, recoveryDtboSize, "Recovery DTBO/ACPIO")
                cursor += alignUp(recoveryDtboSize, pageSize)
            }
            if (dtbSize > 0L) {
                components += BootComponentSlice("dtb", "dtb.img", cursor, dtbSize, "Device tree blob")
                cursor += alignUp(dtbSize, pageSize)
            }
            if (checkPayloadBounds && cursor > totalFileSize) warnings += "Declared components end ($cursor B) beyond file size ($totalFileSize B)."

            return BootImagePlan(
                valid = true,
                variant = "$role (v$ver)",
                magic = "ANDROID!",
                headerVersion = ver,
                pageSize = pageSize,
                headerSize = headerSize,
                osVersionRaw = osVersionRaw,
                boardName = name,
                cmdline = cmdline,
                components = components,
                supportsRepack = !checkPayloadBounds || components.all { it.offsetBytes + it.sizeBytes <= totalFileSize },
                warnings = warnings
            )
        }

        // v3 / v4
        val kernelSize = ByteReader.u32Le(header, 8)
        val ramdiskSize = ByteReader.u32Le(header, 12)
        val osVersionRaw = ByteReader.u32Le(header, 16)
        val headerSize = ByteReader.u32Le(header, 20)
        val cmdline = if (header.size >= 1580) ByteReader.asciiZ(header, 44, 1536) else ""
        val sigSize = if (ver == 4 && header.size >= 1584) ByteReader.u32Le(header, 1580) else 0L

        var cursor = V3_V4_PAGE_SIZE
        if (kernelSize > 0L) {
            components += BootComponentSlice("kernel", "kernel", cursor, kernelSize, "Kernel image")
            cursor += alignUp(kernelSize, V3_V4_PAGE_SIZE)
        }
        if (ramdiskSize > 0L) {
            components += BootComponentSlice("ramdisk", "ramdisk.cpio", cursor, ramdiskSize, "Generic / init_boot ramdisk")
            cursor += alignUp(ramdiskSize, V3_V4_PAGE_SIZE)
        }
        if (ver == 4 && sigSize > 0L) {
            components += BootComponentSlice("boot_signature", "boot_signature.bin", cursor, sigSize, "AVB boot signature (v4)")
            cursor += alignUp(sigSize, V3_V4_PAGE_SIZE)
        }
        if (checkPayloadBounds && cursor > totalFileSize) warnings += "Declared v$ver components end ($cursor B) beyond file size ($totalFileSize B)."

        return BootImagePlan(
            valid = true,
            variant = "$role (v$ver)",
            magic = "ANDROID!",
            headerVersion = ver,
            pageSize = V3_V4_PAGE_SIZE,
            headerSize = headerSize,
            osVersionRaw = osVersionRaw,
            boardName = "",
            cmdline = cmdline,
            components = components,
            supportsRepack = !checkPayloadBounds || components.all { it.offsetBytes + it.sizeBytes <= totalFileSize },
            warnings = warnings
        )
    }

    suspend fun unpack(
        sourceFile: File,
        displayName: String = sourceFile.name,
        onWriteComponent: suspend (fileName: String, stream: InputStream, size: Long) -> String,
        onWriteHeader: (suspend (fileName: String, headerBytes: ByteArray) -> String)? = null,
        onProgress: suspend (bytesProcessed: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): BootUnpackResult {
        val plan = analyzeFile(sourceFile, displayName)
        if (!plan.valid) throw IOException(plan.warnings.joinToString(" ").ifBlank { "Invalid boot image." })
        val total = plan.components.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        var done = 0L
        val extracted = mutableListOf<Pair<String, Long>>()
        val hashes = mutableMapOf<String, String>()
        var headerSha = ""

        RandomAccessFile(sourceFile, "r").use { raf ->
            if (onWriteHeader != null) {
                val alignedHeaderEnd = alignUp(maxOf(plan.pageSize, plan.headerSize), plan.pageSize)
                if (alignedHeaderEnd > sourceFile.length() || alignedHeaderEnd > Int.MAX_VALUE.toLong()) {
                    throw IOException("Boot header extends beyond image file length.")
                }
                val headerBytes = ByteArray(alignedHeaderEnd.toInt())
                raf.seek(0L)
                raf.readFully(headerBytes)
                headerSha = onWriteHeader(HEADER_FILE_NAME, headerBytes)
            }
            for (comp in plan.components) {
                currentCoroutineContext().ensureActive()
                if (comp.offsetBytes + comp.sizeBytes > sourceFile.length()) {
                    throw IOException("Component ${comp.id} truncated beyond file end.")
                }
                val sliceStream = RafSliceInputStream(raf, comp.offsetBytes, comp.sizeBytes)
                val sha = onWriteComponent(comp.fileName, sliceStream, comp.sizeBytes)
                done += comp.sizeBytes
                extracted += comp.fileName to comp.sizeBytes
                hashes[comp.fileName] = sha
                onProgress(done, total)
            }
        }

        val metadataText = buildString {
            appendLine("original_filename=$displayName")
            if (onWriteHeader != null) {
                appendLine("header_file=$HEADER_FILE_NAME")
                if (headerSha.isNotEmpty()) appendLine("header_sha256=$headerSha")
            }
            appendLine("variant=${plan.variant}")
            appendLine("magic=${plan.magic}")
            appendLine("header_version=${plan.headerVersion}")
            appendLine("page_size=${plan.pageSize}")
            appendLine("header_size=${plan.headerSize}")
            appendLine("os_version_raw=0x${plan.osVersionRaw.toString(16)}")
            appendLine("board_name=${plan.boardName}")
            appendLine("cmdline=${plan.cmdline}")
            extracted.forEach { (name, sz) ->
                appendLine("component.$name.size=$sz")
                appendLine("component.$name.sha256=${hashes[name].orEmpty()}")
            }
        }
        return BootUnpackResult(plan.variant, plan.headerVersion, extracted, metadataText, hashes)
    }

    fun parseMetadataText(metadataText: String?): Map<String, String> {
        if (metadataText.isNullOrBlank()) return emptyMap()
        val map = linkedMapOf<String, String>()
        metadataText.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val eq = trimmed.indexOf('=')
            if (eq > 0) {
                map[trimmed.substring(0, eq).trim()] = trimmed.substring(eq + 1).trim()
            }
        }
        return map
    }

    fun expectedComponentOrder(magic: String, headerVersion: Int): List<String> = when {
        magic == "VNDRBOOT" && headerVersion == 4 -> listOf("vendor_ramdisk", "dtb", "vendor_ramdisk_table", "bootconfig")
        magic == "VNDRBOOT" -> listOf("vendor_ramdisk", "dtb")
        headerVersion in 0..2 -> listOf("kernel", "ramdisk", "second", "recovery_dtbo", "dtb")
        headerVersion == 4 -> listOf("kernel", "ramdisk", "boot_signature")
        else -> listOf("kernel", "ramdisk")
    }

    fun extractAlignedHeaderBytes(bootImageFile: File, displayName: String = bootImageFile.name): ByteArray {
        val plan = analyzeFile(bootImageFile, displayName)
        if (!plan.valid) {
            throw IOException(plan.warnings.joinToString(" ").ifBlank { "Invalid boot image header." })
        }
        val alignedHeaderEnd = alignUp(maxOf(plan.pageSize, plan.headerSize), plan.pageSize)
        if (alignedHeaderEnd <= 0L || alignedHeaderEnd > bootImageFile.length() || alignedHeaderEnd > 16L * 1024L * 1024L) {
            throw IOException("Invalid or truncated aligned header size: $alignedHeaderEnd bytes.")
        }
        val bytes = ByteArray(alignedHeaderEnd.toInt())
        RandomAccessFile(bootImageFile, "r").use { raf ->
            raf.seek(0L)
            raf.readFully(bytes)
        }
        return bytes
    }

    /**
     * Validates an unpacked BootForge directory before repacking.
     * Requires either boot_header.bin (written by BootForge v1.0.2+) or a valid original boot/vendor_boot image.
     */
    fun inspectUnpackedDirectory(
        headerBytes: ByteArray?,
        headerSourceLabel: String,
        metadataText: String?,
        fileSizes: Map<String, Long>,
        fileSha256: Map<String, String> = emptyMap(),
        fallbackDisplayName: String = "boot.img"
    ): BootDirectoryPlan {
        if (headerBytes == null || headerBytes.size < 48) {
            return invalidDirectoryPlan(
                "Missing $HEADER_FILE_NAME (or original boot/vendor_boot .img) in the selected folder. " +
                    "Unpack with BootForge v1.0.2+ or place the original .img inside this folder to preserve header metadata."
            )
        }
        val meta = parseMetadataText(metadataText)
        val originalName = meta["original_filename"]?.takeIf { it.isNotBlank() } ?: fallbackDisplayName
        val plan = analyzeHeader(headerBytes, Long.MAX_VALUE, originalName, checkPayloadBounds = false)
        if (!plan.valid) {
            return invalidDirectoryPlan(
                plan.warnings.joinToString(" ").ifBlank { "Header file in selected folder is invalid." }
            )
        }
        val requiredHeaderLen = alignUp(maxOf(plan.pageSize, plan.headerSize), plan.pageSize)
        if (headerBytes.size.toLong() < requiredHeaderLen) {
            return invalidDirectoryPlan(
                "Header template ($headerSourceLabel) is truncated (${headerBytes.size} B, expected $requiredHeaderLen B)."
            )
        }

        val warnings = mutableListOf<String>()
        val missingRequired = mutableListOf<String>()
        val declaredIds = plan.components.associateBy { it.id }
        val statuses = mutableListOf<BootDirComponentStatus>()
        var anyModified = false

        for (id in expectedComponentOrder(plan.magic, plan.headerVersion)) {
            val (defaultName, desc) = componentMetaById[id] ?: continue
            val declared = declaredIds[id]
            val actualSize = fileSizes[defaultName]
            val present = actualSize != null
            val expectedSz = declared?.sizeBytes ?: meta["component.$defaultName.size"]?.toLongOrNull() ?: 0L
            val expectedHash = meta["component.$defaultName.sha256"]?.takeIf { it.isNotBlank() }

            if (declared != null && !present) {
                missingRequired += defaultName
            }
            if (!present && declared == null) {
                continue
            }
            val actualHash = fileSha256[defaultName]
            val modified = present && (
                (expectedSz > 0L && actualSize != expectedSz) ||
                    (declared == null && (actualSize ?: 0L) > 0L) ||
                    (expectedHash != null && actualHash != null && !expectedHash.equals(actualHash, ignoreCase = true))
                )
            if (modified) anyModified = true
            statuses += BootDirComponentStatus(
                id = id,
                fileName = defaultName,
                sizeBytes = actualSize ?: 0L,
                expectedSizeBytes = expectedSz,
                expectedSha256 = expectedHash,
                present = present,
                modified = modified,
                description = desc
            )
        }

        if (missingRequired.isNotEmpty()) {
            warnings += "Missing required component file(s): ${missingRequired.joinToString(", ")}."
        }
        if (anyModified && declaredIds.containsKey("boot_signature")) {
            warnings += "One or more components changed; existing AVB boot_signature.bin may no longer validate."
        }
        if (meta.isEmpty()) {
            warnings += "No $METADATA_FILE_NAME found; repacking solely from $headerSourceLabel and detected component files."
        }

        return BootDirectoryPlan(
            valid = missingRequired.isEmpty(),
            variant = plan.variant,
            magic = plan.magic,
            headerVersion = plan.headerVersion,
            pageSize = plan.pageSize,
            headerSize = plan.headerSize,
            boardName = plan.boardName,
            cmdline = plan.cmdline,
            headerSourceLabel = headerSourceLabel,
            originalFileName = originalName,
            components = statuses,
            missingRequiredComponents = missingRequired,
            warnings = warnings
        )
    }

    /**
     * Repacks a supported boot/vendor_boot image from an original template image, optionally
     * replacing one or more component byte payloads while preserving all header metadata and page alignment.
     */
    suspend fun repack(
        originalFile: File,
        outputStream: OutputStream,
        outputName: String,
        replacements: Map<String, File>,
        displayName: String = originalFile.name,
        onProgress: suspend (bytesWritten: Long) -> Unit = {}
    ): BootRepackResult {
        val plan = analyzeFile(originalFile, displayName)
        if (!plan.valid || !plan.supportsRepack) {
            throw IOException("Boot image cannot be repacked safely: ${plan.warnings.joinToString(" ")}")
        }
        val headerBytes = extractAlignedHeaderBytes(originalFile, displayName)
        val providers = mutableMapOf<String, Pair<Long, () -> InputStream>>()
        for (id in expectedComponentOrder(plan.magic, plan.headerVersion)) {
            val rep = replacements[id]
            if (rep != null) {
                providers[id] = rep.length() to { rep.inputStream() }
            } else {
                val orig = plan.components.firstOrNull { it.id == id }
                if (orig != null && orig.sizeBytes > 0L) {
                    providers[id] = orig.sizeBytes to {
                        val raf = RandomAccessFile(originalFile, "r")
                        ClosingRafSliceInputStream(raf, orig.offsetBytes, orig.sizeBytes)
                    }
                }
            }
        }
        val warnings = mutableListOf<String>()
        if (replacements.isNotEmpty() && plan.components.any { it.id == "boot_signature" }) {
            warnings += "Original AVB boot signature may no longer validate after replacing components."
        }
        return repackWithHeaderBytes(headerBytes, plan, providers, outputStream, outputName, warnings, onProgress)
    }

    /**
     * Repacks a supported boot/vendor_boot image purely from an unpacked directory's header template
     * (`boot_header.bin` or original image header bytes) and component files.
     */
    suspend fun repackFromDirectory(
        headerBytes: ByteArray,
        componentFiles: Map<String, File>,
        outputStream: OutputStream,
        outputName: String,
        displayName: String = "boot.img",
        onProgress: suspend (bytesWritten: Long) -> Unit = {}
    ): BootRepackResult {
        val plan = analyzeHeader(headerBytes, Long.MAX_VALUE, displayName, checkPayloadBounds = false)
        if (!plan.valid) {
            throw IOException("Cannot repack from directory: ${plan.warnings.joinToString(" ")}")
        }
        val alignedHeaderEnd = alignUp(maxOf(plan.pageSize, plan.headerSize), plan.pageSize)
        if (headerBytes.size.toLong() < alignedHeaderEnd) {
            throw IOException("Header template is truncated (${headerBytes.size} B, expected $alignedHeaderEnd B).")
        }
        val headerCopy = headerBytes.copyOf(alignedHeaderEnd.toInt())
        val order = expectedComponentOrder(plan.magic, plan.headerVersion)
        val declaredIds = plan.components.map { it.id }.toSet()
        val missing = order.filter { it in declaredIds && componentFiles[it]?.exists() != true }
        if (missing.isNotEmpty()) {
            val names = missing.joinToString(", ") { componentMetaById[it]?.first ?: it }
            throw IOException("Missing required unpacked component file(s): $names")
        }
        val providers = mutableMapOf<String, Pair<Long, () -> InputStream>>()
        for (id in order) {
            val file = componentFiles[id]
            if (file != null && file.exists() && file.length() > 0L) {
                providers[id] = file.length() to { file.inputStream() }
            }
        }
        val warnings = mutableListOf<String>()
        if (declaredIds.contains("boot_signature")) {
            warnings += "If components were modified, the existing AVB boot signature may no longer validate."
        }
        return repackWithHeaderBytes(headerCopy, plan, providers, outputStream, outputName, warnings, onProgress)
    }

    private suspend fun repackWithHeaderBytes(
        rawHeaderBytes: ByteArray,
        plan: BootImagePlan,
        componentProviders: Map<String, Pair<Long, () -> InputStream>>,
        outputStream: OutputStream,
        outputName: String,
        initialWarnings: List<String>,
        onProgress: suspend (bytesWritten: Long) -> Unit
    ): BootRepackResult {
        val headerBytes = rawHeaderBytes.copyOf()
        val order = expectedComponentOrder(plan.magic, plan.headerVersion)
        val sizes = order.associateWith { componentProviders[it]?.first ?: 0L }
        val bb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)

        if (plan.magic == "VNDRBOOT") {
            bb.putInt(24, (sizes["vendor_ramdisk"] ?: 0L).toInt())
            bb.putInt(2100, (sizes["dtb"] ?: 0L).toInt())
            if (plan.headerVersion == 4 && headerBytes.size >= 2128) {
                bb.putInt(2112, (sizes["vendor_ramdisk_table"] ?: 0L).toInt())
                bb.putInt(2124, (sizes["bootconfig"] ?: 0L).toInt())
            }
        } else if (plan.headerVersion in 0..2) {
            bb.putInt(8, (sizes["kernel"] ?: 0L).toInt())
            bb.putInt(16, (sizes["ramdisk"] ?: 0L).toInt())
            bb.putInt(24, (sizes["second"] ?: 0L).toInt())
            var recDtboOffset = plan.pageSize
            recDtboOffset += alignUp(sizes["kernel"] ?: 0L, plan.pageSize)
            recDtboOffset += alignUp(sizes["ramdisk"] ?: 0L, plan.pageSize)
            recDtboOffset += alignUp(sizes["second"] ?: 0L, plan.pageSize)
            if (plan.headerVersion >= 1 && headerBytes.size >= 1648) {
                val rSz = sizes["recovery_dtbo"] ?: 0L
                bb.putInt(1632, rSz.toInt())
                bb.putLong(1636, if (rSz > 0L) recDtboOffset else 0L)
            }
            if (plan.headerVersion == 2 && headerBytes.size >= 1660) {
                bb.putInt(1648, (sizes["dtb"] ?: 0L).toInt())
            }
        } else {
            bb.putInt(8, (sizes["kernel"] ?: 0L).toInt())
            bb.putInt(12, (sizes["ramdisk"] ?: 0L).toInt())
            if (plan.headerVersion == 4 && headerBytes.size >= 1584) {
                bb.putInt(1580, (sizes["boot_signature"] ?: 0L).toInt())
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val outBuf = java.io.BufferedOutputStream(outputStream, 128 * 1024)
        var totalWritten = 0L
        val padZeroBuf = ByteArray(8192)

        outBuf.write(headerBytes)
        digest.update(headerBytes)
        totalWritten += headerBytes.size

        val buf = ByteArray(128 * 1024)
        for (id in order) {
            val provider = componentProviders[id] ?: continue
            val (sz, opener) = provider
            if (sz <= 0L) continue
            opener().use { input ->
                var compWritten = 0L
                while (compWritten < sz) {
                    currentCoroutineContext().ensureActive()
                    val want = minOf(buf.size.toLong(), sz - compWritten).toInt()
                    val n = input.read(buf, 0, want)
                    if (n <= 0) break
                    outBuf.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    compWritten += n
                    totalWritten += n
                    onProgress(totalWritten)
                }
                val pad = alignUp(compWritten, plan.pageSize) - compWritten
                if (pad > 0L) {
                    writeZerosReused(outBuf, digest, padZeroBuf, pad)
                    totalWritten += pad
                }
            }
        }
        outBuf.flush()

        val sha = ByteReader.toHexLower(digest.digest())
        return BootRepackResult(outputName, totalWritten, plan.headerVersion, sha, initialWarnings)
    }

    /**
     * Validates a generated/repacked boot or vendor_boot image file's header structure, page alignment,
     * and component boundaries. Returns `(valid, warnings)`.
     */
    fun verifyBootImage(bootFile: File, displayName: String = bootFile.name): Pair<Boolean, List<String>> {
        val plan = analyzeFile(bootFile, displayName)
        if (!plan.valid) return false to plan.warnings
        val len = bootFile.length()
        val problems = plan.warnings.toMutableList()
        if (plan.pageSize <= 0L) problems += "Invalid page size (${plan.pageSize})."
        for (c in plan.components) {
            if (c.offsetBytes % plan.pageSize != 0L) {
                problems += "Component ${c.id} offset 0x${c.offsetBytes.toString(16)} is not page-aligned (${plan.pageSize} B)."
            }
            if (c.offsetBytes + c.sizeBytes > len) {
                problems += "Component ${c.id} extends beyond image length ($len B)."
            }
        }
        return (problems.isEmpty() && plan.supportsRepack) to problems
    }

    private fun invalidDirectoryPlan(reason: String) = BootDirectoryPlan(
        valid = false,
        variant = "Invalid Directory",
        magic = "",
        headerVersion = -1,
        pageSize = 0L,
        headerSize = 0L,
        boardName = "",
        cmdline = "",
        headerSourceLabel = "",
        originalFileName = "boot.img",
        components = emptyList(),
        missingRequiredComponents = emptyList(),
        warnings = listOf(reason)
    )

    private fun invalidPlan(reason: String) = BootImagePlan(
        valid = false, variant = "Unsupported / Invalid", magic = "", headerVersion = -1,
        pageSize = 0L, headerSize = 0L, osVersionRaw = 0L, boardName = "", cmdline = "",
        components = emptyList(), supportsRepack = false, warnings = listOf(reason)
    )

    private fun alignUp(value: Long, alignment: Long): Long {
        if (alignment <= 0L) return value
        val rem = value % alignment
        return if (rem == 0L) value else value + (alignment - rem)
    }

    private fun writeZerosReused(out: OutputStream, digest: MessageDigest, zeros: ByteArray, count: Long) {
        var left = count
        while (left > 0L) {
            val n = minOf(left, zeros.size.toLong()).toInt()
            out.write(zeros, 0, n)
            digest.update(zeros, 0, n)
            left -= n
        }
    }

    private fun readFully(stream: InputStream, dest: ByteArray) {
        var pos = 0
        while (pos < dest.size) {
            val n = stream.read(dest, pos, dest.size - pos)
            if (n <= 0) break
            pos += n
        }
    }

    private class RafSliceInputStream(
        private val raf: RandomAccessFile,
        startOffset: Long,
        private var remaining: Long
    ) : InputStream() {
        init {
            raf.seek(startOffset)
        }

        override fun read(): Int {
            if (remaining <= 0L) return -1
            val b = raf.read()
            if (b != -1) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val want = minOf(len.toLong(), remaining).toInt()
            val n = raf.read(b, off, want)
            if (n > 0) remaining -= n
            return n
        }
    }

    private class ClosingRafSliceInputStream(
        private val raf: RandomAccessFile,
        startOffset: Long,
        remaining: Long
    ) : InputStream() {
        private val inner = RafSliceInputStream(raf, startOffset, remaining)
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
        override fun close() = raf.close()
    }
}
