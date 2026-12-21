package com.xneon.forgix.core.data

import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.RecentFileRecord
import com.xneon.forgix.core.model.TaskRecord
import com.xneon.forgix.core.model.TaskStatus
import com.xneon.forgix.core.model.WorkspaceRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class EntityMappingTest {

    @Test
    fun taskEntityRoundTrips() {
        val original = TaskRecord(
            id = "task-1",
            name = "SHA-256 Digest",
            inputLabel = "boot.img",
            outputLocation = "Recent Files",
            status = TaskStatus.COMPLETED,
            bytesProcessed = 65536,
            totalBytes = 65536,
            startedAtMillis = 1000L,
            completedAtMillis = 2000L,
            errorDetails = null,
            resultSummary = "ok"
        )
        assertEquals(original, TaskEntity.fromDomain(original).toDomain())
    }

    @Test
    fun recentFileEntityRoundTrips() {
        val original = RecentFileRecord(
            uriString = "content://example/boot.img",
            displayName = "boot.img",
            extension = "img",
            sizeBytes = 4096L,
            formatId = "android_boot_v3",
            formatName = "Android Boot Image (boot, v3)",
            category = FormatCategory.BOOT_IMAGE,
            moduleId = ModuleId.BOOTFORGE,
            lastOpenedMillis = 12345L,
            lastSha256 = "abc123"
        )
        assertEquals(original, RecentFileEntity.fromDomain(original).toDomain())
    }

    @Test
    fun workspaceEntityRoundTrips() {
        val original = WorkspaceRecord(
            id = "ws-1",
            name = "Pixel Firmware",
            description = "Test workspace",
            treeUriString = "content://tree/1",
            treeDisplayLabel = "Firmware",
            createdAtMillis = 10L,
            lastOpenedMillis = 20L
        )
        assertEquals(original, WorkspaceEntity.fromDomain(original).toDomain())
    }
}
