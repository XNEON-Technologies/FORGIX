package com.xneon.forgix.core.model

data class HeaderField(
    val key: String,
    val value: String
)

data class HexDumpLine(
    val offset: Long,
    val bytesHex: String,
    val ascii: String
)

data class FormatDetectionResult(
    val formatId: String,
    val displayName: String,
    val category: FormatCategory,
    val confidence: DetectionConfidence,
    val summary: String,
    val suggestedModule: ModuleId?,
    val magicHex: String?,
    val headerFields: List<HeaderField> = emptyList(),
    val isTextReadable: Boolean = false,
    val notes: String? = null
)

enum class DetectionConfidence(val label: String) {
    HEADER_MATCH("Header Verified"),
    HEURISTIC("Heuristic"),
    EXTENSION_ONLY("Extension Hint"),
    FALLBACK("Unrecognized")
}

data class SupportedFormatReference(
    val formatName: String,
    val extensions: List<String>,
    val category: FormatCategory,
    val moduleId: ModuleId,
    val phase1Support: String,
    val plannedSupport: String
)
