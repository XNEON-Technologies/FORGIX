package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.HexDumpLine
import java.io.InputStream
import java.util.Locale

/**
 * Bounded streaming reader for hex dumps and UTF-8 text previews.
 * Ensures large files are never loaded entirely into memory.
 */
object BinaryPreviewReader {

    const val DEFAULT_HEX_WINDOW_BYTES = 1024
    const val DEFAULT_TEXT_PREVIEW_BYTES = 16384

    fun readHexSlice(
        stream: InputStream,
        offsetBytes: Long,
        lengthBytes: Int = DEFAULT_HEX_WINDOW_BYTES,
        bytesPerLine: Int = 16
    ): List<HexDumpLine> {
        require(offsetBytes >= 0L) { "offsetBytes must be non-negative" }
        require(lengthBytes > 0) { "lengthBytes must be positive" }
        require(bytesPerLine > 0) { "bytesPerLine must be positive" }

        skipFully(stream, offsetBytes)
        val buffer = readUpTo(stream, lengthBytes)
        if (buffer.isEmpty()) return emptyList()

        val lines = ArrayList<HexDumpLine>((buffer.size + bytesPerLine - 1) / bytesPerLine)
        var pos = 0
        while (pos < buffer.size) {
            val lineEnd = minOf(pos + bytesPerLine, buffer.size)
            val hex = StringBuilder(bytesPerLine * 3)
            val ascii = StringBuilder(bytesPerLine)
            for (i in pos until lineEnd) {
                val value = buffer[i].toInt() and 0xFF
                if (i > pos) hex.append(' ')
                hex.append(String.format(Locale.US, "%02X", value))
                ascii.append(if (value in 32..126) value.toChar() else '.')
            }
            lines += HexDumpLine(
                offset = offsetBytes + pos,
                bytesHex = hex.toString(),
                ascii = ascii.toString()
            )
            pos = lineEnd
        }
        return lines
    }

    fun readTextPreview(
        stream: InputStream,
        maxBytes: Int = DEFAULT_TEXT_PREVIEW_BYTES
    ): Pair<String, Boolean> {
        val data = readUpTo(stream, maxBytes)
        val hasMore = stream.read() != -1
        return data.toString(Charsets.UTF_8) to hasMore
    }

    private fun skipFully(stream: InputStream, targetBytes: Long) {
        var remaining = targetBytes
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val toRead = minOf(remaining, scratch.size.toLong()).toInt()
                val read = stream.read(scratch, 0, toRead)
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buffer, total, maxBytes - total)
            if (read <= 0) break
            total += read
        }
        return if (total == maxBytes) buffer else buffer.copyOf(total)
    }
}
