package com.example.viewer

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.gallery.DeviceMediaItem
import com.example.gallery.PlatformMediaTrashHelper
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.UriRecoveryResult
import com.example.gallery.VaultViewModel
import com.example.storage.CloudViewTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure mapper converting [UnifiedGalleryItem] / [CloudFileEntity] / [DeviceMediaItem] lists into
 * live [MediaItemEntity] lists merged with reactive Room `media_items` state (favorites, live
 * backup progress %, playback position, subtitle URI, trash state, album/vault assignments).
 */
object UnifiedMediaEntityMapper {

    fun fromUnifiedGalleryItems(
        unifiedItems: List<UnifiedGalleryItem>,
        roomItemsById: Map<String, MediaItemEntity>
    ): List<MediaItemEntity> {
        val t0 = SystemClock.elapsedRealtime()
        val result = unifiedItems.mapNotNull { item ->
            val room = roomItemsById[item.stableKey]
            if (room?.trashedAt != null || room?.isVaultLocked == true) {
                return@mapNotNull null
            }
            val dev = item.deviceItem
            val cloud = item.cloudFile
            val backupState = when {
                room != null -> room.backupState
                item.isBackedUp -> MediaBackupState.BACKED_UP.name
                else -> MediaBackupState.NOT_BACKED_UP.name
            }
            val localUri = dev?.contentUriString
                ?: cloud?.localCachedPath?.takeIf { it.isNotBlank() }?.let { Uri.fromFile(File(it)).toString() }
                ?: room?.localUri

            MediaItemEntity(
                id = item.stableKey,
                cloudInternalId = cloud?.internalId ?: room?.cloudInternalId,
                deviceUniqueKey = dev?.uniqueKey ?: room?.deviceUniqueKey,
                telegramFileId = cloud?.telegramFileId ?: room?.telegramFileId,
                telegramMessageId = cloud?.telegramMessageId ?: room?.telegramMessageId,
                telegramChannelId = cloud?.telegramChannelId ?: room?.telegramChannelId,
                localUri = localUri,
                displayName = room?.displayName ?: item.displayName,
                mimeType = item.mimeType,
                type = if (item.isVideo) MediaItemType.VIDEO.name else MediaItemType.PHOTO.name,
                size = item.sizeBytes,
                width = dev?.width?.takeIf { it > 0 } ?: cloud?.mediaWidth ?: room?.width ?: 0,
                height = dev?.height?.takeIf { it > 0 } ?: cloud?.mediaHeight ?: room?.height ?: 0,
                durationMs = item.durationMs,
                dateTaken = item.sortTimestampMs,
                bucketName = item.bucketName,
                favorite = room?.favorite ?: cloud?.isFavorite ?: false,
                backupState = backupState,
                uploadProgress = room?.uploadProgress ?: if (item.isBackedUp) 100 else 0,
                hash = room?.hash?.takeIf { it.isNotBlank() } ?: cloud?.sha256Hash.orEmpty(),
                albumId = room?.albumId ?: cloud?.albumId,
                isVaultLocked = room?.isVaultLocked ?: cloud?.isVaultLocked ?: false,
                trashedAt = room?.trashedAt,
                trashedScope = room?.trashedScope,
                playbackPositionMs = room?.playbackPositionMs ?: 0L,
                subtitleUri = room?.subtitleUri,
                lastError = room?.lastError,
                relativePath = dev?.relativePath ?: room?.relativePath,
                volumeName = dev?.volumeName ?: room?.volumeName,
                dateModifiedSec = dev?.dateModifiedSec?.takeIf { it > 0L } ?: room?.dateModifiedSec ?: 0L,
                mediaStoreId = dev?.mediaStoreId?.takeIf { it > 0L } ?: room?.mediaStoreId ?: 0L,
                uriStatus = if (dev != null) "VALID" else (room?.uriStatus ?: "UNKNOWN"),
                updatedAt = room?.updatedAt ?: item.sortTimestampMs
            )
        }
        Log.i(
            "TV_VIEWER_PERF",
            "mapper=unified in=${unifiedItems.size} out=${result.size} existsChecks=0 ms=${SystemClock.elapsedRealtime() - t0}"
        )
        return result
    }

