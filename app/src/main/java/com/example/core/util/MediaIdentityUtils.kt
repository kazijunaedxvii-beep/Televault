package com.example.core.util

import com.example.database.CloudFileEntity
import java.io.File

/**
 * Pure identity, cache-keying, and integrity helpers ensuring every Telegram cloud file
 * has a collision-free identity across channels, messages, versions, thumbnails, and caches.
 */
object MediaIdentityUtils {

    private fun safeToken(raw: String, maxLen: Int = 48): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
        return cleaned.ifBlank { "id" }.take(maxLen)
    }

    /**
     * Resolves a unique `internalId` for a Telegram message so two distinct `(channelId, messageId)`
     * entries never overwrite each other even if captions carry duplicate or forwarded UUIDs.
     */
    fun resolveUniqueInternalId(
        preferredId: String?,
        channelId: Long,
        messageId: Long,
        existingOwner: CloudFileEntity?,
        inBatchIds: Map<String, Pair<Long, Long>> = emptyMap()
    ): String {
        val candidate = preferredId?.trim()?.takeIf { it.isNotBlank() }
            ?: return "tg_${channelId}_${messageId}"

        val ownerMismatch = existingOwner != null &&
            (existingOwner.telegramChannelId != channelId || existingOwner.telegramMessageId != messageId)

        val batchOwner = inBatchIds[candidate]
        val batchMismatch = batchOwner != null && (batchOwner.first != channelId || batchOwner.second != messageId)

        return if (ownerMismatch || batchMismatch) {
            "${candidate}_ch${channelId}_m${messageId}"
        } else {
            candidate
        }
    }

    /**
     * Returns true if the remote/updated metadata represents different file content than [old],
     * meaning any cached file or thumbnail on disk must be invalidated.
     */
    fun hasContentIdentityChanged(
        old: CloudFileEntity,
        newSize: Long,
        newSha256: String,
        newVersion: Int,
        newMessageId: Long
    ): Boolean {
        if (old.telegramMessageId != newMessageId) return true
        if (old.versionNumber != newVersion) return true
        if (old.fileSize > 0L && newSize > 0L && old.fileSize != newSize) return true
        if (old.sha256Hash.isNotBlank() && newSha256.isNotBlank() && old.sha256Hash != newSha256) return true
        return false
    }

    fun buildDiskCacheFilename(file: CloudFileEntity): String {
        val safeId = safeToken(file.internalId, 40)
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        val safeName = HashUtils.sanitizeFilename(file.originalFilename)
        return "${file.telegramChannelId}_${file.telegramMessageId}_v${file.versionNumber}_${shaPrefix}_${safeId}_${safeName}"
    }

    fun buildThumbnailFilename(file: CloudFileEntity): String {
        val safeId = safeToken(file.internalId, 40)
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        return "${file.telegramChannelId}_${file.telegramMessageId}_v${file.versionNumber}_${shaPrefix}_${safeId}_thumb.jpg"
    }

    fun buildVaultDecryptedFilename(file: CloudFileEntity): String {
        val safeId = safeToken(file.internalId, 40)
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        val safeName = HashUtils.sanitizeFilename(file.originalFilename)
        return "${file.telegramChannelId}_${file.telegramMessageId}_v${file.versionNumber}_${shaPrefix}_${safeId}_${safeName}"
    }

    fun buildAudioMetaKey(file: CloudFileEntity): String {
        val safeId = safeToken(file.internalId, 40)
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        return "${file.telegramChannelId}_${file.telegramMessageId}_v${file.versionNumber}_${file.fileSize}_${shaPrefix}_${safeId}"
    }

    /**
     * Checks whether a cached file on disk exists, is non-empty, matches expected size (when known),
     * and optionally matches SHA-256 checksum.
     */
    fun validateCachedMediaFile(
        file: File?,
        expectedSize: Long,
        expectedSha256: String?,
        verifySha256: Boolean
    ): Boolean {
        if (file == null || !file.exists() || !file.isFile) return false
        val actualLength = file.length()
        if (actualLength <= 0L) return false
        if (expectedSize > 0L && actualLength != expectedSize) return false
        if (verifySha256 && !expectedSha256.isNullOrBlank()) {
            val actualSha = runCatching { HashUtils.sha256(file) }.getOrNull() ?: return false
            if (!actualSha.equals(expectedSha256, ignoreCase = true)) return false
        }
        return true
    }

    /**
     * Validates that a cached disk file belongs to the expected version/message token when stored
     * inside TeleVault's managed cache directories.
     */
    fun doesCachePathMatchEntityVersion(cachePath: String?, file: CloudFileEntity): Boolean {
        if (cachePath.isNullOrBlank()) return false
        val name = File(cachePath).name
        val expectedToken = "${file.telegramChannelId}_${file.telegramMessageId}_v${file.versionNumber}_"
        // Allow legacy non-prefixed paths only if size/sha still verify, OR require version token if prefixed.
        return if (name.contains("_v") && name.contains("${file.telegramChannelId}_")) {
            name.startsWith(expectedToken)
        } else {
            true
        }
    }

    /**
     * Builds a stable cache key anchored on Telegram's unique file ID ([CloudFileEntity.telegramRemoteFileId]
     * or live [CloudFileEntity.telegramFileId] fallback) so duplicate entries or re-opens share one cached image.
     */
    fun buildViewerImageCacheKey(file: CloudFileEntity): String {
        val uniqueRemote = file.telegramRemoteFileId?.takeIf { it.isNotBlank() }
        val uniqueToken = when {
            uniqueRemote != null -> "tg_${safeToken(uniqueRemote, 64)}"
            file.telegramFileId != null -> "fid_${file.telegramFileId}_${safeToken(file.internalId, 32)}"
            else -> "id_${safeToken(file.internalId, 48)}"
        }
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        return "${uniqueToken}_v${file.versionNumber}_${shaPrefix}"
    }

    fun buildViewerImageCacheFilename(file: CloudFileEntity): String {
        val ext = file.originalFilename.substringAfterLast('.', "").lowercase()
            .takeIf { it.matches(Regex("[a-z0-9]{2,6}")) }
            ?: when (file.mimeType.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "image/heic", "image/heif" -> "heic"
                else -> "jpg"
            }
        return "${buildViewerImageCacheKey(file)}.$ext"
    }

    /**
     * Rejects 0-byte downloads or truncated HTML/JSON error payloads saved by proxies/gateways
     * without falsely rejecting exotic RAW/HEIF formats or test byte arrays.
     */
    fun isLikelyCorruptTextErrorPayload(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return true
        if (file.length() >= 32 * 1024L) return false
        return runCatching {
            val buf = ByteArray(minOf(64, file.length().toInt()))
            val read = file.inputStream().use { it.read(buf) }
            if (read <= 0) return@runCatching true
            val head = String(buf, 0, read, Charsets.UTF_8).trimStart()
            head.startsWith("<!DOCTYPE", ignoreCase = true) ||
                head.startsWith("<html", ignoreCase = true) ||
                head.startsWith("{\"error", ignoreCase = true)
        }.getOrDefault(false)
    }

    fun resolveMediaTypeTag(file: CloudFileEntity): String = when {
        file.isVideo -> "VIDEO"
        file.isImage -> "PHOTO"
        file.isAudio -> "AUDIO"
        else -> "FILE"
    }

    fun resolveSourceTypeTag(file: CloudFileEntity): String = when {
        file.relativePath?.contains("takeout", ignoreCase = true) == true -> "TAKEOUT"
        file.isCloudBackedUp -> "CLOUD"
        else -> "LOCAL"
    }

    fun buildAudioArtCacheKey(file: CloudFileEntity, sizeBucketPx: Int = 0): String {
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(12) ?: "nosha"
        val stableId = "${safeToken(file.internalId, 32)}_${file.telegramChannelId}_${file.telegramMessageId}_v${file.versionNumber}_${shaPrefix}"
        return com.example.storage.ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
            storageSource = resolveSourceTypeTag(file),
            stableUniqueIdOrHash = stableId,
            sizeBucketPx = sizeBucketPx
        )
    }

    fun coilCacheKey(scope: String, file: CloudFileEntity, localFile: File? = null): String {
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        val fileToken = if (localFile != null) {
            "${localFile.name}_${localFile.lastModified()}_${localFile.length()}"
        } else {
            val remote = file.telegramRemoteFileId?.takeIf { it.isNotBlank() }
            remote?.let { "tg_${safeToken(it, 48)}" } ?: "cloud_${file.telegramFileId ?: 0}"
        }
        val verToken = "v${file.versionNumber}_${shaPrefix}"
        val mediaType = resolveMediaTypeTag(file)
        val sourceType = resolveSourceTypeTag(file)
        return if (file.isAudio) {
            com.example.storage.ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
                storageSource = sourceType,
                stableUniqueIdOrHash = "${scope}_${safeToken(file.internalId, 36)}_${file.telegramChannelId}_${file.telegramMessageId}_${verToken}_${safeToken(fileToken, 40)}"
            )
        } else {
            com.example.storage.ThumbnailCacheKeyBuilder.buildMediaThumbKeyV2(
                mediaType = mediaType,
                sourceType = sourceType,
                stableUniqueId = "${safeToken(file.internalId, 36)}_${file.telegramChannelId}_${file.telegramMessageId}_${file.fileSize}",
                versionOrChecksum = "${verToken}_${safeToken(scope, 20)}_${safeToken(fileToken, 24)}"
            )
        }
    }

    /**
     * Zero-I/O variant of [coilCacheKey] safe for Compose composition during rapid grid scrolling.
     * Avoids synchronous `File.lastModified()` / `File.length()` stat() calls on the main thread
     * while still keying on entity version, file size, SHA-256 prefix, and resolved cache path.
     */
    fun coilCacheKeyNoStat(scope: String, file: CloudFileEntity, localPath: String? = null): String {
        val shaPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
        val fileToken = if (!localPath.isNullOrBlank()) {
            File(localPath).name
        } else {
            val remote = file.telegramRemoteFileId?.takeIf { it.isNotBlank() }
            remote?.let { "tg_${safeToken(it, 48)}" } ?: "cloud_${file.telegramFileId ?: 0}"
        }
        val verToken = "v${file.versionNumber}_${shaPrefix}"
        val mediaType = resolveMediaTypeTag(file)
        val sourceType = resolveSourceTypeTag(file)
        return if (file.isAudio) {
            com.example.storage.ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
                storageSource = sourceType,
                stableUniqueIdOrHash = "${scope}_${safeToken(file.internalId, 36)}_${file.telegramChannelId}_${file.telegramMessageId}_${verToken}_${safeToken(fileToken, 36)}"
            )
        } else {
            com.example.storage.ThumbnailCacheKeyBuilder.buildMediaThumbKeyV2(
                mediaType = mediaType,
                sourceType = sourceType,
                stableUniqueId = "${safeToken(file.internalId, 36)}_${file.telegramChannelId}_${file.telegramMessageId}_${file.fileSize}",
                versionOrChecksum = "${verToken}_${safeToken(scope, 20)}_${safeToken(fileToken, 24)}"
            )
        }
    }

    /**
     * Stable thumbnail cache key anchored on mediaType, sourceType, Telegram's persistent unique
     * file ID, version/checksum, and normalized size bucket so URL/fileId rotation never
     * invalidates cached thumbnails and mismatched items never collide.
     */
    fun buildStableThumbnailCacheKey(file: CloudFileEntity, sizeBucketPx: Int): String =
        if (file.isAudio) {
            buildAudioArtCacheKey(file, sizeBucketPx)
        } else {
            com.example.storage.ThumbnailCacheKeyBuilder.buildStableThumbnailKey(
                thumbnailRemoteFileId = file.thumbnailRemoteFileId,
                telegramRemoteFileId = file.telegramRemoteFileId,
                channelId = file.telegramChannelId,
                messageId = file.telegramMessageId,
                versionNumber = file.versionNumber,
                sizeBucketPx = sizeBucketPx,
                mediaType = resolveMediaTypeTag(file),
                sourceType = resolveSourceTypeTag(file),
                checksumPrefix = file.sha256Hash.takeIf { it.isNotBlank() }?.take(8) ?: "nosha"
            )
        }
}
