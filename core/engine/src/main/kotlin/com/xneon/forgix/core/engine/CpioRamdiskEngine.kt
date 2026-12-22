package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.CpioEntryInfo
import com.xneon.forgix.core.model.CpioInspectionReport
import com.xneon.forgix.core.model.CpioRepackResult
import com.xneon.forgix.core.model.RamdiskCompression
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure-Kotlin Android Ramdisk & CPIO (SVR4 newc 070701 / crc 070702) engine.
 * Handles streaming compression detection/decompression (GZIP, XZ, BZIP2, ZSTD, LZ4 Framed,
 * LZ4 Legacy 0x184C2102, and raw CPIO), full entry listing, metadata-preserving extraction,
 * file/dir/symlink editing, recompression, and post-repack trailer/entry verification.
 */
object CpioRamdiskEngine {

    const val MANIFEST_FILE_NAME = "forgix_cpio_metadata.json"
    private const val MAX_ENTRIES = 50_000
    private const val MAX_LISTING_ENTRIES = 10_000
    private const val MAX_SINGLE_CPIO_ENTRY = 256L * 1024L * 1024L
    private const val S_IFMT = 0xF000L
    private const val S_IFDIR = 0x4000L
    private const val S_IFLNK = 0xA000L
    private const val S_IFREG = 0x8000L

    data class CpioPackSource(
        val relativePath: String,
        val isDirectory: Boolean,
        val isSymlink: Boolean = false,
        val symlinkTarget: String? = null,
        val modeOctal: String = if (isDirectory) "0755" else "0644",
        val uid: Long = 0L,
        val gid: Long = 0L,
        val mtime: Long = 0L,
        val sizeBytes: Long = 0L,
        val openInput: (() -> InputStream)? = null
    )

    data class ParsedCpioManifest(
        val compression: RamdiskCompression,
        val cpioVariant: String,
        val entriesByPath: Map<String, CpioEntryInfo>
    )

