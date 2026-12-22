package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.DtbNodeInfo
import com.xneon.forgix.core.model.DtbPropertyInfo
import com.xneon.forgix.core.model.DtbReport
import com.xneon.forgix.core.model.DtboEntryInfo
import com.xneon.forgix.core.model.DtboReport
import com.xneon.forgix.core.model.ElfProgramHeader
import com.xneon.forgix.core.model.ElfReport
import com.xneon.forgix.core.model.ElfSectionHeader
import com.xneon.forgix.core.model.ElfSymbolInfo
import com.xneon.forgix.core.model.HeaderField
import com.xneon.forgix.core.model.MbnReport
import java.io.InputStream
import java.util.Locale

/**
 * Bounds-validated parsers for DTB, DTBO, ELF, and MBN firmware images.
 * Uses strict caps on read sizes, node counts, and header counts to prevent OOM on malformed inputs.
 */
object FirmwareParsers {

    const val MAX_FIRMWARE_PARSE_BYTES = 16 * 1024 * 1024 // 16 MiB safety cap for structural inspection
    private const val MAX_DTB_NODES = 512
    private const val MAX_DTB_PROPS = 1024
    private const val MAX_DTBO_ENTRIES = 256
    private const val MAX_ELF_HEADERS = 256
    private const val MAX_ELF_SYMBOLS = 512

    private const val FDT_BEGIN_NODE = 0x00000001L
    private const val FDT_END_NODE = 0x00000002L
    private const val FDT_PROP = 0x00000003L
    private const val FDT_NOP = 0x00000004L
    private const val FDT_END = 0x00000009L

    fun readBoundedSample(stream: InputStream, maxBytes: Int = MAX_FIRMWARE_PARSE_BYTES): Pair<ByteArray, Boolean> {
        val chunks = mutableListOf<ByteArray>()
        var total = 0
        val scratch = ByteArray(64 * 1024)
        var truncated = false
        while (total < maxBytes) {
            val want = minOf(scratch.size, maxBytes - total)
            val read = stream.read(scratch, 0, want)
            if (read <= 0) break
            chunks += scratch.copyOf(read)
            total += read
        }
        if (total == maxBytes && stream.read() != -1) {
            truncated = true
        }
        val out = ByteArray(total)
        var pos = 0
        for (c in chunks) {
            System.arraycopy(c, 0, out, pos, c.size)
            pos += c.size
        }
        return out to truncated
    }

