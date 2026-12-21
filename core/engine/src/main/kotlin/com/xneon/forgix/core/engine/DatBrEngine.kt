package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.DatBrReconstructionResult
import com.xneon.forgix.core.model.TransferCommand
import com.xneon.forgix.core.model.TransferListReport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.brotli.dec.BrotliInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale

/**
 * Android ROM *.new.dat.br Brotli decompression and *.transfer.list (v1–v4) partition reconstruction engine.
 * Clearly distinguishes raw Brotli decompression from reconstructed sparse/raw filesystem IMG generation.
 */
object DatBrEngine {

    const val BLOCK_SIZE = 4096L

    fun parseTransferList(text: String): TransferListReport {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 2) {
            return invalidTransferList("Transfer list has fewer than 2 lines.")
        }
        val version = lines[0].toIntOrNull()
            ?: return invalidTransferList("Invalid transfer list version on line 1: \"${lines[0]}\".")
        val totalBlocks = lines[1].toLongOrNull()
            ?: return invalidTransferList("Invalid total block count on line 2: \"${lines[1]}\".")
        if (version !in 1..4) {
            return invalidTransferList("Unsupported transfer list version: $version (supported: 1–4).")
        }

        var idx = 2
        var maxEntries = 0
        var maxBlocks = 0L
        if (version >= 2) {
            if (lines.size < 4) return invalidTransferList("Transfer list v$version missing max entries/blocks header lines.")
            maxEntries = lines[2].toIntOrNull() ?: 0
            maxBlocks = lines[3].toLongOrNull() ?: 0L
            idx = 4
        }

        val commands = mutableListOf<TransferCommand>()
        val unsupported = mutableSetOf<String>()
        val warnings = mutableListOf<String>()
        var newBlocks = 0L
        var zeroBlocks = 0L
        var eraseBlocks = 0L

