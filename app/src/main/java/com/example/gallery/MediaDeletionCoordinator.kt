package com.example.gallery

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/**
 * Explicit lifecycle state for gallery media deletion / trash operations.
 */
enum class MediaDeletionState {
    NORMAL,
    PENDING_TRASH,
    TRASHED,
    RESTORING,
    ERROR
}

/**
 * Partitioned deletion plan keeping local-only, cloud-only, and backed-up (both) items distinct
 * so selecting "Delete device copy only" can never delete cloud backups.
 */
data class DeleteBatchPlan(
    val localTargets: List<DeviceMediaItem> = emptyList(),
    val cloudOnlyIds: List<String> = emptyList(),
    val backedUpCloudIds: List<String> = emptyList()
) {
    val hasBackedUpLocal: Boolean get() = backedUpCloudIds.isNotEmpty()
    val hasLocalTargets: Boolean get() = localTargets.isNotEmpty()
    val hasCloudOnly: Boolean get() = cloudOnlyIds.isNotEmpty()
    val isEmpty: Boolean get() = localTargets.isEmpty() && cloudOnlyIds.isEmpty() && backedUpCloudIds.isEmpty()

    companion object {
        fun fromSelection(selectedItems: List<UnifiedGalleryItem>): DeleteBatchPlan {
            val localTargets = ArrayList<DeviceMediaItem>()
            val cloudOnlyIds = LinkedHashSet<String>()
            val backedUpCloudIds = LinkedHashSet<String>()
            val seenDeviceKeys = HashSet<String>()

            for (item in selectedItems) {
                val dev = item.deviceItem
                val cloud = item.cloudFile
                if (dev != null) {
                    if (seenDeviceKeys.add(dev.uniqueKey)) {
                        localTargets.add(dev)
                    }
                    if (item.isBackedUp && cloud != null && cloud.internalId.isNotBlank()) {
                        backedUpCloudIds.add(cloud.internalId)
                    }
                } else if (cloud != null && cloud.internalId.isNotBlank()) {
                    cloudOnlyIds.add(cloud.internalId)
                }
            }
            return DeleteBatchPlan(
                localTargets = localTargets,
                cloudOnlyIds = cloudOnlyIds.toList(),
                backedUpCloudIds = backedUpCloudIds.toList()
            )
        }
    }
}

/**
 * Thread-safe coordinator tracking per-item deletion states, preventing duplicate/concurrent
 * deletion requests, and publishing optimistic hidden sets so UI counts/grids update immediately.
 */
class MediaDeletionCoordinator {
    private val lock = Any()
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()

    private val _states = MutableStateFlow<Map<String, MediaDeletionState>>(emptyMap())
    val states: StateFlow<Map<String, MediaDeletionState>> = _states.asStateFlow()

    private val _hiddenDeviceKeys = MutableStateFlow<Set<String>>(emptySet())
    val hiddenDeviceKeys: StateFlow<Set<String>> = _hiddenDeviceKeys.asStateFlow()

    private val _hiddenCloudIds = MutableStateFlow<Set<String>>(emptySet())
    val hiddenCloudIds: StateFlow<Set<String>> = _hiddenCloudIds.asStateFlow()

    /**
     * Atomically reserves [stableKeys] for deletion. Returns only keys that were not already
     * in flight, preventing duplicate deletion requests on rapid double-taps or concurrent callbacks.
     */
    fun tryBeginTrash(
        stableKeys: Collection<String>,
        deviceKeys: Collection<String> = emptyList(),
        cloudIds: Collection<String> = emptyList()
    ): List<String> {
        val reserved = ArrayList<String>(stableKeys.size)
        synchronized(lock) {
            for (k in stableKeys) {
                if (k.isNotBlank() && inFlightKeys.add(k)) {
                    reserved.add(k)
                }
            }
            if (reserved.isEmpty()) return emptyList()
            _states.update { current ->
                val next = HashMap(current)
                reserved.forEach { next[it] = MediaDeletionState.PENDING_TRASH }
                next
            }
            if (deviceKeys.isNotEmpty()) {
                _hiddenDeviceKeys.update { it + deviceKeys.filter(String::isNotBlank) }
            }
            if (cloudIds.isNotEmpty()) {
                _hiddenCloudIds.update { it + cloudIds.filter(String::isNotBlank) }
            }
        }
        return reserved
    }

