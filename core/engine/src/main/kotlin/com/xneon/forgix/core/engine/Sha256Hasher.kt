package com.xneon.forgix.core.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

object Sha256Hasher {

    private const val BUFFER_SIZE = 64 * 1024

    suspend fun compute(
        stream: InputStream,
        onProgress: suspend (bytesRead: Long) -> Unit = {}
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var totalRead = 0L
        var lastReported = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = stream.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
            totalRead += read
            if (totalRead - lastReported >= 256 * 1024L) {
                onProgress(totalRead)
                lastReported = totalRead
            }
        }
        onProgress(totalRead)
        return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
    }
}