    fun fromCloudFiles(
        files: List<CloudFileEntity>,
        roomItemsById: Map<String, MediaItemEntity>,
        roomItemsByCloudId: Map<String, MediaItemEntity>
    ): List<MediaItemEntity> {
        val t0 = SystemClock.elapsedRealtime()
        val result = files.mapNotNull { cloud ->
            if (cloud.isDeleted) return@mapNotNull null
            val stableId = "cloud_${cloud.internalId}"
            val room = roomItemsByCloudId[cloud.internalId] ?: roomItemsById[stableId]
            if (room?.trashedAt != null) return@mapNotNull null
            val localUri = room?.localUri
                ?: cloud.localCachedPath?.takeIf { it.isNotBlank() }?.let { Uri.fromFile(File(it)).toString() }

            MediaItemEntity(
                id = room?.id ?: stableId,
                cloudInternalId = cloud.internalId,
                deviceUniqueKey = room?.deviceUniqueKey,
                telegramFileId = cloud.telegramFileId,
                telegramMessageId = cloud.telegramMessageId,
                telegramChannelId = cloud.telegramChannelId,
                localUri = localUri,
                displayName = room?.displayName ?: cloud.originalFilename,
                mimeType = cloud.mimeType,
                type = if (cloud.isVideo) MediaItemType.VIDEO.name else MediaItemType.PHOTO.name,
                size = cloud.fileSize,
                width = cloud.mediaWidth,
                height = cloud.mediaHeight,
                durationMs = cloud.durationSeconds.coerceAtLeast(0) * 1000L,
                dateTaken = UnifiedGalleryMerger.resolveCloudMediaTimestampMs(cloud),
                bucketName = room?.bucketName ?: "TeleVault Cloud",
                favorite = room?.favorite ?: cloud.isFavorite,
                backupState = room?.backupState ?: if (UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloud)) {
                    MediaBackupState.BACKED_UP.name
                } else {
                    MediaBackupState.NOT_BACKED_UP.name
                },
                uploadProgress = room?.uploadProgress ?: if (UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloud)) 100 else 0,
                hash = cloud.sha256Hash,
                albumId = room?.albumId ?: cloud.albumId,
                isVaultLocked = room?.isVaultLocked ?: cloud.isVaultLocked,
                trashedAt = room?.trashedAt,
                trashedScope = room?.trashedScope,
                playbackPositionMs = room?.playbackPositionMs ?: 0L,
                subtitleUri = room?.subtitleUri,
                lastError = room?.lastError,
                updatedAt = room?.updatedAt ?: cloud.uploadTimestamp
            )
        }
        Log.i(
            "TV_VIEWER_PERF",
            "mapper=cloud in=${files.size} out=${result.size} existsChecks=0 ms=${SystemClock.elapsedRealtime() - t0}"
        )
        return result
    }
}

/**
 * Shared stateful Photo Viewer host connecting [TeleVaultPhotoViewer] with [VaultViewModel],
 * Room persistence, TransferManager workers, and scoped MediaStore delete permission requests.
 */
