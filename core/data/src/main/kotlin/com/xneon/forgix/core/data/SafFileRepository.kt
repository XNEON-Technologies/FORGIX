package com.xneon.forgix.core.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.xneon.forgix.core.engine.BinaryPreviewReader
import com.xneon.forgix.core.engine.FormatDetector
import com.xneon.forgix.core.engine.Sha256Hasher
import com.xneon.forgix.core.model.FileEntry
import com.xneon.forgix.core.model.FormatDetectionResult
import com.xneon.forgix.core.model.HexDumpLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

data class InspectedFileMetadata(
    val uriString: String,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String?,
    val extension: String,
    val lastModifiedMillis: Long,
    val detection: FormatDetectionResult
)

data class RelativeFileEntry(
    val relativePath: String,
    val uri: Uri,
    val sizeBytes: Long
)

data class RelativeTreeEntry(
    val relativePath: String,
    val uri: Uri,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

/**
 * Storage Access Framework (SAF) file repository honoring scoped storage rules.
 * Never assumes unrestricted filesystem access or overwrites existing files silently.
 */
class SafFileRepository(private val context: Context) {

    private val resolver: ContentResolver get() = context.contentResolver

    fun persistTreePermission(treeUri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return try {
            resolver.takePersistableUriPermission(treeUri, flags)
            true
        } catch (_: SecurityException) {
            try {
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            } catch (_: SecurityException) {
                false
            }
        }
    }

    fun persistDocumentPermission(documentUri: Uri) {
        try {
            resolver.takePersistableUriPermission(documentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Transient picker grants remain valid for the session.
        }
    }

    fun persistedTreeUris(): List<Uri> =
        resolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }

    fun describeTreeLabel(treeUri: Uri): String {
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        if (doc?.name != null) return doc.name!!
        return runCatching {
            DocumentsContract.getTreeDocumentId(treeUri).substringAfter(':')
        }.getOrDefault(treeUri.lastPathSegment ?: "Selected Folder")
    }

    suspend fun listChildren(directoryUri: Uri): List<FileEntry> = withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, directoryUri)
            ?: DocumentFile.fromSingleUri(context, directoryUri)
            ?: throw IOException("Unable to open directory URI.")
        if (!dir.exists() || !dir.isDirectory) {
            throw IOException("Selected location is no longer accessible.")
        }
        dir.listFiles().mapNotNull { file ->
            val name = file.name ?: return@mapNotNull null
            FileEntry(
                uriString = file.uri.toString(),
                name = name,
                isDirectory = file.isDirectory,
                sizeBytes = if (file.isDirectory) 0L else file.length(),
                lastModifiedMillis = file.lastModified(),
                mimeType = file.type,
                extension = if (file.isDirectory) "" else name.substringAfterLast('.', "").lowercase(Locale.US),
                canRead = file.canRead(),
                canWrite = file.canWrite()
            )
        }
    }

    suspend fun listChildrenFromDocument(treeRootUri: Uri, documentUri: Uri): List<FileEntry> =
        withContext(Dispatchers.IO) {
            val docId = DocumentsContract.getDocumentId(documentUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeRootUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_FLAGS
            )
            val entries = mutableListOf<FileEntry>()
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val flagsIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_FLAGS)

                while (cursor.moveToNext()) {
                    val childId = cursor.getString(idIdx)
                    val name = cursor.getString(nameIdx) ?: continue
                    val mime = cursor.getString(mimeIdx)
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (isDir || cursor.isNull(sizeIdx)) 0L else cursor.getLong(sizeIdx)
                    val modified = if (cursor.isNull(modIdx)) 0L else cursor.getLong(modIdx)
                    val flags = if (cursor.isNull(flagsIdx)) 0 else cursor.getInt(flagsIdx)
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeRootUri, childId)
                    val canWrite = (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0 ||
                        (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0 ||
                        (flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0
                    entries += FileEntry(
                        uriString = childUri.toString(),
                        name = name,
                        isDirectory = isDir,
                        sizeBytes = size,
                        lastModifiedMillis = modified,
                        mimeType = mime,
                        extension = if (isDir) "" else name.substringAfterLast('.', "").lowercase(Locale.US),
                        canRead = true,
                        canWrite = canWrite
                    )
                }
            } ?: throw IOException("Storage provider returned no directory cursor.")
            entries
        }

    fun treeRootDocumentUri(treeUri: Uri): Uri {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
    }

    suspend fun inspectFile(uri: Uri): InspectedFileMetadata = withContext(Dispatchers.IO) {
        val queryMeta = queryDocumentMeta(uri)
        val displayName = queryMeta.name
        val sizeBytes = queryMeta.sizeBytes
        val mimeType = resolver.getType(uri)
        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.US)

        val detection = resolver.openInputStream(uri)?.use { stream ->
            FormatDetector.detect(stream, displayName, if (sizeBytes >= 0L) sizeBytes else null)
        } ?: throw IOException("Unable to open input stream for $displayName")

        InspectedFileMetadata(
            uriString = uri.toString(),
            displayName = displayName,
            sizeBytes = maxOf(0L, sizeBytes),
            mimeType = mimeType,
            extension = extension,
            lastModifiedMillis = queryMeta.lastModifiedMillis,
            detection = detection
        )
    }

    suspend fun readHexSlice(
        uri: Uri,
        offsetBytes: Long,
        lengthBytes: Int = BinaryPreviewReader.DEFAULT_HEX_WINDOW_BYTES
    ): List<HexDumpLine> = withContext(Dispatchers.IO) {
        resolver.openInputStream(uri)?.use { stream ->
            BinaryPreviewReader.readHexSlice(stream, offsetBytes, lengthBytes)
        } ?: throw IOException("Unable to open file for hex preview.")
    }

    suspend fun readTextPreview(
        uri: Uri,
        maxBytes: Int = BinaryPreviewReader.DEFAULT_TEXT_PREVIEW_BYTES
    ): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        resolver.openInputStream(uri)?.use { stream ->
            BinaryPreviewReader.readTextPreview(stream, maxBytes)
        } ?: throw IOException("Unable to open file for text preview.")
    }

    suspend fun computeSha256(
        uri: Uri,
        onProgress: suspend (Long) -> Unit
    ): String = withContext(Dispatchers.IO) {
        resolver.openInputStream(uri)?.use { stream ->
            Sha256Hasher.compute(stream, onProgress)
        } ?: throw IOException("Unable to open file stream for hashing.")
    }

    suspend fun createFolder(parentDocUri: Uri, folderName: String): Uri = withContext(Dispatchers.IO) {
        val clean = folderName.trim()
        if (clean.isEmpty() || clean.contains('/') || clean.contains('\\')) {
            throw IOException("Invalid folder name.")
        }
        DocumentsContract.createDocument(
            resolver,
            parentDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            clean
        ) ?: throw IOException("Storage provider rejected folder creation.")
    }

    suspend fun renameDocument(documentUri: Uri, newName: String): Uri = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isEmpty() || clean.contains('/') || clean.contains('\\')) {
            throw IOException("Invalid file or folder name.")
        }
        DocumentsContract.renameDocument(resolver, documentUri, clean)
            ?: throw IOException("Provider does not allow renaming this item.")
    }

    suspend fun deleteDocument(documentUri: Uri): Boolean = withContext(Dispatchers.IO) {
        DocumentsContract.deleteDocument(resolver, documentUri)
    }

    suspend fun copyFileToDirectory(
        sourceUri: Uri,
        sourceName: String,
        targetParentDocUri: Uri,
        targetTreeRootUri: Uri,
        verifySize: Boolean,
        onProgress: suspend (bytesCopied: Long, totalBytes: Long?) -> Unit
    ): Uri = withContext(Dispatchers.IO) {
        val existingNames = listChildrenFromDocument(targetTreeRootUri, targetParentDocUri)
            .map { it.name }
            .toSet()
        val safeName = ensureNonCollidingName(sourceName, existingNames)
        val mime = resolver.getType(sourceUri) ?: "application/octet-stream"
        val sourceSize = queryDocumentMeta(sourceUri).sizeBytes.takeIf { it >= 0L }

        val targetUri = DocumentsContract.createDocument(resolver, targetParentDocUri, mime, safeName)
            ?: throw IOException("Could not create destination file \"$safeName\".")

        var copied = 0L
        try {
            resolver.openInputStream(sourceUri)?.use { input ->
                resolver.openOutputStream(targetUri)?.use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var lastReport = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied - lastReport >= 512 * 1024L) {
                            onProgress(copied, sourceSize)
                            lastReport = copied
                        }
                    }
                    output.flush()
                } ?: throw IOException("Unable to open destination output stream.")
            } ?: throw IOException("Unable to open source input stream.")

            if (verifySize && sourceSize != null && copied != sourceSize) {
                throw IOException("Output verification failed: expected $sourceSize bytes, wrote $copied bytes.")
            }
            onProgress(copied, sourceSize ?: copied)
            targetUri
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, targetUri) }
            throw t
        }
    }

    fun openInputStream(uri: Uri): java.io.InputStream =
        resolver.openInputStream(uri) ?: throw IOException("Unable to open input stream.")

    fun openOutputStream(uri: Uri): java.io.OutputStream =
        resolver.openOutputStream(uri) ?: throw IOException("Unable to open output stream.")

    fun queryBasicMeta(uri: Uri): Pair<String, Long> {
        val m = queryDocumentMeta(uri)
        return m.name to maxOf(0L, m.sizeBytes)
    }

    suspend fun stageUriToTempFile(uri: Uri, tempDir: java.io.File, prefix: String = "forgix_"): java.io.File =
        withContext(Dispatchers.IO) {
            tempDir.mkdirs()
            val (name, _) = queryBasicMeta(uri)
            val ext = name.substringAfterLast('.', "tmp").take(12)
            val tempFile = java.io.File.createTempFile(prefix, ".$ext", tempDir)
            try {
                openInputStream(uri).use { input ->
                    tempFile.outputStream().buffered(128 * 1024).use { output ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                    }
                }
                tempFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }

    suspend fun ensureSubDirectory(
        treeRootUri: Uri,
        parentDocUri: Uri,
        relativeDirPath: String
    ): Uri = withContext(Dispatchers.IO) {
        val segments = relativeDirPath.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        var current = parentDocUri
        for (seg in segments) {
            val existing = listChildrenFromDocument(treeRootUri, current)
                .firstOrNull { it.isDirectory && it.name == seg }
            current = if (existing != null) {
                Uri.parse(existing.uriString)
            } else {
                DocumentsContract.createDocument(resolver, current, DocumentsContract.Document.MIME_TYPE_DIR, seg)
                    ?: throw IOException("Unable to create subfolder \"$seg\".")
            }
        }
        current
    }

    suspend fun writeStreamToRelativePath(
        treeRootUri: Uri,
        baseDirDocUri: Uri,
        relativePath: String,
        input: java.io.InputStream,
        mimeType: String = "application/octet-stream",
        onProgress: suspend (Long) -> Unit = {}
    ): Long = withContext(Dispatchers.IO) {
        val clean = relativePath.replace('\\', '/').trim('/')
        val parentRel = clean.substringBeforeLast('/', "")
        val fileName = clean.substringAfterLast('/')
        val parentDoc = if (parentRel.isEmpty()) baseDirDocUri else ensureSubDirectory(treeRootUri, baseDirDocUri, parentRel)
        val existingNames = listChildrenFromDocument(treeRootUri, parentDoc).map { it.name }.toSet()
        val safeName = ensureNonCollidingName(fileName, existingNames)
        val targetUri = DocumentsContract.createDocument(resolver, parentDoc, mimeType, safeName)
            ?: throw IOException("Unable to create file \"$safeName\".")

        var total = 0L
        try {
            openOutputStream(targetUri).use { out ->
                val buf = ByteArray(64 * 1024)
                var lastReport = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                    if (total - lastReport >= 256 * 1024L) {
                        onProgress(total)
                        lastReport = total
                    }
                }
                out.flush()
            }
            onProgress(total)
            total
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, targetUri) }
            throw t
        }
    }

    suspend fun createOutputFileNonColliding(
        treeRootUri: Uri,
        parentDocUri: Uri,
        desiredName: String,
        mimeType: String = "application/octet-stream"
    ): Pair<Uri, String> = withContext(Dispatchers.IO) {
        val existingNames = listChildrenFromDocument(treeRootUri, parentDocUri).map { it.name }.toSet()
        val safeName = ensureNonCollidingName(desiredName, existingNames)
        val uri = DocumentsContract.createDocument(resolver, parentDocUri, mimeType, safeName)
            ?: throw IOException("Could not create output file \"$safeName\".")
        uri to safeName
    }

    suspend fun readFileBytesBounded(uri: Uri, maxBytes: Int): ByteArray = withContext(Dispatchers.IO) {
        openInputStream(uri).use { stream ->
            val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
            val buf = ByteArray(8192)
            var total = 0
            while (total < maxBytes) {
                currentCoroutineContext().ensureActive()
                val want = minOf(buf.size, maxBytes - total)
                val n = stream.read(buf, 0, want)
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toByteArray()
        }
    }

    suspend fun collectTreeEntriesRecursively(
        treeRootUri: Uri,
        startDocUri: Uri = treeRootDocumentUri(treeRootUri),
        maxEntries: Int = 10_000,
        maxTotalBytes: Long = 4L * 1024L * 1024L * 1024L
    ): Pair<List<RelativeTreeEntry>, List<String>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<RelativeTreeEntry>()
        val warnings = mutableListOf<String>()
        var totalBytes = 0L
        val stack = ArrayDeque<Pair<Uri, String>>()
        stack.addLast(startDocUri to "")

        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dirUri, prefix) = stack.removeLast()
            val children = listChildrenFromDocument(treeRootUri, dirUri)
            for (entry in children) {
                currentCoroutineContext().ensureActive()
                val cleanName = entry.name.replace('\\', '/').trim('/')
                if (cleanName.isEmpty() || cleanName == "." || cleanName == ".." || cleanName.contains('/')) {
                    warnings += "Skipped unsafe entry name: ${entry.name}"
                    continue
                }
                if (results.size >= maxEntries) {
                    warnings += "Stopped scanning at $maxEntries entries safety cap."
                    return@withContext results to warnings
                }
                val rel = if (prefix.isEmpty()) cleanName else "$prefix/$cleanName"
                val parsedUri = Uri.parse(entry.uriString)
                if (entry.isDirectory) {
                    results += RelativeTreeEntry(rel, parsedUri, isDirectory = true, sizeBytes = 0L)
                    stack.addLast(parsedUri to rel)
                } else {
                    if (totalBytes + entry.sizeBytes > maxTotalBytes) {
                        warnings += "Skipped remaining files after reaching 4 GiB folder cap."
                        return@withContext results to warnings
                    }
                    totalBytes += entry.sizeBytes
                    results += RelativeTreeEntry(rel, parsedUri, isDirectory = false, sizeBytes = entry.sizeBytes)
                }
            }
        }
        results to warnings
    }

    suspend fun collectFilesRecursively(
        treeRootUri: Uri,
        startDocUri: Uri = treeRootDocumentUri(treeRootUri),
        maxFiles: Int = 5000,
        maxTotalBytes: Long = 2L * 1024L * 1024L * 1024L
    ): Pair<List<RelativeFileEntry>, List<String>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<RelativeFileEntry>()
        val warnings = mutableListOf<String>()
        var totalBytes = 0L
        val stack = ArrayDeque<Pair<Uri, String>>()
        stack.addLast(startDocUri to "")

        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dirUri, prefix) = stack.removeLast()
            val children = listChildrenFromDocument(treeRootUri, dirUri)
            for (entry in children) {
                currentCoroutineContext().ensureActive()
                val cleanName = entry.name.replace('\\', '/').trim('/')
                if (cleanName.isEmpty() || cleanName == "." || cleanName == ".." || cleanName.contains('/')) {
                    warnings += "Skipped unsafe entry name: ${entry.name}"
                    continue
                }
                val rel = if (prefix.isEmpty()) cleanName else "$prefix/$cleanName"
                if (entry.isDirectory) {
                    stack.addLast(Uri.parse(entry.uriString) to rel)
                } else {
                    if (results.size >= maxFiles) {
                        warnings += "Stopped scanning at $maxFiles file safety cap."
                        return@withContext results to warnings
                    }
                    if (totalBytes + entry.sizeBytes > maxTotalBytes) {
                        warnings += "Skipped remaining files after reaching 2 GiB folder cap."
                        return@withContext results to warnings
                    }
                    totalBytes += entry.sizeBytes
                    results += RelativeFileEntry(rel, Uri.parse(entry.uriString), entry.sizeBytes)
                }
            }
        }
        results to warnings
    }

    private fun ensureNonCollidingName(desiredName: String, existingNames: Set<String>): String {
        if (desiredName !in existingNames) return desiredName
        val dot = desiredName.lastIndexOf('.')
        val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var counter = 1
        while (counter < 1000) {
            val candidate = "$base ($counter)$ext"
            if (candidate !in existingNames) return candidate
            counter++
        }
        return "${System.currentTimeMillis()}_$desiredName"
    }

    private data class QueryMeta(val name: String, val sizeBytes: Long, val lastModifiedMillis: Long)

    private fun queryDocumentMeta(uri: Uri): QueryMeta {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        var modified = 0L
        val projection = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        runCatching {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                    if (modIdx >= 0 && !cursor.isNull(modIdx)) modified = cursor.getLong(modIdx)
                }
            }
        }
        return QueryMeta(name, size, modified)
    }
}
