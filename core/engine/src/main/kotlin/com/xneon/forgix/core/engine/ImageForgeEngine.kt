package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.SparseChunkInfo
import com.xneon.forgix.core.model.SparseChunkType
import com.xneon.forgix.core.model.SparseConversionResult
import com.xneon.forgix.core.model.SparseImageReport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Streaming Android Sparse Image parser, sparse-to-raw converter, and raw-to-sparse encoder.
 * Never loads full partition images into RAM.
 */
object ImageForgeEngine {

    private const val SPARSE_MAGIC = 0xED26FF3AL
    private const val DEFAULT_BLOCK_SIZE = 4096
    private const val FILE_HEADER_SIZE = 28
    private const val CHUNK_HEADER_SIZE = 12
    private const val MAX_CHUNK_LISTING = 2000

    fun inspectSparse(stream: InputStream, fileSizeBytes: Long): SparseImageReport {
        val warnings = mutableListOf<String>()
        val bis = BufferedInputStream(stream, 64 * 1024)
        val hdr = ByteArray(FILE_HEADER_SIZE)
        if (!readFullyExact(bis, hdr)) {
            return invalidSparse("Truncated header (< 28 bytes).")
        }
        val magic = ByteReader.u32Le(hdr, 0)
        if (magic != SPARSE_MAGIC) {
            return invalidSparse("Not an Android sparse image (expected magic 0xED26FF3A).")
        }
        val major = ByteReader.u16Le(hdr, 4)
        val minor = ByteReader.u16Le(hdr, 6)
        val fileHdrSz = ByteReader.u16Le(hdr, 8)
        val chunkHdrSz = ByteReader.u16Le(hdr, 10)
        val blockSize = ByteReader.u32Le(hdr, 12)
        val totalBlocks = ByteReader.u32Le(hdr, 16)
        val totalChunks = ByteReader.u32Le(hdr, 20)
        val checksum = ByteReader.u32Le(hdr, 24)

        if (fileHdrSz < FILE_HEADER_SIZE || chunkHdrSz < CHUNK_HEADER_SIZE || blockSize == 0L || (blockSize % 4L) != 0L) {
            return invalidSparse("Malformed sparse header geometry (fileHdr=$fileHdrSz, chunkHdr=$chunkHdrSz, blockSize=$blockSize).")
        }
        if (fileHdrSz > FILE_HEADER_SIZE) skipFully(bis, (fileHdrSz - FILE_HEADER_SIZE).toLong())

        val chunks = mutableListOf<SparseChunkInfo>()
        var truncated = false
        var filePos = fileHdrSz.toLong()
        var outOffset = 0L
        val chunkHdr = ByteArray(CHUNK_HEADER_SIZE)

        for (i in 0 until totalChunks.toInt()) {
            if (!readFullyExact(bis, chunkHdr)) {
                warnings += "Sparse stream ended prematurely at chunk #$i of $totalChunks."
                truncated = true
                break
            }
            val type = SparseChunkType.fromCode(ByteReader.u16Le(chunkHdr, 0))
            val chunkSz = ByteReader.u32Le(chunkHdr, 4)
            val totalSz = ByteReader.u32Le(chunkHdr, 8)
            val dataBytes = (totalSz - chunkHdrSz.toLong()).coerceAtLeast(0L)
            val within = filePos + totalSz <= fileSizeBytes

            if (chunks.size < MAX_CHUNK_LISTING) {
                chunks += SparseChunkInfo(i, type, chunkSz, totalSz, dataBytes, outOffset, within)
            } else {
                truncated = true
            }
            if (!within) warnings += "Chunk #$i extends beyond file size."

            skipFully(bis, dataBytes + (chunkHdrSz - CHUNK_HEADER_SIZE).toLong())
            filePos += totalSz
            outOffset += chunkSz * blockSize
        }

        val estimatedRaw = blockSize * totalBlocks
        if (outOffset != estimatedRaw) {
            warnings += "Sum of chunk output bytes ($outOffset) differs from header raw size ($estimatedRaw)."
        }

        return SparseImageReport(
            valid = true,
            majorVersion = major,
            minorVersion = minor,
            fileHeaderSize = fileHdrSz,
            chunkHeaderSize = chunkHdrSz,
            blockSize = blockSize,
            totalBlocks = totalBlocks,
            totalChunks = totalChunks,
            imageChecksum = checksum,
            estimatedRawSizeBytes = estimatedRaw,
            chunks = chunks,
            truncatedChunkList = truncated,
            warnings = warnings
        )
    }

