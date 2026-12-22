package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.AvbDescriptorInfo
import com.xneon.forgix.core.model.AvbReport
import com.xneon.forgix.core.model.BootImagePlan
import com.xneon.forgix.core.model.BootMetadataDiff
import com.xneon.forgix.core.model.KernelImageReport
import com.xneon.forgix.core.model.RamdiskCompression
import com.xneon.forgix.core.model.VendorRamdiskFragmentInfo
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Pure-Kotlin Android Kernel image format inspector, AVB 2.0 footer/vbmeta descriptor inspector,
 * and vendor_boot v4 ramdisk table + bootconfig inspector.
 */
object KernelAndAvbInspector {

    private const val LINUX_VERSION_SCAN_LIMIT = 4 * 1024 * 1024
    private const val ARM64_MAGIC = 0x644D5241L // "ARMd" at offset 0x38
    private const val ARM32_ZIMAGE_MAGIC = 0x016F2818L // at offset 0x24

    fun inspectKernel(kernelFile: File): KernelImageReport {
        if (!kernelFile.exists() || kernelFile.length() < 64L) {
            return KernelImageReport(
                detectedFormat = "Invalid / Too Small",
                compression = RamdiskCompression.UNKNOWN,
                architectureHint = "Unknown",
                kernelReleaseString = null,
                compilerBanner = null,
                textOffsetHex = null,
                declaredImageSizeBytes = null,
                appendedDtbOffset = null,
                warnings = listOf("Kernel file is missing or < 64 bytes.")
            )
        }

        val head = ByteArray(minOf(kernelFile.length(), 256L).toInt())
        kernelFile.inputStream().use { it.read(head) }

        val comp = when {
            ByteReader.matchesBytes(head, 0, 0x1F, 0x8B) -> RamdiskCompression.GZIP
            ByteReader.matchesBytes(head, 0, 0x02, 0x21, 0x4C, 0x18) -> RamdiskCompression.LZ4_LEGACY
            ByteReader.matchesBytes(head, 0, 0x04, 0x22, 0x4D, 0x18) -> RamdiskCompression.LZ4_FRAMED
            ByteReader.matchesBytes(head, 0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> RamdiskCompression.XZ
            ByteReader.matchesAscii(head, 0, "BZh") -> RamdiskCompression.BZIP2
            ByteReader.matchesBytes(head, 0, 0x28, 0xB5, 0x2F, 0xFD) -> RamdiskCompression.ZSTD
            else -> RamdiskCompression.RAW_CPIO // Uncompressed container/image
        }

        val warnings = mutableListOf<String>()
        val probe = try {
            kernelFile.inputStream().use { raw ->
                val dec = if (comp == RamdiskCompression.RAW_CPIO) raw else CpioRamdiskEngine.openDecompressedStream(raw, comp)
                readUpTo(dec, 512 * 1024)
            }
        } catch (t: Throwable) {
            warnings += "Could not decompress kernel stream (${comp.label}): ${t.message}"
            readUpTo(kernelFile.inputStream(), 65536)
        }

        var formatName = "Unrecognized Raw Kernel Blob"
        var archHint = "Unknown"
        var textOffsetHex: String? = null
        var declaredSize: Long? = null
        var appendedDtbOff: Long? = null

        if (probe.size >= 64 && ByteReader.u32Le(probe, 0x38) == ARM64_MAGIC) {
            val textOff = ByteReader.u64Le(probe, 8)
            val imgSize = ByteReader.u64Le(probe, 16)
            val flags = ByteReader.u64Le(probe, 24)
            val pageSizeBit = ((flags ushr 1) and 0x3L).toInt()
            val pageHint = when (pageSizeBit) {
                1 -> "4K"
                2 -> "16K"
                3 -> "64K"
                else -> "Unspecified"
            }
            archHint = "ARM64 (AArch64, BE=${(flags and 1L) != 0L}, page=$pageHint)"
            textOffsetHex = "0x" + textOff.toString(16)
            declaredSize = imgSize
            formatName = when (comp) {
                RamdiskCompression.RAW_CPIO -> "ARM64 Linux Image (uncompressed)"
                else -> "ARM64 Linux Image (${comp.label})"
            }
        } else if (probe.size >= 48 && ByteReader.u32Le(probe, 0x24) == ARM32_ZIMAGE_MAGIC) {
            archHint = "ARM32 (zImage)"
            val start = ByteReader.u32Le(probe, 0x28)
            val end = ByteReader.u32Le(probe, 0x2C)
            if (end > start) declaredSize = end - start
            formatName = "ARM32 zImage"
        } else if (comp != RamdiskCompression.RAW_CPIO) {
            formatName = "Compressed Kernel (${comp.label})"
        }

        // Check appended DTB in raw file tail / after declared Image size
        val rawLen = kernelFile.length()
        if (declaredSize != null && declaredSize in 64L until (rawLen - 16L) && comp == RamdiskCompression.RAW_CPIO) {
            RandomAccessFile(kernelFile, "r").use { raf ->
                val sig = ByteArray(4)
                raf.seek(declaredSize)
                raf.read(sig)
                if (ByteReader.matchesBytes(sig, 0, 0xD0, 0x0D, 0xFE, 0xED)) {
                    appendedDtbOff = declaredSize
                    formatName += " + Appended DTB"
                }
            }
        }

        // Bounded scan for "Linux version X.Y.Z..."
        val versionScan = try {
            kernelFile.inputStream().use { raw ->
                val dec = if (comp == RamdiskCompression.RAW_CPIO) raw else CpioRamdiskEngine.openDecompressedStream(raw, comp)
                readUpTo(dec, LINUX_VERSION_SCAN_LIMIT)
            }
        } catch (_: Throwable) {
            probe
        }
        val linuxBanner = extractLinuxBanner(versionScan)
        val release = linuxBanner?.substringAfter("Linux version ")?.substringBefore(' ')?.takeIf { it.isNotBlank() }

        return KernelImageReport(
            detectedFormat = formatName,
            compression = if (comp == RamdiskCompression.RAW_CPIO) RamdiskCompression.UNKNOWN else comp,
            architectureHint = archHint,
            kernelReleaseString = release,
            compilerBanner = linuxBanner,
            textOffsetHex = textOffsetHex,
            declaredImageSizeBytes = declaredSize,
            appendedDtbOffset = appendedDtbOff,
            warnings = warnings
        )
    }

    fun inspectAvb(file: File): AvbReport {
        val len = file.length()
        if (!file.exists() || len < 64L) {
            return AvbReport(
                hasAvbFooter = false,
                hasVbmetaHeader = false,
                modificationNote = "File too small for AVB footer or vbmeta header."
            )
        }

        val warnings = mutableListOf<String>()
        var hasFooter = false
        var footerVer: String? = null
        var origImgSize: Long? = null
        var vbmetaOffset = -1L
        var vbmetaSize = -1L

        RandomAccessFile(file, "r").use { raf ->
            // 1. Check trailing 64-byte AVB Footer ("AVBf")
            val ftr = ByteArray(64)
            raf.seek(len - 64L)
            raf.readFully(ftr)
            if (ByteReader.matchesAscii(ftr, 0, "AVBf")) {
                hasFooter = true
                val maj = ByteReader.u32Be(ftr, 4)
                val min = ByteReader.u32Be(ftr, 8)
                footerVer = "$maj.$min"
                origImgSize = ByteReader.u64Be(ftr, 12)
                vbmetaOffset = ByteReader.u64Be(ftr, 20)
                vbmetaSize = ByteReader.u64Be(ftr, 28)
            }

            // 2. Check for AVB0 vbmeta header (at vbmetaOffset if footer found, or offset 0)
            val candidateOffsets = buildList {
                if (hasFooter && vbmetaOffset in 0L..(len - 256L)) add(vbmetaOffset)
                add(0L)
            }.distinct()

            for (off in candidateOffsets) {
                if (off + 256L > len) continue
                val hdr = ByteArray(256)
                raf.seek(off)
                raf.readFully(hdr)
                if (ByteReader.matchesAscii(hdr, 0, "AVB0")) {
                    val reqMaj = ByteReader.u32Be(hdr, 4)
                    val reqMin = ByteReader.u32Be(hdr, 8)
                    val authSize = ByteReader.u64Be(hdr, 12)
                    val auxSize = ByteReader.u64Be(hdr, 20)
                    val algType = ByteReader.u32Be(hdr, 28).toInt()
                    val rollback = ByteReader.u64Be(hdr, 96)
                    val flags = ByteReader.u32Be(hdr, 120)
                    val releaseStr = ByteReader.asciiZ(hdr, 128, 48)

                    val algName = when (algType) {
                        0 -> "NONE (Unsigned)"
                        1 -> "SHA256_RSA2048"
                        2 -> "SHA256_RSA4096"
                        3 -> "SHA256_RSA8192"
                        4 -> "SHA512_RSA2048"
                        5 -> "SHA512_RSA4096"
                        6 -> "SHA512_RSA8192"
                        else -> "Algorithm #$algType"
                    }

                    val descriptors = mutableListOf<AvbDescriptorInfo>()
                    val descOff = off + 256L + authSize + 64L // descriptors sit after aux header fields (64B at 256+auth) -> actually libavb: 256 + authSize + descriptorsOffset
                    val auxHdrDescOff = ByteReader.u64Be(hdr, 64)
                    val auxHdrDescSz = ByteReader.u64Be(hdr, 72)
                    val realDescStart = off + 256L + authSize + auxHdrDescOff
                    if (auxHdrDescSz in 16L..(2L * 1024L * 1024L) && realDescStart + auxHdrDescSz <= len) {
                        val descBuf = ByteArray(auxHdrDescSz.toInt())
                        raf.seek(realDescStart)
                        raf.readFully(descBuf)
                        descriptors += parseAvbDescriptors(descBuf)
                    } else if (descOff > len) {
                        warnings += "AVB auxiliary descriptor block extends past file length."
                    }

                    val note = if (algType == 0) {
                        "VBMeta header present (Algorithm: NONE). Any modified components can update hashes/checksums cleanly, though device bootloader AVB enforcement still depends on lock state."
                    } else {
                        "Signed with $algName. Modifying any component or image payload INVALIDATES this signature unless re-signed with the matching private AVB key (FORGIX never claims modified images retain original signatures)."
                    }

                    return AvbReport(
                        hasAvbFooter = hasFooter,
                        hasVbmetaHeader = true,
                        footerVersion = footerVer,
                        originalImageSize = origImgSize,
                        vbmetaVersion = "$reqMaj.$reqMin",
                        algorithmName = algName,
                        rollbackIndex = rollback,
                        flags = flags,
                        releaseString = releaseStr.ifBlank { null },
                        descriptors = descriptors,
                        modificationNote = note,
                        warnings = warnings
                    )
                }
            }
        }

        if (hasFooter) {
            return AvbReport(
                hasAvbFooter = true,
                hasVbmetaHeader = false,
                footerVersion = footerVer,
                originalImageSize = origImgSize,
                modificationNote = "AVB footer (v$footerVer, vbmeta offset=${vbmetaOffset}, size=${vbmetaSize}) present. Rebuilding the image invalidates the AVB footer/digest unless re-signed.",
                warnings = warnings
            )
        }

        return AvbReport(
            hasAvbFooter = false,
            hasVbmetaHeader = false,
            modificationNote = "No trailing AVB footer or standalone AVB0 vbmeta header detected (image may rely on external vbmeta partition or unsigned boot header v0–v3)."
        )
    }

    fun parseVendorRamdiskTableV4(tableBytes: ByteArray): List<VendorRamdiskFragmentInfo> {
        // AOSP vendor_ramdisk_table_entry_v4 is 108 bytes: size(4), offset(4), type(4), name(32), board_id[16](64)
        if (tableBytes.size < 108) return emptyList()
        val entrySize = 108
        val count = minOf(64, tableBytes.size / entrySize)
        val out = mutableListOf<VendorRamdiskFragmentInfo>()
        for (i in 0 until count) {
            val base = i * entrySize
            val sz = ByteReader.u32Le(tableBytes, base)
            val off = ByteReader.u32Le(tableBytes, base + 4)
            val typeCode = ByteReader.u32Le(tableBytes, base + 8).toInt()
            val name = ByteReader.asciiZ(tableBytes, base + 12, 32).ifBlank { "fragment_$i" }
            val ids = (0 until 16).map { j -> ByteReader.u32Le(tableBytes, base + 44 + j * 4) }
                .takeWhile { it != 0L }
                .joinToString(", ") { "0x" + it.toString(16) }
            val typeLabel = when (typeCode) {
                0 -> "NONE"
                1 -> "PLATFORM"
                2 -> "RECOVERY"
                3 -> "DLKM"
                else -> "TYPE_$typeCode"
            }
            out += VendorRamdiskFragmentInfo(i, name, typeLabel, off, sz, ids.ifBlank { "0x0" })
        }
        return out
    }

    fun compareBootPlans(original: BootImagePlan, modified: BootImagePlan): List<BootMetadataDiff> {
        val diffs = mutableListOf<BootMetadataDiff>()
        fun add(label: String, a: String, b: String) {
            diffs += BootMetadataDiff(label, a, b, changed = a != b)
        }
        add("Variant", original.variant, modified.variant)
        add("Header Version", "v${original.headerVersion}", "v${modified.headerVersion}")
        add("Page Size", "${original.pageSize} B", "${modified.pageSize} B")
        add("Board Name", original.boardName.ifBlank { "(none)" }, modified.boardName.ifBlank { "(none)" })
        add("Cmdline", original.cmdline.ifBlank { "(empty)" }, modified.cmdline.ifBlank { "(empty)" })

        val origMap = original.components.associateBy { it.id }
        val modMap = modified.components.associateBy { it.id }
        for (id in (origMap.keys + modMap.keys).distinct()) {
            val a = origMap[id]?.let { "${it.sizeBytes} B @ 0x${it.offsetBytes.toString(16)}" } ?: "(absent)"
            val b = modMap[id]?.let { "${it.sizeBytes} B @ 0x${it.offsetBytes.toString(16)}" } ?: "(absent)"
            add("Component: $id", a, b)
        }
        return diffs
    }

    private fun parseAvbDescriptors(buf: ByteArray): List<AvbDescriptorInfo> {
        val list = mutableListOf<AvbDescriptorInfo>()
        var pos = 0
        var safety = 0
        while (pos + 16 <= buf.size && safety++ < 64) {
            val tag = ByteReader.u64Be(buf, pos)
            val numBytesFollowing = ByteReader.u64Be(buf, pos + 8)
            pos += 16
            if (numBytesFollowing < 0L || pos + numBytesFollowing > buf.size) break
            val end = (pos + numBytesFollowing).toInt()
            when (tag) {
                0L -> { // PROPERTY
                    if (pos + 16 <= end) {
                        val kLen = ByteReader.u64Be(buf, pos).toInt()
                        val vLen = ByteReader.u64Be(buf, pos + 8).toInt()
                        val pStart = pos + 16
                        if (kLen >= 0 && vLen >= 0 && pStart + kLen + 1 + vLen <= end) {
                            val k = buf.copyOfRange(pStart, pStart + kLen).toString(Charsets.UTF_8)
                            val v = buf.copyOfRange(pStart + kLen + 1, pStart + kLen + 1 + vLen).toString(Charsets.UTF_8)
                            list += AvbDescriptorInfo("PROPERTY", "$k = $v")
                        }
                    }
                }
                1L -> { // HASHTREE
                    if (pos + 80 <= end) {
                        val imgSz = ByteReader.u64Be(buf, pos + 4)
                        val blkSz = ByteReader.u32Be(buf, pos + 12)
                        val partLen = ByteReader.u32Be(buf, pos + 64).toInt()
                        val alg = ByteReader.asciiZ(buf, pos + 32, 32)
                        val pName = if (partLen in 1..64 && pos + 80 + partLen <= end) {
                            buf.copyOfRange(pos + 80, pos + 80 + partLen).toString(Charsets.UTF_8)
                        } else "partition"
                        list += AvbDescriptorInfo("HASHTREE", "$pName ($alg, image=${Formatters.formatBytes(imgSz)}, block=${blkSz}B)")
                    }
                }
                2L -> { // HASH
                    if (pos + 56 <= end) {
                        val imgSz = ByteReader.u64Be(buf, pos)
                        val alg = ByteReader.asciiZ(buf, pos + 8, 32)
                        val partLen = ByteReader.u32Be(buf, pos + 40).toInt()
                        val saltLen = ByteReader.u32Be(buf, pos + 44).toInt()
                        val digestLen = ByteReader.u32Be(buf, pos + 48).toInt()
                        val pOff = pos + 56
                        val pName = if (partLen in 1..64 && pOff + partLen <= end) {
                            buf.copyOfRange(pOff, pOff + partLen).toString(Charsets.UTF_8)
                        } else "partition"
                        val digOff = pOff + partLen + saltLen
                        val digHex = if (digestLen in 1..64 && digOff + digestLen <= end) {
                            ByteReader.toHex(buf, digOff, minOf(12, digestLen)).replace(" ", "").lowercase(Locale.US) + "…"
                        } else ""
                        list += AvbDescriptorInfo("HASH", "$pName ($alg, ${Formatters.formatBytes(imgSz)} ${digHex})")
                    }
                }
                4L -> { // CHAIN_PARTITION
                    if (pos + 16 <= end) {
                        val slot = ByteReader.u32Be(buf, pos)
                        val partLen = ByteReader.u32Be(buf, pos + 4).toInt()
                        val pName = if (partLen in 1..64 && pos + 16 + partLen <= end) {
                            buf.copyOfRange(pos + 16, pos + 16 + partLen).toString(Charsets.UTF_8)
                        } else "chained"
                        list += AvbDescriptorInfo("CHAIN_PARTITION", "$pName (rollback slot $slot)")
                    }
                }
                else -> list += AvbDescriptorInfo("TAG_$tag", "${numBytesFollowing} B")
            }
            pos = end
        }
        return list
    }

    private fun extractLinuxBanner(bytes: ByteArray): String? {
        val target = "Linux version ".toByteArray(Charsets.US_ASCII)
        var i = 0
        while (i <= bytes.size - target.size) {
            var match = true
            for (j in target.indices) {
                if (bytes[i + j] != target[j]) {
                    match = false
                    break
                }
            }
            if (match) {
                val end = (i until minOf(bytes.size, i + 256)).firstOrNull { k ->
                    val c = bytes[k].toInt() and 0xFF
                    c == 0 || c == '\n'.code || c == '\r'.code
                } ?: minOf(bytes.size, i + 180)
                val s = bytes.copyOfRange(i, end).toString(Charsets.UTF_8).trim()
                if (s.contains('.')) return s
            }
            i++
        }
        return null
    }

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(out, total, maxBytes - total)
            if (n <= 0) break
            total += n
        }
        return if (total == maxBytes) out else out.copyOf(total)
    }
}
