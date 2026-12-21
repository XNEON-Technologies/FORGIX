package com.xneon.forgix

import android.app.Application
import com.xneon.forgix.core.data.TempCleanupWorker

class ForgixApplication : Application() {
    lateinit var container: ForgixContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = ForgixContainer(this)
        TempCleanupWorker.enqueueIfEnabled(this)
    }
}
