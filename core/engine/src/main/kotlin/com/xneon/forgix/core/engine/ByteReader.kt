package com.xneon.forgix.core.engine

internal object ByteReader {
    fun u8(data: ByteArray, offset: Int): Int =
        data[offset].toInt() and 0xFF

    fun u16Le(data: ByteArray, offset: Int): Int =
        (u8(data, offset)) or (u8(data, offset + 1) shl 8)

    fun u16Be(data: ByteArray, offset: Int): Int =
        (u8(data, offset) shl 8) or (u8(data, offset + 1))

    fun u32Le(data: ByteArray, offset: Int): Long =
        (u8(data, offset).toLong()) or
            (u8(data, offset + 1).toLong() shl 8) or
            (u8(data, offset + 2).toLong() shl 16) or
            (u8(data, offset + 3).toLong() shl 24)

    fun u32Be(data: ByteArray, offset: Int): Long =
        (u8(data, offset).toLong() shl 24) or
            (u8(data, offset + 1).toLong() shl 16) or
            (u8(data, offset + 2).toLong() shl 8) or
            (u8(data, offset + 3).toLong())

    fun u64Be(data: ByteArray, offset: Int): Long =
        (u32Be(data, offset) shl 32) or u32Be(data, offset + 4)

    fun u64Le(data: ByteArray, offset: Int): Long =
        u32Le(data, offset) or (u32Le(data, offset + 4) shl 32)

    fun asciiZ(data: ByteArray, offset: Int, maxLength: Int): String {
        if (offset >= data.size) return ""
        val endLimit = minOf(data.size, offset + maxLength)
        var end = offset
        while (end < endLimit && data[end] != 0.toByte()) {
            end++
        }
        return data.copyOfRange(offset, end).toString(Charsets.UTF_8).trim()
    }

    fun matchesBytes(data: ByteArray, offset: Int, vararg pattern: Int): Boolean {
        if (offset < 0 || offset + pattern.size > data.size) return false
        for (i in pattern.indices) {
            if (u8(data, offset + i) != pattern[i]) return false
        }
        return true
    }

    fun matchesAscii(data: ByteArray, offset: Int, text: String): Boolean {
        if (offset < 0 || offset + text.length > data.size) return false
        for (i in text.indices) {
            if (data[offset + i].toInt() and 0xFF != text[i].code) return false
        }
        return true
    }

    private val HEX_UPPER = "0123456789ABCDEF".toCharArray()
    private val HEX_LOWER = "0123456789abcdef".toCharArray()

    fun toHex(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): String {
        if (offset >= data.size || length <= 0) return ""
        val end = minOf(data.size, offset + length)
        val count = end - offset
        val chars = CharArray(count * 3 - 1)
        var outIdx = 0
        for (i in offset until end) {
            if (i > offset) chars[outIdx++] = ' '
            val v = data[i].toInt() and 0xFF
            chars[outIdx++] = HEX_UPPER[v ushr 4]
            chars[outIdx++] = HEX_UPPER[v and 0x0F]
        }
        return String(chars)
    }

    fun toHexLower(data: ByteArray): String {
        val chars = CharArray(data.size * 2)
        for (i in data.indices) {
            val v = data[i].toInt() and 0xFF
            chars[i * 2] = HEX_LOWER[v ushr 4]
            chars[i * 2 + 1] = HEX_LOWER[v and 0x0F]
        }
        return String(chars)
    }
}
