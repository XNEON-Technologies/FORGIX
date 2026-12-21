package com.xneon.forgix.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.data.RecentFileEntity
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.FileOpenBehavior
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.RecentFileRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object ForgixActions {

    fun openExternalUrl(context: Context, url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "No browser available to open link.", Toast.LENGTH_SHORT).show()
        }
    }

    fun openWithSystemApp(context: Context, uriString: String, mimeType: String?) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(uriString), mimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Open file with"))
        }.onFailure {
            Toast.makeText(context, "No compatible app found to open this file.", Toast.LENGTH_SHORT).show()
        }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    fun openFileRespectingPreference(
        context: Context,
        uriString: String,
        mimeType: String?,
        settings: ForgixSettings,
        onNavigateInspector: (String, String) -> Unit
    ) {
        when (settings.defaultFileOpenBehavior) {
            FileOpenBehavior.INSPECT_IN_FORGIX -> onNavigateInspector(uriString, "overview")
            FileOpenBehavior.HEX_VIEWER -> onNavigateInspector(uriString, "hex")
            FileOpenBehavior.SYSTEM_APP -> openWithSystemApp(context, uriString, mimeType)
        }
    }

    fun recordAndOpenPickedFile(
        scope: CoroutineScope,
        container: ForgixContainer,
        uri: Uri,
        recentFilesLimit: Int,
        onReady: (String) -> Unit
    ) {
        container.fileRepository.persistDocumentPermission(uri)
        scope.launch(Dispatchers.IO) {
            runCatching {
                val meta = container.fileRepository.inspectFile(uri)
                val record = RecentFileRecord(
                    uriString = meta.uriString,
                    displayName = meta.displayName,
                    extension = meta.extension,
                    sizeBytes = meta.sizeBytes,
                    formatId = meta.detection.formatId,
                    formatName = meta.detection.displayName,
                    category = meta.detection.category,
                    moduleId = meta.detection.suggestedModule,
                    lastOpenedMillis = System.currentTimeMillis()
                )
                container.database.recentFileDao().upsert(RecentFileEntity.fromDomain(record))
                container.database.recentFileDao().trimToLimit(recentFilesLimit)
            }
            launch(Dispatchers.Main) {
                onReady(uri.toString())
            }
        }
    }

    fun startSha256Task(
        container: ForgixContainer,
        uriString: String,
        displayName: String,
        fileSizeBytes: Long
    ): String {
        val uri = Uri.parse(uriString)
        return container.taskManager.submit(
            name = "SHA-256 Digest",
            inputLabel = displayName,
            outputLocation = "Recorded in Recent Files",
            totalBytes = fileSizeBytes.takeIf { it > 0L }
        ) { ctx ->
            val digest = container.fileRepository.computeSha256(uri) { bytesRead ->
                ctx.reportProgress(bytesRead, fileSizeBytes.takeIf { it > 0L })
            }
            container.database.recentFileDao().updateSha256(uriString, digest)
            "SHA-256: ${digest.take(16)}… (${Formatters.formatBytes(fileSizeBytes)})"
        }
    }
}
