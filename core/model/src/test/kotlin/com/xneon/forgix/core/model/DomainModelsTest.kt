package com.xneon.forgix.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DomainModelsTest {

    @Test
    fun taskProgressFractionIsExactOrNull() {
        val unknown = TaskRecord(
            id = "1",
            name = "Hash",
            inputLabel = "boot.img",
            outputLocation = null,
            status = TaskStatus.RUNNING,
            bytesProcessed = 512,
            totalBytes = null,
            startedAtMillis = 1000L
        )
        assertNull(unknown.progressFraction)

        val halfway = unknown.copy(bytesProcessed = 500, totalBytes = 1000)
        assertEquals(0.5f, halfway.progressFraction!!, 0.0001f)

        val clamped = unknown.copy(bytesProcessed = 1200, totalBytes = 1000)
        assertEquals(1.0f, clamped.progressFraction!!, 0.0001f)
    }

    @Test
    fun moduleAndSettingsLookupsMatchRouteKeys() {
        assertEquals(ModuleId.BOOTFORGE, ModuleId.fromRouteKey("bootforge"))
        assertEquals(ModuleId.FIRMWAREFORGE, ModuleId.fromRouteKey("FIRMWAREFORGE"))
        assertNull(ModuleId.fromRouteKey("nonexistent"))

        assertEquals(SettingsSection.APPEARANCE, SettingsSection.fromKey("appearance"))
        assertEquals(SettingsSection.PRIVACY_SECURITY, SettingsSection.fromKey("privacy"))
        assertNull(SettingsSection.fromKey("unknown"))
    }
}
