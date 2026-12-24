package com.example.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.Immutable
import androidx.documentfile.provider.DocumentFile
import com.example.core.util.CloudHiddenFilter
import com.example.database.BackupEventType
import com.example.database.BackupFileStatus
import com.example.database.BackupHistoryDao
import com.example.database.BackupHistoryEntity
import com.example.database.BackupTrackedFileDao
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.gallery.DeviceMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface FreeSpaceCandidate {
    val uri: Uri
    val sizeBytes: Long
    val displayName: String

    data class MediaStoreItem(
        override val uri: Uri,
        override val sizeBytes: Long,
        override val displayName: String,
        val uniqueKey: String
    ) : FreeSpaceCandidate

    data class SafDocument(
        override val uri: Uri,
        override val sizeBytes: Long,
        override val displayName: String,
        val treeUri: String
    ) : FreeSpaceCandidate
}

@Immutable
data class FreeSpaceSummary(
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
    val mediaStoreCount: Int = 0,
    val safCount: Int = 0,
    val candidates: List<FreeSpaceCandidate> = emptyList()
) {
    val mediaStoreUris: List<Uri>
        get() = candidates.filterIsInstance<FreeSpaceCandidate.MediaStoreItem>().map { it.uri }

    val safDocuments: List<FreeSpaceCandidate.SafDocument>
        get() = candidates.filterIsInstance<FreeSpaceCandidate.SafDocument>()
}

object FreeSpaceCalculator {

    /**
     * Pure calculation for identifying verified-backed-up, locally unchanged files.
     * Cloud copies are NEVER touched — only local copies whose hash & byte size match
     * a confirmed Telegram channel file (`telegramMessageId > 0`, `!isDeleted`) are eligible.
     */
    fun computeCandidates(
        deviceItems: List<DeviceMediaItem>,
        cloudFiles: List<CloudFileEntity>,
        trackedFiles: List<BackupTrackedFileEntity>,
        localSha256ByKey: Map<String, String>,
        safFileStateCheck: (BackupTrackedFileEntity) -> Boolean = { true }
    ): FreeSpaceSummary {
        val verifiedCloudByHash = cloudFiles
            .filter {
                !it.isDeleted &&
                    !CloudHiddenFilter.isHiddenOrBlankImage(it) &&
                    it.telegramMessageId > 0L &&
                    it.fileSize > 0L &&
                    it.sha256Hash.isNotBlank()
            }
            .associateBy { "${it.sha256Hash.lowercase()}_${it.fileSize}" }

        val verifiedCloudById = cloudFiles
            .filter { !it.isDeleted && it.telegramMessageId > 0L }
            .associateBy { it.internalId }

        val candidates = mutableListOf<FreeSpaceCandidate>()
        val seenUriStrings = HashSet<String>()
        val seenHashes = HashSet<String>()

        // 1. MediaStore items whose local SHA-256 + byte size match a confirmed cloud backup
        for (item in deviceItems) {
            if (item.sizeBytes <= 0L) continue
            val localHash = localSha256ByKey[item.uniqueKey]?.lowercase()?.takeIf { it.isNotBlank() } ?: continue
            val matchKey = "${localHash}_${item.sizeBytes}"
            val cloudMatch = verifiedCloudByHash[matchKey] ?: continue
            if (cloudMatch.fileSize != item.sizeBytes) continue
            if (seenUriStrings.add(item.contentUriString)) {
                seenHashes.add(matchKey)
                candidates.add(
                    FreeSpaceCandidate.MediaStoreItem(
                        uri = Uri.parse(item.contentUriString),
                        sizeBytes = item.sizeBytes,
                        displayName = item.displayName,
                        uniqueKey = item.uniqueKey
                    )
                )
            }
        }

        // 2. Tracked SAF files verified BACKED_UP and still unchanged on disk
        for (tracked in trackedFiles) {
            if (tracked.treeUri.startsWith(BackupEngine.MEDIASTORE_TREE_PREFIX)) continue
            if (tracked.status != BackupFileStatus.BACKED_UP.name) continue
            if (tracked.fileSize <= 0L) continue
            val cloudId = tracked.cloudFileInternalId ?: continue
            val cloudFile = verifiedCloudById[cloudId] ?: continue
            if (cloudFile.fileSize != tracked.fileSize) continue
            if (tracked.sha256Hash.isNotBlank() &&
                cloudFile.sha256Hash.isNotBlank() &&
                !tracked.sha256Hash.equals(cloudFile.sha256Hash, ignoreCase = true)
            ) {
                continue
            }
            if (!seenUriStrings.add(tracked.sourceUri)) continue
            val matchKey = tracked.sha256Hash.takeIf { it.isNotBlank() }?.let { "${it.lowercase()}_${tracked.fileSize}" }
            if (matchKey != null && !seenHashes.add(matchKey)) continue
            if (!safFileStateCheck(tracked)) continue

            candidates.add(
                FreeSpaceCandidate.SafDocument(
                    uri = Uri.parse(tracked.sourceUri),
                    sizeBytes = tracked.fileSize,
                    displayName = tracked.fileName,
                    treeUri = tracked.treeUri
                )
            )
        }

        val mediaCount = candidates.count { it is FreeSpaceCandidate.MediaStoreItem }
        val safCount = candidates.count { it is FreeSpaceCandidate.SafDocument }
        return FreeSpaceSummary(
            fileCount = candidates.size,
            totalBytes = candidates.sumOf { it.sizeBytes },
            mediaStoreCount = mediaCount,
            safCount = safCount,
            candidates = candidates
        )
    }

