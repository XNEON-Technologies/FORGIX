package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ExtEntryType
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.GeneralImageKind
import com.xneon.forgix.core.model.ModuleId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GeneralImageAndExtTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun ext4RoundTripOriginalUnpackModifyRepackAndVerify() = runTest {
        val workDir = tempFolder.newFolder("ext_roundtrip")
        val originalImg = File(workDir, "system_orig.img")
        val multiBlockPayload = ByteArray(10_500) { i -> ((i * 31 + 7) and 0xFF).toByte() }
        val smallPropPayload = "ro.product.brand=XNEON\nro.build.version.release=15\n".toByteArray(Charsets.UTF_8)

        val initialSources = listOf(
            ExtImageEngine.ExtPackSource(
                relativePath = "etc",
                type = ExtEntryType.DIRECTORY,
                mode = 0b111_101_101, // 0755
                uid = 0,
                gid = 0,
                selinuxContext = "u:object_r:system_file:s0"
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "etc/build.prop",
                type = ExtEntryType.REGULAR,
                mode = 0b110_100_100, // 0644
                uid = 0,
                gid = 0,
                selinuxContext = "u:object_r:system_file:s0",
                sizeBytes = smallPropPayload.size.toLong(),
                openInput = { ByteArrayInputStream(smallPropPayload) }
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "bin",
                type = ExtEntryType.DIRECTORY,
                mode = 0b111_101_001, // 0751
                uid = 0,
                gid = 2000,
                selinuxContext = "u:object_r:system_file:s0"
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "bin/tool.bin",
                type = ExtEntryType.REGULAR,
                mode = 0b111_101_101, // 0755
                uid = 0,
                gid = 2000,
                selinuxContext = "u:object_r:system_file:s0",
                sizeBytes = multiBlockPayload.size.toLong(),
                openInput = { ByteArrayInputStream(multiBlockPayload) }
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "bin/sh",
                type = ExtEntryType.SYMLINK,
                mode = 0b111_111_111, // 0777
                uid = 0,
                gid = 2000,
                selinuxContext = "u:object_r:system_file:s0",
                symlinkTarget = "toybox"
            )
        )

        val packOrig = ExtImageEngine.repackExtFromEntries(
            sources = initialSources,
            outputRawOrTempFile = originalImg,
            finalOutputFile = originalImg,
            volumeName = "system",
            sparseOutput = false,
            tempDir = workDir
        )
        assertTrue(packOrig.verifiedOk)
        assertTrue(originalImg.length() >= 8L * 1024L * 1024L)

        // General Image Unpacker should recognize it as raw EXT_FILESYSTEM
        val inspection = GeneralImageEngine.inspectFile(originalImg, "system_orig.img")
        assertEquals(GeneralImageKind.EXT_FILESYSTEM, inspection.kind)
        assertNotNull(inspection.extReport)
        assertTrue(inspection.extReport!!.valid)
        assertEquals("system", inspection.extReport!!.volumeName)
        assertEquals(2, inspection.extReport!!.regularFileCount)
        assertEquals(2, inspection.extReport!!.directoryCount)
        assertEquals(1, inspection.extReport!!.symlinkCount)

        // Unpack EXT4 and verify extracted files + metadata manifest
        val unpackedDirs = mutableSetOf<String>()
        val unpackedFiles = linkedMapOf<String, ByteArray>()
        val unpackRes = ExtImageEngine.unpackExt(
            imageFile = originalImg,
            wasSparse = false,
            onCreateDirectory = { rel -> unpackedDirs += rel },
            onWriteFile = { rel, stream, _ ->
                unpackedFiles[rel] = stream.readBytes()
                "sha256-test"
            }
        )
        assertEquals(2, unpackRes.extractedFiles)
        assertTrue(unpackedDirs.contains("etc"))
        assertTrue(unpackedDirs.contains("bin"))
        assertArrayEquals(smallPropPayload, unpackedFiles["etc/build.prop"])
        assertArrayEquals(multiBlockPayload, unpackedFiles["bin/tool.bin"])

        val manifest = ExtImageEngine.parseMetadataManifest(unpackRes.metadataJson)
        assertEquals("system", manifest.volumeName)
        assertEquals("0751", manifest.entriesByPath["bin"]?.modeOctal)
        assertEquals(2000, manifest.entriesByPath["bin"]?.gid)
        assertEquals("u:object_r:system_file:s0", manifest.entriesByPath["etc/build.prop"]?.selinuxContext)
        assertEquals("toybox", manifest.entriesByPath["bin/sh"]?.symlinkTarget)

        // Modify extracted contents (edit build.prop + add new file), then repack as SPARSE EXT4
        val updatedProp = (String(smallPropPayload, Charsets.UTF_8) + "ro.forgix.patched=true\n").toByteArray(Charsets.UTF_8)
        val extraBanner = "XNEON_PATCHED_OVERLAY".toByteArray(Charsets.UTF_8)
        val repackedSources = listOf(
            ExtImageEngine.ExtPackSource(
                relativePath = "etc",
                type = ExtEntryType.DIRECTORY,
                mode = 0b111_101_101,
                uid = 0,
                gid = 0,
                selinuxContext = "u:object_r:system_file:s0"
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "etc/build.prop",
                type = ExtEntryType.REGULAR,
                mode = 0b110_100_100,
                uid = 0,
                gid = 0,
                selinuxContext = "u:object_r:system_file:s0",
                sizeBytes = updatedProp.size.toLong(),
                openInput = { ByteArrayInputStream(updatedProp) }
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "etc/forgix.txt",
                type = ExtEntryType.REGULAR,
                mode = 0b110_100_100,
                uid = 0,
                gid = 0,
                selinuxContext = "u:object_r:system_file:s0",
                sizeBytes = extraBanner.size.toLong(),
                openInput = { ByteArrayInputStream(extraBanner) }
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "bin",
                type = ExtEntryType.DIRECTORY,
                mode = 0b111_101_001,
                uid = 0,
                gid = 2000,
                selinuxContext = "u:object_r:system_file:s0"
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "bin/tool.bin",
                type = ExtEntryType.REGULAR,
                mode = 0b111_101_101,
                uid = 0,
                gid = 2000,
                selinuxContext = "u:object_r:system_file:s0",
                sizeBytes = multiBlockPayload.size.toLong(),
                openInput = { ByteArrayInputStream(multiBlockPayload) }
            ),
            ExtImageEngine.ExtPackSource(
                relativePath = "bin/sh",
                type = ExtEntryType.SYMLINK,
                mode = 0b111_111_111,
                uid = 0,
                gid = 2000,
                selinuxContext = "u:object_r:system_file:s0",
                symlinkTarget = "toybox"
            )
        )
        val sparseOut = File(workDir, "system_repacked_sparse.img")
        val sparseTempRaw = File(workDir, "tmp_repack_raw.img")
        val sparseRes = ExtImageEngine.repackExtFromEntries(
            sources = repackedSources,
            outputRawOrTempFile = sparseTempRaw,
            finalOutputFile = sparseOut,
            volumeName = "system",
            sparseOutput = true,
            tempDir = workDir
        )
        assertTrue(sparseRes.verifiedOk)
        assertTrue(sparseRes.sparseWrapped)
        assertTrue(sparseOut.exists() && sparseOut.length() > 0L)

        // Verify GeneralImageEngine detects the sparse-wrapped EXT image and peeks inside cleanly
        val sparseInspection = GeneralImageEngine.inspectFile(sparseOut, "system_repacked_sparse.img")
        assertEquals(GeneralImageKind.SPARSE_EXT_FILESYSTEM, sparseInspection.kind)
        assertNotNull(sparseInspection.sparseReport)

        // Unsparse and verify repacked files + preserved permissions/SELinux
        val unsparsedRaw = File(workDir, "verified_raw.img")
        sparseOut.inputStream().use { ins ->
            unsparsedRaw.outputStream().use { outs ->
                ImageForgeEngine.sparseToRaw(ins, sparseOut.length(), outs)
            }
        }
        val verifyFiles = linkedMapOf<String, ByteArray>()
        val verifyUnpack = ExtImageEngine.unpackExt(
            imageFile = unsparsedRaw,
            wasSparse = true,
            onCreateDirectory = {},
            onWriteFile = { rel, stream, _ ->
                verifyFiles[rel] = stream.readBytes()
                "ok"
            }
        )
        assertEquals(3, verifyUnpack.extractedFiles)
        assertArrayEquals(updatedProp, verifyFiles["etc/build.prop"])
        assertArrayEquals(extraBanner, verifyFiles["etc/forgix.txt"])
        assertArrayEquals(multiBlockPayload, verifyFiles["bin/tool.bin"])

        val verifyManifest = ExtImageEngine.parseMetadataManifest(verifyUnpack.metadataJson)
        assertEquals("0751", verifyManifest.entriesByPath["bin"]?.modeOctal)
        assertEquals("u:object_r:system_file:s0", verifyManifest.entriesByPath["etc/forgix.txt"]?.selinuxContext)
    }

    @Test
    fun generalImageDetectsBootImagesAndBlocksWrongProcessing() {
        val dir = tempFolder.newFolder("boot_guard")
        // Android Boot Image v2
        val bootV2 = File(dir, "boot.img")
        val v2Buf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        v2Buf.put("ANDROID!".toByteArray(Charsets.US_ASCII))
        v2Buf.putInt(1024) // kernel_size
        v2Buf.putInt(0)
        v2Buf.putInt(512)  // ramdisk_size
        v2Buf.putInt(0)
        v2Buf.putInt(0)
        v2Buf.putInt(0)
        v2Buf.putInt(0)
        v2Buf.putInt(2048) // page_size
        v2Buf.putInt(2)    // header_version
        bootV2.writeBytes(v2Buf.array())

        val inspV2 = GeneralImageEngine.inspectFile(bootV2, "boot.img")
        assertEquals(GeneralImageKind.BOOT_IMAGE, inspV2.kind)
        assertEquals(ModuleId.BOOTFORGE, inspV2.recommendedModule)
        assertEquals(GeneralImageEngine.BOOT_WARNING_MESSAGE, inspV2.warningBanner)

        // Android Vendor Boot v4
        val vendorBoot = File(dir, "vendor_boot.img")
        val vbBuf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        vbBuf.put("VNDRBOOT".toByteArray(Charsets.US_ASCII))
        vbBuf.putInt(4)
        vbBuf.putInt(4096)
        vendorBoot.writeBytes(vbBuf.array())

        val inspVb = GeneralImageEngine.inspectFile(vendorBoot, "vendor_boot.img")
        assertEquals(GeneralImageKind.BOOT_IMAGE, inspVb.kind)
        assertEquals(ModuleId.BOOTFORGE, inspVb.recommendedModule)
        assertEquals(GeneralImageEngine.BOOT_WARNING_MESSAGE, inspVb.warningBanner)
    }

    @Test
    fun generalImageRoutesSpecializedFormatsAndPicturesAccurately() {
        val dir = tempFolder.newFolder("routing")

        // OTA payload.bin
        val payload = File(dir, "payload.bin")
        val pBuf = ByteBuffer.allocate(64).order(ByteOrder.BIG_ENDIAN)
        pBuf.put("CrAU".toByteArray(Charsets.US_ASCII))
        pBuf.putLong(2L)
        pBuf.putLong(32L)
        payload.writeBytes(pBuf.array())
        val pInsp = GeneralImageEngine.inspectFile(payload, "payload.bin")
        assertEquals(GeneralImageKind.OTA_PAYLOAD, pInsp.kind)
        assertEquals(ModuleId.PAYLOADFORGE, pInsp.recommendedModule)

        // DTB firmware
        val dtb = File(dir, "dt.dtb")
        val dtbBuf = ByteBuffer.allocate(64).order(ByteOrder.BIG_ENDIAN)
        dtbBuf.putInt(0xD00DFEED.toInt())
        dtbBuf.putInt(64)
        dtbBuf.putInt(40)
        dtbBuf.putInt(48)
        dtb.writeBytes(dtbBuf.array())
        val dInsp = GeneralImageEngine.inspectFile(dtb, "dt.dtb")
        assertEquals(GeneralImageKind.FIRMWARE, dInsp.kind)
        assertEquals(ModuleId.FIRMWAREFORGE, dInsp.recommendedModule)

        // ZIP archive
        val zipFile = File(dir, "rom.zip")
        ZipOutputStream(zipFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("META-INF/hello.txt"))
            zos.write("ok".toByteArray())
            zos.closeEntry()
        }
        val zInsp = GeneralImageEngine.inspectFile(zipFile, "rom.zip")
        assertEquals(GeneralImageKind.ARCHIVE, zInsp.kind)
        assertEquals(ModuleId.ARCHIVEFORGE, zInsp.recommendedModule)

        // PNG Picture Media with IHDR dimensions
        val png = File(dir, "bootlogo.png")
        val pngBuf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        pngBuf.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        pngBuf.putInt(13)
        pngBuf.put("IHDR".toByteArray(Charsets.US_ASCII))
        pngBuf.putInt(1080)
        pngBuf.putInt(2400)
        png.writeBytes(pngBuf.array())
        val pngInsp = GeneralImageEngine.inspectFile(png, "bootlogo.png")
        assertEquals(GeneralImageKind.PICTURE_MEDIA, pngInsp.kind)
        assertTrue(pngInsp.readOnlyFsDetails.any { it.key == "Dimensions" && it.value == "1080 x 2400 px" })

        // EROFS read-only filesystem
        val erofs = File(dir, "product_erofs.img")
        val erofsBytes = ByteArray(2048)
        ByteBuffer.wrap(erofsBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(1024, 0xE0F5E1E2.toInt())
        erofs.writeBytes(erofsBytes)
        val erofsInsp = GeneralImageEngine.inspectFile(erofs, "product_erofs.img")
        assertEquals(GeneralImageKind.READ_ONLY_FS, erofsInsp.kind)
    }

    @Test
    fun malformedAndTruncatedImagesFailSafelyWithoutOom() = runTest {
        val dir = tempFolder.newFolder("corrupt")

        // Empty file
        val empty = File(dir, "empty.img").apply { writeBytes(ByteArray(0)) }
        assertEquals(GeneralImageKind.UNSUPPORTED, GeneralImageEngine.inspectFile(empty, "empty.img").kind)
        assertFalse(ExtImageEngine.inspectExt(empty).valid)

        // Truncated EXT magic
        val truncExt = File(dir, "trunc.img")
        val b = ByteArray(2048)
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putShort(1024 + 0x38, 0xEF53.toShort())
        truncExt.writeBytes(b)
        val extRep = ExtImageEngine.inspectExt(truncExt)
        assertFalse(extRep.valid)
        assertFalse(extRep.warnings.isEmpty())

        // Crafted PartitionForge LP metadata claiming 512 MiB tablesSize -> must reject without OOM
        val bigLp = ByteArray(16384)
        val b2 = ByteBuffer.wrap(bigLp).order(ByteOrder.LITTLE_ENDIAN)
        b2.putInt(4096, 0x67446C61) // geom magic at offset 4096
        b2.putInt(4096 + 4, 128)    // geom struct_size
        b2.putInt(4096 + 40, 4096)  // metadata_max_size
        b2.putInt(4096 + 44, 1)     // slot count
        b2.putInt(12288, 0x414C5030) // LP_METADATA_HEADER_MAGIC at 4096 + 8192 = 12288
        b2.putShort(12288 + 4, 10)
        b2.putShort(12288 + 6, 0)
        b2.putInt(12288 + 8, 256)        // header_size
        b2.putInt(12288 + 44, 512 * 1024 * 1024) // crafted 512 MiB tables_size
        val craftedFile = File(dir, "super_crafted.img").apply { writeBytes(bigLp) }
        val partRep = PartitionForgeEngine.inspectSuper(craftedFile)
        assertFalse(partRep.valid)
        assertTrue(partRep.warnings.any { it.contains("exceeds safety cap") })
    }

    @Test
    fun formatDetectorHasNoStalePhaseOnePlannedLabels() {
        val dummy = ByteArray(256)
        val names = listOf(
            "system.new.dat.br", "system.transfer.list", "boot.img", "dt.dtb",
            "boot.elf", "tz.mbn", "archive.tar", "archive.7z", "unknown.bin"
        )
        for (name in names) {
            val det = FormatDetector.detectFromSample(dummy, name, dummy.size.toLong())
            assertFalse("Stale planned text in $name: ${det.notes}", det.notes.orEmpty().contains("planned in", ignoreCase = true))
        }
        val elf = ByteArray(64).apply {
            this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
            this[4] = 2; this[5] = 1
        }
        val elfDet = FormatDetector.detectFromSample(elf, "vmlinux.elf", 64L)
        assertEquals(FormatCategory.FIRMWARE, elfDet.category)
        assertFalse(elfDet.notes.orEmpty().contains("planned in", ignoreCase = true))
    }

    @Test
    fun githubBugReportTargetsOfficialRepoAndSanitizesPaths() {
        val draft = BugReportDraft(
            title = "Crash on malformed super.img",
            description = "App stops when opening truncated super.img.",
            stepsToReproduce = "1. Open PartitionForge\n2. Pick truncated super.img",
            expectedBehavior = "Graceful warning banner",
            actualBehavior = "Unexpected error toast",
            appVersion = "1.0.3 (1030)",
            androidVersion = "Android 15 (API 35)",
            deviceInfo = "ARM64 Device",
            includeLogs = true,
            diagnosticLogs = listOf(
                "[ERROR] Task failed at content://com.android.externalstorage.documents/tree/primary%3AROM/secret.img",
                "[INFO] Temp path /storage/emulated/0/Download/private/boot.img removed"
            )
        )
        val url = ForgixBugReportBuilder.buildGitHubIssueUrl(draft)
        assertTrue(url.startsWith("https://github.com/XNEON-Technologies/FORGIX/issues/new"))
        val md = ForgixBugReportBuilder.formatMarkdownBody(draft)
        assertTrue(md.contains("1.0.3 (1030)"))
        assertTrue(md.contains("<saf-uri>"))
        assertTrue(md.contains("<storage-path>"))
        assertFalse(md.contains("secret.img"))
        assertFalse(md.contains("/storage/emulated/0/Download/private/boot.img"))
    }
}