    fun hideOptimistically(
        deviceKeys: Collection<String> = emptyList(),
        cloudIds: Collection<String> = emptyList()
    ) {
        val validDev = deviceKeys.filter(String::isNotBlank)
        val validCloud = cloudIds.filter(String::isNotBlank)
        if (validDev.isEmpty() && validCloud.isEmpty()) return
        synchronized(lock) {
            if (validDev.isNotEmpty()) {
                _hiddenDeviceKeys.update { it + validDev }
            }
            if (validCloud.isNotEmpty()) {
                _hiddenCloudIds.update { it + validCloud }
            }
        }
    }

    fun markTrashed(
        stableKeys: Collection<String>,
        deviceKeys: Collection<String> = emptyList(),
        cloudIds: Collection<String> = emptyList()
    ) {
        synchronized(lock) {
            stableKeys.forEach { inFlightKeys.remove(it) }
            _states.update { current ->
                val next = HashMap(current)
                stableKeys.filter(String::isNotBlank).forEach { next[it] = MediaDeletionState.TRASHED }
                next
            }
            if (deviceKeys.isNotEmpty()) {
                _hiddenDeviceKeys.update { it + deviceKeys.filter(String::isNotBlank) }
            }
            if (cloudIds.isNotEmpty()) {
                _hiddenCloudIds.update { it + cloudIds.filter(String::isNotBlank) }
            }
        }
    }

    fun rollback(
        stableKeys: Collection<String> = emptyList(),
        deviceKeys: Collection<String> = emptyList(),
        cloudIds: Collection<String> = emptyList(),
        markAsError: Boolean = false
    ) {
        synchronized(lock) {
            stableKeys.forEach { inFlightKeys.remove(it) }
            if (stableKeys.isNotEmpty()) {
                _states.update { current ->
                    val next = HashMap(current)
                    for (k in stableKeys) {
                        if (markAsError) next[k] = MediaDeletionState.ERROR
                        else next.remove(k)
                    }
                    next
                }
            }
            if (deviceKeys.isNotEmpty()) {
                _hiddenDeviceKeys.update { it - deviceKeys.toSet() }
            }
            if (cloudIds.isNotEmpty()) {
                _hiddenCloudIds.update { it - cloudIds.toSet() }
            }
        }
    }

    fun markRestoring(
        stableKeys: Collection<String>,
        deviceKeys: Collection<String> = emptyList(),
        cloudIds: Collection<String> = emptyList()
    ) {
        synchronized(lock) {
            _states.update { current ->
                val next = HashMap(current)
                stableKeys.filter(String::isNotBlank).forEach { next[it] = MediaDeletionState.RESTORING }
                next
            }
            if (deviceKeys.isNotEmpty()) {
                _hiddenDeviceKeys.update { it - deviceKeys.toSet() }
            }
            if (cloudIds.isNotEmpty()) {
                _hiddenCloudIds.update { it - cloudIds.toSet() }
            }
        }
    }

    fun markNormal(
        stableKeys: Collection<String>,
        deviceKeys: Collection<String> = emptyList(),
        cloudIds: Collection<String> = emptyList()
    ) {
        synchronized(lock) {
            stableKeys.forEach { inFlightKeys.remove(it) }
            _states.update { current ->
                val next = HashMap(current)
                stableKeys.forEach { next.remove(it) }
                next
            }
            if (deviceKeys.isNotEmpty()) {
                _hiddenDeviceKeys.update { it - deviceKeys.toSet() }
            }
            if (cloudIds.isNotEmpty()) {
                _hiddenCloudIds.update { it - cloudIds.toSet() }
            }
        }
    }

