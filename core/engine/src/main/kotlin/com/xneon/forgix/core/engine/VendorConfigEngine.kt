package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.FstabEntryInfo
import com.xneon.forgix.core.model.RomDeviceProfile
import com.xneon.forgix.core.model.VintfHalDeclaration
import java.io.File
import java.util.Locale

/**
 * Pure-Kotlin Android vendor, init, fstab, SELinux, VINTF, BoardConfig, device.mk, and build.prop
 * parser and profile aggregator. Works on ROM ZIPs, extracted ROM/vendor directories, device trees,
 * or individual image/config files without requiring root or external tools.
 */
object VendorConfigEngine {

    private val encryptionKeywords = listOf(
        "fileencryption", "forceencrypt", "forcefdeorfbe", "encryptable",
        "wrappedkey", "metadata_encryption", "inlinecrypt", "avb"
    )

    fun parseBuildProp(text: String): Map<String, String> {
        val props = linkedMapOf<String, String>()
        text.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val eq = t.indexOf('=')
            if (eq > 0) {
                val k = t.substring(0, eq).trim()
                val v = t.substring(eq + 1).trim()
                if (k.isNotEmpty()) props[k] = v
            }
        }
        return props
    }

    fun parseFstab(text: String): List<FstabEntryInfo> {
        val out = mutableListOf<FstabEntryInfo>()
        text.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val cols = t.split(Regex("\\s+"))
            if (cols.size >= 4) {
                out += FstabEntryInfo(
                    device = cols[0],
                    mountPoint = cols[1],
                    fsType = cols[2],
                    flags = cols.drop(3).joinToString(" ")
                )
            }
        }
        return out
    }

    fun parseInitRcImports(text: String): List<String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("import ") }
            .map { it.removePrefix("import ").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

    fun countNonCommentLines(text: String): Int =
        text.lineSequence().map { it.trim() }.count { it.isNotEmpty() && !it.startsWith("#") }

    fun parseVintfXml(xmlText: String): List<VintfHalDeclaration> {
        val out = mutableListOf<VintfHalDeclaration>()
        val halRegex = Regex("<hal\\b[^>]*>(.*?)</hal>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val nameRegex = Regex("<name>\\s*([^<\\s]+)\\s*</name>", RegexOption.IGNORE_CASE)
        val verRegex = Regex("<version>\\s*([^<\\s]+)\\s*</version>", RegexOption.IGNORE_CASE)
        val transportRegex = Regex("<transport[^>]*>\\s*([^<\\s]+)\\s*</transport>", RegexOption.IGNORE_CASE)

        halRegex.findAll(xmlText).forEach { match ->
            val block = match.groupValues[1]
            val name = nameRegex.find(block)?.groupValues?.get(1) ?: return@forEach
            val vers = verRegex.findAll(block).map { it.groupValues[1] }.distinct().toList()
            val transport = transportRegex.find(block)?.groupValues?.get(1) ?: "hwbinder/aidl"
            out += VintfHalDeclaration(name = name, versions = vers, transport = transport)
        }
        return out
    }

    fun parseBoardConfigOrDeviceMk(text: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val interestingKeys = setOf(
            "TARGET_ARCH", "TARGET_ARCH_VARIANT", "TARGET_CPU_ABI", "TARGET_2ND_ARCH",
            "TARGET_BOARD_PLATFORM", "TARGET_BOOTLOADER_BOARD_NAME", "TARGET_KERNEL_VERSION",
            "BOARD_BOOTIMAGE_PARTITION_SIZE", "BOARD_VENDOR_BOOTIMAGE_PARTITION_SIZE",
            "BOARD_SUPER_PARTITION_SIZE", "PRODUCT_USE_DYNAMIC_PARTITIONS",
            "AB_OTA_UPDATER", "BOARD_USES_VENDORIMAGE", "BOARD_SYSTEMIMAGE_FILE_SYSTEM_TYPE",
            "BOARD_VENDORIMAGE_FILE_SYSTEM_TYPE"
        )
        text.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val m = Regex("^([A-Za-z0-9_]+)\\s*[:+?]?=\\s*(.+)$").find(t) ?: return@forEach
            val key = m.groupValues[1].trim()
            val valStr = m.groupValues[2].trim()
            if (key in interestingKeys || key.startsWith("BOARD_") || key.startsWith("TARGET_")) {
                out[key] = valStr
            }
        }
        return out
    }

    fun extractEncryptionFlags(fstabEntries: List<FstabEntryInfo>): List<String> {
        val flags = linkedSetOf<String>()
        fstabEntries.forEach { entry ->
            entry.flags.split(',', ' ').map { it.trim() }.forEach { tok ->
                if (encryptionKeywords.any { kw -> tok.contains(kw, ignoreCase = true) }) {
                    flags += "${entry.mountPoint}: $tok"
                }
            }
        }
        return flags.toList()
    }

    fun extractSubsystemHints(props: Map<String, String>, vintfHals: List<VintfHalDeclaration>): Map<String, String> {
        val map = linkedMapOf<String, String>()
        fun prop(vararg keys: String): String? = keys.firstNotNullOfOrNull { props[it]?.takeIf { v -> v.isNotBlank() } }

        val halNames = vintfHals.map { it.name }
        fun halHint(substr: String): String? = halNames.filter { it.contains(substr, ignoreCase = true) }
            .distinct().take(3).joinToString(", ").takeIf { it.isNotBlank() }

        map["Display / Graphics"] = listOfNotNull(
            prop("ro.hardware.egl", "ro.opengles.version", "ro.sf.lcd_density"),
            halHint("graphics")
        ).joinToString(" • ").ifBlank { "No explicit graphics config inspected" }

        map["Audio"] = listOfNotNull(
            prop("ro.config.media_vol_steps", "vendor.audio.offload.buffer.size.kb", "persist.vendor.audio.fluence.voicecall"),
            halHint("audio")
        ).joinToString(" • ").ifBlank { "No explicit audio config inspected" }

        map["Camera"] = listOfNotNull(
            prop("vendor.camera.aux.packagelist", "persist.vendor.camera.expose.aux"),
            halHint("camera")
        ).joinToString(" • ").ifBlank { "No explicit camera config inspected" }

        map["Bluetooth / Wi-Fi"] = listOfNotNull(
            prop("wifi.interface", "ro.vendor.bt.bdaddr_path"),
            halHint("bluetooth"),
            halHint("wifi")
        ).joinToString(" • ").ifBlank { "No explicit BT/Wi-Fi config inspected" }

        map["Sensors & Power"] = listOfNotNull(
            prop("ro.vendor.sensors.dev_ori", "ro.vendor.extension_library"),
            halHint("sensors"),
            halHint("power")
        ).joinToString(" • ").ifBlank { "No explicit sensor/power config inspected" }

        return map
    }

    /**
     * Builds a comprehensive [RomDeviceProfile] from a map of relative path -> text content plus
     * file inventory paths and optional binary metadata (boot, super, dtb, dtbo).
     */
    fun buildProfileFromArtifacts(
        label: String,
        sourceKind: String,
        relativePaths: Collection<String>,
        textFiles: Map<String, String>,
        detectedPartitions: List<String> = emptyList(),
        dynamicGroups: List<String> = emptyList(),
        kernelVersion: String? = null,
        bootHeaderVariant: String? = null,
        bootPageSize: Long? = null,
        dtbCompatibles: List<String> = emptyList(),
        dtboEntryCount: Int? = null
    ): RomDeviceProfile {
        val mergedProps = linkedMapOf<String, String>()
        val fstabAll = mutableListOf<FstabEntryInfo>()
        val initImports = linkedSetOf<String>()
        val vintfAll = mutableListOf<VintfHalDeclaration>()
        val boardHints = linkedMapOf<String, String>()
        var ueventdCount = 0
        var fileCtxCount = 0
        var propCtxCount = 0
        var svcCtxCount = 0

        textFiles.forEach { (rawPath, content) ->
            val p = rawPath.replace('\\', '/').lowercase(Locale.US)
            val base = p.substringAfterLast('/')
            when {
                base.endsWith(".prop") || base == "prop.default" -> mergedProps.putAll(parseBuildProp(content))
                base.startsWith("fstab") -> fstabAll += parseFstab(content)
                base.endsWith(".rc") && "ueventd" !in base -> initImports += parseInitRcImports(content)
                "ueventd" in base && base.endsWith(".rc") -> ueventdCount += countNonCommentLines(content)
                "file_contexts" in base -> fileCtxCount += countNonCommentLines(content)
                "property_contexts" in base -> propCtxCount += countNonCommentLines(content)
                "service_contexts" in base -> svcCtxCount += countNonCommentLines(content)
                base.endsWith(".xml") && ("manifest" in base || "matrix" in base || "/vintf/" in p) -> vintfAll += parseVintfXml(content)
                base == "boardconfig.mk" || base == "boardconfigcommon.mk" || base == "device.mk" -> boardHints.putAll(parseBoardConfigOrDeviceMk(content))
            }
        }

        val modules = mutableListOf<String>()
        val fwFiles = mutableListOf<String>()
        val overlays = mutableListOf<String>()
        for (rawPath in relativePaths) {
            val lp = rawPath.replace('\\', '/').lowercase(Locale.US)
            when {
                lp.endsWith(".ko") -> if (modules.size < 250) modules += rawPath
                ("/firmware/" in lp || lp.endsWith(".mbn") || lp.endsWith(".mdt")) -> if (fwFiles.size < 250) fwFiles += rawPath
                ("/overlay/" in lp && lp.endsWith(".apk")) -> if (overlays.size < 150) overlays += rawPath
            }
        }

        val abis = (mergedProps["ro.product.cpu.abilist"] ?: mergedProps["ro.product.vendor.cpu.abilist"]
            ?: mergedProps["ro.product.cpu.abi"] ?: boardHints["TARGET_CPU_ABI"] ?: "")
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val sdk = (mergedProps["ro.build.version.sdk"] ?: mergedProps["ro.system.build.version.sdk"])?.toIntOrNull()
        val dynFlag = mergedProps["ro.boot.dynamic_partitions"]?.let { it.equals("true", true) }
            ?: boardHints["PRODUCT_USE_DYNAMIC_PARTITIONS"]?.let { it.equals("true", true) }
        val abFlag = mergedProps["ro.build.ab_update"]?.let { it.equals("true", true) }
            ?: boardHints["AB_OTA_UPDATER"]?.let { it.equals("true", true) }

        val uniqHals = vintfAll.distinctBy { "${it.name}|${it.versions.joinToString(",")}" }
        return RomDeviceProfile(
            label = label,
            sourceKind = sourceKind,
            model = mergedProps["ro.product.model"] ?: mergedProps["ro.product.vendor.model"] ?: mergedProps["ro.product.system.model"],
            deviceCodename = mergedProps["ro.product.device"] ?: mergedProps["ro.product.vendor.device"] ?: mergedProps["ro.product.system.device"],
            brand = mergedProps["ro.product.brand"] ?: mergedProps["ro.product.vendor.brand"],
            socPlatform = mergedProps["ro.board.platform"] ?: boardHints["TARGET_BOARD_PLATFORM"],
            hardware = mergedProps["ro.hardware"] ?: mergedProps["ro.hardware.chipname"],
            abiList = abis,
            androidVersion = mergedProps["ro.build.version.release"] ?: mergedProps["ro.system.build.version.release"],
            sdkLevel = sdk,
            vndkVersion = mergedProps["ro.vndk.version"] ?: mergedProps["ro.board.api_level"],
            fingerprint = mergedProps["ro.build.fingerprint"] ?: mergedProps["ro.system.build.fingerprint"],
            isDynamicPartitions = dynFlag,
            isAbDevice = abFlag,
            kernelVersion = kernelVersion ?: boardHints["TARGET_KERNEL_VERSION"],
            bootHeaderVariant = bootHeaderVariant,
            bootPageSize = bootPageSize,
            detectedPartitions = detectedPartitions.distinct().sorted(),
            dynamicGroups = dynamicGroups.distinct(),
            dtbCompatibleStrings = dtbCompatibles.distinct(),
            dtboEntryCount = dtboEntryCount,
            fstabEntries = fstabAll,
            encryptionFlags = extractEncryptionFlags(fstabAll),
            initScriptImports = initImports.toList(),
            ueventdRuleCount = ueventdCount,
            selinuxFileContextsCount = fileCtxCount,
            selinuxPropContextsCount = propCtxCount,
            selinuxServiceContextsCount = svcCtxCount,
            vintfHals = uniqHals,
            kernelModules = modules,
            firmwareFiles = fwFiles,
            overlayPackages = overlays,
            subsystemHints = extractSubsystemHints(mergedProps, uniqHals),
            boardConfigHints = boardHints,
            buildProperties = mergedProps
        )
    }

    /**
     * Builds a profile from a standalone file (`boot.img`, `build.prop`, `super.img`, `dtb`, `dtbo`, etc.)
     */
    fun buildProfileFromSingleFile(file: File, displayName: String = file.name): RomDeviceProfile {
        val sample = file.inputStream().use { inp ->
            val b = ByteArray(minOf(file.length(), 8192L).toInt())
            var off = 0
            while (off < b.size) {
                val r = inp.read(b, off, b.size - off)
                if (r <= 0) break
                off += r
            }
            if (off == b.size) b else b.copyOf(off)
        }
        val det = FormatDetector.detectFromSample(sample, displayName, file.length())
        return when {
            det.formatId.startsWith("android_boot") || det.formatId.startsWith("vendor_boot") -> {
                val bp = BootForgeEngine.analyzeFile(file, displayName)
                var kVer: String? = null
                bp.components.firstOrNull { it.id == "kernel" }?.let { kc ->
                    val tmp = File.createTempFile("prof_k_", ".bin", file.parentFile)
                    try {
                        java.io.RandomAccessFile(file, "r").use { raf ->
                            tmp.outputStream().use { out ->
                                raf.seek(kc.offsetBytes)
                                val buf = ByteArray(64 * 1024)
                                var rem = kc.sizeBytes
                                while (rem > 0L) {
                                    val r = raf.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                                    if (r <= 0) break
                                    out.write(buf, 0, r)
                                    rem -= r
                                }
                            }
                        }
                        kVer = KernelAndAvbInspector.inspectKernel(tmp).kernelReleaseString
                    } finally {
                        tmp.delete()
                    }
                }
                RomDeviceProfile(
                    label = displayName,
                    sourceKind = "Boot Image (${bp.variant})",
                    kernelVersion = kVer,
                    bootHeaderVariant = bp.variant,
                    bootPageSize = bp.pageSize,
                    detectedPartitions = listOf(displayName.substringBeforeLast('.'))
                )
            }
            det.formatId == "lp_super" -> {
                val sp = PartitionForgeEngine.inspectSuper(file)
                RomDeviceProfile(
                    label = displayName,
                    sourceKind = "Dynamic Partition super.img",
                    isDynamicPartitions = true,
                    detectedPartitions = sp.partitions.map { it.name },
                    dynamicGroups = sp.groups.map { it.name }
                )
            }
            det.formatId == "dtb" -> {
                val bytes = file.readBytesBoundedCap(16 * 1024 * 1024)
                val dtb = FirmwareParsers.parseDtb(bytes, file.length())
                val compats = dtb.properties.filter { it.name == "compatible" }.map { it.previewValue }
                RomDeviceProfile(label = displayName, sourceKind = "Device Tree Blob (DTB)", dtbCompatibleStrings = compats)
            }
            det.formatId == "dtbo" -> {
                val bytes = file.readBytesBoundedCap(16 * 1024 * 1024)
                val dtbo = FirmwareParsers.parseDtbo(bytes, file.length())
                RomDeviceProfile(label = displayName, sourceKind = "DTBO Table", dtboEntryCount = dtbo.entries.size)
            }
            else -> {
                val text = file.readBytesBoundedCap(2 * 1024 * 1024).toString(Charsets.UTF_8)
                buildProfileFromArtifacts(
                    label = displayName,
                    sourceKind = det.displayName,
                    relativePaths = listOf(displayName),
                    textFiles = mapOf(displayName to text)
                )
            }
        }
    }

    private fun File.readBytesBoundedCap(maxBytes: Int): ByteArray {
        val len = minOf(length(), maxBytes.toLong()).toInt().coerceAtLeast(0)
        val out = ByteArray(len)
        inputStream().use { inp ->
            var p = 0
            while (p < len) {
                val r = inp.read(out, p, len - p)
                if (r <= 0) break
                p += r
            }
            return if (p == len) out else out.copyOf(p)
        }
    }
}
