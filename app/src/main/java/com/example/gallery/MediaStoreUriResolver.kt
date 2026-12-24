package com.example.gallery

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.core.util.HashUtils
import com.example.database.MediaItemEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Classifies why an original media URI could not be opened so the UI and database
 * distinguish genuinely deleted photos from revoked permissions, unmounted storage,
 * cloud-backed placeholders, corrupted files, and missing MediaStore rows.
 */
enum class MediaUnavailableReason(val statusCode: String, val userMessage: String) {
    DELETED(
        statusCode = "DELETED",
        userMessage = "This image was deleted from the device."
    ),
    PERMISSION_DENIED(
        statusCode = "PERMISSION_DENIED",
        userMessage = "Gallery permission is required to view this image."
    ),
    STORAGE_UNAVAILABLE(
        statusCode = "STORAGE_UNAVAILABLE",
        userMessage = "Storage volume is temporarily unavailable."
    ),
    CLOUD_UNAVAILABLE(
        statusCode = "CLOUD_UNAVAILABLE",
        userMessage = "Cloud-backed image is currently unavailable."
    ),
    CORRUPTED(
        statusCode = "CORRUPTED",
        userMessage = "This image file appears damaged or unreadable."
    ),
    MISSING_ENTRY(
        statusCode = "MISSING_ENTRY",
        userMessage = "Original image could not be found in MediaStore."
    )
}

data class MediaRecoveryQuery(
    val mediaId: String,
    val staleUri: String? = null,
    val mediaStoreId: Long = 0L,
    val displayName: String = "",
    val sizeBytes: Long = 0L,
    val dateTakenMs: Long = 0L,
    val dateModifiedSec: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String = "",
    val isVideo: Boolean = false,
    val relativePath: String? = null,
    val volumeName: String? = null,
    val bucketName: String? = null,
    val expectedSha256: String = ""
)

data class MediaStoreCandidate(
    val mediaStoreId: Long,
    val contentUriString: String,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val sizeBytes: Long,
    val dateTakenMs: Long,
    val dateModifiedSec: Long,
    val dateAddedSec: Long,
    val width: Int,
    val height: Int,
    val bucketId: String,
    val bucketName: String,
    val relativePath: String?,
    val volumeName: String? = null,
    val computedSha256: String? = null
) {
    fun toDeviceMediaItem(): DeviceMediaItem {
        val prefix = if (isVideo) "vid" else "img"
        return DeviceMediaItem(
            uniqueKey = "${prefix}_$mediaStoreId",
            mediaStoreId = mediaStoreId,
            contentUriString = contentUriString,
            displayName = displayName,
            mimeType = mimeType,
            isVideo = isVideo,
            dateTakenMs = dateTakenMs,
            dateModifiedSec = dateModifiedSec,
            dateAddedSec = dateAddedSec,
            sortTimestampMs = DeviceMediaTimelineHelper.resolveMediaSortTimestampMs(
                dateTakenMs = dateTakenMs,
                dateModifiedSec = dateModifiedSec,
                dateAddedSec = dateAddedSec
            ),
            durationMs = 0L,
            sizeBytes = sizeBytes,
            width = width,
            height = height,
            bucketId = bucketId,
            bucketName = bucketName,
            relativePath = relativePath,
            volumeName = volumeName
        )
    }
}

sealed interface UriVerificationOutcome {
    data class Readable(val uriString: String) : UriVerificationOutcome
    data class Unreadable(val kind: MediaUnavailableReason, val detail: String? = null) : UriVerificationOutcome
}

sealed interface UriRecoveryResult {
    data class Valid(
        val uriString: String,
        val matchedItem: DeviceMediaItem? = null
    ) : UriRecoveryResult

    data class Recovered(
        val uriString: String,
        val matchedItem: DeviceMediaItem,
        val matchReason: String
    ) : UriRecoveryResult

    data class Unavailable(
        val reason: String = MediaUnavailableReason.MISSING_ENTRY.userMessage,
        val kind: MediaUnavailableReason = MediaUnavailableReason.MISSING_ENTRY
    ) : UriRecoveryResult
}

/**
 * Pure candidate scoring & matching logic used by [MediaStoreUriResolver] and unit tests.
 * Never matches two photos solely by matching filenames (even within the same folder/MIME type).
 */
object MediaRecoveryMatcher {

    const val MIN_CONFIDENCE_SCORE = 135

    fun extractMediaStoreId(uriString: String?): Long {
        if (uriString.isNullOrBlank()) return 0L
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return 0L
        if (!parsed.authority.equals(MediaStore.AUTHORITY, ignoreCase = true)) return 0L
        return parsed.lastPathSegment?.toLongOrNull()?.takeIf { it > 0L } ?: 0L
    }