    fun parseDtb(data: ByteArray, actualFileSize: Long = data.size.toLong()): DtbReport {
        val warnings = mutableListOf<String>()
        if (data.size < 40 || !ByteReader.matchesBytes(data, 0, 0xD0, 0x0D, 0xFE, 0xED)) {
            return DtbReport(
                valid = false, totalSize = 0L, declaredFileSize = actualFileSize,
                offDtStruct = 0L, offDtStrings = 0L, offMemRsvmap = 0L, version = 0L,
                lastCompVersion = 0L, bootCpuidPhys = 0L, sizeDtStrings = 0L, sizeDtStruct = 0L,
                memReserveEntries = 0, nodes = emptyList(), properties = emptyList(),
                truncated = false, warnings = listOf("Invalid or truncated DTB header (expected 0xD00DFEED magic and >= 40 bytes).")
            )
        }

        val totalSize = ByteReader.u32Be(data, 4)
        val offStruct = ByteReader.u32Be(data, 8)
        val offStrings = ByteReader.u32Be(data, 12)
        val offMemRsv = ByteReader.u32Be(data, 16)
        val version = ByteReader.u32Be(data, 20)
        val lastComp = ByteReader.u32Be(data, 24)
        val bootCpuid = ByteReader.u32Be(data, 28)
        val sizeStrings = ByteReader.u32Be(data, 32)
        val sizeStruct = ByteReader.u32Be(data, 36)

        if (totalSize > actualFileSize) warnings += "Declared totalsize ($totalSize) exceeds file size ($actualFileSize)."
        if (offStruct + sizeStruct > data.size.toLong()) warnings += "Structure block extends beyond read buffer."
        if (offStrings + sizeStrings > data.size.toLong()) warnings += "Strings block extends beyond read buffer."

        // Count memory reservation entries (16 bytes each, terminated by addr=0 && size=0)
        var memReserveCount = 0
        if (offMemRsv in 40L..(data.size - 16).toLong()) {
            var rPos = offMemRsv.toInt()
            while (rPos + 16 <= data.size && memReserveCount < 256) {
                val addr = ByteReader.u64Be(data, rPos)
                val sz = ByteReader.u64Be(data, rPos + 8)
                if (addr == 0L && sz == 0L) break
                memReserveCount++
                rPos += 16
            }
        }

        val nodes = mutableListOf<DtbNodeInfo>()
        val properties = mutableListOf<DtbPropertyInfo>()
        var truncated = false
        val pathStack = ArrayDeque<String>()
        val nodePropCounts = ArrayDeque<Int>()

        val structEnd = minOf(data.size.toLong(), offStruct + sizeStruct).toInt()
        val stringsStart = offStrings.toInt()
        val stringsEnd = minOf(data.size.toLong(), offStrings + sizeStrings).toInt()

        if (offStruct in 0L..data.size.toLong() && structEnd > offStruct.toInt()) {
            var pos = offStruct.toInt()
            while (pos + 4 <= structEnd) {
                val token = ByteReader.u32Be(data, pos)
                pos += 4
                when (token) {
                    FDT_BEGIN_NODE -> {
                        val nameEnd = data.indexOfZero(pos, structEnd)
                        if (nameEnd < 0) {
                            warnings += "Unterminated FDT node name."
                            truncated = true
                            break
                        }
                        val nodeName = data.copyOfRange(pos, nameEnd).toString(Charsets.UTF_8)
                        pos = align4(nameEnd + 1)
                        val fullPath = if (pathStack.isEmpty()) {
                            "/"
                        } else {
                            val parent = pathStack.last()
                            if (parent == "/") "/$nodeName" else "$parent/$nodeName"
                        }
                        pathStack.addLast(fullPath)
                        nodePropCounts.addLast(0)
                    }
                    FDT_END_NODE -> {
                        if (pathStack.isEmpty()) {
                            warnings += "Unexpected FDT_END_NODE without matching begin."
                            break
                        }
                        val path = pathStack.removeLast()
                        val propCount = nodePropCounts.removeLast()
                        if (nodes.size < MAX_DTB_NODES) {
                            nodes += DtbNodeInfo(path, propCount)
                        } else {
                            truncated = true
                        }
                    }
                    FDT_PROP -> {
                        if (pos + 8 > structEnd) {
                            warnings += "Truncated FDT_PROP header."
                            truncated = true
                            break
                        }
                        val len = ByteReader.u32Be(data, pos).toInt()
                        val nameOff = ByteReader.u32Be(data, pos + 4).toInt()
                        pos += 8
                        if (len < 0 || pos.toLong() + len.toLong() > structEnd.toLong()) {
                            warnings += "FDT_PROP payload extends past structure block."
                            truncated = true
                            break
                        }
                        val propName = if (stringsStart in 0..stringsEnd && nameOff >= 0 && stringsStart + nameOff < stringsEnd) {
                            val z = data.indexOfZero(stringsStart + nameOff, stringsEnd)
                            if (z >= 0) data.copyOfRange(stringsStart + nameOff, z).toString(Charsets.UTF_8) else "<unterminated>"
                        } else {
                            "<off:$nameOff>"
                        }
                        if (nodePropCounts.isNotEmpty()) {
                            val c = nodePropCounts.removeLast()
                            nodePropCounts.addLast(c + 1)
                        }
                        if (properties.size < MAX_DTB_PROPS) {
                            val valueSlice = data.copyOfRange(pos, pos + minOf(len, 64))
                            properties += DtbPropertyInfo(
                                nodePath = pathStack.lastOrNull() ?: "/",
                                name = propName,
                                lengthBytes = len,
                                previewValue = formatPropertyPreview(valueSlice, len)
                            )
                        } else {
                            truncated = true
                        }
                        pos = align4(pos + len)
                    }
                    FDT_NOP -> Unit
                    FDT_END -> break
                    else -> {
                        warnings += "Unknown FDT token 0x${token.toString(16)} at offset 0x${(pos - 4).toString(16)}."
                        truncated = true
                        break
                    }
                }
            }
        }

        return DtbReport(
            valid = true,
            totalSize = totalSize,
            declaredFileSize = actualFileSize,
            offDtStruct = offStruct,
            offDtStrings = offStrings,
            offMemRsvmap = offMemRsv,
            version = version,
            lastCompVersion = lastComp,
            bootCpuidPhys = bootCpuid,
            sizeDtStrings = sizeStrings,
            sizeDtStruct = sizeStruct,
            memReserveEntries = memReserveCount,
            nodes = nodes.sortedBy { it.path },
            properties = properties,
            truncated = truncated,
            warnings = warnings
        )
    }