@Composable
private fun rememberScopedDeviceTrashRequester(
    viewModel: VaultViewModel
): (Uri, () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCallback by remember { mutableStateOf<(() -> Unit)?>(null) }
    var wasRecoverableFlow by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val uri = pendingUri
        val cb = pendingCallback
        val recoverable = wasRecoverableFlow
        pendingUri = null
        pendingCallback = null
        wasRecoverableFlow = false

        if (uri == null) {
            isBusy = false
            return@rememberLauncherForActivityResult
        }

        if (recoverable) {
            if (res.resultCode == Activity.RESULT_OK) {
                scope.launch {
                    val batch = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
                        contentResolver = context.contentResolver,
                        uris = listOf(uri)
                    )
                    isBusy = false
                    if (batch.succeededUris.isNotEmpty()) {
                        cb?.invoke()
                    } else {
                        viewModel.emitGalleryMessage(batch.lastErrorMessage ?: "Unable to delete device file")
                    }
                }
            } else {
                isBusy = false
                viewModel.emitGalleryMessage("Deletion cancelled")
            }
            return@rememberLauncherForActivityResult
        }

        if (res.resultCode == Activity.RESULT_OK) {
            scope.launch {
                val goneOrTrashed = withContext(Dispatchers.IO) {
                    PlatformMediaTrashHelper.isUriMissingOrTrashed(context.contentResolver, uri)
                }
                isBusy = false
                if (goneOrTrashed) {
                    cb?.invoke()
                } else {
                    viewModel.emitGalleryMessage("Could not move device file to Trash")
                }
            }
        } else {
            isBusy = false
            viewModel.emitGalleryMessage("Deletion cancelled")
        }
    }

    return remember(context, viewModel) {
        requester@{ uri: Uri, onDeleted: () -> Unit ->
            if (isBusy) return@requester
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                PlatformMediaTrashHelper.createTrashIntentSender(context.contentResolver, listOf(uri))
                    .onSuccess { sender ->
                        isBusy = true
                        wasRecoverableFlow = false
                        pendingUri = uri
                        pendingCallback = onDeleted
                        runCatching {
                            launcher.launch(IntentSenderRequest.Builder(sender).build())
                        }.onFailure { err ->
                            isBusy = false
                            pendingUri = null
                            pendingCallback = null
                            viewModel.emitGalleryMessage(err.localizedMessage ?: "Unable to request Trash permission")
                        }
                    }
                    .onFailure { err ->
                        viewModel.emitGalleryMessage(err.localizedMessage ?: "Unable to move device file to Trash")
                    }
            } else {
                isBusy = true
                scope.launch {
                    val batch = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
                        contentResolver = context.contentResolver,
                        uris = listOf(uri)
                    )
                    val sender = batch.recoverableSender
                    if (sender != null) {
                        wasRecoverableFlow = true
                        pendingUri = uri
                        pendingCallback = onDeleted
                        runCatching {
                            launcher.launch(IntentSenderRequest.Builder(sender).build())
                        }.onFailure { err ->
                            isBusy = false
                            wasRecoverableFlow = false
                            pendingUri = null
                            pendingCallback = null
                            viewModel.emitGalleryMessage(err.localizedMessage ?: "Unable to request permission")
                        }
                    } else if (batch.succeededUris.isNotEmpty()) {
                        isBusy = false
                        onDeleted()
                    } else {
                        isBusy = false
                        viewModel.emitGalleryMessage(batch.lastErrorMessage ?: "Unable to delete device file")
                    }
                }
            }
        }
    }
}

