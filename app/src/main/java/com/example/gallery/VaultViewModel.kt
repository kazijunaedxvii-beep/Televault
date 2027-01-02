package com.example.gallery

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioMetadataReader
import com.example.audio.AudioPlaybackController
import com.example.audio.AudioPlaybackState
import com.example.audio.AudioTrackMeta
import com.example.backup.AutoBackupFolderItem
import com.example.backup.BackupEngine
import com.example.backup.BackupFolderMonitor
import com.example.backup.BackupScanProgress
import com.example.backup.BackupScheduler
import com.example.backup.PresetBackupFolderId
import com.example.backup.CloudDuplicateEngine
import com.example.backup.CloudDuplicateScanState
import com.example.backup.CloudDuplicateScanWorker
import com.example.backup.DeviceDuplicateGroup
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateScanPhase
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.DeviceDuplicateScanner
import com.example.backup.DeviceDuplicateSourceType
import com.example.backup.FreeSpaceCalculator
import com.example.backup.FreeSpaceCandidate
import com.example.backup.FreeSpaceSummary
import com.example.core.prefs.AppSettings
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.VaultCryptoManager
import com.example.core.security.VaultUnlockOutcome
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupHistoryEntity
import com.example.database.BackupTrackedFileEntity
import com.example.database.ChannelScanStateEntity
import com.example.database.CloudFileEntity
import com.example.database.FileVersionEntity
import com.example.database.MediaItemEntity
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.database.TransferRecordEntity
import com.example.database.VirtualFolderEntity
import com.example.scanner.DocumentScannerEngine
import com.example.scanner.ScannedPage
import com.example.storage.CloudOperationsRepository
import com.example.storage.CloudViewTarget
import com.example.storage.DeleteMediaScope
import com.example.storage.DownloadToGalleryOutcome
import com.example.storage.DuplicateDetector
import com.example.storage.DuplicateGroup
import com.example.storage.EditedSaveMode
import com.example.storage.MediaPreloadManager
import com.example.storage.MediaRepository
import com.example.storage.MediaTransferState
import com.example.storage.PreparedSharePayload
import com.example.storage.PrivateVaultRepository
import com.example.storage.SavedEditResult
import com.example.storage.StorageAnalyticsCalculator
import com.example.storage.StorageAnalyticsSummary
import com.example.storage.StorageRepository
import com.example.storage.TransferManager
import com.example.storage.TrashRestoreSnapshot
import com.example.storage.VideoPlayTarget
import com.example.share.ShareSheetHelper
import com.example.share.SharedImportProgress
import com.example.share.SharedMediaImportManager
import com.example.sync.ChannelSyncEngine
import com.example.sync.CloudVaultDiscoveryState
import com.example.sync.FirstScanCountHelper
import com.example.sync.FirstScanUiState
import com.example.sync.SyncProgressState
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TelegramAuthManager
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.ui.theme.ThemePreference
import com.example.ui.transfer.PaperPlaneDirection
import com.example.ui.transfer.TransferLaunchEvent
import com.example.viewer.TdLibPdfProxyOpener
import com.example.viewer.TdLibVideoDataSource
import android.os.ParcelFileDescriptor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject

enum class FileSortOption(val label: String) {
    DATE_DESC("Newest"),
    NAME_ASC("Name"),
    SIZE_DESC("Largest"),
    TYPE_ASC("Type")
}

enum class PhotoGroupingMode(val label: String) {
    DAILY("Daily"),
    MONTHLY("Monthly"),
    YEARLY("Yearly")
}

enum class PhotoCategoryFilter(val label: String) {
    ALL("All"),
    FAVORITES("Favorites"),
    SCREENSHOTS("Screenshots"),
    RECENT("Recent")
}

@Immutable
data class RestoreProgressState(
    val isRestoring: Boolean = false,
    val completedCount: Int = 0,
    val totalCount: Int = 0,
    val currentFileName: String = ""
)

@Immutable
data class AudioListStatus(
    val activeTrackId: String? = null,
    val isPlaying: Boolean = false,
    val hasActiveTrack: Boolean = false
)

enum class VaultScreenMode {
    CHECKING_CLOUD,
    CLOUD_CHECK_ERROR,
    CREATE_PIN,
    RECOVERY_SETUP,
    UNLOCK,
    CLOUD_RESTORE,
    LEGACY_MIGRATE,
    UNLOCKED
}

@Immutable
data class VaultUiState(
    val mode: VaultScreenMode = VaultScreenMode.CREATE_PIN,
    val isPasswordMode: Boolean = false,
    val hasVaultPin: Boolean = false,
    val isUnlocked: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val cooldownRemainingMs: Long = 0L,
    val failedAttempts: Int = 0,
    val pendingRecoveryKey: String? = null,
    val showRecoverySetupAfterAction: Boolean = false,
    val hasBiometricBinding: Boolean = false,
    val cloudDiscovery: CloudVaultDiscoveryState = CloudVaultDiscoveryState.Unknown,
    val restoreProgressDone: Int = 0,
    val restoreProgressTotal: Int = 0,
    val backupProgressDone: Int = 0,
    val backupProgressTotal: Int = 0,
    val backupProgressLabel: String = "",
    val promptRemoveOriginalIds: List<String> = emptyList(),
    val backedUpCount: Int = 0,
    val totalVaultCount: Int = 0
)

