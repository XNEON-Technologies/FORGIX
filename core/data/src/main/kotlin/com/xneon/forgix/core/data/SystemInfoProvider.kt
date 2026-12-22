package com.xneon.forgix.core.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.xneon.forgix.core.model.StorageSnapshot
import com.xneon.forgix.core.model.SystemSnapshot
import java.io.File

/**
 * Provides device and storage details strictly through supported Android APIs.
 */
class SystemInfoProvider(private val context: Context) {

    fun collectSystemSnapshot(): SystemSnapshot {
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val statFs = StatFs(Environment.getDataDirectory().path)
        val abis = Build.SUPPORTED_ABIS.toList()

        return SystemSnapshot(
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            apiLevel = Build.VERSION.SDK_INT,
            securityPatch = Build.VERSION.SECURITY_PATCH?.takeIf { it.isNotBlank() },
            primaryAbi = abis.firstOrNull() ?: "Unknown",
            supportedAbis = abis,
            manufacturer = Build.MANUFACTURER ?: "Unknown",
            model = Build.MODEL ?: "Unknown",
            deviceCodename = Build.DEVICE ?: "Unknown",
            hardware = Build.HARDWARE ?: "Unknown",
            totalRamBytes = memoryInfo.totalMem,
            availableRamBytes = memoryInfo.availMem,
            totalStorageBytes = statFs.totalBytes,
            availableStorageBytes = statFs.availableBytes,
            appVersionName = packageInfo.versionName ?: "0.1.0-alpha",
            appVersionCode = versionCode
        )
    }

    fun tempWorkspaceDir(): File {
        return File(context.cacheDir, "forgix_temp").apply { mkdirs() }
    }

    fun hasEnoughStorage(requiredBytes: Long, safetyMarginBytes: Long = 16L * 1024L * 1024L): Boolean {
        val avail = runCatching { StatFs(Environment.getDataDirectory().path).availableBytes }.getOrDefault(0L)
        return avail >= requiredBytes.coerceAtLeast(0L) + safetyMarginBytes
    }

    fun collectStorageSnapshot(persistedTreeGrants: Int): StorageSnapshot {
        val statFs = StatFs(Environment.getDataDirectory().path)
        val tempDir = tempWorkspaceDir()
        return StorageSnapshot(
            appFilesBytes = directorySize(context.filesDir),
            cacheBytes = directorySize(context.cacheDir),
            tempBytes = directorySize(tempDir),
            deviceTotalBytes = statFs.totalBytes,
            deviceAvailableBytes = statFs.availableBytes,
            persistedTreeGrants = persistedTreeGrants
        )
    }

    fun clearCache(): Long {
        val before = directorySize(context.cacheDir)
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        tempWorkspaceDir()
        return before
    }

    fun clearTempFiles(): Long {
        val tempDir = tempWorkspaceDir()
        val before = directorySize(tempDir)
        tempDir.listFiles()?.forEach { it.deleteRecursively() }
        return before
    }

    private fun directorySize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