    fun detectCompression(header: ByteArray): RamdiskCompression = when {
        ByteReader.matchesAscii(header, 0, "070701") ||
            ByteReader.matchesAscii(header, 0, "070702") -> RamdiskCompression.RAW_CPIO
        ByteReader.matchesBytes(header, 0, 0x1F, 0x8B) -> RamdiskCompression.GZIP
        ByteReader.matchesBytes(header, 0, 0x02, 0x21, 0x4C, 0x18) -> RamdiskCompression.LZ4_LEGACY
        ByteReader.matchesBytes(header, 0, 0x04, 0x22, 0x4D, 0x18) -> RamdiskCompression.LZ4_FRAMED
        ByteReader.matchesBytes(header, 0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> RamdiskCompression.XZ
        ByteReader.matchesAscii(header, 0, "BZh") -> RamdiskCompression.BZIP2
        ByteReader.matchesBytes(header, 0, 0x28, 0xB5, 0x2F, 0xFD) -> RamdiskCompression.ZSTD
        else -> RamdiskCompression.UNKNOWN
    }

    fun openDecompressedStream(rawInput: InputStream, compression: RamdiskCompression): InputStream {
        val buffered = BufferedInputStream(rawInput, 64 * 1024)
        return when (compression) {
            RamdiskCompression.RAW_CPIO -> buffered
            RamdiskCompression.GZIP -> GzipCompressorInputStream(buffered)
            RamdiskCompression.LZ4_LEGACY -> Lz4LegacyInputStream(buffered)
            RamdiskCompression.LZ4_FRAMED -> FramedLZ4CompressorInputStream(buffered)
            RamdiskCompression.XZ -> XZCompressorInputStream(buffered)
            RamdiskCompression.BZIP2 -> BZip2CompressorInputStream(buffered)
            RamdiskCompression.ZSTD -> ZstdCompressorInputStream(buffered)
            RamdiskCompression.UNKNOWN -> throw IOException("Unsupported or unrecognized ramdisk compression format.")
        }
    }

    fun wrapCompressedOutput(rawOut: OutputStream, compression: RamdiskCompression): OutputStream {
        val buffered = BufferedOutputStream(rawOut, 64 * 1024)
        return when (compression) {
            RamdiskCompression.RAW_CPIO -> buffered
            RamdiskCompression.GZIP -> GzipCompressorOutputStream(buffered)
            RamdiskCompression.LZ4_LEGACY -> Lz4LegacyOutputStream(buffered)
            RamdiskCompression.LZ4_FRAMED -> FramedLZ4CompressorOutputStream(buffered)
            RamdiskCompression.XZ -> XZCompressorOutputStream(buffered)
            RamdiskCompression.BZIP2 -> BZip2CompressorOutputStream(buffered)
            RamdiskCompression.ZSTD -> ZstdCompressorOutputStream(buffered)
            RamdiskCompression.UNKNOWN -> throw IOException("Cannot compress using UNKNOWN format.")
        }
    }

    fun inspect(ramdiskFile: File): CpioInspectionReport {
        if (!ramdiskFile.exists() || ramdiskFile.length() < 16L) {
            return invalidReport(RamdiskCompression.UNKNOWN, "Ramdisk file is missing or too small (< 16 bytes).")
        }
        val hdr = ByteArray(16)
        ramdiskFile.inputStream().use { inp ->
            var n = 0
            while (n < hdr.size) {
                val r = inp.read(hdr, n, hdr.size - n)
                if (r <= 0) break
                n += r
            }
        }
        val comp = detectCompression(hdr)
        if (comp == RamdiskCompression.UNKNOWN) {
            return invalidReport(comp, "Unrecognized ramdisk compression/CPIO magic: ${ByteReader.toHex(hdr, 0, minOf(8, hdr.size))}")
        }

        val warnings = mutableListOf<String>()
        val entries = mutableListOf<CpioEntryInfo>()
        var variant = "Unknown"
        var trailerValid = false
        var dirCount = 0
        var fileCount = 0
        var symCount = 0
        var totalPayload = 0L
        var count = 0
        var truncated = false

        try {
            ramdiskFile.inputStream().use { raw ->
                openDecompressedStream(raw, comp).use { cpio ->
                    val hdrBuf = ByteArray(110)
                    while (count < MAX_ENTRIES) {
                        val readHdr = readExactOrEof(cpio, hdrBuf)
                        if (readHdr == 0) {
                            if (!trailerValid) warnings += "CPIO stream ended without TRAILER!!! marker."
                            break
                        }
                        if (readHdr < 110) {
                            warnings += "Truncated CPIO entry header ($readHdr of 110 bytes)."
                            break
                        }
                        val magic = hdrBuf.copyOfRange(0, 6).toString(Charsets.US_ASCII)
                        if (magic != "070701" && magic != "070702") {
                            warnings += "Invalid CPIO entry magic \"$magic\" at entry #$count."
                            break
                        }
                        if (variant == "Unknown") variant = magic

                        val ino = parseHexField(hdrBuf, 6)
                        val mode = parseHexField(hdrBuf, 14)
                        val uid = parseHexField(hdrBuf, 22)
                        val gid = parseHexField(hdrBuf, 30)
                        val mtime = parseHexField(hdrBuf, 46)
                        val fileSize = parseHexField(hdrBuf, 54)
                        val nameSize = parseHexField(hdrBuf, 94).toInt()
                        if (nameSize <= 0 || nameSize > 8192 || fileSize < 0L || fileSize > MAX_SINGLE_CPIO_ENTRY) {
                            warnings += "Suspicious CPIO name/file size at entry #$count (name=$nameSize, file=$fileSize)."
                            break
                        }

                        val nameBytes = ByteArray(nameSize)
                        if (!readExact(cpio, nameBytes)) {
                            warnings += "Unexpected EOF reading CPIO entry name #$count."
                            break
                        }
                        val namePad = pad4(110 + nameSize) - (110 + nameSize)
                        if (namePad > 0) skipExact(cpio, namePad.toLong())

                        val rawPath = String(nameBytes, 0, if (nameBytes.last() == 0.toByte()) nameSize - 1 else nameSize, Charsets.UTF_8)
                        if (rawPath == "TRAILER!!!") {
                            trailerValid = true
                            break
                        }

                        count++
                        val fileType = mode and S_IFMT
                        val isDir = fileType == S_IFDIR
                        val isSymlink = fileType == S_IFLNK
                        if (isDir) dirCount++ else if (isSymlink) symCount++ else fileCount++
                        totalPayload += fileSize

                        var symlinkTarget: String? = null
                        if (isSymlink && fileSize in 1L..4096L) {
                            val linkBytes = ByteArray(fileSize.toInt())
                            if (!readExact(cpio, linkBytes)) {
                                warnings += "Unexpected EOF reading symlink target for $rawPath."
                                break
                            }
                            symlinkTarget = linkBytes.toString(Charsets.UTF_8)
                        } else if (fileSize > 0L) {
                            skipExact(cpio, fileSize)
                        }
                        val dataPad = pad4(fileSize) - fileSize
                        if (dataPad > 0L) skipExact(cpio, dataPad)

                        val permBits = mode and 0xFFF
                        if (entries.size < MAX_LISTING_ENTRIES) {
                            entries += CpioEntryInfo(
                                path = rawPath.removePrefix("./").trimStart('/'),
                                modeHex = "0x" + mode.toString(16),
                                modeOctal = String.format(Locale.US, "%04o", permBits),
                                uid = uid,
                                gid = gid,
                                fileSize = fileSize,
                                mtime = mtime,
                                isDirectory = isDir,
                                isSymlink = isSymlink,
                                symlinkTarget = symlinkTarget,
                                inodeNum = ino
                            )
                        } else {
                            truncated = true
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            warnings += "CPIO inspection stopped: ${t.message ?: t::class.java.simpleName}"
            return CpioInspectionReport(
                valid = false,
                compression = comp,
                cpioVariant = variant,
                trailerValid = trailerValid,
                entryCount = count,
                directoryCount = dirCount,
                regularFileCount = fileCount,
                symlinkCount = symCount,
                totalPayloadBytes = totalPayload,
                entries = entries,
                truncatedListing = truncated,
                warnings = warnings
            )
        }

        val ok = variant != "Unknown" && trailerValid
        return CpioInspectionReport(
            valid = ok,
            compression = comp,
            cpioVariant = variant,
            trailerValid = trailerValid,
            entryCount = count,
            directoryCount = dirCount,
            regularFileCount = fileCount,
            symlinkCount = symCount,
            totalPayloadBytes = totalPayload,
            entries = entries,
            truncatedListing = truncated,
            warnings = warnings
        )
    }

    suspend fun unpack(
        ramdiskFile: File,
        onCreateDirectory: suspend (relativePath: String) -> Unit,
        onWriteFile: suspend (relativePath: String, stream: InputStream, sizeBytes: Long) -> String,
        onProgress: suspend (entriesDone: Int) -> Unit = {}
    ): Pair<CpioInspectionReport, String> {
        val hdr = ByteArray(16)
        ramdiskFile.inputStream().use { it.read(hdr) }
        val comp = detectCompression(hdr)
        if (comp == RamdiskCompression.UNKNOWN) {
            throw IOException("Unsupported ramdisk compression signature.")
        }

        var variant = "070701"
        var trailerValid = false
        val entriesMeta = mutableListOf<CpioEntryInfo>()
        val warnings = mutableListOf<String>()
        var dirCount = 0
        var fileCount = 0
        var symCount = 0
        var totalPayload = 0L
        var count = 0

        ramdiskFile.inputStream().use { raw ->
            openDecompressedStream(raw, comp).use { cpio ->
                val hdrBuf = ByteArray(110)
                while (count < MAX_ENTRIES) {
                    currentCoroutineContext().ensureActive()
                    val r = readExactOrEof(cpio, hdrBuf)
                    if (r == 0) break
                    if (r < 110) throw IOException("Truncated CPIO header ($r/110 bytes).")
                    val magic = hdrBuf.copyOfRange(0, 6).toString(Charsets.US_ASCII)
                    if (magic != "070701" && magic != "070702") {
                        throw IOException("Invalid CPIO entry magic: $magic")
                    }
                    variant = magic
                    val ino = parseHexField(hdrBuf, 6)
                    val mode = parseHexField(hdrBuf, 14)
                    val uid = parseHexField(hdrBuf, 22)
                    val gid = parseHexField(hdrBuf, 30)
                    val mtime = parseHexField(hdrBuf, 46)
                    val fileSize = parseHexField(hdrBuf, 54)
                    val nameSize = parseHexField(hdrBuf, 94).toInt()
                    if (nameSize <= 0 || nameSize > 8192 || fileSize < 0L || fileSize > MAX_SINGLE_CPIO_ENTRY) {
                        throw IOException("Out-of-bounds CPIO entry sizes.")
                    }

                    val nameBytes = ByteArray(nameSize)
                    if (!readExact(cpio, nameBytes)) throw IOException("Truncated CPIO path.")
                    val namePad = pad4(110 + nameSize) - (110 + nameSize)
                    if (namePad > 0) skipExact(cpio, namePad.toLong())

                    val rawPath = String(nameBytes, 0, if (nameBytes.last() == 0.toByte()) nameSize - 1 else nameSize, Charsets.UTF_8)
                    if (rawPath == "TRAILER!!!") {
                        trailerValid = true
                        break
                    }
                    val safeRes = ArchiveEngine.sanitizeEntryPath(rawPath.removePrefix("./"))
                    if (safeRes.isFailure) {
                        warnings += "Skipped unsafe path: $rawPath"
                        if (fileSize > 0L) skipExact(cpio, fileSize)
                        val pad = pad4(fileSize) - fileSize
                        if (pad > 0L) skipExact(cpio, pad)
                        continue
                    }
                    val safePath = safeRes.getOrThrow().trimEnd('/')
                    if (safePath == ".") {
                        if (fileSize > 0L) skipExact(cpio, fileSize)
                        val pad = pad4(fileSize) - fileSize
                        if (pad > 0L) skipExact(cpio, pad)
                        continue
                    }

                    count++
                    val fType = mode and S_IFMT
                    val isDir = fType == S_IFDIR
                    val isSymlink = fType == S_IFLNK
                    val permBits = mode and 0xFFF
                    totalPayload += fileSize

                    var symTarget: String? = null
                    when {
                        isDir -> {
                            dirCount++
                            if (safePath.isNotEmpty()) onCreateDirectory(safePath)
                            if (fileSize > 0L) skipExact(cpio, fileSize)
                        }
                        isSymlink -> {
                            symCount++
                            val lb = ByteArray(fileSize.toInt().coerceAtMost(4096))
                            if (lb.isNotEmpty() && !readExact(cpio, lb)) throw IOException("Truncated symlink data.")
                            if (fileSize > lb.size) skipExact(cpio, fileSize - lb.size)
                            symTarget = lb.toString(Charsets.UTF_8)
                        }
                        else -> {
                            fileCount++
                            onWriteFile(safePath, BoundedInputStream(cpio, fileSize), fileSize)
                        }
                    }

                    val dataPad = pad4(fileSize) - fileSize
                    if (dataPad > 0L) skipExact(cpio, dataPad)

                    entriesMeta += CpioEntryInfo(
                        path = safePath,
                        modeHex = "0x" + mode.toString(16),
                        modeOctal = String.format(Locale.US, "%04o", permBits),
                        uid = uid,
                        gid = gid,
                        fileSize = fileSize,
                        mtime = mtime,
                        isDirectory = isDir,
                        isSymlink = isSymlink,
                        symlinkTarget = symTarget,
                        inodeNum = ino
                    )
                    if (count % 50 == 0) onProgress(count)
                }
            }
        }
        onProgress(count)

        val manifestJson = buildManifestJson(comp, variant, entriesMeta)
        val report = CpioInspectionReport(
            valid = trailerValid,
            compression = comp,
            cpioVariant = variant,
            trailerValid = trailerValid,
            entryCount = count,
            directoryCount = dirCount,
            regularFileCount = fileCount,
            symlinkCount = symCount,
            totalPayloadBytes = totalPayload,
            entries = entriesMeta,
            truncatedListing = false,
            warnings = warnings
        )
        return report to manifestJson
    }

    suspend fun repackFromSources(
        sources: List<CpioPackSource>,
        compression: RamdiskCompression,
        cpioVariant: String = "070701",
        outputFile: File,
        onProgress: suspend (entriesWritten: Int) -> Unit = {}
    ): CpioRepackResult {
        val variant = if (cpioVariant == "070702") "070702" else "070701"
        outputFile.parentFile?.mkdirs()
        val sorted = sources
            .mapNotNull { src ->
                val clean = src.relativePath.replace('\\', '/').trim('/')
                if (clean.isEmpty() || clean == MANIFEST_FILE_NAME || clean == "TRAILER!!!") null
                else src.copy(relativePath = clean)
            }
            .distinctBy { it.relativePath }
            .sortedBy { it.relativePath }

        val digest = MessageDigest.getInstance("SHA-256")
        var entriesWritten = 0
        outputFile.outputStream().use { rawOut ->
            val dos = DigestOutputStream(rawOut, digest)
            wrapCompressedOutput(dos, compression).use { out ->
                var ino = 300_000L
                val buf = ByteArray(64 * 1024)
                for (src in sorted) {
                    currentCoroutineContext().ensureActive()
                    val perm = src.modeOctal.toIntOrNull(8)?.and(0xFFF)
                        ?: if (src.isDirectory) 0b111_101_101 else if (src.isSymlink) 0b111_111_111 else 0b110_100_100
                    val mode = when {
                        src.isDirectory -> S_IFDIR or perm.toLong()
                        src.isSymlink -> S_IFLNK or perm.toLong()
                        else -> S_IFREG or perm.toLong()
                    }
                    val nlink = if (src.isDirectory) 2L else 1L
                    val linkBytes = if (src.isSymlink) (src.symlinkTarget ?: "").toByteArray(Charsets.UTF_8) else null
                    val actualSize = when {
                        src.isDirectory -> 0L
                        src.isSymlink -> linkBytes!!.size.toLong()
                        else -> src.sizeBytes
                    }

                    // For 070702 (crc), compute 32-bit unsigned byte sum of payload for regular files/symlinks
                    var tempPayloadFile: File? = null
                    var crcSum = 0L
                    if (variant == "070702" && !src.isDirectory && actualSize > 0L) {
                        if (src.isSymlink) {
                            for (b in linkBytes!!) crcSum = (crcSum + (b.toInt() and 0xFF)) and 0xFFFFFFFFL
                        } else {
                            tempPayloadFile = File.createTempFile("cpio_crc_", ".tmp", outputFile.parentFile)
                            tempPayloadFile.outputStream().use { tfOut ->
                                src.openInput?.invoke()?.use { inp ->
                                    while (true) {
                                        val r = inp.read(buf)
                                        if (r <= 0) break
                                        for (i in 0 until r) crcSum = (crcSum + (buf[i].toInt() and 0xFF)) and 0xFFFFFFFFL
                                        tfOut.write(buf, 0, r)
                                    }
                                }
                            }
                        }
                    }

                    try {
                        val nameBytes = (src.relativePath + "\u0000").toByteArray(Charsets.UTF_8)
                        writeCpioHeader(
                            out = out,
                            magic = variant,
                            ino = ino++,
                            mode = mode,
                            uid = src.uid,
                            gid = src.gid,
                            nlink = nlink,
                            mtime = src.mtime,
                            filesize = actualSize,
                            namesize = nameBytes.size,
                            check = crcSum
                        )
                        out.write(nameBytes)
                        val namePad = pad4(110 + nameBytes.size) - (110 + nameBytes.size)
                        repeat(namePad) { out.write(0) }

                        if (src.isSymlink && linkBytes!!.isNotEmpty()) {
                            out.write(linkBytes)
                        } else if (!src.isDirectory && actualSize > 0L) {
                            val opener: () -> InputStream = if (tempPayloadFile != null) {
                                { tempPayloadFile.inputStream() }
                            } else {
                                src.openInput ?: { "".byteInputStream() }
                            }
                            opener().use { inp ->
                                var written = 0L
                                while (written < actualSize) {
                                    currentCoroutineContext().ensureActive()
                                    val want = minOf(buf.size.toLong(), actualSize - written).toInt()
                                    val n = inp.read(buf, 0, want)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    written += n
                                }
                                while (written < actualSize) {
                                    out.write(0)
                                    written++
                                }
                            }
                        }
                        val dataPad = pad4(actualSize) - actualSize
                        repeat(dataPad.toInt()) { out.write(0) }
                        entriesWritten++
                        if (entriesWritten % 50 == 0) onProgress(entriesWritten)
                    } finally {
                        tempPayloadFile?.delete()
                    }
                }

                // Mandatory CPIO end-of-archive TRAILER!!! record
                val trailerName = ("TRAILER!!!\u0000").toByteArray(Charsets.US_ASCII)
                writeCpioHeader(
                    out = out,
                    magic = variant,
                    ino = 0L,
                    mode = 0L,
                    uid = 0L,
                    gid = 0L,
                    nlink = 1L,
                    mtime = 0L,
                    filesize = 0L,
                    namesize = trailerName.size,
                    check = 0L
                )
                out.write(trailerName)
                val trPad = pad4(110 + trailerName.size) - (110 + trailerName.size)
                repeat(trPad) { out.write(0) }
                out.flush()
            }
            dos.flush()
        }
        onProgress(entriesWritten)

        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        val verify = inspect(outputFile)
        return CpioRepackResult(
            compression = compression,
            cpioVariant = variant,
            entriesWritten = entriesWritten,
            outputSizeBytes = outputFile.length(),
            verifiedTrailer = verify.valid && verify.trailerValid && verify.entryCount == entriesWritten,
            sha256 = sha,
            warnings = verify.warnings
        )
    }

    fun parseManifestJson(json: String): ParsedCpioManifest {
        val compName = extractStr(json, "compression") ?: RamdiskCompression.RAW_CPIO.name
        val comp = runCatching { RamdiskCompression.valueOf(compName) }.getOrDefault(RamdiskCompression.RAW_CPIO)
        val variant = extractStr(json, "cpioVariant") ?: "070701"
        val map = linkedMapOf<String, CpioEntryInfo>()
        val idxStart = json.indexOf("\"entries\"")
        if (idxStart >= 0) {
            var pos = json.indexOf('[', idxStart)
            val end = json.lastIndexOf(']')
            while (pos in 0 until end) {
                val os = json.indexOf('{', pos)
                if (os < 0 || os >= end) break
                val oe = json.indexOf('}', os)
                if (oe < 0 || oe > end) break
                val obj = json.substring(os, oe + 1)
                val p = extractStr(obj, "path")
                if (!p.isNullOrBlank()) {
                    map[p] = CpioEntryInfo(
                        path = p,
                        modeHex = extractStr(obj, "modeHex") ?: "0x81a4",
                        modeOctal = extractStr(obj, "modeOctal") ?: "0644",
                        uid = extractLong(obj, "uid") ?: 0L,
                        gid = extractLong(obj, "gid") ?: 0L,
                        fileSize = extractLong(obj, "fileSize") ?: 0L,
                        mtime = extractLong(obj, "mtime") ?: 0L,
                        isDirectory = extractBool(obj, "isDirectory") ?: false,
                        isSymlink = extractBool(obj, "isSymlink") ?: false,
                        symlinkTarget = extractStr(obj, "symlinkTarget")
                    )
                }
                pos = oe + 1
            }
        }
        return ParsedCpioManifest(comp, variant, map)
    }

    private fun writeCpioHeader(
        out: OutputStream,
        magic: String,
        ino: Long,
        mode: Long,
        uid: Long,
        gid: Long,
        nlink: Long,
        mtime: Long,
        filesize: Long,
        namesize: Int,
        check: Long
    ) {
        val hdr = String.format(
            Locale.US,
            "%s%08x%08x%08x%08x%08x%08x%08x%08x%08x%08x%08x%08x%08x",
            magic,
            ino and 0xFFFFFFFFL,
            mode and 0xFFFFFFFFL,
            uid and 0xFFFFFFFFL,
            gid and 0xFFFFFFFFL,
            nlink and 0xFFFFFFFFL,
            mtime and 0xFFFFFFFFL,
            filesize and 0xFFFFFFFFL,
            0L, 0L, 0L, 0L,
            namesize.toLong() and 0xFFFFFFFFL,
            check and 0xFFFFFFFFL
        )
        out.write(hdr.toByteArray(Charsets.US_ASCII))
    }

    private fun buildManifestJson(
        compression: RamdiskCompression,
        variant: String,
        entries: List<CpioEntryInfo>
    ): String = buildString {
        appendLine("{")
        appendLine("  \"compression\": \"${compression.name}\",")
        appendLine("  \"cpioVariant\": \"$variant\",")
        appendLine("  \"entries\": [")
        entries.forEachIndexed { idx, e ->
            val comma = if (idx < entries.lastIndex) "," else ""
            val symJson = e.symlinkTarget?.let { "\"${escJson(it)}\"" } ?: "null"
            appendLine(
                "    {\"path\":\"${escJson(e.path)}\",\"isDirectory\":${e.isDirectory},\"isSymlink\":${e.isSymlink},\"modeHex\":\"${e.modeHex}\",\"modeOctal\":\"${e.modeOctal}\",\"uid\":${e.uid},\"gid\":${e.gid},\"fileSize\":${e.fileSize},\"mtime\":${e.mtime},\"symlinkTarget\":$symJson}$comma"
            )
        }
        appendLine("  ]")
        appendLine("}")
    }

    // --- Pure Kotlin LZ4 Legacy Frame (`0x184C2102`) Decoder & Encoder ---

    private class Lz4LegacyInputStream(private val inp: InputStream) : InputStream() {
        private var headerChecked = false
        private var eof = false
        private var blockOut = ByteArray(0)
        private var blockPos = 0

        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) == 1) (b[0].toInt() and 0xFF) else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!headerChecked) {
                val magic = ByteArray(4)
                if (!readExact(inp, magic) || ByteReader.u32Le(magic, 0) != 0x184C2102L) {
                    throw IOException("Invalid LZ4 Legacy magic.")
                }
                headerChecked = true
            }
            while (blockPos >= blockOut.size) {
                if (eof) return -1
                val szBuf = ByteArray(4)
                val r = readExactOrEof(inp, szBuf)
                if (r == 0) {
                    eof = true
                    return -1
                }
                if (r < 4) throw IOException("Truncated LZ4 legacy block length.")
                val compLen = ByteReader.u32Le(szBuf, 0)
                if (compLen == 0x184C2102L) continue // chained legacy stream
                if (compLen <= 0L || compLen > 16L * 1024L * 1024L) {
                    throw IOException("Invalid LZ4 legacy block size: $compLen")
                }
                val comp = ByteArray(compLen.toInt())
                if (!readExact(inp, comp)) throw IOException("Truncated LZ4 legacy block payload.")
                blockOut = decodeLz4RawBlock(comp)
                blockPos = 0
            }
            val n = minOf(len, blockOut.size - blockPos)
            System.arraycopy(blockOut, blockPos, b, off, n)
            blockPos += n
            return n
        }
    }

    private class Lz4LegacyOutputStream(private val out: OutputStream) : OutputStream() {
        private val rawBlockBuf = ByteArrayOutputStream(256 * 1024)
        private val blockLimit = 4 * 1024 * 1024
        private var headerWritten = false
        private var closed = false

        override fun write(b: Int) {
            rawBlockBuf.write(b)
            if (rawBlockBuf.size() >= blockLimit) flushBlock()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var p = off
            var rem = len
            while (rem > 0) {
                val space = blockLimit - rawBlockBuf.size()
                val take = minOf(rem, space)
                rawBlockBuf.write(b, p, take)
                p += take
                rem -= take
                if (rawBlockBuf.size() >= blockLimit) flushBlock()
            }
        }

        override fun flush() {
            flushBlock()
            out.flush()
        }

        override fun close() {
            if (!closed) {
                closed = true
                flushBlock()
                out.flush()
                out.close()
            }
        }

        private fun flushBlock() {
            if (!headerWritten) {
                out.write(byteArrayOf(0x02, 0x21, 0x4C, 0x18))
                headerWritten = true
            }
            if (rawBlockBuf.size() == 0) return
            val src = rawBlockBuf.toByteArray()
            rawBlockBuf.reset()
            val comp = encodeLz4RawBlock(src)
            val sz = comp.size
            out.write(byteArrayOf((sz and 0xFF).toByte(), ((sz ushr 8) and 0xFF).toByte(), ((sz ushr 16) and 0xFF).toByte(), ((sz ushr 24) and 0xFF).toByte()))
            out.write(comp)
        }
    }

    private fun decodeLz4RawBlock(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(minOf(src.size * 2, 8 * 1024 * 1024))
        val ring = ByteArray(10 * 1024 * 1024)
        var outLen = 0
        var i = 0
        while (i < src.size) {
            val token = src[i++].toInt() and 0xFF
            var litLen = token ushr 4
            if (litLen == 15) {
                while (i < src.size) {
                    val add = src[i++].toInt() and 0xFF
                    litLen += add
                    if (add != 255) break
                }
            }
            if (i + litLen > src.size || outLen + litLen > ring.size) {
                throw IOException("Corrupt LZ4 block literal bounds.")
            }
            System.arraycopy(src, i, ring, outLen, litLen)
            outLen += litLen
            i += litLen
            if (i >= src.size) break
            if (i + 2 > src.size) throw IOException("Truncated LZ4 match offset.")
            val offset = (src[i].toInt() and 0xFF) or ((src[i + 1].toInt() and 0xFF) shl 8)
            i += 2
            if (offset <= 0 || offset > outLen) throw IOException("Invalid LZ4 match offset $offset at $outLen.")
            var matchLen = (token and 0x0F) + 4
            if ((token and 0x0F) == 15) {
                while (i < src.size) {
                    val add = src[i++].toInt() and 0xFF
                    matchLen += add
                    if (add != 255) break
                }
            }
            if (outLen + matchLen > ring.size) throw IOException("LZ4 decoded block exceeds 10 MiB limit.")
            var ref = outLen - offset
            repeat(matchLen) {
                ring[outLen++] = ring[ref++]
            }
        }
        out.write(ring, 0, outLen)
        return out.toByteArray()
    }

    private fun encodeLz4RawBlock(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(src.size + src.size / 128 + 16)
        if (src.isEmpty()) return ByteArray(0)
        // Simple compliant LZ4 block encoder with 4-byte hash matching (keeps literals fast and valid for all kernels)
        val table = IntArray(4096) { -1 }
        var anchor = 0
        var i = 0
        val limit = src.size - 12
        while (i < limit) {
            val seq = ((src[i].toInt() and 0xFF) shl 24) or
                ((src[i + 1].toInt() and 0xFF) shl 16) or
                ((src[i + 2].toInt() and 0xFF) shl 8) or
                (src[i + 3].toInt() and 0xFF)
            val h = ((seq * 0x9E3779B1.toInt()) ushr 20) and 4095
            val ref = table[h]
            table[h] = i
            if (ref >= 0 && i - ref in 1..65535 &&
                src[ref] == src[i] && src[ref + 1] == src[i + 1] && src[ref + 2] == src[i + 2] && src[ref + 3] == src[i + 3]
            ) {
                var matchLen = 4
                val maxMatch = src.size - 5 - i
                while (matchLen < maxMatch && src[ref + matchLen] == src[i + matchLen]) {
                    matchLen++
                }
                val litLen = i - anchor
                val tokenLit = minOf(15, litLen)
                val mlCode = matchLen - 4
                val tokenMatch = minOf(15, mlCode)
                out.write((tokenLit shl 4) or tokenMatch)
                if (litLen >= 15) {
                    var rem = litLen - 15
                    while (rem >= 255) { out.write(255); rem -= 255 }
                    out.write(rem)
                }
                if (litLen > 0) out.write(src, anchor, litLen)
                val off = i - ref
                out.write(off and 0xFF)
                out.write((off ushr 8) and 0xFF)
                if (mlCode >= 15) {
                    var rem = mlCode - 15
                    while (rem >= 255) { out.write(255); rem -= 255 }
                    out.write(rem)
                }
                i += matchLen
                anchor = i
            } else {
                i++
            }
        }
        val tailLen = src.size - anchor
        val tokenLit = minOf(15, tailLen)
        out.write(tokenLit shl 4)
        if (tailLen >= 15) {
            var rem = tailLen - 15
            while (rem >= 255) { out.write(255); rem -= 255 }
            out.write(rem)
        }
        if (tailLen > 0) out.write(src, anchor, tailLen)
        return out.toByteArray()
    }

    private fun parseHexField(hdr: ByteArray, offset: Int): Long =
        hdr.copyOfRange(offset, offset + 8).toString(Charsets.US_ASCII).toLongOrNull(16) ?: -1L

    private fun pad4(v: Int): Int = (v + 3) and 3.inv()
    private fun pad4(v: Long): Long = (v + 3L) and 3L.inv()

    private fun readExactOrEof(s: InputStream, buf: ByteArray): Int {
        var pos = 0
        while (pos < buf.size) {
            val n = s.read(buf, pos, buf.size - pos)
            if (n <= 0) break
            pos += n
        }
        return pos
    }

    private fun readExact(s: InputStream, buf: ByteArray): Boolean = readExactOrEof(s, buf) == buf.size

    private fun skipExact(s: InputStream, bytes: Long) {
        var rem = bytes
        val dump = ByteArray(4096)
        while (rem > 0L) {
            val n = s.read(dump, 0, minOf(dump.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private class BoundedInputStream(private val inp: InputStream, private var rem: Long) : InputStream() {
        override fun read(): Int {
            if (rem <= 0L) return -1
            val v = inp.read()
            if (v != -1) rem--
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (rem <= 0L) return -1
            val want = minOf(len.toLong(), rem).toInt()
            val n = inp.read(b, off, want)
            if (n > 0) rem -= n
            return n
        }
    }

    private fun escJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "")

    private fun extractStr(obj: String, key: String): String? {
        val m = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(obj) ?: return null
        return m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
    }

    private fun extractLong(obj: String, key: String): Long? =
        Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(obj)?.groupValues?.get(1)?.toLongOrNull()

    private fun extractBool(obj: String, key: String): Boolean? =
        Regex("\"$key\"\\s*:\\s*(true|false)").find(obj)?.groupValues?.get(1)?.toBooleanStrictOrNull()

    private fun invalidReport(compression: RamdiskCompression, reason: String) = CpioInspectionReport(
        valid = false,
        compression = compression,
        cpioVariant = "Unknown",
        trailerValid = false,
        entryCount = 0,
        directoryCount = 0,
        regularFileCount = 0,
        symlinkCount = 0,
        totalPayloadBytes = 0L,
        entries = emptyList(),
        truncatedListing = false,
        warnings = listOf(reason)
    )
}
