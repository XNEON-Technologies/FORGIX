package com.xneon.forgix.core.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class RomEnginesTest {

    @Test
    fun bootForgeUnpacksAndRepacksBootV3WithReplacement() = runTest {
        val pageSize = 4096
        val origKernel = "ORIG_KERNEL_PAYLOAD".toByteArray()
        val origRamdisk = "ORIG_RAMDISK_PAYLOAD".toByteArray()
        val newRamdisk = "PATCHED_RAMDISK_DATA_LONGER".toByteArray()

        val bootFile = File.createTempFile("boot_v3_", ".img").apply { deleteOnExit() }
        val repackedFile = File.createTempFile("boot_repack_", ".img").apply { deleteOnExit() }
        val repRamdiskFile = File.createTempFile("ramdisk_new_", ".cpio").apply { writeBytes(newRamdisk); deleteOnExit() }

        try {
            val header = ByteBuffer.allocate(pageSize).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("ANDROID!".toByteArray(Charsets.US_ASCII))
                putInt(origKernel.size)
                putInt(origRamdisk.size)
                putInt(0)
                putInt(1580)
                position(40)
                putInt(3) // header_version = 3
                put("console=ttyMSM0".toByteArray(Charsets.US_ASCII))
            }.array()
            val kernelPage = ByteArray(pageSize).also { System.arraycopy(origKernel, 0, it, 0, origKernel.size) }
            val ramdiskPage = ByteArray(pageSize).also { System.arraycopy(origRamdisk, 0, it, 0, origRamdisk.size) }
            bootFile.writeBytes(header + kernelPage + ramdiskPage)

            val plan = BootForgeEngine.analyzeFile(bootFile, "boot.img")
            assertTrue(plan.valid)
            assertEquals(3, plan.headerVersion)
            assertEquals(2, plan.components.size)

            val extracted = mutableMapOf<String, ByteArray>()
            val unpack = BootForgeEngine.unpack(
                sourceFile = bootFile,
                onWriteComponent = { name, stream, _ ->
                    val data = stream.readBytes()
                    extracted[name] = data
                    "sha"
                }
            )
            assertEquals(2, unpack.extractedComponents.size)
            assertArrayEquals(origKernel, extracted["kernel"])
            assertArrayEquals(origRamdisk, extracted["ramdisk.cpio"])

            val repack = repackedFile.outputStream().use { out ->
                BootForgeEngine.repack(
                    originalFile = bootFile,
                    outputStream = out,
                    outputName = "boot_repacked.img",
                    replacements = mapOf("ramdisk" to repRamdiskFile)
                )
            }
            assertEquals(pageSize * 3L, repack.outputSizeBytes)

            val rePlan = BootForgeEngine.analyzeFile(repackedFile, "boot_repacked.img")
            assertTrue(rePlan.valid)
            assertEquals(newRamdisk.size.toLong(), rePlan.components.first { it.id == "ramdisk" }.sizeBytes)
            assertEquals("console=ttyMSM0", rePlan.cmdline)
        } finally {
            bootFile.delete(); repackedFile.delete(); repRamdiskFile.delete()
        }
    }

    @Test
    fun imageForgeRoundTripsRawToSparseToRaw() = runTest {
        val block = 4096
        val zeroBlock = ByteArray(block)
        val fillBlock = ByteArray(block) { idx -> byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte())[idx and 3] }
        val rawBlock = ByteArray(block) { idx -> (idx % 251).toByte() }
        val original = zeroBlock + fillBlock + rawBlock + zeroBlock

        val rawFile = File.createTempFile("raw_", ".img").apply { writeBytes(original); deleteOnExit() }
        val tempDir = File(System.getProperty("java.io.tmpdir"), "forgix_sparse_test").apply { mkdirs() }
        try {
            val sparseOut = ByteArrayOutputStream()
            val toSparse = ImageForgeEngine.rawToSparse(rawFile, sparseOut, tempDir)
            assertEquals(4L, toSparse.blocksProcessed)
            assertTrue(toSparse.outputSizeBytes < original.size.toLong())

            val sparseBytes = sparseOut.toByteArray()
            val report = ImageForgeEngine.inspectSparse(ByteArrayInputStream(sparseBytes), sparseBytes.size.toLong())
            assertTrue(report.valid)
            assertEquals(4L, report.totalBlocks)
            assertEquals(original.size.toLong(), report.estimatedRawSizeBytes)

            val backOut = ByteArrayOutputStream()
            val toRaw = ImageForgeEngine.sparseToRaw(ByteArrayInputStream(sparseBytes), backOut)
            assertEquals(original.size.toLong(), toRaw.outputSizeBytes)
            assertArrayEquals(original, backOut.toByteArray())
        } finally {
            rawFile.delete(); tempDir.deleteRecursively()
        }
    }

    @Test
    fun payloadForgeDecodesManifestAndExtractsPartitionWithHashCheck() = runTest {
        val blockBytes = ByteArray(4096) { idx -> (idx * 7 and 0xFF).toByte() }
        val expectedHash = MessageDigest.getInstance("SHA-256").digest(blockBytes)

        fun varint(v: Long): ByteArray {
            val out = ByteArrayOutputStream()
            var n = v
            while (true) {
                if ((n and 0x7FL.inv()) == 0L) {
                    out.write(n.toInt()); return out.toByteArray()
                }
                out.write(((n and 0x7F) or 0x80).toInt())
                n = n ushr 7
            }
        }
        fun fieldVarint(fieldNum: Int, v: Long) = varint(((fieldNum shl 3) or 0).toLong()) + varint(v)
        fun fieldBytes(fieldNum: Int, data: ByteArray) = varint(((fieldNum shl 3) or 2).toLong()) + varint(data.size.toLong()) + data

        val extent = fieldVarint(1, 0L) + fieldVarint(2, 1L)
        val opReplace = fieldVarint(1, 0L) + fieldVarint(2, 0L) + fieldVarint(3, blockBytes.size.toLong()) + fieldBytes(6, extent)
        val partInfo = fieldVarint(1, blockBytes.size.toLong()) + fieldBytes(2, expectedHash)
        val partUpdate = fieldBytes(1, "boot".toByteArray()) + fieldBytes(7, partInfo) + fieldBytes(8, opReplace)
        val manifest = fieldVarint(3, 4096L) + fieldBytes(13, partUpdate)

        val payloadFile = File.createTempFile("payload_", ".bin").apply { deleteOnExit() }
        val outPart = File.createTempFile("out_boot_", ".img").apply { deleteOnExit() }
        try {
            val hdr = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN).apply {
                put("CrAU".toByteArray(Charsets.US_ASCII))
                putLong(2L)
                putLong(manifest.size.toLong())
                putInt(0)
            }.array()
            payloadFile.writeBytes(hdr + manifest + blockBytes)

            val report = PayloadForgeEngine.inspectPayload(payloadFile)
            assertTrue(report.valid)
            assertEquals(1, report.partitions.size)
            assertEquals("boot", report.partitions[0].name)
            assertTrue(report.partitions[0].fullySupportedForExtract)

            val res = PayloadForgeEngine.extractPartition(payloadFile, "boot", outPart)
            assertEquals(true, res.hashMatched)
            assertArrayEquals(blockBytes, outPart.readBytes())
        } finally {
            payloadFile.delete(); outPart.delete()
        }
    }

    @Test
    fun datBrReconstructsImageFromTransferList() = runTest {
        val transfer = """
            4
            3
            0
            0
            new 2,0,2
            zero 2,2,3
        """.trimIndent()
        val dat = ByteArray(4096 * 2) { idx -> (idx % 127).toByte() }
        val outImg = File.createTempFile("recon_", ".img").apply { deleteOnExit() }
        try {
            val res = DatBrEngine.reconstructImage(
                transferListText = transfer,
                newDatStream = ByteArrayInputStream(dat),
                isBrotliCompressed = false,
                outputImgFile = outImg
            )
            assertEquals(4096L * 3L, res.outputSizeBytes)
            assertEquals(2L, res.blocksWritten)
            assertEquals(1L, res.zeroedBlocks)
            val resultBytes = outImg.readBytes()
            assertArrayEquals(dat, resultBytes.copyOfRange(0, 4096 * 2))
            assertTrue(resultBytes.copyOfRange(4096 * 2, 4096 * 3).all { it == 0.toByte() })
        } finally {
            outImg.delete()
        }
    }

    @Test
    fun partitionForgeParsesSuperAndExtractsLogicalPartition() = runTest {
        val superFile = File.createTempFile("super_", ".img").apply { deleteOnExit() }
        val sector = 512
        val partSectorStart = 64L // byte offset 32768
        val partData = ByteArray(sector * 4) { idx -> (0x33 + idx).toByte() }

        try {
            val totalSize = 64 * 1024
            val bytes = ByteArray(totalSize)

            // Geometry at 4096
            ByteBuffer.wrap(bytes, 4096, 52).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0x616C4467)
                putInt(52)
                position(4096 + 40)
                putInt(65536) // max metadata
                putInt(2)     // slots
                putInt(4096)  // logical block size
            }

            // Tables: 1 partition (52B) + 1 extent (24B) + 1 group (48B) = 124B
            val tablesSize = 52 + 24 + 48
            val hdrOff = 12288
            val hdrSize = 128
            ByteBuffer.wrap(bytes, hdrOff, hdrSize).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0x414C5030)
                putShort(10); putShort(2) // v10.2
                putInt(hdrSize)
                position(hdrOff + 44)
                putInt(tablesSize)
                position(hdrOff + 80)
                putInt(0); putInt(1); putInt(52)   // partitions
                putInt(52); putInt(1); putInt(24)  // extents
                putInt(76); putInt(1); putInt(48)  // groups
                putInt(124); putInt(0); putInt(64) // block_devices
            }

            val tblOff = hdrOff + hdrSize
            ByteBuffer.wrap(bytes, tblOff, tablesSize).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("system_a".toByteArray(Charsets.US_ASCII))
                position(tblOff + 36)
                putInt(1) // attrs
                putInt(0) // first extent
                putInt(1) // num extents
                putInt(0) // group index
                // Extent
                position(tblOff + 52)
                putLong(4L) // 4 sectors
                putInt(0)   // LP_TARGET_TYPE_LINEAR
                putLong(partSectorStart)
                putInt(0)
                // Group
                position(tblOff + 76)
                put("qti_dynamic_partitions".toByteArray(Charsets.US_ASCII))
                position(tblOff + 76 + 36)
                putInt(0)
                putLong(0L)
            }

            System.arraycopy(partData, 0, bytes, (partSectorStart * sector).toInt(), partData.size)
            superFile.writeBytes(bytes)

            val rep = PartitionForgeEngine.inspectSuper(superFile)
            assertTrue(rep.valid)
            assertEquals(1, rep.partitions.size)
            assertEquals("system_a", rep.partitions[0].name)
            assertEquals(partData.size.toLong(), rep.partitions[0].sizeBytes)

            val out = ByteArrayOutputStream()
            val ex = PartitionForgeEngine.extractLogicalPartition(superFile, "system_a", out)
            assertEquals(partData.size.toLong(), ex.outputSizeBytes)
            assertArrayEquals(partData, out.toByteArray())
        } finally {
            superFile.delete()
        }
    }
}
