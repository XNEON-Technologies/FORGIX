package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.DiagnosticSeverity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Phase4EnginesTest {

    @Test
    fun droidDoctorDiagnosesPayloadRomAndIncludesStaticDisclaimer() = runTest {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("META-INF/com/android/metadata"))
            zos.write("post-build-incremental=12345\nota-type=AB\n".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("payload.bin"))
            zos.write("CrAU".toByteArray())
            zos.closeEntry()
            val bootHdr = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("ANDROID!".toByteArray())
                position(40)
                putInt(3)
            }.array()
            zos.putNextEntry(ZipEntry("boot.img"))
            zos.write(bootHdr)
            zos.closeEntry()
        }
        val bytes = baos.toByteArray()
        val report = DroidDoctorEngine.diagnoseRomZip(
            openStream = { ByteArrayInputStream(bytes) },
            fileName = "test_ota.zip",
            fileSizeBytes = bytes.size.toLong()
        )
        assertTrue(report.detectedLayout.contains("payload.bin"))
        assertEquals("AB", report.androidMetadata["ota-type"])
        assertTrue(report.findings.any { it.code == "BOOT_HEADER_OK" })
        assertTrue(report.findings.any { it.severity == DiagnosticSeverity.UNSUPPORTED && it.code == "STATIC_ONLY_LIMIT" })
        val md = DroidDoctorEngine.formatMarkdownReport(report)
        assertTrue(md.contains("XNEON FORGIX"))
        assertTrue(md.contains("do not guarantee flashing safety"))
    }

    @Test
    fun droidTerminalBlocksPrivilegedCommandsAndRunsSafeTools() = runTest {
        val env = TerminalEnvSnapshot(
            workspaceLabel = "PixelProj",
            androidVersion = "15",
            abi = "arm64-v8a",
            device = "XNEON Test",
            availableStorageBytes = 10_000_000L,
            totalStorageBytes = 64_000_000L,
            appVersion = "0.4.0-alpha"
        )
        val content = "HELLO_FORGIX_TEST".toByteArray()
        val handles = listOf(
            TerminalFileHandle("note.txt", false, content.size.toLong(), 1000L) {
                ByteArrayInputStream(content)
            }
        )

        val blocked = DroidTerminalEngine.execute("su -c id", env, handles, emptyList())
        assertTrue(blocked.isError)
        assertTrue(blocked.output.contains("BLOCKED"))

        val ls = DroidTerminalEngine.execute("ls", env, handles, emptyList())
        assertFalse(ls.isError)
        assertTrue(ls.output.contains("note.txt"))

        val hash = DroidTerminalEngine.execute("hash note.txt", env, handles, emptyList())
        assertFalse(hash.isError)
        assertEquals(64, hash.output.substringBefore(' ').length)

        val strings = DroidTerminalEngine.execute("strings note.txt", env, handles, emptyList())
        assertTrue(strings.output.contains("HELLO_FORGIX_TEST"))

        val about = DroidTerminalEngine.execute("about", env, handles, emptyList())
        assertTrue(about.output.contains("Shivansh Ranjan Tripathi"))
    }
}
