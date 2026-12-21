package com.xneon.forgix.core.engine

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Formatters {

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unknown"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KiB", "MiB", "GiB", "TiB")
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceIn(1, units.size)
        val value = bytes / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.2f %s", value, units[exp - 1])
    }

    fun formatTimestamp(epochMillis: Long): String {
        if (epochMillis <= 0L) return "—"
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return formatter.format(Date(epochMillis))
    }

    fun formatTimestampShort(epochMillis: Long): String {
        if (epochMillis <= 0L) return "—"
        val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        return formatter.format(Date(epochMillis))
    }

    fun formatHexOffset(offset: Long): String =
        String.format(Locale.US, "0x%08X", offset)
}
