package com.xneon.forgix.core.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xneon.forgix.core.model.ForgixSettings
import com.xneon.forgix.core.model.TaskRecord
import com.xneon.forgix.core.model.TaskStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class TaskExecutionContext(
    private val updateProgress: suspend (bytesProcessed: Long, totalBytes: Long?) -> Unit
) {
    suspend fun reportProgress(bytesProcessed: Long, totalBytes: Long? = null) {
        updateProgress(bytesProcessed, totalBytes)
    }
}

private class QueuedTaskRequest(
    val record: TaskRecord,
    val work: suspend (TaskExecutionContext) -> String?
)

/**
 * Unified processing task manager enforcing user concurrency limits,
 * byte-accurate progress reporting, cooperative cancellation, Room persistence,
 * and optional Android notifications.
 */
class ForgixTaskManager(
    private val context: Context,
    private val taskDao: TaskDao,
    private val preferences: ForgixPreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val queueMutex = Mutex()
    private val pendingQueue = ArrayDeque<QueuedTaskRequest>()
    private val runningIds = mutableSetOf<String>()
    private val cancelledBeforeStart = mutableSetOf<String>()

    val tasksFlow: Flow<List<TaskRecord>> = taskDao.observeAll().map { list -> list.map { it.toDomain() } }

    init {
        scope.launch {
            ensureNotificationChannel()
            taskDao.markInterruptedAsCancelled(System.currentTimeMillis())
        }
    }

    fun submit(
        name: String,
        inputLabel: String,
        outputLocation: String? = null,
        totalBytes: Long? = null,
        work: suspend (TaskExecutionContext) -> String?
    ): String {
        val id = UUID.randomUUID().toString()
        val initial = TaskRecord(
            id = id,
            name = name,
            inputLabel = inputLabel,
            outputLocation = outputLocation,
            status = TaskStatus.QUEUED,
            bytesProcessed = 0L,
            totalBytes = totalBytes,
            startedAtMillis = System.currentTimeMillis()
        )
        scope.launch {
            taskDao.upsert(TaskEntity.fromDomain(initial))
            queueMutex.withLock {
                pendingQueue.addLast(QueuedTaskRequest(initial, work))
            }
            drainQueue()
        }
        return id
    }

    fun cancel(taskId: String) {
        scope.launch {
            var removedFromQueue: TaskRecord? = null
            queueMutex.withLock {
                val iter = pendingQueue.iterator()
                while (iter.hasNext()) {
                    val req = iter.next()
                    if (req.record.id == taskId) {
                        iter.remove()
                        removedFromQueue = req.record
                        break
                    }
                }
                if (removedFromQueue == null && runningIds.contains(taskId)) {
                    cancelledBeforeStart += taskId
                }
            }
            if (removedFromQueue != null) {
                taskDao.upsert(
                    TaskEntity.fromDomain(
                        removedFromQueue!!.copy(
                            status = TaskStatus.CANCELLED,
                            completedAtMillis = System.currentTimeMillis(),
                            errorDetails = "Cancelled by user."
                        )
                    )
                )
            } else {
                activeJobs[taskId]?.cancel()
            }
        }
    }

    suspend fun clearTerminalTasks() {
        taskDao.clearTerminal()
    }

    suspend fun clearAllTasks() {
        taskDao.clearAll()
    }

    private suspend fun drainQueue() {
        val settings = preferences.settingsFlow.first()
        val maxConcurrent = settings.maxConcurrentTasks.coerceIn(1, 4)

        val toStart = mutableListOf<QueuedTaskRequest>()
        queueMutex.withLock {
            while (runningIds.size < maxConcurrent && pendingQueue.isNotEmpty()) {
                val next = pendingQueue.removeFirst()
                runningIds += next.record.id
                toStart += next
            }
        }

        for (request in toStart) {
            launchTask(request, settings)
        }
    }

    private fun launchTask(request: QueuedTaskRequest, initialSettings: ForgixSettings) {
        val id = request.record.id
        val job = scope.launch {
            var current = request.record.copy(
                status = TaskStatus.RUNNING,
                startedAtMillis = System.currentTimeMillis()
            )
            taskDao.upsert(TaskEntity.fromDomain(current))
            if (initialSettings.processingNotifications && initialSettings.notifyLongRunning) {
                postNotification(id.hashCode(), current.name, "Running: ${current.inputLabel}", ongoing = true)
            }

            try {
                var lastDbProgressMillis = 0L
                var lastDbBytes = 0L
                val execCtx = TaskExecutionContext { bytes, total ->
                    val effectiveTotal = total ?: current.totalBytes
                    val minByteStep = if ((effectiveTotal ?: 0L) >= 8L * 1024L * 1024L) 512L * 1024L else 64L * 1024L
                    current = current.copy(
                        bytesProcessed = bytes,
                        totalBytes = effectiveTotal
                    )
                    val now = android.os.SystemClock.elapsedRealtime()
                    val reachedEnd = effectiveTotal != null && bytes >= effectiveTotal
                    if (reachedEnd || (now - lastDbProgressMillis >= 250L && bytes - lastDbBytes >= minByteStep)) {
                        lastDbProgressMillis = now
                        lastDbBytes = bytes
                        taskDao.upsert(TaskEntity.fromDomain(current))
                    }
                }
                val summary = request.work(execCtx)
                ForgixDiagnosticsLog.info("Task", "Completed '${current.name}'")
                val finished = current.copy(
                    status = TaskStatus.COMPLETED,
                    bytesProcessed = current.totalBytes ?: current.bytesProcessed,
                    completedAtMillis = System.currentTimeMillis(),
                    resultSummary = summary
                )
                taskDao.upsert(TaskEntity.fromDomain(finished))
                val latestSettings = preferences.settingsFlow.first()
                if (latestSettings.processingNotifications && latestSettings.notifyOnCompletion) {
                    postNotification(
                        id.hashCode(),
                        "${finished.name} completed",
                        summary ?: finished.inputLabel,
                        ongoing = false
                    )
                } else {
                    cancelNotification(id.hashCode())
                }
            } catch (_: CancellationException) {
                val cancelled = current.copy(
                    status = TaskStatus.CANCELLED,
                    completedAtMillis = System.currentTimeMillis(),
                    errorDetails = "Cancelled by user."
                )
                taskDao.upsert(TaskEntity.fromDomain(cancelled))
                cancelNotification(id.hashCode())
            } catch (t: Throwable) {
                ForgixDiagnosticsLog.error("Task", "Failed '${current.name}'", t)
                val failed = current.copy(
                    status = TaskStatus.FAILED,
                    completedAtMillis = System.currentTimeMillis(),
                    errorDetails = t.message ?: t::class.java.simpleName
                )
                taskDao.upsert(TaskEntity.fromDomain(failed))
                val latestSettings = preferences.settingsFlow.first()
                if (latestSettings.processingNotifications && latestSettings.notifyOnFailure) {
                    postNotification(
                        id.hashCode(),
                        "${failed.name} failed",
                        failed.errorDetails ?: failed.inputLabel,
                        ongoing = false
                    )
                } else {
                    cancelNotification(id.hashCode())
                }
            } finally {
                activeJobs.remove(id)
                queueMutex.withLock {
                    runningIds.remove(id)
                    cancelledBeforeStart.remove(id)
                }
                drainQueue()
            }
        }
        activeJobs[id] = job
        scope.launch {
            val shouldCancel = queueMutex.withLock { cancelledBeforeStart.remove(id) }
            if (shouldCancel) job.cancel()
        }
    }

    private fun ensureNotificationChannel() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Processing Tasks",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Progress, completion, and failure alerts for XNEON FORGIX tasks."
        }
        manager.createNotificationChannel(channel)
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun postNotification(notificationId: Int, title: String, text: String, ongoing: Boolean) {
        if (!canPostNotifications()) return
        try {
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .build()
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Ignored safely if user revokes permission mid-flight.
        }
    }

    private fun cancelNotification(notificationId: Int) {
        NotificationManagerCompat.from(context).cancel(notificationId)
    }

    companion object {
        const val CHANNEL_ID = "forgix_processing_tasks"
    }
}