    suspend fun sparseToRaw(
        input: InputStream,
        output: OutputStream,
        onProgress: suspend (bytesWritten: Long, totalExpectedBytes: Long) -> Unit = { _, _ -> }
    ): SparseConversionResult {
        val bis = BufferedInputStream(input, 64 * 1024)
        val hdr = ByteArray(FILE_HEADER_SIZE)
        if (!readFullyExact(bis, hdr) || ByteReader.u32Le(hdr, 0) != SPARSE_MAGIC) {
            throw IOException("Invalid Android sparse image header.")
        }
        val fileHdrSz = ByteReader.u16Le(hdr, 8)
        val chunkHdrSz = ByteReader.u16Le(hdr, 10)
        val blockSize = ByteReader.u32Le(hdr, 12)
        val totalBlocks = ByteReader.u32Le(hdr, 16)
        val totalChunks = ByteReader.u32Le(hdr, 20)
        if (blockSize == 0L || (blockSize % 4L) != 0L || fileHdrSz < FILE_HEADER_SIZE || chunkHdrSz < CHUNK_HEADER_SIZE) {
            throw IOException("Malformed sparse header parameters.")
        }
        if (fileHdrSz > FILE_HEADER_SIZE) skipFully(bis, (fileHdrSz - FILE_HEADER_SIZE).toLong())

        val expectedTotal = blockSize * totalBlocks
        val digest = MessageDigest.getInstance("SHA-256")
        val out = BufferedOutputStream(output, 128 * 1024)
        val chunkHdr = ByteArray(CHUNK_HEADER_SIZE)
        val buf = ByteArray(128 * 1024)
        val zeroBuf = ByteArray(64 * 1024)
        val pat = ByteArray(4)
        val fillBuf = ByteArray(64 * 1024)
        var lastPat0 = 0.toByte(); var lastPat1 = 0.toByte(); var lastPat2 = 0.toByte(); var lastPat3 = 0.toByte()
        var hasFillCached = false
        var written = 0L
        var blocksDone = 0L
        var lastReported = 0L

        for (i in 0 until totalChunks.toInt()) {
            currentCoroutineContext().ensureActive()
            if (!readFullyExact(bis, chunkHdr)) {
                throw IOException("Truncated sparse chunk header at #$i.")
            }
            if (chunkHdrSz > CHUNK_HEADER_SIZE) skipFully(bis, (chunkHdrSz - CHUNK_HEADER_SIZE).toLong())

            val type = SparseChunkType.fromCode(ByteReader.u16Le(chunkHdr, 0))
            val chunkBlocks = ByteReader.u32Le(chunkHdr, 4)
            val totalChunkBytes = ByteReader.u32Le(chunkHdr, 8)
            val dataBytes = totalChunkBytes - chunkHdrSz.toLong()
            val outBytes = chunkBlocks * blockSize

            when (type) {
                SparseChunkType.RAW -> {
                    if (dataBytes != outBytes) {
                        throw IOException("RAW chunk #$i size mismatch (data=$dataBytes, expected=$outBytes).")
                    }
                    var rem = dataBytes
                    while (rem > 0L) {
                        currentCoroutineContext().ensureActive()
                        val n = bis.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                        if (n <= 0) throw IOException("Unexpected EOF inside RAW chunk #$i.")
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        rem -= n
                        written += n
                        if (written - lastReported >= 512 * 1024L) {
                            onProgress(written, expectedTotal)
                            lastReported = written
                        }
                    }
                }
                SparseChunkType.FILL -> {
                    if (dataBytes != 4L) throw IOException("FILL chunk #$i expected 4-byte pattern, got $dataBytes.")
                    if (!readFullyExact(bis, pat)) throw IOException("Unexpected EOF in FILL chunk #$i.")
                    val fillChunkLen = minOf(outBytes, fillBuf.size.toLong()).toInt()
                    if (!hasFillCached || pat[0] != lastPat0 || pat[1] != lastPat1 || pat[2] != lastPat2 || pat[3] != lastPat3) {
                        var idx = 0
                        while (idx + 3 < fillBuf.size) {
                            fillBuf[idx] = pat[0]
                            fillBuf[idx + 1] = pat[1]
                            fillBuf[idx + 2] = pat[2]
                            fillBuf[idx + 3] = pat[3]
                            idx += 4
                        }
                        while (idx < fillBuf.size) {
                            fillBuf[idx] = pat[idx and 3]
                            idx++
                        }
                        lastPat0 = pat[0]; lastPat1 = pat[1]; lastPat2 = pat[2]; lastPat3 = pat[3]
                        hasFillCached = true
                    }
                    var rem = outBytes
                    while (rem > 0L) {
                        currentCoroutineContext().ensureActive()
                        val n = minOf(rem, fillChunkLen.toLong()).toInt()
                        out.write(fillBuf, 0, n)
                        digest.update(fillBuf, 0, n)
                        rem -= n
                        written += n
                        if (written - lastReported >= 512 * 1024L) {
                            onProgress(written, expectedTotal)
                            lastReported = written
                        }
                    }
                }
                SparseChunkType.DONT_CARE -> {
                    if (dataBytes != 0L) throw IOException("DONT_CARE chunk #$i has unexpected payload ($dataBytes B).")
                    var rem = outBytes
                    while (rem > 0L) {
                        currentCoroutineContext().ensureActive()
                        val n = minOf(rem, zeroBuf.size.toLong()).toInt()
                        out.write(zeroBuf, 0, n)
                        digest.update(zeroBuf, 0, n)
                        rem -= n
                        written += n
                        if (written - lastReported >= 512 * 1024L) {
                            onProgress(written, expectedTotal)
                            lastReported = written
                        }
                    }
                }
                SparseChunkType.CRC32 -> {
                    skipFully(bis, dataBytes)
                }
                SparseChunkType.UNKNOWN -> {
                    throw IOException("Unsupported sparse chunk type at #$i.")
                }
            }
            blocksDone += chunkBlocks
        }
        out.flush()
        onProgress(written, expectedTotal)
        val sha = ByteReader.toHexLower(digest.digest())
        val warnings = if (written != expectedTotal) listOf("Output size ($written) differs from header size ($expectedTotal).") else emptyList()
        return SparseConversionResult("Sparse → Raw", written, blocksDone, totalChunks, sha, warnings)
    }

