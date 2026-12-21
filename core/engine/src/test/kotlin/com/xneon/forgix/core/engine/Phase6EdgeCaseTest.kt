package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ArchiveFormat
import com.xneon.forgix.core.model.DiagnosticSeverity
import com.xneon.forgix.core.model.ModuleAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Phase6EdgeCaseTest {

    @Test
    fun handlesEmptyAndTruncatedInputsWithoutCrashing() = runTest {
        val empty = ByteArray(0)
        assertEquals("empty", FormatDetector.detectFromSample(empty, "empty.bin").formatId)
        assertFalse(FirmwareParsers.parseDtb(empty).valid)
        assertFalse(FirmwareParsers.parseDtbo(empty).valid)
        assertFalse(FirmwareParsers.parseElf(empty).valid)
        assertFalse(FirmwareParsers.parseMbn(empty).valid)
        assertFalse(ImageForgeEngine.inspectSparse(ByteArrayInputStream(empty), 0L).valid)
        assertFalse(BootForgeEngine.analyzeHeader(empty, 0L).valid)
        assertFalse(DatBrEngine.parseTransferList("").valid)

        val truncElf64 = ByteArray(32).also {
            it[0] = 0x7F; it[1] = 'E'.code.toByte(); it[2] = 'L'.code.toByte(); it[3] = 'F'.code.toByte()
            it[4] = 2
        }
        assertFalse(FirmwareParsers.parseElf(truncElf64).valid)

        val tmp = File.createTempFile("tiny_", ".img").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
        try {
            assertFalse(BootForgeEngine.analyzeFile(tmp).valid)
            assertFalse(PayloadForgeEngine.inspectPayload(tmp).valid)
            assertFalse(PartitionForgeEngine.inspectSuper(tmp).valid)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun rejectsUnsupportedVersionsSafely() {
        val bootV9 = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("ANDROID!".toByteArray())
            position(40)
            putInt(9)
        }.array()
        assertFalse(BootForgeEngine.analyzeHeader(bootV9, 64L).valid)

        val vBootV9 = ByteBuffer.allocate(2200).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("VNDRBOOT".toByteArray())
            putInt(9)
            putInt(4096)
        }.array()
        assertFalse(BootForgeEngine.analyzeHeader(vBootV9, 2200L).valid)

        val tlV9 = DatBrEngine.parseTransferList("9\n10\n")
        assertFalse(tlV9.valid)

        val badSparse = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0xED26FF3A.toInt())
            putShort(1); putShort(0); putShort(28); putShort(12)
            putInt(0) // invalid blockSize = 0
        }.array()
        assertFalse(ImageForgeEngine.inspectSparse(ByteArrayInputStream(badSparse), 28L).valid)
    }

    @Test
    fun handlesDuplicateZipEntryNamesNonDestructively() = runTest {
        val out = ByteArrayOutputStream()
        val created = ArchiveEngine.createZip(
            outputName = "dup.zip",
            outputStream = out,
            compressionLevel = 3,
            sources = listOf(
                "file.txt" to { ByteArrayInputStream("A".toByteArray()) },
                "file.txt" to { ByteArrayInputStream("B".toByteArray()) }
            )
        )
        assertEquals(2, created.entriesWritten)
        val meta = ArchiveEngine.inspectStream(
            openStream = { ByteArrayInputStream(out.toByteArray()) },
            fileName = "dup.zip",
            fileSizeBytes = out.size().toLong()
        )
        assertEquals(ArchiveFormat.ZIP, meta.format)
        assertEquals(2, meta.entryCount)
        assertEquals(setOf("file.txt", "file (1).txt"), meta.entries.map { it.path }.toSet())
    }

    @Test
    fun droidDoctorFlagsDatBrWithoutTransferListAndZipSlip() = runTest {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("system.new.dat.br"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("../bad.sh"))
            zos.write("x".toByteArray())
            zos.closeEntry()
        }
        val bytes = baos.toByteArray()
        val report = DroidDoctorEngine.diagnoseRomZip(
            openStream = { ByteArrayInputStream(bytes) },
            fileName = "corrupt_rom.zip",
            fileSizeBytes = bytes.size.toLong()
        )
        assertTrue(report.findings.any { it.code == "MISSING_TRANSFER_LIST" && it.severity == DiagnosticSeverity.WARNING })
        assertTrue(report.findings.any { it.code == "UNSAFE_PATH" && it.severity == DiagnosticSeverity.ERROR })
    }

    @Test
    fun sha256HasherRespectsCoroutineCancellation() = runTest {
        var cancelled = false
        val infiniteZero = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                java.util.Arrays.fill(b, off, off + len, 0.toByte())
                return len
            }
        }
        val job = launch {
            try {
                Sha256Hasher.compute(infiniteZero) {
                    this@launch.cancel()
                }
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        job.join()
        assertTrue(cancelled)
    }

    @Test
    fun allNineModulesAreMarkedAvailableAfterPhase4() {
        assertEquals(9, ModuleRegistry.modules.size)
        assertTrue(ModuleRegistry.modules.all { it.availability == ModuleAvailability.AVAILABLE })
    }
}