    fun extractVolumeName(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        if (!parsed.authority.equals(MediaStore.AUTHORITY, ignoreCase = true)) return null
        return parsed.pathSegments?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    fun normalizeFileStem(name: String): String {
        val trimmed = name.trim().lowercase(Locale.US)
        val dotIdx = trimmed.lastIndexOf('.')
        val noExt = if (dotIdx > 0) trimmed.substring(0, dotIdx) else trimmed
        // Strip common duplicate suffixes like " (1)" or "-1"
        return noExt.replace(Regex("""(\s*\(\d+\)|-\d+)$"""), "").trim()
    }

    fun scoreCandidate(
        query: MediaRecoveryQuery,
        candidate: MediaStoreCandidate
    ): Pair<Int, String> {
        if (candidate.isVideo != query.isVideo) return -1 to "media_type_mismatch"
        if (candidate.sizeBytes <= 0L) return -1 to "empty_candidate"

        var score = 0
        val reasons = ArrayList<String>(6)

        val expectedSha = query.expectedSha256.trim().lowercase(Locale.US)
        val candSha = candidate.computedSha256?.trim()?.lowercase(Locale.US).orEmpty()
        if (expectedSha.isNotBlank() && candSha.isNotBlank()) {
            if (expectedSha == candSha) {
                score += 1000
                reasons.add("sha256")
            } else {
                // Strong mismatch if cryptographic hashes disagree
                return -1 to "sha256_mismatch"
            }
        }

        val queryName = query.displayName.trim()
        val candName = candidate.displayName.trim()
        val exactNameMatch = queryName.isNotBlank() && candName.equals(queryName, ignoreCase = true)
        val stemMatch = !exactNameMatch &&
            queryName.isNotBlank() &&
            candName.isNotBlank() &&
            normalizeFileStem(queryName) == normalizeFileStem(candName)

        if (exactNameMatch) {
            score += 95
            reasons.add("display_name")
        } else if (stemMatch) {
            score += 45
            reasons.add("name_stem")
        }

        val exactSizeMatch = query.sizeBytes > 0L && candidate.sizeBytes == query.sizeBytes
        val sizeMismatch = query.sizeBytes > 0L && candidate.sizeBytes != query.sizeBytes
        if (exactSizeMatch) {
            score += 110
            reasons.add("size")
        }

        val queryTaken = normalizeEpochMs(query.dateTakenMs)
        val candTaken = normalizeEpochMs(candidate.dateTakenMs)
        val takenMatch = queryTaken > 0L && candTaken > 0L && abs(queryTaken - candTaken) <= 3_000L
        if (takenMatch) {
            score += 80
            reasons.add("date_taken")
        }

        val modMatch = query.dateModifiedSec > 0L && candidate.dateModifiedSec > 0L &&
            abs(query.dateModifiedSec - candidate.dateModifiedSec) <= 2L
        if (modMatch) {
            score += 65
            reasons.add("date_modified")
        }

        val dimsMatch = query.width > 0 && query.height > 0 &&
            candidate.width == query.width && candidate.height == query.height
        val dimsMismatch = query.width > 0 && query.height > 0 &&
            candidate.width > 0 && candidate.height > 0 &&
            (candidate.width != query.width || candidate.height != query.height)
        if (dimsMatch) {
            score += 55
            reasons.add("dimensions")
        }

        if (query.mimeType.isNotBlank() && candidate.mimeType.equals(query.mimeType, ignoreCase = true)) {
            score += 15
            reasons.add("mime")
        }

        if (!query.bucketName.isNullOrBlank() &&
            candidate.bucketName.equals(query.bucketName, ignoreCase = true)
        ) {
            score += 15
            reasons.add("bucket")
        }

        if (!query.relativePath.isNullOrBlank() &&
            candidate.relativePath?.equals(query.relativePath, ignoreCase = true) == true
        ) {
            score += 20
            reasons.add("relative_path")
        }

        if (!query.volumeName.isNullOrBlank() &&
            candidate.volumeName?.equals(query.volumeName, ignoreCase = true) == true
        ) {
            score += 15
            reasons.add("volume")
        }

        // If we don't have a matching SHA-256 and both byte sizes or pixel dimensions actively disagree,
        // reject immediately so we NEVER pair an unrelated image that merely shares a filename.
        if (!reasons.contains("sha256") && (sizeMismatch || dimsMismatch)) {
            return -1 to "content_metadata_mismatch"
        }

        // Require either verified SHA-256 OR at least one strong content fingerprint (size / date_taken /
        // date_modified / dimensions) corroborated by another independent signal.
        // Filename + folder + MIME alone is intentionally REJECTED.
        val hasStrongCorroboration =
            reasons.contains("sha256") ||
                (exactSizeMatch && (exactNameMatch || stemMatch || takenMatch || modMatch || dimsMatch)) ||
                (exactNameMatch && (takenMatch || modMatch || dimsMatch))

        if (!hasStrongCorroboration || score < MIN_CONFIDENCE_SCORE) {
            return -1 to "insufficient_confidence"
        }

        return score to reasons.joinToString("+")
    }

    fun selectBestMatch(
        query: MediaRecoveryQuery,
        candidates: List<MediaStoreCandidate>
    ): Pair<MediaStoreCandidate, String>? {
        var bestCandidate: MediaStoreCandidate? = null
        var bestScore = -1
        var bestReason = ""
        for (cand in candidates) {
            val (score, reason) = scoreCandidate(query, cand)
            if (score > bestScore) {
                bestScore = score
                bestCandidate = cand
                bestReason = reason
            }
        }
        return if (bestCandidate != null && bestScore >= MIN_CONFIDENCE_SCORE) {
            bestCandidate to bestReason
        } else {
            null
        }
    }

    private fun normalizeEpochMs(raw: Long): Long {
        if (raw <= 0L) return 0L
        return if (raw < 100_000_000_000L) raw * 1000L else raw
    }
}

@Singleton
class MediaStoreUriResolver @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val inFlightMutex = Mutex()
    private val recentUnavailableCache = ConcurrentHashMap<String, CachedFailure>()