@HiltViewModel
class VaultViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authManager: TelegramAuthManager,
    private val storageRepository: StorageRepository,
    private val cloudOperationsRepository: CloudOperationsRepository,
    private val channelSyncEngine: ChannelSyncEngine,
    private val settingsRepository: AppSettingsRepository,
    private val backupScheduler: BackupScheduler,
    private val backupEngine: BackupEngine,
    private val backupFolderMonitor: BackupFolderMonitor,
    private val cryptoManager: KeystoreCryptoManager,
    private val vaultCryptoManager: VaultCryptoManager,
    private val privateVaultRepository: PrivateVaultRepository,
    private val documentScannerEngine: DocumentScannerEngine,
    private val mediaPreloadManager: MediaPreloadManager,
    private val audioPlaybackController: AudioPlaybackController,
    private val audioMetadataReader: AudioMetadataReader,
    private val tdLibGateway: TdLibGateway,
    private val deviceMediaRepository: DeviceMediaRepository,
    private val photoRepository: PhotoRepository,
    private val localMediaHashCache: LocalMediaHashCache,
    private val mediaRepository: MediaRepository,
    private val transferManager: TransferManager,
    private val deviceDuplicateScanner: DeviceDuplicateScanner,
    private val cloudDuplicateEngine: CloudDuplicateEngine,
    private val sharedMediaImportManager: SharedMediaImportManager,
    private val takeoutImportDao: com.example.takeout.TakeoutImportDao,
    private val takeoutImportScheduler: com.example.takeout.TakeoutImportScheduler,
    val castMediaController: com.example.cast.CastMediaController
) : ViewModel() {

    data class PendingSharedImport(
        val intent: Intent,
        val signature: String,
        val displayName: String,
        val totalSizeBytes: Long,
        val itemCount: Int,
        val previewUri: Uri?,
        val mimeType: String?
    )

    private val _pendingSharedImport = MutableStateFlow<PendingSharedImport?>(null)
    val pendingSharedImport: StateFlow<PendingSharedImport?> = _pendingSharedImport.asStateFlow()

    private val transferLaunchSeq = java.util.concurrent.atomic.AtomicLong(1L)
    private val _transferLaunchEvents = MutableSharedFlow<TransferLaunchEvent>(extraBufferCapacity = 16)
    val transferLaunchEvents: SharedFlow<TransferLaunchEvent> = _transferLaunchEvents.asSharedFlow()

    private fun emitTransferLaunch(
        direction: PaperPlaneDirection,
        label: String,
        thumbnailModel: Any? = null
    ) {
        _transferLaunchEvents.tryEmit(
            TransferLaunchEvent(
                id = transferLaunchSeq.getAndIncrement(),
                direction = direction,
                label = label,
                thumbnailModel = thumbnailModel
            )
        )
    }

    val sharedImportProgress: StateFlow<SharedImportProgress> = sharedMediaImportManager.progress

    private val recentShareSignatures = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        val uris = sharedMediaImportManager.extractSharedUris(intent)
        if (uris.isEmpty()) {
            val sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
            if (!sharedText.isNullOrEmpty()) {
                _snackbarEvents.tryEmit("Text-only shares aren't supported yet — share a file or media item")
            }
            SharedMediaImportManager.clearHandledShareIntent(intent)
            return
        }
        val signature = "${action}:${uris.joinToString("|") { it.toString() }}"
        if (!recentShareSignatures.add(signature)) {
            SharedMediaImportManager.clearHandledShareIntent(intent)
            return
        }
        // Clone intent before clearing the activity's copy so rotation never re-imports.
        val intentSnapshot = Intent(intent)
        SharedMediaImportManager.clearHandledShareIntent(intent)
        // Present the confirmation bottom sheet with real filename & size before uploading.
        viewModelScope.launch(Dispatchers.IO) {
            var firstName = "Shared file"
            var totalBytes = 0L
            for ((idx, uri) in uris.withIndex()) {
                runCatching {
                    context.contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            if (idx == 0) {
                                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (nameIdx >= 0) {
                                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { firstName = it }
                                }
                            }
                            val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                totalBytes += cursor.getLong(sizeIdx).coerceAtLeast(0L)
                            }
                        }
                    }
                }
            }
            if (firstName == "Shared file") {
                uris.firstOrNull()?.lastPathSegment?.takeIf { it.isNotBlank() }?.let { firstName = it }
            }
            val firstMime = runCatching { context.contentResolver.getType(uris.first()) }.getOrNull()
            _pendingSharedImport.value = PendingSharedImport(
                intent = intentSnapshot,
                signature = signature,
                displayName = firstName,
                totalSizeBytes = totalBytes,
                itemCount = uris.size,
                previewUri = uris.firstOrNull()?.takeIf { firstMime?.startsWith("image/") == true || firstMime?.startsWith("video/") == true },
                mimeType = firstMime
            )
        }
    }

    fun dismissPendingSharedImport() {
        val pending = _pendingSharedImport.value
        _pendingSharedImport.value = null
        if (pending != null) {
            recentShareSignatures.remove(pending.signature)
        }
    }

    fun confirmPendingSharedImport() {
        val pending = _pendingSharedImport.value ?: return
        _pendingSharedImport.value = null
        emitTransferLaunch(
            direction = PaperPlaneDirection.UPLOAD,
            label = if (pending.itemCount > 1) "${pending.itemCount} files" else pending.displayName,
            thumbnailModel = pending.previewUri
        )
        sharedMediaImportManager.enqueueShareImportAsync(pending.intent) { result ->
            try {
                if (result.importedCount > 0) {
                    if (!result.hasConfiguredChannel) {
                        _snackbarEvents.tryEmit("Waiting for Telegram channel setup")
                    }
                    if (result.queuedForUploadCount > 0) {
                        // Always schedule the durable upload worker so queued items survive cold start
                        // while Telegram client & DataStore finish initializing.
                        backupScheduler.triggerImmediateUpload(wifiOnly = false)
                        if (result.hasConfiguredChannel) {
                            storageRepository.processPendingUploads()
                        }
                    }
                } else if (result.duplicateCount > 0) {
                    _snackbarEvents.tryEmit(
                        if (result.duplicateCount == 1) "File already saved"
                        else "${result.duplicateCount} files already saved"
                    )
                } else if (result.failedCount > 0) {
                    _snackbarEvents.tryEmit(result.errorMessages.firstOrNull() ?: "Unable to import shared file")
                }
            } finally {
                // Allow the same URI to be explicitly shared again after a short window
                delay(5_000L)
                recentShareSignatures.remove(pending.signature)
            }
        }
    }

    val mediaItems: StateFlow<List<MediaItemEntity>> = mediaRepository.observeActiveMedia()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val transferStates: StateFlow<Map<String, MediaTransferState>> = transferManager.transferStates

    val deviceMediaItems: StateFlow<List<DeviceMediaItem>> = deviceMediaRepository.mediaItems
    /** Strictly image-only device items sourced from centralized [PhotoRepository]. */
    val devicePhotos: StateFlow<List<DeviceMediaItem>> = photoRepository.devicePhotos
    val deviceMediaAlbums: StateFlow<List<DeviceMediaAlbum>> = deviceMediaRepository.albums
    val galleryPermissionState: StateFlow<GalleryPermissionState> = photoRepository.permissionState
    val isDeviceMediaLoading: StateFlow<Boolean> = photoRepository.isLoading

    private val _localMediaHashes = MutableStateFlow<Map<String, String>>(emptyMap())

    data class DuplicateUploadPrompt(
        val fileName: String,
        val existingFileId: String?,
        val skippedCount: Int
    )

    private val _duplicateUploadPrompt = MutableStateFlow<DuplicateUploadPrompt?>(null)
    val duplicateUploadPrompt: StateFlow<DuplicateUploadPrompt?> = _duplicateUploadPrompt.asStateFlow()

    fun dismissDuplicateUploadPrompt() {
        _duplicateUploadPrompt.value = null
    }

    val audioPlaybackState: StateFlow<AudioPlaybackState> = audioPlaybackController.state

    /** Lightweight status without positionMs so HomeScreen/lists never recompose every 400ms tick. */
    val audioListStatus: StateFlow<AudioListStatus> = audioPlaybackController.state
        .map { st ->
            AudioListStatus(
                activeTrackId = st.activeMusicTrack?.id ?: st.activeTrack?.internalId,
                isPlaying = st.isPlaying,
                hasActiveTrack = st.hasActiveTrack
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AudioListStatus())

    val audioTrackMetaMap: StateFlow<Map<String, AudioTrackMeta>> = audioPlaybackController.state
        .map { it.trackMetadataMap }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val authState: StateFlow<TelegramAuthState> = authManager.authState
    val connectionStatus: StateFlow<ConnectionStatus> = authManager.connectionStatus

    private val _profilePhotoPath = MutableStateFlow<String?>(null)
    val profilePhotoPath: StateFlow<String?> = _profilePhotoPath.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val allFiles: StateFlow<List<CloudFileEntity>> = storageRepository.observeAllFiles()
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
                .sortedWith(DefaultMediaComparator)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val images: StateFlow<List<CloudFileEntity>> = storageRepository.observeImages()
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
                .sortedWith(DefaultMediaComparator)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val videos: StateFlow<List<CloudFileEntity>> = storageRepository.observeVideos()
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
                .sortedWith(DefaultMediaComparator)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteFiles: StateFlow<List<CloudFileEntity>> = cloudOperationsRepository.observeFavoriteFiles()
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
                .sortedWith(DefaultMediaComparator)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyViewedFiles: StateFlow<List<CloudFileEntity>> = cloudOperationsRepository.observeRecentlyViewed()
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val deletedFiles: StateFlow<List<CloudFileEntity>> = cloudOperationsRepository.observeDeletedFiles()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultFiles: StateFlow<List<CloudFileEntity>> = cloudOperationsRepository.observeVaultFiles()
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
                .sortedWith(DefaultMediaComparator)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val offlinePinnedFiles: StateFlow<List<CloudFileEntity>> = cloudOperationsRepository.observeOfflinePinnedFiles()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val transferRecords: StateFlow<List<TransferRecordEntity>> = cloudOperationsRepository.observeTransferRecords()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenDotEntry(it.fileName) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<VirtualFolderEntity>> = storageRepository.observeFolders()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenFolder(it) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val albums: StateFlow<List<PhotoAlbumEntity>> = storageRepository.observeAlbums()
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingUploads: StateFlow<List<PendingUploadEntity>> = storageRepository.observePendingUploads()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenOrBlankPending(it) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val backupFolders: StateFlow<List<BackupFolderConfigEntity>> = backupEngine.observeBackupFolders()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenDotEntry(it.displayName) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val revokedFolderUris: StateFlow<Set<String>> = backupFolders
        .map { foldersList -> backupEngine.getRevokedFolderUris(foldersList) }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val trackedBackupFiles: StateFlow<List<BackupTrackedFileEntity>> = backupEngine.observeTrackedFiles()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenOrBlankTracked(it) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val backupHistory: StateFlow<List<BackupHistoryEntity>> = backupEngine.observeBackupHistory()
        .map { list -> list.filterNot { CloudHiddenFilter.isHiddenDotEntry(it.fileName, it.relativePath) } }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val confirmedTrackedBackupFiles: Flow<List<BackupTrackedFileEntity>> = trackedBackupFiles
        .map { list -> list.filter { it.status == BackupFileStatus.BACKED_UP.name } }
        .distinctUntilChanged()

    val deletionCoordinator = MediaDeletionCoordinator()

    private val optimisticDeletionSets: Flow<Pair<Set<String>, Set<String>>> = combine(
        deletionCoordinator.hiddenDeviceKeys,
        deletionCoordinator.hiddenCloudIds
    ) { devKeys, cloudIds -> devKeys to cloudIds }
        .distinctUntilChanged()

    val unifiedGalleryItems: StateFlow<List<UnifiedGalleryItem>> = combine(
        deviceMediaItems,
        allFiles,
        confirmedTrackedBackupFiles,
        _localMediaHashes,
        optimisticDeletionSets
    ) { devItems, cloudList, trackedList, hashMap, (hiddenDev, hiddenCloud) ->
        val visibleDev = if (hiddenDev.isEmpty()) devItems else devItems.filterNot { it.uniqueKey in hiddenDev }
        val visibleCloud = if (hiddenCloud.isEmpty()) cloudList else cloudList.filterNot { it.internalId in hiddenCloud }
        UnifiedGalleryMerger.merge(
            deviceItems = visibleDev,
            cloudFiles = visibleCloud,
            trackedFiles = trackedList,
            localSha256ByKey = hashMap
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val unifiedGalleryTimeline: StateFlow<UnifiedGalleryTimelineData> = unifiedGalleryItems
        .map { items -> UnifiedGalleryMerger.buildTimelineData(items) }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UnifiedGalleryTimelineData())

    /** Single source of truth for all genuine photos across device and cloud (no videos/audio/artwork). */
    val allPhotos: StateFlow<List<UnifiedGalleryItem>> = unifiedGalleryItems
        .map { items -> PhotoRepository.filterAndDeduplicatePhotos(items) }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Single consistent total photo count derived directly from [allPhotos]. */
    val totalPhotoCount: StateFlow<Int> = allPhotos
        .map { it.size }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** Combined stable keys for newly discovered local and cloud gallery items since launch. */
    val newGalleryItemKeys: StateFlow<Set<String>> = combine(
        deviceMediaRepository.newItemKeys,
        channelSyncEngine.syncState.map { it.newItemKeys }.distinctUntilChanged()
    ) { localNew, cloudNew ->
        if (localNew.isEmpty()) cloudNew
        else if (cloudNew.isEmpty()) localNew
        else localNew + cloudNew
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val pendingOverlaySnapshots: Flow<List<PendingUploadEntity>> = pendingUploads
        .map { list ->
            list.map { p ->
                PendingUploadEntity(
                    uploadId = p.uploadId,
                    sourceUri = p.sourceUri,
                    stagedFilePath = "",
                    originalFilename = p.originalFilename,
                    mimeType = p.mimeType,
                    fileSize = p.fileSize,
                    sha256Hash = p.sha256Hash,
                    status = p.status,
                    bytesUploaded = 0L,
                    createdAt = 0L,
                    replaceExistingFileId = p.replaceExistingFileId
                )
            }
        }
        .distinctUntilChanged()

    private val trackedOverlaySnapshots: Flow<List<BackupTrackedFileEntity>> = trackedBackupFiles
        .map { list ->
            list.filter {
                it.status == BackupFileStatus.UPLOADING.name ||
                    it.status == BackupFileStatus.FAILED.name
            }.map { t ->
                t.copy(lastError = null, updatedAt = 0L)
            }
        }
        .distinctUntilChanged()

    val galleryBackupOverlays: StateFlow<Map<String, GalleryTileBackupOverlay>> = combine(
        unifiedGalleryItems,
        pendingOverlaySnapshots,
        trackedOverlaySnapshots,
        _localMediaHashes
    ) { items, pendingSnap, trackedSnap, hashMap ->
        UnifiedGalleryBackupOverlayResolver.resolveUploadOverlays(
            items = items,
            pendingUploads = pendingSnap,
            trackedFiles = trackedSnap,
            localSha256ByKey = hashMap
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val backedUpDeviceKeys: StateFlow<Set<String>> = unifiedGalleryItems
        .map { items ->
            items.mapNotNull { item ->
                if (item.isBackedUp) item.deviceItem?.uniqueKey else null
            }.toSet()
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val duplicateGroups: StateFlow<List<DuplicateGroup>> = allFiles
        .map { files -> DuplicateDetector.findDuplicateGroups(files) }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _deviceDuplicateScanState = MutableStateFlow(DeviceDuplicateScanState())
    val deviceDuplicateScanState: StateFlow<DeviceDuplicateScanState> = _deviceDuplicateScanState.asStateFlow()
    private var duplicateScanJob: Job? = null

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    val analyticsSummary: StateFlow<StorageAnalyticsSummary> = combine(
        allFiles,
        deletedFiles,
        vaultFiles,
        transferRecords,
        _cacheSizeBytes
    ) { active, deleted, vault, transfers, cacheBytes ->
        StorageAnalyticsCalculator.compute(
            allChannelFiles = active + deleted + vault,
            transfers = transfers,
            localCacheBytes = cacheBytes
        )
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StorageAnalyticsSummary())

    val backupScanProgress: StateFlow<BackupScanProgress> = backupEngine.scanProgress

    private val _freeSpaceRefreshTrigger = MutableStateFlow(0)

    val freeSpaceSummary: StateFlow<FreeSpaceSummary> = combine(
        deviceMediaItems,
        allFiles,
        trackedBackupFiles,
        _localMediaHashes,
        _freeSpaceRefreshTrigger
    ) { devItems, cloudList, trackedList, hashMap, _ ->
        FreeSpaceCalculator.computeCandidates(
            deviceItems = devItems,
            cloudFiles = cloudList,
            trackedFiles = trackedList,
            localSha256ByKey = hashMap,
            safFileStateCheck = { tracked ->
                FreeSpaceCalculator.isSafTrackedFileUnchangedOnDevice(context, tracked)
            }
        )
    }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FreeSpaceSummary())

    private val _restoreProgress = MutableStateFlow(RestoreProgressState())
    val restoreProgress: StateFlow<RestoreProgressState> = _restoreProgress.asStateFlow()

    private val _autoBackupFolders = MutableStateFlow<List<AutoBackupFolderItem>>(emptyList())
    val autoBackupFolders: StateFlow<List<AutoBackupFolderItem>> = _autoBackupFolders.asStateFlow()

    private val _isLoadingAutoBackupFolders = MutableStateFlow(false)
    val isLoadingAutoBackupFolders: StateFlow<Boolean> = _isLoadingAutoBackupFolders.asStateFlow()

    private var autoBackupRefreshJob: Job? = null

    val syncState: StateFlow<SyncProgressState> = channelSyncEngine.syncState
    val firstScanState: StateFlow<FirstScanUiState?> = channelSyncEngine.firstScanState
    val downloadProgress: StateFlow<Map<Int, Float>> = storageRepository.activeDownloadProgress
    val uploadProgress: StateFlow<Map<String, Float>> = storageRepository.activeUploadProgress

    private val _channels = MutableStateFlow<List<TelegramChannelInfo>>(emptyList())
    val channels: StateFlow<List<TelegramChannelInfo>> = _channels.asStateFlow()

    private val _isLoadingChannels = MutableStateFlow(false)
    val isLoadingChannels: StateFlow<Boolean> = _isLoadingChannels.asStateFlow()

    private val _channelsUiState = MutableStateFlow(ChannelsUiState())
    val channelsUiState: StateFlow<ChannelsUiState> = _channelsUiState.asStateFlow()

    private var initialScanJob: Job? = null
    private var initialScanChannelId: Long? = null

    private val _isAuthBusy = MutableStateFlow(false)
    val isAuthBusy: StateFlow<Boolean> = _isAuthBusy.asStateFlow()

    private val _authFormError = MutableStateFlow<String?>(null)
    val authFormError: StateFlow<String?> = _authFormError.asStateFlow()

    private val _switchChannelRequested = MutableStateFlow(false)
    val switchChannelRequested: StateFlow<Boolean> = _switchChannelRequested.asStateFlow()

    // Private Vault Security State (hydrated asynchronously off Main thread)
    private val _hasVaultPin = MutableStateFlow(false)
    val hasVaultPin: StateFlow<Boolean> = _hasVaultPin.asStateFlow()

    private val _isVaultUnlocked = MutableStateFlow(false)
    val isVaultUnlocked: StateFlow<Boolean> = _isVaultUnlocked.asStateFlow()

    private val _vaultUiState = MutableStateFlow(VaultUiState())
    val vaultUiState: StateFlow<VaultUiState> = _vaultUiState.asStateFlow()

    private var vaultBackgroundedAtMs: Long = 0L
    private var vaultAutoLockJob: Job? = null
    private var vaultCooldownJob: Job? = null

    // Document Scanner Session
    private val _scannedPages = MutableStateFlow<List<ScannedPage>>(emptyList())
    val scannedPages: StateFlow<List<ScannedPage>> = _scannedPages.asStateFlow()

    private val _isScannerBusy = MutableStateFlow(false)
    val isScannerBusy: StateFlow<Boolean> = _isScannerBusy.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 24)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var incrementalSyncJob: Job? = null
    @Volatile
    private var lastCacheSizeRefreshMs: Long = 0L
    @Volatile
    private var lastForegroundMediaRefreshMs: Long = 0L
    @Volatile
    private var lastForegroundCloudSyncMs: Long = 0L

    init {
        storageRepository.attachedAudioMetadataReader = audioMetadataReader
        channelSyncEngine.attachedAudioMetadataReader = audioMetadataReader
        viewModelScope.launch(Dispatchers.IO) {
            _hasVaultPin.value = vaultCryptoManager.hasAnyVaultConfigured()
            recomputeVaultUiState()
            // Purge any previously stored optional Gemini API key after feature removal.
            cryptoManager.removeEncryptedKey("gemini_optional_api_key_enc")
        }
        viewModelScope.launch {
            combine(
                channelSyncEngine.cloudVaultDiscovery,
                vaultFiles,
                settings.map { it.selectedChannelId }.distinctUntilChanged()
            ) { discovery, files, _ ->
                discovery to files
            }.collect {
                recomputeVaultUiState()
            }
        }
        authManager.startIfCredentialsAvailable()
        backupFolderMonitor.startObserving()
        deviceMediaRepository.ensureObserving()
        deviceMediaRepository.refreshAsync()
        viewModelScope.launch {
            combine(
                deviceMediaItems,
                allFiles,
                trackedBackupFiles,
                pendingOverlaySnapshots
            ) { devItems, cloudList, trackedList, pendingSnap ->
                val sizes = HashSet<Long>()
                for (f in cloudList) {
                    if (UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(f) && f.fileSize > 0L) {
                        sizes.add(f.fileSize)
                    }
                }
                for (t in trackedList) {
                    if (t.fileSize > 0L &&
                        (t.status == BackupFileStatus.BACKED_UP.name ||
                            t.status == BackupFileStatus.UPLOADING.name ||
                            t.status == BackupFileStatus.FAILED.name)
                    ) {
                        sizes.add(t.fileSize)
                    }
                }
                for (p in pendingSnap) {
                    if (p.fileSize > 0L) {
                        sizes.add(p.fileSize)
                    }
                }
                devItems to (sizes as Set<Long>)
            }.collectLatest { (devItems, candidateSizes) ->
                _localMediaHashes.value = localMediaHashCache.resolveCandidateHashes(devItems, candidateSizes)
            }
        }
        viewModelScope.launch {
            allFiles.map { list -> list.filter { it.isAudio } }
                .distinctUntilChanged()
                .collect { audioTracks ->
                    audioPlaybackController.syncCloudAudioTracks(audioTracks)
                }
        }
        viewModelScope.launch(Dispatchers.IO) {
            mediaRepository.triggerStartupTrashPurge()
            backupScheduler.schedulePeriodicTrashPurge()
            delay(600L)
            refreshCacheSize(force = true)
        }
        viewModelScope.launch {
            combine(
                unifiedGalleryItems,
                galleryBackupOverlays,
                uploadProgress,
                _localMediaHashes
            ) { items, overlays, upProgress, hashes ->
                Triple(items, overlays, upProgress to hashes)
            }.collectLatest { (items, overlays, extra) ->
                val (upProgress, hashes) = extra
                mediaRepository.syncFromGallerySnapshot(
                    unifiedItems = items,
                    overlays = overlays,
                    uploadProgress = upProgress,
                    localHashes = hashes
                )
            }
        }
        viewModelScope.launch {
            authState.collect { state ->
                when (state) {
                    is TelegramAuthState.Ready -> {
                        _authFormError.value = null
                        backupEngine.ensureLegacyFolderConfigs()
                        backupEngine.migrateLegacyBackupSelectionsIfNeeded()
                        val snap = settingsRepository.getSnapshot()
                        refreshAutoBackupFolders()
                        if (snap.selectedChannelId == null) {
                            refreshChannels()
                        } else {
                            val selectedChannelId = snap.selectedChannelId
                            launch(Dispatchers.IO) {
                                channelSyncEngine.discoverCloudVault(selectedChannelId, forceRefresh = false)
                            }
                            if (channelSyncEngine.isChannelScanCompleted(selectedChannelId)) {
                                AppSettingsRepository.markChannelScanCompletedSync(context, selectedChannelId)
                                channelSyncEngine.syncIncremental()
                            } else {
                                startOrResumeInitialScan(selectedChannelId)
                            }
                            if (!snap.backupPaused) {
                                launch(Dispatchers.IO) {
                                    if (storageRepository.hasActionableDownloads()) {
                                        com.example.storage.TransferDownloadWorker.enqueue(context)
                                        storageRepository.processPendingDownloads()
                                    }
                                }
                            }
                            val hasAnySources = snap.backupFolderUris.isNotEmpty() ||
                                snap.selectedMediaBucketIds.isNotEmpty() ||
                                snap.enabledPresetBackupFolders.isNotEmpty()
                            if ((snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused) {
                                backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                                if (hasAnySources) {
                                    scheduleTriggersForSnapshot(snap)
                                    backupFolderMonitor.triggerImmediateReconciliation()
                                } else {
                                    storageRepository.processPendingUploads()
                                }
                            } else if (!snap.backupPaused) {
                                launch(Dispatchers.IO) {
                                    if (storageRepository.hasActionableUploads()) {
                                        backupScheduler.triggerImmediateUpload(wifiOnly = false)
                                        storageRepository.processPendingUploads()
                                    }
                                }
                            }
                        }
                    }
                    is TelegramAuthState.Closed -> {
                        _profilePhotoPath.value = null
                        authManager.startIfCredentialsAvailable()
                    }
                    is TelegramAuthState.WaitPhoneNumber,
                    is TelegramAuthState.WaitApiCredentials,
                    is TelegramAuthState.LoggingOut -> {
                        _profilePhotoPath.value = null
                    }
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            combine(
                authState,
                settings.map { it.selectedChannelId }.distinctUntilChanged()
            ) { state, channelId ->
                state to channelId
            }.collectLatest { (state, channelId) ->
                if (state is TelegramAuthState.Ready) {
                    val userLocal = state.user?.profilePhotoLocalPath?.takeIf {
                        File(it).let { f -> f.exists() && f.length() > 0L }
                    }
                    if (userLocal != null) {
                        _profilePhotoPath.value = userLocal
                    }
                    val resolved = withContext(Dispatchers.IO) {
                        runCatching { tdLibGateway.resolveProfilePhotoPath(channelId) }.getOrNull()
                    }
                    _profilePhotoPath.value = resolved
                } else if (state !is TelegramAuthState.Uninitialized) {
                    _profilePhotoPath.value = null
                }
            }
        }
        viewModelScope.launch {
            authManager.updates.collect { evt ->
                if (evt is com.example.telegram.TdLibUpdateEvent.ProfileUpdated &&
                    authState.value is TelegramAuthState.Ready
                ) {
                    val channelId = settings.value.selectedChannelId
                    val resolved = withContext(Dispatchers.IO) {
                        runCatching { tdLibGateway.resolveProfilePhotoPath(channelId) }.getOrNull()
                    }
                    _profilePhotoPath.value = resolved
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            tdLibGateway.connectionStatus
                .collect { status ->
                    if (status == ConnectionStatus.READY) {
                        launch {
                            storageRepository.flushPendingCloudIndexIfNeeded()
                        }
                        val snap = settingsRepository.getSnapshot()
                        if (!snap.backupPaused) {
                            val (resumedUploads, resumedDownloads) = storageRepository.resumeNetworkWaitingTransfers()
                            if (resumedDownloads || storageRepository.hasActionableDownloads()) {
                                com.example.storage.TransferDownloadWorker.enqueue(context)
                                launch { storageRepository.processPendingDownloads() }
                            }
                            if (snap.selectedChannelId != null &&
                                (resumedUploads || storageRepository.hasActionableUploads())
                            ) {
                                backupScheduler.triggerImmediateUpload(wifiOnly = false)
                                launch { storageRepository.processPendingUploads() }
                            }
                        }
                    }
                }
        }
        viewModelScope.launch(Dispatchers.IO) {
            combine(
                authState,
                settings.map { it.selectedChannelId }.distinctUntilChanged()
            ) { state, channelId ->
                state to channelId
            }
                .distinctUntilChanged()
                .collect { (state, channelId) ->
                    if (state is TelegramAuthState.Ready && channelId != null) {
                        val snap = settingsRepository.getSnapshot()
                        if (!snap.backupPaused) {
                            if (storageRepository.hasActionableDownloads()) {
                                com.example.storage.TransferDownloadWorker.enqueue(context)
                                launch { storageRepository.processPendingDownloads() }
                            }
                            if (storageRepository.hasActionableUploads()) {
                                backupScheduler.triggerImmediateUpload(wifiOnly = false)
                                launch { storageRepository.processPendingUploads() }
                            }
                        }
                    }
                }
        }
    }

    fun observeFile(internalId: String) = storageRepository.observeFileById(internalId)

    fun observeAlbumFiles(albumId: String) = storageRepository.observeAlbumFiles(albumId)
        .map { list ->
            list.filterNot { CloudHiddenFilter.isHiddenOrBlankImage(it) }
                .distinctBy { it.internalId }
                .sortedWith(DefaultMediaComparator)
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()

    fun observeFolderFiles(
        folderId: String,
        sortOption: FileSortOption = FileSortOption.NAME_ASC
    ): Flow<List<CloudFileEntity>> = allFiles
        .map { list ->
            val scoped = list.filter { !it.isDeleted && !it.isVaultLocked && it.folderId == folderId }
                .distinctBy { it.internalId }
            when (sortOption) {
                FileSortOption.DATE_DESC -> scoped.sortedWith(
                    compareByDescending<CloudFileEntity> { it.uploadTimestamp }.thenBy { it.internalId }
                )
                FileSortOption.NAME_ASC -> scoped.sortedWith(
                    compareBy<CloudFileEntity> { it.originalFilename.lowercase() }.thenBy { it.internalId }
                )
                FileSortOption.SIZE_DESC -> scoped.sortedWith(
                    compareByDescending<CloudFileEntity> { it.fileSize }.thenBy { it.internalId }
                )
                FileSortOption.TYPE_ASC -> scoped.sortedWith(
                    compareBy<CloudFileEntity> { it.mimeType.lowercase() }.thenBy { it.internalId }
                )
            }
        }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()

    fun observeFileVersions(fileInternalId: String): Flow<List<FileVersionEntity>> =
        cloudOperationsRepository.observeVersions(fileInternalId)

    fun onAppForegrounded() {
        val now = System.currentTimeMillis()
        val permissionNow = GalleryPermissionHelper.checkPermissionState(context)
        val permissionOrPartialRefresh = permissionNow != deviceMediaRepository.permissionState.value ||
            permissionNow == GalleryPermissionState.PARTIAL_GRANTED
        if (permissionOrPartialRefresh || now - lastForegroundMediaRefreshMs >= 2_500L) {
            lastForegroundMediaRefreshMs = now
            backupFolderMonitor.triggerImmediateReconciliation()
            deviceMediaRepository.refreshIfStaleAsync(maxAgeMs = 5_000L)
        }
        if (now - lastForegroundCloudSyncMs >= 5_000L) {
            lastForegroundCloudSyncMs = now
            syncCloudSilently(reconcileIfStale = true)
        }
        vaultAutoLockJob?.cancel()
        vaultAutoLockJob = null
        // Enforce Private Vault auto-lock timeout on return to foreground
        val timeoutSec = settings.value.vaultAutoLockSeconds
        if (_isVaultUnlocked.value && vaultBackgroundedAtMs > 0L) {
            val elapsedMs = now - vaultBackgroundedAtMs
            if (timeoutSec == 0 || elapsedMs >= timeoutSec * 1000L) {
                lockVault(silent = true)
            }
        }
        vaultBackgroundedAtMs = 0L
        startForegroundIncrementalSyncLoop()
    }

    fun syncCloudSilently(reconcileIfStale: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val snap = settingsRepository.getSnapshot()
            val selectedChannelId = snap.selectedChannelId ?: return@launch
            if (authState.value !is TelegramAuthState.Ready) return@launch
            if (syncState.value.isSyncing) return@launch
            val needsInitialHistory = reconcileIfStale && !channelSyncEngine.hasCachedSyncState(selectedChannelId)
            if (needsInitialHistory) {
                channelSyncEngine.reconstructFromChannelHistory()
            } else {
                val incResult = channelSyncEngine.syncIncremental()
                if (incResult.isFailure && !channelSyncEngine.isLikelyOfflineError(incResult.exceptionOrNull())) {
                    channelSyncEngine.reconstructFromChannelHistory()
                }
            }
        }
    }

    fun retryGallerySync() {
        deviceMediaRepository.refreshAsync(force = false)
        syncCloudSilently(reconcileIfStale = false)
    }

    fun clearNewGalleryBadges() {
        deviceMediaRepository.clearNewItemBadges()
    }

    fun onAppBackgrounded() {
        vaultBackgroundedAtMs = System.currentTimeMillis()
        if (_isVaultUnlocked.value) {
            val timeoutSec = settings.value.vaultAutoLockSeconds
            if (timeoutSec <= 0) {
                lockVault(silent = true)
            } else {
                vaultAutoLockJob?.cancel()
                vaultAutoLockJob = viewModelScope.launch {
                    delay(timeoutSec * 1000L)
                    if (_isVaultUnlocked.value) {
                        lockVault(silent = true)
                    }
                }
            }
        }
        incrementalSyncJob?.cancel()
        incrementalSyncJob = null
    }

    private fun startForegroundIncrementalSyncLoop() {
        if (incrementalSyncJob?.isActive == true) return
        incrementalSyncJob = viewModelScope.launch {
            while (isActive) {
                delay(30_000L)
                val snap = settingsRepository.getSnapshot()
                if (authState.value is TelegramAuthState.Ready &&
                    snap.selectedChannelId != null &&
                    !syncState.value.isSyncing &&
                    !channelSyncEngine.isGalleryScrolling() &&
                    !channelSyncEngine.isGallerySelectionActive()
                ) {
                    channelSyncEngine.syncIncremental()
                }
            }
        }
    }

    // ---- Telegram Authentication & Channel Setup ----

    fun saveApiCredentials(apiIdText: String, apiHash: String) {
        val parsedId = apiIdText.trim().toIntOrNull()
        if (parsedId == null || parsedId <= 0) {
            _authFormError.value = "API ID must be a valid positive number from my.telegram.org."
            return
        }
        val res = authManager.saveAndInitializeCredentials(parsedId, apiHash)
        res.onSuccess { _authFormError.value = null }
            .onFailure { _authFormError.value = it.message }
    }

    fun submitPhoneNumber(phone: String) {
        viewModelScope.launch {
            _isAuthBusy.value = true
            _authFormError.value = null
            authManager.submitPhoneNumber(phone).onFailure {
                _authFormError.value = it.message ?: "Unable to send phone number"
            }
            _isAuthBusy.value = false
        }
    }

    fun submitVerificationCode(code: String) {
        viewModelScope.launch {
            _isAuthBusy.value = true
            _authFormError.value = null
            authManager.submitVerificationCode(code).onFailure {
                _authFormError.value = it.message ?: "Invalid verification code"
            }
            _isAuthBusy.value = false
        }
    }

    fun resendCode() {
        viewModelScope.launch {
            authManager.resendCode()
                .onSuccess { _snackbarEvents.tryEmit("Verification code resent.") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Could not resend code.") }
        }
    }

    fun submitTwoFactorPassword(password: String) {
        viewModelScope.launch {
            _isAuthBusy.value = true
            _authFormError.value = null
            authManager.submitTwoFactorPassword(password).onFailure {
                _authFormError.value = it.message ?: "Incorrect 2FA password"
            }
            _isAuthBusy.value = false
        }
    }

    fun observeChannelScanState(channelId: Long): Flow<ChannelScanStateEntity?> =
        channelSyncEngine.observeChannelScanState(channelId)

    fun startOrResumeInitialScan(channelId: Long) {
        if (initialScanChannelId == channelId && initialScanJob?.isActive == true) {
            return
        }
        initialScanJob?.cancel()
        initialScanChannelId = channelId
        initialScanJob = viewModelScope.launch {
            channelSyncEngine.runInitialChannelScan(
                channelId = channelId,
                onCompleted = { completedId ->
                    AppSettingsRepository.markChannelScanCompletedSync(context, completedId)
                }
            )
        }
    }

    fun retryInitialScan() {
        val channelId = settings.value.selectedChannelId ?: initialScanChannelId ?: return
        initialScanJob?.cancel()
        initialScanChannelId = null
        startOrResumeInitialScan(channelId)
    }

    fun refreshChannels() {
        viewModelScope.launch {
            _isLoadingChannels.value = true
            _channelsUiState.value = _channelsUiState.value.copy(
                isLoading = true,
                isOffline = false,
                errorMessage = null
            )
            authManager.listChannels()
                .onSuccess { list ->
                    _channels.value = list
                    _channelsUiState.value = ChannelsUiState(
                        channels = list,
                        isLoading = false,
                        hasLoaded = true,
                        isOffline = false,
                        errorMessage = null
                    )
                }
                .onFailure { err ->
                    val offline = FirstScanCountHelper.isLikelyOfflineError(err)
                    _channelsUiState.value = ChannelsUiState(
                        channels = _channels.value,
                        isLoading = false,
                        hasLoaded = true,
                        isOffline = offline,
                        errorMessage = err.message ?: "Couldn't load channels"
                    )
                }
            _isLoadingChannels.value = false
        }
    }

    fun selectChannel(chatId: Long) {
        viewModelScope.launch {
            _isLoadingChannels.value = true
            val previousChannelId = settingsRepository.getSnapshot().selectedChannelId
            authManager.selectAndVerifyChannel(chatId)
                .onSuccess { info ->
                    if (previousChannelId != null && previousChannelId != info.chatId) {
                        initialScanJob?.cancel()
                        initialScanChannelId = null
                        channelSyncEngine.resetSyncState()
                        // Preserve every channel's Room index & scan progress across switches.
                        storageRepository.clearInMemoryChannelCaches()
                        mediaRepository.clearCloudOnlyCache()
                        localMediaHashCache.clear()
                    }
                    _switchChannelRequested.value = false
                    if (channelSyncEngine.isChannelScanCompleted(info.chatId)) {
                        AppSettingsRepository.markChannelScanCompletedSync(context, info.chatId)
                        launch(Dispatchers.IO) {
                            channelSyncEngine.syncIncremental()
                        }
                    } else {
                        startOrResumeInitialScan(info.chatId)
                    }
                    launch(Dispatchers.IO) {
                        channelSyncEngine.discoverCloudVault(info.chatId, forceRefresh = true)
                    }
                    backupFolderMonitor.triggerImmediateReconciliation()
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Channel permission check failed")
                }
            _isLoadingChannels.value = false
        }
    }

    fun createPrivateChannel(title: String) {
        viewModelScope.launch {
            _isLoadingChannels.value = true
            authManager.createAndSelectPrivateChannel(title)
                .onSuccess { info ->
                    _switchChannelRequested.value = false
                    _snackbarEvents.tryEmit("Created private channel: ${info.title}")
                    refreshChannels()
                    backupFolderMonitor.triggerImmediateReconciliation()
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Failed to create channel")
                }
            _isLoadingChannels.value = false
        }
    }

    fun requestSwitchChannel() {
        _switchChannelRequested.value = true
        refreshChannels()
    }

    fun cancelSwitchChannel() {
        _switchChannelRequested.value = false
    }

    fun syncChannelHistory() {
        viewModelScope.launch {
            storageRepository.flushPendingCloudIndexIfNeeded()
            channelSyncEngine.reconstructFromChannelHistory()
                .onSuccess { state ->
                    _snackbarEvents.tryEmit(
                        "Synced ${state.recoveredFiles} files, ${state.recoveredFolders} folders, ${state.recoveredAlbums} albums"
                    )
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Channel sync failed")
                }
        }
    }

    // ---- Upload & Transfer Management ----

    fun uploadUris(
        uris: List<Uri>,
        folderId: String? = null,
        albumId: String? = null,
        isVaultLocked: Boolean = false
    ) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val encryptVault = isVaultLocked && settingsRepository.getSnapshot().vaultEncryptUploads
            storageRepository.stageUrisForUpload(
                uris = uris,
                folderId = folderId,
                albumId = albumId,
                isVaultLocked = isVaultLocked,
                encryptClientSide = encryptVault
            )
                .onSuccess { res ->
                    if (res.duplicateSkippedCount > 0) {
                        val name = res.existingDuplicateFileName ?: "This file"
                        _duplicateUploadPrompt.value = DuplicateUploadPrompt(
                            fileName = name,
                            existingFileId = res.existingDuplicateFileId,
                            skippedCount = res.duplicateSkippedCount
                        )
                    }
                    if (res.uploadedCount > 0) {
                        emitTransferLaunch(
                            direction = PaperPlaneDirection.UPLOAD,
                            label = if (res.uploadedCount == 1) "Uploading file" else "${res.uploadedCount} files",
                            thumbnailModel = uris.firstOrNull()
                        )
                        backupScheduler.triggerImmediateUpload(wifiOnly = false)
                        storageRepository.processPendingUploads()
                    }
                    if (res.duplicateSkippedCount > 0) {
                        val dupMsg = if (res.duplicateSkippedCount == 1 && res.existingDuplicateFileName != null) {
                            "Duplicate skipped: ${res.existingDuplicateFileName} already in cloud."
                        } else {
                            "Skipped ${res.duplicateSkippedCount} duplicate(s) already in cloud."
                        }
                        _snackbarEvents.tryEmit(dupMsg)
                    }
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Failed to stage files")
                }
        }
    }

    fun uploadFolderTree(
        treeUri: Uri,
        targetParentFolderId: String? = null,
        isVaultLocked: Boolean = false
    ) {
        viewModelScope.launch {
            _snackbarEvents.tryEmit("Scanning selected folder and subfolders...")
            val encryptVault = isVaultLocked && settingsRepository.getSnapshot().vaultEncryptUploads
            storageRepository.stageFolderTreeForUpload(
                treeUri = treeUri,
                targetParentFolderId = targetParentFolderId,
                isVaultLocked = isVaultLocked,
                encryptClientSide = encryptVault
            )
                .onSuccess { res ->
                    if (res.duplicateSkippedCount > 0) {
                        _duplicateUploadPrompt.value = DuplicateUploadPrompt(
                            fileName = res.existingDuplicateFileName ?: "Selected file(s)",
                            existingFileId = res.existingDuplicateFileId,
                            skippedCount = res.duplicateSkippedCount
                        )
                    }
                    if (res.uploadedCount > 0) {
                        emitTransferLaunch(
                            direction = PaperPlaneDirection.UPLOAD,
                            label = if (res.uploadedCount == 1) "Uploading file" else "${res.uploadedCount} files"
                        )
                        backupScheduler.triggerImmediateUpload(wifiOnly = false)
                        storageRepository.processPendingUploads()
                        if (res.duplicateSkippedCount > 0) {
                            _snackbarEvents.tryEmit("Skipped ${res.duplicateSkippedCount} duplicate(s).")
                        }
                    } else if (res.duplicateSkippedCount > 0) {
                        _snackbarEvents.tryEmit("Skipped ${res.duplicateSkippedCount} duplicate(s).")
                    } else {
                        _snackbarEvents.tryEmit("Selected folder had no new files to upload.")
                    }
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Failed to stage folder upload")
                }
        }
    }

    fun uploadNewFileVersion(targetFileId: String, uri: Uri) {
        viewModelScope.launch {
            val existing = storageRepository.observeAllFiles()
            val target = allFiles.value.find { it.internalId == targetFileId }
                ?: vaultFiles.value.find { it.internalId == targetFileId }
            val encrypt = target?.isClientEncrypted ?: false
            val isVault = target?.isVaultLocked ?: false
            storageRepository.stageUrisForUpload(
                uris = listOf(uri),
                folderId = target?.folderId,
                albumId = target?.albumId,
                isVaultLocked = isVault,
                encryptClientSide = encrypt,
                replaceExistingFileId = targetFileId
            ).onSuccess {
                _snackbarEvents.tryEmit("Uploading new file version...")
                backupScheduler.triggerImmediateUpload(wifiOnly = false)
                storageRepository.processPendingUploads()
            }.onFailure {
                _snackbarEvents.tryEmit(it.message ?: "Version upload failed")
            }
        }
    }

    fun restoreFileVersion(versionId: String) {
        viewModelScope.launch {
            cloudOperationsRepository.restoreVersion(versionId)
                .onSuccess { _snackbarEvents.tryEmit("Restored selected file version") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Rollback failed") }
        }
    }

    fun retryUpload(uploadId: String) {
        viewModelScope.launch {
            storageRepository.retryFailedUpload(uploadId)
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Retry upload failed") }
        }
    }

    fun backupLocalFile(internalId: String) {
        viewModelScope.launch {
            backupScheduler.triggerImmediateUpload(wifiOnly = false)
            storageRepository.enqueueLocalCloudFileForUpload(internalId)
                .onSuccess {
                    val thumb = allFiles.value.find { it.internalId == internalId }
                        ?.thumbnailLocalPath
                        ?.takeIf { it.isNotBlank() }
                        ?.let { java.io.File(it) }
                    emitTransferLaunch(
                        direction = PaperPlaneDirection.UPLOAD,
                        label = "Uploading file",
                        thumbnailModel = thumb
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(err.message ?: "Unable to queue file upload")
                }
        }
    }

    fun cancelUpload(uploadId: String) {
        viewModelScope.launch {
            storageRepository.cancelPendingUpload(uploadId)
        }
    }

    fun cancelTransfer(transferId: String) {
        viewModelScope.launch {
            storageRepository.cancelTransfer(transferId)
        }
    }

    fun retryTransfer(transferId: String) {
        viewModelScope.launch {
            storageRepository.retryTransfer(transferId)
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Retry failed") }
        }
    }

    fun pauseTransfer(transferId: String) {
        viewModelScope.launch {
            storageRepository.pauseTransfer(transferId)
        }
    }

    fun resumeTransfer(transferId: String) {
        viewModelScope.launch {
            storageRepository.resumeTransfer(transferId)
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Resume failed") }
        }
    }

    fun pauseAllTransfers() {
        viewModelScope.launch {
            storageRepository.pauseAllTransfers()
        }
    }

    fun resumeAllTransfers() {
        viewModelScope.launch {
            storageRepository.resumeAllTransfers()
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Resume failed") }
        }
    }

    fun clearCompletedTransfers() {
        viewModelScope.launch {
            cloudOperationsRepository.clearCompletedTransfers()
        }
    }

    fun deleteSelectedTransfers(transferIds: List<String>) {
        if (transferIds.isEmpty()) return
        viewModelScope.launch {
            val count = storageRepository.deleteTransfers(transferIds)
            _snackbarEvents.tryEmit(
                if (count == 1) "Deleted 1 transfer entry" else "Deleted $count transfer entries"
            )
        }
    }

    fun redownloadSelectedTransfers(transferIds: List<String>) {
        if (transferIds.isEmpty()) return
        viewModelScope.launch {
            val res = storageRepository.redownloadTransfers(transferIds)
            val msg = buildString {
                if (res.queuedCount > 0) append("Re-downloading ${res.queuedCount} file(s). ")
                if (res.alreadyActiveCount > 0) append("${res.alreadyActiveCount} already active. ")
                if (res.skippedCount > 0) append("${res.skippedCount} skipped.")
            }.trim().ifBlank { "No downloadable cloud files selected." }
            _snackbarEvents.tryEmit(msg)
        }
    }

    val thumbnailReadyEvents = mediaPreloadManager.thumbnailReadyEvents

    fun peekReadyThumbnailPath(internalId: String): String? =
        mediaPreloadManager.peekReadyThumbnailPath(internalId)

    fun peekMicroThumbnailBytes(file: CloudFileEntity): ByteArray? =
        mediaPreloadManager.peekMicroThumbnailBytes(file)

    fun isThumbnailPermanentlyMissing(file: CloudFileEntity): Boolean =
        mediaPreloadManager.isThumbnailPermanentlyMissing(file)

    fun setGalleryScrolling(isScrolling: Boolean) {
        channelSyncEngine.setGalleryScrolling(isScrolling)
    }

    fun setGallerySelectionActive(isActive: Boolean) {
        channelSyncEngine.setGallerySelectionActive(isActive)
    }

    fun ensureThumbnail(file: CloudFileEntity, priority: Int = com.example.storage.MediaPreloadManager.PRIORITY_VISIBLE_THUMB) {
        mediaPreloadManager.enqueueThumbnailPreload(file, priority)
    }

    fun cancelThumbnail(file: CloudFileEntity) {
        mediaPreloadManager.cancelThumbnailForFile(file)
    }

    fun cancelLookaheadThumbnails() {
        mediaPreloadManager.cancelLookaheadThumbnails()
    }

    fun retainOnlyThumbnailKeys(activeKeys: Set<String>) {
        mediaPreloadManager.retainOnlyThumbnailKeys(activeKeys)
    }

    fun onViewerPageFocused(items: List<CloudFileEntity>, activeIndex: Int) {
        mediaPreloadManager.onViewerPageFocused(items, activeIndex)
    }

    fun cancelActiveDownload(internalId: String) {
        viewModelScope.launch {
            storageRepository.cancelActiveDownload(internalId)
        }
    }

    fun downloadFile(internalId: String, pinOffline: Boolean = true) {
        downloadFiles(listOf(internalId), pinOffline = pinOffline)
    }

    fun downloadFiles(internalIds: List<String>, pinOffline: Boolean = true) {
        if (internalIds.isEmpty()) return
        viewModelScope.launch {
            val result = storageRepository.enqueueDownloads(
                internalIds = internalIds,
                exportToGallery = false,
                pinOffline = pinOffline
            )
            refreshCacheSize()
            if (result.queuedCount > 0) {
                val idSet = internalIds.toSet()
                val firstThumb = allFiles.value.firstOrNull { it.internalId in idSet && !it.thumbnailLocalPath.isNullOrBlank() }
                    ?.thumbnailLocalPath
                    ?.let { java.io.File(it) }
                emitTransferLaunch(
                    direction = PaperPlaneDirection.DOWNLOAD,
                    label = if (result.queuedCount == 1) "Downloading file" else "${result.queuedCount} files",
                    thumbnailModel = firstThumb
                )
            } else if (result.alreadyActiveCount > 0) {
                _snackbarEvents.tryEmit("Already downloading selected file(s)")
            } else {
                _snackbarEvents.tryEmit("Unable to queue download")
            }
        }
    }

    fun downloadSelectedGalleryItems(items: List<UnifiedGalleryItem>) {
        if (items.isEmpty()) return
        val downloadableIds = items.mapNotNull { item ->
            val cloud = item.cloudFile ?: return@mapNotNull null
            if (item.deviceItem == null) cloud.internalId else null
        }.distinct()
        val localCount = items.size - downloadableIds.size
        if (downloadableIds.isEmpty()) {
            _snackbarEvents.tryEmit(
                if (localCount > 0) "Selected media is already saved on this device"
                else "No downloadable cloud media selected"
            )
            return
        }
        viewModelScope.launch {
            val result = storageRepository.enqueueDownloads(
                internalIds = downloadableIds,
                exportToGallery = true,
                pinOffline = false
            )
            if (result.queuedCount > 0) {
                val firstCloudThumb = items.firstOrNull { it.deviceItem == null && it.cloudFile != null }?.cloudFile?.thumbnailLocalPath
                emitTransferLaunch(
                    direction = PaperPlaneDirection.DOWNLOAD,
                    label = if (result.queuedCount == 1) "Downloading item" else "${result.queuedCount} items",
                    thumbnailModel = firstCloudThumb?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
                )
            } else if (result.alreadyActiveCount > 0) {
                _snackbarEvents.tryEmit("Already downloading selected item(s)")
            } else {
                _snackbarEvents.tryEmit("Unable to queue selected download(s)")
            }
        }
    }

    suspend fun openFileFromTelegramCloud(internalId: String): Result<CloudViewTarget> {
        val result = storageRepository.openFileFromTelegramCloud(internalId)
        result.onFailure { err ->
            android.util.Log.e("VaultViewModel", "openFileFromTelegramCloud($internalId) failed: ${err.message}", err)
        }
        refreshCacheSize()
        return result
    }

    suspend fun invalidateViewerImageCache(internalId: String) {
        storageRepository.invalidateViewerImageCache(internalId)
        refreshCacheSize()
    }

    suspend fun downloadFileForPlayback(internalId: String): File? {
        val result = storageRepository.prepareFileForViewing(internalId)
        refreshCacheSize()
        return result.getOrNull()
    }

    suspend fun prepareVideoStreamTarget(internalId: String): VideoPlayTarget? {
        val result = storageRepository.prepareVideoStreamTarget(internalId)
        refreshCacheSize()
        return result.getOrNull()
    }

    fun createTdLibStreamFactory(fileId: Int, fileSize: Long): TdLibVideoDataSource.Factory =
        TdLibVideoDataSource.Factory(
            tdLibGateway = tdLibGateway,
            fileId = fileId,
            knownSize = fileSize,
            deleteTdLibTempOnClose = false
        )

    suspend fun refreshLiveTdLibFileId(internalId: String): Int? =
        storageRepository.refreshLiveTdLibFileId(internalId)?.first

    suspend fun openCloudPdfProxy(fileId: Int, fileSize: Long): Result<Pair<ParcelFileDescriptor, () -> Unit>> =
        withContext(Dispatchers.IO) {
            runCatching {
                TdLibPdfProxyOpener.openProxyPdf(
                    context = context,
                    tdLibGateway = tdLibGateway,
                    fileId = fileId,
                    knownFileSize = fileSize,
                    deleteTdLibTempOnRelease = true
                )
            }
        }

    fun releaseTemporaryViewCache(internalId: String, explicitTdLibFileId: Int? = null) {
        viewModelScope.launch {
            storageRepository.releaseTemporaryViewCache(
                internalId = internalId,
                explicitTdLibFileId = explicitTdLibFileId,
                skipIfActiveAudio = true
            )
            refreshCacheSize()
        }
    }

    fun saveFileToDeviceUri(internalId: String, destinationUri: Uri) {
        viewModelScope.launch {
            _snackbarEvents.tryEmit("Saving original file to device...")
            val prepared = storageRepository.prepareFileForViewing(internalId).getOrNull()
            if (prepared == null || !prepared.exists()) {
                _snackbarEvents.tryEmit("Failed to download file from Telegram cloud")
                return@launch
            }
            val copiedOk = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                        prepared.inputStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var read = input.read(buf)
                            while (read >= 0) {
                                if (read > 0) out.write(buf, 0, read)
                                read = input.read(buf)
                            }
                            out.flush()
                        }
                    } != null
                }.getOrDefault(false)
            }
            refreshCacheSize()
            _snackbarEvents.tryEmit(
                if (copiedOk) "Saved original quality file to device"
                else "Unable to write file to selected destination"
            )
        }
    }

    fun downloadFolderOffline(folderId: String?) {
        viewModelScope.launch {
            _snackbarEvents.tryEmit("Downloading folder for offline access...")
            cloudOperationsRepository.downloadFolderOffline(folderId)
                .onSuccess { count ->
                    refreshCacheSize()
                    _snackbarEvents.tryEmit("Pinned $count file(s) offline")
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Offline folder download failed") }
        }
    }

    fun downloadSelectedFolderFiles(
        folderId: String?,
        folderName: String,
        selectedIds: List<String>
    ) {
        val distinctIds = selectedIds.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return
        viewModelScope.launch {
            val res = storageRepository.enqueueFolderScopedDownloads(
                folderId = folderId,
                selectedIds = distinctIds
            )
            val msg = buildFolderDownloadSummaryMessage(
                folderName = folderName,
                queuedCount = res.queuedCount,
                alreadyActiveCount = res.alreadyActiveCount,
                alreadyOnDeviceCount = res.alreadyOnDeviceCount,
                skippedStorageFullCount = res.skippedStorageFullCount
            )
            _snackbarEvents.tryEmit(msg)
            if (res.queuedCount > 0) {
                emitTransferLaunch(
                    direction = PaperPlaneDirection.DOWNLOAD,
                    label = if (res.queuedCount == 1) "Downloading 1 file" else "Downloading ${res.queuedCount} files",
                    thumbnailModel = null
                )
            }
            refreshCacheSize()
        }
    }

    fun removeLocalCopyOnly(internalId: String) {
        viewModelScope.launch {
            cloudOperationsRepository.removeLocalCopyOnly(internalId)
                .onSuccess { freed ->
                    refreshCacheSize()
                    _snackbarEvents.tryEmit(
                        if (freed > 0L) "Removed device copy (${HashUtils.formatBytes(freed)} freed). Kept safely on Telegram."
                        else "Cleared local offline pin. File stays safe in Telegram."
                    )
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Could not remove local copy") }
        }
    }

    fun toggleOfflinePin(internalId: String) {
        viewModelScope.launch {
            storageRepository.toggleOfflinePin(internalId)
                .onSuccess { pinned ->
                    refreshCacheSize()
                    _snackbarEvents.tryEmit(if (pinned) "Pinned offline" else "Removed offline pin")
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Failed to update offline status")
                }
        }
    }

    fun toggleFavorite(internalId: String) {
        viewModelScope.launch {
            cloudOperationsRepository.toggleFavorite(internalId)
                .onSuccess { fav ->
                    _snackbarEvents.tryEmit(if (fav) "Added to Favorites" else "Removed from Favorites")
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Favorite update failed") }
        }
    }

    // ---- Unified Media Repository & Transfer Manager (Photo Viewer & Video Player) ----

    fun observeMediaItem(mediaId: String): Flow<MediaItemEntity?> =
        mediaRepository.observeMediaItem(mediaId)

    suspend fun ensureMediaItemForDevice(
        item: DeviceMediaItem,
        isBackedUp: Boolean,
        cloudFile: CloudFileEntity?
    ): MediaItemEntity = mediaRepository.ensureEntityForDeviceItem(item, isBackedUp, cloudFile)

    suspend fun ensureMediaItemForCloud(cloudFile: CloudFileEntity): MediaItemEntity =
        mediaRepository.ensureEntityForCloudFile(cloudFile)

    suspend fun verifyOrRecoverLocalUri(
        item: MediaItemEntity,
        forceRetry: Boolean = false
    ): UriRecoveryResult = mediaRepository.verifyOrRecoverLocalUri(item, forceRetry = forceRetry)

    suspend fun verifyOrRecoverDeviceItem(
        item: DeviceMediaItem,
        forceRetry: Boolean = false
    ): UriRecoveryResult = deviceMediaRepository.verifyOrRecoverDeviceItem(
        item = item,
        expectedSha256 = _localMediaHashes.value[item.uniqueKey].orEmpty(),
        forceRetry = forceRetry
    )

    fun toggleMediaFavorite(mediaId: String) {
        viewModelScope.launch {
            mediaRepository.toggleFavorite(mediaId)
                .onSuccess { fav ->
                    _snackbarEvents.tryEmit(if (fav) "Added to Favorites" else "Removed from Favorites")
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Favorite update failed") }
        }
    }

    fun enqueueSingleMediaBackup(item: MediaItemEntity) {
        viewModelScope.launch {
            transferManager.enqueueSingleBackup(item)
                .onSuccess { msg -> _snackbarEvents.tryEmit(msg) }
                .onFailure { err -> _snackbarEvents.tryEmit(err.message ?: "Backup failed") }
        }
    }

    suspend fun downloadMediaToGallery(item: MediaItemEntity): DownloadToGalleryOutcome =
        transferManager.downloadToGallery(item)

    fun cancelMediaGalleryDownload(mediaId: String, cloudInternalId: String?) {
        transferManager.cancelGalleryDownload(mediaId, cloudInternalId)
    }

    suspend fun prepareShareMediaPayload(
        item: MediaItemEntity,
        onProgress: (Int) -> Unit = {}
    ): Result<PreparedSharePayload> = transferManager.prepareSharePayload(item, onProgress)

    fun cancelShareMediaPreparation(mediaId: String, cloudInternalId: String?) {
        transferManager.cancelSharePreparation(mediaId, cloudInternalId)
    }

    fun cleanupShareTempFile(tempFile: File?) {
        transferManager.cleanupShareTempFile(tempFile)
    }

    suspend fun saveRotatedImage(
        item: MediaItemEntity,
        rotationDegreesCw: Int,
        mode: EditedSaveMode
    ): Result<SavedEditResult> = transferManager.saveRotatedImage(item, rotationDegreesCw, mode)

    suspend fun saveCroppedBitmap(
        item: MediaItemEntity,
        croppedBitmap: Bitmap,
        mode: EditedSaveMode
    ): Result<SavedEditResult> = transferManager.saveCroppedBitmap(item, croppedBitmap, mode)

    suspend fun restoreUndoEdit(result: SavedEditResult, mediaId: String): Result<Unit> =
        transferManager.restoreUndoEdit(result, mediaId)

    suspend fun moveMediaToTrash(
        mediaId: String,
        scope: DeleteMediaScope
    ): Result<TrashRestoreSnapshot> {
        val deviceKey = deviceMediaItems.value.firstOrNull { "local_${it.uniqueKey}" == mediaId }?.uniqueKey
            ?: mediaId.removePrefix("local_").takeIf { mediaId.startsWith("local_") }
        val reserved = deletionCoordinator.tryBeginTrash(
            stableKeys = listOf(mediaId),
            deviceKeys = if (scope != DeleteMediaScope.CLOUD_ONLY && !deviceKey.isNullOrBlank()) listOf(deviceKey) else emptyList()
        )
        if (reserved.isEmpty()) {
            return Result.failure(IllegalStateException("Deletion already in progress for this item"))
        }
        val result = mediaRepository.moveToTrash(mediaId, scope)
        if (result.isSuccess) {
            deletionCoordinator.markTrashed(
                stableKeys = listOf(mediaId),
                deviceKeys = if (scope != DeleteMediaScope.CLOUD_ONLY && !deviceKey.isNullOrBlank()) listOf(deviceKey) else emptyList()
            )
            if (scope != DeleteMediaScope.CLOUD_ONLY && !deviceKey.isNullOrBlank()) {
                deviceMediaRepository.optimisticallyDeleteItems(listOf(deviceKey))
            }
        } else {
            deletionCoordinator.rollback(
                stableKeys = listOf(mediaId),
                deviceKeys = if (!deviceKey.isNullOrBlank()) listOf(deviceKey) else emptyList(),
                markAsError = true
            )
        }
        return result
    }

    suspend fun restoreMediaFromTrash(snapshot: TrashRestoreSnapshot): Result<Unit> {
        val deviceKey = snapshot.mediaId.removePrefix("local_").takeIf { snapshot.mediaId.startsWith("local_") }
        deletionCoordinator.markRestoring(
            stableKeys = listOf(snapshot.mediaId),
            deviceKeys = if (!deviceKey.isNullOrBlank()) listOf(deviceKey) else emptyList()
        )
        val result = mediaRepository.restoreFromTrash(snapshot)
        if (result.isSuccess) {
            deletionCoordinator.markNormal(
                stableKeys = listOf(snapshot.mediaId),
                deviceKeys = if (!deviceKey.isNullOrBlank()) listOf(deviceKey) else emptyList()
            )
            if (snapshot.scope != DeleteMediaScope.CLOUD_ONLY && !deviceKey.isNullOrBlank()) {
                deviceMediaRepository.rollbackDeletedItems(listOf(deviceKey))
            }
        } else {
            deletionCoordinator.rollback(
                stableKeys = listOf(snapshot.mediaId),
                markAsError = true
            )
        }
        return result
    }

    fun updateVideoPlaybackPosition(mediaId: String, positionMs: Long) {
        viewModelScope.launch {
            mediaRepository.updatePlaybackPosition(mediaId, positionMs)
        }
    }

    fun updateVideoSubtitleUri(mediaId: String, subtitleUri: String?) {
        viewModelScope.launch {
            mediaRepository.updateSubtitleUri(mediaId, subtitleUri)
        }
    }

    fun renameMediaItem(mediaId: String, newName: String) {
        viewModelScope.launch {
            mediaRepository.renameMedia(mediaId, newName)
                .onSuccess { _snackbarEvents.tryEmit("Renamed to $newName") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Rename failed") }
        }
    }

    fun assignMediaToAlbum(mediaId: String, albumId: String?) {
        viewModelScope.launch {
            mediaRepository.assignToAlbum(mediaId, albumId)
                .onSuccess {
                    val albumName = albums.value.find { it.albumId == albumId }?.name ?: "Album"
                    _snackbarEvents.tryEmit(if (albumId != null) "Added to $albumName" else "Removed from album")
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Album update failed") }
        }
    }

    fun createAlbumAndAssignMedia(name: String, mediaId: String) {
        viewModelScope.launch {
            val media = mediaRepository.getMediaItem(mediaId)
            storageRepository.createAlbum(
                name = name,
                initialFileIds = listOfNotNull(media?.cloudInternalId)
            ).onSuccess { album ->
                mediaRepository.assignToAlbum(mediaId, album.albumId)
                _snackbarEvents.tryEmit("Created album ${album.name}")
            }.onFailure {
                _snackbarEvents.tryEmit(it.message ?: "Album creation failed")
            }
        }
    }

    fun setMediaVaultLocked(mediaId: String, locked: Boolean) {
        viewModelScope.launch {
            mediaRepository.setVaultLocked(mediaId, locked)
                .onSuccess {
                    _snackbarEvents.tryEmit(if (locked) "Moved to Private Vault" else "Removed from Private Vault")
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Vault update failed") }
        }
    }

    fun verifyVaultPinCode(pin: String): Boolean {
        return if (vaultCryptoManager.hasV2Envelope()) {
            kotlinx.coroutines.runBlocking(Dispatchers.Default) {
                vaultCryptoManager.unlockWithPin(pin) == VaultUnlockOutcome.Success
            }
        } else {
            cryptoManager.verifyVaultPin(pin)
        }
    }

    fun playVideoAudioInBackground(
        mediaId: String,
        title: String,
        uri: Uri,
        mimeType: String,
        startPositionMs: Long,
        speed: Float,
        durationMs: Long
    ) {
        audioPlaybackController.playVideoAudioStream(
            mediaId = mediaId,
            title = title,
            uri = uri,
            mimeType = mimeType,
            startPositionMs = startPositionMs,
            speed = speed,
            durationMs = durationMs
        )
    }

    // ---- Sharing ----

    suspend fun getShareLink(internalId: String): Result<String> =
        cloudOperationsRepository.getTelegramShareLink(internalId)

    fun openOrShareFile(internalId: String) {
        viewModelScope.launch {
            val file = storageRepository.prepareFileForViewing(internalId).getOrNull()
            val entity = allFiles.value.find { it.internalId == internalId }
                ?: vaultFiles.value.find { it.internalId == internalId }
            if (file == null || !file.exists()) {
                _snackbarEvents.tryEmit("Downloading file first failed or file unavailable.")
                return@launch
            }
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
            if (uri == null) {
                _snackbarEvents.tryEmit("Unable to grant share access for ${entity?.originalFilename ?: "this file"}")
                return@launch
            }
            val resolvedMime = CloudHiddenFilter.inferMimeType(entity?.mimeType, entity?.originalFilename ?: file.name)
            val chooser = ShareSheetHelper.buildSendChooserIntent(
                uris = listOf(uri),
                mimeType = resolvedMime,
                title = entity?.originalFilename ?: "Share File",
                contentResolver = context.contentResolver
            )
            runCatching { context.startActivity(chooser) }
                .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet for ${entity?.originalFilename ?: "this file"}") }
        }
    }

    fun openFileExternally(internalId: String) {
        viewModelScope.launch {
            val file = storageRepository.prepareFileForViewing(internalId).getOrNull()
            val entity = allFiles.value.find { it.internalId == internalId }
                ?: vaultFiles.value.find { it.internalId == internalId }
            if (file == null || !file.exists()) {
                _snackbarEvents.tryEmit("Unable to download file from Telegram cloud.")
                return@launch
            }
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
            if (uri == null) {
                _snackbarEvents.tryEmit("Unable to open ${entity?.originalFilename ?: "this file"}")
                return@launch
            }
            val resolvedMime = CloudHiddenFilter.inferMimeType(entity?.mimeType, entity?.originalFilename ?: file.name)
            val chooser = ShareSheetHelper.buildViewChooserIntent(
                uri = uri,
                mimeType = resolvedMime,
                title = entity?.originalFilename ?: "Open with",
                contentResolver = context.contentResolver
            )
            runCatching { context.startActivity(chooser) }
                .onFailure {
                    _snackbarEvents.tryEmit("No installed app can open ${entity?.originalFilename ?: "this file"}")
                }
        }
    }

    fun prewarmAudioController() {
        audioPlaybackController.prewarmController()
    }

    fun playAudioTrack(track: CloudFileEntity, queue: List<CloudFileEntity> = listOf(track)) {
        audioPlaybackController.playTrack(track, queue)
    }

    fun playMusicTrack(trackId: String) {
        audioPlaybackController.playMusicTrack(trackId)
    }

    fun toggleAudioPlayPause() {
        audioPlaybackController.togglePlayPause()
    }

    fun seekAudioTo(positionMs: Long) {
        audioPlaybackController.seekTo(positionMs)
    }

    fun seekAudioBy(deltaMs: Long) {
        audioPlaybackController.seekBy(deltaMs)
    }

    fun seekToNextAudio() {
        audioPlaybackController.seekToNext()
    }

    fun seekToPreviousAudio() {
        audioPlaybackController.seekToPrevious()
    }

    fun toggleAudioShuffle() {
        audioPlaybackController.toggleShuffle()
    }

    fun cycleAudioRepeatMode() {
        audioPlaybackController.cycleRepeatMode()
    }

    fun setAudioPlaybackSpeed(speed: Float) {
        audioPlaybackController.setPlaybackSpeed(speed)
    }

    fun setAudioSleepTimer(option: com.example.audio.SleepTimerOption) {
        audioPlaybackController.setSleepTimer(option)
    }

    fun addLocalMusicUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            audioPlaybackController.addLocalSongs(uris)
        }
    }

    fun toggleMusicFavorite(trackId: String) {
        audioPlaybackController.toggleFavorite(trackId)
    }

    fun toggleMusicKeepOffline(trackId: String) {
        audioPlaybackController.toggleKeepOffline(trackId)
    }

    fun removeMusicTrackFromPlayer(trackId: String) {
        audioPlaybackController.removeTrackFromPlayerOnly(trackId)
    }

    fun downloadMusicTracks(trackIds: List<String>) {
        val uniqueIds = trackIds.filter { it.isNotBlank() }.distinct()
        if (uniqueIds.isEmpty()) return
        val cloudIds = uniqueIds.filter { id -> allFiles.value.any { it.internalId == id } }
        if (cloudIds.isEmpty()) {
            _snackbarEvents.tryEmit("Selected song(s) are already stored on this device.")
            return
        }
        downloadFiles(cloudIds, pinOffline = true)
    }

    fun deleteMusicTracksBulk(trackIds: List<String>) {
        val uniqueIds = trackIds.filter { it.isNotBlank() }.distinct()
        if (uniqueIds.isEmpty()) return
        val cloudIds = uniqueIds.filter { id -> allFiles.value.any { it.internalId == id } }
        val localOnlyIds = uniqueIds.filterNot { it in cloudIds }
        viewModelScope.launch {
            localOnlyIds.forEach { audioPlaybackController.removeTrackFromPlayerOnly(it) }
            if (cloudIds.isNotEmpty()) {
                cloudIds.forEach { audioPlaybackController.removeTrackFromPlayerOnly(it) }
                cloudOperationsRepository.moveToRecycleBin(cloudIds)
                    .onSuccess { count ->
                        _snackbarEvents.tryEmit("Deleted $count selected song(s) to Recycle Bin")
                    }
                    .onFailure {
                        _snackbarEvents.tryEmit(it.message ?: "Failed to delete selected songs")
                    }
            } else {
                _snackbarEvents.tryEmit("Removed ${localOnlyIds.size} song(s) from library")
            }
        }
    }

    fun clearAudioStatusBanner() {
        audioPlaybackController.clearStatusBanner()
    }

    fun setMusicQueueAndPlay(orderedTrackIds: List<String>, startTrackId: String) {
        audioPlaybackController.setQueueAndPlay(orderedTrackIds, startTrackId)
    }

    fun setMusicLibrarySortMode(mode: com.example.audio.LibrarySortMode) {
        audioPlaybackController.setLibrarySortMode(mode)
    }

    fun toggleMusicFavoritesOnlyFilter() {
        audioPlaybackController.toggleFavoritesOnlyFilter()
    }

    fun setMusicFavoritesOnlyFilter(enabled: Boolean) {
        audioPlaybackController.setFavoritesOnlyFilter(enabled)
    }

    fun playMusicTrackNext(trackId: String) {
        audioPlaybackController.playTrackNext(trackId)
    }

    fun addMusicTrackToQueue(trackId: String) {
        audioPlaybackController.addTrackToQueue(trackId)
    }

    fun moveUpcomingMusicTrack(trackId: String, targetTrackId: String) {
        audioPlaybackController.moveUpcomingTrack(trackId, targetTrackId)
    }

    fun removeUpcomingMusicTrack(trackId: String) {
        audioPlaybackController.removeUpcomingTrack(trackId)
    }

    fun clearUpcomingMusicQueue() {
        audioPlaybackController.clearUpcomingQueue()
    }

    fun undoClearUpcomingMusicQueue() {
        audioPlaybackController.undoClearUpcomingQueue()
    }

    fun createMusicPlaylist(name: String) {
        audioPlaybackController.createPlaylist(name)
    }

    fun renameMusicPlaylist(playlistId: String, newName: String) {
        audioPlaybackController.renamePlaylist(playlistId, newName)
    }

    fun deleteMusicPlaylist(playlistId: String) {
        audioPlaybackController.deletePlaylist(playlistId)
    }

    fun addTrackToMusicPlaylist(playlistId: String, trackId: String) {
        audioPlaybackController.addTrackToPlaylist(playlistId, trackId)
    }

    fun removeTrackFromMusicPlaylist(playlistId: String, trackId: String) {
        audioPlaybackController.removeTrackFromPlaylist(playlistId, trackId)
    }

    fun scanMusicMedia() {
        audioPlaybackController.scanMediaLibrary()
    }

    fun pickAiRecommendedSong() {
        audioPlaybackController.pickAiRecommendedSong()
    }

    fun setMusicAiOnlineModeEnabled(enabled: Boolean) {
        audioPlaybackController.setAiOnlineModeEnabled(enabled)
    }

    fun dismissMusicAiPickReason() {
        audioPlaybackController.dismissAiPickReason()
    }

    fun setMusicEqualizerEnabled(enabled: Boolean) {
        audioPlaybackController.setEqualizerEnabled(enabled)
    }

    fun selectMusicEqualizerPreset(presetName: String) {
        audioPlaybackController.selectEqualizerPreset(presetName)
    }

    fun setMusicEqualizerBandLevel(bandIndex: Int, levelMb: Int) {
        audioPlaybackController.setEqualizerBandLevel(bandIndex, levelMb)
    }

    suspend fun extractMusicGlowColors(artworkPath: String?): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color>? {
        return audioMetadataReader.extractAmbientGlowColors(artworkPath)
    }

    fun shareMusicTrack(trackId: String) {
        val track = audioPlaybackController.state.value.musicQueue.find { it.id == trackId } ?: return
        val offlinePath = track.offlineFilePath?.takeIf { it.isNotBlank() }
        if (offlinePath != null) {
            val file = File(offlinePath)
            if (file.exists() && file.length() > 0L) {
                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull()
                if (uri != null) {
                    val chooser = ShareSheetHelper.buildSendChooserIntent(
                        uris = listOf(uri),
                        mimeType = track.mimeType.ifBlank { "audio/*" },
                        title = track.title,
                        contentResolver = context.contentResolver
                    )
                    runCatching { context.startActivity(chooser) }
                        .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet for ${track.title}") }
                    return
                }
            }
        }
        if (track.cloudFile != null) {
            openOrShareFile(track.cloudFile.internalId)
            return
        }
        val uriStr = track.contentUriString
        if (!uriStr.isNullOrBlank()) {
            val uri = runCatching { Uri.parse(uriStr) }.getOrNull()
            if (uri != null) {
                val canRead = runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                }.getOrDefault(false)
                if (canRead) {
                    val chooser = ShareSheetHelper.buildSendChooserIntent(
                        uris = listOf(uri),
                        mimeType = track.mimeType.ifBlank { "audio/*" },
                        title = track.title,
                        contentResolver = context.contentResolver
                    )
                    runCatching { context.startActivity(chooser) }
                        .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet for ${track.title}") }
                    return
                }
            }
        }
        _snackbarEvents.tryEmit("Unable to access \"${track.title}\" for sharing.")
    }

    fun stopAudioPlayback() {
        audioPlaybackController.stopPlayback(clearSelection = true)
    }

    fun prefetchAudioMetadata(tracks: List<CloudFileEntity>) {
        audioPlaybackController.prefetchMetadataForTracks(tracks)
    }

    fun shareMultipleFiles(ids: List<String>) {
        if (ids.isEmpty()) return
        if (ids.size == 1) {
            openOrShareFile(ids.first())
            return
        }
        viewModelScope.launch {
            _snackbarEvents.tryEmit("Preparing ${ids.size} file(s) for sharing...")
            val uris = ArrayList<Uri>()
            val mimeTypes = mutableListOf<String>()
            val lookup = (allFiles.value + vaultFiles.value).associateBy { it.internalId }
            for (id in ids) {
                val file = storageRepository.prepareFileForViewing(id).getOrNull() ?: continue
                if (file.exists()) {
                    val uri = runCatching {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    }.getOrNull() ?: continue
                    uris.add(uri)
                    val entity = lookup[id]
                    mimeTypes.add(CloudHiddenFilter.inferMimeType(entity?.mimeType, entity?.originalFilename ?: file.name))
                }
            }
            if (uris.isEmpty()) {
                _snackbarEvents.tryEmit("No downloadable files ready to share")
                return@launch
            }
            val chooser = ShareSheetHelper.buildSendChooserIntent(
                uris = uris,
                mimeType = ShareSheetHelper.resolveCommonMimeType(mimeTypes),
                title = "Share ${uris.size} files",
                contentResolver = context.contentResolver
            )
            runCatching { context.startActivity(chooser) }
                .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet") }
        }
    }

    // ---- File Operations, Recycle Bin, Copy ----

    fun renameFile(internalId: String, newName: String) {
        viewModelScope.launch {
            storageRepository.renameFile(internalId, newName)
                .onSuccess { _snackbarEvents.tryEmit("Renamed file") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Rename failed") }
        }
    }

    private val bulkFolderTransferCoordinator by lazy {
        BulkFolderTransferCoordinator(
            scope = storageRepository.appScope,
            executeAdd = { ids, folderId, onProgress ->
                storageRepository.addCloudItemsToFolder(ids, folderId, onProgress)
            },
            onFinished = { state ->
                if (state.isComplete && state.failedIds.isEmpty()) {
                    _snackbarEvents.tryEmit(state.phaseLabel)
                }
            },
            executeAddDetailed = { ids, folderId, onProgressDetail ->
                storageRepository.addCloudItemsToFolder(
                    ids = ids,
                    folderId = folderId,
                    onProgressDetail = onProgressDetail
                )
            }
        )
    }

    val bulkFolderTransferState: StateFlow<BulkFolderTransferState?>
        get() = bulkFolderTransferCoordinator.state

    fun startBulkAddToFolder(ids: List<String>, folder: VirtualFolderEntity) {
        bulkFolderTransferCoordinator.start(ids = ids, folder = folder)
    }

    fun cancelBulkFolderTransfer() {
        bulkFolderTransferCoordinator.cancel()
    }

    fun retryFailedBulkFolderTransfer() {
        bulkFolderTransferCoordinator.retryFailed()
    }

    fun dismissBulkFolderTransferBanner() {
        bulkFolderTransferCoordinator.dismiss()
    }

    fun moveFilesToFolder(ids: List<String>, folderId: String?) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return
        if (folderId != null) {
            val targetFolder = folders.value.find { it.folderId == folderId }
            if (targetFolder != null) {
                bulkFolderTransferCoordinator.start(ids = distinctIds, folder = targetFolder)
                return
            }
        }
        viewModelScope.launch {
            storageRepository.moveFilesToFolder(distinctIds, folderId)
                .onSuccess { res ->
                    if (res.failedIds.isNotEmpty()) {
                        _snackbarEvents.tryEmit("Moved ${res.addedCount}, ${res.failedIds.size} failed")
                    } else {
                        _snackbarEvents.tryEmit("Moved ${res.addedCount} item(s)")
                    }
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Move failed") }
        }
    }

    fun copyFilesToFolder(ids: List<String>, folderId: String?) {
        viewModelScope.launch {
            _snackbarEvents.tryEmit("Copying ${ids.size} file(s)...")
            cloudOperationsRepository.copyFilesToFolder(ids, folderId)
                .onSuccess { copied -> _snackbarEvents.tryEmit("Copied $copied file(s)") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Copy failed") }
        }
    }

    fun assignFilesToAlbum(ids: List<String>, albumId: String?) {
        viewModelScope.launch {
            storageRepository.assignFilesToAlbum(ids, albumId)
                .onSuccess { _snackbarEvents.tryEmit("Updated album") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Album update failed") }
        }
    }

    /**
     * Soft-deletes files into the Recycle Bin so nothing is accidentally destroyed.
     */
    fun deleteFiles(ids: List<String>) {
        moveToRecycleBin(ids)
    }

    fun moveToRecycleBin(ids: List<String>) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return
        val reserved = deletionCoordinator.tryBeginTrash(
            stableKeys = distinctIds.map { "cloud_$it" },
            cloudIds = distinctIds
        )
        if (reserved.isEmpty()) return
        val reservedIds = reserved.map { it.removePrefix("cloud_") }
        viewModelScope.launch {
            cloudOperationsRepository.moveToRecycleBin(reservedIds)
                .onSuccess { count ->
                    deletionCoordinator.markTrashed(
                        stableKeys = reserved,
                        cloudIds = reservedIds
                    )
                    val shownCount = if (count > 0) count else reservedIds.size
                    _snackbarEvents.tryEmit("Moved $shownCount item(s) to Recycle Bin")
                }
                .onFailure { err ->
                    deletionCoordinator.rollback(
                        stableKeys = reserved,
                        cloudIds = reservedIds,
                        markAsError = true
                    )
                    _snackbarEvents.tryEmit(err.message ?: "Failed to move to Recycle Bin")
                }
        }
    }

    fun restoreFromRecycleBin(ids: List<String>) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return
        val stableKeys = distinctIds.map { "cloud_$it" }
        deletionCoordinator.markRestoring(stableKeys = stableKeys, cloudIds = distinctIds)
        viewModelScope.launch {
            cloudOperationsRepository.restoreFromRecycleBin(distinctIds)
                .onSuccess { count ->
                    deletionCoordinator.markNormal(stableKeys = stableKeys, cloudIds = distinctIds)
                    _snackbarEvents.tryEmit("Restored $count item(s)")
                }
                .onFailure { err ->
                    deletionCoordinator.rollback(stableKeys = stableKeys, markAsError = true)
                    _snackbarEvents.tryEmit(err.message ?: "Restore failed")
                }
        }
    }

    fun permanentlyDeleteFiles(ids: List<String>) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return
        val reserved = deletionCoordinator.tryBeginTrash(
            stableKeys = distinctIds.map { "perm_$it" },
            cloudIds = distinctIds
        )
        if (reserved.isEmpty()) return
        val reservedIds = reserved.map { it.removePrefix("perm_") }
        viewModelScope.launch {
            cloudOperationsRepository.permanentlyDeleteFromRecycleBin(reservedIds)
                .onSuccess {
                    deletionCoordinator.markTrashed(stableKeys = reserved, cloudIds = reservedIds)
                    refreshCacheSize()
                    _snackbarEvents.tryEmit("Permanently deleted ${reservedIds.size} item(s) from Telegram & device")
                }
                .onFailure { err ->
                    deletionCoordinator.rollback(stableKeys = reserved, cloudIds = reservedIds, markAsError = true)
                    _snackbarEvents.tryEmit(err.message ?: "Permanent delete failed")
                }
        }
    }

    fun emptyRecycleBin() {
        val ids = deletedFiles.value.map { it.internalId }
        if (ids.isEmpty()) return
        permanentlyDeleteFiles(ids)
    }

    fun createFolder(name: String, parentFolderId: String?) {
        viewModelScope.launch {
            storageRepository.createFolder(name, parentFolderId)
                .onSuccess { _snackbarEvents.tryEmit("Created folder ${it.name}") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Folder creation failed") }
        }
    }

    suspend fun addGalleryItemsToFolder(
        cloudIds: List<String>,
        folderId: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<AddToFolderResult> = storageRepository.addCloudItemsToFolder(
        ids = cloudIds,
        folderId = folderId,
        onProgress = onProgress
    )

    suspend fun createFolderAndAddGalleryItems(
        name: String,
        cloudIds: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<AddToFolderResult> {
        val folderRes = storageRepository.createFolderStrict(
            name = name,
            parentFolderId = null
        )
        val folder = folderRes.getOrElse { return Result.failure(it) }
        return if (cloudIds.isEmpty()) {
            Result.success(AddToFolderResult(folder = folder, addedCount = 0))
        } else {
            storageRepository.addCloudItemsToFolder(
                ids = cloudIds,
                folderId = folder.folderId,
                onProgress = onProgress
            )
        }
    }

    fun renameFolder(folderId: String, newName: String) {
        viewModelScope.launch {
            storageRepository.renameFolder(folderId, newName)
                .onSuccess { _snackbarEvents.tryEmit("Renamed folder to ${it.name}") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Folder rename failed") }
        }
    }

    fun setFolderColor(folderId: String, colorId: String?) {
        viewModelScope.launch {
            storageRepository.updateFolderColor(folderId, colorId)
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Couldn't update folder color") }
        }
    }

    fun deleteFolder(folderId: String) {
        viewModelScope.launch {
            storageRepository.deleteFolder(folderId)
                .onSuccess { _snackbarEvents.tryEmit("Deleted folder") }
        }
    }

    fun moveFoldersToFolder(folderIds: List<String>, targetParentFolderId: String?) {
        if (folderIds.isEmpty()) return
        viewModelScope.launch {
            storageRepository.moveFoldersToFolder(folderIds, targetParentFolderId)
                .onSuccess { _snackbarEvents.tryEmit("Moved ${folderIds.size} folder(s)") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Folder move failed") }
        }
    }

    fun deleteFolders(folderIds: List<String>) {
        if (folderIds.isEmpty()) return
        viewModelScope.launch {
            storageRepository.deleteFoldersBulk(folderIds)
                .onSuccess { _snackbarEvents.tryEmit("Deleted ${folderIds.size} folder(s)") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Folder deletion failed") }
        }
    }

    fun createAlbum(name: String, initialFileIds: List<String> = emptyList()) {
        viewModelScope.launch {
            storageRepository.createAlbum(name, initialFileIds)
                .onSuccess { _snackbarEvents.tryEmit("Created album ${it.name}") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Album creation failed") }
        }
    }

    fun deleteAlbum(albumId: String) {
        viewModelScope.launch {
            storageRepository.deleteAlbum(albumId)
                .onSuccess { _snackbarEvents.tryEmit("Deleted album") }
        }
    }

    // ---- Private Vault Actions ----

    private fun resolveVaultMode(
        isUnlocked: Boolean = _isVaultUnlocked.value,
        discovery: CloudVaultDiscoveryState = channelSyncEngine.cloudVaultDiscovery.value,
        showRecoverySetup: Boolean = _vaultUiState.value.showRecoverySetupAfterAction,
        pendingRecovery: String? = _vaultUiState.value.pendingRecoveryKey
    ): VaultScreenMode {
        if (showRecoverySetup && !pendingRecovery.isNullOrBlank()) {
            return VaultScreenMode.RECOVERY_SETUP
        }
        if (isUnlocked) {
            return VaultScreenMode.UNLOCKED
        }
        if (vaultCryptoManager.hasV2Envelope()) {
            return VaultScreenMode.UNLOCK
        }
        if (vaultCryptoManager.hasLegacyVaultOnly()) {
            return VaultScreenMode.LEGACY_MIGRATE
        }
        val channelId = settings.value.selectedChannelId
        if (channelId == null) {
            return VaultScreenMode.CREATE_PIN
        }
        return when (discovery) {
            CloudVaultDiscoveryState.Unknown,
            CloudVaultDiscoveryState.Checking -> VaultScreenMode.CHECKING_CLOUD
            is CloudVaultDiscoveryState.Error -> VaultScreenMode.CLOUD_CHECK_ERROR
            is CloudVaultDiscoveryState.Found -> VaultScreenMode.CLOUD_RESTORE
            CloudVaultDiscoveryState.ConfirmedEmpty -> VaultScreenMode.CREATE_PIN
        }
    }

    private fun recomputeVaultUiState(
        errorMessage: String? = _vaultUiState.value.errorMessage,
        isBusy: Boolean = _vaultUiState.value.isBusy
    ) {
        val current = _vaultUiState.value
        val files = vaultFiles.value
        val backedUp = files.count { it.isVaultBackedUp }
        val cooldown = vaultCryptoManager.remainingCooldownMs()
        if (cooldown > 0L) {
            ensureCooldownTickerRunning()
        }
        val discovery = channelSyncEngine.cloudVaultDiscovery.value
        _hasVaultPin.value = vaultCryptoManager.hasAnyVaultConfigured()
        val resolvedMode = resolveVaultMode(
            isUnlocked = _isVaultUnlocked.value,
            discovery = discovery,
            showRecoverySetup = current.showRecoverySetupAfterAction,
            pendingRecovery = current.pendingRecoveryKey
        )
        _vaultUiState.value = current.copy(
            mode = resolvedMode,
            isPasswordMode = vaultCryptoManager.isPasswordMode(),
            hasVaultPin = _hasVaultPin.value,
            isUnlocked = _isVaultUnlocked.value,
            isBusy = isBusy,
            errorMessage = errorMessage,
            cooldownRemainingMs = cooldown,
            failedAttempts = vaultCryptoManager.failedAttemptsCount(),
            hasBiometricBinding = vaultCryptoManager.hasBiometricBinding(),
            cloudDiscovery = discovery,
            backedUpCount = backedUp,
            totalVaultCount = files.size
        )
    }

    private fun ensureCooldownTickerRunning() {
        if (vaultCooldownJob?.isActive == true) return
        vaultCooldownJob = viewModelScope.launch {
            while (isActive) {
                val remaining = vaultCryptoManager.remainingCooldownMs()
                _vaultUiState.value = _vaultUiState.value.copy(
                    cooldownRemainingMs = remaining,
                    failedAttempts = vaultCryptoManager.failedAttemptsCount()
                )
                if (remaining <= 0L) break
                delay(500L)
            }
        }
    }

    fun onEnterPrivateVaultScreen() {
        recomputeVaultUiState(errorMessage = null)
        val channelId = settings.value.selectedChannelId
        if (!vaultCryptoManager.hasV2Envelope() &&
            !vaultCryptoManager.hasLegacyVaultOnly() &&
            channelId != null &&
            authState.value is TelegramAuthState.Ready
        ) {
            val cur = channelSyncEngine.cloudVaultDiscovery.value
            if (cur is CloudVaultDiscoveryState.Unknown || cur is CloudVaultDiscoveryState.Error) {
                retryCloudVaultCheck()
            }
        }
    }

    fun retryCloudVaultCheck() {
        val channelId = settings.value.selectedChannelId ?: return
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true, errorMessage = null)
            channelSyncEngine.discoverCloudVault(channelId, forceRefresh = true)
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = false)
            recomputeVaultUiState()
        }
    }

    fun createNewVaultPinOrPassword(credential: String, isPasswordMode: Boolean) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true, errorMessage = null)
            vaultCryptoManager.createNewVault(credential, isPasswordMode)
                .onSuccess { outcome ->
                    _hasVaultPin.value = true
                    _isVaultUnlocked.value = true
                    _vaultUiState.value = _vaultUiState.value.copy(
                        isBusy = false,
                        errorMessage = null,
                        pendingRecoveryKey = outcome.formattedRecoveryKey,
                        showRecoverySetupAfterAction = true
                    )
                    recomputeVaultUiState(errorMessage = null, isBusy = false)
                }
                .onFailure { err ->
                    recomputeVaultUiState(errorMessage = err.message ?: "Unable to create vault PIN", isBusy = false)
                }
        }
    }

    fun confirmVaultRecoveryKeySaved() {
        vaultCryptoManager.confirmRecoveryKeySaved()
        _vaultUiState.value = _vaultUiState.value.copy(
            pendingRecoveryKey = null,
            showRecoverySetupAfterAction = false,
            errorMessage = null
        )
        recomputeVaultUiState(errorMessage = null)
        viewModelScope.launch(Dispatchers.IO) {
            val snap = settingsRepository.getSnapshot()
            if (snap.vaultEncryptUploads && snap.selectedChannelId != null && authState.value is TelegramAuthState.Ready) {
                privateVaultRepository.publishVaultManifestToCloud(snap.selectedChannelId)
            }
        }
        _snackbarEvents.tryEmit("Private Vault ready")
    }

    fun unlockVaultV2WithPin(credential: String) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true, errorMessage = null)
            when (val outcome = vaultCryptoManager.unlockWithPin(credential)) {
                VaultUnlockOutcome.Success -> {
                    _isVaultUnlocked.value = true
                    recomputeVaultUiState(errorMessage = null, isBusy = false)
                }
                is VaultUnlockOutcome.InvalidCredential -> {
                    val waitSec = ((outcome.cooldownMs + 999L) / 1000L).coerceAtLeast(0L)
                    val msg = if (waitSec > 0L) {
                        "Incorrect PIN or password. Try again in ${waitSec}s."
                    } else {
                        "Incorrect PIN or password"
                    }
                    recomputeVaultUiState(errorMessage = msg, isBusy = false)
                }
                is VaultUnlockOutcome.CooldownActive -> {
                    val waitSec = ((outcome.remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                    recomputeVaultUiState(
                        errorMessage = "Too many wrong attempts. Try again in ${waitSec}s.",
                        isBusy = false
                    )
                }
                VaultUnlockOutcome.NotInitialized -> {
                    recomputeVaultUiState(errorMessage = "Vault not configured yet", isBusy = false)
                }
            }
        }
    }

    fun createBiometricEnrollCipher(): javax.crypto.Cipher? = vaultCryptoManager.createBiometricEnrollCipher()

    fun completeBiometricEnroll(cipher: javax.crypto.Cipher) {
        val ok = vaultCryptoManager.completeBiometricEnroll(cipher)
        viewModelScope.launch {
            settingsRepository.setVaultBiometricEnabled(ok)
            if (ok) {
                _snackbarEvents.tryEmit("Fingerprint unlock enabled")
            } else {
                _snackbarEvents.tryEmit("Unable to bind fingerprint key — try again")
            }
            recomputeVaultUiState()
        }
    }

    fun createBiometricUnlockCipher(): javax.crypto.Cipher? {
        val cipher = vaultCryptoManager.createBiometricUnlockCipher()
        recomputeVaultUiState()
        return cipher
    }

    fun completeBiometricUnlock(cipher: javax.crypto.Cipher) {
        val ok = vaultCryptoManager.completeBiometricUnlock(cipher)
        if (ok) {
            _isVaultUnlocked.value = true
            recomputeVaultUiState(errorMessage = null)
        } else {
            recomputeVaultUiState(errorMessage = "Enter PIN or re-enable fingerprint in Vault settings")
        }
    }

    fun unlockVaultWithRecoveryKey(recoveryKey: String) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true, errorMessage = null)
            vaultCryptoManager.unlockWithRecoveryKey(recoveryKey)
                .onSuccess {
                    _isVaultUnlocked.value = true
                    recomputeVaultUiState(errorMessage = null, isBusy = false)
                }
                .onFailure { err ->
                    recomputeVaultUiState(errorMessage = err.message ?: "Invalid recovery key", isBusy = false)
                }
        }
    }

    fun restoreCloudVault(credential: String, isRecoveryKey: Boolean) {
        val found = channelSyncEngine.cloudVaultDiscovery.value as? CloudVaultDiscoveryState.Found ?: return
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(
                isBusy = true,
                errorMessage = null,
                restoreProgressDone = 0,
                restoreProgressTotal = found.manifest.entryCount.coerceAtLeast(1)
            )
            privateVaultRepository.restoreVaultFromCloudDiscovery(
                found = found,
                credential = credential,
                isRecoveryKey = isRecoveryKey
            ) { done, total ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    restoreProgressDone = done,
                    restoreProgressTotal = total
                )
            }.onSuccess { count ->
                _hasVaultPin.value = true
                _isVaultUnlocked.value = true
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    restoreProgressDone = 0,
                    restoreProgressTotal = 0
                )
                recomputeVaultUiState(errorMessage = null, isBusy = false)
                _snackbarEvents.tryEmit("Restored $count protected item(s)")
            }.onFailure { err ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    restoreProgressDone = 0,
                    restoreProgressTotal = 0
                )
                recomputeVaultUiState(errorMessage = err.message ?: "Unable to unlock cloud vault", isBusy = false)
            }
        }
    }

    fun verifyAndMigrateLegacyVault(
        legacyPin: String,
        upgradedCredential: String?,
        isPasswordMode: Boolean
    ) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true, errorMessage = null)
            val preCheck = vaultCryptoManager.verifyLegacyPinWithBackoff(legacyPin)
            when (preCheck) {
                is VaultUnlockOutcome.CooldownActive -> {
                    val waitSec = ((preCheck.remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                    recomputeVaultUiState(errorMessage = "Too many attempts. Try again in ${waitSec}s.", isBusy = false)
                    return@launch
                }
                is VaultUnlockOutcome.InvalidCredential -> {
                    recomputeVaultUiState(errorMessage = "Incorrect PIN or password", isBusy = false)
                    return@launch
                }
                else -> Unit
            }

            privateVaultRepository.migrateLegacyVaultAndSync(
                legacyPin = legacyPin,
                upgradedPinOrPassword = upgradedCredential,
                isPasswordMode = isPasswordMode
            ).onSuccess { outcome ->
                _hasVaultPin.value = true
                _isVaultUnlocked.value = true
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    errorMessage = null,
                    pendingRecoveryKey = outcome.formattedRecoveryKey,
                    showRecoverySetupAfterAction = true
                )
                recomputeVaultUiState(errorMessage = null, isBusy = false)
            }.onFailure { err ->
                recomputeVaultUiState(errorMessage = err.message ?: "Migration failed", isBusy = false)
            }
        }
    }

    fun changeVaultPinOrPassword(newCredential: String, isPasswordMode: Boolean, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true)
            vaultCryptoManager.changePin(newCredential, isPasswordMode)
                .onSuccess {
                    if (settingsRepository.getSnapshot().selectedChannelId != null &&
                        authState.value is TelegramAuthState.Ready
                    ) {
                        privateVaultRepository.publishVaultManifestToCloud()
                    }
                    recomputeVaultUiState(errorMessage = null, isBusy = false)
                    _snackbarEvents.tryEmit("PIN updated — encrypted files remain safe")
                    onDone(Result.success(Unit))
                }
                .onFailure { err ->
                    recomputeVaultUiState(isBusy = false)
                    onDone(Result.failure(err))
                }
        }
    }

    fun regenerateVaultRecoveryKey() {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true)
            vaultCryptoManager.rotateRecoveryKey()
                .onSuccess { (formattedKey, _) ->
                    if (settingsRepository.getSnapshot().selectedChannelId != null &&
                        authState.value is TelegramAuthState.Ready
                    ) {
                        privateVaultRepository.publishVaultManifestToCloud()
                    }
                    _vaultUiState.value = _vaultUiState.value.copy(
                        isBusy = false,
                        pendingRecoveryKey = formattedKey,
                        showRecoverySetupAfterAction = true
                    )
                    recomputeVaultUiState(errorMessage = null, isBusy = false)
                }
                .onFailure { err ->
                    recomputeVaultUiState(isBusy = false)
                    _snackbarEvents.tryEmit(err.message ?: "Failed to generate new recovery key")
                }
        }
    }

    fun setVaultBlockScreenshots(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setVaultBlockScreenshots(enabled) }
    }

    fun setupOrUpdateVaultPin(pin: String): Result<Unit> {
        return runCatching {
            cryptoManager.setVaultPin(pin)
            _hasVaultPin.value = true
            _isVaultUnlocked.value = true
            _snackbarEvents.tryEmit("Private Vault unlocked")
        }
    }

    fun unlockVaultWithPin(pin: String): Boolean {
        if (vaultCryptoManager.hasV2Envelope()) {
            unlockVaultV2WithPin(pin)
            return false
        }
        val ok = cryptoManager.verifyVaultPin(pin)
        if (ok) {
            _isVaultUnlocked.value = true
            recomputeVaultUiState(errorMessage = null)
        }
        return ok
    }

    fun unlockVaultWithBiometricSuccess() {
        _isVaultUnlocked.value = true
        recomputeVaultUiState(errorMessage = null)
    }

    fun lockVault(silent: Boolean = false) {
        vaultAutoLockJob?.cancel()
        vaultAutoLockJob = null
        _isVaultUnlocked.value = false
        vaultCryptoManager.lockAndZeroKey()
        privateVaultRepository.wipeDecryptedCache()
        storageRepository.wipeDecryptedVaultCache()
        _vaultUiState.value = _vaultUiState.value.copy(
            pendingRecoveryKey = null,
            showRecoverySetupAfterAction = false,
            errorMessage = null
        )
        recomputeVaultUiState(errorMessage = null, isBusy = false)
        if (!silent) {
            _snackbarEvents.tryEmit("Private Vault locked & decrypted cache wiped")
        }
    }

    fun setVaultBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (!enabled) {
                vaultCryptoManager.clearBiometricBinding()
            }
            settingsRepository.setVaultBiometricEnabled(enabled)
            recomputeVaultUiState()
        }
    }

    fun setVaultEncryptUploads(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setVaultEncryptUploads(enabled) }
    }

    fun setVaultAutoLockSeconds(seconds: Int) {
        viewModelScope.launch { settingsRepository.setVaultAutoLockSeconds(seconds) }
    }

    fun backupPendingVaultNow() {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(
                isBusy = true,
                backupProgressDone = 0,
                backupProgressTotal = 0,
                backupProgressLabel = "Preparing encrypted backup..."
            )
            privateVaultRepository.backUpAllPendingVaultItems { done, total, name ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    backupProgressDone = done,
                    backupProgressTotal = total,
                    backupProgressLabel = name
                )
            }.onSuccess { count ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    backupProgressDone = 0,
                    backupProgressTotal = 0,
                    backupProgressLabel = ""
                )
                val promptIds = vaultFiles.value
                    .filter { it.isVaultBackedUp && !it.vaultSourceUri.isNullOrBlank() }
                    .map { it.internalId }
                if (promptIds.isNotEmpty()) {
                    _vaultUiState.value = _vaultUiState.value.copy(promptRemoveOriginalIds = promptIds)
                }
                recomputeVaultUiState(isBusy = false)
                _snackbarEvents.tryEmit(
                    if (count > 0) "Backed up $count encrypted vault item(s) to Telegram"
                    else "Encrypted vault manifest synced"
                )
            }.onFailure { err ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    backupProgressDone = 0,
                    backupProgressTotal = 0,
                    backupProgressLabel = ""
                )
                recomputeVaultUiState(isBusy = false)
                _snackbarEvents.tryEmit(err.message ?: "Encrypted backup failed")
            }
        }
    }

    fun encryptAndAddVaultUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(
                isBusy = true,
                backupProgressDone = 0,
                backupProgressTotal = uris.size,
                backupProgressLabel = "Encrypting..."
            )
            privateVaultRepository.encryptAndAddUris(uris) { done, total, name ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    backupProgressDone = done,
                    backupProgressTotal = total,
                    backupProgressLabel = name
                )
            }.onSuccess { added ->
                val verifiedWithSource = added
                    .filter { it.isVaultBackedUp && !it.vaultSourceUri.isNullOrBlank() }
                    .map { it.internalId }
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    backupProgressDone = 0,
                    backupProgressTotal = 0,
                    backupProgressLabel = "",
                    promptRemoveOriginalIds = verifiedWithSource
                )
                recomputeVaultUiState(isBusy = false)
                val backedUpNow = added.count { it.isVaultBackedUp }
                _snackbarEvents.tryEmit(
                    if (backedUpNow == added.size && backedUpNow > 0) {
                        "Encrypted & backed up $backedUpNow item(s)"
                    } else {
                        "Encrypted ${added.size} item(s) on phone"
                    }
                )
            }.onFailure { err ->
                _vaultUiState.value = _vaultUiState.value.copy(
                    isBusy = false,
                    backupProgressDone = 0,
                    backupProgressTotal = 0,
                    backupProgressLabel = ""
                )
                recomputeVaultUiState(isBusy = false)
                _snackbarEvents.tryEmit(err.message ?: "Encryption failed")
            }
        }
    }

    fun dismissRemoveOriginalsPrompt() {
        _vaultUiState.value = _vaultUiState.value.copy(promptRemoveOriginalIds = emptyList())
    }

    fun confirmRemoveOriginalsFromPhone(ids: List<String>) {
        _vaultUiState.value = _vaultUiState.value.copy(promptRemoveOriginalIds = emptyList())
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var removed = 0
            for (id in ids) {
                if (privateVaultRepository.removeOriginalSourceFromPhone(id).isSuccess) {
                    removed++
                }
            }
            if (removed > 0) {
                _snackbarEvents.tryEmit("Removed $removed original item(s) from phone")
            } else {
                _snackbarEvents.tryEmit("Unable to remove original — protected by system permissions")
            }
        }
    }

    fun restoreVaultFileToPhone(internalId: String) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true)
            privateVaultRepository.restoreVaultItemToPhone(internalId)
                .onSuccess {
                    recomputeVaultUiState(isBusy = false)
                    _snackbarEvents.tryEmit("Restored copy to phone storage")
                }
                .onFailure { err ->
                    recomputeVaultUiState(isBusy = false)
                    _snackbarEvents.tryEmit(err.message ?: "Unable to restore file to phone")
                }
        }
    }

    fun permanentlyDeleteVaultFile(internalId: String) {
        viewModelScope.launch {
            _vaultUiState.value = _vaultUiState.value.copy(isBusy = true)
            privateVaultRepository.permanentlyDeleteVaultItems(listOf(internalId))
                .onSuccess {
                    recomputeVaultUiState(isBusy = false)
                    _snackbarEvents.tryEmit("Permanently deleted from phone & Telegram")
                }
                .onFailure { err ->
                    recomputeVaultUiState(isBusy = false)
                    _snackbarEvents.tryEmit(err.message ?: "Permanent delete failed")
                }
        }
    }

    fun exportVaultRecoveryKey(): String = cryptoManager.exportVaultRecoveryKeyHex()

    fun importVaultRecoveryKey(hex: String) {
        if (vaultCryptoManager.hasV2Envelope()) {
            unlockVaultWithRecoveryKey(hex)
            return
        }
        cryptoManager.importVaultRecoveryKeyHex(hex)
            .onSuccess { _snackbarEvents.tryEmit("Vault AES-256 recovery key imported") }
            .onFailure { _snackbarEvents.tryEmit(it.message ?: "Invalid recovery key") }
    }

    fun moveFilesToVault(ids: List<String>, lock: Boolean) {
        viewModelScope.launch {
            cloudOperationsRepository.setVaultLocked(ids, lock)
                .onSuccess { count ->
                    _snackbarEvents.tryEmit(
                        if (lock) "Moved $count item(s) into Private Vault" else "Removed $count item(s) from Private Vault"
                    )
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Vault update failed") }
        }
    }

    // ---- Search / On-Device Metadata ----

    fun enrichFileMetadata(internalId: String) {
        viewModelScope.launch {
            cloudOperationsRepository.enrichFileSearchMetadata(internalId)
                .onSuccess { summary ->
                    _snackbarEvents.tryEmit("Indexed: $summary")
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Indexing failed") }
        }
    }

    // ---- Document Scanner ----

    fun createScanCaptureTargetFile(): Pair<File, Uri> {
        val dir = File(context.cacheDir, "scanned_docs").apply { mkdirs() }
        val rawFile = File(dir, "scan_raw_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", rawFile)
        return rawFile to uri
    }

    fun onCameraScanCaptured(rawFile: File) {
        viewModelScope.launch {
            if (!rawFile.exists() || rawFile.length() <= 0L) {
                _snackbarEvents.tryEmit("Camera capture returned no image")
                return@launch
            }
            _isScannerBusy.value = true
            val pageId = UUID.randomUUID().toString()
            val dir = File(context.cacheDir, "scanned_docs").apply { mkdirs() }
            val processed = File(dir, "scan_proc_$pageId.jpg")
            val corners = ScannedPage.defaultCorners()
            documentScannerEngine.processScannedPage(rawFile, processed, corners, 0, true)
                .onSuccess { out ->
                    _scannedPages.value = _scannedPages.value + ScannedPage(
                        id = pageId,
                        rawFile = rawFile,
                        processedFile = out,
                        rotationDegrees = 0,
                        grayscaleContrast = true,
                        corners = corners
                    )
                }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Failed to process captured page") }
            _isScannerBusy.value = false
        }
    }

    fun addGalleryImagesToScan(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isScannerBusy.value = true
            val dir = File(context.cacheDir, "scanned_docs").apply { mkdirs() }
            for (uri in uris) {
                val pageId = UUID.randomUUID().toString()
                val rawFile = File(dir, "scan_raw_$pageId.jpg")
                val copied = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(rawFile).use { output -> input.copyTo(output) }
                        } != null
                    }.getOrDefault(false)
                }
                if (!copied || !rawFile.exists()) continue
                val processed = File(dir, "scan_proc_$pageId.jpg")
                val corners = ScannedPage.defaultCorners()
                documentScannerEngine.processScannedPage(rawFile, processed, corners, 0, true)
                    .onSuccess { out ->
                        _scannedPages.value = _scannedPages.value + ScannedPage(
                            id = pageId,
                            rawFile = rawFile,
                            processedFile = out,
                            rotationDegrees = 0,
                            grayscaleContrast = true,
                            corners = corners
                        )
                    }
            }
            _isScannerBusy.value = false
        }
    }

    fun updateScanPage(
        pageId: String,
        corners: List<PointF>? = null,
        rotationDelta: Int = 0,
        grayscaleContrast: Boolean? = null
    ) {
        viewModelScope.launch {
            val current = _scannedPages.value.find { it.id == pageId } ?: return@launch
            _isScannerBusy.value = true
            val nextCorners = corners ?: current.corners
            val nextRotation = (current.rotationDegrees + rotationDelta).mod(360)
            val nextGray = grayscaleContrast ?: current.grayscaleContrast
            val outFile = File(
                current.processedFile.parentFile ?: File(context.cacheDir, "scanned_docs"),
                "scan_proc_${pageId}_${System.currentTimeMillis()}.jpg"
            )
            documentScannerEngine.processScannedPage(
                rawFile = current.rawFile,
                outputFile = outFile,
                corners = nextCorners,
                rotationDegrees = nextRotation,
                grayscaleContrast = nextGray
            ).onSuccess { newProc ->
                current.processedFile.delete()
                _scannedPages.value = _scannedPages.value.map { p ->
                    if (p.id == pageId) {
                        p.copy(
                            processedFile = newProc,
                            corners = nextCorners,
                            rotationDegrees = nextRotation,
                            grayscaleContrast = nextGray
                        )
                    } else p
                }
            }.onFailure {
                _snackbarEvents.tryEmit(it.message ?: "Page adjustment failed")
            }
            _isScannerBusy.value = false
        }
    }

    fun removeScanPage(pageId: String) {
        val target = _scannedPages.value.find { it.id == pageId }
        target?.rawFile?.delete()
        target?.processedFile?.delete()
        _scannedPages.value = _scannedPages.value.filterNot { it.id == pageId }
    }

    fun exportAndUploadScannedPdf(filename: String, folderId: String?) {
        val pages = _scannedPages.value
        if (pages.isEmpty()) return
        viewModelScope.launch {
            _isScannerBusy.value = true
            val dir = File(context.cacheDir, "scanned_docs").apply { mkdirs() }
            val pdfFile = File(dir, "export_${System.currentTimeMillis()}.pdf")
            val pdfRes = documentScannerEngine.buildMultiPagePdf(pages.map { it.processedFile }, pdfFile)
            pdfRes.onSuccess { builtPdf ->
                val note = "Scanned PDF • ${pages.size} page(s)"
                cloudOperationsRepository.stageScannedPdfForUpload(
                    pdfFile = builtPdf,
                    displayFilename = filename.ifBlank { "TeleVault_Scan_${System.currentTimeMillis()}.pdf" },
                    folderId = folderId,
                    ocrText = note
                ).onSuccess {
                    builtPdf.delete()
                    pages.forEach {
                        it.rawFile.delete()
                        it.processedFile.delete()
                    }
                    _scannedPages.value = emptyList()
                    _snackbarEvents.tryEmit("Uploading scanned PDF to Telegram channel")
                    backupScheduler.triggerImmediateUpload(wifiOnly = false)
                    storageRepository.processPendingUploads()
                }.onFailure { err ->
                    builtPdf.delete()
                    _snackbarEvents.tryEmit(err.message ?: "PDF staging failed")
                }
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.message ?: "PDF export failed")
            }
            _isScannerBusy.value = false
        }
    }

    // ---- Automatic Backup ----

    private fun scheduleTriggersForSnapshot(snap: AppSettings) {
        val hasPresets = snap.enabledPresetBackupFolders.isNotEmpty()
        val hasSources = snap.backupFolderUris.isNotEmpty() ||
            snap.selectedMediaBucketIds.isNotEmpty() ||
            hasPresets
        if (!hasSources) return
        val hasAudioPreset = PresetBackupFolderId.MUSIC.key in snap.enabledPresetBackupFolders ||
            PresetBackupFolderId.RECORDINGS.key in snap.enabledPresetBackupFolders ||
            PresetBackupFolderId.DOCUMENTS.key in snap.enabledPresetBackupFolders ||
            PresetBackupFolderId.DOWNLOAD.key in snap.enabledPresetBackupFolders
        backupScheduler.scheduleTreeContentTriggers(
            folderUris = snap.backupFolderUris,
            wifiOnly = snap.wifiOnlyBackup,
            includeMediaStore = snap.selectedMediaBucketIds.isNotEmpty() || hasPresets,
            includeAudioMediaStore = hasAudioPreset,
            hasPresetSources = hasPresets
        )
    }

    fun refreshAutoBackupFolders(showLoading: Boolean = false) {
        autoBackupRefreshJob?.cancel()
        autoBackupRefreshJob = viewModelScope.launch {
            if (showLoading && _autoBackupFolders.value.isEmpty()) {
                _isLoadingAutoBackupFolders.value = true
            }
            try {
                _autoBackupFolders.value = backupEngine.buildAutoBackupFolderList()
            } finally {
                _isLoadingAutoBackupFolders.value = false
            }
        }
    }

    fun togglePresetBackupFolder(preset: PresetBackupFolderId, enabled: Boolean) {
        viewModelScope.launch {
            _autoBackupFolders.value = _autoBackupFolders.value.map { item ->
                if (item.presetId == preset) item.copy(isEnabled = enabled) else item
            }
            backupEngine.setPresetFolderEnabled(preset, enabled)
            if (enabled) {
                settingsRepository.setAutoBackupEnabled(true)
                settingsRepository.setBackupPaused(false)
            }
            val snap = settingsRepository.getSnapshot()
            val anyActive = (snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused
            if (anyActive) {
                backupFolderMonitor.startObserving()
                backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                scheduleTriggersForSnapshot(snap)
                if (enabled && snap.selectedChannelId != null) {
                    backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = false)
                    storageRepository.processPendingUploads()
                }
            }
            if (!enabled) {
                _snackbarEvents.tryEmit("${preset.displayName} backup turned off. Cloud and device files kept.")
            }
            refreshAutoBackupFolders()
        }
    }

    fun toggleCustomBackupFolder(treeUri: String, enabled: Boolean) {
        viewModelScope.launch {
            _autoBackupFolders.value = _autoBackupFolders.value.map { item ->
                if (!item.isPreset && item.treeUri == treeUri) item.copy(isEnabled = enabled) else item
            }
            backupEngine.setCustomFolderEnabled(treeUri, enabled)
            if (enabled) {
                settingsRepository.setAutoBackupEnabled(true)
                settingsRepository.setBackupPaused(false)
            }
            val snap = settingsRepository.getSnapshot()
            val anyActive = (snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused
            if (anyActive) {
                backupFolderMonitor.startObserving()
                backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                scheduleTriggersForSnapshot(snap)
                if (enabled && snap.selectedChannelId != null) {
                    backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = false)
                    storageRepository.processPendingUploads()
                }
            }
            if (!enabled) {
                _snackbarEvents.tryEmit("Folder backup turned off. Cloud and device files kept.")
            }
            refreshAutoBackupFolders()
        }
    }

    fun setAutoBackup(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoBackupEnabled(enabled)
            val snap = settingsRepository.getSnapshot()
            val anyActive = enabled || snap.autoVideoBackupEnabled
            backupScheduler.schedulePeriodicBackup(anyActive, snap.wifiOnlyBackup)
            val hasAnySources = snap.backupFolderUris.isNotEmpty() ||
                snap.selectedMediaBucketIds.isNotEmpty() ||
                snap.enabledPresetBackupFolders.isNotEmpty()
            if (anyActive) {
                backupFolderMonitor.startObserving()
                if (hasAnySources) {
                    scheduleTriggersForSnapshot(snap)
                    backupScheduler.triggerBackupScanNow(snap.wifiOnlyBackup, forceScan = false)
                }
                _snackbarEvents.tryEmit("Auto backup enabled")
            } else {
                backupScheduler.pauseAllBackupWork()
                _snackbarEvents.tryEmit("Auto backup turned off")
            }
        }
    }

    fun setAutoVideoBackup(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoVideoBackupEnabled(enabled)
            val snap = settingsRepository.getSnapshot()
            val anyActive = enabled || snap.autoBackupEnabled
            backupScheduler.schedulePeriodicBackup(anyActive, snap.wifiOnlyBackup)
            val hasAnySources = snap.backupFolderUris.isNotEmpty() ||
                snap.selectedMediaBucketIds.isNotEmpty() ||
                snap.enabledPresetBackupFolders.isNotEmpty()
            if (enabled) {
                backupFolderMonitor.startObserving()
                if (hasAnySources) {
                    scheduleTriggersForSnapshot(snap)
                    backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = false)
                    storageRepository.processPendingUploads()
                }
                _snackbarEvents.tryEmit("Automatic video backup enabled")
            } else {
                if (!anyActive) {
                    backupScheduler.pauseAllBackupWork()
                }
                _snackbarEvents.tryEmit("Automatic video backup turned off")
            }
        }
    }

    fun setWifiOnlyBackup(wifiOnly: Boolean) {
        viewModelScope.launch {
            settingsRepository.setWifiOnlyBackup(wifiOnly)
            val snap = settingsRepository.getSnapshot()
            val active = (snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused
            backupScheduler.schedulePeriodicBackup(active, wifiOnly)
            if (active) {
                scheduleTriggersForSnapshot(snap.copy(wifiOnlyBackup = wifiOnly))
            }
        }
    }

    fun pauseBackup() {
        viewModelScope.launch {
            settingsRepository.setBackupPaused(true)
            backupScheduler.pauseAllBackupWork()
            _snackbarEvents.tryEmit("Automatic backup paused")
        }
    }

    fun resumeBackup() {
        viewModelScope.launch {
            settingsRepository.setBackupPaused(false)
            val snap = settingsRepository.getSnapshot()
            backupFolderMonitor.startObserving()
            if (snap.autoBackupEnabled || snap.autoVideoBackupEnabled) {
                backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                scheduleTriggersForSnapshot(snap)
            }
            _snackbarEvents.tryEmit("Automatic backup resumed")
            val res = backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = true)
            storageRepository.processPendingUploads()
            if (res.uploadedCount == 0) {
                backupScheduler.triggerImmediateUpload(snap.wifiOnlyBackup)
            }
        }
    }

    fun addBackupFolder(uri: Uri) {
        viewModelScope.launch {
            backupEngine.addBackupFolderWithOutcome(uri)
                .onSuccess { outcome ->
                    val cfg = outcome.config
                    val snap = settingsRepository.getSnapshot()
                    backupFolderMonitor.startObserving()
                    backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                    scheduleTriggersForSnapshot(snap)
                    refreshAutoBackupFolders()
                    val msg = when {
                        outcome.alreadyExisted -> "${cfg.displayName} is already in Auto Backup"
                        outcome.matchedPreset != null -> "${outcome.matchedPreset.displayName} folder access enabled"
                        else -> "Added ${cfg.displayName} — scanning & backing up"
                    }
                    _snackbarEvents.tryEmit(msg)
                    if (snap.selectedChannelId != null) {
                        val scanRes = backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = true)
                        val uploaded = storageRepository.processPendingUploads().getOrDefault(0)
                        if (uploaded > 0) {
                            _snackbarEvents.tryEmit("Synchronized $uploaded file(s) from ${cfg.displayName}")
                        } else if (scanRes.uploadedCount > 0) {
                            _snackbarEvents.tryEmit("Queued ${scanRes.uploadedCount} file(s) from ${cfg.displayName}")
                        }
                    }
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Failed to authorize folder")
                }
        }
    }

    fun replaceBackupFolder(oldTreeUri: String?, newTreeUri: Uri) {
        viewModelScope.launch {
            backupEngine.replaceBackupFolder(oldTreeUri, newTreeUri)
                .onSuccess { cfg ->
                    val snap = settingsRepository.getSnapshot()
                    backupFolderMonitor.startObserving()
                    backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                    scheduleTriggersForSnapshot(snap)
                    refreshAutoBackupFolders()
                    _snackbarEvents.tryEmit("Updated folder to ${cfg.displayName} — scanning files")
                    if (snap.selectedChannelId != null) {
                        backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = true)
                        storageRepository.processPendingUploads()
                    }
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Failed to change folder")
                }
        }
    }

    fun removeBackupFolder(uriString: String) {
        viewModelScope.launch {
            backupEngine.removeBackupFolder(uriString)
            refreshAutoBackupFolders()
            val snap = settingsRepository.getSnapshot()
            if ((snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused) {
                scheduleTriggersForSnapshot(snap)
            }
            _snackbarEvents.tryEmit("Removed folder from Auto Backup. Cloud and device files kept.")
        }
    }

    fun toggleMediaBucketSelection(bucketId: String, selected: Boolean) {
        viewModelScope.launch {
            settingsRepository.setMediaBucketSelected(bucketId, selected)
            val snap = settingsRepository.getSnapshot()
            if ((snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused) {
                backupFolderMonitor.startObserving()
                backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                scheduleTriggersForSnapshot(snap)
                if (selected && snap.selectedChannelId != null) {
                    backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = false)
                    storageRepository.processPendingUploads()
                }
            }
        }
    }

    fun setSelectedMediaBuckets(bucketIds: Set<String>) {
        viewModelScope.launch {
            settingsRepository.setSelectedMediaBucketIds(bucketIds)
            val snap = settingsRepository.getSnapshot()
            if ((snap.autoBackupEnabled || snap.autoVideoBackupEnabled) && !snap.backupPaused) {
                backupFolderMonitor.startObserving()
                backupScheduler.schedulePeriodicBackup(true, snap.wifiOnlyBackup)
                scheduleTriggersForSnapshot(snap)
                if (bucketIds.isNotEmpty() && snap.selectedChannelId != null) {
                    backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = false)
                    storageRepository.processPendingUploads()
                }
            }
        }
    }

    fun refreshFreeSpaceCandidates() {
        _freeSpaceRefreshTrigger.value += 1
    }

    fun executeSafFreeSpaceCleanup(safDocs: List<FreeSpaceCandidate.SafDocument>) {
        if (safDocs.isEmpty()) return
        viewModelScope.launch {
            val (deletedCount, freedBytes) = backupEngine.freeSpaceSafLocalCopies(safDocs)
            _freeSpaceRefreshTrigger.value += 1
            deviceMediaRepository.refreshAsync()
            if (deletedCount > 0) {
                _snackbarEvents.tryEmit(
                    "Freed ${HashUtils.formatBytes(freedBytes)} from $deletedCount local file(s). Cloud backups remain safe."
                )
            } else {
                _snackbarEvents.tryEmit("No local files could be removed.")
            }
        }
    }

    fun onMediaStoreFreeSpaceCompleted(deletedCount: Int, freedBytes: Long) {
        viewModelScope.launch {
            deviceMediaRepository.refreshAsync()
            _freeSpaceRefreshTrigger.value += 1
            if (deletedCount > 0) {
                _snackbarEvents.tryEmit(
                    "Freed ${HashUtils.formatBytes(freedBytes)} from $deletedCount local photo/video(s). Cloud backups stay intact."
                )
            }
        }
    }

    fun startDeviceDuplicateScan(force: Boolean = true) {
        val current = _deviceDuplicateScanState.value
        if (current.phase == DeviceDuplicateScanPhase.SCANNING) return
        if (!force && current.phase == DeviceDuplicateScanPhase.COMPLETED) return

        duplicateScanJob?.cancel()
        duplicateScanJob = viewModelScope.launch {
            val hasFolders = deviceDuplicateScanner.hasAnySelectedBackupFolders()
            if (!hasFolders) {
                _deviceDuplicateScanState.value = DeviceDuplicateScanState(
                    phase = DeviceDuplicateScanPhase.COMPLETED,
                    hasSelectedFolders = false,
                    groups = emptyList(),
                    similarGroups = emptyList(),
                    selectedKeys = emptySet()
                )
                return@launch
            }
            _deviceDuplicateScanState.value = current.copy(
                phase = DeviceDuplicateScanPhase.SCANNING,
                scannedCandidates = 0,
                totalCandidates = 0,
                currentFileName = "",
                scanStageLabel = "Scanning all device files & folders…",
                hasSelectedFolders = true,
                errorMessage = null
            )
            try {
                val result = deviceDuplicateScanner.scanExactAndSimilar(
                    forceRefreshMedia = force && deviceMediaItems.value.isEmpty()
                ) { stage, scanned, total, fileName ->
                    _deviceDuplicateScanState.value = _deviceDuplicateScanState.value.copy(
                        scanStageLabel = stage,
                        scannedCandidates = scanned,
                        totalCandidates = total,
                        currentFileName = fileName
                    )
                }
                // SAFETY: Only auto-select exact duplicate extras; similar/potential items are NEVER auto-selected.
                val defaultSelected = DeviceDuplicateLogic.defaultKeepOneSelectedKeys(result.exactGroups)
                _deviceDuplicateScanState.value = DeviceDuplicateScanState(
                    phase = DeviceDuplicateScanPhase.COMPLETED,
                    scannedCandidates = 0,
                    totalCandidates = 0,
                    currentFileName = "",
                    scanStageLabel = "",
                    hasSelectedFolders = result.hasSources,
                    groups = result.exactGroups,
                    similarGroups = result.similarGroups,
                    potentialGroups = result.potentialGroups,
                    selectedKeys = defaultSelected
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                _deviceDuplicateScanState.value = _deviceDuplicateScanState.value.copy(
                    phase = DeviceDuplicateScanPhase.CANCELLED,
                    currentFileName = "",
                    scanStageLabel = ""
                )
            } catch (t: Throwable) {
                _deviceDuplicateScanState.value = _deviceDuplicateScanState.value.copy(
                    phase = DeviceDuplicateScanPhase.COMPLETED,
                    scanStageLabel = "",
                    errorMessage = t.message ?: "Failed to scan photos & backup folders"
                )
            }
        }
    }

    fun cancelDeviceDuplicateScan() {
        duplicateScanJob?.cancel()
        duplicateScanJob = null
        val cur = _deviceDuplicateScanState.value
        if (cur.phase == DeviceDuplicateScanPhase.SCANNING) {
            _deviceDuplicateScanState.value = cur.copy(
                phase = DeviceDuplicateScanPhase.CANCELLED,
                currentFileName = "",
                scanStageLabel = ""
            )
        }
    }

    // ---- Cloud-only Duplicate Finder ----
    val cloudDuplicateScanState: StateFlow<CloudDuplicateScanState> = cloudDuplicateEngine.scanState
    private var cloudDuplicateScanJob: Job? = null

    fun loadCloudDuplicateStatus() {
        val channelId = settings.value.selectedChannelId ?: return
        viewModelScope.launch {
            cloudDuplicateEngine.loadLastStatus(channelId)
        }
    }

    fun startCloudDuplicateScan(allowFullFileExactVerification: Boolean = false) {
        val channelId = settings.value.selectedChannelId
        if (channelId == null) {
            _snackbarEvents.tryEmit("Select a Telegram storage channel first.")
            return
        }
        val wifiOnly = settings.value.duplicateScanWifiOnly
        cloudDuplicateEngine.refreshWifiPreference(wifiOnly)
        cloudDuplicateEngine.resumeFlag()
        if (wifiOnly && !isOnUnmeteredNetwork()) {
            cloudDuplicateEngine.markWaitingForWifi()
            CloudDuplicateScanWorker.enqueue(context, wifiOnly = true)
            _snackbarEvents.tryEmit("Waiting for Wi-Fi to scan cloud duplicates. Disable Wi-Fi only to scan now.")
            return
        }
        cloudDuplicateScanJob?.cancel()
        cloudDuplicateScanJob = viewModelScope.launch {
            cloudDuplicateEngine.scanCloudDuplicates(
                channelId = channelId,
                allowFullFileExactVerification = allowFullFileExactVerification
            )
        }
    }

    fun startCloudDuplicateExactVerification() {
        startCloudDuplicateScan(allowFullFileExactVerification = true)
    }

    fun pauseCloudDuplicateScan() {
        viewModelScope.launch {
            settingsRepository.setDuplicateScanPaused(true)
        }
        cloudDuplicateEngine.pause()
        CloudDuplicateScanWorker.cancel(context)
    }

    fun resumeCloudDuplicateScan() {
        startCloudDuplicateScan()
    }

    fun cancelCloudDuplicateScan() {
        cloudDuplicateScanJob?.cancel()
        cloudDuplicateScanJob = null
        cloudDuplicateEngine.cancel()
        CloudDuplicateScanWorker.cancel(context)
    }

    fun setCloudDuplicateWifiOnly(wifiOnly: Boolean) {
        cloudDuplicateEngine.refreshWifiPreference(wifiOnly)
        viewModelScope.launch {
            settingsRepository.setDuplicateScanWifiOnly(wifiOnly)
        }
    }

    fun keepCloudDuplicateCopy(groupId: String, internalId: String) {
        cloudDuplicateEngine.keepCopyInGroup(groupId, internalId)
    }

    fun selectAllDuplicatesInCloudGroup(groupId: String) {
        cloudDuplicateEngine.selectAllDuplicatesInGroup(groupId)
    }

    fun deselectAllInCloudGroup(groupId: String) {
        cloudDuplicateEngine.deselectAllInGroup(groupId)
    }

    fun toggleCloudDuplicateSelection(internalId: String) {
        cloudDuplicateEngine.toggleSelection(internalId)
    }

    fun selectAllExactCloudDuplicateExtras() {
        cloudDuplicateEngine.selectAllExactExtrasKeepBest()
    }

    fun clearCloudDuplicateSelection() {
        cloudDuplicateEngine.clearSelection()
    }

    fun deleteSelectedCloudDuplicates() {
        val channelId = settings.value.selectedChannelId ?: return
        viewModelScope.launch {
            val summary = cloudDuplicateEngine.deleteSelectedCloudDuplicates(channelId)
            if (!summary.permissionDeniedError.isNullOrBlank()) {
                _snackbarEvents.tryEmit(summary.permissionDeniedError)
            } else if (summary.deletedIds.isNotEmpty()) {
                _snackbarEvents.tryEmit(
                    "Deleted ${summary.deletedIds.size} cloud file(s) (${HashUtils.formatBytes(summary.freedBytes)})."
                )
            } else if (summary.failedItems.isNotEmpty()) {
                _snackbarEvents.tryEmit("Telegram did not confirm deletion for ${summary.failedItems.size} file(s).")
            }
        }
    }

    fun dismissCloudDuplicateDeleteSummary() {
        cloudDuplicateEngine.dismissDeleteSummary()
    }

    private fun isOnUnmeteredNetwork(): Boolean {
        return runCatching {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }.getOrDefault(false)
    }

    fun toggleDuplicateItemSelection(key: String) {
        val cur = _deviceDuplicateScanState.value
        val next = DeviceDuplicateLogic.toggleSelection(
            groups = cur.groups,
            currentSelected = cur.selectedKeys,
            targetKey = key,
            similarGroups = cur.similarGroups,
            potentialGroups = cur.potentialGroups
        )
        if (next == cur.selectedKeys && key !in cur.selectedKeys) {
            _snackbarEvents.tryEmit("At least one copy in each group must be kept.")
        } else {
            _deviceDuplicateScanState.value = cur.copy(selectedKeys = next)
        }
    }

    fun selectAllDuplicateExtras() {
        val cur = _deviceDuplicateScanState.value
        // Preserve any manual similar/potential selections while selecting all exact duplicate extras.
        val exactExtras = DeviceDuplicateLogic.defaultKeepOneSelectedKeys(cur.groups)
        _deviceDuplicateScanState.value = cur.copy(
            selectedKeys = cur.selectedKeys + exactExtras
        )
    }

    fun clearDuplicateSelection() {
        val cur = _deviceDuplicateScanState.value
        _deviceDuplicateScanState.value = cur.copy(selectedKeys = emptySet())
    }

    suspend fun deleteCloudDuplicateItemsAndNotify(items: List<DeviceDuplicateItem>) {
        val cloudItems = items.filter { it.sourceType == DeviceDuplicateSourceType.CLOUD && !it.cloudInternalId.isNullOrBlank() }
        if (cloudItems.isEmpty()) return
        _deviceDuplicateScanState.value = _deviceDuplicateScanState.value.copy(isDeleting = true)
        val cloudIds = cloudItems.mapNotNull { it.cloudInternalId }
        val result = cloudOperationsRepository.moveToRecycleBin(cloudIds)
        if (result.isSuccess) {
            val deletedKeys = cloudItems.map { it.key }.toSet()
            val freedBytes = cloudItems.sumOf { it.sizeBytes }
            val cur = _deviceDuplicateScanState.value
            val trimmed = DeviceDuplicateLogic.removeDeletedKeysFromAllCategories(
                exactGroups = cur.groups,
                similarGroups = cur.similarGroups,
                potentialGroups = cur.potentialGroups,
                selectedKeys = cur.selectedKeys,
                deletedKeys = deletedKeys
            )
            _deviceDuplicateScanState.value = cur.copy(
                groups = trimmed.exactGroups,
                similarGroups = trimmed.similarGroups,
                potentialGroups = trimmed.potentialGroups,
                selectedKeys = trimmed.selectedKeys,
                isDeleting = false
            )
            _snackbarEvents.tryEmit(
                "Moved ${cloudItems.size} cloud duplicate(s) (${HashUtils.formatBytes(freedBytes)}) to Recycle Bin."
            )
        } else {
            _deviceDuplicateScanState.value = _deviceDuplicateScanState.value.copy(isDeleting = false)
            _snackbarEvents.tryEmit(result.exceptionOrNull()?.message ?: "Failed to delete cloud duplicates")
        }
    }

    suspend fun deleteSafDuplicateItemsAndNotify(items: List<DeviceDuplicateItem>) {
        if (items.isEmpty()) return
        _deviceDuplicateScanState.value = _deviceDuplicateScanState.value.copy(isDeleting = true)
        val (deletedKeys, freedBytes) = deviceDuplicateScanner.deleteSafDuplicateItems(items)
        val cur = _deviceDuplicateScanState.value
        val trimmed = DeviceDuplicateLogic.removeDeletedKeysFromAllCategories(
            exactGroups = cur.groups,
            similarGroups = cur.similarGroups,
            potentialGroups = cur.potentialGroups,
            selectedKeys = cur.selectedKeys,
            deletedKeys = deletedKeys
        )
        _deviceDuplicateScanState.value = cur.copy(
            groups = trimmed.exactGroups,
            similarGroups = trimmed.similarGroups,
            potentialGroups = trimmed.potentialGroups,
            selectedKeys = trimmed.selectedKeys,
            isDeleting = false
        )
        if (deletedKeys.isNotEmpty()) {
            _freeSpaceRefreshTrigger.value += 1
            deviceMediaRepository.refreshAsync()
            _snackbarEvents.tryEmit(
                "Deleted ${deletedKeys.size} local file(s) (${HashUtils.formatBytes(freedBytes)}). Cloud backups stay intact."
            )
        }
    }

    fun onMediaStoreDuplicatesDeleted(deletedItems: List<DeviceDuplicateItem>) {
        if (deletedItems.isEmpty()) return
        val deletedKeys = deletedItems.map { it.key }.toSet()
        val freedBytes = deletedItems.sumOf { it.sizeBytes }
        val cur = _deviceDuplicateScanState.value
        val trimmed = DeviceDuplicateLogic.removeDeletedKeysFromAllCategories(
            exactGroups = cur.groups,
            similarGroups = cur.similarGroups,
            potentialGroups = cur.potentialGroups,
            selectedKeys = cur.selectedKeys,
            deletedKeys = deletedKeys
        )
        _deviceDuplicateScanState.value = cur.copy(
            groups = trimmed.exactGroups,
            similarGroups = trimmed.similarGroups,
            potentialGroups = trimmed.potentialGroups,
            selectedKeys = trimmed.selectedKeys,
            isDeleting = false
        )
        _freeSpaceRefreshTrigger.value += 1
        deviceMediaRepository.refreshAsync()
        _snackbarEvents.tryEmit(
            "Deleted ${deletedItems.size} local file(s) (${HashUtils.formatBytes(freedBytes)}). Cloud backups stay intact."
        )
    }

    fun updateFolderExcludePatterns(treeUri: String, patterns: String) {
        viewModelScope.launch {
            backupEngine.updateFolderExcludePatterns(treeUri, patterns)
            _snackbarEvents.tryEmit("Updated folder exclusion rules")
        }
    }

    fun updateGlobalExcludePatterns(patterns: String) {
        viewModelScope.launch {
            settingsRepository.setBackupExcludePatterns(patterns.trim())
            _snackbarEvents.tryEmit("Updated global exclusion rules")
        }
    }

    fun runBackupNow() {
        viewModelScope.launch {
            val snap = settingsRepository.getSnapshot()
            if (snap.selectedChannelId == null) {
                _snackbarEvents.tryEmit("Select a Telegram storage channel first")
                return@launch
            }
            if (snap.backupPaused) {
                settingsRepository.setBackupPaused(false)
            }
            _snackbarEvents.tryEmit("Scanning backup folders...")
            val scanResult = backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = true)
            val uploadResult = storageRepository.processPendingUploads()
            val uploaded = uploadResult.getOrDefault(0)
            _snackbarEvents.tryEmit(
                when {
                    uploaded > 0 -> "Backed up $uploaded file(s) to Telegram cloud"
                    scanResult.uploadedCount > 0 -> "Queued ${scanResult.uploadedCount} file(s) for upload"
                    else -> "All backup folders are up to date"
                }
            )
        }
    }

    fun retryFailedBackups() {
        viewModelScope.launch {
            val snap = settingsRepository.getSnapshot()
            if (snap.backupPaused) {
                settingsRepository.setBackupPaused(false)
            }
            storageRepository.retryAllFailedUploads()
                .onSuccess { count ->
                    _snackbarEvents.tryEmit(
                        if (count > 0) "Retried and uploaded $count file(s)" else "Retry pass complete"
                    )
                }
                .onFailure {
                    _snackbarEvents.tryEmit(it.message ?: "Retry failed")
                }
        }
    }

    fun restoreFolderToUri(folderConfig: BackupFolderConfigEntity, destinationTreeUri: Uri) {
        viewModelScope.launch {
            val trackedIds = trackedBackupFiles.value
                .filter { it.treeUri == folderConfig.treeUri && it.cloudFileInternalId != null }
                .mapNotNull { it.cloudFileInternalId }
                .toSet()

            val prefix = "${folderConfig.displayName}/"
            val targetFiles = allFiles.value.filter { file ->
                file.internalId in trackedIds ||
                    (file.relativePath?.startsWith(prefix) == true)
            }

            if (targetFiles.isEmpty()) {
                _snackbarEvents.tryEmit("No backed-up files found in ${folderConfig.displayName}")
                return@launch
            }

            _restoreProgress.value = RestoreProgressState(
                isRestoring = true,
                completedCount = 0,
                totalCount = targetFiles.size,
                currentFileName = targetFiles.first().originalFilename
            )

            storageRepository.restoreFilesToTree(
                files = targetFiles,
                destinationTreeUri = destinationTreeUri,
                onProgress = { completed, total, name ->
                    _restoreProgress.value = RestoreProgressState(
                        isRestoring = completed < total,
                        completedCount = completed,
                        totalCount = total,
                        currentFileName = name
                    )
                }
            ).onSuccess { summary ->
                _restoreProgress.value = RestoreProgressState()
                _snackbarEvents.tryEmit(
                    "Restored ${summary.restoredCount} file(s) (${summary.verifiedCount} SHA-256 verified)"
                )
            }.onFailure { err ->
                _restoreProgress.value = RestoreProgressState()
                _snackbarEvents.tryEmit(err.message ?: "Folder restore failed")
            }
        }
    }

    fun restoreTrackedFileToUri(tracked: BackupTrackedFileEntity, destinationTreeUri: Uri) {
        viewModelScope.launch {
            val fileId = tracked.cloudFileInternalId
            val target = fileId?.let { id -> allFiles.value.find { it.internalId == id } }
            if (target == null) {
                _snackbarEvents.tryEmit("File is not backed up to Telegram yet")
                return@launch
            }
            _restoreProgress.value = RestoreProgressState(
                isRestoring = true,
                completedCount = 0,
                totalCount = 1,
                currentFileName = target.originalFilename
            )
            storageRepository.restoreFilesToTree(
                files = listOf(target),
                destinationTreeUri = destinationTreeUri
            ).onSuccess { summary ->
                _restoreProgress.value = RestoreProgressState()
                _snackbarEvents.tryEmit(
                    if (summary.restoredCount > 0) "Restored ${target.originalFilename} (SHA-256 verified)"
                    else "Restore failed"
                )
            }.onFailure {
                _restoreProgress.value = RestoreProgressState()
                _snackbarEvents.tryEmit(it.message ?: "Restore failed")
            }
        }
    }

    // ---- Display & Storage Preferences ----

    fun setThemePreference(pref: ThemePreference) {
        viewModelScope.launch { settingsRepository.setThemePreference(pref) }
    }

    fun migrateLegacyThemeIfNeeded() {
        viewModelScope.launch { settingsRepository.migrateLegacyThemeIfNeeded() }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDynamicColor(enabled) }
    }

    private var cacheResizeJob: Job? = null

    fun setMaxCacheSizeMb(sizeMb: Int) {
        val clamped = sizeMb.coerceIn(128, 2048)
        cacheResizeJob?.cancel()
        cacheResizeJob = viewModelScope.launch {
            settingsRepository.setMaxCacheSizeMb(clamped)
            storageRepository.evictCacheIfExceedsLimit(clamped)
            _cacheSizeBytes.value = storageRepository.getCacheSizeBytes()
        }
    }

    fun setPhotoGridColumns(columns: Int) {
        viewModelScope.launch { settingsRepository.setPhotoGridColumns(columns) }
    }

    fun setDriveGridView(grid: Boolean) {
        viewModelScope.launch { settingsRepository.setDriveGridView(grid) }
    }

    fun setMaxConcurrentTransfers(count: Int) {
        viewModelScope.launch { settingsRepository.setMaxConcurrentTransfers(count) }
    }

    fun refreshCacheSize(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCacheSizeRefreshMs < 15_000L) return
        lastCacheSizeRefreshMs = now
        viewModelScope.launch {
            _cacheSizeBytes.value = storageRepository.getCacheSizeBytes()
        }
    }

    fun clearNonPinnedCache() {
        viewModelScope.launch {
            val freed = storageRepository.clearNonPinnedCache()
            refreshCacheSize(force = true)
            _snackbarEvents.tryEmit("Cleared ${HashUtils.formatBytes(freed)} of local cache")
        }
    }

    fun refreshDeviceGallery() {
        deviceMediaRepository.refreshAsync(force = true)
        syncCloudSilently(reconcileIfStale = false)
    }

    fun optimisticallyDeleteDeviceMedia(uniqueKeys: Collection<String>) {
        val valid = uniqueKeys.filter(String::isNotBlank).distinct()
        if (valid.isEmpty()) return
        deletionCoordinator.hideOptimistically(deviceKeys = valid)
        deviceMediaRepository.optimisticallyDeleteItems(valid)
        deletionCoordinator.confirmDeviceKeysHiddenInRepo(valid)
    }

    fun rollbackDeletedDeviceMedia(uniqueKeys: Collection<String>) {
        val valid = uniqueKeys.filter(String::isNotBlank).distinct()
        if (valid.isEmpty()) return
        deletionCoordinator.rollback(
            stableKeys = valid.map { "local_$it" },
            deviceKeys = valid
        )
        deviceMediaRepository.rollbackDeletedItems(valid)
    }

    fun optimisticallyHideCloudFiles(cloudIds: Collection<String>) {
        val valid = cloudIds.filter(String::isNotBlank).distinct()
        if (valid.isEmpty()) return
        deletionCoordinator.hideOptimistically(cloudIds = valid)
    }

    fun rollbackHiddenCloudFiles(cloudIds: Collection<String>) {
        val valid = cloudIds.filter(String::isNotBlank).distinct()
        if (valid.isEmpty()) return
        deletionCoordinator.rollback(
            stableKeys = valid.map { "cloud_$it" },
            cloudIds = valid
        )
    }

    fun reportBrokenDeviceMediaUri(uriString: String) {
        deviceMediaRepository.reportBrokenUri(uriString)
    }

    fun emitGalleryMessage(message: String) {
        _snackbarEvents.tryEmit(message)
    }

    fun shareUnifiedGalleryItems(items: List<UnifiedGalleryItem>) {
        if (items.isEmpty()) return
        val cloudOnlyIds = items.mapNotNull { if (it.deviceItem == null) it.cloudFile?.internalId else null }
        val localItems = items.mapNotNull { it.deviceItem }
        if (cloudOnlyIds.isEmpty()) {
            shareDeviceMediaUris(localItems)
            return
        }
        if (localItems.isEmpty()) {
            shareMultipleFiles(cloudOnlyIds)
            return
        }
        viewModelScope.launch {
            _snackbarEvents.tryEmit("Preparing ${items.size} item(s) for sharing...")
            val uris = ArrayList<Uri>(items.size)
            val mimeTypes = mutableListOf<String>()
            val lookup = (allFiles.value + vaultFiles.value).associateBy { it.internalId }
            localItems.forEach {
                uris.add(it.contentUri())
                mimeTypes.add(it.mimeType.ifBlank { if (it.isVideo) "video/*" else "image/*" })
            }
            for (id in cloudOnlyIds) {
                val file = storageRepository.prepareFileForViewing(id).getOrNull() ?: continue
                if (file.exists()) {
                    val uri = runCatching {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    }.getOrNull() ?: continue
                    uris.add(uri)
                    val entity = lookup[id]
                    mimeTypes.add(CloudHiddenFilter.inferMimeType(entity?.mimeType, entity?.originalFilename ?: file.name))
                }
            }
            if (uris.isEmpty()) {
                _snackbarEvents.tryEmit("No files ready to share")
                return@launch
            }
            val chooser = ShareSheetHelper.buildSendChooserIntent(
                uris = uris,
                mimeType = ShareSheetHelper.resolveCommonMimeType(mimeTypes),
                title = "Share ${uris.size} items",
                contentResolver = context.contentResolver
            )
            runCatching { context.startActivity(chooser) }
                .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet") }
        }
    }

    fun shareDeviceMediaUris(items: List<DeviceMediaItem>) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            val item = items.first()
            val chooser = ShareSheetHelper.buildSendChooserIntent(
                uris = listOf(item.contentUri()),
                mimeType = item.mimeType.ifBlank { if (item.isVideo) "video/*" else "image/*" },
                title = item.displayName,
                contentResolver = context.contentResolver
            )
            runCatching { context.startActivity(chooser) }
                .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet") }
            return
        }
        val uris = ArrayList<Uri>(items.map { it.contentUri() })
        val mimeTypes = items.map { it.mimeType.ifBlank { if (it.isVideo) "video/*" else "image/*" } }
        val chooser = ShareSheetHelper.buildSendChooserIntent(
            uris = uris,
            mimeType = ShareSheetHelper.resolveCommonMimeType(mimeTypes),
            title = "Share ${uris.size} items",
            contentResolver = context.contentResolver
        )
        runCatching { context.startActivity(chooser) }
            .onFailure { _snackbarEvents.tryEmit("Unable to open share sheet") }
    }

    fun disconnectTelegram() {
        viewModelScope.launch {
            lockVault(silent = true)
            backupScheduler.schedulePeriodicBackup(false, true)
            initialScanJob?.cancel()
            initialScanChannelId = null
            localMediaHashCache.clear()
            channelSyncEngine.resetSyncState()
            channelSyncEngine.clearAllScanStates()
            AppSettingsRepository.clearCompletedChannelScansSync(context)
            deviceMediaRepository.clearCachedMetadata()
            mediaRepository.clearAllMediaCache()
            authManager.disconnectAccount()
                .onSuccess { _snackbarEvents.tryEmit("Disconnected Telegram session") }
                .onFailure { _snackbarEvents.tryEmit(it.message ?: "Failed to disconnect") }
        }
    }

    // ─── Phase 3: Google Takeout Import ───────────────────────────────────────

    private val _takeoutSelectedSources =
        MutableStateFlow<List<com.example.takeout.TakeoutImportSource>>(emptyList())
    val takeoutSelectedSources: StateFlow<List<com.example.takeout.TakeoutImportSource>> =
        _takeoutSelectedSources.asStateFlow()

    private val _takeoutQueueCloudBackup = MutableStateFlow(false)
    val takeoutQueueCloudBackup: StateFlow<Boolean> = _takeoutQueueCloudBackup.asStateFlow()

    fun setTakeoutQueueCloudBackup(enabled: Boolean) {
        _takeoutQueueCloudBackup.value = enabled
    }

    val takeoutImportJob: StateFlow<com.example.takeout.TakeoutImportJobEntity?> =
        takeoutImportDao.observeLatestJob()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = null
            )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val takeoutImportEntries: StateFlow<List<com.example.takeout.TakeoutImportEntryEntity>> =
        takeoutImportJob
            .flatMapLatest { job ->
                if (job == null) {
                    kotlinx.coroutines.flow.flowOf(emptyList())
                } else {
                    takeoutImportDao.observeEntriesForJob(job.jobId, limit = 500)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = emptyList()
            )

    val takeoutImportActive: StateFlow<Boolean> =
        takeoutImportScheduler.observeWorkActive()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = false
            )

    fun addTakeoutSources(added: List<com.example.takeout.TakeoutImportSource>) {
        if (added.isEmpty()) return
        val base = _takeoutSelectedSources.value.ifEmpty {
            com.example.takeout.TakeoutImportSource.decodeList(takeoutImportJob.value?.sourcesJson.orEmpty())
        }
        val merged = LinkedHashMap<String, com.example.takeout.TakeoutImportSource>()
        base.forEach { merged[it.uriString] = it }
        added.forEach { merged[it.uriString] = it }
        _takeoutSelectedSources.value = merged.values.toList()
    }

    fun removeTakeoutSource(uriString: String) {
        val base = _takeoutSelectedSources.value.ifEmpty {
            com.example.takeout.TakeoutImportSource.decodeList(takeoutImportJob.value?.sourcesJson.orEmpty())
        }
        _takeoutSelectedSources.value = base.filterNot { it.uriString == uriString }
    }

    fun startOrResumeTakeoutImport() {
        viewModelScope.launch {
            val latest = takeoutImportDao.getLatestJob()
            val sources = _takeoutSelectedSources.value.ifEmpty {
                com.example.takeout.TakeoutImportSource.decodeList(latest?.sourcesJson.orEmpty())
            }
            if (sources.isEmpty()) {
                _snackbarEvents.tryEmit("Add at least one Takeout ZIP or folder first.")
                return@launch
            }
            val encoded = com.example.takeout.TakeoutImportSource.encodeList(sources)
            val queueBackup = _takeoutQueueCloudBackup.value
            val canReuseLatest = latest != null &&
                latest.sourcesJson == encoded &&
                latest.status != com.example.takeout.TakeoutJobStatus.COMPLETED
            val job = if (canReuseLatest && latest != null) {
                latest.copy(
                    status = com.example.takeout.TakeoutJobStatus.RUNNING,
                    queueForCloudBackup = queueBackup,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                com.example.takeout.TakeoutImportJobEntity(
                    jobId = "takeout_${java.util.UUID.randomUUID()}",
                    status = com.example.takeout.TakeoutJobStatus.RUNNING,
                    phase = com.example.takeout.TakeoutJobPhase.SCANNING_SIDECARS,
                    sourcesJson = encoded,
                    startedAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    queueForCloudBackup = queueBackup
                )
            }
            takeoutImportDao.upsertJob(job)
            _takeoutSelectedSources.value = sources
            takeoutImportScheduler.enqueueImport(jobId = job.jobId, replace = true)
        }
    }

    fun pauseTakeoutImport() {
        takeoutImportScheduler.pauseImport()
        viewModelScope.launch {
            takeoutImportDao.getLatestJob()?.let { job ->
                takeoutImportDao.upsertJob(
                    job.copy(
                        status = com.example.takeout.TakeoutJobStatus.PAUSED,
                        currentItemName = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun cancelTakeoutImport() {
        viewModelScope.launch {
            takeoutImportDao.getLatestJob()?.let { job ->
                takeoutImportDao.upsertJob(
                    job.copy(
                        status = com.example.takeout.TakeoutJobStatus.CANCELLED,
                        currentItemName = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            takeoutImportScheduler.cancelImport()
        }
    }

    fun retryFailedTakeoutEntries() {
        viewModelScope.launch {
            val latest = takeoutImportDao.getLatestJob() ?: return@launch
            takeoutImportDao.clearFailedEntries(latest.jobId)
            takeoutImportDao.upsertJob(
                latest.copy(
                    status = com.example.takeout.TakeoutJobStatus.RUNNING,
                    failedCount = 0,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
            takeoutImportScheduler.enqueueImport(jobId = latest.jobId, replace = true)
        }
    }

    fun resetTakeoutReport() {
        takeoutImportScheduler.pauseImport()
        viewModelScope.launch {
            takeoutImportDao.getLatestJob()?.let { job ->
                takeoutImportDao.clearEntriesForJob(job.jobId)
                takeoutImportDao.deleteJob(job.jobId)
            }
            _takeoutSelectedSources.value = emptyList()
        }
    }

    // ─── Phase 4: Cast to TV ──────────────────────────────────────────────────

    val castUiState: StateFlow<com.example.cast.CastUiState> = castMediaController.uiState
}