    /**
     * Checks live DocumentFile metadata on device to confirm the SAF local file still exists
     * and has not been modified since the last verified backup.
     */
    fun isSafTrackedFileUnchangedOnDevice(
        context: Context,
        tracked: BackupTrackedFileEntity
    ): Boolean {
        val uri = runCatching { Uri.parse(tracked.sourceUri) }.getOrNull() ?: return false
        val doc = runCatching { DocumentFile.fromSingleUri(context, uri) }.getOrNull() ?: return false
        if (!doc.exists()) return false
        val currentSize = doc.length()
        if (currentSize <= 0L || currentSize != tracked.fileSize) return false
        val currentMod = doc.lastModified()
        if (currentMod > 0L && tracked.lastModified > 0L && currentMod != tracked.lastModified) {
            return false
        }
        return true
    }

    /**
     * Deletes verified SAF local copies only (never cloud files) and marks them LOCAL_DELETED.
     */
    suspend fun deleteSafLocalCopiesOnly(
        context: Context,
        candidates: List<FreeSpaceCandidate.SafDocument>,
        backupTrackedFileDao: BackupTrackedFileDao,
        backupHistoryDao: BackupHistoryDao
    ): Pair<Int, Long> = withContext(Dispatchers.IO) {
        var deletedCount = 0
        var freedBytes = 0L
        for (doc in candidates) {
            val removed = runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
            }.getOrElse {
                runCatching { DocumentFile.fromSingleUri(context, doc.uri)?.delete() == true }.getOrDefault(false)
            }
            if (removed) {
                deletedCount++
                freedBytes += doc.sizeBytes
                val tracked = backupTrackedFileDao.findBySourceUri(doc.uri.toString())
                if (tracked != null) {
                    backupTrackedFileDao.upsert(
                        tracked.copy(
                            status = BackupFileStatus.LOCAL_DELETED.name,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.LOCAL_DELETED.name,
                        fileName = doc.displayName,
                        relativePath = doc.displayName,
                        fileSize = doc.sizeBytes,
                        status = "INFO",
                        detail = "Freed local copy (Telegram cloud copy preserved)"
                    )
                )
            }
        }
        deletedCount to freedBytes
    }
}
