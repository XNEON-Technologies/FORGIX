package com.xneon.forgix.core.data

import android.util.Log
import com.xneon.forgix.core.engine.ForgixBugReportBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * In-memory ring buffer of sanitized non-PII diagnostic events (lifecycle/module/task errors).
 * Never persists private file contents or user URIs.
 */
object ForgixDiagnosticsLog {

    private const val TAG = "XNEON_FORGIX"
    private const val MAX_EVENTS = 100
    private val events = ConcurrentLinkedDeque<String>()

    fun info(module: String, message: String) {
        val safe = ForgixBugReportBuilder.sanitizeLogLine(message)
        Log.i(TAG, "[$module] $safe")
        append("I", module, safe)
    }

    fun warn(module: String, message: String, throwable: Throwable? = null) {
        val errNote = throwable?.let { " (${it::class.java.simpleName}: ${it.message ?: "unknown"})" }.orEmpty()
        val safe = ForgixBugReportBuilder.sanitizeLogLine("$message$errNote")
        Log.w(TAG, "[$module] $safe", throwable)
        append("W", module, safe)
    }

    fun error(module: String, message: String, throwable: Throwable? = null) {
        val errNote = throwable?.let { " (${it::class.java.simpleName}: ${it.message ?: "unknown"})" }.orEmpty()
        val safe = ForgixBugReportBuilder.sanitizeLogLine("$message$errNote")
        Log.e(TAG, "[$module] $safe", throwable)
        append("E", module, safe)
    }

    fun snapshot(): List<String> = events.toList()

    fun clear() {
        events.clear()
    }

    private fun append(level: String, module: String, safeMessage: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        events.addLast("$ts $level/$module: $safeMessage")
        while (events.size > MAX_EVENTS) {
            events.pollFirst()
        }
    }
}