@Composable
fun TeleVaultPhotoViewerRouteHost(
    viewModel: VaultViewModel,
    photos: List<MediaItemEntity>,
    initialMediaId: String,
    deviceItemsByKey: Map<String, DeviceMediaItem> = emptyMap(),
    cloudFilesById: Map<String, CloudFileEntity> = emptyMap(),
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val transferStates by viewModel.transferStates.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val hasVaultPin by viewModel.hasVaultPin.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val requestScopedDeviceTrash = rememberScopedDeviceTrashRequester(viewModel)

    suspend fun ensureInRoom(item: MediaItemEntity): MediaItemEntity {
        val dev = item.deviceUniqueKey?.let { deviceItemsByKey[it] }
        val cloud = item.cloudInternalId?.let { cloudFilesById[it] }
        return when {
            dev != null -> viewModel.ensureMediaItemForDevice(
                item = dev,
                isBackedUp = item.parsedBackupState == MediaBackupState.BACKED_UP,
                cloudFile = cloud
            )
            cloud != null -> viewModel.ensureMediaItemForCloud(cloud)
            else -> item
        }
    }

    // O(1) on-demand cloud metadata & thumbnail resolution with path-level memoization:
    // eliminates scanning/allocating maps over all N cloud files so startup and swiping stay
    // constant-time regardless of whether the gallery has 100 or 100,000+ photos.
    val latestCloudFilesById by rememberUpdatedState(cloudFilesById)
    val thumbStatCache = remember { ConcurrentHashMap<String, Pair<String, File?>>() }
    val resolveCloudUniqueId: (String) -> String? = remember {
        val resolver: (String) -> String? = { internalId ->
            val cloud = latestCloudFilesById[internalId]
            cloud?.telegramRemoteFileId?.takeIf { it.isNotBlank() }
                ?: cloud?.telegramFileId?.let { "fid_$it" }
        }
        resolver
    }
    val getCachedCloudThumbFile: (String) -> File? = remember {
        val resolver: (String) -> File? = { internalId ->
            val path = latestCloudFilesById[internalId]?.thumbnailLocalPath?.takeIf { it.isNotBlank() }
            if (path == null) {
                null
            } else {
                val cached = thumbStatCache[internalId]
                if (cached != null && cached.first == path) cached.second else null
            }
        }
        resolver
    }
    val resolveCloudThumbFile: (String) -> File? = remember {
        val resolver: (String) -> File? = { internalId ->
            val path = latestCloudFilesById[internalId]?.thumbnailLocalPath?.takeIf { it.isNotBlank() }
            if (path == null) {
                null
            } else {
                val cached = thumbStatCache[internalId]
                if (cached != null && cached.first == path) {
                    cached.second
                } else {
                    val f = File(path)
                    val verified = if (f.exists() && f.length() > 0L) f else null
                    thumbStatCache[internalId] = path to verified
                    verified
                }
            }
        }
        resolver
    }
    val resolveCloudThumbMemoryKeys: (MediaItemEntity) -> List<String> = remember {
        val gridBuckets = listOf(560, 420, 360, 352, 320, 288, 280, 256, 240, 224, 192)
        val resolver: (MediaItemEntity) -> List<String> = { item ->
            val cloudId = item.cloudInternalId
            val cloud = if (cloudId != null) latestCloudFilesById[cloudId] else null
            if (cloud == null) {
                emptyList()
            } else {
                val thumbPath = cloud.thumbnailLocalPath?.takeIf { it.isNotBlank() }
                val cachedPath = cloud.localCachedPath?.takeIf { it.isNotBlank() && it != thumbPath }
                buildList {
                    for (px in gridBuckets) {
                        add(MediaIdentityUtils.buildStableThumbnailCacheKey(cloud, px))
                    }
                    if (thumbPath != null) {
                        val prefix = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", cloud, thumbPath)
                        for (px in gridBuckets) add("${prefix}_$px")
                    }
                    if (cachedPath != null) {
                        val prefix = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", cloud, cachedPath)
                        for (px in gridBuckets) add("${prefix}_$px")
                    }
                }
            }
        }
        resolver
    }

    TeleVaultPhotoViewer(
        photos = photos,
        initialMediaId = initialMediaId,
        transferStates = transferStates,
        albums = albums,
        hasVaultPin = hasVaultPin,
        vaultBiometricEnabled = settings.vaultBiometricEnabled,
        onResolveCloudUniqueId = resolveCloudUniqueId,
        onGetCachedCloudThumbFile = getCachedCloudThumbFile,
        onResolveCloudThumbFile = resolveCloudThumbFile,
        onResolveCloudThumbMemoryKeys = resolveCloudThumbMemoryKeys,
        onBack = onBack,
        onActivePhotoChanged = { item ->
            // Mutating actions (favorite/backup/download/share/edit/trash/rename/album/vault)
            // already call ensureInRoom(item) before writing. Skipping Room upsert on swipe
            // settle prevents invalidating media_items and triggering full-collection recompositions.
            val key = item.id.hashCode().toUInt().toString(16)
            Log.i(
                "TV_VIEWER_PERF",
                "activePhotoSettled key=$key hasDev=${item.deviceUniqueKey != null} hasCloud=${item.cloudInternalId != null}"
            )
        },
        onVerifyOrRecoverLocalUri = { item, forceRetry ->
            viewModel.verifyOrRecoverLocalUri(item, forceRetry)
        },
        onResolveCloudImageSourceResult = { item ->
            val cloudId = item.cloudInternalId
            val key = item.id.hashCode().toUInt().toString(16)
            val t0 = SystemClock.elapsedRealtime()
            if (cloudId.isNullOrBlank()) {
                Log.w("TV_VIEWER_PERF", "bridgeCloudResolve key=$key outcome=MISSING_CLOUD_ID ms=0")
                Result.failure(IllegalStateException("Cloud file reference missing"))
            } else {
                val cloudKey = cloudId.hashCode().toUInt().toString(16)
                Log.i("TV_VIEWER_PERF", "bridgeCloudResolveStart key=$key cloudKey=$cloudKey inCloudMap=${cloudFilesById.containsKey(cloudId)} hasThumb=${getCachedCloudThumbFile(cloudId) != null}")
                try {
                    val result = viewModel.openFileFromTelegramCloud(cloudId).mapCatching { target ->
                        when (target) {
                            is CloudViewTarget.CloudImageMemory -> target.bytes
                            is CloudViewTarget.LocalFileTarget -> target.file
                            else -> throw IllegalStateException("Unsupported cloud image target")
                        }
                    }
                    result.fold(
                        onSuccess = { payload ->
                            val type = when (payload) {
                                is File -> "File"
                                is ByteArray -> "Bytes"
                                else -> payload.javaClass.simpleName
                            }
                            Log.i("TV_VIEWER_PERF", "bridgeCloudResolveDone key=$key cloudKey=$cloudKey outcome=OK type=$type ms=${SystemClock.elapsedRealtime() - t0}")
                        },
                        onFailure = { err ->
                            Log.w("TV_VIEWER_PERF", "bridgeCloudResolveDone key=$key cloudKey=$cloudKey outcome=FAIL err=${err.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - t0}")
                        }
                    )
                    result
                } catch (ce: CancellationException) {
                    Log.w("TV_VIEWER_PERF", "bridgeCloudResolveDone key=$key cloudKey=$cloudKey outcome=CANCEL ms=${SystemClock.elapsedRealtime() - t0}")
                    throw ce
                }
            }
        },
        onInvalidateCloudImageCache = { item ->
            item.cloudInternalId?.let { cloudId ->
                viewModel.invalidateViewerImageCache(cloudId)
            }
        },
        onToggleFavorite = { item ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.toggleMediaFavorite(ensured.id)
            }
        },
        onBackup = { item ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.enqueueSingleMediaBackup(ensured)
            }
        },
        onDownloadToGallery = { item ->
            val ensured = ensureInRoom(item)
            viewModel.downloadMediaToGallery(ensured)
        },
        onCancelDownload = { item ->
            viewModel.cancelMediaGalleryDownload(item.id, item.cloudInternalId)
        },
        onPrepareShare = { item, onProgress ->
            val ensured = ensureInRoom(item)
            viewModel.prepareShareMediaPayload(ensured, onProgress)
        },
        onCancelShare = { item ->
            viewModel.cancelShareMediaPreparation(item.id, item.cloudInternalId)
        },
        onCleanupShareTemp = viewModel::cleanupShareTempFile,
        onSaveRotated = { item, deg, mode ->
            val ensured = ensureInRoom(item)
            viewModel.saveRotatedImage(ensured, deg, mode)
        },
        onSaveCropped = { item, bmp, mode ->
            val ensured = ensureInRoom(item)
            viewModel.saveCroppedBitmap(ensured, bmp, mode)
        },
        onUndoEdit = viewModel::restoreUndoEdit,
        onMoveToTrash = { item, delScope ->
            val ensured = ensureInRoom(item)
            viewModel.moveMediaToTrash(ensured.id, delScope)
        },
        onRestoreTrash = viewModel::restoreMediaFromTrash,
        onRequestDeviceDelete = requestScopedDeviceTrash,
        onRename = { item, newName ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.renameMediaItem(ensured.id, newName)
            }
        },
        onAssignAlbum = { item, albumId ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.assignMediaToAlbum(ensured.id, albumId)
            }
        },
        onCreateAlbumAndAssign = { albumName, item ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.createAlbumAndAssignMedia(albumName, ensured.id)
            }
        },
        onHideInVault = { item ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.setMediaVaultLocked(ensured.id, true)
            }
        },
        onVerifyVaultPin = viewModel::verifyVaultPinCode,
        onRefreshGallery = viewModel::refreshDeviceGallery,
        onNotifyUser = viewModel::emitGalleryMessage
    )
}

