package com.example.takeout

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.MediaAlbumLinkDao
import com.example.database.MediaAlbumLinkEntity
import com.example.database.PendingUploadDao
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumDao
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

enum class TakeoutSourceKind {
    ZIP,
    FOLDER
}

data class TakeoutImportSource(
    val uriString: String,
    val displayName: String,
    val kind: TakeoutSourceKind,
    val sizeBytes: Long = 0L
) {
    companion object {
        fun encodeList(sources: List<TakeoutImportSource>): String {
            val arr = JSONArray()
            for (s in sources) {
                arr.put(
                    JSONObject().apply {
                        put("uri", s.uriString)
                        put("name", s.displayName)
                        put("kind", s.kind.name)
                        if (s.sizeBytes > 0L) put("size", s.sizeBytes)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeList(json: String): List<TakeoutImportSource> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                val out = ArrayList<TakeoutImportSource>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val uri = obj.optString("uri").trim()
                    if (uri.isEmpty()) continue
                    val name = obj.optString("name").ifBlank { uri.substringAfterLast('/') }
                    val kind = runCatching {
                        TakeoutSourceKind.valueOf(obj.optString("kind"))
                    }.getOrDefault(TakeoutSourceKind.ZIP)
                    val size = obj.optLong("size", 0L).coerceAtLeast(0L)
                    out.add(TakeoutImportSource(uri, name, kind, size))
                }
                out
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Resumable, streamed, battery- and storage-aware Google Takeout importer.
 *
 * - Pass 1 streams ONLY `.json` sidecars across all selected ZIPs/folders to build a global
 *   [TakeoutSidecarIndex] so sidecars split across different ZIPs still match.
 * - Pass 2 streams each media file once into a staging file while computing SHA-256 on the fly,
 *   skips duplicates across existing TeleVault files / pending uploads / prior imports,
 *   restores dates/GPS/description on the imported copy, creates/reuses album records, and inserts
 *   local `CloudFileEntity` rows (`telegramChannelId = 0L`, `syncStatus = PENDING`).
 * - Source ZIPs and folders are opened strictly read-only (`openInputStream`) and NEVER modified.
 */
@HiltWorker
class TakeoutImportWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val takeoutImportDao: TakeoutImportDao,
    private val cloudFileDao: CloudFileDao,
    private val pendingUploadDao: PendingUploadDao,
    private val photoAlbumDao: PhotoAlbumDao,
    private val mediaAlbumLinkDao: MediaAlbumLinkDao
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val requestedJobId = inputData.getString(KEY_JOB_ID)
        val job = (if (!requestedJobId.isNullOrBlank()) takeoutImportDao.getJob(requestedJobId) else null)
            ?: takeoutImportDao.getLatestJob()
            ?: return@withContext Result.success()

        val sources = TakeoutImportSource.decodeList(job.sourcesJson)
        if (sources.isEmpty()) {
            takeoutImportDao.upsertJob(
                job.copy(
                    status = TakeoutJobStatus.FAILED,
                    phase = TakeoutJobPhase.IDLE,
                    lastError = "No Google Takeout ZIPs or folders selected.",
                    updatedAt = System.currentTimeMillis()
                )
            )
            return@withContext Result.failure()
        }

        val rootDir = File(applicationContext.filesDir, "takeout_imports")
        val stagingDir = File(rootDir, ".staging").apply { mkdirs() }
        val mediaDir = File(rootDir, "media").apply { mkdirs() }

        val startedAt = if (job.startedAt > 0L) job.startedAt else System.currentTimeMillis()
        var currentJob = job.copy(
            status = TakeoutJobStatus.RUNNING,
            phase = TakeoutJobPhase.SCANNING_SIDECARS,
            lastError = null,
            startedAt = startedAt,
            updatedAt = System.currentTimeMillis()
        )
        takeoutImportDao.upsertJob(currentJob)

        ensureNotificationChannel()
        runCatching {
            setForeground(createForegroundInfo(TakeoutJobPhase.SCANNING_SIDECARS, 0, 0, 0, 0, "Preparing import…"))
        }

        try {
            if (!hasSafeFreeStorage()) {
                takeoutImportDao.upsertJob(
                    currentJob.copy(
                        status = TakeoutJobStatus.PAUSED,
                        lastError = "Low storage: free at least 100 MB before importing.",
                        currentItemName = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                return@withContext Result.retry()
            }

            // Pass 1: Stream ONLY small JSON sidecars across ALL selected sources (supports split ZIPs
            // and folders containing either extracted files or nested .zip archives).
            val sidecarIndex = TakeoutSidecarIndex()
            var totalMediaCount = 0
            var totalArchives = 0
            var scanArchiveIndex = 0

            for (source in sources) {
                coroutineContext.ensureActive()
                currentJob = currentJob.copy(
                    currentItemName = "Scanning ${source.displayName}",
                    updatedAt = System.currentTimeMillis()
                )
                takeoutImportDao.upsertJob(currentJob)

                when (source.kind) {
                    TakeoutSourceKind.ZIP -> {
                        totalArchives++
                        scanArchiveIndex++
                        currentJob = currentJob.copy(
                            totalArchives = totalArchives,
                            currentArchiveIndex = scanArchiveIndex,
                            updatedAt = System.currentTimeMillis()
                        )
                        takeoutImportDao.upsertJob(currentJob)
                        runCatching {
                            setForeground(
                                createForegroundInfo(
                                    TakeoutJobPhase.SCANNING_SIDECARS,
                                    0,
                                    0,
                                    scanArchiveIndex,
                                    totalArchives,
                                    source.displayName
                                )
                            )
                        }
                        scanZipSidecarsAndCount(Uri.parse(source.uriString), stagingDir, sidecarIndex) {
                            totalMediaCount++
                        }
                    }
                    TakeoutSourceKind.FOLDER -> {
                        scanFolderSidecarsAndCount(
                            treeUri = Uri.parse(source.uriString),
                            stagingDir = stagingDir,
                            index = sidecarIndex,
                            onNestedZipFound = { zipName ->
                                totalArchives++
                                scanArchiveIndex++
                                currentJob = currentJob.copy(
                                    totalArchives = totalArchives,
                                    currentArchiveIndex = scanArchiveIndex,
                                    currentItemName = "Scanning $zipName",
                                    updatedAt = System.currentTimeMillis()
                                )
                                takeoutImportDao.upsertJob(currentJob)
                            },
                            onMediaFound = { totalMediaCount++ }
                        )
                    }
                }
            }

            // Load already-completed entry keys so interrupted imports resume cleanly without re-reading work.
            val completedKeys = takeoutImportDao.getCompletedEntryKeys(job.jobId).toHashSet()
            var importedCount = takeoutImportDao.countByStatus(job.jobId, TakeoutEntryStatus.IMPORTED)
            var duplicatesSkipped = takeoutImportDao.countByStatus(job.jobId, TakeoutEntryStatus.SKIPPED_DUPLICATE)
            var failedCount = takeoutImportDao.countByStatus(job.jobId, TakeoutEntryStatus.FAILED)
            var sidecarsMatched = job.sidecarsMatched
            var bytesImported = job.bytesImported
            var photosImported = job.photosImported
            var videosImported = job.videosImported
            var albumsCreated = job.albumsCreated
            var currentArchiveIndex = 0

            // Cache existing albums by lowercased name to avoid duplicate albums on reruns.
            val albumsByNameLower = HashMap<String, PhotoAlbumEntity>()
            for (album in photoAlbumDao.getAllAlbums()) {
                albumsByNameLower[album.name.trim().lowercase(Locale.ROOT)] = album
            }

            suspend fun ensureAlbum(albumName: String?, fallbackTimestampMs: Long): PhotoAlbumEntity? {
                val trimmed = albumName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                if (TakeoutSidecarMatcher.isIgnoredAlbumFolder(trimmed)) return null
                val keyLower = trimmed.lowercase(Locale.ROOT)
                albumsByNameLower[keyLower]?.let { return it }
                val created = PhotoAlbumEntity(
                    albumId = "takeout_album_${keyLower.hashCode().toUInt()}",
                    name = trimmed,
                    coverFileId = null,
                    createdAt = fallbackTimestampMs
                )
                photoAlbumDao.upsert(created)
                albumsByNameLower[keyLower] = created
                albumsCreated++
                return created
            }

            currentJob = currentJob.copy(
                phase = TakeoutJobPhase.IMPORTING_MEDIA,
                totalEntriesDiscovered = totalMediaCount,
                importedCount = importedCount,
                duplicatesSkipped = duplicatesSkipped,
                failedCount = failedCount,
                photosImported = photosImported,
                videosImported = videosImported,
                albumsCreated = albumsCreated,
                totalArchives = totalArchives,
                currentArchiveIndex = 0,
                updatedAt = System.currentTimeMillis()
            )
            takeoutImportDao.upsertJob(currentJob)

            var updatesSinceFlush = 0
            val flushProgress: suspend (String?) -> Unit = { activeName ->
                currentJob = currentJob.copy(
                    totalEntriesDiscovered = totalMediaCount,
                    sidecarsMatched = sidecarsMatched,
                    importedCount = importedCount,
                    duplicatesSkipped = duplicatesSkipped,
                    failedCount = failedCount,
                    bytesImported = bytesImported,
                    photosImported = photosImported,
                    videosImported = videosImported,
                    albumsCreated = albumsCreated,
                    totalArchives = totalArchives,
                    currentArchiveIndex = currentArchiveIndex,
                    currentItemName = activeName,
                    updatedAt = System.currentTimeMillis()
                )
                takeoutImportDao.upsertJob(currentJob)
                val processedNow = importedCount + duplicatesSkipped + failedCount
                runCatching {
                    setForeground(
                        createForegroundInfo(
                            phase = TakeoutJobPhase.IMPORTING_MEDIA,
                            processed = processedNow,
                            total = maxOf(totalMediaCount, processedNow),
                            archiveIndex = currentArchiveIndex,
                            totalArchives = totalArchives,
                            itemName = activeName ?: "Importing…"
                        )
                    )
                }
            }

            val recordSecurityFailure: suspend (String, String, String) -> Unit = { sourceUri, entryPath, reason ->
                val entryKey = "${job.jobId}|$sourceUri|$entryPath"
                if (entryKey !in completedKeys) {
                    failedCount++
                    Log.w(TAG, "Blocked unsafe ZIP entry $entryPath: $reason")
                    takeoutImportDao.upsertEntry(
                        TakeoutImportEntryEntity(
                            entryKey = entryKey,
                            jobId = job.jobId,
                            sourceUri = sourceUri,
                            entryPath = entryPath,
                            displayName = TakeoutSidecarMatcher.leafName(entryPath).ifBlank { entryPath },
                            status = TakeoutEntryStatus.FAILED,
                            errorMessage = reason.take(180),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    updatesSinceFlush++
                    if (updatesSinceFlush >= PROGRESS_FLUSH_INTERVAL) {
                        updatesSinceFlush = 0
                        flushProgress(TakeoutSidecarMatcher.leafName(entryPath))
                    }
                }
            }

            // Pass 2: Stream media files one by one, deduplicate by SHA-256, preserve ALL album links,
            // restore dates/GPS/description, and queue for cloud backup ONLY if opted in.
            val processStream: suspend (sourceUri: String, entryPath: String, streamProvider: () -> InputStream?) -> Unit =
                process@{ sourceUri, entryPath, openStream ->
                    coroutineContext.ensureActive()
                    val entryKey = "${job.jobId}|$sourceUri|$entryPath"
                    if (entryKey in completedKeys) return@process

                    if (!hasSafeFreeStorage()) {
                        takeoutImportDao.upsertJob(
                            currentJob.copy(
                                status = TakeoutJobStatus.PAUSED,
                                importedCount = importedCount,
                                duplicatesSkipped = duplicatesSkipped,
                                failedCount = failedCount,
                                sidecarsMatched = sidecarsMatched,
                                bytesImported = bytesImported,
                                photosImported = photosImported,
                                videosImported = videosImported,
                                albumsCreated = albumsCreated,
                                totalArchives = totalArchives,
                                currentArchiveIndex = currentArchiveIndex,
                                currentItemName = null,
                                lastError = "Paused: low device storage (< 100 MB free).",
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        throw LowStoragePauseException()
                    }

                    val lookupPath = entryPath.substringAfter("!/", entryPath)
                    val leafName = TakeoutSidecarMatcher.leafName(lookupPath)
                    val safeName = TakeoutSidecarMatcher.sanitizeFileName(leafName)
                    val mimeType = TakeoutSidecarMatcher.inferMimeType(leafName)
                    val isVideo = TakeoutSidecarMatcher.isVideoEntry(leafName)
                    val sidecar = sidecarIndex.findForMedia(lookupPath)
                    val albumName = sidecarIndex.resolveAlbumName(lookupPath)
                    val stagingFile = File(stagingDir, "stage_${UUID.randomUUID()}.tmp")

                    try {
                        val stream = openStream()
                            ?: throw IllegalStateException("Unable to open stream for $leafName")
                        val (fileSize, sha256) = streamToFileWithSha256(stream, stagingFile)
                        if (fileSize <= 0L) {
                            stagingFile.delete()
                            throw IllegalStateException("Empty media entry")
                        }

                        // Deduplicate strictly by SHA-256 content hash across cloud/local DB, pending uploads,
                        // and prior imports while preserving ALL album associations discovered across folders.
                        val existingFile = cloudFileDao.findBySha256AnyChannel(sha256)
                            ?: cloudFileDao.getFileById("takeout_${sha256.take(24)}")
                        val isDuplicate = existingFile != null ||
                            pendingUploadDao.findBySha256(sha256) != null ||
                            takeoutImportDao.hasImportedHash(sha256)

                        if (isDuplicate) {
                            stagingFile.delete()
                            if (existingFile != null && !albumName.isNullOrBlank()) {
                                val albumEntity = ensureAlbum(albumName, existingFile.uploadTimestamp)
                                if (albumEntity != null) {
                                    mediaAlbumLinkDao.insertIgnore(
                                        MediaAlbumLinkEntity(
                                            albumId = albumEntity.albumId,
                                            cloudFileInternalId = existingFile.internalId,
                                            albumName = albumEntity.name
                                        )
                                    )
                                    if (existingFile.albumId == null) {
                                        cloudFileDao.upsert(existingFile.copy(albumId = albumEntity.albumId))
                                    }
                                    if (albumEntity.coverFileId == null) {
                                        val updatedAlbum = albumEntity.copy(coverFileId = existingFile.internalId)
                                        photoAlbumDao.upsert(updatedAlbum)
                                        albumsByNameLower[albumEntity.name.trim().lowercase(Locale.ROOT)] = updatedAlbum
                                    }
                                }
                            }
                            duplicatesSkipped++
                            completedKeys.add(entryKey)
                            takeoutImportDao.upsertEntry(
                                TakeoutImportEntryEntity(
                                    entryKey = entryKey,
                                    jobId = job.jobId,
                                    sourceUri = sourceUri,
                                    entryPath = entryPath,
                                    displayName = leafName,
                                    status = TakeoutEntryStatus.SKIPPED_DUPLICATE,
                                    sha256Hash = sha256,
                                    albumName = albumName,
                                    sidecarMatched = sidecar != null,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                        } else {
                            val destFile = resolveUniqueDestFile(mediaDir, "${sha256.take(12)}_$safeName")
                            val moved = stagingFile.renameTo(destFile)
                            if (!moved) {
                                stagingFile.copyTo(destFile, overwrite = false)
                                stagingFile.delete()
                            }

                            TakeoutMetadataWriter.applyMetadata(destFile, leafName, sidecar)
                            val width: Int
                            val height: Int
                            val durationSeconds: Int
                            if (isVideo) {
                                val videoMeta = TakeoutMetadataWriter.readVideoMetadata(destFile, mimeType)
                                width = videoMeta.first
                                height = videoMeta.second
                                durationSeconds = videoMeta.third
                            } else {
                                val dims = TakeoutMetadataWriter.readImageDimensions(destFile, mimeType)
                                width = dims.first
                                height = dims.second
                                durationSeconds = 0
                            }

                            val effectiveTimestampMs = sidecar?.takenTimestampMs
                                ?: TakeoutMetadataWriter.readExistingExifTimestampMs(destFile, mimeType)
                                ?: TakeoutMetadataWriter.readVideoTimestampMs(destFile, mimeType)
                                ?: TakeoutSidecarMatcher.parseFilenameTimestampMs(leafName)
                                ?: System.currentTimeMillis()

                            val albumEntity = ensureAlbum(albumName, effectiveTimestampMs)
                            val cloudInternalId = "takeout_${sha256.take(24)}"
                            val relativePath = albumName?.let { "Takeout/$it" } ?: "Takeout"
                            val exifSummary = sidecar?.toExifSummary()

                            val fileEntity = CloudFileEntity(
                                internalId = cloudInternalId,
                                telegramChannelId = 0L,
                                telegramMessageId = 0L,
                                originalFilename = leafName,
                                mimeType = mimeType,
                                fileSize = fileSize,
                                sha256Hash = sha256,
                                uploadTimestamp = effectiveTimestampMs,
                                relativePath = relativePath,
                                albumId = albumEntity?.albumId,
                                localCachedPath = destFile.absolutePath,
                                isOfflinePinned = true,
                                mediaWidth = width,
                                mediaHeight = height,
                                durationSeconds = durationSeconds,
                                syncStatus = SyncStatus.PENDING.name,
                                isFavorite = sidecar?.favorited == true,
                                exifSummary = exifSummary
                            )
                            cloudFileDao.upsert(fileEntity)

                            if (albumEntity != null) {
                                mediaAlbumLinkDao.insertIgnore(
                                    MediaAlbumLinkEntity(
                                        albumId = albumEntity.albumId,
                                        cloudFileInternalId = cloudInternalId,
                                        albumName = albumEntity.name
                                    )
                                )
                                if (albumEntity.coverFileId == null) {
                                    val updatedAlbum = albumEntity.copy(coverFileId = cloudInternalId)
                                    photoAlbumDao.upsert(updatedAlbum)
                                    albumsByNameLower[albumEntity.name.trim().lowercase(Locale.ROOT)] = updatedAlbum
                                }
                            }

                            // Queue for cloud backup ONLY when user explicitly opted in (default: OFF).
                            if (job.queueForCloudBackup) {
                                pendingUploadDao.upsert(
                                    PendingUploadEntity(
                                        uploadId = "takeout_upload_${sha256.take(24)}",
                                        sourceUri = destFile.toURI().toString(),
                                        stagedFilePath = destFile.absolutePath,
                                        originalFilename = leafName,
                                        mimeType = mimeType,
                                        fileSize = fileSize,
                                        sha256Hash = sha256,
                                        relativePath = relativePath,
                                        albumId = albumEntity?.albumId,
                                        mediaWidth = width,
                                        mediaHeight = height,
                                        durationSeconds = durationSeconds,
                                        status = SyncStatus.PENDING.name,
                                        exifSummary = exifSummary
                                    )
                                )
                            }

                            if (sidecar != null) sidecarsMatched++
                            if (isVideo) videosImported++ else photosImported++
                            importedCount++
                            bytesImported += fileSize
                            completedKeys.add(entryKey)
                            takeoutImportDao.upsertEntry(
                                TakeoutImportEntryEntity(
                                    entryKey = entryKey,
                                    jobId = job.jobId,
                                    sourceUri = sourceUri,
                                    entryPath = entryPath,
                                    displayName = leafName,
                                    status = TakeoutEntryStatus.IMPORTED,
                                    sha256Hash = sha256,
                                    albumName = albumName,
                                    sidecarMatched = sidecar != null,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    } catch (ce: CancellationException) {
                        stagingFile.delete()
                        throw ce
                    } catch (low: LowStoragePauseException) {
                        stagingFile.delete()
                        throw low
                    } catch (t: Throwable) {
                        stagingFile.delete()
                        failedCount++
                        Log.w(TAG, "Failed importing $entryPath: ${t.message}")
                        takeoutImportDao.upsertEntry(
                            TakeoutImportEntryEntity(
                                entryKey = entryKey,
                                jobId = job.jobId,
                                sourceUri = sourceUri,
                                entryPath = entryPath,
                                displayName = leafName,
                                status = TakeoutEntryStatus.FAILED,
                                albumName = albumName,
                                sidecarMatched = sidecar != null,
                                errorMessage = t.message?.take(180) ?: "Import error",
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }

                    updatesSinceFlush++
                    if (updatesSinceFlush >= PROGRESS_FLUSH_INTERVAL) {
                        updatesSinceFlush = 0
                        flushProgress(leafName)
                    }
                }

            for (source in sources) {
                coroutineContext.ensureActive()
                when (source.kind) {
                    TakeoutSourceKind.ZIP -> {
                        currentArchiveIndex++
                        flushProgress(source.displayName)
                        streamZipMedia(
                            zipUri = Uri.parse(source.uriString),
                            stagingDir = stagingDir,
                            onUnsafeEntry = { entryPath, reason ->
                                recordSecurityFailure(source.uriString, entryPath, reason)
                            },
                            onMediaEntry = { entryPath, zipStream ->
                                processStream(source.uriString, entryPath) { NonClosingInputStream(zipStream) }
                            }
                        )
                    }
                    TakeoutSourceKind.FOLDER -> {
                        streamFolderMedia(
                            treeUri = Uri.parse(source.uriString),
                            stagingDir = stagingDir,
                            onNestedZipStart = { zipName ->
                                currentArchiveIndex++
                                flushProgress(zipName)
                            },
                            onUnsafeEntry = { entryPath, reason ->
                                recordSecurityFailure(source.uriString, entryPath, reason)
                            },
                            onMediaEntry = { entryPath, streamProvider ->
                                processStream(source.uriString, entryPath, streamProvider)
                            }
                        )
                    }
                }
            }

            val doneAt = System.currentTimeMillis()
            takeoutImportDao.upsertJob(
                currentJob.copy(
                    status = TakeoutJobStatus.COMPLETED,
                    phase = TakeoutJobPhase.DONE,
                    totalEntriesDiscovered = maxOf(totalMediaCount, importedCount + duplicatesSkipped + failedCount),
                    sidecarsMatched = sidecarsMatched,
                    importedCount = importedCount,
                    duplicatesSkipped = duplicatesSkipped,
                    failedCount = failedCount,
                    bytesImported = bytesImported,
                    photosImported = photosImported,
                    videosImported = videosImported,
                    albumsCreated = albumsCreated,
                    totalArchives = totalArchives,
                    currentArchiveIndex = currentArchiveIndex,
                    currentItemName = null,
                    lastError = null,
                    updatedAt = doneAt,
                    completedAt = doneAt
                )
            )
            Result.success()
        } catch (_: LowStoragePauseException) {
            Result.retry()
        } catch (ce: CancellationException) {
            runCatching {
                val latest = takeoutImportDao.getJob(job.jobId) ?: currentJob
                val nextStatus = if (latest.status == TakeoutJobStatus.CANCELLED) {
                    TakeoutJobStatus.CANCELLED
                } else {
                    TakeoutJobStatus.PAUSED
                }
                takeoutImportDao.upsertJob(
                    latest.copy(
                        status = nextStatus,
                        currentItemName = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Google Takeout import failed", t)
            runCatching {
                val latest = takeoutImportDao.getJob(job.jobId) ?: currentJob
                takeoutImportDao.upsertJob(
                    latest.copy(
                        status = TakeoutJobStatus.FAILED,
                        currentItemName = null,
                        lastError = t.message?.take(200) ?: "Takeout import failed",
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            Result.failure()
        } finally {
            runCatching {
                stagingDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private suspend fun scanZipSidecarsAndCount(
        zipUri: Uri,
        stagingDir: File,
        index: TakeoutSidecarIndex,
        onMediaFound: () -> Unit
    ) {
        val raw = applicationContext.contentResolver.openInputStream(zipUri) ?: return
        raw.use { input ->
            ZipInputStream(BufferedInputStream(input, 64 * 1024)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    coroutineContext.ensureActive()
                    if (!entry.isDirectory) {
                        val path = entry.name
                        val isSafe = runCatching {
                            TakeoutSidecarMatcher.resolveSafeZipDestination(stagingDir, path)
                        }.isSuccess
                        if (isSafe) {
                            when {
                                TakeoutSidecarMatcher.isAlbumMetadataFile(path) -> {
                                    val text = readBoundedUtf8(zis, MAX_JSON_BYTES)
                                    index.registerAlbumMetadata(path, text)
                                }
                                TakeoutSidecarMatcher.isJsonSidecar(path) -> {
                                    val text = readBoundedUtf8(zis, MAX_JSON_BYTES)
                                    index.registerSidecar(path, text)
                                }
                                TakeoutSidecarMatcher.isSupportedMediaEntry(path) -> {
                                    onMediaFound()
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    private suspend fun streamZipMedia(
        zipUri: Uri,
        stagingDir: File,
        onUnsafeEntry: suspend (entryPath: String, reason: String) -> Unit,
        onMediaEntry: suspend (entryPath: String, zis: ZipInputStream) -> Unit
    ) {
        val raw = applicationContext.contentResolver.openInputStream(zipUri) ?: return
        raw.use { input ->
            ZipInputStream(BufferedInputStream(input, 64 * 1024)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    coroutineContext.ensureActive()
                    if (!entry.isDirectory) {
                        val safeCheck = runCatching {
                            TakeoutSidecarMatcher.resolveSafeZipDestination(stagingDir, entry.name)
                        }
                        if (safeCheck.isFailure) {
                            onUnsafeEntry(
                                entry.name,
                                safeCheck.exceptionOrNull()?.message ?: "Unsafe ZIP entry path"
                            )
                        } else if (TakeoutSidecarMatcher.isSupportedMediaEntry(entry.name)) {
                            onMediaEntry(entry.name, zis)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    private suspend fun scanFolderSidecarsAndCount(
        treeUri: Uri,
        stagingDir: File,
        index: TakeoutSidecarIndex,
        onNestedZipFound: suspend (zipName: String) -> Unit,
        onMediaFound: () -> Unit
    ) {
        val root = DocumentFile.fromTreeUri(applicationContext, treeUri) ?: return
        walkDocumentTree(root, "") { relPath, doc ->
            coroutineContext.ensureActive()
            when {
                TakeoutSidecarMatcher.isZipFileName(relPath) -> {
                    onNestedZipFound(doc.name ?: TakeoutSidecarMatcher.leafName(relPath))
                    scanZipSidecarsAndCount(doc.uri, stagingDir, index, onMediaFound)
                }
                TakeoutSidecarMatcher.isAlbumMetadataFile(relPath) -> {
                    val text = applicationContext.contentResolver.openInputStream(doc.uri)?.use {
                        readBoundedUtf8(it, MAX_JSON_BYTES)
                    }.orEmpty()
                    if (text.isNotEmpty()) index.registerAlbumMetadata(relPath, text)
                }
                TakeoutSidecarMatcher.isJsonSidecar(relPath) -> {
                    val text = applicationContext.contentResolver.openInputStream(doc.uri)?.use {
                        readBoundedUtf8(it, MAX_JSON_BYTES)
                    }.orEmpty()
                    if (text.isNotEmpty()) index.registerSidecar(relPath, text)
                }
                TakeoutSidecarMatcher.isSupportedMediaEntry(relPath) -> {
                    onMediaFound()
                }
            }
        }
    }

    private suspend fun streamFolderMedia(
        treeUri: Uri,
        stagingDir: File,
        onNestedZipStart: suspend (zipName: String) -> Unit,
        onUnsafeEntry: suspend (entryPath: String, reason: String) -> Unit,
        onMediaEntry: suspend (entryPath: String, streamProvider: () -> InputStream?) -> Unit
    ) {
        val root = DocumentFile.fromTreeUri(applicationContext, treeUri) ?: return
        walkDocumentTree(root, "") { relPath, doc ->
            coroutineContext.ensureActive()
            if (TakeoutSidecarMatcher.isZipFileName(relPath)) {
                onNestedZipStart(doc.name ?: TakeoutSidecarMatcher.leafName(relPath))
                streamZipMedia(
                    zipUri = doc.uri,
                    stagingDir = stagingDir,
                    onUnsafeEntry = { innerPath, reason ->
                        onUnsafeEntry("$relPath!/$innerPath", reason)
                    },
                    onMediaEntry = { innerPath, zis ->
                        onMediaEntry("$relPath!/$innerPath") { NonClosingInputStream(zis) }
                    }
                )
            } else if (TakeoutSidecarMatcher.isSupportedMediaEntry(relPath)) {
                onMediaEntry(relPath) {
                    applicationContext.contentResolver.openInputStream(doc.uri)
                }
            }
        }
    }

    private suspend fun walkDocumentTree(
        dir: DocumentFile,
        prefix: String,
        onFile: suspend (relativePath: String, file: DocumentFile) -> Unit
    ) {
        val children = dir.listFiles()
        for (child in children) {
            coroutineContext.ensureActive()
            val name = child.name ?: continue
            val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                walkDocumentTree(child, relPath, onFile)
            } else if (child.isFile) {
                onFile(relPath, child)
            }
        }
    }

    private fun resolveUniqueDestFile(dir: File, desiredName: String): File {
        val initial = File(dir, desiredName)
        if (!initial.exists()) return initial
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var index = 1
        while (index < 10_000) {
            val candidate = File(dir, "${stem}_$index$ext")
            if (!candidate.exists()) return candidate
            index++
        }
        return File(dir, "${stem}_${UUID.randomUUID()}$ext")
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                if (nm != null && nm.getNotificationChannel(NOTIFICATION_CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        NOTIFICATION_CHANNEL_ID,
                        "Google Takeout Import",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Shows progress while importing Google Takeout photos and videos."
                        setShowBadge(false)
                    }
                    nm.createNotificationChannel(channel)
                }
            }
        }
    }

    private fun createForegroundInfo(
        phase: String,
        processed: Int,
        total: Int,
        archiveIndex: Int,
        totalArchives: Int,
        itemName: String
    ): ForegroundInfo {
        val title = if (totalArchives > 0 && archiveIndex > 0) {
            "Importing Takeout ($archiveIndex/$totalArchives)"
        } else {
            "Importing Google Takeout"
        }
        val text = if (total > 0) {
            "$phase • $processed / $total • $itemName"
        } else {
            "$phase • $itemName"
        }
        val notification = NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(total.coerceAtLeast(0), processed.coerceAtLeast(0), total <= 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (total < maxBytes) {
            val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun streamToFileWithSha256(input: InputStream, target: File): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var totalBytes = 0L
        FileOutputStream(target).use { out ->
            input.use { src ->
                while (true) {
                    val read = src.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    out.write(buf, 0, read)
                    totalBytes += read
                }
                out.flush()
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return totalBytes to hex
    }

    private fun hasSafeFreeStorage(): Boolean {
        return runCatching {
            val stat = StatFs(applicationContext.filesDir.absolutePath)
            stat.availableBytes >= MIN_FREE_STORAGE_BYTES
        }.getOrDefault(true)
    }

    /**
     * Prevents `streamToFileWithSha256`'s `input.use { }` from closing the underlying
     * `ZipInputStream` between entries.
     */
    private class NonClosingInputStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun close() = Unit
    }

    private class LowStoragePauseException : RuntimeException()

    companion object {
        private const val TAG = "TakeoutImportWorker"
        private const val NOTIFICATION_CHANNEL_ID = "televault_takeout_import"
        private const val NOTIFICATION_ID = 4109
        private const val MAX_JSON_BYTES = 512 * 1024
        private const val PROGRESS_FLUSH_INTERVAL = 4
        private const val MIN_FREE_STORAGE_BYTES = 100L * 1024L * 1024L
        const val UNIQUE_WORK_NAME = "televault_google_takeout_import"
        const val KEY_JOB_ID = "job_id"
    }
}

@Singleton
class TakeoutImportScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun observeWorkActive(): Flow<Boolean> =
        runCatching {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(TakeoutImportWorker.UNIQUE_WORK_NAME)
                .map { infos ->
                    infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
                }
        }.getOrElse { flowOf(false) }

    fun enqueueImport(jobId: String, replace: Boolean = true) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(false)
            .setRequiresStorageNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<TakeoutImportWorker>()
            .setInputData(workDataOf(TakeoutImportWorker.KEY_JOB_ID to jobId))
            .setConstraints(constraints)
            .addTag(TakeoutImportWorker.UNIQUE_WORK_NAME)
            .build()
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(
            TakeoutImportWorker.UNIQUE_WORK_NAME,
            policy,
            request
        )
    }

    fun pauseImport() {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(TakeoutImportWorker.UNIQUE_WORK_NAME)
        }
    }

    fun cancelImport() {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(TakeoutImportWorker.UNIQUE_WORK_NAME)
        }
    }
}
