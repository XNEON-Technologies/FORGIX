package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.RamdiskCompression
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Large-payload stress, cooperative cancellation, hex lookup equivalence, and
 * malformed-input safety tests for XNEON FORGIX v1.2.0 optimizations.
 */
class OptimizationStressAndStabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cpioLz4LegacyMultiBlockOver4MiBBoundaryRoundTrip() = runTest {
        val dir = tempFolder.newFolder("cpio_multiblock")
        val outCpio = File(dir, "multi_5m.cpio")
        // Two 2.6 MiB files (> 5.2 MiB total) force Lz4LegacyOutputStream across the 4 MiB block boundary
        val p1 = ByteArray(2_650_000) { i -> ((i * 29 + 3) and 0xFF).toByte() }
        val p2 = ByteArray(2_650_000) { i -> ((i * 53 + 11) and 0xFF).toByte() }
        val sources = listOf(
            CpioRamdiskEngine.CpioPackSource(
                relativePath = "big_a.bin",
                isDirectory = false,
                modeOctal = "0644",
                sizeBytes = p1.size.toLong(),
                openInput = { ByteArrayInputStream(p1) }
            ),
            CpioRamdiskEngine.CpioPackSource(
                relativePath = "big_b.bin",
                isDirectory = false,
                modeOctal = "0644",
                sizeBytes = p2.size.toLong(),
                openInput = { ByteArrayInputStream(p2) }
            )
        )

        val pack = CpioRamdiskEngine.repackFromSources(
            sources = sources,
            compression = RamdiskCompression.LZ4_LEGACY,
            cpioVariant = "070702",
            outputFile = outCpio
        )
        assertTrue(pack.verifiedTrailer)
        assertEquals(2, pack.entriesWritten)

