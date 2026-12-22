package com.xneon.forgix.core.model

enum class ModuleId(val routeKey: String) {
    BOOTFORGE("bootforge"),
    IMAGEFORGE("imageforge"),
    PAYLOADFORGE("payloadforge"),
    PARTITIONFORGE("partitionforge"),
    FIRMWAREFORGE("firmwareforge"),
    ARCHIVEFORGE("archiveforge"),
    DROIDDOCTOR("droiddoctor"),
    DROIDTERMINAL("droidterminal"),
    ROMWORKSPACE("romworkspace");

    companion object {
        fun fromRouteKey(key: String?): ModuleId? =
            entries.firstOrNull { it.routeKey.equals(key, ignoreCase = true) }
    }
}

enum class ModuleAvailability(val label: String) {
    AVAILABLE("Available"),
    INSPECT_ONLY("Inspect Only"),
    PLANNED("Planned")
}

data class CapabilityItem(
    val title: String,
    val description: String,
    val implemented: Boolean,
    val targetPhase: String
)

data class EngineeringModuleDescriptor(
    val id: ModuleId,
    val name: String,
    val shortDescription: String,
    val purpose: String,
    val availability: ModuleAvailability,
    val targetPhase: String,
    val supportsDirectInspect: Boolean,
    val supportedExtensions: List<String>,
    val capabilities: List<CapabilityItem>
)

enum class FormatCategory(val label: String) {
    BOOT_IMAGE("Boot Image"),
    PARTITION_IMAGE("Partition Image"),
    OTA_PAYLOAD("OTA Payload"),
    FIRMWARE("Firmware / Binary"),
    ARCHIVE("Archive / Compression"),
    IMAGE_MEDIA("Picture / Image Media"),
    TEXT_CONFIG("Text / Logs / Config"),
    UNKNOWN("Unknown Binary")
}
