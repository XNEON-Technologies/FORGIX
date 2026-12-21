package com.xneon.forgix.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.xneon.forgix.core.model.FormatCategory
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.RecentFileRecord
import com.xneon.forgix.core.model.TaskRecord
import com.xneon.forgix.core.model.TaskStatus
import com.xneon.forgix.core.model.WorkspaceRecord
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: String,
    val name: String,
    val inputLabel: String,
    val outputLocation: String?,
    val status: String,
    val bytesProcessed: Long,
    val totalBytes: Long?,
    val startedAtMillis: Long,
    val completedAtMillis: Long?,
    val errorDetails: String?,
    val resultSummary: String?
) {
    fun toDomain(): TaskRecord = TaskRecord(
        id = id,
        name = name,
        inputLabel = inputLabel,
        outputLocation = outputLocation,
        status = runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.FAILED),
        bytesProcessed = bytesProcessed,
        totalBytes = totalBytes,
        startedAtMillis = startedAtMillis,
        completedAtMillis = completedAtMillis,
        errorDetails = errorDetails,
        resultSummary = resultSummary
    )

    companion object {
        fun fromDomain(record: TaskRecord): TaskEntity = TaskEntity(
            id = record.id,
            name = record.name,
            inputLabel = record.inputLabel,
            outputLocation = record.outputLocation,
            status = record.status.name,
            bytesProcessed = record.bytesProcessed,
            totalBytes = record.totalBytes,
            startedAtMillis = record.startedAtMillis,
            completedAtMillis = record.completedAtMillis,
            errorDetails = record.errorDetails,
            resultSummary = record.resultSummary
        )
    }
}

@Entity(tableName = "recent_files")
data class RecentFileEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val extension: String,
    val sizeBytes: Long,
    val formatId: String,
    val formatName: String,
    val category: String,
    val moduleId: String?,
    val lastOpenedMillis: Long,
    val lastSha256: String?
) {
    fun toDomain(): RecentFileRecord = RecentFileRecord(
        uriString = uriString,
        displayName = displayName,
        extension = extension,
        sizeBytes = sizeBytes,
        formatId = formatId,
        formatName = formatName,
        category = runCatching { FormatCategory.valueOf(category) }.getOrDefault(FormatCategory.UNKNOWN),
        moduleId = moduleId?.let { runCatching { ModuleId.valueOf(it) }.getOrNull() },
        lastOpenedMillis = lastOpenedMillis,
        lastSha256 = lastSha256
    )

    companion object {
        fun fromDomain(record: RecentFileRecord): RecentFileEntity = RecentFileEntity(
            uriString = record.uriString,
            displayName = record.displayName,
            extension = record.extension,
            sizeBytes = record.sizeBytes,
            formatId = record.formatId,
            formatName = record.formatName,
            category = record.category.name,
            moduleId = record.moduleId?.name,
            lastOpenedMillis = record.lastOpenedMillis,
            lastSha256 = record.lastSha256
        )
    }
}

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val treeUriString: String,
    val treeDisplayLabel: String,
    val createdAtMillis: Long,
    val lastOpenedMillis: Long
) {
    fun toDomain(): WorkspaceRecord = WorkspaceRecord(
        id = id,
        name = name,
        description = description,
        treeUriString = treeUriString,
        treeDisplayLabel = treeDisplayLabel,
        createdAtMillis = createdAtMillis,
        lastOpenedMillis = lastOpenedMillis
    )

    companion object {
        fun fromDomain(record: WorkspaceRecord): WorkspaceEntity = WorkspaceEntity(
            id = record.id,
            name = record.name,
            description = record.description,
            treeUriString = record.treeUriString,
            treeDisplayLabel = record.treeDisplayLabel,
            createdAtMillis = record.createdAtMillis,
            lastOpenedMillis = record.lastOpenedMillis
        )
    }
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY startedAtMillis DESC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearTerminal()

    @Query("DELETE FROM tasks")
    suspend fun clearAll()

    @Query("UPDATE tasks SET status = 'CANCELLED', completedAtMillis = :now, errorDetails = 'Interrupted when application stopped.' WHERE status IN ('RUNNING', 'QUEUED')")
    suspend fun markInterruptedAsCancelled(now: Long)
}

@Dao
interface RecentFileDao {
    @Query("SELECT * FROM recent_files ORDER BY lastOpenedMillis DESC")
    fun observeAll(): Flow<List<RecentFileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(file: RecentFileEntity)

    @Query("DELETE FROM recent_files WHERE uriString NOT IN (SELECT uriString FROM recent_files ORDER BY lastOpenedMillis DESC LIMIT :keepLimit)")
    suspend fun trimToLimit(keepLimit: Int)

    @Query("UPDATE recent_files SET lastSha256 = :sha256 WHERE uriString = :uriString")
    suspend fun updateSha256(uriString: String, sha256: String)

    @Query("DELETE FROM recent_files")
    suspend fun clearAll()
}

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspaces ORDER BY lastOpenedMillis DESC")
    fun observeAll(): Flow<List<WorkspaceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(workspace: WorkspaceEntity)

    @Query("UPDATE workspaces SET lastOpenedMillis = :now WHERE id = :id")
    suspend fun touchLastOpened(id: String, now: Long)

    @Query("DELETE FROM workspaces WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [TaskEntity::class, RecentFileEntity::class, WorkspaceEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ForgixDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun recentFileDao(): RecentFileDao
    abstract fun workspaceDao(): WorkspaceDao

    companion object {
        @Volatile
        private var instance: ForgixDatabase? = null

        fun getInstance(context: Context): ForgixDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ForgixDatabase::class.java,
                    "xneon_forgix.db"
                ).build().also { instance = it }
            }
        }
    }
}
