package com.xneon.forgix.core.model

data class DtbPropertyInfo(
    val nodePath: String,
    val name: String,
    val lengthBytes: Int,
    val previewValue: String
)

data class DtbNodeInfo(
    val path: String,
    val propertyCount: Int
)

data class DtbReport(
    val valid: Boolean,
    val totalSize: Long,
    val declaredFileSize: Long,
    val offDtStruct: Long,
    val offDtStrings: Long,
    val offMemRsvmap: Long,
    val version: Long,
    val lastCompVersion: Long,
    val bootCpuidPhys: Long,
    val sizeDtStrings: Long,
    val sizeDtStruct: Long,
    val memReserveEntries: Int,
    val nodes: List<DtbNodeInfo>,
    val properties: List<DtbPropertyInfo>,
    val truncated: Boolean,
    val warnings: List<String>
)

data class DtboEntryInfo(
    val index: Int,
    val dtSize: Long,
    val dtOffset: Long,
    val id: Long,
    val rev: Long,
    val customFields: List<Long>,
    val hasValidFdtMagic: Boolean,
    val withinBounds: Boolean
)

data class DtboReport(
    val valid: Boolean,
    val tableVersion: Long,
    val totalSize: Long,
    val headerSize: Long,
    val dtEntrySize: Long,
    val dtEntryCount: Long,
    val dtEntriesOffset: Long,
    val pageSize: Long,
    val entries: List<DtboEntryInfo>,
    val warnings: List<String>
)

data class ElfProgramHeader(
    val index: Int,
    val type: String,
    val flags: String,
    val offset: Long,
    val virtualAddress: Long,
    val fileSize: Long,
    val memorySize: Long,
    val align: Long,
    val withinBounds: Boolean
)

data class ElfSectionHeader(
    val index: Int,
    val name: String,
    val type: String,
    val flags: String,
    val address: Long,
    val offset: Long,
    val size: Long,
    val withinBounds: Boolean
)

data class ElfSymbolInfo(
    val name: String,
    val table: String,
    val type: String,
    val binding: String,
    val value: Long,
    val size: Long
)

data class ElfReport(
    val valid: Boolean,
    val elfClass: String,
    val endianness: String,
    val abi: String,
    val objectType: String,
    val machine: String,
    val entryPoint: Long,
    val programHeaderOffset: Long,
    val sectionHeaderOffset: Long,
    val programHeaderCount: Int,
    val sectionHeaderCount: Int,
    val programHeaders: List<ElfProgramHeader>,
    val sectionHeaders: List<ElfSectionHeader>,
    val symbols: List<ElfSymbolInfo>,
    val symbolsTruncated: Boolean,
    val isMbnWrappedElf: Boolean,
    val warnings: List<String>
)

data class MbnReport(
    val valid: Boolean,
    val variant: String,
    val headerVersion: Long?,
    val imageId: Long?,
    val imageSize: Long?,
    val codeSize: Long?,
    val signatureSize: Long?,
    val certChainSize: Long?,
    val fields: List<HeaderField>,
    val embeddedElfReport: ElfReport?,
    val warnings: List<String>
)
