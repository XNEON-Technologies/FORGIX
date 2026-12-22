package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ExtEntryType
import com.xneon.forgix.core.model.RamdiskCompression
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Repeatable micro/macro performance and heap-churn benchmark suite for FORGIX engines.
 * Runs cleanly on JVM unit test runners to produce direct before/after CI metrics.
 */
class OptimizationBenchmarkTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private inline fun measureMetric(name: String, totalBytes: Long, block: () -> Unit) {
        System.gc()
        val rt = Runtime.getRuntime()
        val beforeUsed = rt.totalMemory() - rt.freeMemory()
        val t0 = System.nanoTime()
        block()
        val elapsedNs = (System.nanoTime() - t0).coerceAtLeast(1L)
        val afterUsed = rt.totalMemory() - rt.freeMemory()
        val elapsedMs = elapsedNs / 1_000_000.0
        val mb = totalBytes / (1024.0 * 1024.0)
        val mbPerSec = if (elapsedNs > 0L && totalBytes > 0L) mb / (elapsedNs / 1_000_000_000.0) else 0.0
        val heapDeltaKb = (afterUsed - beforeUsed) / 1024L
        println(
            String.format(
                Locale.US,
                "[BENCHMARK] %-42s time=%8.2f ms | size=%6.2f MiB | rate=%8.2f MiB/s | heapDelta=%+d KiB",
                name, elapsedMs, mb, mbPerSec, heapDeltaKb
            )
        )
    }

    @Test
    fun benchmarkImageForgeSparse32MiB() = runTest {
        val dir = tempFolder.newFolder("bench_sparse")
        val rawIn = File(dir, "raw_32m.img")
        val sparseOut = File(dir, "sparse_32m.simg")
        val rawOut = File(dir, "raw_unpacked_32m.img")

        // Construct 32 MiB deterministic pattern: alternating ZERO, FILL, RAW blocks
        val block = 4096
        val totalBlocks = 8192 // 32 MiB
        val zeroBlk = ByteArray(block)
        val fillBlk = ByteArray(block) { i -> (0xA0 + (i and 3)).toByte() }
        val rawBlk = ByteArray(block) { i -> ((i * 73 + 19) and 0xFF).toByte() }
        rawIn.outputStream().buffered(64 * 1024).use { out ->
            for (b in 0 until totalBlocks) {
                when (b % 4) {
                    0 -> out.write(zeroBlk)
                    1 -> out.write(fillBlk)
                    else -> out.write(rawBlk)
                }
            }
        }
        val size = rawIn.length()

        measureMetric("ImageForge.rawToSparse(32MiB)", size) {
            sparseOut.outputStream().use { out ->
                val res = ImageForgeEngine.rawToSparse(
                    rawStream = rawIn.inputStream(),
                    rawSizeBytes = size,
                    outputStream = out,
                    outputName = sparseOut.name
                )
                assertTrue(res.outputSizeBytes in 1L..size)
                assertTrue(res.chunksProcessed > 0)
            }
        }

        measureMetric("ImageForge.sparseToRaw(32MiB)", size) {
            rawOut.outputStream().use { out ->
                val res = ImageForgeEngine.sparseToRaw(
                    sparseStream = sparseOut.inputStream(),
                    outputStream = out,
                    outputName = rawOut.name
                )
                assertEquals(size, res.outputSizeBytes)
            }
        }
    }

    @Test
    fun benchmarkSha256Hasher64MiB() = runTest {
        val totalBytes = 64L * 1024L * 1024L
        val pattern = ByteArray(1024 * 1024) { i -> ((i * 31) and 0xFF).toByte() }
        val repeatableStream = object : InputStream() {
            var remaining = totalBytes
            var offset = 0
            override fun read(): Int {
                if (remaining <= 0L) return -1
                val b = pattern[offset].toInt() and 0xFF
                offset = (offset + 1) % pattern.size
                remaining--
                return b
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0L) return -1
                val want = minOf(len.toLong(), remaining).toInt()
                var left = want
                var dstOff = off
                while (left > 0) {
                    val chunk = minOf(left, pattern.size - offset)
                    System.arraycopy(pattern, offset, b, dstOff, chunk)
                    dstOff += chunk
                    offset = (offset + chunk) % pattern.size
                    left -= chunk
                }
                remaining -= want
                return want
            }
        }

        measureMetric("Sha256Hasher.compute(64MiB)", totalBytes) {
            val hash = Sha256Hasher.compute(repeatableStream)
            assertEquals(64, hash.length)
        }
    }

    @Test
    fun benchmarkCpioLz4Legacy12MiB() = runTest {
        val dir = tempFolder.newFolder("bench_cpio")
        val cpioOut = File(dir, "ramdisk_lz4.cpio")
        val chunk = ByteArray(48 * 1024) { i -> ((i * 17 + (i ushr 6)) and 0xFF).toByte() }
        val sources = (0 until 256).map { idx ->
            CpioRamdiskEngine.CpioPackSource(
                relativePath = "lib/file_${idx}.bin",
                isDirectory = false,
                modeOctal = "0644",
                sizeBytes = chunk.size.toLong(),
                openInput = { ByteArrayInputStream(chunk) }
            )
        }
        val payloadBytes = 256L * chunk.size

        measureMetric("CpioRamdisk.repack(LZ4_LEGACY,070702,12MiB)", payloadBytes) {
            val res = CpioRamdiskEngine.repackFromSources(
                sources = sources,
                compression = RamdiskCompression.LZ4_LEGACY,
                cpioVariant = "070702",
                outputFile = cpioOut
            )
            assertTrue(res.verifiedTrailer)
        }

        measureMetric("CpioRamdisk.unpack(LZ4_LEGACY,12MiB)", payloadBytes) {
            val (report, _) = CpioRamdiskEngine.unpack(
                ramdiskFile = cpioOut,
                onCreateDirectory = {},
                onWriteFile = { _, stream, _ ->
                    stream.copyTo(java.io.OutputStream.nullOutputStream())
                    "ok"
                }
            )
            assertTrue(report.valid)
            assertEquals(256, report.regularFileCount)
        }
    }

    @Test
    fun benchmarkExt4AndBootRepack() = runTest {
        val dir = tempFolder.newFolder("bench_ext_boot")
        val extImg = File(dir, "system_16m.img")
        val payload = ByteArray(64 * 1024) { i -> ((i * 23 + 3) and 0xFF).toByte() }
        val sources = (0 until 192).map { idx ->
            ExtImageEngine.ExtPackSource(
                relativePath = "app/mod_$idx.so",
                type = ExtEntryType.REGULAR,
                mode = 0b110_100_100,
                sizeBytes = payload.size.toLong(),
                openInput = { ByteArrayInputStream(payload) }
            )
        }
        val totalExtBytes = 192L * payload.size

        measureMetric("ExtImage.repack(12MiB,192files)", totalExtBytes) {
            val res = ExtImageEngine.repackExtFromEntries(
                sources = sources,
                outputRawOrTempFile = extImg,
                finalOutputFile = extImg,
                volumeName = "system",
                sparseOutput = false,
                tempDir = dir
            )
            assertTrue(res.verifiedReadable)
        }

        measureMetric("ExtImage.unpack(12MiB,192files)", totalExtBytes) {
            val extOut = ExtImageEngine.unpackExt(
                imageFile = extImg,
                onCreateDirectory = {},
                onWriteFile = { _, stream, _ ->
                    stream.copyTo(java.io.OutputStream.nullOutputStream())
                    "ok"
                }
            )
            assertEquals(192, extOut.extractedFiles)
        }

        // Boot v3 24 MiB repack
        val bootOrig = File(dir, "boot_v3_24m.img")
        val bootRepack = File(dir, "boot_v3_24m_out.img")
        val kernelSize = 16 * 1024 * 1024
        val ramdiskSize = 8 * 1024 * 1024
        val hdr = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("ANDROID!".toByteArray(Charsets.US_ASCII))
            putInt(kernelSize)
            putInt(ramdiskSize)
            putInt(0)
            putInt(1580)
            position(40)
            putInt(3)
        }.array()
        bootOrig.outputStream().buffered(64 * 1024).use { out ->
            out.write(hdr)
            val zeros = ByteArray(1024 * 1024) { 0x5A }
            repeat(16 + 8) { out.write(zeros) }
        }
        val totalBootBytes = bootOrig.length()
        measureMetric("BootForge.repack(v3,24MiB)", totalBootBytes) {
            bootRepack.outputStream().use { out ->
                val res = BootForgeEngine.repack(
                    originalFile = bootOrig,
                    outputStream = out,
                    outputName = bootRepack.name,
                    replacements = emptyMap()
                )
                assertEquals(totalBootBytes, res.outputSizeBytes)
            }
        }
    }
}
