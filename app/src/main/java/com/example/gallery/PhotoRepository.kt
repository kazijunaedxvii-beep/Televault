package com.example.gallery

import com.example.core.util.CloudHiddenFilter
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.MediaItemEntity
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single centralized source of truth for TeleVault's Photos collection, counts, album matching,
 * sorting, and viewer list resolution.
 *
 * Ensures every Photos grid, album view, and full-screen photo viewer observes the exact same
 * deduplicated, image-only collection without music album artwork, audio files, or videos.
 */
@Singleton
class PhotoRepository @Inject constructor(
    private val deviceMediaRepository: DeviceMediaRepository
) {
    /** Strictly image-only device items queried from `MediaStore.Images.Media`. */
    val devicePhotos: StateFlow<List<DeviceMediaItem>> = deviceMediaRepository.imageItems

    val permissionState: StateFlow<GalleryPermissionState> = deviceMediaRepository.permissionState

    val isLoading: StateFlow<Boolean> = deviceMediaRepository.isLoading

    fun ensureObserving() {
        deviceMediaRepository.ensureObserving()
    }

    fun refreshAsync(force: Boolean = false) {
        deviceMediaRepository.refreshAsync(force = force)
    }

    fun refreshIfStaleAsync(maxAgeMs: Long = 8_000L) {
        deviceMediaRepository.refreshIfStaleAsync(maxAgeMs = maxAgeMs)
    }

    suspend fun refresh() {
        deviceMediaRepository.refresh()
    }

    fun buildUnifiedPhotos(
        deviceItems: List<DeviceMediaItem>,
        cloudFiles: List<CloudFileEntity>,
        trackedFiles: List<BackupTrackedFileEntity>,
        localSha256ByKey: Map<String, String> = emptyMap()
    ): List<UnifiedGalleryItem> {
        val merged = UnifiedGalleryMerger.merge(
            deviceItems = deviceItems.filterNot { it.isVideo },
            cloudFiles = cloudFiles.filterNot { it.isVideo || it.isAudio },
            trackedFiles = trackedFiles,
            localSha256ByKey = localSha256ByKey
        )
        return filterAndDeduplicatePhotos(merged)
    }

    companion object {
        val unifiedPhotoComparator: Comparator<UnifiedGalleryItem> =
            compareByDescending<UnifiedGalleryItem> { it.sortTimestampMs }
                .thenByDescending { it.cloudFile?.telegramMessageId ?: 0L }
                .thenByDescending { it.deviceItem?.mediaStoreId ?: 0L }
                .thenBy { it.stableKey }

        /**
         * Strictly returns genuine, deduplicated, deterministically sorted photo entries.
         * Never includes videos, audio files, hidden entries, or music album artwork.
         */
        fun filterAndDeduplicatePhotos(items: List<UnifiedGalleryItem>): List<UnifiedGalleryItem> {
            if (items.isEmpty()) return emptyList()
            val seenStableKeys = HashSet<String>(items.size)
            val seenDeviceKeys = HashSet<String>(items.size)
            val seenCloudIds = HashSet<String>(items.size)
            val seenDevicePathSigs = HashSet<String>(items.size)
            val result = ArrayList<UnifiedGalleryItem>(items.size)

            for (item in items) {
                if (item.isVideo) continue
                val dev = item.deviceItem
                val cloud = item.cloudFile
                if (dev != null) {
                    if (dev.isVideo) continue
                    if (!CloudHiddenFilter.isGenuinePhotoCandidate(
                            mimeType = dev.mimeType,
                            fileName = dev.displayName,
                            relativePath = dev.relativePath,
                            bucketName = dev.bucketName
                        )
                    ) continue
                } else if (cloud != null) {
                    if (cloud.isVideo || cloud.isAudio || cloud.isDeleted || cloud.isVaultLocked) continue
                    if (!CloudHiddenFilter.isGenuinePhotoCandidate(
                            mimeType = cloud.mimeType,
                            fileName = cloud.originalFilename,
                            relativePath = cloud.relativePath
                        )
                    ) continue
                } else {
                    if (!CloudHiddenFilter.isGenuinePhotoCandidate(
                            mimeType = item.mimeType,
                            fileName = item.displayName,
                            bucketName = item.bucketName
                        )
                    ) continue
                }

                if (!seenStableKeys.add(item.stableKey)) continue
                if (dev != null && !seenDeviceKeys.add(dev.uniqueKey)) continue
                if (dev == null && cloud != null && !seenCloudIds.add(cloud.internalId)) continue
                if (dev != null && !dev.relativePath.isNullOrBlank() && dev.sizeBytes > 0L) {
                    val normPath = dev.relativePath.replace('\\', '/').trim('/').lowercase(Locale.US)
                    val normName = dev.displayName.trim().lowercase(Locale.US)
                    val pathSig = "$normPath/$normName:${dev.sizeBytes}"
                    if (!seenDevicePathSigs.add(pathSig)) continue
                }
                if (dev != null && cloud != null) {
                    seenCloudIds.add(cloud.internalId)
                }
                result.add(item)
            }

            result.sortWith(unifiedPhotoComparator)
            return result
        }

        /**
         * Canonical album/bucket matcher shared identically by the gallery grid and the photo viewer
         * so counts and membership never drift between screens.
         */
        fun matchesAlbumBucket(item: UnifiedGalleryItem, bucketName: String): Boolean {
            val target = bucketName.trim()
            if (target.isEmpty()) return true
            val devBucket = item.deviceItem?.bucketName?.trim().orEmpty()
            return devBucket.isNotEmpty() && devBucket.equals(target, ignoreCase = true)
        }

        fun photosForBucket(
            allPhotos: List<UnifiedGalleryItem>,
            bucketName: String?
        ): List<UnifiedGalleryItem> {
            val cleanPhotos = filterAndDeduplicatePhotos(allPhotos)
            val bucket = bucketName?.trim().orEmpty()
            if (bucket.isEmpty()) return cleanPhotos
            return cleanPhotos.filter { matchesAlbumBucket(it, bucket) }
        }

        fun totalPhotoCount(photos: List<UnifiedGalleryItem>): Int =
            filterAndDeduplicatePhotos(photos).size

        /**
         * Resolves a target photo's index using stable IDs/URIs rather than stale list positions.
         */
        fun resolvePhotoIndexByKeyOrId(
            photos: List<MediaItemEntity>,
            targetKeyOrId: String
        ): Int {
            if (photos.isEmpty() || targetKeyOrId.isBlank()) return -1
            return photos.indexOfFirst { item ->
                item.id == targetKeyOrId ||
                    item.deviceUniqueKey == targetKeyOrId ||
                    item.cloudInternalId == targetKeyOrId ||
                    item.id == "local_$targetKeyOrId" ||
                    item.id == "cloud_$targetKeyOrId"
            }
        }
    }
}
