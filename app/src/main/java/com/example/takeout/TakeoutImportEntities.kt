package com.example.takeout

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

object TakeoutJobStatus {
    const val IDLE = "IDLE"
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val CANCELLED = "CANCELLED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
}

object TakeoutJobPhase {
    const val IDLE = "Idle"
    const val SCANNING_SIDECARS = "Scanning sidecars"
    const val IMPORTING_MEDIA = "Importing media"
    const val DONE = "Completed"
}

object TakeoutEntryStatus {
    const val IMPORTED = "IMPORTED"
    const val SKIPPED_DUPLICATE = "SKIPPED_DUPLICATE"
    const val FAILED = "FAILED"
}

/**
 * Single active/latest Google Takeout import job record enabling pause/resume across
 * app restarts and persistent progress reporting.
 */
@Entity(tableName = "takeout_import_jobs")
data class TakeoutImportJobEntity(
    @PrimaryKey val jobId: String,
    val status: String = TakeoutJobStatus.IDLE,
    val phase: String = TakeoutJobPhase.IDLE,
    val sourcesJson: String = "[]",
    val totalEntriesDiscovered: Int = 0,
    val sidecarsMatched: Int = 0,
    val importedCount: Int = 0,
    val duplicatesSkipped: Int = 0,
    val failedCount: Int = 0,
    val bytesImported: Long = 0L,
    val currentItemName: String? = null,
    val lastError: String? = null,
    val startedAt: Long = 0L,
    val updatedAt: Long = 0L,
    val completedAt: Long = 0L,
    val queueForCloudBackup: Boolean = false,
    val photosImported: Int = 0,
    val videosImported: Int = 0,
    val albumsCreated: Int = 0,
    val totalArchives: Int = 0,
    val currentArchiveIndex: Int = 0
)

/**
 * Per-entry ledger row for resumability, SHA-256 duplicate deduplication, and the import report.
 */
@Entity(
    tableName = "takeout_import_entries",
    indices = [
        Index(value = ["jobId", "status"]),
        Index(value = ["sha256Hash"])
    ]
)
data class TakeoutImportEntryEntity(
    @PrimaryKey val entryKey: String,
    val jobId: String,
    val sourceUri: String,
    val entryPath: String,
    val displayName: String,
    val status: String,
    val sha256Hash: String = "",
    val albumName: String? = null,
    val sidecarMatched: Boolean = false,
    val errorMessage: String? = null,
    val updatedAt: Long = 0L
)

@Dao
interface TakeoutImportDao {

    @Query("SELECT * FROM takeout_import_jobs ORDER BY updatedAt DESC LIMIT 1")
    fun observeLatestJob(): Flow<TakeoutImportJobEntity?>

    @Query("SELECT * FROM takeout_import_jobs WHERE jobId = :jobId LIMIT 1")
    suspend fun getJob(jobId: String): TakeoutImportJobEntity?

    @Query("SELECT * FROM takeout_import_jobs ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestJob(): TakeoutImportJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJob(job: TakeoutImportJobEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entry: TakeoutImportEntryEntity)

    @Query("SELECT * FROM takeout_import_entries WHERE jobId = :jobId ORDER BY updatedAt DESC LIMIT :limit")
    fun observeEntriesForJob(jobId: String, limit: Int = 500): Flow<List<TakeoutImportEntryEntity>>

    @Query("SELECT entryKey FROM takeout_import_entries WHERE jobId = :jobId AND status IN ('IMPORTED', 'SKIPPED_DUPLICATE')")
    suspend fun getCompletedEntryKeys(jobId: String): List<String>

    @Query("SELECT COUNT(*) FROM takeout_import_entries WHERE jobId = :jobId AND status = :status")
    suspend fun countByStatus(jobId: String, status: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM takeout_import_entries WHERE sha256Hash != '' AND sha256Hash = :sha256 AND status = 'IMPORTED')")
    suspend fun hasImportedHash(sha256: String): Boolean

    @Query("DELETE FROM takeout_import_entries WHERE jobId = :jobId AND status = 'FAILED'")
    suspend fun clearFailedEntries(jobId: String)

    @Query("DELETE FROM takeout_import_entries WHERE jobId = :jobId")
    suspend fun clearEntriesForJob(jobId: String)

    @Query("DELETE FROM takeout_import_jobs WHERE jobId = :jobId")
    suspend fun deleteJob(jobId: String)
}
