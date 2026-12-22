package com.xneon.forgix.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NavigateBefore
import androidx.compose.material.icons.outlined.NavigateNext
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xneon.forgix.ForgixContainer
import com.xneon.forgix.core.data.InspectedFileMetadata
import com.xneon.forgix.core.designsystem.ForgixCard
import com.xneon.forgix.core.designsystem.ForgixErrorState
import com.xneon.forgix.core.designsystem.ForgixLoadingState
import com.xneon.forgix.core.designsystem.ForgixMetricRow
import com.xneon.forgix.core.designsystem.ForgixSectionHeader
import com.xneon.forgix.core.designsystem.ForgixStatusPill
import com.xneon.forgix.core.designsystem.ForgixThemeTokens
import com.xneon.forgix.core.engine.BinaryPreviewReader
import com.xneon.forgix.core.engine.Formatters
import com.xneon.forgix.core.model.DetectionConfidence
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.HexDumpLine
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.RecentFileRecord
import com.xneon.forgix.ui.ForgixActions

@Composable
fun FileInspectorScreen(
    container: ForgixContainer,
    uriString: String,
    initialTab: String,
    recentFiles: List<RecentFileRecord>,
    onBack: () -> Unit,
    onOpenModule: (ModuleId) -> Unit,
    onOpenGeneralImage: (String) -> Unit = {},
    onOpenActivity: () -> Unit
) {
    val context = LocalContext.current
    val spacing = ForgixThemeTokens.spacing
    val uri = remember(uriString) { Uri.parse(uriString) }

    var selectedTab by remember(initialTab) {
        mutableIntStateOf(
            when (initialTab.lowercase()) {
                "hex" -> 1
                "text" -> 2
                else -> 0
            }
        )
    }

    var metadata by remember(uriString) { mutableStateOf<InspectedFileMetadata?>(null) }
    var picturePreview by remember(uriString) { mutableStateOf<Bitmap?>(null) }
    var loadError by remember(uriString) { mutableStateOf<String?>(null) }
    var isLoading by remember(uriString) { mutableStateOf(true) }

    var hexOffset by remember(uriString) { mutableLongStateOf(0L) }
    var hexLines by remember(uriString) { mutableStateOf<List<HexDumpLine>>(emptyList()) }
    var hexLoading by remember { mutableStateOf(false) }
    var hexError by remember { mutableStateOf<String?>(null) }
    var offsetInput by remember { mutableStateOf("0") }

    var textPreview by remember(uriString) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var textLoading by remember { mutableStateOf(false) }
    var textError by remember { mutableStateOf<String?>(null) }

    val cachedSha256 = recentFiles.firstOrNull { it.uriString == uriString }?.lastSha256
    var hashQueuedMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uriString) {
        isLoading = true
        loadError = null
        picturePreview = null
        runCatching {
            val inspected = container.fileRepository.inspectFile(uri)
            val bmp = if (inspected.detection.category == FormatCategory.IMAGE_MEDIA) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        container.fileRepository.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, optsBounds) }
                        var sample = 1
                        while ((optsBounds.outWidth / sample) > 1024 || (optsBounds.outHeight / sample) > 1024) sample *= 2
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        container.fileRepository.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
                    }.getOrNull()
                }
            } else null
            inspected to bmp
        }
            .onSuccess { (meta, bmp) ->
                metadata = meta
                picturePreview = bmp
            }
            .onFailure { loadError = it.message ?: "Unable to read file metadata." }
        isLoading = false
    }

    LaunchedEffect(uriString, selectedTab, hexOffset) {
        if (selectedTab == 1) {
            hexLoading = true
            hexError = null
            runCatching {
                container.fileRepository.readHexSlice(uri, hexOffset, BinaryPreviewReader.DEFAULT_HEX_WINDOW_BYTES)
            }.onSuccess {
                hexLines = it
                offsetInput = "0x" + hexOffset.toString(16).uppercase()
            }.onFailure {
                hexError = it.message ?: "Unable to read hex slice."
            }
            hexLoading = false
        }
    }

    LaunchedEffect(uriString, selectedTab) {
        if (selectedTab == 2 && textPreview == null) {
            textLoading = true
            textError = null
            runCatching { container.fileRepository.readTextPreview(uri) }
                .onSuccess { textPreview = it }
                .onFailure { textError = it.message ?: "Unable to preview text." }
            textLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = metadata?.displayName ?: "File Inspector",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                metadata?.let {
                    Text(
                        text = "${it.detection.displayName} • ${Formatters.formatBytes(it.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            metadata?.let { meta ->
                IconButton(onClick = { ForgixActions.openWithSystemApp(context, meta.uriString, meta.mimeType) }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open with system app")
                }
            }
        }

        TabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Overview") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Hex") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Text") })
        }

        when {
            isLoading -> ForgixLoadingState("Analyzing file header…")
            loadError != null -> Box(modifier = Modifier.padding(spacing.screenHorizontal, 16.dp)) {
                ForgixErrorState(title = "Inspection failed", message = loadError!!)
            }
            metadata != null -> {
                val meta = metadata!!
                when (selectedTab) {
                    0 -> OverviewTab(
                        meta = meta,
                        picturePreview = picturePreview,
                        cachedSha256 = cachedSha256,
                        hashQueuedMessage = hashQueuedMessage,
                        onOpenModule = onOpenModule,
                        onOpenGeneralImage = { onOpenGeneralImage(meta.uriString) },
                        onComputeSha256 = {
                            ForgixActions.startSha256Task(container, meta.uriString, meta.displayName, meta.sizeBytes)
                            hashQueuedMessage = "SHA-256 task queued. Track real byte progress in Activity."
                        },
                        onCopySha256 = { sha -> ForgixActions.copyToClipboard(context, "SHA-256", sha) },
                        onOpenActivity = onOpenActivity
                    )
                    1 -> HexTab(
                        fileSize = meta.sizeBytes,
                        hexOffset = hexOffset,
                        offsetInput = offsetInput,
                        lines = hexLines,
                        isLoading = hexLoading,
                        error = hexError,
                        onOffsetInputChange = { offsetInput = it },
                        onJumpOffset = {
                            val clean = offsetInput.trim()
                            val parsed = if (clean.startsWith("0x", ignoreCase = true)) {
                                clean.substring(2).toLongOrNull(16)
                            } else {
                                clean.toLongOrNull(10)
                            }
                            if (parsed != null && parsed >= 0L) {
                                hexOffset = if (meta.sizeBytes > 0L) {
                                    parsed.coerceAtMost((meta.sizeBytes - 1).coerceAtLeast(0L))
                                } else {
                                    parsed
                                }
                            }
                        },
                        onPrev = {
                            hexOffset = (hexOffset - BinaryPreviewReader.DEFAULT_HEX_WINDOW_BYTES).coerceAtLeast(0L)
                        },
                        onNext = {
                            val next = hexOffset + BinaryPreviewReader.DEFAULT_HEX_WINDOW_BYTES
                            if (meta.sizeBytes <= 0L || next < meta.sizeBytes) hexOffset = next
                        },
                        onCopySlice = {
                            val dumped = hexLines.joinToString("\n") {
                                "${Formatters.formatHexOffset(it.offset)}  ${it.bytesHex}  ${it.ascii}"
                            }
                            ForgixActions.copyToClipboard(context, "Hex slice", dumped)
                        }
                    )
                    2 -> TextTab(
                        isTextRecommended = meta.detection.isTextReadable,
                        preview = textPreview,
                        isLoading = textLoading,
                        error = textError,
                        onCopyText = { text -> ForgixActions.copyToClipboard(context, "Text preview", text) }
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewTab(
    meta: InspectedFileMetadata,
    picturePreview: Bitmap?,
    cachedSha256: String?,
    hashQueuedMessage: String?,
    onOpenModule: (ModuleId) -> Unit,
    onOpenGeneralImage: () -> Unit,
    onComputeSha256: () -> Unit,
    onCopySha256: (String) -> Unit,
    onOpenActivity: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    val sem = ForgixThemeTokens.semantic
    val det = meta.detection

    val (fg, bg) = when (det.confidence) {
        DetectionConfidence.HEADER_MATCH -> sem.success to sem.successContainer
        DetectionConfidence.HEURISTIC -> sem.info to sem.infoContainer
        DetectionConfidence.EXTENSION_ONLY -> sem.warning to sem.warningContainer
        DetectionConfidence.FALLBACK -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(spacing.screenHorizontal, 14.dp, spacing.screenHorizontal, 24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.itemGap)
    ) {
        item {
            ForgixCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ForgixStatusPill(label = det.confidence.label, foreground = fg, background = bg)
                    Text(
                        text = det.category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(det.displayName, style = MaterialTheme.typography.headlineSmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    det.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                det.notes?.let { note ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = sem.warning,
                            modifier = Modifier.padding(top = 2.dp).size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(note, style = MaterialTheme.typography.bodySmall, color = sem.warning)
                    }
                }
                if (picturePreview != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Image(
                        bitmap = picturePreview.asImageBitmap(),
                        contentDescription = meta.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .clip(MaterialTheme.shapes.small)
                    )
                }
                if (det.suggestedModule != null || det.formatId in setOf("ext_filesystem", "android_sparse")) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        det.suggestedModule?.let { mod ->
                            OutlinedButton(onClick = { onOpenModule(mod) }) {
                                Text("Open ${mod.routeKey.replaceFirstChar { it.uppercase() }} Module")
                            }
                        }
                        if (det.formatId in setOf("ext_filesystem", "android_sparse")) {
                            Button(onClick = onOpenGeneralImage) {
                                Text("General IMG Unpacker")
                            }
                        }
                    }
                }
            }
        }

        item {
            ForgixSectionHeader(title = "File Metadata")
            Spacer(modifier = Modifier.height(6.dp))
            ForgixCard {
                ForgixMetricRow("File Name", meta.displayName)
                ForgixMetricRow("Size", "${Formatters.formatBytes(meta.sizeBytes)} (${meta.sizeBytes} B)", monospaceValue = true)
                ForgixMetricRow("Extension", if (meta.extension.isEmpty()) "None" else ".${meta.extension}", monospaceValue = true)
                ForgixMetricRow("MIME Type", meta.mimeType ?: "Unknown", monospaceValue = true)
                ForgixMetricRow("Last Modified", Formatters.formatTimestamp(meta.lastModifiedMillis), monospaceValue = true)
                det.magicHex?.let {
                    ForgixMetricRow("Header Magic", it, monospaceValue = true)
                }
            }
        }

        if (det.headerFields.isNotEmpty()) {
            item {
                ForgixSectionHeader(title = "Parsed Header Fields")
                Spacer(modifier = Modifier.height(6.dp))
                ForgixCard {
                    det.headerFields.forEach { field ->
                        ForgixMetricRow(field.key, field.value, monospaceValue = true)
                    }
                }
            }
        }

        item {
            ForgixSectionHeader(title = "Integrity (SHA-256)")
            Spacer(modifier = Modifier.height(6.dp))
            ForgixCard {
                if (!cachedSha256.isNullOrBlank()) {
                    Text(
                        text = cachedSha256,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onCopySha256(cachedSha256) }) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Digest")
                        }
                        Button(onClick = onComputeSha256) {
                            Text("Recompute")
                        }
                    }
                } else {
                    Text(
                        "Stream the file through SHA-256 on a background task with real byte progress and cancellation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = onComputeSha256) {
                        Icon(Icons.Outlined.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Compute SHA-256")
                    }
                }
                hashQueuedMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = sem.info, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = onOpenActivity) { Text("Activity") }
                    }
                }
            }
        }
    }
}