        while (idx < lines.size) {
            val parts = lines[idx].split(Regex("\\s+"))
            val cmd = parts[0].lowercase(Locale.US)
            idx++
            when (cmd) {
                "new", "zero", "erase" -> {
                    val rangeStr = parts.getOrNull(1)
                    if (rangeStr == null) {
                        warnings += "Missing range argument for \"$cmd\"."
                        continue
                    }
                    val ranges = parseRangeSet(rangeStr)
                    val blkCount = ranges.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }
                    when (cmd) {
                        "new" -> newBlocks += blkCount
                        "zero" -> zeroBlocks += blkCount
                        "erase" -> eraseBlocks += blkCount
                    }
                    commands += TransferCommand(cmd, ranges)
                }
                else -> {
                    unsupported += cmd
                }
            }
        }

        if (unsupported.isNotEmpty()) {
            warnings += "Incremental/unsupported commands detected: ${unsupported.joinToString(", ")}. Only full-OTA new/zero/erase reconstruction is supported."
        }

        return TransferListReport(
            valid = true,
            version = version,
            totalBlocks = totalBlocks,
            maxEntries = maxEntries,
            maxBlocks = maxBlocks,
            newBlockCount = newBlocks,
            zeroBlockCount = zeroBlocks,
            eraseBlockCount = eraseBlocks,
            commands = commands,
            unsupportedCommands = unsupported.toList(),
            warnings = warnings
        )
    }

    suspend fun decompressBrotli(
        input: InputStream,
        outputFile: File,
        onProgress: suspend (bytesWritten: Long) -> Unit = {}
    ): Long {
        outputFile.parentFile?.mkdirs()
        var written = 0L
        var lastReported = 0L
        BrotliInputStream(BufferedInputStream(input, 64 * 1024)).use { br ->
            outputFile.outputStream().buffered(64 * 1024).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = br.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    written += n
                    if (written - lastReported >= 512 * 1024L) {
                        onProgress(written)
                        lastReported = written
                    }
                }
                out.flush()
            }
        }
        onProgress(written)
        return written
    }

    /**
     * Reconstructs a raw partition image from a decompressed `.new.dat` file (or directly streams
     * a `.new.dat.br` through Brotli first!) guided by a parsed `transfer.list`.
     */
    suspend fun reconstructImage(
        transferListText: String,
        newDatStream: InputStream,
        isBrotliCompressed: Boolean,
        outputImgFile: File,
        blockSize: Long = BLOCK_SIZE,
        onProgress: suspend (bytesProcessed: Long, totalExpectedBytes: Long) -> Unit = { _, _ -> }
    ): DatBrReconstructionResult {
        val report = parseTransferList(transferListText)
        if (!report.valid) throw IOException(report.warnings.joinToString(" "))
        val warnings = report.warnings.toMutableList()
        if (report.unsupportedCommands.isNotEmpty()) {
            throw IOException("Cannot reconstruct incremental transfer list containing unsupported commands: ${report.unsupportedCommands.joinToString(", ")}.")
        }

        val expectedOutputBytes = report.totalBlocks * blockSize
        outputImgFile.parentFile?.mkdirs()

        val source: InputStream = if (isBrotliCompressed) {
            BrotliInputStream(BufferedInputStream(newDatStream, 64 * 1024))
        } else {
            BufferedInputStream(newDatStream, 64 * 1024)
        }

        var blocksWritten = 0L
        var zeroedBlocks = 0L
        var datBytesRead = 0L
        val buf = ByteArray(blockSize.toInt())
        val zeroBuf = ByteArray(minOf(blockSize, 64 * 1024L).toInt())

        source.use { stream ->
            RandomAccessFile(outputImgFile, "rw").use { dst ->
                dst.setLength(expectedOutputBytes)
                for (cmd in report.commands) {
                    currentCoroutineContext().ensureActive()
                    when (cmd.command) {
                        "new" -> {
                            for ((start, end) in cmd.ranges) {
                                currentCoroutineContext().ensureActive()
                                if (start < 0L || end > report.totalBlocks) {
                                    throw IOException("Transfer range [$start, $end) exceeds totalBlocks (${report.totalBlocks}).")
                                }
                                dst.seek(start * blockSize)
                                for (blk in start until end) {
                                    currentCoroutineContext().ensureActive()
                                    val n = readFully(stream, buf)
                                    if (n < buf.size) {
                                        throw IOException("Unexpected EOF in .new.dat stream at block $blk (read $n of ${buf.size} bytes).")
                                    }
                                    dst.write(buf)
                                    datBytesRead += buf.size
                                    blocksWritten++
                                    if (blocksWritten % 128L == 0L) {
                                        onProgress(blocksWritten * blockSize, expectedOutputBytes)
                                    }
                                }
                            }
                        }
                        "zero", "erase" -> {
                            for ((start, end) in cmd.ranges) {
                                currentCoroutineContext().ensureActive()
                                if (start < 0L || end > report.totalBlocks) {
                                    throw IOException("Transfer range [$start, $end) exceeds totalBlocks (${report.totalBlocks}).")
                                }
                                dst.seek(start * blockSize)
                                var rem = (end - start) * blockSize
                                while (rem > 0L) {
                                    val n = minOf(rem, zeroBuf.size.toLong()).toInt()
                                    dst.write(zeroBuf, 0, n)
                                    rem -= n
                                }
                                zeroedBlocks += (end - start)
                            }
                        }
                    }
                }
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        outputImgFile.inputStream().buffered(64 * 1024).use { input ->
            val hBuf = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(hBuf)
                if (n <= 0) break
                digest.update(hBuf, 0, n)
            }
        }
        val sha = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
        onProgress(expectedOutputBytes, expectedOutputBytes)
        return DatBrReconstructionResult(
            outputSizeBytes = outputImgFile.length(),
            blocksWritten = blocksWritten,
            zeroedBlocks = zeroedBlocks,
            decompressedDatBytes = datBytesRead,
            sha256 = sha,
            warnings = warnings
        )
    }

    private fun parseRangeSet(spec: String): List<Pair<Long, Long>> {
        val nums = spec.split(',').mapNotNull { it.trim().toLongOrNull() }
        if (nums.isEmpty()) return emptyList()
        val declaredCount = nums[0].toInt()
        val result = mutableListOf<Pair<Long, Long>>()
        var i = 1
        while (i + 1 < nums.size && result.size * 2 < declaredCount) {
            result += nums[i] to nums[i + 1]
            i += 2
        }
        return result
    }

    private fun readFully(stream: InputStream, dest: ByteArray): Int {
        var pos = 0
        while (pos < dest.size) {
            val n = stream.read(dest, pos, dest.size - pos)
            if (n <= 0) break
            pos += n
        }
        return pos
    }

    private fun invalidTransferList(reason: String) = TransferListReport(
        valid = false, version = 0, totalBlocks = 0L, maxEntries = 0, maxBlocks = 0L,
        newBlockCount = 0L, zeroBlockCount = 0L, eraseBlockCount = 0L,
        commands = emptyList(), unsupportedCommands = emptyList(), warnings = listOf(reason)
    )
}
