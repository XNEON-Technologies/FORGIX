package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ArchiveCreationResult
import com.xneon.forgix.core.model.ArchiveEntryInfo
import com.xneon.forgix.core.model.ArchiveExtractionResult
import com.xneon.forgix.core.model.ArchiveFormat
import com.xneon.forgix.core.model.ArchiveMetadata
import com.xneon.forgix.core.model.ArchiveSecurityPolicy
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.brotli.dec.BrotliInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Deflater

/**
 * Streaming archive browser, extractor, text previewer, and ZIP creator with strict
 * Zip-Slip path traversal guards, symlink rejection, and configurable archive-bomb limits.
 */
object ArchiveEngine {

    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val MAX_LISTING_ENTRIES = 10_000

    private val nestedArchiveExtensions = setOf("zip", "apk", "tar", "gz", "tgz", "xz", "txz", "bz2", "7z", "zst", "lz4", "br")

    fun detectFormat(fileName: String, header: ByteArray): ArchiveFormat {
        val lower = fileName.lowercase(Locale.US)
        return when {
            ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x03, 0x04) ||
                ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x05, 0x06) ||
                ByteReader.matchesBytes(header, 0, 0x50, 0x4B, 0x07, 0x08) -> ArchiveFormat.ZIP
            ByteReader.matchesBytes(header, 0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> ArchiveFormat.SEVEN_Z
            ByteReader.matchesBytes(header, 0, 0x1F, 0x8B) ->
                if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) ArchiveFormat.TAR_GZ else ArchiveFormat.GZIP
            ByteReader.matchesBytes(header, 0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) ->
                if (lower.endsWith(".tar.xz") || lower.endsWith(".txz")) ArchiveFormat.TAR_XZ else ArchiveFormat.XZ
            ByteReader.matchesAscii(header, 0, "BZh") ->
                if (lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz")) ArchiveFormat.TAR_BZ2 else ArchiveFormat.BZIP2
            ByteReader.matchesBytes(header, 0, 0x28, 0xB5, 0x2F, 0xFD) ->
                if (lower.endsWith(".tar.zst") || lower.endsWith(".tzst")) ArchiveFormat.TAR_ZST else ArchiveFormat.ZSTD
            ByteReader.matchesBytes(header, 0, 0x04, 0x22, 0x4D, 0x18) -> ArchiveFormat.LZ4_FRAMED
            ByteReader.matchesAscii(header, 257, "ustar") -> ArchiveFormat.TAR
            lower.endsWith(".br") -> ArchiveFormat.BROTLI
            else -> ArchiveFormat.UNSUPPORTED
        }
    }

    fun sanitizeEntryPath(rawName: String): Result<String> {
        if (rawName.isEmpty()) return Result.failure(IOException("Empty entry name."))
        if (rawName.contains('\u0000')) return Result.failure(IOException("Entry path contains NUL byte."))
        val normalized = rawName.replace('\\', '/')
        if (normalized.startsWith('/')) {
            return Result.failure(IOException("Absolute archive path blocked: $rawName"))
        }
        if (normalized.length >= 2 && normalized[1] == ':' && normalized[0].isLetter()) {
            return Result.failure(IOException("Drive-qualified path blocked: $rawName"))
        }
        val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) {
            return Result.failure(IOException("Path traversal entry blocked: $rawName"))
        }
        if (segments.isEmpty()) {
            return Result.failure(IOException("Invalid empty normalized path: $rawName"))
        }
        val trailingSlash = if (normalized.endsWith('/')) "/" else ""
        return Result.success(segments.joinToString("/") + trailingSlash)
    }

    fun strippedSingleStreamName(fileName: String, format: ArchiveFormat): String {
        val base = when (format) {
            ArchiveFormat.GZIP -> fileName.removeSuffix(".gz").removeSuffix(".GZ")
            ArchiveFormat.XZ -> fileName.removeSuffix(".xz").removeSuffix(".XZ")
            ArchiveFormat.BZIP2 -> fileName.removeSuffix(".bz2").removeSuffix(".BZ2")
            ArchiveFormat.BROTLI -> fileName.removeSuffix(".br").removeSuffix(".BR")
            ArchiveFormat.ZSTD -> fileName.removeSuffix(".zst").removeSuffix(".ZST")
            ArchiveFormat.LZ4_FRAMED -> fileName.removeSuffix(".lz4").removeSuffix(".LZ4")
            else -> fileName
        }
        val candidate = if (base == fileName || base.isBlank()) "$fileName.out" else base
        return sanitizeEntryPath(candidate.substringAfterLast('/')).getOrDefault("extracted.bin")
    }

    suspend fun inspectStream(
        openStream: () -> InputStream,
        fileName: String,
        fileSizeBytes: Long,
        seekableFileProvider: (() -> File)? = null,
        policy: ArchiveSecurityPolicy = ArchiveSecurityPolicy()
    ): ArchiveMetadata {
        val header = openStream().use { readHeader(it, 8192) }
        val format = detectFormat(fileName, header)
        if (format == ArchiveFormat.UNSUPPORTED) {
            return ArchiveMetadata(
                fileName = fileName,
                format = format,
                fileSizeBytes = fileSizeBytes,
                entryCount = 0,
                totalUncompressedBytes = 0L,
                totalCompressedBytes = fileSizeBytes,
                suspiciousEntryCount = 0,
                unsupportedEntryCount = 0,
                warnings = listOf("Unsupported or unrecognized archive format."),
                entries = emptyList()
            )
        }

        if (format == ArchiveFormat.SEVEN_Z) {
            val file = seekableFileProvider?.invoke()
                ?: throw IOException("7-Zip requires a seekable local file handle.")
            return inspectSevenZ(file, fileName, fileSizeBytes, policy)
        }

        if (!format.isMultiEntry) {
            val targetName = strippedSingleStreamName(fileName, format)
            val entry = ArchiveEntryInfo(
                path = targetName,
                isDirectory = false,
                uncompressedSize = -1L,
                compressedSize = fileSizeBytes,
                lastModifiedMillis = 0L,
                compressionMethod = format.displayName,
                isNestedArchiveCandidate = targetName.substringAfterLast('.', "").lowercase(Locale.US) in nestedArchiveExtensions
            )
            return ArchiveMetadata(
                fileName = fileName,
                format = format,
                fileSizeBytes = fileSizeBytes,
                entryCount = 1,
                totalUncompressedBytes = -1L,
                totalCompressedBytes = fileSizeBytes,
                suspiciousEntryCount = 0,
                unsupportedEntryCount = 0,
                warnings = if (format == ArchiveFormat.BROTLI) {
                    listOf("Raw Brotli streams have no fixed magic signature; format inferred from extension.")
                } else {
                    emptyList()
                },
                entries = listOf(entry)
            )
        }

        val warnings = mutableListOf<String>()
        val entries = mutableListOf<ArchiveEntryInfo>()
        var totalUncompressed = 0L
        var totalCompressed = 0L
        var suspicious = 0
        var unsupported = 0
        var truncated = false
        var count = 0

        openStream().use { raw ->
            val buffered = BufferedInputStream(raw, STREAM_BUFFER_SIZE)
            when (format) {
                ArchiveFormat.ZIP -> ZipArchiveInputStream(buffered).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        count++
                        val info = buildEntryInfo(entry, policy)
                        if (info.isSuspicious) suspicious++
                        if (info.isSymlinkOrSpecial) unsupported++
                        if (info.uncompressedSize > 0L) totalUncompressed += info.uncompressedSize
                        if (info.compressedSize > 0L) totalCompressed += info.compressedSize
                        if (entries.size < MAX_LISTING_ENTRIES) {
                            entries += info
                        } else {
                            truncated = true
                        }
                        if (count > policy.maxEntryCount) {
                            warnings += "Archive exceeds safety entry limit (${policy.maxEntryCount}); listing stopped."
                            truncated = true
                            break
                        }
                    }
                }

                ArchiveFormat.TAR,
                ArchiveFormat.TAR_GZ,
                ArchiveFormat.TAR_XZ,
                ArchiveFormat.TAR_BZ2,
                ArchiveFormat.TAR_ZST -> openTarStream(buffered, format).use { tis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = tis.nextEntry ?: break
                        count++
                        val info = buildEntryInfo(entry, policy)
                        if (info.isSuspicious) suspicious++
                        if (info.isSymlinkOrSpecial) unsupported++
                        if (info.uncompressedSize > 0L) totalUncompressed += info.uncompressedSize
                        if (entries.size < MAX_LISTING_ENTRIES) {
                            entries += info
                        } else {
                            truncated = true
                        }
                        if (count > policy.maxEntryCount) {
                            warnings += "Archive exceeds safety entry limit (${policy.maxEntryCount}); listing stopped."
                            truncated = true
                            break
                        }
                    }
                }

                else -> Unit
            }
        }

        if (suspicious > 0) {
            warnings += "$suspicious entry(ies) flagged as suspicious (traversal path or extreme ratio)."
        }
        if (unsupported > 0) {
            warnings += "$unsupported symlink or special entry(ies) will be skipped during extraction for safety."
        }
        if (totalUncompressed > policy.maxTotalExtractedBytes) {
            warnings += "Declared total size exceeds configured safety limit (${Formatters.formatBytes(policy.maxTotalExtractedBytes)})."
        }

        return ArchiveMetadata(
            fileName = fileName,
            format = format,
            fileSizeBytes = fileSizeBytes,
            entryCount = count,
            totalUncompressedBytes = totalUncompressed,
            totalCompressedBytes = if (totalCompressed > 0L) totalCompressed else fileSizeBytes,
            suspiciousEntryCount = suspicious,
            unsupportedEntryCount = unsupported,
            warnings = warnings,
            entries = entries,
            truncatedListing = truncated
        )
    }

    suspend fun extractArchive(
        openStream: () -> InputStream,
        fileName: String,
        fileSizeBytes: Long,
        selectedPaths: Set<String>? = null,
        seekableFileProvider: (() -> File)? = null,
        policy: ArchiveSecurityPolicy = ArchiveSecurityPolicy(),
        onWriteEntry: suspend (relativePath: String, input: InputStream, expectedSize: Long, onChunk: suspend (Long) -> Unit) -> Long,
        onCreateDirectory: suspend (relativePath: String) -> Unit = {},
        onProgress: suspend (bytesWritten: Long, currentEntry: String) -> Unit = { _, _ -> }
    ): ArchiveExtractionResult {
        val header = openStream().use { readHeader(it, 8192) }
        val format = detectFormat(fileName, header)
        if (!format.supportsExtraction) {
            throw IOException("Unsupported archive format for extraction.")
        }

        if (format == ArchiveFormat.SEVEN_Z) {
            val file = seekableFileProvider?.invoke()
                ?: throw IOException("7-Zip requires a seekable local file handle.")
            return extractSevenZ(file, selectedPaths, policy, onWriteEntry, onCreateDirectory, onProgress)
        }

        val warnings = mutableListOf<String>()
        var extractedFiles = 0
        var createdDirs = 0
        var skipped = 0
        var rejected = 0
        var totalWritten = 0L

        if (!format.isMultiEntry) {
            val outName = strippedSingleStreamName(fileName, format)
            if (selectedPaths != null && outName !in selectedPaths) {
                return ArchiveExtractionResult(format, 0, 0, 1, 0, 0L, emptyList())
            }
            openStream().use { raw ->
                wrapDecompressor(BufferedInputStream(raw, STREAM_BUFFER_SIZE), format).use { decompressed ->
                    val written = enforceStreamLimit(
                        entryName = outName,
                        source = decompressed,
                        maxEntryBytes = policy.maxSingleEntryBytes,
                        maxRemainingTotal = policy.maxTotalExtractedBytes
                    ) { limited ->
                        onWriteEntry(outName, limited, -1L) { deltaTotal ->
                            onProgress(deltaTotal, outName)
                        }
                    }
                    totalWritten += written
                    extractedFiles = 1
                }
            }
            return ArchiveExtractionResult(format, extractedFiles, 0, 0, 0, totalWritten, warnings)
        }

        var entryCounter = 0
        openStream().use { raw ->
            val buffered = BufferedInputStream(raw, STREAM_BUFFER_SIZE)
            when (format) {
                ArchiveFormat.ZIP -> ZipArchiveInputStream(buffered).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        entryCounter++
                        if (entryCounter > policy.maxEntryCount) {
                            warnings += "Stopped extraction at maxEntryCount=${policy.maxEntryCount}."
                            rejected++
                            break
                        }
                        if (isSymlinkOrSpecial(entry)) {
                            skipped++
                            warnings += "Skipped symlink/special entry: ${entry.name}"
                            continue
                        }
                        val safeResult = sanitizeEntryPath(entry.name)
                        if (safeResult.isFailure) {
                            rejected++
                            warnings += (safeResult.exceptionOrNull()?.message ?: "Rejected unsafe path.")
                            continue
                        }
                        val safePath = safeResult.getOrThrow()
                        if (selectedPaths != null && !matchesSelection(safePath, selectedPaths)) {
                            skipped++
                            continue
                        }
                        if (entry.isDirectory) {
                            onCreateDirectory(safePath.trimEnd('/'))
                            createdDirs++
                            continue
                        }
                        val remaining = policy.maxTotalExtractedBytes - totalWritten
                        if (remaining <= 0L) {
                            throw IOException("Extraction stopped: exceeded maxTotalExtractedBytes (${Formatters.formatBytes(policy.maxTotalExtractedBytes)}).")
                        }
                        val written = enforceStreamLimit(
                            entryName = safePath,
                            source = zis,
                            maxEntryBytes = policy.maxSingleEntryBytes,
                            maxRemainingTotal = remaining
                        ) { limited ->
                            onWriteEntry(safePath, limited, entry.size) { entryBytes ->
                                onProgress(totalWritten + entryBytes, safePath)
                            }
                        }
                        val compressed = entry.compressedSize
                        if (compressed > 0L && written >= policy.minBytesForRatioCheck) {
                            val ratio = written.toDouble() / compressed.toDouble()
                            if (ratio > policy.maxCompressionRatio) {
                                warnings += "High compression ratio (${String.format(Locale.US, "%.1fx", ratio)}) on $safePath."
                            }
                        }
                        totalWritten += written
                        extractedFiles++
                        onProgress(totalWritten, safePath)
                    }
                }

                ArchiveFormat.TAR,
                ArchiveFormat.TAR_GZ,
                ArchiveFormat.TAR_XZ,
                ArchiveFormat.TAR_BZ2,
                ArchiveFormat.TAR_ZST -> openTarStream(buffered, format).use { tis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = tis.nextEntry ?: break
                        entryCounter++
                        if (entryCounter > policy.maxEntryCount) {
                            warnings += "Stopped extraction at maxEntryCount=${policy.maxEntryCount}."
                            rejected++
                            break
                        }
                        if (isSymlinkOrSpecial(entry)) {
                            skipped++
                            warnings += "Skipped symlink/special TAR entry: ${entry.name}"
                            continue
                        }
                        val safeResult = sanitizeEntryPath(entry.name)
                        if (safeResult.isFailure) {
                            rejected++
                            warnings += (safeResult.exceptionOrNull()?.message ?: "Rejected unsafe path.")
                            continue
                        }
                        val safePath = safeResult.getOrThrow()
                        if (selectedPaths != null && !matchesSelection(safePath, selectedPaths)) {
                            skipped++
                            continue
                        }
                        if (entry.isDirectory) {
                            onCreateDirectory(safePath.trimEnd('/'))
                            createdDirs++
                            continue
                        }
                        val remaining = policy.maxTotalExtractedBytes - totalWritten
                        if (remaining <= 0L) {
                            throw IOException("Extraction stopped: exceeded maxTotalExtractedBytes.")
                        }
                        val written = enforceStreamLimit(
                            entryName = safePath,
                            source = tis,
                            maxEntryBytes = policy.maxSingleEntryBytes,
                            maxRemainingTotal = remaining
                        ) { limited ->
                            onWriteEntry(safePath, limited, entry.size) { entryBytes ->
                                onProgress(totalWritten + entryBytes, safePath)
                            }
                        }
                        totalWritten += written
                        extractedFiles++
                        onProgress(totalWritten, safePath)
                    }
                }

                else -> throw IOException("Unsupported archive format.")
            }
        }

        return ArchiveExtractionResult(
            format = format,
            extractedFiles = extractedFiles,
            createdDirectories = createdDirs,
            skippedEntries = skipped,
            rejectedEntries = rejected,
            totalBytesWritten = totalWritten,
            warnings = warnings
        )
    }

    suspend fun previewTextEntry(
        openStream: () -> InputStream,
        fileName: String,
        targetPath: String,
        maxBytes: Int = BinaryPreviewReader.DEFAULT_TEXT_PREVIEW_BYTES,
        seekableFileProvider: (() -> File)? = null
    ): Pair<String, Boolean> {
        val header = openStream().use { readHeader(it, 8192) }
        val format = detectFormat(fileName, header)
        if (format == ArchiveFormat.SEVEN_Z) {
            val file = seekableFileProvider?.invoke()
                ?: throw IOException("7-Zip requires a seekable local file handle.")
            SevenZFile.builder().setFile(file).get().use { sevenZ ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = sevenZ.nextEntry ?: break
                    val safe = sanitizeEntryPath(entry.name).getOrNull() ?: continue
                    if (safe == targetPath && !entry.isDirectory) {
                        val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
                        val buf = ByteArray(4096)
                        var total = 0
                        var truncated = false
                        while (total < maxBytes) {
                            val read = sevenZ.read(buf, 0, minOf(buf.size, maxBytes - total))
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            total += read
                        }
                        if (sevenZ.read() != -1) truncated = true
                        return out.toByteArray().toString(Charsets.UTF_8) to truncated
                    }
                }
            }
            throw IOException("Entry not found: $targetPath")
        }

        if (!format.isMultiEntry) {
            openStream().use { raw ->
                wrapDecompressor(BufferedInputStream(raw, STREAM_BUFFER_SIZE), format).use { stream ->
                    return BinaryPreviewReader.readTextPreview(stream, maxBytes)
                }
            }
        }

        openStream().use { raw ->
            val buffered = BufferedInputStream(raw, STREAM_BUFFER_SIZE)
            when (format) {
                ArchiveFormat.ZIP -> ZipArchiveInputStream(buffered).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        val safe = sanitizeEntryPath(entry.name).getOrNull() ?: continue
                        if (safe == targetPath && !entry.isDirectory) {
                            return BinaryPreviewReader.readTextPreview(zis, maxBytes)
                        }
                    }
                }
                ArchiveFormat.TAR,
                ArchiveFormat.TAR_GZ,
                ArchiveFormat.TAR_XZ,
                ArchiveFormat.TAR_BZ2,
                ArchiveFormat.TAR_ZST -> openTarStream(buffered, format).use { tis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = tis.nextEntry ?: break
                        val safe = sanitizeEntryPath(entry.name).getOrNull() ?: continue
                        if (safe == targetPath && !entry.isDirectory) {
                            return BinaryPreviewReader.readTextPreview(tis, maxBytes)
                        }
                    }
                }
                else -> throw IOException("Unsupported archive format for preview.")
            }
        }
        throw IOException("Entry not found: $targetPath")
    }

    /**
     * Creates an archive in ZIP, TAR, TAR.GZ, TAR.XZ, TAR.BZ2, or TAR.ZST format with SHA-256 verification.
     */
    suspend fun createArchive(
        outputName: String,
        format: ArchiveFormat,
        outputStream: OutputStream,
        compressionLevel: Int,
        sources: List<Pair<String, () -> InputStream>>,
        knownSizes: Map<String, Long> = emptyMap(),
        tempDir: File? = null,
        onProgress: suspend (bytesProcessed: Long, currentEntry: String) -> Unit = { _, _ -> }
    ): ArchiveCreationResult {
        if (format == ArchiveFormat.ZIP) {
            return createZip(outputName, outputStream, compressionLevel, sources, onProgress)
        }
        if (format !in setOf(ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_ZST)) {
            throw IOException("Archive creation is not supported for ${format.displayName}.")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val counting = CountingOutputStream(DigestOutputStream(outputStream, digest))
        val compressorOut: OutputStream = when (format) {
            ArchiveFormat.TAR -> counting
            ArchiveFormat.TAR_GZ -> GzipCompressorOutputStream(counting)
            ArchiveFormat.TAR_XZ -> XZCompressorOutputStream(counting, compressionLevel.coerceIn(1, 9))
            ArchiveFormat.TAR_BZ2 -> BZip2CompressorOutputStream(counting)
            ArchiveFormat.TAR_ZST -> ZstdCompressorOutputStream(counting, compressionLevel.coerceIn(1, 19))
            else -> counting
        }
        var totalInput = 0L
        var entriesWritten = 0
        val usedNames = mutableSetOf<String>()
        val buffer = ByteArray(STREAM_BUFFER_SIZE)

        TarArchiveOutputStream(compressorOut).use { tos ->
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            tos.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            for ((rawName, openInput) in sources) {
                currentCoroutineContext().ensureActive()
                val safeName = sanitizeEntryPath(rawName)
                    .getOrElse { sanitizeEntryPath(rawName.substringAfterLast('/')).getOrDefault("file") }
                    .trimEnd('/')
                val uniqueName = ensureUniqueZipName(safeName, usedNames)
                usedNames += uniqueName

                val explicitSize = knownSizes[rawName]?.takeIf { it >= 0L }
                var tempStage: File? = null
                val entrySize: Long
                val readerOpener: () -> InputStream
                if (explicitSize != null) {
                    entrySize = explicitSize
                    readerOpener = openInput
                } else {
                    tempStage = File.createTempFile("tar_stage_", ".tmp", tempDir)
                    var counted = 0L
                    openInput().use { inp ->
                        tempStage.outputStream().use { tfOut ->
                            while (true) {
                                val r = inp.read(buffer)
                                if (r <= 0) break
                                tfOut.write(buffer, 0, r)
                                counted += r
                            }
                        }
                    }
                    entrySize = counted
                    readerOpener = { tempStage.inputStream() }
                }

                try {
                    val tarEntry = TarArchiveEntry(uniqueName)
                    tarEntry.size = entrySize
                    tarEntry.mode = 0b110_100_100 // 0644
                    tos.putArchiveEntry(tarEntry)
                    readerOpener().use { inp ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val r = inp.read(buffer)
                            if (r <= 0) break
                            tos.write(buffer, 0, r)
                            totalInput += r
                            onProgress(totalInput, uniqueName)
                        }
                    }
                    tos.closeArchiveEntry()
                    entriesWritten++
                } finally {
                    tempStage?.delete()
                }
            }
            tos.finish()
        }

        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        return ArchiveCreationResult(
            outputName = outputName,
            entriesWritten = entriesWritten,
            totalInputBytes = totalInput,
            outputSizeBytes = counting.bytesWritten,
            sha256 = sha
        )
    }

    /**
     * Streams multiple inputs into a new ZIP archive, returning exact SHA-256 and output size.
     */
    suspend fun createZip(
        outputName: String,
        outputStream: OutputStream,
        compressionLevel: Int,
        sources: List<Pair<String, () -> InputStream>>,
        onProgress: suspend (bytesProcessed: Long, currentEntry: String) -> Unit = { _, _ -> }
    ): ArchiveCreationResult {
        val safeLevel = compressionLevel.coerceIn(Deflater.NO_COMPRESSION, Deflater.BEST_COMPRESSION)
        val digest = MessageDigest.getInstance("SHA-256")
        val counting = CountingOutputStream(DigestOutputStream(outputStream, digest))
        var totalInput = 0L
        var entriesWritten = 0
        val usedNames = mutableSetOf<String>()

        ZipArchiveOutputStream(counting).use { zos ->
            zos.setLevel(safeLevel)
            val buffer = ByteArray(STREAM_BUFFER_SIZE)
            for ((rawName, openInput) in sources) {
                currentCoroutineContext().ensureActive()
                val safeName = sanitizeEntryPath(rawName)
                    .getOrElse { sanitizeEntryPath(rawName.substringAfterLast('/')).getOrDefault("file") }
                    .trimEnd('/')
                val uniqueName = ensureUniqueZipName(safeName, usedNames)
                usedNames += uniqueName

                val entry = ZipArchiveEntry(uniqueName)
                zos.putArchiveEntry(entry)
                openInput().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                        totalInput += read
                        onProgress(totalInput, uniqueName)
                    }
                }
                zos.closeArchiveEntry()
                entriesWritten++
            }
            zos.finish()
        }

        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        return ArchiveCreationResult(
            outputName = outputName,
            entriesWritten = entriesWritten,
            totalInputBytes = totalInput,
            outputSizeBytes = counting.bytesWritten,
            sha256 = sha
        )
    }

    private suspend fun inspectSevenZ(
        file: File,
        fileName: String,
        fileSizeBytes: Long,
        policy: ArchiveSecurityPolicy
    ): ArchiveMetadata {
        val warnings = mutableListOf<String>()
        val entries = mutableListOf<ArchiveEntryInfo>()
        var totalUncompressed = 0L
        var suspicious = 0
        var count = 0
        var truncated = false

        try {
            SevenZFile.builder().setFile(file).get().use { sevenZ ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = sevenZ.nextEntry ?: break
                    count++
                    val safeResult = sanitizeEntryPath(entry.name)
                    val isSuspicious = safeResult.isFailure
                    if (isSuspicious) suspicious++
                    val uncompressed = entry.size.coerceAtLeast(0L)
                    totalUncompressed += uncompressed
                    val warning = safeResult.exceptionOrNull()?.message
                    val path = safeResult.getOrDefault(entry.name)
                    if (entries.size < MAX_LISTING_ENTRIES) {
                        entries += ArchiveEntryInfo(
                            path = path,
                            isDirectory = entry.isDirectory,
                            uncompressedSize = uncompressed,
                            compressedSize = -1L,
                            lastModifiedMillis = if (entry.hasLastModifiedDate) entry.lastModifiedDate.time else 0L,
                            compressionMethod = "7z",
                            isSuspicious = isSuspicious,
                            warning = warning,
                            isNestedArchiveCandidate = !entry.isDirectory &&
                                path.substringAfterLast('.', "").lowercase(Locale.US) in nestedArchiveExtensions
                        )
                    } else {
                        truncated = true
                    }
                    if (count > policy.maxEntryCount) {
                        warnings += "Archive exceeds safety entry limit (${policy.maxEntryCount})."
                        truncated = true
                        break
                    }
                }
            }
        } catch (_: PasswordRequiredException) {
            warnings += "Password-protected / encrypted 7Z archive detected (password extraction is not supported)."
        }

        if (suspicious > 0) warnings += "$suspicious entry(ies) flagged as suspicious."
        return ArchiveMetadata(
            fileName = fileName,
            format = ArchiveFormat.SEVEN_Z,
            fileSizeBytes = fileSizeBytes,
            entryCount = count,
            totalUncompressedBytes = totalUncompressed,
            totalCompressedBytes = fileSizeBytes,
            suspiciousEntryCount = suspicious,
            unsupportedEntryCount = 0,
            warnings = warnings,
            entries = entries,
            truncatedListing = truncated
        )
    }

    private suspend fun extractSevenZ(
        file: File,
        selectedPaths: Set<String>?,
        policy: ArchiveSecurityPolicy,
        onWriteEntry: suspend (relativePath: String, input: InputStream, expectedSize: Long, onChunk: suspend (Long) -> Unit) -> Long,
        onCreateDirectory: suspend (relativePath: String) -> Unit,
        onProgress: suspend (bytesWritten: Long, currentEntry: String) -> Unit
    ): ArchiveExtractionResult {
        val warnings = mutableListOf<String>()
        var extracted = 0
        var dirs = 0
        var skipped = 0
        var rejected = 0
        var totalWritten = 0L
        var count = 0

        SevenZFile.builder().setFile(file).get().use { sevenZ ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = sevenZ.nextEntry ?: break
                count++
                if (count > policy.maxEntryCount) {
                    warnings += "Stopped extraction at maxEntryCount=${policy.maxEntryCount}."
                    rejected++
                    break
                }
                val safeResult = sanitizeEntryPath(entry.name)
                if (safeResult.isFailure) {
                    rejected++
                    warnings += (safeResult.exceptionOrNull()?.message ?: "Rejected unsafe path.")
                    continue
                }
                val safePath = safeResult.getOrThrow()
                if (selectedPaths != null && !matchesSelection(safePath, selectedPaths)) {
                    skipped++
                    continue
                }
                if (entry.isDirectory) {
                    onCreateDirectory(safePath.trimEnd('/'))
                    dirs++
                    continue
                }
                val remaining = policy.maxTotalExtractedBytes - totalWritten
                if (remaining <= 0L) throw IOException("Extraction stopped: exceeded maxTotalExtractedBytes.")
                val adapterStream = object : InputStream() {
                    override fun read(): Int = sevenZ.read()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = sevenZ.read(b, off, len)
                }
                val written = enforceStreamLimit(
                    entryName = safePath,
                    source = adapterStream,
                    maxEntryBytes = policy.maxSingleEntryBytes,
                    maxRemainingTotal = remaining
                ) { limited ->
                    onWriteEntry(safePath, limited, entry.size) { entryBytes ->
                        onProgress(totalWritten + entryBytes, safePath)
                    }
                }
                totalWritten += written
                extracted++
                onProgress(totalWritten, safePath)
            }
        }
        return ArchiveExtractionResult(ArchiveFormat.SEVEN_Z, extracted, dirs, skipped, rejected, totalWritten, warnings)
    }

    private fun openTarStream(buffered: BufferedInputStream, format: ArchiveFormat): TarArchiveInputStream {
        val inner = when (format) {
            ArchiveFormat.TAR -> buffered
            ArchiveFormat.TAR_GZ -> GzipCompressorInputStream(buffered)
            ArchiveFormat.TAR_XZ -> XZCompressorInputStream(buffered)
            ArchiveFormat.TAR_BZ2 -> BZip2CompressorInputStream(buffered)
            ArchiveFormat.TAR_ZST -> ZstdCompressorInputStream(buffered)
            else -> throw IOException("Not a TAR format: $format")
        }
        return TarArchiveInputStream(inner)
    }

    private fun wrapDecompressor(buffered: BufferedInputStream, format: ArchiveFormat): InputStream = when (format) {
        ArchiveFormat.GZIP -> GzipCompressorInputStream(buffered)
        ArchiveFormat.XZ -> XZCompressorInputStream(buffered)
        ArchiveFormat.BZIP2 -> BZip2CompressorInputStream(buffered)
        ArchiveFormat.BROTLI -> BrotliInputStream(buffered)
        ArchiveFormat.ZSTD -> ZstdCompressorInputStream(buffered)
        ArchiveFormat.LZ4_FRAMED -> FramedLZ4CompressorInputStream(buffered)
        else -> throw IOException("Not a single-stream format: $format")
    }

    private fun buildEntryInfo(entry: ArchiveEntry, policy: ArchiveSecurityPolicy): ArchiveEntryInfo {
        val safeResult = sanitizeEntryPath(entry.name)
        val special = isSymlinkOrSpecial(entry)
        val uncompressed = entry.size
        val compressed = when (entry) {
            is ZipArchiveEntry -> entry.compressedSize
            else -> -1L
        }
        val method = when (entry) {
            is ZipArchiveEntry -> when (entry.method) {
                ZipArchiveEntry.STORED -> "Stored"
                ZipArchiveEntry.DEFLATED -> "Deflate"
                else -> "Method ${entry.method}"
            }
            is TarArchiveEntry -> "TAR"
            else -> null
        }

        val warnings = mutableListOf<String>()
        var suspicious = false
        if (entry is ZipArchiveEntry && entry.generalPurposeBit?.usesEncryption() == true) {
            warnings += "Password-protected / encrypted entry (encrypted extraction unsupported)."
        }
        if (safeResult.isFailure) {
            suspicious = true
            warnings += (safeResult.exceptionOrNull()?.message ?: "Unsafe path")
        }
        if (special) {
            warnings += "Symlink or special device entry (skipped on extract)."
        }
        if (uncompressed > policy.maxSingleEntryBytes) {
            suspicious = true
            warnings += "Exceeds maxSingleEntryBytes limit."
        }
        if (compressed > 0L && uncompressed >= policy.minBytesForRatioCheck) {
            val ratio = uncompressed.toDouble() / compressed.toDouble()
            if (ratio > policy.maxCompressionRatio) {
                suspicious = true
                warnings += "Extreme compression ratio (${String.format(Locale.US, "%.1fx", ratio)})."
            }
        }
        val normalizedPath = safeResult.getOrDefault(entry.name)
        return ArchiveEntryInfo(
            path = normalizedPath,
            isDirectory = entry.isDirectory,
            uncompressedSize = uncompressed,
            compressedSize = compressed,
            lastModifiedMillis = runCatching { entry.lastModifiedDate?.time ?: 0L }.getOrDefault(0L),
            compressionMethod = method,
            isSuspicious = suspicious,
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString(" "),
            isSymlinkOrSpecial = special,
            isNestedArchiveCandidate = !entry.isDirectory &&
                normalizedPath.substringAfterLast('.', "").lowercase(Locale.US) in nestedArchiveExtensions
        )
    }

    private fun isSymlinkOrSpecial(entry: ArchiveEntry): Boolean = when (entry) {
        is ZipArchiveEntry -> entry.isUnixSymlink
        is TarArchiveEntry -> entry.isSymbolicLink || entry.isLink || entry.isCharacterDevice ||
            entry.isBlockDevice || entry.isFIFO
        else -> false
    }

    private fun matchesSelection(safePath: String, selectedPaths: Set<String>): Boolean {
        if (safePath in selectedPaths) return true
        val trimmed = safePath.trimEnd('/')
        if (trimmed in selectedPaths) return true
        return selectedPaths.any { sel ->
            val dirPrefix = sel.trimEnd('/') + "/"
            safePath.startsWith(dirPrefix)
        }
    }

    private suspend fun enforceStreamLimit(
        entryName: String,
        source: InputStream,
        maxEntryBytes: Long,
        maxRemainingTotal: Long,
        consumer: suspend (InputStream) -> Long
    ): Long {
        val cap = minOf(maxEntryBytes, maxRemainingTotal)
        var readSoFar = 0L
        val guarded = object : InputStream() {
            override fun read(): Int {
                val b = source.read()
                if (b != -1) {
                    readSoFar++
                    if (readSoFar > cap) {
                        throw IOException("Safety limit exceeded while extracting $entryName (limit: ${Formatters.formatBytes(cap)}).")
                    }
                }
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val read = source.read(b, off, len)
                if (read > 0) {
                    readSoFar += read
                    if (readSoFar > cap) {
                        throw IOException("Safety limit exceeded while extracting $entryName (limit: ${Formatters.formatBytes(cap)}).")
                    }
                }
                return read
            }
        }
        return consumer(guarded)
    }

    private fun ensureUniqueZipName(name: String, used: Set<String>): String {
        if (name !in used) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > name.lastIndexOf('/')) name.substring(0, dot) else name
        val ext = if (dot > name.lastIndexOf('/')) name.substring(dot) else ""
        var i = 1
        while (i < 10_000) {
            val cand = "$base ($i)$ext"
            if (cand !in used) return cand
            i++
        }
        return "${System.currentTimeMillis()}_$name"
    }

    private fun readHeader(stream: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var total = 0
        while (total < size) {
            val n = stream.read(buf, total, size - total)
            if (n <= 0) break
            total += n
        }
        return if (total == size) buf else buf.copyOf(total)
    }

    private class CountingOutputStream(private val target: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            target.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            target.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = target.flush()
        override fun close() = target.close()
    }
}
