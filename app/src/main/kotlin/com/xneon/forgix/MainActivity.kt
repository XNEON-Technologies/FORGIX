package com.xneon.forgix

import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.xneon.forgix.core.data.ForgixDiagnosticsLog
import com.xneon.forgix.core.designsystem.ForgixFrameDiagnostics
import com.xneon.forgix.core.designsystem.ForgixTheme
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.ThemeMode
import com.xneon.forgix.ui.ForgixAppRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var initialSettings by mutableStateOf<ForgixSettings?>(null)
    private var frameListener: Window.OnFrameMetricsAvailableListener? = null
    private var frameThread: HandlerThread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        val container = (application as ForgixApplication).container
        splashScreen.setKeepOnScreenCondition { initialSettings == null }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { container.preferences.settingsFlow.first() }
                    .onFailure { err ->
                        ForgixDiagnosticsLog.warn("Startup", "Failed reading initial preferences; using defaults", err)
                    }
                    .getOrDefault(ForgixSettings())
            }
            initialSettings = loaded
        }

        enableEdgeToEdge()
        attachFrameMetricsMonitor()

        setContent {
            val loadedInitial = initialSettings ?: return@setContent
            val settings by container.preferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = loadedInitial
            )
            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = androidx.activity.SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                        detectDarkMode = { darkTheme }
                    ),
                    navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                        detectDarkMode = { darkTheme }
                    )
                )
            }

            ForgixTheme(settings = settings) {
                ForgixAppRoot(
                    container = container,
                    initialSettings = loadedInitial
                )
            }
        }
    }

    override fun onDestroy() {
        frameListener?.let { listener ->
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
        }
        frameListener = null
        frameThread?.quitSafely()
        frameThread = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun attachFrameMetricsMonitor() {
        val hz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.refreshRate ?: 60f
        } else {
            windowManager?.defaultDisplay?.refreshRate ?: 60f
        }
        ForgixFrameDiagnostics.updateRefreshRate(hz)

        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            ForgixFrameDiagnostics.recordFrame(duration)
        }
        frameListener = listener
        val thread = HandlerThread("ForgixFrameMetrics", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        frameThread = thread
        runCatching {
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        }.onFailure { err ->
            ForgixDiagnosticsLog.warn("FrameMetrics", "Could not attach frame metrics monitor", err)
        }
    }
}