    private data class CachedFailure(
        val timestampMs: Long,
        val kind: MediaUnavailableReason,
        val message: String
    )

    companion object {
        private const val NEGATIVE_CACHE_TTL_MS = 45_000L
        private const val MAX_NEGATIVE_CACHE_SIZE = 512
        private const val MAX_CANDIDATES_PER_QUERY = 40
        private const val MAX_SHA256_CHECKS_PER_RECOVERY = 8
    }

    fun clearNegativeCacheFor(uriOrMediaId: String? = null) {
        if (uriOrMediaId.isNullOrBlank()) {
            recentUnavailableCache.clear()
        } else {
            recentUnavailableCache.keys.removeIf { key -> key.contains(uriOrMediaId) }
        }
    }

    fun isRecentlyUnavailable(mediaId: String, uriString: String?): Boolean =
        getRecentUnavailable(mediaId, uriString) != null

    private fun getRecentUnavailable(mediaId: String, uriString: String?): CachedFailure? {
        val key = buildFailureKey(mediaId, uriString)
        val cached = recentUnavailableCache[key] ?: return null
        if (System.currentTimeMillis() - cached.timestampMs > NEGATIVE_CACHE_TTL_MS) {
            recentUnavailableCache.remove(key)
            return null
        }
        return cached
    }

    private fun markUnavailable(
        mediaId: String,
        uriString: String?,
        kind: MediaUnavailableReason,
        message: String = kind.userMessage
    ) {
        if (recentUnavailableCache.size >= MAX_NEGATIVE_CACHE_SIZE) {
            recentUnavailableCache.clear()
        }
        recentUnavailableCache[buildFailureKey(mediaId, uriString)] = CachedFailure(
            timestampMs = System.currentTimeMillis(),
            kind = kind,
            message = message
        )
    }

    private fun buildFailureKey(mediaId: String, uriString: String?): String =
        "$mediaId|${uriString.orEmpty()}"

    suspend fun verifyUriExists(uriString: String?): Boolean = withContext(Dispatchers.IO) {
        verifyUriExistsSync(uriString)
    }

    fun verifyUriExistsSync(uriString: String?): Boolean =
        verifyUriWithDiagnosisSync(uriString, isVideo = false) is UriVerificationOutcome.Readable

    fun verifyUriWithDiagnosisSync(
        uriString: String?,
        isVideo: Boolean = false
    ): UriVerificationOutcome {
        val raw = uriString?.trim()?.takeIf { it.isNotBlank() }
            ?: return UriVerificationOutcome.Unreadable(MediaUnavailableReason.MISSING_ENTRY)
        val uri = runCatching { Uri.parse(raw) }.getOrNull()
            ?: return UriVerificationOutcome.Unreadable(MediaUnavailableReason.MISSING_ENTRY)

        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path
                ?: return UriVerificationOutcome.Unreadable(MediaUnavailableReason.MISSING_ENTRY)
            val file = File(path)
            if (!file.exists()) {
                return if (!isPrimaryExternalStorageMounted()) {
                    UriVerificationOutcome.Unreadable(MediaUnavailableReason.STORAGE_UNAVAILABLE)
                } else {
                    UriVerificationOutcome.Unreadable(MediaUnavailableReason.DELETED)
                }
            }
            if (!file.isFile || file.length() <= 0L) {
                return UriVerificationOutcome.Unreadable(MediaUnavailableReason.CORRUPTED)
            }
            if (!file.canRead()) {
                return UriVerificationOutcome.Unreadable(MediaUnavailableReason.PERMISSION_DENIED)
            }
            return UriVerificationOutcome.Readable(raw)
        }