/**
 * Shared stateful Video Player host connecting [TeleVaultVideoPlayer] with [VaultViewModel],
 * Room resume-position & subtitle persistence, WorkManager transfers, background audio handoff,
 * and scoped MediaStore delete permission requests.
 */
@Composable
fun TeleVaultVideoPlayerRouteHost(
    viewModel: VaultViewModel,
    videos: List<MediaItemEntity>,
    initialMediaId: String,
    deviceItemsByKey: Map<String, DeviceMediaItem> = emptyMap(),
    cloudFilesById: Map<String, CloudFileEntity> = emptyMap(),
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val transferStates by viewModel.transferStates.collectAsStateWithLifecycle()
    val requestScopedDeviceTrash = rememberScopedDeviceTrashRequester(viewModel)

    suspend fun ensureInRoom(item: MediaItemEntity): MediaItemEntity {
        val dev = item.deviceUniqueKey?.let { deviceItemsByKey[it] }
        val cloud = item.cloudInternalId?.let { cloudFilesById[it] }
        return when {
            dev != null -> viewModel.ensureMediaItemForDevice(
                item = dev,
                isBackedUp = item.parsedBackupState == MediaBackupState.BACKED_UP,
                cloudFile = cloud
            )
            cloud != null -> viewModel.ensureMediaItemForCloud(cloud)
            else -> item
        }
    }

    TeleVaultVideoPlayer(
        videos = videos,
        initialMediaId = initialMediaId,
        transferStates = transferStates,
        onBack = onBack,
        onPrepareVideoStreamTarget = viewModel::prepareVideoStreamTarget,
        onCreateTdLibStreamFactory = viewModel::createTdLibStreamFactory,
        onRefreshTdLibFileId = viewModel::refreshLiveTdLibFileId,
        onUpdatePlaybackPosition = { mediaId, positionMs ->
            val target = videos.find { it.id == mediaId }
            if (target != null) {
                scope.launch {
                    val ensured = ensureInRoom(target)
                    viewModel.updateVideoPlaybackPosition(ensured.id, positionMs)
                }
            } else {
                viewModel.updateVideoPlaybackPosition(mediaId, positionMs)
            }
        },
        onUpdateSubtitleUri = { mediaId, subtitleUri ->
            val target = videos.find { it.id == mediaId }
            if (target != null) {
                scope.launch {
                    val ensured = ensureInRoom(target)
                    viewModel.updateVideoSubtitleUri(ensured.id, subtitleUri)
                }
            } else {
                viewModel.updateVideoSubtitleUri(mediaId, subtitleUri)
            }
        },
        onPlayAudioInBackground = { mediaId, title, uri, mimeType, positionMs, speed, durationMs ->
            viewModel.playVideoAudioInBackground(
                mediaId = mediaId,
                title = title,
                uri = uri,
                mimeType = mimeType,
                startPositionMs = positionMs,
                speed = speed,
                durationMs = durationMs
            )
        },
        onBackup = { item ->
            scope.launch {
                val ensured = ensureInRoom(item)
                viewModel.enqueueSingleMediaBackup(ensured)
            }
        },
        onDownloadToGallery = { item ->
            val ensured = ensureInRoom(item)
            viewModel.downloadMediaToGallery(ensured)
        },
        onCancelDownload = { item ->
            viewModel.cancelMediaGalleryDownload(item.id, item.cloudInternalId)
        },
        onPrepareShare = { item, onProgress ->
            val ensured = ensureInRoom(item)
            viewModel.prepareShareMediaPayload(ensured, onProgress)
        },
        onCancelShare = { item ->
            viewModel.cancelShareMediaPreparation(item.id, item.cloudInternalId)
        },
        onCleanupShareTemp = viewModel::cleanupShareTempFile,
        onMoveToTrash = { item, delScope ->
            val ensured = ensureInRoom(item)
            viewModel.moveMediaToTrash(ensured.id, delScope)
        },
        onRestoreTrash = viewModel::restoreMediaFromTrash,
        onRequestDeviceDelete = requestScopedDeviceTrash,
        onRefreshGallery = viewModel::refreshDeviceGallery,
        onNotifyUser = viewModel::emitGalleryMessage
    )
}
