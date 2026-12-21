package com.xneon.forgix.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FirmwareParsersTest {

    @Test
    fun parsesDtbNodesAndProperties() {
        val strings = "compatible\u0000model\u0000".toByteArray(Charsets.UTF_8)
        val struct = ByteArrayOutputStream().apply {
            fun writeBeInt(v: Int) = write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array())
            fun writePadded(bytes: ByteArray) {
                write(bytes)
                val pad = (4 - (bytes.size % 4)) % 4
                repeat(pad) { write(0) }
            }
            writeBeInt(1) // FDT_BEGIN_NODE
            writePadded(byteArrayOf(0)) // root name ""
            writeBeInt(3) // FDT_PROP
            writeBeInt(11) // len of "xneon,test\0"
            writeBeInt(0)  // nameoff = compatible
            writePadded("xneon,test\u0000".toByteArray(Charsets.UTF_8))
            writeBeInt(2) // FDT_END_NODE
            writeBeInt(9) // FDT_END
        }.toByteArray()

        val headerSize = 40
        val offMemRsv = headerSize
        val offStruct = offMemRsv + 16
        val offStrings = offStruct + struct.size
        val total = offStrings + strings.size
        val dtb = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0xD00DFEED.toInt())
            putInt(total)
            putInt(offStruct)
            putInt(offStrings)
            putInt(offMemRsv)
            putInt(17)
            putInt(16)
            putInt(0)
            putInt(strings.size)
            putInt(struct.size)
            put(ByteArray(16)) // empty memrsv terminator
            put(struct)
            put(strings)
        }.array()

        val report = FirmwareParsers.parseDtb(dtb, dtb.size.toLong())
        assertTrue(report.valid)
        assertEquals(1, report.nodes.size)
        assertEquals("/", report.nodes[0].path)
        assertEquals("compatible", report.properties[0].name)
        assertTrue(report.properties[0].previewValue.contains("xneon,test"))
    }

    @Test
    fun parsesDtboAndFlagsOutOfBoundsEntry() {
        val dtbo = ByteBuffer.allocate(64).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(0xD7B7AB1E.toInt())
            putInt(64)
            putInt(32)
            putInt(32)
            putInt(1)
            putInt(32)
            putInt(2048)
            putInt(0)
            // Entry 0 pointing past EOF
            putInt(100)  // dt_size
            putInt(50)   // dt_offset (50+100 > 64)
            putInt(0x42) // id
            putInt(1)    // rev
            putInt(0); putInt(0); putInt(0); putInt(0)
        }.array()

        val report = FirmwareParsers.parseDtbo(dtbo, dtbo.size.toLong())
        assertTrue(report.valid)
        assertEquals(1, report.entries.size)
        assertFalse(report.entries[0].withinBounds)
        assertTrue(report.warnings.isNotEmpty())
    }

    @Test
    fun parsesElf64ProgramAndSectionHeadersAndSymbols() {
        val shstrtab = "\u0000.shstrtab\u0000.symtab\u0000.strtab\u0000".toByteArray()
        val strtab = "\u0000_start\u0000".toByteArray()

        val symSize = 24
        val symTable = ByteBuffer.allocate(symSize * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            position(symSize) // index 1
            putInt(1)       // st_name = "_start"
            put(0x12.toByte()) // STB_GLOBAL | STT_FUNC
            put(0)
            putShort(1)
            putLong(0x1000) // st_value
            putLong(64)     // st_size
        }.array()

        val shOff = 64 + 56
        val shstrOff = shOff + (64 * 4)
        val symOff = shstrOff + shstrtab.size
        val strOff = symOff + symTable.size
        val total = strOff + strtab.size

        val elf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0))
            position(16)
            putShort(3) // ET_DYN
            putShort(183) // AArch64
            putInt(1)
            putLong(0x1000) // e_entry
            putLong(64)     // e_phoff
            putLong(shOff.toLong())
            putInt(0)
            putShort(64)
            putShort(56); putShort(1) // ph
            putShort(64); putShort(4); putShort(1) // shnum=4, shstrndx=1
            // PH0 (PT_LOAD)
            putInt(1); putInt(5); putLong(0); putLong(0); putLong(0)
            putLong(total.toLong()); putLong(total.toLong()); putLong(4096)
            // SH0 NULL
            position(shOff + 64)
            // SH1 .shstrtab
            putInt(1); putInt(3); putLong(0); putLong(0); putLong(shstrOff.toLong()); putLong(shstrtab.size.toLong()); putInt(0); putInt(0); putLong(1); putLong(0)
            // SH2 .symtab
            putInt(11); putInt(2); putLong(0); putLong(0); putLong(symOff.toLong()); putLong(symTable.size.toLong()); putInt(3); putInt(1); putLong(8); putLong(24)
            // SH3 .strtab
            putInt(19); putInt(3); putLong(0); putLong(0); putLong(strOff.toLong()); putLong(strtab.size.toLong()); putInt(0); putInt(0); putLong(1); putLong(0)
            position(shstrOff); put(shstrtab)
            position(symOff); put(symTable)
            position(strOff); put(strtab)
        }.array()

        val report = FirmwareParsers.parseElf(elf, elf.size.toLong(), "test.elf")
        assertTrue(report.valid)
        assertEquals("ELF64", report.elfClass)
        assertEquals(1, report.programHeaders.size)
        assertEquals(".symtab", report.sectionHeaders[2].name)
        assertEquals("_start", report.symbols[0].name)
    }

    @Test
    fun parsesLegacyMbnAndRejectsGarbage() {
        val mbn = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0x19) // image_id
            putInt(3)    // version 3
            putInt(0)
            putInt(0)
            putInt(400)  // image_size
            putInt(200)  // code_size
            putInt(0)
            putInt(64)   // sig_size
            putInt(0)
            putInt(128)  // cert_size
        }.array()
        val report = FirmwareParsers.parseMbn(mbn, mbn.size.toLong(), "sbl1.mbn")
        assertTrue(report.valid)
        assertEquals("Legacy MBN v3", report.variant)

        val bad = FirmwareParsers.parseDtb(byteArrayOf(1, 2, 3, 4))
        assertFalse(bad.valid)
    }
}