    fun parseDtbo(data: ByteArray, actualFileSize: Long = data.size.toLong()): DtboReport {
        val warnings = mutableListOf<String>()
        if (data.size < 32 || !ByteReader.matchesBytes(data, 0, 0xD7, 0xB7, 0xAB, 0x1E)) {
            return DtboReport(
                valid = false, tableVersion = 0L, totalSize = 0L, headerSize = 0L,
                dtEntrySize = 0L, dtEntryCount = 0L, dtEntriesOffset = 0L, pageSize = 0L,
                entries = emptyList(), warnings = listOf("Invalid or truncated DTBO table header (expected 0xD7B7AB1E).")
            )
        }

        val totalSize = ByteReader.u32Be(data, 4)
        val headerSize = ByteReader.u32Be(data, 8)
        val entrySize = ByteReader.u32Be(data, 12)
        val entryCount = ByteReader.u32Be(data, 16)
        val entriesOffset = ByteReader.u32Be(data, 20)
        val pageSize = ByteReader.u32Be(data, 24)
        val version = ByteReader.u32Be(data, 28)

        if (totalSize > actualFileSize) warnings += "Declared total_size ($totalSize) exceeds file size ($actualFileSize)."
        if (entrySize < 32L) warnings += "Unexpected dt_entry_size ($entrySize < 32)."

        val entries = mutableListOf<DtboEntryInfo>()
        val safeCount = minOf(entryCount, MAX_DTBO_ENTRIES.toLong()).toInt()
        if (entryCount > MAX_DTBO_ENTRIES) {
            warnings += "Entry count ($entryCount) capped to $MAX_DTBO_ENTRIES for inspection."
        }

        for (i in 0 until safeCount) {
            val base = entriesOffset + (i.toLong() * entrySize)
            if (base < 0L || base + 32L > data.size.toLong()) {
                warnings += "Entry #$i header extends beyond read buffer."
                break
            }
            val off = base.toInt()
            val dtSize = ByteReader.u32Be(data, off)
            val dtOffset = ByteReader.u32Be(data, off + 4)
            val id = ByteReader.u32Be(data, off + 8)
            val rev = ByteReader.u32Be(data, off + 12)
            val customs = listOf(
                ByteReader.u32Be(data, off + 16),
                ByteReader.u32Be(data, off + 20),
                ByteReader.u32Be(data, off + 24),
                ByteReader.u32Be(data, off + 28)
            )
            val withinBounds = dtOffset >= 0L && dtSize >= 0L && dtOffset + dtSize <= actualFileSize
            val hasFdt = if (dtOffset in 0L..(data.size - 4).toLong()) {
                ByteReader.matchesBytes(data, dtOffset.toInt(), 0xD0, 0x0D, 0xFE, 0xED)
            } else {
                false
            }
            if (!withinBounds) warnings += "DTBO entry #$i exceeds file bounds."
            entries += DtboEntryInfo(
                index = i,
                dtSize = dtSize,
                dtOffset = dtOffset,
                id = id,
                rev = rev,
                customFields = customs,
                hasValidFdtMagic = hasFdt,
                withinBounds = withinBounds
            )
        }

        return DtboReport(
            valid = true,
            tableVersion = version,
            totalSize = totalSize,
            headerSize = headerSize,
            dtEntrySize = entrySize,
            dtEntryCount = entryCount,
            dtEntriesOffset = entriesOffset,
            pageSize = pageSize,
            entries = entries,
            warnings = warnings
        )
    }