    /**
     * Clears optimistic hidden flags once persistent Room/MediaStore flows have caught up.
     */
    fun confirmCloudIdsHiddenInDb(cloudIds: Collection<String>) {
        if (cloudIds.isEmpty()) return
        synchronized(lock) {
            _hiddenCloudIds.update { it - cloudIds.toSet() }
        }
    }

    fun confirmDeviceKeysHiddenInRepo(deviceKeys: Collection<String>) {
        if (deviceKeys.isEmpty()) return
        synchronized(lock) {
            _hiddenDeviceKeys.update { it - deviceKeys.toSet() }
        }
    }

    fun stateOf(stableKey: String): MediaDeletionState =
        _states.value[stableKey] ?: MediaDeletionState.NORMAL

    fun isInFlight(stableKey: String): Boolean = stableKey in inFlightKeys

    fun clearAll() {
        synchronized(lock) {
            inFlightKeys.clear()
            _states.value = emptyMap()
            _hiddenDeviceKeys.value = emptySet()
            _hiddenCloudIds.value = emptySet()
        }
    }
}

data class LegacyUriDeleteResult(
    val deletedUris: List<Uri> = emptyList(),
    val alreadyMissingUris: List<Uri> = emptyList(),
    val failedUris: List<Uri> = emptyList(),
    val recoverableUri: Uri? = null,
    val recoverableSender: IntentSender? = null,
    val remainingUris: List<Uri> = emptyList(),
    val lastErrorMessage: String? = null
) {
    val succeededUris: List<Uri> get() = deletedUris + alreadyMissingUris
}

/**
 * Unified Android MediaStore Trash / Delete helper supporting:
 * - Android 11+ (API 30+): `MediaStore.createTrashRequest(..., isTrashed = true)` for Trash.
 * - Android 10 (API 29): `ContentResolver.delete` with proper `RecoverableSecurityException`
 *   authorization and retry flow (never claiming items were deleted after a `break`).
 * - Android 8–9 (API 26–28): safe per-URI `ContentResolver.delete` with `FileNotFoundException`
 *   and `SecurityException` isolation.
 */
object PlatformMediaTrashHelper {
    private const val TAG = "PlatformMediaTrash"

    fun filterValidMediaUris(uris: Collection<Uri?>): List<Uri> {
        val seen = LinkedHashSet<Uri>()
        for (uri in uris) {
            if (uri == null) continue
            val scheme = uri.scheme?.lowercase()
            if (scheme == ContentResolver.SCHEME_CONTENT && !uri.toString().isBlank()) {
                seen.add(uri)
            } else {
                Log.w(TAG, "Skipping non-content URI in MediaStore trash request: $uri")
            }
        }
        return seen.toList()
    }

