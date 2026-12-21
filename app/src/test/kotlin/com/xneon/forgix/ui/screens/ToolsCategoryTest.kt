package com.xneon.forgix.ui.screens

import com.xneon.forgix.core.engine.ModuleRegistry
import com.xneon.forgix.core.model.ModuleId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsCategoryTest {

    @Test
    fun allNineModulesAreMappedExactlyOnceAcrossCategories() {
        val allCategorized = ToolCategory.entries.flatMap { it.moduleIds }
        assertEquals(ModuleId.entries.size, allCategorized.size)
        assertEquals(ModuleId.entries.toSet(), allCategorized.toSet())
        assertEquals(ModuleRegistry.modules.size, allCategorized.toSet().size)
    }

    @Test
    fun requiredCategoryAssignmentsMatchSpecification() {
        assertEquals(listOf(ModuleId.BOOTFORGE), ToolCategory.BOOT_AND_RECOVERY.moduleIds)
        assertEquals(listOf(ModuleId.IMAGEFORGE, ModuleId.PARTITIONFORGE), ToolCategory.PARTITION_AND_IMAGE.moduleIds)
        assertEquals(listOf(ModuleId.PAYLOADFORGE, ModuleId.ROMWORKSPACE), ToolCategory.OTA_AND_ROM.moduleIds)
        assertEquals(listOf(ModuleId.FIRMWAREFORGE), ToolCategory.FIRMWARE.moduleIds)
        assertEquals(listOf(ModuleId.ARCHIVEFORGE), ToolCategory.ARCHIVE.moduleIds)
        assertEquals(listOf(ModuleId.DROIDDOCTOR), ToolCategory.DIAGNOSTICS.moduleIds)
        assertEquals(listOf(ModuleId.DROIDTERMINAL), ToolCategory.DEVELOPER_UTILITIES.moduleIds)
        assertTrue(ToolCategory.entries.all { it.title.isNotBlank() && it.chipLabel.isNotBlank() })
    }
}