    fun parseElf(data: ByteArray, actualFileSize: Long = data.size.toLong(), fileName: String = ""): ElfReport {
        val warnings = mutableListOf<String>()
        if (data.size < 52 || !ByteReader.matchesBytes(data, 0, 0x7F, 0x45, 0x4C, 0x46)) {
            return ElfReport(
                valid = false, elfClass = "Unknown", endianness = "Unknown", abi = "Unknown",
                objectType = "Unknown", machine = "Unknown", entryPoint = 0L,
                programHeaderOffset = 0L, sectionHeaderOffset = 0L, programHeaderCount = 0,
                sectionHeaderCount = 0, programHeaders = emptyList(), sectionHeaders = emptyList(),
                symbols = emptyList(), symbolsTruncated = false, isMbnWrappedElf = false,
                warnings = listOf("Invalid or truncated ELF header (expected 0x7F ELF magic).")
            )
        }

        val eiClass = ByteReader.u8(data, 4)
        val is64 = eiClass == 2
        if (eiClass != 1 && eiClass != 2) {
            return ElfReport(
                valid = false, elfClass = "Class $eiClass", endianness = "Unknown", abi = "Unknown",
                objectType = "Unknown", machine = "Unknown", entryPoint = 0L,
                programHeaderOffset = 0L, sectionHeaderOffset = 0L, programHeaderCount = 0,
                sectionHeaderCount = 0, programHeaders = emptyList(), sectionHeaders = emptyList(),
                symbols = emptyList(), symbolsTruncated = false, isMbnWrappedElf = false,
                warnings = listOf("Unsupported ELF class: $eiClass")
            )
        }
        if (is64 && data.size < 64) {
            return ElfReport(
                valid = false, elfClass = "ELF64", endianness = "Unknown", abi = "Unknown",
                objectType = "Unknown", machine = "Unknown", entryPoint = 0L,
                programHeaderOffset = 0L, sectionHeaderOffset = 0L, programHeaderCount = 0,
                sectionHeaderCount = 0, programHeaders = emptyList(), sectionHeaders = emptyList(),
                symbols = emptyList(), symbolsTruncated = false, isMbnWrappedElf = false,
                warnings = listOf("Truncated ELF64 header (< 64 bytes).")
            )
        }

        val eiData = ByteReader.u8(data, 5)
        val le = eiData != 2
        fun u16(off: Int): Int = if (le) ByteReader.u16Le(data, off) else ByteReader.u16Be(data, off)
        fun u32(off: Int): Long = if (le) ByteReader.u32Le(data, off) else ByteReader.u32Be(data, off)
        fun u64(off: Int): Long = if (le) ByteReader.u64Le(data, off) else ByteReader.u64Be(data, off)

        val eType = u16(16)
        val eMachine = u16(18)
        val entryPoint = if (is64) u64(24) else u32(24)
        val phOff = if (is64) u64(32) else u32(28)
        val shOff = if (is64) u64(40) else u32(32)
        val phEntSize = if (is64) u16(54) else u16(42)
        val phNum = if (is64) u16(56) else u16(44)
        val shEntSize = if (is64) u16(58) else u16(46)
        val shNum = if (is64) u16(60) else u16(48)
        val shStrNdx = if (is64) u16(62) else u16(50)

        // Program headers
        val pHeaders = mutableListOf<ElfProgramHeader>()
        val safePhNum = minOf(phNum, MAX_ELF_HEADERS)
        if (phNum > MAX_ELF_HEADERS) warnings += "Program header count ($phNum) capped to $MAX_ELF_HEADERS."
        val minPhSize = if (is64) 56 else 32
        if (phOff > 0L && phEntSize >= minPhSize) {
            for (i in 0 until safePhNum) {
                val base = phOff + (i.toLong() * phEntSize)
                if (base < 0L || base + minPhSize > data.size.toLong()) {
                    warnings += "Program header #$i extends beyond read buffer."
                    break
                }
                val o = base.toInt()
                val pType = u32(o)
                val pFlags = if (is64) u32(o + 4) else u32(o + 24)
                val pOffset = if (is64) u64(o + 8) else u32(o + 4)
                val pVaddr = if (is64) u64(o + 16) else u32(o + 8)
                val pFileSz = if (is64) u64(o + 32) else u32(o + 16)
                val pMemSz = if (is64) u64(o + 40) else u32(o + 20)
                val pAlign = if (is64) u64(o + 48) else u32(o + 28)
                val boundsOk = pOffset >= 0L && pFileSz >= 0L && pOffset + pFileSz <= actualFileSize
                pHeaders += ElfProgramHeader(
                    index = i,
                    type = elfProgramType(pType),
                    flags = elfSegmentFlags(pFlags),
                    offset = pOffset,
                    virtualAddress = pVaddr,
                    fileSize = pFileSz,
                    memorySize = pMemSz,
                    align = pAlign,
                    withinBounds = boundsOk
                )
            }
        }

        // Section headers (raw pass first to read .shstrtab)
        data class RawSection(val nameIdx: Long, val type: Long, val flags: Long, val addr: Long, val offset: Long, val size: Long, val link: Int, val entsize: Long)
        val rawSections = mutableListOf<RawSection>()
        val safeShNum = minOf(shNum, MAX_ELF_HEADERS)
        if (shNum > MAX_ELF_HEADERS) warnings += "Section header count ($shNum) capped to $MAX_ELF_HEADERS."
        val minShSize = if (is64) 64 else 40
        if (shOff > 0L && shEntSize >= minShSize) {
            for (i in 0 until safeShNum) {
                val base = shOff + (i.toLong() * shEntSize)
                if (base < 0L || base + minShSize > data.size.toLong()) {
                    warnings += "Section header #$i extends beyond read buffer."
                    break
                }
                val o = base.toInt()
                rawSections += if (is64) {
                    RawSection(u32(o), u32(o + 4), u64(o + 8), u64(o + 16), u64(o + 24), u64(o + 32), u32(o + 40).toInt(), u64(o + 56))
                } else {
                    RawSection(u32(o), u32(o + 4), u32(o + 8), u32(o + 12), u32(o + 16), u32(o + 20), u32(o + 24).toInt(), u32(o + 36))
                }
            }
        }

        val shStrSection = rawSections.getOrNull(shStrNdx)
        val sHeaders = rawSections.mapIndexed { idx, s ->
            val name = readStrTab(data, shStrSection?.offset, shStrSection?.size, s.nameIdx)
            ElfSectionHeader(
                index = idx,
                name = name,
                type = elfSectionType(s.type),
                flags = elfSectionFlags(s.flags),
                address = s.addr,
                offset = s.offset,
                size = s.size,
                withinBounds = s.type == 8L || (s.offset >= 0L && s.size >= 0L && s.offset + s.size <= actualFileSize)
            )
        }

        // Symbols from SHT_SYMTAB (2) and SHT_DYNSYM (11)
        val symbols = mutableListOf<ElfSymbolInfo>()
        var symbolsTruncated = false
        for ((idx, sec) in rawSections.withIndex()) {
            if (sec.type != 2L && sec.type != 11L) continue
            val strSec = rawSections.getOrNull(sec.link) ?: continue
            val entSize = sec.entsize
            val minSym = if (is64) 24L else 16L
            if (entSize < minSym || sec.offset < 0L || sec.offset >= data.size.toLong()) continue
            val tableName = sHeaders.getOrNull(idx)?.name ?: if (sec.type == 2L) ".symtab" else ".dynsym"
            val totalSyms = (sec.size / entSize).toInt()
            for (sIdx in 0 until totalSyms) {
                val base = sec.offset + (sIdx.toLong() * entSize)
                if (base + minSym > data.size.toLong()) {
                    symbolsTruncated = true
                    break
                }
                val o = base.toInt()
                val stName = u32(o)
                val stInfo = if (is64) ByteReader.u8(data, o + 4) else ByteReader.u8(data, o + 12)
                val stValue = if (is64) u64(o + 8) else u32(o + 4)
                val stSize = if (is64) u64(o + 16) else u32(o + 8)
                val symName = readStrTab(data, strSec.offset, strSec.size, stName)
                if (symName.isNotEmpty()) {
                    if (symbols.size < MAX_ELF_SYMBOLS) {
                        symbols += ElfSymbolInfo(
                            name = symName,
                            table = tableName,
                            type = elfSymbolType(stInfo and 0x0F),
                            binding = elfSymbolBind((stInfo shr 4) and 0x0F),
                            value = stValue,
                            size = stSize
                        )
                    } else {
                        symbolsTruncated = true
                        break
                    }
                }
            }
            if (symbolsTruncated) break
        }

        val isMbn = fileName.lowercase(Locale.US).endsWith(".mbn")
        return ElfReport(
            valid = true,
            elfClass = if (is64) "ELF64" else "ELF32",
            endianness = if (le) "Little-endian" else "Big-endian",
            abi = elfOsAbi(ByteReader.u8(data, 7)),
            objectType = elfObjectType(eType),
            machine = elfMachine(eMachine),
            entryPoint = entryPoint,
            programHeaderOffset = phOff,
            sectionHeaderOffset = shOff,
            programHeaderCount = phNum,
            sectionHeaderCount = shNum,
            programHeaders = pHeaders,
            sectionHeaders = sHeaders,
            symbols = symbols,
            symbolsTruncated = symbolsTruncated,
            isMbnWrappedElf = isMbn,
            warnings = warnings
        )
    }

