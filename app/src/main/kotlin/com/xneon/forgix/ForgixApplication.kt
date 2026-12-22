package com.xneon.forgix

import android.app.Application
import com.xneon.forgix.core.data.TempCleanupWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ForgixApplication : Application() {
    lateinit var container: ForgixContainer
        private set

    private val appInitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = ForgixContainer(this)
        appInitScope.launch {
            TempCleanupWorker.enqueueIfEnabled(this@ForgixApplication)
        }
    }
}
