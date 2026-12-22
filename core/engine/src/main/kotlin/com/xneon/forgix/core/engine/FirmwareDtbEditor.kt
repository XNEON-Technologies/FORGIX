package com.xneon.forgix.core.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Pure-Kotlin FDT (Device Tree Blob) tree parser, safe property editor, canonical v17 binary
 * serializer, self-verifier, DTB comparator, and DTBO entry extractor.
 */
object FirmwareDtbEditor {

    private const val FDT_MAGIC = 0xD00DFEEDL
    private const val FDT_BEGIN_NODE = 1L
    private const val FDT_END_NODE = 2L
    private const val FDT_PROP = 3L
    private const val FDT_NOP = 4L
    private const val FDT_END = 9L

    data class FdtProperty(
        val name: String,
        val value: ByteArray
    )

    data class FdtNode(
        val name: String,
        val properties: MutableList<FdtProperty> = mutableListOf(),
        val children: MutableList<FdtNode> = mutableListOf()
    )

    data class FdtTree(
        val version: Int,
        val lastCompVersion: Int,
        val bootCpuidPhys: Int,
        val memReserves: List<Pair<Long, Long>>,
        val root: FdtNode
    )

    fun parseTree(dtbBytes: ByteArray): FdtTree {
        if (dtbBytes.size < 40 || ByteReader.u32Be(dtbBytes, 0) != FDT_MAGIC) {
            throw IOException("Invalid DTB header (expected FDT magic 0xD00DFEED).")
        }
        val totalSize = ByteReader.u32Be(dtbBytes, 4).toInt()
        val offStruct = ByteReader.u32Be(dtbBytes, 8).toInt()
        val offStrings = ByteReader.u32Be(dtbBytes, 12).toInt()
        val offMemRsv = ByteReader.u32Be(dtbBytes, 16).toInt()
        val version = ByteReader.u32Be(dtbBytes, 20).toInt()
        val lastComp = ByteReader.u32Be(dtbBytes, 24).toInt()
        val bootCpuid = ByteReader.u32Be(dtbBytes, 28).toInt()
        val sizeStrings = ByteReader.u32Be(dtbBytes, 32).toInt()
        val sizeStruct = ByteReader.u32Be(dtbBytes, 36).toInt()

        if (totalSize > dtbBytes.size || offStruct < 40 || offStrings < 40 ||
            offStruct + sizeStruct > dtbBytes.size || offStrings + sizeStrings > dtbBytes.size
        ) {
            throw IOException("DTB block offsets extend beyond available bytes (${dtbBytes.size} B).")
        }

        val reserves = mutableListOf<Pair<Long, Long>>()
        var rp = offMemRsv
        while (rp >= 0 && rp + 16 <= offStruct && reserves.size < 128) {
            val addr = ByteReader.u64Be(dtbBytes, rp)
            val sz = ByteReader.u64Be(dtbBytes, rp + 8)
            rp += 16
            if (addr == 0L && sz == 0L) break
            reserves += addr to sz
        }

        val structEnd = offStruct + sizeStruct
        val strEnd = offStrings + sizeStrings
        var pos = offStruct
        val stack = ArrayDeque<FdtNode>()
        var root: FdtNode? = null

        while (pos + 4 <= structEnd) {
            val token = ByteReader.u32Be(dtbBytes, pos)
            pos += 4
            when (token) {
                FDT_BEGIN_NODE -> {
                    val zero = (pos until structEnd).firstOrNull { dtbBytes[it] == 0.toByte() }
                        ?: throw IOException("Unterminated FDT node name.")
                    val nodeName = dtbBytes.copyOfRange(pos, zero).toString(Charsets.UTF_8)
                    pos = align4(zero + 1)
                    val node = FdtNode(nodeName)
                    if (stack.isEmpty()) {
                        root = node
                    } else {
                        stack.last().children += node
                    }
                    stack.addLast(node)
                }
                FDT_END_NODE -> {
                    if (stack.isNotEmpty()) stack.removeLast()
                }
                FDT_PROP -> {
                    if (pos + 8 > structEnd) throw IOException("Truncated FDT_PROP header.")
                    val len = ByteReader.u32Be(dtbBytes, pos).toInt()
                    val nameOff = ByteReader.u32Be(dtbBytes, pos + 4).toInt()
                    pos += 8
                    if (len < 0 || pos + len > structEnd) throw IOException("FDT_PROP extends past structure block.")
                    val strPos = offStrings + nameOff
                    if (strPos < offStrings || strPos >= strEnd) throw IOException("Invalid FDT string offset $nameOff.")
                    val zero = (strPos until strEnd).firstOrNull { dtbBytes[it] == 0.toByte() }
                        ?: throw IOException("Unterminated FDT property name.")
                    val propName = dtbBytes.copyOfRange(strPos, zero).toString(Charsets.UTF_8)
                    val valBytes = dtbBytes.copyOfRange(pos, pos + len)
                    pos = align4(pos + len)
                    stack.lastOrNull()?.properties?.add(FdtProperty(propName, valBytes))
                }
                FDT_NOP -> Unit
                FDT_END -> break
                else -> throw IOException("Invalid FDT token 0x${token.toString(16)}.")
            }
        }

        val parsedRoot = root ?: throw IOException("DTB contains no root node.")
        return FdtTree(version, lastComp, bootCpuid, reserves, parsedRoot)
    }