    /**
     * Parses Qualcomm MBN firmware images — supports both ELF-wrapped MBN (v6/v7) and
     * standalone legacy MBN headers (40-byte v3 / 48-byte v5 / 80-byte variants) with strict bounds checks.
     */
    fun parseMbn(data: ByteArray, actualFileSize: Long = data.size.toLong(), fileName: String = ""): MbnReport {
        val warnings = mutableListOf<String>()
        if (data.size >= 52 && ByteReader.matchesBytes(data, 0, 0x7F, 0x45, 0x4C, 0x46)) {
            val elf = parseElf(data, actualFileSize, fileName)
            val fields = listOf(
                HeaderField("Format", "ELF-wrapped Qualcomm MBN"),
                HeaderField("ELF Class / Arch", "${elf.elfClass} / ${elf.machine}"),
                HeaderField("Program Headers", elf.programHeaderCount.toString()),
                HeaderField("Section Headers", elf.sectionHeaderCount.toString()),
                HeaderField("Entry Point", "0x${elf.entryPoint.toString(16).uppercase(Locale.US)}")
            )
            // Detect Qualcomm hash segment (PT_NULL + flags typically 0x02200000 or 0x07000000)
            val hashSeg = elf.programHeaders.firstOrNull {
                it.type.contains("PT_NULL") && it.offset > 0L && it.fileSize >= 40L && it.offset + 40L <= data.size.toLong()
            }
            var version: Long? = null
            var imageId: Long? = null
            var imageSize: Long? = null
            var codeSize: Long? = null
            var sigSize: Long? = null
            var certSize: Long? = null
            val extraFields = fields.toMutableList()
            if (hashSeg != null) {
                val ho = hashSeg.offset.toInt()
                imageId = ByteReader.u32Le(data, ho)
                version = ByteReader.u32Le(data, ho + 4)
                imageSize = ByteReader.u32Le(data, ho + 16)
                codeSize = ByteReader.u32Le(data, ho + 20)
                sigSize = ByteReader.u32Le(data, ho + 28)
                certSize = ByteReader.u32Le(data, ho + 36)
                extraFields += HeaderField("Hash Segment Offset", "0x${hashSeg.offset.toString(16).uppercase(Locale.US)}")
                extraFields += HeaderField("MBN Header Version", "v$version")
                extraFields += HeaderField("Declared Code Size", Formatters.formatBytes(codeSize))
                extraFields += HeaderField("Signature / Cert Size", "$sigSize B / $certSize B")
                if (imageSize > actualFileSize) {
                    warnings += "Hash segment declared image_size ($imageSize) exceeds actual file size ($actualFileSize)."
                }
            } else {
                warnings += "ELF container verified; no standalone MBN hash segment found inside sampled bytes."
            }
            return MbnReport(
                valid = true,
                variant = if (version != null) "ELF-wrapped MBN v$version" else "ELF-wrapped MBN",
                headerVersion = version,
                imageId = imageId,
                imageSize = imageSize,
                codeSize = codeSize,
                signatureSize = sigSize,
                certChainSize = certSize,
                fields = extraFields,
                embeddedElfReport = elf,
                warnings = elf.warnings + warnings
            )
        }

        // Legacy standalone MBN header (40 bytes: image_id, header_vsn_num, image_src, image_dest_ptr, image_size, code_size, sig_ptr, sig_size, cert_ptr, cert_size)
        if (data.size >= 40) {
            val imageId = ByteReader.u32Le(data, 0)
            val version = ByteReader.u32Le(data, 4)
            val imageSize = ByteReader.u32Le(data, 16)
            val codeSize = ByteReader.u32Le(data, 20)
            val sigSize = ByteReader.u32Le(data, 28)
            val certSize = ByteReader.u32Le(data, 36)
            val plausible = version in 3L..7L &&
                imageSize in 40L..actualFileSize &&
                codeSize <= imageSize &&
                codeSize + sigSize + certSize <= imageSize + 4096L
            if (plausible) {
                return MbnReport(
                    valid = true,
                    variant = "Legacy MBN v$version",
                    headerVersion = version,
                    imageId = imageId,
                    imageSize = imageSize,
                    codeSize = codeSize,
                    signatureSize = sigSize,
                    certChainSize = certSize,
                    fields = listOf(
                        HeaderField("Variant", "Legacy MBN v$version"),
                        HeaderField("Image ID", "0x${imageId.toString(16).uppercase(Locale.US)}"),
                        HeaderField("Declared Image Size", Formatters.formatBytes(imageSize)),
                        HeaderField("Code Size", Formatters.formatBytes(codeSize)),
                        HeaderField("Signature Size", Formatters.formatBytes(sigSize)),
                        HeaderField("Cert Chain Size", Formatters.formatBytes(certSize))
                    ),
                    embeddedElfReport = null,
                    warnings = listOf("Legacy MBN detection is heuristic (no fixed magic bytes in MBN v3–v5 headers).")
                )
            }
        }

        return MbnReport(
            valid = false, variant = "Unrecognized", headerVersion = null, imageId = null,
            imageSize = null, codeSize = null, signatureSize = null, certChainSize = null,
            fields = emptyList(), embeddedElfReport = null,
            warnings = listOf("File does not match ELF-wrapped or plausible legacy MBN v3–v7 header boundaries.")
        )
    }