        if (!uri.scheme.equals("content", ignoreCase = true)) {
            return UriVerificationOutcome.Unreadable(MediaUnavailableReason.MISSING_ENTRY)
        }

        val hasPermission = if (isVideo) {
            GalleryPermissionHelper.canQueryVideos(context)
        } else {
            GalleryPermissionHelper.canQueryImages(context)
        }
        val isMediaStore = uri.authority.equals(MediaStore.AUTHORITY, ignoreCase = true)

        if (isMediaStore && !hasPermission) {
            return UriVerificationOutcome.Unreadable(MediaUnavailableReason.PERMISSION_DENIED)
        }

        // Check if the underlying volume is temporarily unmounted (e.g. removed SD card)
        if (isMediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val volName = MediaRecoveryMatcher.extractVolumeName(raw)
            if (!volName.isNullOrBlank() &&
                volName != MediaStore.VOLUME_EXTERNAL &&
                volName != MediaStore.VOLUME_INTERNAL &&
                !isVolumeCurrentlyMounted(volName)
            ) {
                return UriVerificationOutcome.Unreadable(MediaUnavailableReason.STORAGE_UNAVAILABLE)
            }
        }

        // Check MediaStore row state (without falsely rejecting OEM quirks when fd/stream succeeds)
        var rowExplicitlyMissing = false
        if (isMediaStore) {
            try {
                val cols = buildList {
                    add(MediaStore.MediaColumns._ID)
                    add(MediaStore.MediaColumns.SIZE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        add(MediaStore.MediaColumns.IS_PENDING)
                    }
                }.toTypedArray()
                context.contentResolver.query(uri, cols, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) {
                        rowExplicitlyMissing = true
                    } else {
                        val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 1L
                        if (size <= 0L) {
                            return UriVerificationOutcome.Unreadable(MediaUnavailableReason.CORRUPTED)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val pendingIdx = cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                            if (pendingIdx >= 0 && !cursor.isNull(pendingIdx) && cursor.getInt(pendingIdx) == 1) {
                                return UriVerificationOutcome.Unreadable(MediaUnavailableReason.STORAGE_UNAVAILABLE)
                            }
                        }
                    }
                }
            } catch (_: SecurityException) {
                return UriVerificationOutcome.Unreadable(MediaUnavailableReason.PERMISSION_DENIED)
            } catch (_: Throwable) {
                // OEM query quirk; fall through to direct openAssetFileDescriptor/openInputStream check
            }
        }

        // Direct openAssetFileDescriptor check
        var observedFailure: MediaUnavailableReason? = null
        try {
            val fdReadable = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                val len = afd.length
                when {
                    len > 0L -> true
                    len < 0L -> FileInputStream(afd.fileDescriptor).read() != -1
                    else -> false
                }
            }
            if (fdReadable == true) {
                return UriVerificationOutcome.Readable(raw)
            }
            if (fdReadable == false) {
                observedFailure = MediaUnavailableReason.CORRUPTED
            }
        } catch (_: SecurityException) {
            return UriVerificationOutcome.Unreadable(MediaUnavailableReason.PERMISSION_DENIED)
        } catch (fnf: FileNotFoundException) {
            observedFailure = classifyFileNotFound(uri, isMediaStore, rowExplicitlyMissing, fnf)
        } catch (_: Throwable) {
            // Try InputStream fallback below
        }

        // Stream fallback (DocumentProvider / FileProvider / cloud-backed virtual files)
        try {
            val streamOk = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.read() != -1
            } ?: false
            if (streamOk) {
                return UriVerificationOutcome.Readable(raw)
            }
        } catch (_: SecurityException) {
            return UriVerificationOutcome.Unreadable(MediaUnavailableReason.PERMISSION_DENIED)
        } catch (fnf: FileNotFoundException) {
            return UriVerificationOutcome.Unreadable(
                classifyFileNotFound(uri, isMediaStore, rowExplicitlyMissing, fnf),
                fnf.message
            )
        } catch (_: Throwable) {
            if (!isMediaStore) {
                return UriVerificationOutcome.Unreadable(MediaUnavailableReason.CLOUD_UNAVAILABLE)
            }
        }

        val finalKind = when {
            observedFailure != null -> observedFailure
            !isMediaStore -> MediaUnavailableReason.CLOUD_UNAVAILABLE
            rowExplicitlyMissing -> MediaUnavailableReason.MISSING_ENTRY
            !isPrimaryExternalStorageMounted() -> MediaUnavailableReason.STORAGE_UNAVAILABLE
            else -> MediaUnavailableReason.DELETED
        }
        return UriVerificationOutcome.Unreadable(finalKind)
    }

    private fun classifyFileNotFound(
        uri: Uri,
        isMediaStore: Boolean,
        rowExplicitlyMissing: Boolean,
        fnf: FileNotFoundException
    ): MediaUnavailableReason {
        val msg = fnf.message.orEmpty().lowercase(Locale.US)
        return when {
            !isMediaStore -> MediaUnavailableReason.CLOUD_UNAVAILABLE
            msg.contains("permission") || msg.contains("eacces") -> MediaUnavailableReason.PERMISSION_DENIED
            !isPrimaryExternalStorageMounted() -> MediaUnavailableReason.STORAGE_UNAVAILABLE
            msg.contains("no item at") || rowExplicitlyMissing -> MediaUnavailableReason.MISSING_ENTRY
            msg.contains("enoent") || msg.contains("no such file") -> MediaUnavailableReason.DELETED
            else -> MediaUnavailableReason.MISSING_ENTRY
        }
    }

    private fun isPrimaryExternalStorageMounted(): Boolean {
        return runCatching {
            val state = Environment.getExternalStorageState()
            state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
        }.getOrDefault(true)
    }

    private fun isVolumeCurrentlyMounted(volumeName: String): Boolean {
        if (volumeName.equals(MediaStore.VOLUME_INTERNAL, ignoreCase = true)) return true
        if (volumeName.equals(MediaStore.VOLUME_EXTERNAL, ignoreCase = true) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                volumeName.equals(MediaStore.VOLUME_EXTERNAL_PRIMARY, ignoreCase = true))
        ) {
            return isPrimaryExternalStorageMounted()
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return isPrimaryExternalStorageMounted()
        return runCatching {
            val mounted = MediaStore.getExternalVolumeNames(context)
            // Treat empty list as unknown/mounted to avoid false negatives on OEM quirks or test runners
            mounted.isEmpty() || mounted.any { it.equals(volumeName, ignoreCase = true) }
        }.getOrDefault(true)
    }

    fun getGalleryVolumeCollectionUris(isVideo: Boolean): List<Uri> {
        val uris = LinkedHashSet<Uri>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                for (vol in MediaStore.getExternalVolumeNames(context)) {
                    val colUri = if (isVideo) {
                        MediaStore.Video.Media.getContentUri(vol)
                    } else {
                        MediaStore.Images.Media.getContentUri(vol)
                    }
                    uris.add(colUri)
                }
            }
        }
        uris.add(
            if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        )
        return uris.toList()
    }

    fun getSearchCollectionUris(isVideo: Boolean): List<Uri> {
        val uris = LinkedHashSet<Uri>()
        uris.addAll(getGalleryVolumeCollectionUris(isVideo))
        uris.add(
            if (isVideo) MediaStore.Video.Media.INTERNAL_CONTENT_URI
            else MediaStore.Images.Media.INTERNAL_CONTENT_URI
        )
        return uris.toList()
    }

    suspend fun resolveOrRecover(
        entity: MediaItemEntity,
        forceRetry: Boolean = false
    ): UriRecoveryResult = resolveOrRecover(
        query = MediaRecoveryQuery(
            mediaId = entity.id,
            staleUri = entity.localUri,
            mediaStoreId = entity.mediaStoreId.takeIf { it > 0L }
                ?: MediaRecoveryMatcher.extractMediaStoreId(entity.localUri),
            displayName = entity.displayName,
            sizeBytes = entity.size,
            dateTakenMs = entity.dateTaken,
            dateModifiedSec = entity.dateModifiedSec,
            width = entity.width,
            height = entity.height,
            mimeType = entity.mimeType,
            isVideo = entity.isVideo,
            relativePath = entity.relativePath,
            volumeName = entity.volumeName
                ?: MediaRecoveryMatcher.extractVolumeName(entity.localUri),
            bucketName = entity.bucketName,
            expectedSha256 = entity.hash
        ),
        forceRetry = forceRetry
    )

    suspend fun resolveOrRecover(
        item: DeviceMediaItem,
        expectedSha256: String = "",
        forceRetry: Boolean = false
    ): UriRecoveryResult = resolveOrRecover(
        query = MediaRecoveryQuery(
            mediaId = item.uniqueKey,
            staleUri = item.contentUriString,
            mediaStoreId = item.mediaStoreId,
            displayName = item.displayName,
            sizeBytes = item.sizeBytes,
            dateTakenMs = item.dateTakenMs.takeIf { it > 0L } ?: item.sortTimestampMs,
            dateModifiedSec = item.dateModifiedSec,
            width = item.width,
            height = item.height,
            mimeType = item.mimeType,
            isVideo = item.isVideo,
            relativePath = item.relativePath,
            volumeName = item.volumeName
                ?: MediaRecoveryMatcher.extractVolumeName(item.contentUriString),
            bucketName = item.bucketName,
            expectedSha256 = expectedSha256
        ),
        forceRetry = forceRetry
    )

    suspend fun resolveOrRecover(
        query: MediaRecoveryQuery,
        forceRetry: Boolean = false
    ): UriRecoveryResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (forceRetry) {
            clearNegativeCacheFor(query.mediaId)
            query.staleUri?.let { clearNegativeCacheFor(it) }
        }

        // Step 1: Fast path verify if existing URI is still readable
        val currentUri = query.staleUri?.trim()?.takeIf { it.isNotBlank() }
        var initialFailureKind = MediaUnavailableReason.MISSING_ENTRY
        if (currentUri != null) {
            when (val check = verifyUriWithDiagnosisSync(currentUri, query.isVideo)) {
                is UriVerificationOutcome.Readable -> {
                    recentUnavailableCache.remove(buildFailureKey(query.mediaId, currentUri))
                    return@withContext UriRecoveryResult.Valid(uriString = check.uriString)
                }
                is UriVerificationOutcome.Unreadable -> {
                    initialFailureKind = check.kind
                    // If permission is revoked, do not waste IO searching MediaStore.
                    // For STORAGE_UNAVAILABLE on one volume, still search remaining mounted volumes
                    // in case the photo was moved to primary storage.
                    if (check.kind == MediaUnavailableReason.PERMISSION_DENIED) {
                        markUnavailable(query.mediaId, currentUri, check.kind)
                        return@withContext UriRecoveryResult.Unavailable(
                            reason = check.kind.userMessage,
                            kind = check.kind
                        )
                    }
                }
            }
        }

        // Step 2: Respect negative cache TTL to prevent infinite retry loops
        if (!forceRetry) {
            getRecentUnavailable(query.mediaId, currentUri)?.let { cached ->
                return@withContext UriRecoveryResult.Unavailable(
                    reason = cached.message,
                    kind = cached.kind
                )
            }
        }

        inFlightMutex.withLock {
            currentCoroutineContext().ensureActive()
            if (currentUri != null) {
                when (val recheck = verifyUriWithDiagnosisSync(currentUri, query.isVideo)) {
                    is UriVerificationOutcome.Readable -> {
                        recentUnavailableCache.remove(buildFailureKey(query.mediaId, currentUri))
                        return@withLock UriRecoveryResult.Valid(uriString = recheck.uriString)
                    }
                    is UriVerificationOutcome.Unreadable -> {
                        initialFailureKind = recheck.kind
                        if (recheck.kind == MediaUnavailableReason.PERMISSION_DENIED) {
                            markUnavailable(query.mediaId, currentUri, recheck.kind)
                            return@withLock UriRecoveryResult.Unavailable(
                                reason = recheck.kind.userMessage,
                                kind = recheck.kind
                            )
                        }
                    }
                }
            }
            if (!forceRetry) {
                getRecentUnavailable(query.mediaId, currentUri)?.let { cached ->
                    return@withLock UriRecoveryResult.Unavailable(
                        reason = cached.message,
                        kind = cached.kind
                    )
                }
            }

            val hasPermission = if (query.isVideo) {
                GalleryPermissionHelper.canQueryVideos(context)
            } else {
                GalleryPermissionHelper.canQueryImages(context)
            }
            if (!hasPermission) {
                val kind = MediaUnavailableReason.PERMISSION_DENIED
                markUnavailable(query.mediaId, currentUri, kind)
                return@withLock UriRecoveryResult.Unavailable(reason = kind.userMessage, kind = kind)
            }

            val candidates = LinkedHashMap<String, MediaStoreCandidate>()
            val collections = getSearchCollectionUris(query.isVideo)
            val effectiveId = query.mediaStoreId.takeIf { it > 0L }
                ?: MediaRecoveryMatcher.extractMediaStoreId(currentUri)

            // Step 3: Check exact MediaStore _ID across other volumes (e.g. internal/SD card/external_primary)
            if (effectiveId > 0L) {
                for (collection in collections) {
                    currentCoroutineContext().ensureActive()
                    queryCandidates(
                        collectionUri = collection,
                        isVideo = query.isVideo,
                        selection = "${MediaStore.MediaColumns._ID} = ?",
                        selectionArgs = arrayOf(effectiveId.toString())
                    ).forEach { cand ->
                        if (cand.contentUriString != currentUri && verifyUriExistsSync(cand.contentUriString)) {
                            candidates[cand.contentUriString] = cand
                        }
                    }
                }
            }

            // Step 4A: Search by DISPLAY_NAME (moved or restored files with new MediaStore _ID)
            val cleanName = query.displayName.trim()
            if (cleanName.isNotBlank()) {
                for (collection in collections) {
                    currentCoroutineContext().ensureActive()
                    queryCandidates(
                        collectionUri = collection,
                        isVideo = query.isVideo,
                        selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                        selectionArgs = arrayOf(cleanName)
                    ).forEach { cand ->
                        if (cand.contentUriString != currentUri && verifyUriExistsSync(cand.contentUriString)) {
                            candidates.putIfAbsent(cand.contentUriString, cand)
                        }
                    }
                }
            }

            // Step 4B: Search by exact SIZE (renamed files with identical bytes)
            if (query.sizeBytes > 0L) {
                for (collection in collections) {
                    currentCoroutineContext().ensureActive()
                    queryCandidates(
                        collectionUri = collection,
                        isVideo = query.isVideo,
                        selection = "${MediaStore.MediaColumns.SIZE} = ?",
                        selectionArgs = arrayOf(query.sizeBytes.toString())
                    ).forEach { cand ->
                        if (cand.contentUriString != currentUri && verifyUriExistsSync(cand.contentUriString)) {
                            candidates.putIfAbsent(cand.contentUriString, cand)
                        }
                    }
                }
            }

            // Step 4C: Search by DATE_TAKEN window (+/- 3s) if still no candidate
            val normalizedTaken = if (query.dateTakenMs in 1L..99_999_999_999L) {
                query.dateTakenMs * 1000L
            } else {
                query.dateTakenMs
            }
            if (candidates.isEmpty() && normalizedTaken > 0L) {
                val minTaken = (normalizedTaken - 3_000L).coerceAtLeast(0L)
                val maxTaken = normalizedTaken + 3_000L
                for (collection in collections) {
                    currentCoroutineContext().ensureActive()
                    queryCandidates(
                        collectionUri = collection,
                        isVideo = query.isVideo,
                        selection = "${MediaStore.MediaColumns.DATE_TAKEN} BETWEEN ? AND ?",
                        selectionArgs = arrayOf(minTaken.toString(), maxTaken.toString())
                    ).forEach { cand ->
                        if (cand.contentUriString != currentUri && verifyUriExistsSync(cand.contentUriString)) {
                            candidates.putIfAbsent(cand.contentUriString, cand)
                        }
                    }
                }
            }

            // Step 4D: Search by DATE_MODIFIED window (+/- 2s) for screenshots/PNGs lacking DATE_TAKEN
            if (candidates.isEmpty() && query.dateModifiedSec > 0L) {
                val minMod = (query.dateModifiedSec - 2L).coerceAtLeast(0L)
                val maxMod = query.dateModifiedSec + 2L
                for (collection in collections) {
                    currentCoroutineContext().ensureActive()
                    queryCandidates(
                        collectionUri = collection,
                        isVideo = query.isVideo,
                        selection = "${MediaStore.MediaColumns.DATE_MODIFIED} BETWEEN ? AND ?",
                        selectionArgs = arrayOf(minMod.toString(), maxMod.toString())
                    ).forEach { cand ->
                        if (cand.contentUriString != currentUri && verifyUriExistsSync(cand.contentUriString)) {
                            candidates.putIfAbsent(cand.contentUriString, cand)
                        }
                    }
                }
            }

            // Enrich top size-compatible candidates with SHA-256 (bounded to prevent IO stalls)
            if (query.expectedSha256.isNotBlank() && candidates.isNotEmpty()) {
                var checks = 0
                for ((uriKey, cand) in candidates.entries.toList()) {
                    currentCoroutineContext().ensureActive()
                    if (checks >= MAX_SHA256_CHECKS_PER_RECOVERY) break
                    if (cand.computedSha256 == null &&
                        (query.sizeBytes <= 0L || cand.sizeBytes == query.sizeBytes)
                    ) {
                        candidates[uriKey] = cand.copy(computedSha256 = computeUriSha256(uriKey))
                        checks++
                    }
                }
            }

            val best = MediaRecoveryMatcher.selectBestMatch(query, candidates.values.toList())
            if (best != null) {
                val (matched, reason) = best
                clearNegativeCacheFor(query.mediaId)
                currentUri?.let { clearNegativeCacheFor(it) }
                return@withLock UriRecoveryResult.Recovered(
                    uriString = matched.contentUriString,
                    matchedItem = matched.toDeviceMediaItem(),
                    matchReason = reason
                )
            }

            val failureKind = when {
                initialFailureKind == MediaUnavailableReason.CORRUPTED -> MediaUnavailableReason.CORRUPTED
                initialFailureKind == MediaUnavailableReason.CLOUD_UNAVAILABLE -> MediaUnavailableReason.CLOUD_UNAVAILABLE
                initialFailureKind == MediaUnavailableReason.DELETED -> MediaUnavailableReason.DELETED
                !isPrimaryExternalStorageMounted() -> MediaUnavailableReason.STORAGE_UNAVAILABLE
                else -> MediaUnavailableReason.MISSING_ENTRY
            }
            markUnavailable(query.mediaId, currentUri, failureKind)
            UriRecoveryResult.Unavailable(
                reason = failureKind.userMessage,
                kind = failureKind
            )
        }
    }

    private fun computeUriSha256(uriString: String): String? {
        return runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                HashUtils.sha256(stream)
            }
        }.getOrNull()
    }

    private fun queryCandidates(
        collectionUri: Uri,
        isVideo: Boolean,
        selection: String,
        selectionArgs: Array<String>
    ): List<MediaStoreCandidate> {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.BUCKET_ID)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
                add(MediaStore.MediaColumns.VOLUME_NAME)
            }
        }.toTypedArray()

        val fullSelection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "($selection) AND ${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        } else {
            "($selection) AND ${MediaStore.MediaColumns.SIZE} > 0"
        }

        val results = ArrayList<MediaStoreCandidate>(4)
        try {
            context.contentResolver.query(
                collectionUri,
                projection,
                fullSelection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val takenCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val addCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val widthCol = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val bucketIdCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1
                val volumeCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                } else -1

                while (cursor.moveToNext() && results.size < MAX_CANDIDATES_PER_QUERY) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val volName = cursor.safeString(volumeCol)
                    val itemBaseUri = if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        !volName.isNullOrBlank() &&
                        volName != MediaStore.VOLUME_EXTERNAL &&
                        volName != MediaStore.VOLUME_EXTERNAL_PRIMARY
                    ) {
                        runCatching {
                            if (isVideo) MediaStore.Video.Media.getContentUri(volName)
                            else MediaStore.Images.Media.getContentUri(volName)
                        }.getOrDefault(collectionUri)
                    } else {
                        collectionUri
                    }
                    val itemUri = ContentUris.withAppendedId(itemBaseUri, id).toString()
                    val relPath = cursor.safeString(relPathCol)
                    val bucketName = cursor.safeString(bucketNameCol)
                        ?: relPath?.trim('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                        ?: if (isVideo) "Videos" else "Camera"
                    results.add(
                        MediaStoreCandidate(
                            mediaStoreId = id,
                            contentUriString = itemUri,
                            displayName = cursor.safeString(nameCol) ?: if (isVideo) "VID_$id.mp4" else "IMG_$id.jpg",
                            mimeType = cursor.safeString(mimeCol)?.takeIf { it.isNotBlank() }
                                ?: if (isVideo) "video/mp4" else "image/jpeg",
                            isVideo = isVideo,
                            sizeBytes = cursor.safeLong(sizeCol),
                            dateTakenMs = cursor.safeLong(takenCol),
                            dateModifiedSec = cursor.safeLong(modCol),
                            dateAddedSec = cursor.safeLong(addCol),
                            width = cursor.safeInt(widthCol),
                            height = cursor.safeInt(heightCol),
                            bucketId = cursor.safeString(bucketIdCol) ?: bucketName,
                            bucketName = bucketName,
                            relativePath = relPath,
                            volumeName = volName ?: MediaRecoveryMatcher.extractVolumeName(itemUri)
                        )
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        return results
    }

    private fun Cursor.safeString(colIndex: Int): String? {
        if (colIndex < 0 || isNull(colIndex)) return null
        return runCatching { getString(colIndex) }.getOrNull()
    }

    private fun Cursor.safeLong(colIndex: Int): Long {
        if (colIndex < 0 || isNull(colIndex)) return 0L
        return runCatching { getLong(colIndex) }.getOrDefault(0L)
    }

    private fun Cursor.safeInt(colIndex: Int): Int {
        if (colIndex < 0 || isNull(colIndex)) return 0
        return runCatching { getInt(colIndex) }.getOrDefault(0)
    }
}