    fun setStringProperty(tree: FdtTree, nodePath: String, propName: String, value: String): Boolean {
        val node = findNode(tree.root, nodePath) ?: return false
        val encoded = (value + "\u0000").toByteArray(Charsets.UTF_8)
        replaceOrAddProp(node, propName, encoded)
        return true
    }

    fun setU32Property(tree: FdtTree, nodePath: String, propName: String, value: Long): Boolean {
        val node = findNode(tree.root, nodePath) ?: return false
        val bytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.toInt()).array()
        replaceOrAddProp(node, propName, bytes)
        return true
    }

    fun removeProperty(tree: FdtTree, nodePath: String, propName: String): Boolean {
        val node = findNode(tree.root, nodePath) ?: return false
        return node.properties.removeAll { it.name == propName }
    }

    fun serializeAndVerifyDtb(tree: FdtTree): ByteArray {
        val stringsBuf = ByteArrayOutputStream()
        val stringOffsets = linkedMapOf<String, Int>()
        fun internString(s: String): Int {
            return stringOffsets.getOrPut(s) {
                val off = stringsBuf.size()
                stringsBuf.write(s.toByteArray(Charsets.UTF_8))
                stringsBuf.write(0)
                off
            }
        }

        val structBuf = ByteArrayOutputStream()
        fun writeU32Be(out: ByteArrayOutputStream, v: Long) {
            out.write(((v ushr 24) and 0xFF).toInt())
            out.write(((v ushr 16) and 0xFF).toInt())
            out.write(((v ushr 8) and 0xFF).toInt())
            out.write((v and 0xFF).toInt())
        }
        fun pad4(out: ByteArrayOutputStream) {
            while (out.size() % 4 != 0) out.write(0)
        }
        fun emitNode(node: FdtNode) {
            writeU32Be(structBuf, FDT_BEGIN_NODE)
            structBuf.write(node.name.toByteArray(Charsets.UTF_8))
            structBuf.write(0)
            pad4(structBuf)
            for (p in node.properties) {
                writeU32Be(structBuf, FDT_PROP)
                writeU32Be(structBuf, p.value.size.toLong())
                writeU32Be(structBuf, internString(p.name).toLong())
                structBuf.write(p.value)
                pad4(structBuf)
            }
            for (child in node.children) emitNode(child)
            writeU32Be(structBuf, FDT_END_NODE)
        }
        emitNode(tree.root)
        writeU32Be(structBuf, FDT_END)

        val memRsvBuf = ByteArrayOutputStream()
        fun writeU64Be(out: ByteArrayOutputStream, v: Long) {
            for (shift in 56 downTo 0 step 8) out.write(((v ushr shift) and 0xFF).toInt())
        }
        for ((addr, sz) in tree.memReserves) {
            writeU64Be(memRsvBuf, addr)
            writeU64Be(memRsvBuf, sz)
        }
        writeU64Be(memRsvBuf, 0L)
        writeU64Be(memRsvBuf, 0L)

        val headerSize = 40
        val offMemRsv = 48 // 8-byte aligned header padding
        val offStruct = align4(offMemRsv + memRsvBuf.size())
        val sizeStruct = structBuf.size()
        val offStrings = offStruct + sizeStruct
        val sizeStrings = stringsBuf.size()
        val totalSize = align4(offStrings + sizeStrings)

        val out = ByteArray(totalSize)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(0, FDT_MAGIC.toInt())
        bb.putInt(4, totalSize)
        bb.putInt(8, offStruct)
        bb.putInt(12, offStrings)
        bb.putInt(16, offMemRsv)
        bb.putInt(20, maxOf(17, tree.version))
        bb.putInt(24, maxOf(16, tree.lastCompVersion))
        bb.putInt(28, tree.bootCpuidPhys)
        bb.putInt(32, sizeStrings)
        bb.putInt(36, sizeStruct)

        val memArr = memRsvBuf.toByteArray()
        System.arraycopy(memArr, 0, out, offMemRsv, memArr.size)
        val strStructArr = structBuf.toByteArray()
        System.arraycopy(strStructArr, 0, out, offStruct, strStructArr.size)
        val strTableArr = stringsBuf.toByteArray()
        System.arraycopy(strTableArr, 0, out, offStrings, strTableArr.size)

        val verify = FirmwareParsers.parseDtb(out, out.size.toLong())
        if (!verify.valid || verify.warnings.isNotEmpty()) {
            throw IOException("Rebuilt DTB failed verification: ${verify.warnings.joinToString(" ")}")
        }
        return out
    }

    fun extractDtboEntry(dtboFile: File, entryIndex: Int): ByteArray {
        val len = dtboFile.length()
        if (len < 32L) throw IOException("File too small for DTBO table.")
        RandomAccessFile(dtboFile, "r").use { raf ->
            val head = ByteArray(minOf(len, 256L * 1024L).toInt())
            raf.readFully(head)
            val rep = FirmwareParsers.parseDtbo(head, len)
            if (!rep.valid) throw IOException(rep.warnings.joinToString(" "))
            val entry = rep.entries.firstOrNull { it.index == entryIndex }
                ?: throw IOException("DTBO entry #$entryIndex not found.")
            if (!entry.withinBounds || entry.dtSize <= 0L || entry.dtSize > 32L * 1024L * 1024L) {
                throw IOException("DTBO entry #$entryIndex has invalid bounds (offset=${entry.dtOffset}, size=${entry.dtSize}).")
            }
            val out = ByteArray(entry.dtSize.toInt())
            raf.seek(entry.dtOffset)
            raf.readFully(out)
            if (ByteReader.u32Be(out, 0) != FDT_MAGIC) {
                throw IOException("Extracted DTBO entry #$entryIndex does not start with valid DTB FDT magic.")
            }
            return out
        }
    }

    fun compareDtbs(nameA: String, bytesA: ByteArray, nameB: String, bytesB: ByteArray): String {
        val treeA = parseTree(bytesA)
        val treeB = parseTree(bytesB)
        val flatA = flattenProperties(treeA.root)
        val flatB = flattenProperties(treeB.root)
        val keys = (flatA.keys + flatB.keys).distinct().sorted()
        var diffs = 0
        val sb = StringBuilder()
        sb.appendLine("# DTB Comparison: $nameA vs $nameB")
        sb.appendLine("- Properties in A: ${flatA.size} | Properties in B: ${flatB.size}")
        sb.appendLine()
        for (k in keys) {
            val va = flatA[k]
            val vb = flatB[k]
            if (va == null) {
                diffs++
                if (diffs <= 120) sb.appendLine("+ ADDED `$k` = `${vb!!.take(80)}`")
            } else if (vb == null) {
                diffs++
                if (diffs <= 120) sb.appendLine("- REMOVED `$k` (was `${va.take(80)}`)")
            } else if (va != vb) {
                diffs++
                if (diffs <= 120) sb.appendLine("~ CHANGED `$k`: `${va.take(60)}` -> `${vb.take(60)}`")
            }
        }
        if (diffs == 0) sb.appendLine("No property differences detected.")
        else if (diffs > 120) sb.appendLine("\n… and ${diffs - 120} more property differences.")
        return sb.toString()
    }

    private fun flattenProperties(node: FdtNode, prefix: String = ""): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val path = if (prefix.isEmpty() && node.name.isEmpty()) "/"
        else if (prefix == "/") "/${node.name}"
        else "$prefix/${node.name}"
        node.properties.forEach { p ->
            map["$path::${p.name}"] = FirmwareParsers.formatPropertyPreviewPublic(p.value)
        }
        node.children.forEach { ch ->
            map.putAll(flattenProperties(ch, path))
        }
        return map
    }

    private fun findNode(cur: FdtNode, path: String): FdtNode? {
        val norm = path.trim()
        if (norm == "/" || norm.isEmpty()) return if (cur.name.isEmpty()) cur else null
        val segments = norm.trim('/').split('/').filter { it.isNotEmpty() }
        var node: FdtNode = cur
        for (seg in segments) {
            node = node.children.firstOrNull { it.name == seg } ?: return null
        }
        return node
    }

    private fun replaceOrAddProp(node: FdtNode, propName: String, value: ByteArray) {
        val idx = node.properties.indexOfFirst { it.name == propName }
        if (idx >= 0) node.properties[idx] = FdtProperty(propName, value)
        else node.properties += FdtProperty(propName, value)
    }

    private fun align4(v: Int): Int = (v + 3) and 3.inv()
}
