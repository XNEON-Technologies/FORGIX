package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.DetectionConfidence
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.ModuleId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EngineParsersTest {

    @Test
    fun detectsAndroidBootImageV3() {
        val buf = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("ANDROID!".toByteArray(Charsets.US_ASCII))
        buf.putInt(12_345_678) // kernel_size
        buf.putInt(2_345_678)  // ramdisk_size
        buf.putInt(0)          // os_version
        buf.putInt(1580)       // header_size
        buf.position(40)
        buf.putInt(3)          // header_version
        buf.put("androidboot.hardware=qcom".toByteArray(Charsets.US_ASCII))

        val result = FormatDetector.detectFromSample(buf.array(), "boot.img", 67_108_864L)
        assertEquals("android_boot_v3", result.formatId)
        assertEquals(FormatCategory.BOOT_IMAGE, result.category)
        assertEquals(DetectionConfidence.HEADER_MATCH, result.confidence)
        assertEquals(ModuleId.BOOTFORGE, result.suggestedModule)
        assertTrue(result.headerFields.any { it.key == "Header Version" && it.value == "v3" })
    }

    @Test
    fun detectsVendorBootImageV4() {
        val buf = ByteBuffer.allocate(2200).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("VNDRBOOT".toByteArray(Charsets.US_ASCII))
        buf.putInt(4)    // header_version
        buf.putInt(4096) // page_size
        buf.position(24)
        buf.putInt(5_000_000) // vendor_ramdisk_size

        val result = FormatDetector.detectFromSample(buf.array(), "vendor_boot.img", 100_000_000L)
        assertEquals("vendor_boot_v4", result.formatId)
        assertEquals(ModuleId.BOOTFORGE, result.suggestedModule)
        assertTrue(result.headerFields.any { it.key == "Page Size" && it.value == "4096 bytes" })
    }

    @Test
    fun detectsAndroidSparseImageAndComputesRawSize() {
        val buf = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0xED26FF3A.toInt())
        buf.putShort(1)    // major
        buf.putShort(0)    // minor
        buf.putShort(28)   // file_hdr_sz
        buf.putShort(12)   // chunk_hdr_sz
        buf.putInt(4096)   // blk_sz
        buf.putInt(1024)   // total_blks => 4 MiB
        buf.putInt(16)     // total_chunks
        buf.putInt(0)      // checksum

        val result = FormatDetector.detectFromSample(buf.array(), "system.img", 2_000_000L)
        assertEquals("android_sparse", result.formatId)
        assertEquals(ModuleId.IMAGEFORGE, result.suggestedModule)
        assertTrue(result.headerFields.any { it.key == "Estimated Raw Size" && it.value == "4.00 MiB" })
    }

    @Test
    fun detectsOtaPayloadCrAU() {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
        buf.put("CrAU".toByteArray(Charsets.US_ASCII))
        buf.putLong(2L)     // version
        buf.putLong(4096L)  // manifest size
        buf.putInt(267)     // metadata signature size

        val result = FormatDetector.detectFromSample(buf.array(), "payload.bin", 1_000_000_000L)
        assertEquals("ota_payload", result.formatId)
        assertEquals(ModuleId.PAYLOADFORGE, result.suggestedModule)
        assertTrue(result.headerFields.any { it.key == "Metadata Signature Size" && it.value == "267 bytes" })
    }

    @Test
    fun detectsSuperLpMetadataGeometryAtOffset4096() {
        val bytes = ByteArray(4148)
        val bb = ByteBuffer.wrap(bytes, 4096, 52).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x616C4467) // magic
        bb.putInt(52)         // struct_size
        bb.position(4096 + 40)
        bb.putInt(65536)      // metadata_max_size
        bb.putInt(2)          // slot_count
        bb.putInt(4096)       // logical_block_size

        val result = FormatDetector.detectFromSample(bytes, "super.img", 4_000_000_000L)
        assertEquals("lp_super", result.formatId)
        assertEquals(ModuleId.PARTITIONFORGE, result.suggestedModule)
        assertTrue(result.headerFields.any { it.key == "Metadata Slot Count" && it.value == "2" })
    }

    @Test
    fun detectsDtbDtboAndElf64Aarch64() {
        val dtb = ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0xD00DFEED.toInt())
            putInt(1024)
            putInt(56)
            putInt(512)
            putInt(40)
            putInt(17)
            putInt(16)
        }.array()
        assertEquals("dtb", FormatDetector.detectFromSample(dtb, "board.dtb").formatId)

        val dtbo = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0xD7B7AB1E.toInt())
            putInt(4096)
            putInt(32)
            putInt(32)
            putInt(4)
            putInt(32)
            putInt(2048)
            putInt(0)
        }.array()
        assertEquals("dtbo", FormatDetector.detectFromSample(dtbo, "dtbo.img").formatId)

        val elf = ByteArray(20).apply {
            this[0] = 0x7F; this[1] = 'E'.code.toByte(); this[2] = 'L'.code.toByte(); this[3] = 'F'.code.toByte()
            this[4] = 2 // ELF64
            this[5] = 1 // LE
            this[16] = 3; this[17] = 0 // ET_DYN
            this[18] = 183.toByte(); this[19] = 0 // AArch64
        }
        val elfResult = FormatDetector.detectFromSample(elf, "tz.mbn")
        assertEquals("elf_mbn", elfResult.formatId)
        assertTrue(elfResult.displayName.contains("AArch64"))
    }

    @Test
    fun detectsArchivesAndFlagsBrotliAsExtensionOnly() {
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 20, 0, 0, 0)
        assertEquals("zip", FormatDetector.detectFromSample(zip, "rom.zip").formatId)
        assertEquals("apk", FormatDetector.detectFromSample(zip, "app.apk").formatId)

        val gzip = byteArrayOf(0x1F, 0x8B.toByte(), 8, 0, 0, 0, 0, 0, 0, 3)
        assertEquals("gzip", FormatDetector.detectFromSample(gzip, "ramdisk.cpio.gz").formatId)

        val xz = byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00, 0x00)
        assertEquals("xz", FormatDetector.detectFromSample(xz, "kernel.xz").formatId)

        val br = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x00, 0x55)
        val brResult = FormatDetector.detectFromSample(br, "system.new.dat.br")
        assertEquals("brotli_hint", brResult.formatId)
        assertEquals(DetectionConfidence.EXTENSION_ONLY, brResult.confidence)
    }

    @Test
    fun readsHexSliceAndTextPreviewSafely() {
        val sample = "XNEON FORGIX TEST!".toByteArray(Charsets.US_ASCII)
        val lines = BinaryPreviewReader.readHexSlice(ByteArrayInputStream(sample), 6, 16)
        assertEquals(1, lines.size)
        assertEquals(6L, lines[0].offset)
        assertTrue(lines[0].ascii.startsWith("FORGIX"))

        val (text, truncated) = BinaryPreviewReader.readTextPreview(ByteArrayInputStream(sample), 5)
        assertEquals("XNEON", text)
        assertTrue(truncated)

        val (full, fullTrunc) = BinaryPreviewReader.readTextPreview(ByteArrayInputStream(sample), 100)
        assertEquals("XNEON FORGIX TEST!", full)
        assertFalse(fullTrunc)
    }

    @Test
    fun computesStandardSha256() = runTest {
        // Known SHA-256 of "abc"
        val digest = Sha256Hasher.compute(ByteArrayInputStream("abc".toByteArray(Charsets.US_ASCII)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", digest)
    }

    @Test
    fun moduleRegistryContainsAllNineModules() {
        assertEquals(9, ModuleRegistry.modules.size)
        assertEquals(ModuleId.entries.toSet(), ModuleRegistry.modules.map { it.id }.toSet())
    }
}