    /**
     * Converts a raw image file to Android Sparse v1.0 using a two-pass streaming strategy via a
     * temporary output file so the final chunk count header is exact without holding the image in RAM.
     */
    suspend fun rawToSparse(
        rawFile: File,
        output: OutputStream,
        tempDir: File,
        blockSize: Int = DEFAULT_BLOCK_SIZE,
        onProgress: suspend (bytesProcessed: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): SparseConversionResult {
        require(blockSize >= 4096 && (blockSize % 4 == 0)) { "blockSize must be >= 4096 and multiple of 4." }
        val rawLen = rawFile.length()
        val totalBlocks = (rawLen + blockSize - 1L) / blockSize
        tempDir.mkdirs()
        val bodyTemp = File.createTempFile("sparse_body_", ".tmp", tempDir)

        try {
            var chunksCount = 0L
            val blockBuf = ByteArray(blockSize)
            var bytesRead = 0L

            var pendingType: SparseChunkType? = null
            var pendingBlocks = 0L
            val pendingFill = ByteArray(4)
            val candidateFill = ByteArray(4)
            val chunkHdrScratch = ByteArray(CHUNK_HEADER_SIZE)
            // Single reusable contiguous RAW staging buffer (256 KiB -> max 4 MiB) eliminates per-block copyOf() GC churn
            var rawRunBuf = ByteArray(maxOf(blockSize, 256 * 1024))
            var rawRunLen = 0

            fun flushPending(out: OutputStream) {
                val type = pendingType ?: return
                if (pendingBlocks <= 0L) return
                when (type) {
                    SparseChunkType.DONT_CARE -> {
                        writeChunkHeader(out, chunkHdrScratch, type.code, pendingBlocks.toInt(), CHUNK_HEADER_SIZE)
                        chunksCount++
                    }
                    SparseChunkType.FILL -> {
                        writeChunkHeader(out, chunkHdrScratch, type.code, pendingBlocks.toInt(), CHUNK_HEADER_SIZE + 4)
                        out.write(pendingFill)
                        chunksCount++
                    }
                    SparseChunkType.RAW -> {
                        val payloadBytes = rawRunLen
                        writeChunkHeader(out, chunkHdrScratch, type.code, pendingBlocks.toInt(), CHUNK_HEADER_SIZE + payloadBytes)
                        out.write(rawRunBuf, 0, payloadBytes)
                        rawRunLen = 0
                        chunksCount++
                    }
                    else -> Unit
                }
                pendingType = null
                pendingBlocks = 0L
            }

            rawFile.inputStream().buffered(128 * 1024).use { input ->
                bodyTemp.outputStream().buffered(128 * 1024).use { tempOut ->
                    for (blk in 0 until totalBlocks) {
                        currentCoroutineContext().ensureActive()
                        var pos = 0
                        while (pos < blockSize) {
                            val n = input.read(blockBuf, pos, blockSize - pos)
                            if (n <= 0) break
                            pos += n
                        }
                        if (pos < blockSize) {
                            java.util.Arrays.fill(blockBuf, pos, blockSize, 0.toByte())
                        }
                        bytesRead += pos

                        val blkType = classifyBlock(blockBuf, blockSize, candidateFill)

                        val canCoalesce = when {
                            pendingType != blkType -> false
                            blkType == SparseChunkType.FILL ->
                                pendingFill[0] == candidateFill[0] &&
                                    pendingFill[1] == candidateFill[1] &&
                                    pendingFill[2] == candidateFill[2] &&
                                    pendingFill[3] == candidateFill[3]
                            blkType == SparseChunkType.RAW -> (pendingBlocks + 1L) * blockSize <= 4L * 1024L * 1024L
                            else -> true
                        }
                        if (!canCoalesce) flushPending(tempOut)

                        pendingType = blkType
                        pendingBlocks++
                        when (blkType) {
                            SparseChunkType.FILL -> {
                                pendingFill[0] = candidateFill[0]
                                pendingFill[1] = candidateFill[1]
                                pendingFill[2] = candidateFill[2]
                                pendingFill[3] = candidateFill[3]
                            }
                            SparseChunkType.RAW -> {
                                val needed = rawRunLen + blockSize
                                if (needed > rawRunBuf.size) {
                                    val newCap = minOf(4 * 1024 * 1024, maxOf(needed, rawRunBuf.size * 2))
                                    rawRunBuf = rawRunBuf.copyOf(newCap)
                                }
                                System.arraycopy(blockBuf, 0, rawRunBuf, rawRunLen, blockSize)
                                rawRunLen = needed
                            }
                            else -> Unit
                        }
                        if (blk and 127L == 0L) onProgress(bytesRead, rawLen)
                    }
                    flushPending(tempOut)
                    tempOut.flush()
                }
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val outBuf = BufferedOutputStream(output, 128 * 1024)
            val header = ByteBuffer.allocate(FILE_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(SPARSE_MAGIC.toInt())
                putShort(1) // major
                putShort(0) // minor
                putShort(FILE_HEADER_SIZE.toShort())
                putShort(CHUNK_HEADER_SIZE.toShort())
                putInt(blockSize)
                putInt(totalBlocks.toInt())
                putInt(chunksCount.toInt())
                putInt(0)
            }.array()
            outBuf.write(header)
            digest.update(header)
            var outBytes = header.size.toLong()
            bodyTemp.inputStream().buffered(128 * 1024).use { bodyIn ->
                val copyBuf = ByteArray(128 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = bodyIn.read(copyBuf)
                    if (n <= 0) break
                    outBuf.write(copyBuf, 0, n)
                    digest.update(copyBuf, 0, n)
                    outBytes += n
                }
            }
            outBuf.flush()
            onProgress(rawLen, rawLen)
            val sha = ByteReader.toHexLower(digest.digest())
            val warnings = if (rawLen % blockSize != 0L) {
                listOf("Raw input length was not a multiple of $blockSize bytes; final block was zero-padded.")
            } else emptyList()
            return SparseConversionResult("Raw → Sparse", outBytes, totalBlocks, chunksCount, sha, warnings)
        } finally {
            bodyTemp.delete()
        }
    }

    private fun writeChunkHeader(out: OutputStream, scratch: ByteArray, type: Int, chunkBlocks: Int, totalBytes: Int) {
        scratch[0] = (type and 0xFF).toByte()
        scratch[1] = ((type ushr 8) and 0xFF).toByte()
        scratch[2] = 0
        scratch[3] = 0
        scratch[4] = (chunkBlocks and 0xFF).toByte()
        scratch[5] = ((chunkBlocks ushr 8) and 0xFF).toByte()
        scratch[6] = ((chunkBlocks ushr 16) and 0xFF).toByte()
        scratch[7] = ((chunkBlocks ushr 24) and 0xFF).toByte()
        scratch[8] = (totalBytes and 0xFF).toByte()
        scratch[9] = ((totalBytes ushr 8) and 0xFF).toByte()
        scratch[10] = ((totalBytes ushr 16) and 0xFF).toByte()
        scratch[11] = ((totalBytes ushr 24) and 0xFF).toByte()
        out.write(scratch)
    }

    /**
     * Single-pass unboxed classifier returning DONT_CARE (all zero), FILL (uniform 4-byte pattern), or RAW.
     */
    private fun classifyBlock(block: ByteArray, blockSize: Int, outFill: ByteArray): SparseChunkType {
        val b0 = block[0]
        val b1 = block[1]
        val b2 = block[2]
        val b3 = block[3]
        var i = 4
        while (i + 3 < blockSize) {
            if (block[i] != b0 || block[i + 1] != b1 || block[i + 2] != b2 || block[i + 3] != b3) {
                return SparseChunkType.RAW
            }
            i += 4
        }
        return if (b0 == 0.toByte() && b1 == 0.toByte() && b2 == 0.toByte() && b3 == 0.toByte()) {
            SparseChunkType.DONT_CARE
        } else {
            outFill[0] = b0; outFill[1] = b1; outFill[2] = b2; outFill[3] = b3
            SparseChunkType.FILL
        }
    }

    private fun invalidSparse(msg: String) = SparseImageReport(
        valid = false, majorVersion = 0, minorVersion = 0, fileHeaderSize = 0,
        chunkHeaderSize = 0, blockSize = 0L, totalBlocks = 0L, totalChunks = 0L,
        imageChecksum = 0L, estimatedRawSizeBytes = 0L, chunks = emptyList(),
        truncatedChunkList = false, warnings = listOf(msg)
    )

    private fun readFullyExact(input: InputStream, dest: ByteArray): Boolean {
        var pos = 0
        while (pos < dest.size) {
            val n = input.read(dest, pos, dest.size - pos)
            if (n <= 0) return false
            pos += n
        }
        return true
    }

    private fun skipFully(input: InputStream, count: Long) {
        var rem = count
        val scratch = ByteArray(8192)
        while (rem > 0L) {
            val s = input.skip(rem)
            if (s > 0L) {
                rem -= s
            } else {
                val n = input.read(scratch, 0, minOf(rem, scratch.size.toLong()).toInt())
                if (n <= 0) break
                rem -= n
            }
        }
    }
}
