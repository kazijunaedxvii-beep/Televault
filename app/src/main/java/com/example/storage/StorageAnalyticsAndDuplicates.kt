package com.example.storage

import androidx.compose.runtime.Immutable
import com.example.database.CloudFileEntity
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus

@Immutable
data class DuplicateGroup(
    val sha256Hash: String,
    val fileSize: Long,
    val mimeType: String,
    val files: List<CloudFileEntity>
) {
    val reclaimableBytes: Long
        get() = (fileSize * (files.size - 1)).coerceAtLeast(0L)
}

@Immutable
data class StorageAnalyticsSummary(
    val totalIndexedFiles: Int = 0,
    val totalIndexedBytes: Long = 0L,
    val photoCount: Int = 0,
    val photoBytes: Long = 0L,
    val videoCount: Int = 0,
    val videoBytes: Long = 0L,
    val documentCount: Int = 0,
    val documentBytes: Long = 0L,
    val audioCount: Int = 0,
    val audioBytes: Long = 0L,
    val othersCount: Int = 0,
    val othersBytes: Long = 0L,
    val vaultCount: Int = 0,
    val vaultBytes: Long = 0L,
    val recycleBinCount: Int = 0,
    val recycleBinBytes: Long = 0L,
    val offlinePinnedCount: Int = 0,
    val offlinePinnedBytes: Long = 0L,
    val localCacheBytes: Long = 0L,
    val completedUploadsCount: Int = 0,
    val failedUploadsCount: Int = 0,
    val completedDownloadsCount: Int = 0,
    val failedDownloadsCount: Int = 0,
    val duplicateGroupsCount: Int = 0,
    val duplicateReclaimableBytes: Long = 0L,
    val largestFiles: List<CloudFileEntity> = emptyList()
)

object DuplicateDetector {
    /**
     * Groups non-deleted cloud files sharing identical SHA-256 content hashes and byte size.
     * Never deletes automatically — user selects copies to remove.
     */
    fun findDuplicateGroups(files: List<CloudFileEntity>): List<DuplicateGroup> {
        return files
            .filter {
                !it.isDeleted &&
                    !com.example.core.util.CloudHiddenFilter.isHiddenOrBlankImage(it) &&
                    it.sha256Hash.isNotBlank() &&
                    it.fileSize > 0L
            }
            .groupBy { "${it.sha256Hash.lowercase()}_${it.fileSize}" }
            .values
            .filter { it.size > 1 }
            .map { group ->
                val sorted = group.sortedBy { it.uploadTimestamp }
                DuplicateGroup(
                    sha256Hash = sorted.first().sha256Hash,
                    fileSize = sorted.first().fileSize,
                    mimeType = sorted.first().mimeType,
                    files = sorted
                )
            }
            .sortedByDescending { it.reclaimableBytes }
    }
}

object StorageAnalyticsCalculator {
    fun compute(
        allChannelFiles: List<CloudFileEntity>,
        transfers: List<TransferRecordEntity>,
        localCacheBytes: Long
    ): StorageAnalyticsSummary {
        val visible = allChannelFiles.filter { !com.example.core.util.CloudHiddenFilter.isHiddenOrBlankImage(it) }
        val active = visible.filter { !it.isDeleted }
        val publicActive = active.filter { !it.isVaultLocked }
        val deleted = visible.filter { it.isDeleted }
        val photos = active.filter { it.isImage }
        val videos = active.filter { it.isVideo }
        val docs = active.filter { it.isDedicatedDocument }
        val audio = active.filter { it.isAudio }
        val others = active.filter { !it.isImage && !it.isVideo && !it.isDedicatedDocument }
        val vault = active.filter { it.isVaultLocked }
        val offline = active.filter { it.isOfflinePinned }
        val dupes = DuplicateDetector.findDuplicateGroups(active)
        val largest = publicActive
            .filter { it.fileSize > 0L }
            .sortedByDescending { it.fileSize }
            .take(15)

        return StorageAnalyticsSummary(
            totalIndexedFiles = active.size,
            totalIndexedBytes = active.sumOf { it.fileSize },
            photoCount = photos.size,
            photoBytes = photos.sumOf { it.fileSize },
            videoCount = videos.size,
            videoBytes = videos.sumOf { it.fileSize },
            documentCount = docs.size,
            documentBytes = docs.sumOf { it.fileSize },
            audioCount = audio.size,
            audioBytes = audio.sumOf { it.fileSize },
            othersCount = others.size,
            othersBytes = others.sumOf { it.fileSize },
            vaultCount = vault.size,
            vaultBytes = vault.sumOf { it.fileSize },
            recycleBinCount = deleted.size,
            recycleBinBytes = deleted.sumOf { it.fileSize },
            offlinePinnedCount = offline.size,
            offlinePinnedBytes = offline.sumOf { it.fileSize },
            localCacheBytes = localCacheBytes,
            completedUploadsCount = transfers.count {
                it.direction == TransferDirection.UPLOAD.name && it.status == TransferStatus.COMPLETED.name
            },
            failedUploadsCount = transfers.count {
                it.direction == TransferDirection.UPLOAD.name && it.status == TransferStatus.FAILED.name
            },
            completedDownloadsCount = transfers.count {
                it.direction == TransferDirection.DOWNLOAD.name && it.status == TransferStatus.COMPLETED.name
            },
            failedDownloadsCount = transfers.count {
                it.direction == TransferDirection.DOWNLOAD.name && it.status == TransferStatus.FAILED.name
            },
            duplicateGroupsCount = dupes.size,
            duplicateReclaimableBytes = dupes.sumOf { it.reclaimableBytes },
            largestFiles = largest
        )
    }
}
