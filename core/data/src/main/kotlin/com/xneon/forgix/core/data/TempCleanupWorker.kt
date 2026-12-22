package com.xneon.forgix.core.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first

/**
 * Safe background cleanup worker for FORGIX temporary cache files.
 * Runs only when automatic temporary-file cleanup is enabled in Settings.
 */
class TempCleanupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = ForgixPreferencesRepository(applicationContext)
        val settings = prefs.settingsFlow.first()
        if (!settings.autoTempCleanup) return Result.success()

        val systemInfo = SystemInfoProvider(applicationContext)
        systemInfo.clearTempFiles()
        return Result.success()
    }

    companion object {
        private const val CLEANUP_WORK_NAME = "forgix_temp_cleanup"

        fun enqueueIfEnabled(context: Context) {
            val request = OneTimeWorkRequestBuilder<TempCleanupWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                CLEANUP_WORK_NAME,
                androidx.work.ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