    /**
     * Builds an Android 11+ system Trash `IntentSender` (`IS_TRASHED = 1`) for [uris].
     * Never silently permanently deletes items when Trash is requested.
     */
    fun createTrashIntentSender(
        contentResolver: ContentResolver,
        uris: Collection<Uri?>
    ): Result<IntentSender> {
        val validUris = filterValidMediaUris(uris)
        if (validUris.isEmpty()) {
            return Result.failure(IllegalArgumentException("No valid local media URIs to move to Trash"))
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                MediaStore.createTrashRequest(contentResolver, validUris, /* isTrashed = */ true).intentSender
            }.onFailure { err ->
                Log.e(TAG, "createTrashRequest failed for ${validUris.size} URI(s)", err)
            }
        } else {
            Result.failure(UnsupportedOperationException("MediaStore.createTrashRequest requires Android 11+"))
        }
    }

    /**
     * Deletes/removes valid URIs on API <= 29, stopping cleanly at the first
     * `RecoverableSecurityException` and returning `remainingUris` so the caller can retry
     * after the user authorizes permission.
     */
    suspend fun executeLegacyDeleteBatch(
        contentResolver: ContentResolver,
        uris: Collection<Uri?>
    ): LegacyUriDeleteResult = withContext(Dispatchers.IO) {
        val validUris = filterValidMediaUris(uris)
        if (validUris.isEmpty()) return@withContext LegacyUriDeleteResult()

        val deleted = ArrayList<Uri>()
        val missing = ArrayList<Uri>()
        val failed = ArrayList<Uri>()
        var lastError: String? = null

        for (index in validUris.indices) {
            val uri = validUris[index]
            try {
                val rows = contentResolver.delete(uri, null, null)
                if (rows > 0) {
                    deleted.add(uri)
                } else {
                    if (isUriMissingOrTrashed(contentResolver, uri)) {
                        missing.add(uri)
                    } else {
                        failed.add(uri)
                        lastError = "Item could not be deleted"
                    }
                }
            } catch (sec: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sec is RecoverableSecurityException) {
                    return@withContext LegacyUriDeleteResult(
                        deletedUris = deleted,
                        alreadyMissingUris = missing,
                        failedUris = failed,
                        recoverableUri = uri,
                        recoverableSender = sec.userAction.actionIntent.intentSender,
                        remainingUris = validUris.subList(index, validUris.size).toList(),
                        lastErrorMessage = sec.message
                    )
                }
                Log.w(TAG, "SecurityException deleting $uri", sec)
                failed.add(uri)
                lastError = "Permission required to delete this item"
            } catch (fnf: FileNotFoundException) {
                Log.w(TAG, "URI already missing during delete: $uri", fnf)
                missing.add(uri)
            } catch (iae: IllegalArgumentException) {
                Log.w(TAG, "Invalid URI during delete: $uri", iae)
                missing.add(uri)
            } catch (t: Throwable) {
                Log.e(TAG, "Unexpected error deleting $uri", t)
                failed.add(uri)
                lastError = t.localizedMessage ?: "Delete failed"
            }
        }

        LegacyUriDeleteResult(
            deletedUris = deleted,
            alreadyMissingUris = missing,
            failedUris = failed,
            lastErrorMessage = lastError
        )
    }

    /**
     * Checks whether a MediaStore URI is absent or already marked `IS_TRASHED = 1`.
     * Useful both to verify API 30+ trash success and to reconcile stale URIs.
     */
    fun isUriMissingOrTrashed(contentResolver: ContentResolver, uri: Uri): Boolean {
        return try {
            val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED)
            } else {
                arrayOf(MediaStore.MediaColumns._ID)
            }
            contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val trashIdx = cursor.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                    if (trashIdx >= 0 && cursor.getInt(trashIdx) == 1) return true
                }
                false
            } ?: true
        } catch (_: FileNotFoundException) {
            true
        } catch (_: IllegalArgumentException) {
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Could not verify MediaStore state for $uri", t)
            false
        }
    }

    /**
     * After `createTrashRequest` returns `RESULT_OK`, verifies which URIs actually moved to
     * Trash or disappeared so failed items can be rolled back accurately.
     */
    suspend fun filterVerifiedTrashedOrGone(
        contentResolver: ContentResolver,
        items: List<DeviceMediaItem>
    ): Pair<List<DeviceMediaItem>, List<DeviceMediaItem>> = withContext(Dispatchers.IO) {
        val succeeded = ArrayList<DeviceMediaItem>(items.size)
        val stillActive = ArrayList<DeviceMediaItem>()
        for (item in items) {
            val uri = runCatching { item.contentUri() }.getOrNull()
            if (uri == null || isUriMissingOrTrashed(contentResolver, uri)) {
                succeeded.add(item)
            } else {
                stillActive.add(item)
            }
        }
        succeeded to stillActive
    }
}
