package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ArchiveFormat
import com.xneon.forgix.core.model.ArchiveSecurityPolicy
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveEngineTest {

    @Test
    fun sanitizeEntryPathBlocksTraversalAndAbsolutePaths() {
        assertTrue(ArchiveEngine.sanitizeEntryPath("../evil.sh").isFailure)
        assertTrue(ArchiveEngine.sanitizeEntryPath("a/../../evil.sh").isFailure)
        assertTrue(ArchiveEngine.sanitizeEntryPath("/etc/passwd").isFailure)
        assertTrue(ArchiveEngine.sanitizeEntryPath("C:\\Windows\\cmd.exe").isFailure)
        assertTrue(ArchiveEngine.sanitizeEntryPath("good\u0000evil").isFailure)
        assertEquals("dir/sub/file.txt", ArchiveEngine.sanitizeEntryPath("dir\\./sub/file.txt").getOrThrow())
    }

    @Test
    fun createBrowsePreviewAndExtractZipSafely() = runTest {
        val zipOut = ByteArrayOutputStream()
        val created = ArchiveEngine.createZip(
            outputName = "test.zip",
            outputStream = zipOut,
            compressionLevel = 6,
            sources = listOf(
                "docs/readme.txt" to { ByteArrayInputStream("XNEON FORGIX".toByteArray()) },
                "bin/data.bin" to { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) }
            )
        )
        assertEquals(2, created.entriesWritten)
        assertEquals(64, created.sha256.length)
        val zipBytes = zipOut.toByteArray()

        val meta = ArchiveEngine.inspectStream(
            openStream = { ByteArrayInputStream(zipBytes) },
            fileName = "test.zip",
            fileSizeBytes = zipBytes.size.toLong()
        )
        assertEquals(ArchiveFormat.ZIP, meta.format)
        assertEquals(2, meta.entryCount)
        assertEquals(0, meta.suspiciousEntryCount)

        val (preview, truncated) = ArchiveEngine.previewTextEntry(
            openStream = { ByteArrayInputStream(zipBytes) },
            fileName = "test.zip",
            targetPath = "docs/readme.txt"
        )
        assertEquals("XNEON FORGIX", preview)
        assertTrue(!truncated)

        val extracted = mutableMapOf<String, ByteArray>()
        val res = ArchiveEngine.extractArchive(
            openStream = { ByteArrayInputStream(zipBytes) },
            fileName = "test.zip",
            fileSizeBytes = zipBytes.size.toLong(),
            selectedPaths = setOf("docs/readme.txt"),
            onWriteEntry = { rel, input, _, _ ->
                val data = input.readBytes()
                extracted[rel] = data
                data.size.toLong()
            }
        )
        assertEquals(1, res.extractedFiles)
        assertEquals(1, res.skippedEntries)
        assertEquals("XNEON FORGIX", extracted["docs/readme.txt"]?.toString(Charsets.UTF_8))
    }

    @Test
    fun rejectsZipSlipDuringExtraction() = runTest {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../escape.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("safe.txt"))
            zos.write("ok".toByteArray())
            zos.closeEntry()
        }
        val bytes = baos.toByteArray()
        val written = mutableMapOf<String, String>()
        val res = ArchiveEngine.extractArchive(
            openStream = { ByteArrayInputStream(bytes) },
            fileName = "evil.zip",
            fileSizeBytes = bytes.size.toLong(),
            onWriteEntry = { rel, input, _, _ ->
                val d = input.readBytes()
                written[rel] = d.toString(Charsets.UTF_8)
                d.size.toLong()
            }
        )
        assertEquals(1, res.rejectedEntries)
        assertEquals(1, res.extractedFiles)
        assertTrue("safe.txt" in written)
        assertTrue(written.keys.none { it.contains("escape") })
    }

    @Test(expected = IOException::class)
    fun enforcesArchiveBombByteLimit() = runTest {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("big.bin"))
            zos.write(ByteArray(4096))
            zos.closeEntry()
        }
        val bytes = baos.toByteArray()
        ArchiveEngine.extractArchive(
            openStream = { ByteArrayInputStream(bytes) },
            fileName = "bomb.zip",
            fileSizeBytes = bytes.size.toLong(),
            policy = ArchiveSecurityPolicy(maxSingleEntryBytes = 512L),
            onWriteEntry = { _, input, _, _ -> input.readBytes().size.toLong() }
        )
    }

    @Test
    fun supportsTarGzTarXzBz2ZstAndLz4And7z() = runTest {
        val payload = "FORGIX_STREAM_PAYLOAD".toByteArray()

        // TAR.GZ
        val tarGz = ByteArrayOutputStream().also { out ->
            GzipCompressorOutputStream(out).use { gz ->
                TarArchiveOutputStream(gz).use { tos ->
                    val entry = TarArchiveEntry("hello.txt").apply { size = payload.size.toLong() }
                    tos.putArchiveEntry(entry)
                    tos.write(payload)
                    tos.closeArchiveEntry()
                    tos.finish()
                }
            }
        }.toByteArray()
        val tgMeta = ArchiveEngine.inspectStream({ ByteArrayInputStream(tarGz) }, "a.tar.gz", tarGz.size.toLong())
        assertEquals(ArchiveFormat.TAR_GZ, tgMeta.format)
        assertEquals(1, tgMeta.entryCount)

        // Single-stream XZ, BZIP2, ZSTD, LZ4
        val xz = ByteArrayOutputStream().also { XZCompressorOutputStream(it).use { s -> s.write(payload) } }.toByteArray()
        val bz2 = ByteArrayOutputStream().also { BZip2CompressorOutputStream(it).use { s -> s.write(payload) } }.toByteArray()
        val zst = ByteArrayOutputStream().also { ZstdCompressorOutputStream(it).use { s -> s.write(payload) } }.toByteArray()
        val lz4 = ByteArrayOutputStream().also { FramedLZ4CompressorOutputStream(it).use { s -> s.write(payload) } }.toByteArray()

        suspend fun checkStream(bytes: ByteArray, name: String, expected: ArchiveFormat) {
            var out = ByteArray(0)
            val res = ArchiveEngine.extractArchive(
                openStream = { ByteArrayInputStream(bytes) },
                fileName = name,
                fileSizeBytes = bytes.size.toLong(),
                onWriteEntry = { _, input, _, _ ->
                    out = input.readBytes()
                    out.size.toLong()
                }
            )
            assertEquals(expected, res.format)
            assertEquals("FORGIX_STREAM_PAYLOAD", out.toString(Charsets.UTF_8))
        }

        checkStream(xz, "file.txt.xz", ArchiveFormat.XZ)
        checkStream(bz2, "file.txt.bz2", ArchiveFormat.BZIP2)
        checkStream(zst, "file.txt.zst", ArchiveFormat.ZSTD)
        checkStream(lz4, "file.txt.lz4", ArchiveFormat.LZ4_FRAMED)

        // 7Z round-trip
        val src = File.createTempFile("src", ".txt").apply { writeBytes(payload); deleteOnExit() }
        val sevenZFile = File.createTempFile("arc", ".7z").apply { deleteOnExit() }
        try {
            SevenZOutputFile(sevenZFile).use { out ->
                val e = out.createArchiveEntry(src, "inside.txt")
                out.putArchiveEntry(e)
                out.write(payload)
                out.closeArchiveEntry()
                out.finish()
            }
            val meta7z = ArchiveEngine.inspectStream(
                openStream = { sevenZFile.inputStream() },
                fileName = "arc.7z",
                fileSizeBytes = sevenZFile.length(),
                seekableFileProvider = { sevenZFile }
            )
            assertEquals(ArchiveFormat.SEVEN_Z, meta7z.format)
            assertEquals(1, meta7z.entryCount)
        } finally {
            src.delete()
            sevenZFile.delete()
        }
    }
}