@Composable
private fun HexTab(
    fileSize: Long,
    hexOffset: Long,
    offsetInput: String,
    lines: List<HexDumpLine>,
    isLoading: Boolean,
    error: String?,
    onOffsetInputChange: (String) -> Unit,
    onJumpOffset: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onCopySlice: () -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spacing.screenHorizontal, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = offsetInput,
                onValueChange = onOffsetInputChange,
                label = { Text("Offset (0x or dec)") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = onJumpOffset) {
                Text("Go")
            }
            IconButton(onClick = onCopySlice, enabled = lines.isNotEmpty()) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy hex slice")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onPrev, enabled = hexOffset > 0L) {
                Icon(Icons.Outlined.NavigateBefore, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Prev 1K")
            }
            Text(
                text = "${Formatters.formatHexOffset(hexOffset)} / ${if (fileSize > 0L) Formatters.formatHexOffset(fileSize) else "?"}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = ForgixThemeTokens.monoFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onNext,
                enabled = fileSize <= 0L || (hexOffset + BinaryPreviewReader.DEFAULT_HEX_WINDOW_BYTES) < fileSize
            ) {
                Text("Next 1K")
                Icon(Icons.Outlined.NavigateNext, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        when {
            isLoading -> ForgixLoadingState("Reading hex slice…")
            error != null -> ForgixErrorState("Hex read error", error)
            lines.isEmpty() -> Text(
                "No bytes available at this offset.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> {
                val hScroll = rememberScrollState()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(ForgixThemeTokens.semantic.codeSurface)
                        .padding(10.dp)
                ) {
                    LazyColumn(modifier = Modifier.horizontalScroll(hScroll)) {
                        items(lines, key = { it.offset }) { line ->
                            Text(
                                text = "${Formatters.formatHexOffset(line.offset)}  ${line.bytesHex.padEnd(47)}  |${line.ascii}|",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = ForgixThemeTokens.monoFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 17.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextTab(
    isTextRecommended: Boolean,
    preview: Pair<String, Boolean>?,
    isLoading: Boolean,
    error: String?,
    onCopyText: (String) -> Unit
) {
    val spacing = ForgixThemeTokens.spacing
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spacing.screenHorizontal, vertical = 12.dp)
    ) {
        if (!isTextRecommended) {
            ForgixCard(
                containerColor = ForgixThemeTokens.semantic.warningContainer.copy(alpha = 0.55f),
                borderColor = ForgixThemeTokens.semantic.warning.copy(alpha = 0.5f)
            ) {
                Text(
                    "Binary content detected — text decoding may show replacement characters. Use the Hex tab for exact bytes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        when {
            isLoading -> ForgixLoadingState("Loading text preview…")
            error != null -> ForgixErrorState("Text preview failed", error)
            preview != null -> {
                val (text, truncated) = preview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (truncated) "Showing first 16 KiB (streaming cap)" else "Full preview (${text.length} chars)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = { onCopyText(text) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(ForgixThemeTokens.semantic.codeSurface)
                        .padding(10.dp)
                ) {
                    LazyColumn {
                        item {
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = ForgixThemeTokens.monoFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight.Normal
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}
