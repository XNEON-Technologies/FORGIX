package com.xneon.forgix.core.engine

import com.xneon.forgix.core.model.PortingAnalysisReport
import com.xneon.forgix.core.model.PortingComparisonFinding
import com.xneon.forgix.core.model.PortingFindingStatus
import com.xneon.forgix.core.model.RomDeviceProfile

/**
 * Engineering ROM Porting Compatibility Analyzer.
 * Compares SOURCE ROM/DEVICE against TARGET DEVICE/ROM profiles statically and honestly classifies
 * compatible dimensions, potential conflicts, missing dependencies, and mandatory manual porting work.
 * NEVER claims that static inspection guarantees a bootable ROM.
 */
object RomPortingEngine {

    const val PORTING_DISCLAIMER =
        "ENGINEERING NOTICE: Static compatibility analysis NEVER guarantees a bootable ROM or device stability. " +
            "All kernel drivers, proprietary HALs, SELinux policies, DTBOs, and AVB state must be verified manually."

    fun compareProfiles(source: RomDeviceProfile, target: RomDeviceProfile): PortingAnalysisReport {
        val findings = mutableListOf<PortingComparisonFinding>()

        fun optStr(v: String?): String = v?.takeIf { it.isNotBlank() } ?: "(not available)"

        // 1. Device Identity & Codename
        val sameDevice = source.deviceCodename != null && source.deviceCodename == target.deviceCodename
        findings += PortingComparisonFinding(
            category = "Device Model & Codename",
            status = when {
                source.deviceCodename == null || target.deviceCodename == null -> PortingFindingStatus.MANUAL_INVESTIGATION
                sameDevice -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = "${optStr(source.brand)} ${optStr(source.model)} (${optStr(source.deviceCodename)})",
            targetValue = "${optStr(target.brand)} ${optStr(target.model)} (${optStr(target.deviceCodename)})",
            summary = if (sameDevice) "Identical target device codename (${source.deviceCodename})."
            else "Cross-device port detected — device-specific blobs, props, and overlays must be adapted.",
            actionRequired = if (sameDevice) "Verify firmware/security patch baseline." else "Adapt build.prop device identity, fstab, and overlays to target codename."
        )

        // 2. SoC & Hardware Platform
        val sameSoc = source.socPlatform != null && source.socPlatform.equals(target.socPlatform, ignoreCase = true)
        findings += PortingComparisonFinding(
            category = "SoC & Hardware Platform",
            status = when {
                source.socPlatform == null || target.socPlatform == null -> PortingFindingStatus.MANUAL_INVESTIGATION
                sameSoc -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.UNSUPPORTED_COMPONENT
            },
            sourceValue = "${optStr(source.socPlatform)} / ${optStr(source.hardware)}",
            targetValue = "${optStr(target.socPlatform)} / ${optStr(target.hardware)}",
            summary = if (sameSoc) "Matching SoC platform (${source.socPlatform})."
            else "Different SoC platforms (${optStr(source.socPlatform)} vs ${optStr(target.socPlatform)}) typically break kernel, vendor HALs, and firmware blobs.",
            actionRequired = if (sameSoc) "Confirm matching board revision & modem/TZ firmware." else "Keep target kernel, vendor partition, DTBO, and proprietary HALs from target device."
        )

        // 3. CPU Architecture & ABI
        val srcPrimaryAbi = source.abiList.firstOrNull()
        val dstPrimaryAbi = target.abiList.firstOrNull()
        val abiMatch = srcPrimaryAbi != null && dstPrimaryAbi != null && srcPrimaryAbi == dstPrimaryAbi
        findings += PortingComparisonFinding(
            category = "CPU Architecture & ABI",
            status = when {
                source.abiList.isEmpty() || target.abiList.isEmpty() -> PortingFindingStatus.MANUAL_INVESTIGATION
                abiMatch -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = source.abiList.joinToString(", ").ifBlank { "(unknown)" },
            targetValue = target.abiList.joinToString(", ").ifBlank { "(unknown)" },
            summary = if (abiMatch) "Primary ABI matches ($srcPrimaryAbi)."
            else "ABI / 32-bit binder/zygote list differs between source and target.",
            actionRequired = if (abiMatch) "No ABI translation changes needed." else "Ensure 64-bit-only vs 64/32-bit zygote configuration matches target kernel/vendor."
        )

        // 4. Android Version, API Level & VNDK
        val sdkMatch = source.sdkLevel != null && target.sdkLevel != null && source.sdkLevel == target.sdkLevel
        val vndkMatch = source.vndkVersion != null && target.vndkVersion != null && source.vndkVersion == target.vndkVersion
        findings += PortingComparisonFinding(
            category = "Android Version, SDK & VNDK",
            status = when {
                source.sdkLevel == null || target.sdkLevel == null -> PortingFindingStatus.MANUAL_INVESTIGATION
                sdkMatch && (vndkMatch || source.vndkVersion == null) -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = "Android ${optStr(source.androidVersion)} (API ${source.sdkLevel ?: "?"}, VNDK ${optStr(source.vndkVersion)})",
            targetValue = "Android ${optStr(target.androidVersion)} (API ${target.sdkLevel ?: "?"}, VNDK ${optStr(target.vndkVersion)})",
            summary = when {
                sdkMatch && vndkMatch -> "Matching Android SDK (${source.sdkLevel}) and VNDK (${source.vndkVersion})."
                sdkMatch -> "Matching API level (${source.sdkLevel}); inspect VNDK compatibility."
                else -> "System Android SDK (${source.sdkLevel}) vs target vendor VNDK (${optStr(target.vndkVersion)}) mismatch increases Treble/HAL breakage risk."
            },
            actionRequired = "Verify Treble VNDK snapshot availability and APEX/HIDL compatibility."
        )

        // 5. Kernel Version & Boot Image Header
        val srcK = source.kernelVersion?.substringBefore('-')
        val dstK = target.kernelVersion?.substringBefore('-')
        val sameMajorMinorK = srcK != null && dstK != null &&
            srcK.split('.').take(2) == dstK.split('.').take(2)
        val sameBootVer = source.bootHeaderVariant == null || target.bootHeaderVariant == null ||
            source.bootHeaderVariant == target.bootHeaderVariant
        findings += PortingComparisonFinding(
            category = "Kernel & Boot Image Structure",
            status = when {
                (source.kernelVersion == null && source.bootHeaderVariant == null) ||
                    (target.kernelVersion == null && target.bootHeaderVariant == null) -> PortingFindingStatus.MANUAL_INVESTIGATION
                sameBootVer && (sameMajorMinorK || srcK == null || dstK == null) -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = "Kernel ${optStr(source.kernelVersion)} | Boot ${optStr(source.bootHeaderVariant)}",
            targetValue = "Kernel ${optStr(target.kernelVersion)} | Boot ${optStr(target.bootHeaderVariant)}",
            summary = if (sameBootVer) "Boot header layout aligns; verify GKI/KMI module ABI if replacing kernel."
            else "Boot image header version/layout differs (${optStr(source.bootHeaderVariant)} vs ${optStr(target.bootHeaderVariant)}).",
            actionRequired = "Always retain target device boot/vendor_boot header version, page size, and cmdline."
        )

        // 6. Partition Layout & Dynamic Partitions
        val missingParts = target.detectedPartitions - source.detectedPartitions.toSet()
        val extraSrcParts = source.detectedPartitions - target.detectedPartitions.toSet()
        findings += PortingComparisonFinding(
            category = "Partition Layout & Dynamic Partitions",
            status = when {
                source.detectedPartitions.isEmpty() && target.detectedPartitions.isEmpty() -> PortingFindingStatus.MANUAL_INVESTIGATION
                missingParts.isEmpty() && source.isDynamicPartitions == target.isDynamicPartitions -> PortingFindingStatus.COMPATIBLE
                missingParts.isNotEmpty() -> PortingFindingStatus.MISSING_DEPENDENCY
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = "Dyn=${source.isDynamicPartitions ?: "?"} | AB=${source.isAbDevice ?: "?"} | [${source.detectedPartitions.joinToString(", ")}]",
            targetValue = "Dyn=${target.isDynamicPartitions ?: "?"} | AB=${target.isAbDevice ?: "?"} | [${target.detectedPartitions.joinToString(", ")}]",
            summary = buildString {
                if (extraSrcParts.isNotEmpty()) append("Source has extra partitions: ${extraSrcParts.joinToString(", ")}. ")
                if (missingParts.isNotEmpty()) append("Target expects partitions absent in source: ${missingParts.joinToString(", ")}.")
                if (isEmpty()) append("Dynamic partition layout and detected partition names align.")
            },
            actionRequired = "Ensure PartitionForge / super.img group budgets fit repacked system/system_ext/product sizes."
        )

        // 7. Device Tree (DTB / DTBO)
        findings += PortingComparisonFinding(
            category = "Device Tree (DTB & DTBO)",
            status = when {
                source.dtbCompatibleStrings.isEmpty() && target.dtbCompatibleStrings.isEmpty() &&
                    source.dtboEntryCount == null && target.dtboEntryCount == null -> PortingFindingStatus.MANUAL_INVESTIGATION
                sameSoc -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = "DTBO=${source.dtboEntryCount ?: "?"} | compat=${source.dtbCompatibleStrings.take(2).joinToString("; ").ifBlank { "?" }}",
            targetValue = "DTBO=${target.dtboEntryCount ?: "?"} | compat=${target.dtbCompatibleStrings.take(2).joinToString("; ").ifBlank { "?" }}",
            summary = "DTB/DTBO blobs describe physical board hardware and must match the target device bootloader & kernel.",
            actionRequired = "Preserve target DTB/DTBO images; inspect compatible strings in FirmwareForge."
        )

        // 8. Fstab & Encryption Configuration
        val srcEnc = source.encryptionFlags.sorted()
        val dstEnc = target.encryptionFlags.sorted()
        findings += PortingComparisonFinding(
            category = "Fstab & Storage Encryption",
            status = when {
                source.fstabEntries.isEmpty() && target.fstabEntries.isEmpty() -> PortingFindingStatus.MANUAL_INVESTIGATION
                srcEnc == dstEnc -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.POTENTIAL_CONFLICT
            },
            sourceValue = "${source.fstabEntries.size} mounts | ${srcEnc.take(3).joinToString("; ").ifBlank { "no fstab" }}",
            targetValue = "${target.fstabEntries.size} mounts | ${dstEnc.take(3).joinToString("; ").ifBlank { "no fstab" }}",
            summary = if (srcEnc == dstEnc) "Mount flags & encryption config appear consistent."
            else "Fstab mount or FBE/encryption flags differ — userdata decryption or first-stage mount may fail.",
            actionRequired = "Retain target vendor fstab.* encryption and avb/logical flags."
        )

        // 9. Init, Ueventd & SELinux Policy
        findings += PortingComparisonFinding(
            category = "Init Scripts, Ueventd & SELinux Policy",
            status = if (source.selinuxFileContextsCount == 0 && target.selinuxFileContextsCount == 0) {
                PortingFindingStatus.MANUAL_INVESTIGATION
            } else if (source.selinuxFileContextsCount > 0 && target.selinuxFileContextsCount > 0) {
                PortingFindingStatus.MANUAL_INVESTIGATION
            } else {
                PortingFindingStatus.MISSING_DEPENDENCY
            },
            sourceValue = "init=${source.initScriptImports.size}, ueventd=${source.ueventdRuleCount}, file_ctx=${source.selinuxFileContextsCount}",
            targetValue = "init=${target.initScriptImports.size}, ueventd=${target.ueventdRuleCount}, file_ctx=${target.selinuxFileContextsCount}",
            summary = "SELinux file/property/service contexts and init.*.rc hooks require reconciliation on cross-ROM ports.",
            actionRequired = "Audit added system binaries against file_contexts and service_contexts before repacking."
        )

        // 10. VINTF HAL Manifests & Matrices
        val dstHalMap = target.vintfHals.associateBy { it.name }
        val unmatchedSrcHals = source.vintfHals.filter { it.name !in dstHalMap }.map { it.name }
        val verMismatch = source.vintfHals.filter { sh ->
            val th = dstHalMap[sh.name] ?: return@filter false
            th.versions.isNotEmpty() && sh.versions.isNotEmpty() && sh.versions.intersect(th.versions.toSet()).isEmpty()
        }.map { it.name }
        findings += PortingComparisonFinding(
            category = "VINTF HAL Manifests",
            status = when {
                source.vintfHals.isEmpty() || target.vintfHals.isEmpty() -> PortingFindingStatus.MANUAL_INVESTIGATION
                verMismatch.isNotEmpty() -> PortingFindingStatus.POTENTIAL_CONFLICT
                unmatchedSrcHals.isNotEmpty() -> PortingFindingStatus.MISSING_DEPENDENCY
                else -> PortingFindingStatus.COMPATIBLE
            },
            sourceValue = "${source.vintfHals.size} HAL(s)",
            targetValue = "${target.vintfHals.size} HAL(s)",
            summary = when {
                source.vintfHals.isEmpty() || target.vintfHals.isEmpty() -> "One or both profiles lack VINTF XML manifests for automated HAL diff."
                verMismatch.isNotEmpty() -> "HAL version mismatch on: ${verMismatch.take(4).joinToString(", ")}."
                unmatchedSrcHals.isNotEmpty() -> "Source references ${unmatchedSrcHals.size} HAL(s) not listed in target: ${unmatchedSrcHals.take(3).joinToString(", ")}."
                else -> "Inspected VINTF HAL declarations match."
            },
            actionRequired = "Update framework/vendor VINTF compatibility matrix or bundle shim HALs if targeting new Android API."
        )

        // 11. Kernel Modules & Firmware Inventory
        val missingMods = target.kernelModules.map { it.substringAfterLast('/') }.toSet() -
            source.kernelModules.map { it.substringAfterLast('/') }.toSet()
        findings += PortingComparisonFinding(
            category = "Kernel Modules (.ko) & Firmware Blobs",
            status = when {
                source.kernelModules.isEmpty() && target.kernelModules.isEmpty() && source.firmwareFiles.isEmpty() -> PortingFindingStatus.MANUAL_INVESTIGATION
                missingMods.isEmpty() -> PortingFindingStatus.COMPATIBLE
                else -> PortingFindingStatus.MISSING_DEPENDENCY
            },
            sourceValue = "${source.kernelModules.size} .ko | ${source.firmwareFiles.size} firmware blobs",
            targetValue = "${target.kernelModules.size} .ko | ${target.firmwareFiles.size} firmware blobs",
            summary = if (missingMods.isEmpty()) "Kernel module inventories align (still check GKI/vermagic)."
            else "Target contains ${missingMods.size} kernel module(s) missing from source (${missingMods.take(3).joinToString(", ")}).",
            actionRequired = "Never mix prebuilt .ko modules across incompatible kernel vermagic builds."
        )

        // 12. Hardware Subsystems (Display, Audio, Camera, BT/Wi-Fi, Sensors/Power)
        source.subsystemHints.forEach { (subName, srcHint) ->
            val dstHint = target.subsystemHints[subName] ?: "No explicit config inspected"
            val bothEmpty = srcHint.startsWith("No explicit") && dstHint.startsWith("No explicit")
            findings += PortingComparisonFinding(
                category = "Subsystem: $subName",
                status = if (bothEmpty) PortingFindingStatus.MANUAL_INVESTIGATION
                else if (srcHint == dstHint) PortingFindingStatus.COMPATIBLE
                else PortingFindingStatus.MANUAL_INVESTIGATION,
                sourceValue = srcHint,
                targetValue = dstHint,
                summary = if (srcHint == dstHint && !bothEmpty) "Inspected subsystem properties/HALs align."
                else "Requires hardware-specific verification of vendor HALs and overlay/audio/media XML configs.",
                actionRequired = "Verify $subName behavior on physical hardware; copy missing vendor/etc permissions/XML if porting GSI/OEM ROM."
            )
        }

        val compat = findings.count { it.status == PortingFindingStatus.COMPATIBLE }
        val conflicts = findings.count { it.status == PortingFindingStatus.POTENTIAL_CONFLICT || it.status == PortingFindingStatus.UNSUPPORTED_COMPONENT }
        val missing = findings.count { it.status == PortingFindingStatus.MISSING_DEPENDENCY }
        val manual = findings.count { it.status == PortingFindingStatus.MANUAL_INVESTIGATION }

        val risk = when {
            findings.any { it.status == PortingFindingStatus.UNSUPPORTED_COMPONENT } -> "CRITICAL (Different SoC/Architecture)"
            conflicts >= 3 || missing >= 3 -> "HIGH"
            conflicts >= 1 || missing >= 1 -> "MODERATE"
            compat > manual -> "LOW (Verify on device)"
            else -> "INCOMPLETE DATA — MANUAL REVIEW REQUIRED"
        }

        return PortingAnalysisReport(
            sourceLabel = source.label,
            targetLabel = target.label,
            overallRisk = risk,
            disclaimer = PORTING_DISCLAIMER,
            compatibleCount = compat,
            conflictCount = conflicts,
            missingCount = missing,
            manualCount = manual,
            findings = findings
        )
    }

    fun formatMarkdownReport(report: PortingAnalysisReport): String = buildString {
        appendLine("# XNEON FORGIX — ROM Porting Compatibility Report")
        appendLine()
        appendLine("> **${report.disclaimer}**")
        appendLine()
        appendLine("- **Source**: ${report.sourceLabel}")
        appendLine("- **Target**: ${report.targetLabel}")
        appendLine("- **Estimated Risk Classification**: **${report.overallRisk}**")
        appendLine("- **Summary**: ${report.compatibleCount} Compatible | ${report.conflictCount} Conflict(s) | ${report.missingCount} Missing Dep(s) | ${report.manualCount} Manual Investigation")
        appendLine()
        report.findings.forEach { f ->
            appendLine("## [${f.status.label}] ${f.category}")
            appendLine("- **Source**: `${f.sourceValue}`")
            appendLine("- **Target**: `${f.targetValue}`")
            appendLine("- **Analysis**: ${f.summary}")
            appendLine("- **Action**: ${f.actionRequired}")
            appendLine()
        }
    }
}