    private fun readStrTab(data: ByteArray, tableOff: Long?, tableSize: Long?, idx: Long): String {
        if (tableOff == null || tableSize == null || idx < 0L || idx >= tableSize) return ""
        val start = tableOff + idx
        val end = minOf(data.size.toLong(), tableOff + tableSize).toInt()
        if (start < 0L || start >= end.toLong()) return ""
        val z = data.indexOfZero(start.toInt(), end)
        return if (z >= 0) data.copyOfRange(start.toInt(), z).toString(Charsets.UTF_8) else ""
    }

    private fun ByteArray.indexOfZero(from: Int, endExclusive: Int): Int {
        for (i in from until endExclusive) {
            if (this[i] == 0.toByte()) return i
        }
        return -1
    }

    private fun align4(value: Int): Int = (value + 3) and 3.inv()

    fun formatPropertyPreviewPublic(bytes: ByteArray): String = formatPropertyPreview(bytes, bytes.size)

    private fun formatPropertyPreview(bytes: ByteArray, fullLen: Int): String {
        if (fullLen == 0) return "<flag>"
        if (bytes.isEmpty()) return ""
        val printable = bytes.all { it == 0.toByte() || (it.toInt() and 0xFF) in 32..126 }
        if (printable && bytes.last() == 0.toByte()) {
            val parts = bytes.toString(Charsets.UTF_8).split('\u0000').filter { it.isNotEmpty() }
            if (parts.isNotEmpty()) return parts.joinToString(", ") { "\"$it\"" }
        }
        if (fullLen == 4 && bytes.size >= 4) {
            val v = ByteReader.u32Be(bytes, 0)
            return String.format(Locale.US, "0x%08X (%d)", v, v)
        }
        val hex = ByteReader.toHex(bytes, 0, minOf(bytes.size, 16))
        return if (fullLen > 16) "$hex …" else hex
    }