        val extracted = mutableMapOf<String, ByteArray>()
        val (report, _) = CpioRamdiskEngine.unpack(
            ramdiskFile = outCpio,
            onCreateDirectory = {},
            onWriteFile = { rel, stream, _ ->
                extracted[rel] = stream.readBytes()
                "ok"
            }
        )
        assertTrue(report.valid)
        assertTrue(report.trailerValid)
        assertArrayEquals(p1, extracted["big_a.bin"])
        assertArrayEquals(p2, extracted["big_b.bin"])
    }

    @Test
    fun partitionForgeRepackSuperStreamsLargeTailZeroPaddingWithoutLargeAllocation() = runTest {
        val dir = tempFolder.newFolder("super_pad_stress")
        val origSuper = File(dir, "super_orig.img")
        val outSuper = File(dir, "super_repacked.img")
        val tinySys = ByteArray(4097) { 0x41 }

        // Orig system partition is 512 KiB; unaligned 4097B replacement exercises chunked sector zero-padding
        val origSys = ByteArray(512 * 1024) { i -> (i and 0xFF).toByte() }
        val origVen = ByteArray(64 * 1024) { i -> ((i + 17) and 0xFF).toByte() }
        writeValidSuper(origSuper, 4 * 1024 * 1024L, origSys, origVen)

        val repSysFile = File(dir, "sys_small.img").apply { writeBytes(tinySys) }
        val rep = PartitionForgeEngine.repackSuper(
            originalSuperFile = origSuper,
            replacements = mapOf("system" to repSysFile),
            outputFile = outSuper,
            sparseOutput = false,
            tempDir = dir
        )
        assertTrue(rep.verifiedOk)

        val outSys = ByteArrayOutputStream()
        PartitionForgeEngine.extractLogicalPartition(outSuper, "system", outSys)
        val extractedBytes = outSys.toByteArray()
        assertEquals(4608, extractedBytes.size)
        assertArrayEquals(tinySys, extractedBytes.copyOfRange(0, tinySys.size))
        assertTrue(extractedBytes.copyOfRange(tinySys.size, extractedBytes.size).all { it == 0.toByte() })
    }

    @Test
    fun malformedInputsFailGracefullyWithoutOomOrCrash() = runTest {
        val dir = tempFolder.newFolder("malformed_stress")
        // Truncated sparse header
        val badSparse = File(dir, "bad.simg").apply { writeBytes(byteArrayOf(0x3A, 0xFF.toByte(), 0x26, 0xED.toByte(), 1, 0)) }
        var sparseCaught = false
        try {
            ImageForgeEngine.sparseToRaw(badSparse.inputStream(), ByteArrayOutputStream())
        } catch (_: IOException) {
            sparseCaught = true
        }
        assertTrue(sparseCaught)

        // Corrupt LZ4 Legacy invalid match offset
        val corruptLz4 = File(dir, "corrupt_lz4.cpio").apply {
            writeBytes(
                byteArrayOf(
                    0x02, 0x21, 0x4C, 0x18, // LZ4 Legacy magic
                    5, 0, 0, 0,             // block len = 5
                    0x10, 0x41,             // token (1 lit, 4 match), 'A'
                    0xFF.toByte(), 0x00,    // invalid offset 255 > outLen (1)
                    0x00
                )
            )
        }
        val insp = CpioRamdiskEngine.inspect(corruptLz4)
        assertFalse(insp.valid)
        assertTrue(insp.warnings.isNotEmpty())
    }

    @Test
    fun byteReaderHexFormatMatchesStandardEncoding() {
        val sample = byteArrayOf(0x00, 0x0F, 0x10, 0x7F, 0x80.toByte(), 0xAB.toByte(), 0xFF.toByte())
        assertEquals("00 0F 10 7F 80 AB FF", ByteReader.toHex(sample))
        assertEquals("000f107f80abff", ByteReader.toHexLower(sample))
    }

    @Test
    fun sha256HasherCancelsCooperativelyMidStream() = runTest {
        var cancelled = false
        var bytesSeen = 0L
        lateinit var job: Job
        job = launch {
            val endless = object : InputStream() {
                override fun read(): Int = 0x5A
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    java.util.Arrays.fill(b, off, off + len, 0x5A.toByte())
                    return len
                }
            }
            try {
                Sha256Hasher.compute(endless) { progressBytes ->
                    bytesSeen = progressBytes
                    if (progressBytes >= 512 * 1024L) {
                        job.cancel()
                    }
                }
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        job.join()
        assertTrue("Expected at least 512 KiB hashed before cancel, got $bytesSeen", bytesSeen >= 512 * 1024L)
        assertTrue("Expected CancellationException inside Sha256Hasher", cancelled)
    }

    private fun writeValidSuper(outFile: File, maxGroupBytes: Long, systemBytes: ByteArray, vendorBytes: ByteArray) {
        val metaMax = 65536L
        val logBlock = 4096L
        val dataStartSector = ((4096L + 8192L + metaMax * 2L) + 4095L) / 512L
        val alignSec = 2048L
        fun alignSecUp(s: Long): Long = ((s + alignSec - 1L) / alignSec) * alignSec

        val sysSector = alignSecUp(dataStartSector)
        val sysSectors = (systemBytes.size.toLong() + 511L) / 512L
        val venSector = alignSecUp(sysSector + sysSectors)
        val venSectors = (vendorBytes.size.toLong() + 511L) / 512L
        val rawSize = alignSecUp(venSector + venSectors) * 512L

        outFile.outputStream().use { it.write(ByteArray(rawSize.toInt())) }
        java.io.RandomAccessFile(outFile, "rw").use { raf ->
            raf.seek(sysSector * 512L); raf.write(systemBytes)
            raf.seek(venSector * 512L); raf.write(vendorBytes)

            val tables = ByteArray(264)
            val tb = ByteBuffer.wrap(tables).order(ByteOrder.LITTLE_ENDIAN)
            System.arraycopy("system".toByteArray(), 0, tables, 0, 6)
            tb.putInt(40, 0); tb.putInt(44, 1); tb.putInt(48, 0)
            System.arraycopy("vendor".toByteArray(), 0, tables, 52, 6)
            tb.putInt(52 + 40, 1); tb.putInt(52 + 44, 1); tb.putInt(52 + 48, 0)
            tb.putLong(104, sysSectors); tb.putInt(112, 0); tb.putLong(116, sysSector); tb.putInt(124, 0)
            tb.putLong(128, venSectors); tb.putInt(136, 0); tb.putLong(140, venSector); tb.putInt(148, 0)
            System.arraycopy("main".toByteArray(), 0, tables, 152, 4)
            tb.putLong(152 + 40, maxGroupBytes)
            tb.putLong(200, sysSector); tb.putInt(208, 4096); tb.putInt(212, 0); tb.putLong(216, rawSize)
            System.arraycopy("super".toByteArray(), 0, tables, 224, 5)

            val hdr = ByteArray(256)
            val hb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            hb.putInt(0, 0x414C5030); hb.putShort(4, 10); hb.putShort(6, 0); hb.putInt(8, 256)
            hb.putInt(44, tables.size)
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(tables), 0, hdr, 48, 32)
            hb.putInt(80, 0); hb.putInt(84, 2); hb.putInt(88, 52)
            hb.putInt(92, 104); hb.putInt(96, 2); hb.putInt(100, 24)
            hb.putInt(104, 152); hb.putInt(108, 1); hb.putInt(112, 48)
            hb.putInt(116, 200); hb.putInt(120, 1); hb.putInt(124, 64)
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(hdr), 0, hdr, 12, 32)

            val geo = ByteArray(52)
            val gb = ByteBuffer.wrap(geo).order(ByteOrder.LITTLE_ENDIAN)
            gb.putInt(0, 0x616C4467); gb.putInt(4, 52)
            gb.putInt(40, metaMax.toInt()); gb.putInt(44, 2); gb.putInt(48, logBlock.toInt())
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(geo), 0, geo, 8, 32)

            raf.seek(4096L); raf.write(geo)
            raf.seek(8192L); raf.write(geo)
            raf.seek(12288L); raf.write(hdr); raf.write(tables)
        }
    }
}
