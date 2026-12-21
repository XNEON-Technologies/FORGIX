package com.xneon.forgix

import android.content.Context
import com.xneon.forgix.core.data.ForgixDatabase
import com.xneon.forgix.core.data.ForgixPreferencesRepository
import com.xneon.forgix.core.data.ForgixTaskManager
import com.xneon.forgix.core.data.SafFileRepository
import com.xneon.forgix.core.data.SystemInfoProvider

class ForgixContainer(context: Context) {
    private val appContext = context.applicationContext
    val database: ForgixDatabase = ForgixDatabase.getInstance(appContext)
    val preferences: ForgixPreferencesRepository = ForgixPreferencesRepository(appContext)
    val taskManager: ForgixTaskManager = ForgixTaskManager(appContext, database.taskDao(), preferences)
    val fileRepository: SafFileRepository = SafFileRepository(appContext)
    val systemInfo: SystemInfoProvider = SystemInfoProvider(appContext)
}