    private fun elfOsAbi(v: Int): String = when (v) {
        0 -> "System V"
        3 -> "Linux"
        9 -> "FreeBSD"
        else -> "OS/ABI $v"
    }

    private fun elfObjectType(t: Int): String = when (t) {
        1 -> "ET_REL (Relocatable)"
        2 -> "ET_EXEC (Executable)"
        3 -> "ET_DYN (Shared Object)"
        4 -> "ET_CORE (Core)"
        else -> "0x${t.toString(16)}"
    }

    private fun elfMachine(m: Int): String = when (m) {
        3 -> "x86"
        40 -> "ARM (32-bit)"
        62 -> "x86_64"
        183 -> "AArch64 (ARM64)"
        243 -> "RISC-V"
        else -> "Machine $m"
    }

    private fun elfProgramType(t: Long): String = when (t) {
        0L -> "PT_NULL"
        1L -> "PT_LOAD"
        2L -> "PT_DYNAMIC"
        3L -> "PT_INTERP"
        4L -> "PT_NOTE"
        6L -> "PT_PHDR"
        7L -> "PT_TLS"
        0x6474E550L -> "PT_GNU_EH_FRAME"
        0x6474E551L -> "PT_GNU_STACK"
        0x6474E552L -> "PT_GNU_RELRO"
        else -> "0x${t.toString(16).uppercase(Locale.US)}"
    }

