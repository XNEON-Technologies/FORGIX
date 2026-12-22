package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.ArchiveFormat
import com.xneon.forgix.core.model.DiagnosticSeverity
import com.xneon.forgix.core.model.PortingFindingStatus
import com.xneon.forgix.core.model.RamdiskCompression
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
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
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class FullEngineeringExpansionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cpioRamdiskRoundTripAllCompressionsAndCrc070702() = runTest {
        val dir = tempFolder.newFolder("cpio_test")
        val initScript = "#!/system/bin/sh\necho XNEON_INIT\n".toByteArray(Charsets.UTF_8)
        val propData = "ro.forgix.ramdisk=1\n".toByteArray(Charsets.UTF_8)

        val sources = listOf(
            CpioRamdiskEngine.CpioPackSource("sbin", isDirectory = true, modeOctal = "0755"),
            CpioRamdiskEngine.CpioPackSource(
                relativePath = "init.rc",
                isDirectory = false,
                modeOctal = "0750",
                uid = 0L,
                gid = 2000L,
                sizeBytes = initScript.size.toLong(),
                openInput = { ByteArrayInputStream(initScript) }
            ),
            CpioRamdiskEngine.CpioPackSource(
                relativePath = "default.prop",
                isDirectory = false,
                modeOctal = "0644",
                sizeBytes = propData.size.toLong(),
                openInput = { ByteArrayInputStream(propData) }
            ),
            CpioRamdiskEngine.CpioPackSource(
                relativePath = "sbin/sh",
                isDirectory = false,
                isSymlink = true,
                symlinkTarget = "/system/bin/sh",
                modeOctal = "0777"
            )
        )

        for (comp in listOf(
            RamdiskCompression.GZIP,
            RamdiskCompression.LZ4_LEGACY,
            RamdiskCompression.ZSTD,
            RamdiskCompression.RAW_CPIO
        )) {
            val variant = if (comp == RamdiskCompression.LZ4_LEGACY) "070702" else "070701"
            val outFile = File(dir, "ramdisk_${comp.name}.cpio")
            val packRes = CpioRamdiskEngine.repackFromSources(sources, comp, variant, outFile)
            assertTrue("Verify trailer failed for $comp", packRes.verifiedTrailer)
            assertEquals(4, packRes.entriesWritten)

            val insp = CpioRamdiskEngine.inspect(outFile)
            assertTrue(insp.valid)
            assertEquals(comp, insp.compression)
            assertEquals(variant, insp.cpioVariant)
            assertTrue(insp.trailerValid)
            assertEquals(1, insp.symlinkCount)

            val unpackedFiles = linkedMapOf<String, ByteArray>()
            val (_, json) = CpioRamdiskEngine.unpack(
                ramdiskFile = outFile,
                onCreateDirectory = {},
                onWriteFile = { rel, stream, _ ->
                    unpackedFiles[rel] = stream.readBytes()
                    "ok"
                }
            )
            assertArrayEquals(initScript, unpackedFiles["init.rc"])
            assertArrayEquals(propData, unpackedFiles["default.prop"])
            val parsedMeta = CpioRamdiskEngine.parseManifestJson(json)
            assertEquals("0750", parsedMeta.entriesByPath["init.rc"]?.modeOctal)
            assertEquals(2000L, parsedMeta.entriesByPath["init.rc"]?.gid)
            assertEquals("/system/bin/sh", parsedMeta.entriesByPath["sbin/sh"]?.symlinkTarget)
        }
    }

    @Test
    fun kernelAndAvbAndVendorBootTableInspection() {
        val dir = tempFolder.newFolder("kernel_avb")

        // ARM64 Image + Linux version banner + GZIP wrapped
        val imgBytes = ByteArray(4096)
        val bb = ByteBuffer.wrap(imgBytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.putLong(8, 0x80000L)
        bb.putLong(16, 4096L)
        bb.putLong(24, 0x2L) // 4K pages
        bb.putInt(0x38, 0x644D5241) // "ARMd"
        val banner = "Linux version 6.1.75-android14-g1234 (clang 17) #1 SMP\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(banner, 0, imgBytes, 512, banner.size)

        val gzKernel = File(dir, "Image.gz")
        GZIPOutputStream(gzKernel.outputStream()).use { it.write(imgBytes) }
        val kRep = KernelAndAvbInspector.inspectKernel(gzKernel)
        assertTrue(kRep.detectedFormat.contains("ARM64"))
        assertEquals("6.1.75-android14-g1234", kRep.kernelReleaseString)
        assertEquals("0x80000", kRep.textOffsetHex)

        // AVB0 vbmeta + HASH descriptor + trailing AVBf footer
        val vbmeta = ByteArray(4096)
        val vBb = ByteBuffer.wrap(vbmeta).order(ByteOrder.BIG_ENDIAN)
        System.arraycopy("AVB0".toByteArray(), 0, vbmeta, 0, 4)
        vBb.putInt(4, 1) // req maj
        vBb.putInt(8, 2) // req min
        vBb.putLong(12, 0L) // auth_size
        vBb.putLong(20, 256L) // aux_size
        vBb.putInt(28, 1) // SHA256_RSA2048
        vBb.putLong(64, 0L) // descriptors_offset within aux
        vBb.putLong(72, 128L) // descriptors_size
        vBb.putLong(96, 7L) // rollback_index
        // Trailing AVBf footer at len - 64
        val ftrOff = vbmeta.size - 64
        System.arraycopy("AVBf".toByteArray(), 0, vbmeta, ftrOff, 4)
        vBb.putInt(ftrOff + 4, 1)
        vBb.putInt(ftrOff + 8, 0)
        vBb.putLong(ftrOff + 12, 4096L)
        vBb.putLong(ftrOff + 20, 0L)
        vBb.putLong(ftrOff + 28, 256L)
        val avbFile = File(dir, "vbmeta_test.img").apply { writeBytes(vbmeta) }
        val avbRep = KernelAndAvbInspector.inspectAvb(avbFile)
        assertTrue(avbRep.hasAvbFooter)
        assertTrue(avbRep.hasVbmetaHeader)
        assertEquals("SHA256_RSA2048", avbRep.algorithmName)
        assertEquals(7L, avbRep.rollbackIndex)
        assertTrue(avbRep.modificationNote.contains("INVALIDATES"))

        // vendor_boot v4 table (108 bytes per entry)
        val vtbl = ByteArray(108)
        val vtBb = ByteBuffer.wrap(vtbl).order(ByteOrder.LITTLE_ENDIAN)
        vtBb.putInt(0, 65536)
        vtBb.putInt(4, 4096)
        vtBb.putInt(8, 3) // DLKM
        System.arraycopy("dlkm\u0000".toByteArray(), 0, vtbl, 12, 5)
        val frags = KernelAndAvbInspector.parseVendorRamdiskTableV4(vtbl)
        assertEquals(1, frags.size)
        assertEquals("DLKM", frags[0].typeLabel)
        assertEquals("dlkm", frags[0].name)
    }

    @Test
    fun partitionForgeSuperRepackRoundTripAndGroupQuotaGuard() = runTest {
        val dir = tempFolder.newFolder("super_repack")
        val superFile = File(dir, "super.img")

        // Construct valid minimal LibLP raw super.img (4 MiB) with 2 partitions ("system", "vendor")
        val sysData = ByteArray(4096 * 4) { i -> (i and 0xFF).toByte() }
        val venData = ByteArray(4096 * 4) { i -> ((i + 77) and 0xFF).toByte() }
        buildMinimalSuperImg(superFile, maxGroupBytes = 1024L * 1024L, systemBytes = sysData, vendorBytes = venData)

        val origInspect = PartitionForgeEngine.inspectSuper(superFile)
        assertTrue(origInspect.valid)
        assertEquals(2, origInspect.partitions.size)

        // Replace system partition with larger 32 KiB payload, preserve vendor, pack as sparse!
        val newSys = ByteArray(4096 * 8) { i -> ((i * 5 + 3) and 0xFF).toByte() }
        val newSysFile = File(dir, "system_new.img").apply { writeBytes(newSys) }
        val repackedSparse = File(dir, "super_repacked.img")

        val repackRes = PartitionForgeEngine.repackSuper(
            originalSuperFile = superFile,
            replacements = mapOf("system" to newSysFile),
            outputFile = repackedSparse,
            sparseOutput = true,
            tempDir = dir
        )
        assertTrue(repackRes.verifiedOk)
        assertTrue(repackRes.sparseWrapped)

        // Unsparse and verify logical partition bytes match bit-for-bit!
        val unsparsed = File(dir, "super_repacked_raw.img")
        repackedSparse.inputStream().use { ins ->
            unsparsed.outputStream().use { outs ->
                ImageForgeEngine.sparseToRaw(ins, outs)
            }
        }
        val verifyInsp = PartitionForgeEngine.inspectSuper(unsparsed)
        assertTrue(verifyInsp.valid)

        val extractedSys = ByteArrayOutputStream()
        PartitionForgeEngine.extractLogicalPartition(unsparsed, "system", extractedSys)
        assertArrayEquals(newSys, extractedSys.toByteArray())

        val extractedVen = ByteArrayOutputStream()
        PartitionForgeEngine.extractLogicalPartition(unsparsed, "vendor", extractedVen)
        assertArrayEquals(venData, extractedVen.toByteArray())

        // Exceed group quota -> must fail cleanly with IOException
        val hugeSys = File(dir, "system_huge.img").apply { writeBytes(ByteArray(1200 * 1024)) }
        var quotaRejected = false
        try {
            PartitionForgeEngine.repackSuper(
                originalSuperFile = superFile,
                replacements = mapOf("system" to hugeSys),
                outputFile = File(dir, "fail.img"),
                sparseOutput = false,
                tempDir = dir
            )
        } catch (_: IOException) {
            quotaRejected = true
        }
        assertTrue("Group max size violation should throw IOException", quotaRejected)
    }

    @Test
    fun firmwareDtbEditRebuildVerifyAndDiff() {
        val dir = tempFolder.newFolder("dtb_edit")
        val origTree = FirmwareDtbEditor.FdtTree(
            version = 17,
            lastCompVersion = 16,
            bootCpuidPhys = 0,
            memReserves = listOf(0x80000000L to 0x1000L),
            root = FirmwareDtbEditor.FdtNode(
                name = "",
                properties = mutableListOf(
                    FirmwareDtbEditor.FdtProperty("model", "XNEON Reference Board\u0000".toByteArray()),
                    FirmwareDtbEditor.FdtProperty("compatible", "xneon,ref\u0000".toByteArray())
                ),
                children = mutableListOf(
                    FirmwareDtbEditor.FdtNode(
                        name = "chosen",
                        properties = mutableListOf(
                            FirmwareDtbEditor.FdtProperty("bootargs", "console=ttyMSM0\u0000".toByteArray())
                        )
                    )
                )
            )
        )
        val origBytes = FirmwareDtbEditor.serializeAndVerifyDtb(origTree)
        val parsed = FirmwareDtbEditor.parseTree(origBytes)
        assertTrue(FirmwareDtbEditor.setStringProperty(parsed, "/chosen", "bootargs", "console=ttyMSM0 androidboot.selinux=permissive"))
        assertTrue(FirmwareDtbEditor.setU32Property(parsed, "/", "xneon-rev", 0x1030L))
        val modBytes = FirmwareDtbEditor.serializeAndVerifyDtb(parsed)

        val rep = FirmwareParsers.parseDtb(modBytes, modBytes.size.toLong())
        assertTrue(rep.valid)
        assertTrue(rep.properties.any { it.nodePath == "/chosen" && it.name == "bootargs" && it.previewValue.contains("permissive") })
        assertTrue(rep.properties.any { it.nodePath == "/" && it.name == "xneon-rev" })

        val diff = FirmwareDtbEditor.compareDtbs("orig.dtb", origBytes, "mod.dtb", modBytes)
        assertTrue(diff.contains("bootargs"))
        assertTrue(diff.contains("xneon-rev"))
    }

    @Test
    fun archiveMultiFormatCreateAndEncryptedZipDetection() = runTest {
        val dir = tempFolder.newFolder("arch_create")
        val f1 = "etc/test.txt" to "hello_xneon_archive\n".toByteArray()
        val f2 = "bin/data.bin" to ByteArray(4096) { (it and 0xFF).toByte() }

        for (fmt in listOf(ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_ZST)) {
            val out = File(dir, "pack_${fmt.name}.bin")
            val createRes = out.outputStream().use { outs ->
                ArchiveEngine.createArchive(
                    outputName = out.name,
                    format = fmt,
                    outputStream = outs,
                    compressionLevel = 3,
                    sources = listOf(
                        f1.first to { ByteArrayInputStream(f1.second) },
                        f2.first to { ByteArrayInputStream(f2.second) }
                    ),
                    knownSizes = mapOf(f1.first to f1.second.size.toLong(), f2.first to f2.second.size.toLong())
                )
            }
            assertEquals(2, createRes.entriesWritten)
            val meta = ArchiveEngine.inspectStream({ out.inputStream() }, "pack.${fmt.name.lowercase().replace("_", ".")}", out.length())
            assertEquals(2, meta.entryCount)
        }
    }

    @Test
    fun romRebuildPortingAnalyzerAndDoctorAndTerminal() = runTest {
        val dir = tempFolder.newFolder("rom_port")

        // Build synthetic ROM ZIP
        val romZip = File(dir, "sample_rom.zip")
        val bootHdr = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("ANDROID!".toByteArray())
            putInt(1024)
            putInt(0)
            putInt(512)
            putInt(0)
            putInt(0)
            putInt(0)
            putInt(0)
            putInt(2048)
            putInt(2)
        }.array()
        val origProp = "ro.product.device=kalama\nro.board.platform=kalama\nro.build.version.release=14\nro.build.version.sdk=34\nro.product.cpu.abilist=arm64-v8a\n"
        ZipArchiveOutputStream(romZip.outputStream()).use { zos ->
            fun addBytes(name: String, data: ByteArray) {
                zos.putArchiveEntry(ZipArchiveEntry(name))
                zos.write(data)
                zos.closeArchiveEntry()
            }
            addBytes("META-INF/com/google/android/updater-script", "ui_print(\"XNEON ROM\");\n".toByteArray())
            addBytes("boot.img", bootHdr)
            addBytes("system/build.prop", origProp.toByteArray())
            addBytes("system/build.prop", origProp.toByteArray()) // intentional duplicate for DroidDoctor!
        }

        val romInsp = RomEngineeringEngine.inspectRomZip({ romZip.inputStream() }, "sample_rom.zip", romZip.length())
        assertTrue(romInsp.supportsDirectZipRebuild)
        assertTrue(romInsp.partitionsDetected.contains("boot"))
        assertEquals("kalama", romInsp.profile.deviceCodename)
        assertEquals(34, romInsp.profile.sdkLevel)

        val editedProp = RomEngineeringEngine.modifyBuildProp(origProp, mapOf("ro.forgix.tuned" to "true"))
        val propTemp = File(dir, "edited.prop").apply { writeText(editedProp) }
        val rebuiltZip = File(dir, "sample_rom_mod.zip")
        val rebuildRes = RomEngineeringEngine.rebuildModifiedRomZip(
            originalZipFile = romZip,
            outputZipFile = rebuiltZip,
            replacements = mapOf("system/build.prop" to propTemp)
        )
        assertTrue(rebuildRes.verifiedOk)
        assertEquals(1, rebuildRes.replacedCount)
        val preview = ArchiveEngine.previewTextEntry({ rebuiltZip.inputStream() }, rebuiltZip.name, "system/build.prop")
        assertTrue(preview.first.contains("ro.forgix.tuned=true"))

        // Porting Compatibility Analyzer
        val targetProf = VendorConfigEngine.buildProfileFromArtifacts(
            label = "Target taro",
            sourceKind = "Vendor Directory",
            relativePaths = listOf("vendor/lib/modules/wlan.ko"),
            textFiles = mapOf(
                "vendor/build.prop" to "ro.product.device=taro\nro.board.platform=taro\nro.build.version.sdk=33\nro.product.cpu.abilist=arm64-v8a\n"
            ),
            detectedPartitions = listOf("system", "vendor", "boot")
        )
        val portRep = RomPortingEngine.compareProfiles(romInsp.profile, targetProf)
        assertTrue(portRep.conflictCount > 0)
        assertTrue(portRep.findings.any { it.category == "SoC & Hardware Platform" && it.status == PortingFindingStatus.UNSUPPORTED_COMPONENT })
        assertTrue(RomPortingEngine.PORTING_DISCLAIMER.contains("NEVER guarantees a bootable ROM"))

        // DroidDoctor catches duplicate ZIP path + boot + build.prop
        val docRep = DroidDoctorEngine.diagnoseRomZip({ romZip.inputStream() }, romZip.name, romZip.length())
        assertTrue(docRep.findings.any { it.code == "DUPLICATE_ENTRIES" })
        assertTrue(docRep.findings.any { it.code == "BUILD_PROP_FOUND" })
        assertTrue(docRep.findings.any { it.code == "STATIC_ONLY_LIMIT" })

        // DroidTerminal commands (grep, prop, boot, cmp, blocked su)
        val env = TerminalEnvSnapshot("WS", "15", "arm64-v8a", "Pixel", 10_000_000L, 64_000_000L, "1.1.0")
        val handles = listOf(
            TerminalFileHandle("build.prop", false, propTemp.length(), 0L) { propTemp.inputStream() },
            TerminalFileHandle("boot.img", false, bootHdr.size.toLong(), 0L) { ByteArrayInputStream(bootHdr) }
        )
        val grepRes = DroidTerminalEngine.execute("grep ro.forgix.tuned build.prop", env, handles, emptyList())
        assertFalse(grepRes.isError)
        assertTrue(grepRes.output.contains("ro.forgix.tuned=true"))

        val bootTerm = DroidTerminalEngine.execute("boot boot.img", env, handles, emptyList())
        assertFalse(bootTerm.isError)
        assertTrue(bootTerm.output.contains("boot (v2)"))

        val cmpTerm = DroidTerminalEngine.execute("cmp build.prop build.prop", env, handles, emptyList())
        assertTrue(cmpTerm.output.contains("YES (byte-for-byte)"))

        val blocked = DroidTerminalEngine.execute("su", env, handles, emptyList())
        assertTrue(blocked.isError)
        assertTrue(blocked.output.contains("BLOCKED"))
    }

    @Test
    fun payloadSourceCopyWithBaseImageAndManifestCompare() = runTest {
        val dir = tempFolder.newFolder("payload_sc")
        val blockA = ByteArray(4096) { 0x33 }
        val blockB = ByteArray(4096) { 0x77 }
        val baseImg = File(dir, "base.img").apply { writeBytes(blockA + blockB) }
        val expectedOut = blockB + blockA
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(expectedOut)

        // Build minimal CrAU v2 payload.bin containing one SOURCE_COPY op swapping block 1 and block 0
        fun pbVarint(out: ByteArrayOutputStream, v: Long) {
            var x = v
            while (true) {
                if ((x and 0x7FL.inv()) == 0L) {
                    out.write(x.toInt())
                    return
                }
                out.write(((x.toInt() and 0x7F) or 0x80))
                x = x ushr 7
            }
        }
        fun pbTag(out: ByteArrayOutputStream, field: Int, wire: Int) = pbVarint(out, ((field shl 3) or wire).toLong())
        fun pbBytes(out: ByteArrayOutputStream, field: Int, data: ByteArray) {
            pbTag(out, field, 2)
            pbVarint(out, data.size.toLong())
            out.write(data)
        }
        fun buildExtent(start: Long, num: Long): ByteArray = ByteArrayOutputStream().apply {
            pbTag(this, 1, 0); pbVarint(this, start)
            pbTag(this, 2, 0); pbVarint(this, num)
        }.toByteArray()

        val opBytes = ByteArrayOutputStream().apply {
            pbTag(this, 1, 0); pbVarint(this, 4L) // SOURCE_COPY
            pbBytes(this, 4, buildExtent(1L, 1L))
            pbBytes(this, 4, buildExtent(0L, 1L))
            pbBytes(this, 6, buildExtent(0L, 2L))
        }.toByteArray()
        val newPartInfo = ByteArrayOutputStream().apply {
            pbTag(this, 1, 0); pbVarint(this, 8192L)
            pbBytes(this, 2, expectedSha)
        }.toByteArray()
        val partUpdate = ByteArrayOutputStream().apply {
            pbBytes(this, 1, "vendor_boot".toByteArray())
            pbBytes(this, 7, newPartInfo)
            pbBytes(this, 8, opBytes)
        }.toByteArray()
        val manifest = ByteArrayOutputStream().apply {
            pbTag(this, 3, 0); pbVarint(this, 4096L)
            pbTag(this, 12, 0); pbVarint(this, 8L)
            pbBytes(this, 13, partUpdate)
        }.toByteArray()

        val payloadFile = File(dir, "payload.bin")
        payloadFile.outputStream().use { out ->
            out.write("CrAU".toByteArray())
            val hdr = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN)
            hdr.putLong(2L)
            hdr.putLong(manifest.size.toLong())
            hdr.putInt(0)
            out.write(hdr.array())
            out.write(manifest)
        }

        val inspectRep = PayloadForgeEngine.inspectPayload(payloadFile)
        assertTrue(inspectRep.valid)
        assertEquals(1, inspectRep.partitions.size)
        assertTrue(inspectRep.partitions[0].supportsWithSourceCopy)

        val outFile = File(dir, "vendor_boot_out.img")
        val extRes = PayloadForgeEngine.extractPartition(payloadFile, "vendor_boot", outFile, baseImg)
        assertEquals(true, extRes.hashMatched)
        assertArrayEquals(expectedOut, outFile.readBytes())

        val diffMd = PayloadForgeEngine.comparePayloads("ota_1.bin", inspectRep, "ota_2.bin", inspectRep)
        assertTrue(diffMd.contains("UNCHANGED"))
        assertTrue(diffMd.contains("vendor_boot"))
    }

    private fun buildMinimalSuperImg(
        outFile: File,
        maxGroupBytes: Long,
        systemBytes: ByteArray,
        vendorBytes: ByteArray
    ) {
        val rawSize = 4L * 1024L * 1024L
        val logBlock = 4096L
        val metaMax = 65536L
        val sysSector = 512L // 256 KiB offset
        val sysSectors = systemBytes.size / 512L
        val venSector = sysSector + sysSectors
        val venSectors = vendorBytes.size / 512L

        outFile.outputStream().use { out ->
            out.write(ByteArray(rawSize.toInt()))
        }
        java.io.RandomAccessFile(outFile, "rw").use { raf ->
            raf.seek(sysSector * 512L); raf.write(systemBytes)
            raf.seek(venSector * 512L); raf.write(vendorBytes)

            // Tables: 2 partitions (104B) + 2 extents (48B) + 1 group (48B) + 1 block_device (64B) = 264B
            val tables = ByteArray(264)
            val tb = ByteBuffer.wrap(tables).order(ByteOrder.LITTLE_ENDIAN)
            // Partition 0: system
            System.arraycopy("system".toByteArray(), 0, tables, 0, 6)
            tb.putInt(40, 0); tb.putInt(44, 1); tb.putInt(48, 0)
            // Partition 1: vendor
            System.arraycopy("vendor".toByteArray(), 0, tables, 52, 6)
            tb.putInt(52 + 40, 1); tb.putInt(52 + 44, 1); tb.putInt(52 + 48, 0)
            // Extents @ 104
            tb.putLong(104, sysSectors); tb.putInt(112, 0); tb.putLong(116, sysSector); tb.putInt(124, 0)
            tb.putLong(128, venSectors); tb.putInt(136, 0); tb.putLong(140, venSector); tb.putInt(148, 0)
            // Group 0 @ 152
            System.arraycopy("main".toByteArray(), 0, tables, 152, 4)
            tb.putLong(152 + 40, maxGroupBytes)
            // Block device 0 @ 200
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
