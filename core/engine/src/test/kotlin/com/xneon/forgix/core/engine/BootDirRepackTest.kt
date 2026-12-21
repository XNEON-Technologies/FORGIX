package com.xneon.forgix.core.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class BootDirRepackTest {

    private fun buildBootV3Image(kernel: ByteArray, ramdisk: ByteArray, cmdline: String = "console=ttyMSM0"): ByteArray {
        val pageSize = 4096
        val header = ByteBuffer.allocate(pageSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("ANDROID!".toByteArray(Charsets.US_ASCII))
            putInt(kernel.size)
            putInt(ramdisk.size)
            putInt(0)
            putInt(1580)
            position(40)
            putInt(3) // header_version = 3
            put(cmdline.toByteArray(Charsets.US_ASCII))
        }.array()
        val kPage = ByteArray(pageSize).also { System.arraycopy(kernel, 0, it, 0, kernel.size) }
        val rPage = ByteArray(pageSize).also { System.arraycopy(ramdisk, 0, it, 0, ramdisk.size) }
        return header + kPage + rPage
    }

    private fun buildVendorBootV4Image(ramdisk: ByteArray, dtb: ByteArray, bootconfig: ByteArray): ByteArray {
        val pageSize = 4096
        val header = ByteBuffer.allocate(pageSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("VNDRBOOT".toByteArray(Charsets.US_ASCII))
            putInt(4) // header_version = 4
            putInt(pageSize)
            putInt(0) // kernel_addr
            putInt(0) // ramdisk_addr
            putInt(0) // tags_addr? wait offset 24 is vendor_ramdisk_size
            position(24)
            putInt(ramdisk.size)
            put("androidboot.hardware=forgix".toByteArray(Charsets.US_ASCII))
            position(2080)
            put("FORGIX_BRD".toByteArray(Charsets.US_ASCII))
            position(2096)
            putInt(2128) // header_size
            putInt(dtb.size)
            position(2112)
            putInt(0) // vendor_ramdisk_table_size
            putInt(0) // num
            putInt(0) // entry size
            putInt(bootconfig.size)
        }.array()
        val rPage = ByteArray(pageSize).also { System.arraycopy(ramdisk, 0, it, 0, ramdisk.size) }
        val dPage = ByteArray(pageSize).also { System.arraycopy(dtb, 0, it, 0, dtb.size) }
        val bPage = ByteArray(pageSize).also { System.arraycopy(bootconfig, 0, it, 0, bootconfig.size) }
        return header + rPage + dPage + bPage
    }

    @Test
    fun unpackWithHeaderAndRepackFromDirectoryPreservesMetadata() = runTest {
        val origKernel = "KERNEL_ORIG_V3".toByteArray()
        val origRamdisk = "RAMDISK_ORIG_V3".toByteArray()
        val editedRamdisk = "RAMDISK_EDITED_LONGER_PAYLOAD".toByteArray()

        val workDir = Files.createTempDirectory("boot_dir_repack_").toFile()
        try {
            val bootFile = File(workDir, "boot.img").apply { writeBytes(buildBootV3Image(origKernel, origRamdisk, "androidboot.selinux=enforcing")) }
            val unpackedDir = File(workDir, "unpacked").apply { mkdirs() }
            var savedHeaderBytes: ByteArray? = null

            val unpack = BootForgeEngine.unpack(
                sourceFile = bootFile,
                displayName = "boot.img",
                onWriteHeader = { name, bytes ->
                    File(unpackedDir, name).writeBytes(bytes)
                    savedHeaderBytes = bytes
                    Sha256Hasher.compute(bytes.inputStream())
                },
                onWriteComponent = { name, stream, _ ->
                    val data = stream.readBytes()
                    File(unpackedDir, name).writeBytes(data)
                    Sha256Hasher.compute(data.inputStream())
                }
            )
            File(unpackedDir, BootForgeEngine.METADATA_FILE_NAME).writeText(unpack.metadataJson)

            assertEquals(2, unpack.extractedComponents.size)
            assertTrue(File(unpackedDir, BootForgeEngine.HEADER_FILE_NAME).exists())

            // Modify ramdisk inside unpacked folder
            val ramdiskFile = File(unpackedDir, "ramdisk.cpio").apply { writeBytes(editedRamdisk) }
            val kernelFile = File(unpackedDir, "kernel")
            val sizes = mapOf("kernel" to kernelFile.length(), "ramdisk.cpio" to ramdiskFile.length())
            val hashes = mapOf(
                "kernel" to Sha256Hasher.compute(kernelFile.inputStream()),
                "ramdisk.cpio" to Sha256Hasher.compute(ramdiskFile.inputStream())
            )

            val dirPlan = BootForgeEngine.inspectUnpackedDirectory(
                headerBytes = savedHeaderBytes,
                headerSourceLabel = BootForgeEngine.HEADER_FILE_NAME,
                metadataText = unpack.metadataJson,
                fileSizes = sizes,
                fileSha256 = hashes
            )
            assertTrue(dirPlan.valid)
            assertEquals("boot.img", dirPlan.originalFileName)
            assertTrue(dirPlan.missingRequiredComponents.isEmpty())
            assertFalse(dirPlan.components.first { it.id == "kernel" }.modified)
            assertTrue(dirPlan.components.first { it.id == "ramdisk" }.modified)

            val repacked = File(workDir, "boot_repacked.img")
            repacked.outputStream().use { out ->
                BootForgeEngine.repackFromDirectory(
                    headerBytes = savedHeaderBytes!!,
                    componentFiles = mapOf("kernel" to kernelFile, "ramdisk" to ramdiskFile),
                    outputStream = out,
                    outputName = "boot_repacked.img",
                    displayName = dirPlan.originalFileName
                )
            }

            val rePlan = BootForgeEngine.analyzeFile(repacked, "boot_repacked.img")
            assertTrue(rePlan.valid)
            assertEquals("androidboot.selinux=enforcing", rePlan.cmdline)
            assertEquals(origKernel.size.toLong(), rePlan.components.first { it.id == "kernel" }.sizeBytes)
            assertEquals(editedRamdisk.size.toLong(), rePlan.components.first { it.id == "ramdisk" }.sizeBytes)

            val outRamdisk = mutableMapOf<String, ByteArray>()
            BootForgeEngine.unpack(repacked, onWriteComponent = { n, s, _ -> outRamdisk[n] = s.readBytes(); "" })
            assertArrayEquals(origKernel, outRamdisk["kernel"])
            assertArrayEquals(editedRamdisk, outRamdisk["ramdisk.cpio"])
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun inspectUnpackedDirectoryRejectsMissingHeaderAndMissingComponent() = runTest {
        val noHdr = BootForgeEngine.inspectUnpackedDirectory(
            headerBytes = null,
            headerSourceLabel = "",
            metadataText = null,
            fileSizes = mapOf("kernel" to 10L)
        )
        assertFalse(noHdr.valid)
        assertTrue(noHdr.warnings.any { it.contains(BootForgeEngine.HEADER_FILE_NAME) })

        val full = buildBootV3Image("K".toByteArray(), "R".toByteArray())
        val hdrOnly = full.copyOf(4096)
        val missingComp = BootForgeEngine.inspectUnpackedDirectory(
            headerBytes = hdrOnly,
            headerSourceLabel = BootForgeEngine.HEADER_FILE_NAME,
            metadataText = null,
            fileSizes = mapOf("kernel" to 1L) // ramdisk.cpio missing
        )
        assertFalse(missingComp.valid)
        assertEquals(listOf("ramdisk.cpio"), missingComp.missingRequiredComponents)
    }

    @Test
    fun vendorBootV4DirectoryRepackRoundTrips() = runTest {
        val workDir = Files.createTempDirectory("vboot_dir_").toFile()
        try {
            val ramdisk = "VRD_DATA".toByteArray()
            val dtb = "DTB_DATA_BYTES".toByteArray()
            val bootcfg = "androidboot.mode=normal\n".toByteArray()
            val newBootcfg = "androidboot.mode=eng\n".toByteArray()

            val src = File(workDir, "vendor_boot.img").apply {
                writeBytes(buildVendorBootV4Image(ramdisk, dtb, bootcfg))
            }
            var hdr: ByteArray? = null
            val comps = mutableMapOf<String, File>()
            val unpack = BootForgeEngine.unpack(
                sourceFile = src,
                displayName = "vendor_boot.img",
                onWriteHeader = { _, b -> hdr = b; "" },
                onWriteComponent = { name, stream, _ ->
                    val f = File(workDir, name).apply { writeBytes(stream.readBytes()) }
                    comps[name] = f
                    ""
                }
            )
            comps["bootconfig.txt"]!!.writeBytes(newBootcfg)

            val dirPlan = BootForgeEngine.inspectUnpackedDirectory(
                headerBytes = hdr,
                headerSourceLabel = BootForgeEngine.HEADER_FILE_NAME,
                metadataText = unpack.metadataJson,
                fileSizes = comps.mapValues { it.value.length() }
            )
            assertTrue(dirPlan.valid)
            assertEquals("vendor_boot (v4)", dirPlan.variant)
            assertTrue(dirPlan.components.first { it.id == "bootconfig" }.modified)

            val outImg = File(workDir, "vendor_boot_repacked.img")
            outImg.outputStream().use { out ->
                BootForgeEngine.repackFromDirectory(
                    headerBytes = hdr!!,
                    componentFiles = mapOf(
                        "vendor_ramdisk" to comps["vendor_ramdisk.cpio"]!!,
                        "dtb" to comps["dtb.img"]!!,
                        "bootconfig" to comps["bootconfig.txt"]!!
                    ),
                    outputStream = out,
                    outputName = "vendor_boot_repacked.img",
                    displayName = "vendor_boot.img"
                )
            }
            val rePlan = BootForgeEngine.analyzeFile(outImg, "vendor_boot_repacked.img")
            assertTrue(rePlan.valid)
            assertEquals("FORGIX_BRD", rePlan.boardName)
            assertEquals(newBootcfg.size.toLong(), rePlan.components.first { it.id == "bootconfig" }.sizeBytes)
        } finally {
            workDir.deleteRecursively()
        }
    }
}