    private fun elfSegmentFlags(f: Long): String = buildString {
        if ((f and 4L) != 0L) append('R') else append('-')
        if ((f and 2L) != 0L) append('W') else append('-')
        if ((f and 1L) != 0L) append('X') else append('-')
    }

    private fun elfSectionType(t: Long): String = when (t) {
        0L -> "NULL"
        1L -> "PROGBITS"
        2L -> "SYMTAB"
        3L -> "STRTAB"
        4L -> "RELA"
        6L -> "DYNAMIC"
        7L -> "NOTE"
        8L -> "NOBITS"
        9L -> "REL"
        11L -> "DYNSYM"
        else -> "0x${t.toString(16).uppercase(Locale.US)}"
    }

    private fun elfSectionFlags(f: Long): String = buildString {
        if ((f and 0x2L) != 0L) append('A')
        if ((f and 0x1L) != 0L) append('W')
        if ((f and 0x4L) != 0L) append('X')
        if (isEmpty()) append('-')
    }

    private fun elfSymbolType(t: Int): String = when (t) {
        0 -> "NOTYPE"
        1 -> "OBJECT"
        2 -> "FUNC"
        3 -> "SECTION"
        4 -> "FILE"
        else -> "T$t"
    }

    private fun elfSymbolBind(b: Int): String = when (b) {
        0 -> "LOCAL"
        1 -> "GLOBAL"
        2 -> "WEAK"
        else -> "B$b"
    }
}
