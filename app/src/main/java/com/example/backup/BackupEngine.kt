package com.example.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import androidx.documentfile.provider.DocumentFile
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.BackupEventType
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupFolderDao
import com.example.database.BackupHistoryDao
import com.example.database.BackupHistoryEntity
import com.example.database.BackupTrackedFileDao
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileDao
import com.example.database.PendingUploadDao
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.GalleryPermissionHelper
import com.example.storage.EnqueueResult
import com.example.storage.StorageRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class BackupScanProgress(
    val isScanning: Boolean = false,
    val currentFolderName: String = "",
    val currentFileName: String = "",
    val totalFoldersScanned: Int = 0,
    val filesDiscovered: Int = 0,
    val newlyQueuedCount: Int = 0,
    val modifiedQueuedCount: Int = 0,
    val renamedCount: Int = 0,
    val deletedCount: Int = 0
)

@Singleton
class BackupEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: AppSettingsRepository,
    private val backupFolderDao: BackupFolderDao,
    private val backupTrackedFileDao: BackupTrackedFileDao,
    private val backupHistoryDao: BackupHistoryDao,
    private val cloudFileDao: CloudFileDao,
    private val pendingUploadDao: PendingUploadDao,
    private val storageRepository: StorageRepository,
    private val deviceMediaRepository: DeviceMediaRepository
) {
    private val scanMutex = Mutex()

    private val _scanProgress = MutableStateFlow(BackupScanProgress())
    val scanProgress: StateFlow<BackupScanProgress> = _scanProgress.asStateFlow()

    fun observeBackupFolders(): Flow<List<BackupFolderConfigEntity>> = backupFolderDao.observeAllFolders()
    fun observeTrackedFiles(): Flow<List<BackupTrackedFileEntity>> = backupTrackedFileDao.observeAllTrackedFiles()
    fun observeBackupHistory(): Flow<List<BackupHistoryEntity>> = backupHistoryDao.observeRecentHistory()

    fun hasPersistedReadPermission(treeUriString: String): Boolean {
        val target = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return false
        return context.contentResolver.persistedUriPermissions.any { perm ->
            perm.isReadPermission && perm.uri == target
        }
    }

    fun getRevokedFolderUris(folders: List<BackupFolderConfigEntity>): Set<String> {
        return folders
            .filter { !hasPersistedReadPermission(it.treeUri) }
            .map { it.treeUri }
            .toSet()
    }

    private fun persistTreeUriPermission(treeUri: Uri) {
        val resolver = context.contentResolver
        val bothFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            resolver.takePersistableUriPermission(treeUri, bothFlags)
        }.onFailure {
            runCatching {
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    data class AddBackupFolderOutcome(
        val config: BackupFolderConfigEntity,
        val matchedPreset: PresetBackupFolderId?,
        val alreadyExisted: Boolean
    )

    suspend fun addBackupFolder(treeUri: Uri): Result<BackupFolderConfigEntity> =
        addBackupFolderWithOutcome(treeUri).map { it.config }

    suspend fun addBackupFolderWithOutcome(treeUri: Uri): Result<AddBackupFolderOutcome> = withContext(Dispatchers.IO) {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val restrictionError = checkRestrictedSafDocumentId(docId)
        if (restrictionError != null) {
            return@withContext Result.failure(IllegalArgumentException(restrictionError))
        }
        persistTreeUriPermission(treeUri)
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext Result.failure(IllegalArgumentException("Cannot open selected folder"))

        if (!rootDoc.canRead()) {
            return@withContext Result.failure(IllegalStateException("Read permission was not granted for folder"))
        }

        val uriStr = treeUri.toString()
        val matchedPreset = PresetBackupFolderMatcher.matchSafDocIdToPreset(docId)
        val allExisting = backupFolderDao.getAllFolders()
        val existingByUri = allExisting.firstOrNull { it.treeUri == uriStr }
        val normalizedNewDocId = docId?.trim()?.trimEnd('/')?.lowercase()
        val existingBySameDocId = if (existingByUri == null && !normalizedNewDocId.isNullOrBlank()) {
            allExisting.firstOrNull { cfg ->
                val cfgDocId = runCatching {
                    DocumentsContract.getTreeDocumentId(Uri.parse(cfg.treeUri))
                }.getOrNull()?.trim()?.trimEnd('/')?.lowercase()
                cfgDocId != null && cfgDocId == normalizedNewDocId
            }
        } else null

        val existing = existingByUri ?: existingBySameDocId
        val alreadyExisted = existing != null
        val displayName = matchedPreset?.displayName ?: resolveFolderDisplayName(rootDoc.name, treeUri)
        val rootVirtualFolder = storageRepository.ensureFolderHierarchy(listOf(displayName), publishToCloud = matchedPreset == null)

        val targetTreeUri = existing?.treeUri ?: uriStr
        if (existing != null && existing.treeUri != uriStr) {
            // Re-granted same physical folder under a different provider URI: migrate config URI cleanly
            backupFolderDao.deleteByTreeUri(existing.treeUri)
            settingsRepository.removeBackupFolderUri(existing.treeUri)
        }

        val config = (existing ?: BackupFolderConfigEntity(
            treeUri = uriStr,
            displayName = displayName,
            rootFolderId = rootVirtualFolder?.folderId ?: UUID.randomUUID().toString(),
            addedAt = System.currentTimeMillis(),
            isEnabled = true
        )).copy(
            treeUri = targetTreeUri,
            displayName = displayName,
            rootFolderId = existing?.rootFolderId ?: rootVirtualFolder?.folderId ?: UUID.randomUUID().toString(),
            isEnabled = true
        )

        backupFolderDao.upsert(config)
        settingsRepository.addBackupFolderUri(config.treeUri)
        if (matchedPreset != null) {
            settingsRepository.setPresetBackupFolderEnabled(matchedPreset.key, true)
        }
        settingsRepository.setAutoBackupEnabled(true)
        settingsRepository.setBackupPaused(false)
        Result.success(
            AddBackupFolderOutcome(
                config = config,
                matchedPreset = matchedPreset,
                alreadyExisted = alreadyExisted
            )
        )
    }

    suspend fun replaceBackupFolder(
        oldTreeUri: String?,
        newTreeUri: Uri
    ): Result<BackupFolderConfigEntity> = withContext(Dispatchers.IO) {
        val newUriStr = newTreeUri.toString()
        if (!oldTreeUri.isNullOrBlank() && oldTreeUri != newUriStr) {
            removeBackupFolder(oldTreeUri)
        }
        addBackupFolder(newTreeUri)
    }

    suspend fun removeBackupFolder(treeUri: String) = withContext(Dispatchers.IO) {
        val tracked = backupTrackedFileDao.getByTreeUri(treeUri)
        for (item in tracked) {
            item.pendingUploadId?.let { storageRepository.cancelPendingUpload(it) }
        }
        backupFolderDao.deleteByTreeUri(treeUri)
        backupTrackedFileDao.deleteByTreeUri(treeUri)
        settingsRepository.removeBackupFolderUri(treeUri)
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    suspend fun setPresetFolderEnabled(
        preset: PresetBackupFolderId,
        enabled: Boolean
    ) = withContext(Dispatchers.IO) {
        migrateLegacyBackupSelectionsIfNeeded()
        settingsRepository.setPresetBackupFolderEnabled(preset.key, enabled)

        val linkedSafUris = backupFolderDao.getAllFolders()
            .filter { cfg ->
                val docId = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(cfg.treeUri)) }.getOrNull()
                PresetBackupFolderMatcher.matchSafDocIdToPreset(docId) == preset
            }
            .map { it.treeUri }
            .toSet()

        for (safUri in linkedSafUris) {
            backupFolderDao.setEnabled(safUri, enabled)
        }

        if (!enabled) {
            cancelQueuedUploadsForPreset(preset, linkedSafUris)
        }
    }

    suspend fun setCustomFolderEnabled(
        treeUri: String,
        enabled: Boolean
    ) = withContext(Dispatchers.IO) {
        backupFolderDao.setEnabled(treeUri, enabled)
        if (!enabled) {
            val tracked = backupTrackedFileDao.getByTreeUri(treeUri)
            for (item in tracked) {
                if (item.pendingUploadId != null &&
                    (item.status == BackupFileStatus.QUEUED.name ||
                        item.status == BackupFileStatus.UPLOADING.name ||
                        item.status == BackupFileStatus.MODIFIED.name ||
                        item.status == BackupFileStatus.FAILED.name)
                ) {
                    storageRepository.cancelPendingUpload(item.pendingUploadId)
                }
            }
        }
    }

    private suspend fun cancelQueuedUploadsForPreset(
        preset: PresetBackupFolderId,
        linkedSafUris: Set<String>
    ) {
        val uploadIdsToCancel = LinkedHashSet<String>()
        val allTracked = backupTrackedFileDao.getAllTrackedFiles()
        for (tracked in allTracked) {
            val uploadId = tracked.pendingUploadId ?: continue
            val matchesPreset = tracked.treeUri == preset.syntheticTreeUri ||
                tracked.treeUri in linkedSafUris ||
                PresetBackupFolderMatcher.matchesRelativePath(
                    preset = preset,
                    rawRelativePath = tracked.relativePath.substringBeforeLast('/', "")
                )
            if (matchesPreset) {
                uploadIdsToCancel.add(uploadId)
            }
        }
        val actionable = pendingUploadDao.getActionableUploads()
        for (pending in actionable) {
            val relParent = pending.relativePath?.substringBeforeLast('/', "") ?: continue
            if (pending.relativePath.startsWith("${preset.displayName}/", ignoreCase = true) ||
                PresetBackupFolderMatcher.matchesRelativePath(preset, relParent)
            ) {
                // Only cancel items tracked as backup uploads (not standalone manual uploads without tracked records)
                if (backupTrackedFileDao.findByPendingUploadId(pending.uploadId) != null) {
                    uploadIdsToCancel.add(pending.uploadId)
                }
            }
        }
        for (uploadId in uploadIdsToCancel) {
            storageRepository.cancelPendingUpload(uploadId)
        }
    }

    suspend fun migrateLegacyBackupSelectionsIfNeeded() = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getSnapshot()
        if (settings.presetBackupMigrated) return@withContext

        val migratedPresets = settings.enabledPresetBackupFolders.toMutableSet()
        for (folder in backupFolderDao.getAllFolders()) {
            if (!folder.isEnabled) continue
            val docId = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(folder.treeUri)) }.getOrNull()
            val matched = PresetBackupFolderMatcher.matchSafDocIdToPreset(docId)
            if (matched != null) {
                migratedPresets.add(matched.key)
            }
        }

        val remainingBuckets = settings.selectedMediaBucketIds.toMutableSet()
        if (settings.selectedMediaBucketIds.isNotEmpty()) {
            if (deviceMediaRepository.albums.value.isEmpty() &&
                GalleryPermissionHelper.hasAnyMediaAccess(GalleryPermissionHelper.checkPermissionState(context))
            ) {
                deviceMediaRepository.refresh()
            }
            val albumsById = deviceMediaRepository.albums.value.associateBy { it.bucketId }
            for (bucketId in settings.selectedMediaBucketIds) {
                val album = albumsById[bucketId]
                val matched = PresetBackupFolderMatcher.matchLegacyBucketNameToPreset(album?.bucketName)
                if (matched != null) {
                    migratedPresets.add(matched.key)
                    remainingBuckets.remove(bucketId)
                }
            }
        }

        if (migratedPresets != settings.enabledPresetBackupFolders) {
            settingsRepository.setEnabledPresetBackupFolders(migratedPresets)
        }
        if (remainingBuckets != settings.selectedMediaBucketIds) {
            settingsRepository.setSelectedMediaBucketIds(remainingBuckets)
        }
        settingsRepository.markPresetBackupMigrated()
    }

    suspend fun buildAutoBackupFolderList(): List<AutoBackupFolderItem> = withContext(Dispatchers.IO) {
        migrateLegacyBackupSelectionsIfNeeded()
        val settings = settingsRepository.getSnapshot()
        val allConfigs = backupFolderDao.getAllFolders().filter {
            !CloudHiddenFilter.isHiddenDotEntry(it.displayName)
        }
        val linkedSafByPreset = LinkedHashMap<PresetBackupFolderId, MutableList<BackupFolderConfigEntity>>()
        val customSafFolders = ArrayList<BackupFolderConfigEntity>()
        for (cfg in allConfigs) {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(cfg.treeUri)) }.getOrNull()
            val matched = PresetBackupFolderMatcher.matchSafDocIdToPreset(docId)
            if (matched != null) {
                linkedSafByPreset.getOrPut(matched) { mutableListOf() }.add(cfg)
            } else {
                customSafFolders.add(cfg)
            }
        }

        val (presetCounts, customCounts) = PresetBackupFolderScanner.countFilesQuick(
            context = context,
            linkedSafFoldersByPreset = linkedSafByPreset,
            customSafFolders = customSafFolders,
            excludePatternsRaw = settings.backupExcludePatterns
        )

        val isAndroid11Plus = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
        val items = ArrayList<AutoBackupFolderItem>(PresetBackupFolderId.entries.size + customSafFolders.size)

        for (preset in PresetBackupFolderId.entries) {
            val linkedList = linkedSafByPreset[preset].orEmpty()
            val hasGrantedLinkedSaf = linkedList.any { hasPersistedReadPermission(it.treeUri) }
            val isEnabled = preset.key in settings.enabledPresetBackupFolders
            val needsSafDoc = isAndroid11Plus &&
                preset == PresetBackupFolderId.DOCUMENTS &&
                !hasGrantedLinkedSaf
            val hint = when {
                needsSafDoc && isEnabled -> "Select Documents folder to include PDFs & office files"
                isAndroid11Plus && preset == PresetBackupFolderId.DOWNLOAD && isEnabled && !hasGrantedLinkedSaf ->
                    "Media files backed up • Use + Add folder for Download subfolders"
                else -> null
            }
            items.add(
                AutoBackupFolderItem(
                    id = preset.syntheticTreeUri,
                    displayName = preset.displayName,
                    fileCount = presetCounts[preset] ?: 0,
                    isEnabled = isEnabled,
                    isPreset = true,
                    presetId = preset,
                    treeUri = linkedList.firstOrNull()?.treeUri,
                    isPermissionRevoked = false,
                    needsSafGrantForNonMedia = needsSafDoc,
                    helperHint = hint
                )
            )
        }

        for (cfg in customSafFolders) {
            val revoked = !hasPersistedReadPermission(cfg.treeUri)
            items.add(
                AutoBackupFolderItem(
                    id = cfg.treeUri,
                    displayName = cfg.displayName,
                    fileCount = customCounts[cfg.treeUri] ?: cfg.totalFilesDetected,
                    isEnabled = cfg.isEnabled,
                    isPreset = false,
                    presetId = null,
                    treeUri = cfg.treeUri,
                    isPermissionRevoked = revoked,
                    needsSafGrantForNonMedia = false,
                    helperHint = if (revoked) "Folder permission revoked — tap to re-grant" else null
                )
            )
        }

        items
    }

    suspend fun updateFolderExcludePatterns(treeUri: String, patterns: String) = withContext(Dispatchers.IO) {
        val current = backupFolderDao.getByTreeUri(treeUri) ?: return@withContext
        backupFolderDao.upsert(current.copy(excludePatterns = patterns.trim()))
    }

    /**
     * Ensures any legacy DataStore URIs added before Room folder configs also have config entries.
     */
    suspend fun ensureLegacyFolderConfigs() = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getSnapshot()
        for (uriStr in settings.backupFolderUris) {
            if (backupFolderDao.getByTreeUri(uriStr) == null) {
                val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
                val doc = DocumentFile.fromTreeUri(context, uri)
                val name = resolveFolderDisplayName(doc?.name, uri)
                val rootVirtual = storageRepository.ensureFolderHierarchy(listOf(name), publishToCloud = false)
                backupFolderDao.upsert(
                    BackupFolderConfigEntity(
                        treeUri = uriStr,
                        displayName = name,
                        rootFolderId = rootVirtual?.folderId ?: UUID.randomUUID().toString()
                    )
                )
            }
        }
    }

    suspend fun scanAndEnqueueAllFolders(forceScanEvenIfDisabled: Boolean = false): EnqueueResult =
        scanMutex.withLock {
            withContext(Dispatchers.IO) {
                val settings = settingsRepository.getSnapshot()
                val channelId = settings.selectedChannelId
                if (channelId == null || settings.backupPaused) {
                    return@withContext EnqueueResult(0, 0, emptyList())
                }
                if (!forceScanEvenIfDisabled && !settings.autoBackupEnabled && !settings.autoVideoBackupEnabled) {
                    return@withContext EnqueueResult(0, 0, emptyList())
                }

                ensureLegacyFolderConfigs()
                migrateLegacyBackupSelectionsIfNeeded()
                val refreshedSettings = settingsRepository.getSnapshot()
                val allEnabledSafConfigs = backupFolderDao.getAllFolders().filter {
                    it.isEnabled && !CloudHiddenFilter.isHiddenDotEntry(it.displayName)
                }
                val linkedSafByPreset = LinkedHashMap<PresetBackupFolderId, MutableList<BackupFolderConfigEntity>>()
                val folders = ArrayList<BackupFolderConfigEntity>()
                for (cfg in allEnabledSafConfigs) {
                    val docId = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(cfg.treeUri)) }.getOrNull()
                    val matched = PresetBackupFolderMatcher.matchSafDocIdToPreset(docId)
                    if (matched != null) {
                        linkedSafByPreset.getOrPut(matched) { mutableListOf() }.add(cfg)
                    } else {
                        folders.add(cfg)
                    }
                }
                val enabledPresets = refreshedSettings.enabledPresetBackupFolders
                    .mapNotNull { PresetBackupFolderId.fromKey(it) }
                    .toSet()
                val selectedMediaBuckets = refreshedSettings.selectedMediaBucketIds
                if (folders.isEmpty() && enabledPresets.isEmpty() && selectedMediaBuckets.isEmpty()) {
                    return@withContext EnqueueResult(0, 0, emptyList())
                }

                val queuedIds = mutableListOf<String>()
                var skippedDuplicates = 0
                var modifiedQueued = 0
                var renamedTotal = 0
                var deletedTotal = 0
                var discoveredTotal = 0
                var hierarchyCreated = false

                _scanProgress.value = BackupScanProgress(isScanning = true)

                try {
                    for ((idx, folderConfig) in folders.withIndex()) {
                        val treeUri = runCatching { Uri.parse(folderConfig.treeUri) }.getOrNull() ?: continue

                        // Guard against revoked SAF permissions so we never falsely mark files deleted
                        if (!hasPersistedReadPermission(folderConfig.treeUri)) {
                            persistTreeUriPermission(treeUri)
                        }
                        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                        if (rootDoc == null || !rootDoc.exists() || !rootDoc.canRead()) {
                            backupHistoryDao.insert(
                                BackupHistoryEntity(
                                    historyId = UUID.randomUUID().toString(),
                                    eventType = BackupEventType.FAILED.name,
                                    fileName = folderConfig.displayName,
                                    relativePath = folderConfig.displayName,
                                    status = "FAILED",
                                    detail = "Folder permission unavailable or revoked — re-select folder"
                                )
                            )
                            continue
                        }

                        val effectiveExclude = listOf(folderConfig.excludePatterns, settings.backupExcludePatterns)
                            .filter { it.isNotBlank() }
                            .joinToString(",")

                        _scanProgress.value = _scanProgress.value.copy(
                            currentFolderName = folderConfig.displayName,
                            totalFoldersScanned = idx + 1
                        )

                        val scannedFiles = mutableListOf<ScannedSafFile>()
                        val scanSucceeded = collectAllFilesFastRecursive(
                            treeUri = treeUri,
                            rootDoc = rootDoc,
                            treeUriStr = folderConfig.treeUri,
                            rootSegments = listOf(folderConfig.displayName),
                            excludePatternsRaw = effectiveExclude,
                            out = scannedFiles
                        )
                        if (!scanSucceeded) continue

                        discoveredTotal += scannedFiles.size

                        val rawTracked = backupTrackedFileDao.getByTreeUri(folderConfig.treeUri)
                        val existingTracked = mutableListOf<BackupTrackedFileEntity>()
                        for (trackedItem in rawTracked) {
                            if (CloudHiddenFilter.isHiddenOrBlankTracked(trackedItem)) {
                                trackedItem.pendingUploadId?.let { pendingUploadDao.deleteById(it) }
                                backupTrackedFileDao.deleteBySourceUri(trackedItem.sourceUri)
                            } else {
                                existingTracked.add(trackedItem)
                            }
                        }
                        val diffActions = BackupDiffEngine.computeDiff(
                            scannedFiles = scannedFiles,
                            existingTracked = existingTracked,
                            computeSha256 = { scanned ->
                                _scanProgress.value = _scanProgress.value.copy(
                                    currentFileName = scanned.fileName,
                                    filesDiscovered = discoveredTotal
                                )
                                runCatching {
                                    context.contentResolver.openInputStream(Uri.parse(scanned.sourceUri))?.use { stream ->
                                        HashUtils.sha256(stream)
                                    }
                                }.getOrNull()
                            }
                        )

                        fun shouldEnqueueByMediaToggle(scanned: ScannedSafFile): Boolean {
                            if (forceScanEvenIfDisabled) return true
                            return if (scanned.mimeType.startsWith("video/", ignoreCase = true)) {
                                refreshedSettings.autoBackupEnabled || refreshedSettings.autoVideoBackupEnabled
                            } else {
                                refreshedSettings.autoBackupEnabled
                            }
                        }

                        for (action in diffActions) {
                            when (action) {
                                is BackupDiffAction.Unchanged -> Unit

                                is BackupDiffAction.TimestampOnlyUpdate -> {
                                    backupTrackedFileDao.upsert(
                                        action.existing.copy(
                                            lastModified = action.lastModified,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                }

                                is BackupDiffAction.NewFile -> {
                                    val scanned = action.scanned
                                    if (!shouldEnqueueByMediaToggle(scanned)) continue
                                    if (CloudHiddenFilter.isBlankImageUri(
                                            contentResolver = context.contentResolver,
                                            uri = Uri.parse(scanned.sourceUri),
                                            mimeType = scanned.mimeType,
                                            fileName = scanned.fileName,
                                            fileSize = scanned.fileSize
                                        )
                                    ) {
                                        continue
                                    }
                                    val targetFolder = storageRepository.ensureFolderHierarchy(
                                        scanned.directorySegments,
                                        publishToCloud = false
                                    )
                                    hierarchyCreated = true

                                    val exactMatch = if (action.sha256.isNotBlank()) {
                                        cloudFileDao.findBackedUpBySha256AndRelativePath(
                                            channelId = channelId,
                                            sha256 = action.sha256,
                                            relativePath = scanned.relativePath
                                        )
                                    } else null
                                    val channelShaMatch = exactMatch ?: if (action.sha256.isNotBlank()) {
                                        cloudFileDao.findBackedUpBySha256(
                                            channelId = channelId,
                                            sha256 = action.sha256
                                        )?.takeIf {
                                            it.originalFilename.equals(scanned.fileName, ignoreCase = true) ||
                                                it.relativePath.isNullOrBlank()
                                        }
                                    } else null

                                    if (channelShaMatch != null) {
                                        skippedDuplicates++
                                        if (channelShaMatch.relativePath.isNullOrBlank()) {
                                            val updatedCloud = channelShaMatch.copy(
                                                folderId = targetFolder?.folderId ?: channelShaMatch.folderId,
                                                relativePath = scanned.relativePath
                                            )
                                            cloudFileDao.upsert(updatedCloud)
                                            storageRepository.syncFileCaptionToTelegram(updatedCloud)
                                        }
                                        backupTrackedFileDao.upsert(
                                            BackupTrackedFileEntity(
                                                sourceUri = scanned.sourceUri,
                                                treeUri = scanned.treeUri,
                                                relativePath = scanned.relativePath,
                                                fileName = scanned.fileName,
                                                mimeType = scanned.mimeType,
                                                fileSize = scanned.fileSize,
                                                lastModified = scanned.lastModified,
                                                sha256Hash = action.sha256,
                                                folderId = targetFolder?.folderId,
                                                cloudFileInternalId = channelShaMatch.internalId,
                                                telegramMessageId = channelShaMatch.telegramMessageId,
                                                telegramFileId = channelShaMatch.telegramFileId,
                                                pendingUploadId = null,
                                                status = BackupFileStatus.BACKED_UP.name
                                            )
                                        )
                                    } else {
                                        val existingPending = pendingUploadDao.findBySourceUri(scanned.sourceUri)
                                            ?: action.sha256.takeIf { it.isNotBlank() }?.let { pendingUploadDao.findBySha256(it) }
                                        val uploadId = existingPending?.uploadId ?: UUID.randomUUID().toString()
                                        if (existingPending == null) {
                                            // Staged path stays blank: StorageRepository streams in 64KB chunks just-in-time
                                            pendingUploadDao.upsert(
                                                PendingUploadEntity(
                                                    uploadId = uploadId,
                                                    sourceUri = scanned.sourceUri,
                                                    stagedFilePath = "",
                                                    thumbnailPath = null,
                                                    originalFilename = scanned.fileName,
                                                    mimeType = scanned.mimeType,
                                                    fileSize = scanned.fileSize,
                                                    sha256Hash = action.sha256,
                                                    folderId = targetFolder?.folderId,
                                                    relativePath = scanned.relativePath,
                                                    albumId = null,
                                                    status = SyncStatus.PENDING.name
                                                )
                                            )
                                            queuedIds.add(uploadId)
                                        }
                                        backupTrackedFileDao.upsert(
                                            BackupTrackedFileEntity(
                                                sourceUri = scanned.sourceUri,
                                                treeUri = scanned.treeUri,
                                                relativePath = scanned.relativePath,
                                                fileName = scanned.fileName,
                                                mimeType = scanned.mimeType,
                                                fileSize = scanned.fileSize,
                                                lastModified = scanned.lastModified,
                                                sha256Hash = action.sha256,
                                                folderId = targetFolder?.folderId,
                                                pendingUploadId = uploadId,
                                                status = BackupFileStatus.QUEUED.name
                                            )
                                        )
                                    }
                                }

                                is BackupDiffAction.ModifiedFile -> {
                                    val scanned = action.scanned
                                    if (!shouldEnqueueByMediaToggle(scanned)) continue
                                    if (CloudHiddenFilter.isBlankImageUri(
                                            contentResolver = context.contentResolver,
                                            uri = Uri.parse(scanned.sourceUri),
                                            mimeType = scanned.mimeType,
                                            fileName = scanned.fileName,
                                            fileSize = scanned.fileSize
                                        )
                                    ) {
                                        continue
                                    }
                                    val targetFolder = storageRepository.ensureFolderHierarchy(
                                        scanned.directorySegments,
                                        publishToCloud = false
                                    )
                                    hierarchyCreated = true

                                    val existingPending = action.existing.pendingUploadId?.let {
                                        pendingUploadDao.findById(it)
                                    }
                                    val uploadId = existingPending?.uploadId ?: UUID.randomUUID().toString()

                                    pendingUploadDao.upsert(
                                        PendingUploadEntity(
                                            uploadId = uploadId,
                                            sourceUri = scanned.sourceUri,
                                            stagedFilePath = "",
                                            thumbnailPath = null,
                                            originalFilename = scanned.fileName,
                                            mimeType = scanned.mimeType,
                                            fileSize = scanned.fileSize,
                                            sha256Hash = action.newSha256,
                                            folderId = targetFolder?.folderId,
                                            relativePath = scanned.relativePath,
                                            albumId = null,
                                            status = SyncStatus.PENDING.name
                                        )
                                    )
                                    backupTrackedFileDao.upsert(
                                        action.existing.copy(
                                            relativePath = scanned.relativePath,
                                            fileName = scanned.fileName,
                                            mimeType = scanned.mimeType,
                                            fileSize = scanned.fileSize,
                                            lastModified = scanned.lastModified,
                                            sha256Hash = action.newSha256,
                                            folderId = targetFolder?.folderId,
                                            pendingUploadId = uploadId,
                                            status = BackupFileStatus.MODIFIED.name,
                                            lastError = null,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                    modifiedQueued++
                                    queuedIds.add(uploadId)
                                }

                                is BackupDiffAction.RenamedOrMovedFile -> {
                                    val scanned = action.scanned
                                    val old = action.oldTracked
                                    val newFolder = storageRepository.ensureFolderHierarchy(
                                        scanned.directorySegments,
                                        publishToCloud = false
                                    )
                                    hierarchyCreated = true

                                    val cloudId = old.cloudFileInternalId
                                    if (cloudId != null) {
                                        val cloudEntity = cloudFileDao.getFileById(cloudId)
                                        if (cloudEntity != null) {
                                            val updatedCloud = cloudEntity.copy(
                                                originalFilename = scanned.fileName,
                                                folderId = newFolder?.folderId,
                                                relativePath = scanned.relativePath
                                            )
                                            cloudFileDao.upsert(updatedCloud)
                                            storageRepository.syncFileCaptionToTelegram(updatedCloud)
                                        }
                                    }

                                    if (old.sourceUri != scanned.sourceUri) {
                                        backupTrackedFileDao.deleteBySourceUri(old.sourceUri)
                                    }
                                    backupTrackedFileDao.upsert(
                                        old.copy(
                                            sourceUri = scanned.sourceUri,
                                            relativePath = scanned.relativePath,
                                            fileName = scanned.fileName,
                                            lastModified = scanned.lastModified,
                                            folderId = newFolder?.folderId,
                                            status = BackupFileStatus.BACKED_UP.name,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                    backupHistoryDao.insert(
                                        BackupHistoryEntity(
                                            historyId = UUID.randomUUID().toString(),
                                            eventType = BackupEventType.RENAMED.name,
                                            fileName = scanned.fileName,
                                            relativePath = scanned.relativePath,
                                            fileSize = scanned.fileSize,
                                            status = "INFO",
                                            detail = "Renamed/moved from ${old.relativePath}",
                                            telegramMessageId = old.telegramMessageId
                                        )
                                    )
                                    renamedTotal++
                                }

                                is BackupDiffAction.AlreadyInCloudLinked -> Unit

                                is BackupDiffAction.DeletedLocally -> {
                                    val old = action.existing
                                    if (old.pendingUploadId != null) {
                                        pendingUploadDao.deleteById(old.pendingUploadId)
                                    }
                                    backupTrackedFileDao.upsert(
                                        old.copy(
                                            pendingUploadId = null,
                                            status = BackupFileStatus.LOCAL_DELETED.name,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                    backupHistoryDao.insert(
                                        BackupHistoryEntity(
                                            historyId = UUID.randomUUID().toString(),
                                            eventType = BackupEventType.LOCAL_DELETED.name,
                                            fileName = old.fileName,
                                            relativePath = old.relativePath,
                                            fileSize = old.fileSize,
                                            status = "INFO",
                                            detail = "Removed from device (cloud backup preserved)",
                                            telegramMessageId = old.telegramMessageId
                                        )
                                    )
                                    deletedTotal++
                                }
                            }
                        }

                        // Refresh folder stats
                        val latestInFolder = backupTrackedFileDao.getByTreeUri(folderConfig.treeUri)
                        val backedUpInFolder = latestInFolder.filter { it.status == BackupFileStatus.BACKED_UP.name }
                        backupFolderDao.upsert(
                            folderConfig.copy(
                                lastScanAt = System.currentTimeMillis(),
                                totalFilesDetected = latestInFolder.count { it.status != BackupFileStatus.LOCAL_DELETED.name },
                                backedUpFilesCount = backedUpInFolder.size,
                                totalBackedUpBytes = backedUpInFolder.sumOf { it.fileSize }
                            )
                        )
                    }

                    if (enabledPresets.isNotEmpty()) {
                        val presetOutcome = scanEnabledPresetsInternal(
                            channelId = channelId,
                            enabledPresets = enabledPresets,
                            linkedSafByPreset = linkedSafByPreset,
                            excludePatternsRaw = refreshedSettings.backupExcludePatterns,
                            allowVideoUpload = forceScanEvenIfDisabled ||
                                refreshedSettings.autoBackupEnabled ||
                                refreshedSettings.autoVideoBackupEnabled,
                            allowOtherUpload = forceScanEvenIfDisabled ||
                                refreshedSettings.autoBackupEnabled
                        )
                        discoveredTotal += presetOutcome.discoveredCount
                        skippedDuplicates += presetOutcome.skippedDuplicates
                        modifiedQueued += presetOutcome.modifiedQueued
                        queuedIds.addAll(presetOutcome.queuedIds)
                        if (presetOutcome.hierarchyCreated) hierarchyCreated = true
                    }

                    if (selectedMediaBuckets.isNotEmpty()) {
                        val mediaOutcome = scanSelectedMediaBucketsInternal(
                            channelId = channelId,
                            selectedBuckets = selectedMediaBuckets,
                            autoBackupImages = forceScanEvenIfDisabled || refreshedSettings.autoBackupEnabled,
                            autoBackupVideos = forceScanEvenIfDisabled ||
                                refreshedSettings.autoBackupEnabled ||
                                refreshedSettings.autoVideoBackupEnabled,
                            excludePatternsRaw = refreshedSettings.backupExcludePatterns
                        )
                        discoveredTotal += mediaOutcome.discoveredCount
                        skippedDuplicates += mediaOutcome.skippedDuplicates
                        modifiedQueued += mediaOutcome.modifiedQueued
                        queuedIds.addAll(mediaOutcome.queuedIds)
                        if (mediaOutcome.hierarchyCreated) hierarchyCreated = true
                    }

                    if (hierarchyCreated) {
                        storageRepository.publishCloudIndexToTelegram()
                    }

                    if (queuedIds.isNotEmpty() || renamedTotal > 0 || deletedTotal > 0) {
                        backupHistoryDao.insert(
                            BackupHistoryEntity(
                                historyId = UUID.randomUUID().toString(),
                                eventType = BackupEventType.SCAN_COMPLETED.name,
                                fileName = "${folders.size} folder(s)",
                                relativePath = "Folder Scan",
                                status = "INFO",
                                detail = "Detected $discoveredTotal • Queued ${queuedIds.size} • Renamed $renamedTotal • Removed locally $deletedTotal"
                            )
                        )
                    }
                } finally {
                    _scanProgress.value = BackupScanProgress(
                        isScanning = false,
                        filesDiscovered = discoveredTotal,
                        newlyQueuedCount = queuedIds.size,
                        modifiedQueuedCount = modifiedQueued,
                        renamedCount = renamedTotal,
                        deletedCount = deletedTotal
                    )
                }

                EnqueueResult(
                    uploadedCount = queuedIds.size,
                    duplicateSkippedCount = skippedDuplicates,
                    queuedIds = queuedIds
                )
            }
        }

    /**
     * Traverses nested SAF subdirectories using single-IPC ContentResolver queries against
     * [DocumentsContract.buildChildDocumentsUriUsingTree], falling back to DocumentFile if needed.
     */
    private fun collectAllFilesFastRecursive(
        treeUri: Uri,
        rootDoc: DocumentFile,
        treeUriStr: String,
        rootSegments: List<String>,
        excludePatternsRaw: String,
        out: MutableList<ScannedSafFile>
    ): Boolean {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId == null) {
            collectAllFilesWithDocumentFile(rootDoc, treeUriStr, rootSegments, excludePatternsRaw, out)
            return true
        }

        val queue = ArrayDeque<Pair<String, List<String>>>()
        queue.add(rootDocId to rootSegments)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        var anyQuerySuccess = false
        while (queue.isNotEmpty()) {
            val (docId, currentSegments) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val queryOk = runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    anyQuerySuccess = true
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (cursor.moveToNext()) {
                        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val childName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: continue
                        val rawMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        val fileSize = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L

                        val childPath = (currentSegments + childName).joinToString("/")
                        val isDir = rawMime == DocumentsContract.Document.MIME_TYPE_DIR
                        val detectedMime = if (isDir) "" else resolveAccurateMimeType(childName, rawMime)
                        if (BackupDiffEngine.shouldExcludeFromScan(
                                relativePath = childPath,
                                fileName = childName,
                                mimeType = detectedMime,
                                fileSize = if (isDir) 1L else fileSize,
                                excludePatternsRaw = excludePatternsRaw
                            )
                        ) {
                            continue
                        }

                        if (isDir) {
                            queue.add(childId to (currentSegments + childName))
                        } else {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            out.add(
                                ScannedSafFile(
                                    sourceUri = fileUri.toString(),
                                    treeUri = treeUriStr,
                                    relativePath = childPath,
                                    directorySegments = currentSegments,
                                    fileName = childName,
                                    mimeType = detectedMime,
                                    fileSize = fileSize,
                                    lastModified = lastMod
                                )
                            )
                        }
                    }
                }
            }.isSuccess

            if (!queryOk && !anyQuerySuccess) {
                out.clear()
                collectAllFilesWithDocumentFile(rootDoc, treeUriStr, rootSegments, excludePatternsRaw, out)
                return true
            }
        }
        return true
    }

    private fun collectAllFilesWithDocumentFile(
        dir: DocumentFile,
        treeUri: String,
        currentSegments: List<String>,
        excludePatternsRaw: String,
        out: MutableList<ScannedSafFile>
    ) {
        if (!dir.canRead()) return
        val children = runCatching { dir.listFiles() }.getOrElse { emptyArray() }
        for (child in children) {
            val childName = child.name ?: continue
            val childPath = (currentSegments + childName).joinToString("/")
            val isDir = child.isDirectory
            val detectedMime = if (isDir) "" else resolveAccurateMimeType(childName, child.type)
            val fileSize = if (isDir) 1L else child.length()
            if (BackupDiffEngine.shouldExcludeFromScan(
                    relativePath = childPath,
                    fileName = childName,
                    mimeType = detectedMime,
                    fileSize = fileSize,
                    excludePatternsRaw = excludePatternsRaw
                )
            ) {
                continue
            }
            if (isDir) {
                collectAllFilesWithDocumentFile(
                    dir = child,
                    treeUri = treeUri,
                    currentSegments = currentSegments + childName,
                    excludePatternsRaw = excludePatternsRaw,
                    out = out
                )
            } else if (child.isFile) {
                out.add(
                    ScannedSafFile(
                        sourceUri = child.uri.toString(),
                        treeUri = treeUri,
                        relativePath = childPath,
                        directorySegments = currentSegments,
                        fileName = childName,
                        mimeType = detectedMime,
                        fileSize = fileSize,
                        lastModified = child.lastModified()
                    )
                )
            }
        }
    }

    private fun resolveFolderDisplayName(docName: String?, treeUri: Uri): String {
        val cleaned = (docName ?: treeUri.lastPathSegment ?: "Folder")
            .substringAfterLast(':')
            .substringAfterLast('/')
            .trim()
        return cleaned.ifBlank { "Backup Folder" }
    }

    private fun resolveAccurateMimeType(fileName: String, providerMime: String?): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val extMime = when (ext) {
            "jpg", "jpeg", "jpe" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            "tif", "tiff" -> "image/tiff"
            "dng" -> "image/x-adobe-dng"
            "raw", "arw", "cr2", "cr3", "nef", "orf", "rw2", "srw" -> "image/x-raw-$ext"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "avi" -> "video/x-msvideo"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
        return when {
            !extMime.isNullOrBlank() && (providerMime.isNullOrBlank() || providerMime == "application/octet-stream") -> extMime
            !providerMime.isNullOrBlank() -> providerMime
            !extMime.isNullOrBlank() -> extMime
            else -> "application/octet-stream"
        }
    }

    private data class MediaBucketScanOutcome(
        val discoveredCount: Int,
        val skippedDuplicates: Int,
        val modifiedQueued: Int,
        val queuedIds: List<String>,
        val hierarchyCreated: Boolean
    )

    private suspend fun scanSelectedMediaBucketsInternal(
        channelId: Long,
        selectedBuckets: Set<String>,
        autoBackupImages: Boolean,
        autoBackupVideos: Boolean,
        excludePatternsRaw: String
    ): MediaBucketScanOutcome {
        if (!GalleryPermissionHelper.hasAnyMediaAccess(GalleryPermissionHelper.checkPermissionState(context))) {
            return MediaBucketScanOutcome(0, 0, 0, emptyList(), false)
        }
        if (deviceMediaRepository.mediaItems.value.isEmpty()) {
            deviceMediaRepository.refresh()
        }
        val selectedItems = deviceMediaRepository.mediaItems.value.filter { it.bucketId in selectedBuckets }
        if (selectedItems.isEmpty()) {
            return MediaBucketScanOutcome(0, 0, 0, emptyList(), false)
        }

        val queuedIds = mutableListOf<String>()
        var skippedDuplicates = 0
        var modifiedQueued = 0
        var hierarchyCreated = false
        var discovered = 0

        val byBucket = selectedItems.groupBy { it.bucketId }
        for ((bucketId, items) in byBucket) {
            val syntheticTreeUri = "$MEDIASTORE_TREE_PREFIX$bucketId"
            val bucketName = items.firstOrNull()?.bucketName?.ifBlank { "Media" } ?: "Media"
            _scanProgress.value = _scanProgress.value.copy(
                currentFolderName = bucketName
            )
            val scanned = items.mapNotNull { item ->
                if (item.isVideo && !autoBackupVideos) return@mapNotNull null
                if (!item.isVideo && !autoBackupImages) return@mapNotNull null
                val relPath = "$bucketName/${item.displayName}"
                if (BackupDiffEngine.shouldExcludeFromScan(
                        relativePath = relPath,
                        fileName = item.displayName,
                        mimeType = item.mimeType,
                        fileSize = item.sizeBytes,
                        excludePatternsRaw = excludePatternsRaw
                    )
                ) {
                    return@mapNotNull null
                }
                ScannedSafFile(
                    sourceUri = item.contentUriString,
                    treeUri = syntheticTreeUri,
                    relativePath = relPath,
                    directorySegments = listOf(bucketName),
                    fileName = item.displayName,
                    mimeType = item.mimeType,
                    fileSize = item.sizeBytes,
                    lastModified = item.dateModifiedSec * 1000L
                )
            }
            discovered += scanned.size

            val existingTracked = backupTrackedFileDao.getByTreeUri(syntheticTreeUri)
            val diffActions = BackupDiffEngine.computeDiff(
                scannedFiles = scanned,
                existingTracked = existingTracked,
                computeSha256 = { sf ->
                    _scanProgress.value = _scanProgress.value.copy(
                        currentFileName = sf.fileName,
                        filesDiscovered = discovered
                    )
                    runCatching {
                        context.contentResolver.openInputStream(Uri.parse(sf.sourceUri))?.use { stream ->
                            HashUtils.sha256(stream)
                        }
                    }.getOrNull()
                }
            )

            for (action in diffActions) {
                when (action) {
                    is BackupDiffAction.NewFile -> {
                        val sf = action.scanned
                        if (CloudHiddenFilter.isBlankImageUri(
                                contentResolver = context.contentResolver,
                                uri = Uri.parse(sf.sourceUri),
                                mimeType = sf.mimeType,
                                fileName = sf.fileName,
                                fileSize = sf.fileSize
                            )
                        ) continue

                        val targetFolder = storageRepository.ensureFolderHierarchy(
                            sf.directorySegments,
                            publishToCloud = false
                        )
                        hierarchyCreated = true

                        val channelShaMatch = if (action.sha256.isNotBlank()) {
                            cloudFileDao.findBackedUpBySha256AndRelativePath(channelId, action.sha256, sf.relativePath)
                                ?: cloudFileDao.findBackedUpBySha256(channelId, action.sha256)
                        } else null

                        if (channelShaMatch != null) {
                            skippedDuplicates++
                            backupTrackedFileDao.upsert(
                                BackupTrackedFileEntity(
                                    sourceUri = sf.sourceUri,
                                    treeUri = syntheticTreeUri,
                                    relativePath = sf.relativePath,
                                    fileName = sf.fileName,
                                    mimeType = sf.mimeType,
                                    fileSize = sf.fileSize,
                                    lastModified = sf.lastModified,
                                    sha256Hash = action.sha256,
                                    folderId = targetFolder?.folderId ?: channelShaMatch.folderId,
                                    cloudFileInternalId = channelShaMatch.internalId,
                                    telegramMessageId = channelShaMatch.telegramMessageId,
                                    telegramFileId = channelShaMatch.telegramFileId,
                                    pendingUploadId = null,
                                    status = BackupFileStatus.BACKED_UP.name
                                )
                            )
                        } else {
                            val existingPending = pendingUploadDao.findBySourceUri(sf.sourceUri)
                                ?: action.sha256.takeIf { it.isNotBlank() }?.let { pendingUploadDao.findBySha256(it) }
                            val uploadId = existingPending?.uploadId ?: UUID.randomUUID().toString()
                            if (existingPending == null) {
                                pendingUploadDao.upsert(
                                    PendingUploadEntity(
                                        uploadId = uploadId,
                                        sourceUri = sf.sourceUri,
                                        stagedFilePath = "",
                                        thumbnailPath = null,
                                        originalFilename = sf.fileName,
                                        mimeType = sf.mimeType,
                                        fileSize = sf.fileSize,
                                        sha256Hash = action.sha256,
                                        folderId = targetFolder?.folderId,
                                        relativePath = sf.relativePath,
                                        albumId = null,
                                        status = SyncStatus.PENDING.name
                                    )
                                )
                                queuedIds.add(uploadId)
                            }
                            backupTrackedFileDao.upsert(
                                BackupTrackedFileEntity(
                                    sourceUri = sf.sourceUri,
                                    treeUri = syntheticTreeUri,
                                    relativePath = sf.relativePath,
                                    fileName = sf.fileName,
                                    mimeType = sf.mimeType,
                                    fileSize = sf.fileSize,
                                    lastModified = sf.lastModified,
                                    sha256Hash = action.sha256,
                                    folderId = targetFolder?.folderId,
                                    pendingUploadId = uploadId,
                                    status = BackupFileStatus.QUEUED.name
                                )
                            )
                        }
                    }

                    is BackupDiffAction.ModifiedFile -> {
                        val sf = action.scanned
                        val targetFolder = storageRepository.ensureFolderHierarchy(
                            sf.directorySegments,
                            publishToCloud = false
                        )
                        hierarchyCreated = true
                        val existingPending = action.existing.pendingUploadId?.let { pendingUploadDao.findById(it) }
                        val uploadId = existingPending?.uploadId ?: UUID.randomUUID().toString()
                        pendingUploadDao.upsert(
                            PendingUploadEntity(
                                uploadId = uploadId,
                                sourceUri = sf.sourceUri,
                                stagedFilePath = "",
                                thumbnailPath = null,
                                originalFilename = sf.fileName,
                                mimeType = sf.mimeType,
                                fileSize = sf.fileSize,
                                sha256Hash = action.newSha256,
                                folderId = targetFolder?.folderId,
                                relativePath = sf.relativePath,
                                albumId = null,
                                status = SyncStatus.PENDING.name
                            )
                        )
                        backupTrackedFileDao.upsert(
                            action.existing.copy(
                                relativePath = sf.relativePath,
                                fileName = sf.fileName,
                                mimeType = sf.mimeType,
                                fileSize = sf.fileSize,
                                lastModified = sf.lastModified,
                                sha256Hash = action.newSha256,
                                folderId = targetFolder?.folderId,
                                pendingUploadId = uploadId,
                                status = BackupFileStatus.MODIFIED.name,
                                lastError = null,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        modifiedQueued++
                        queuedIds.add(uploadId)
                    }

                    is BackupDiffAction.TimestampOnlyUpdate -> {
                        backupTrackedFileDao.upsert(
                            action.existing.copy(
                                lastModified = action.lastModified,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }

                    is BackupDiffAction.DeletedLocally -> {
                        action.existing.pendingUploadId?.let { pendingUploadDao.deleteById(it) }
                        backupTrackedFileDao.upsert(
                            action.existing.copy(
                                pendingUploadId = null,
                                status = BackupFileStatus.LOCAL_DELETED.name,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }

                    else -> Unit
                }
            }
        }

        return MediaBucketScanOutcome(
            discoveredCount = discovered,
            skippedDuplicates = skippedDuplicates,
            modifiedQueued = modifiedQueued,
            queuedIds = queuedIds,
            hierarchyCreated = hierarchyCreated
        )
    }

    private suspend fun scanEnabledPresetsInternal(
        channelId: Long,
        enabledPresets: Set<PresetBackupFolderId>,
        linkedSafByPreset: Map<PresetBackupFolderId, List<BackupFolderConfigEntity>>,
        excludePatternsRaw: String,
        allowVideoUpload: Boolean,
        allowOtherUpload: Boolean
    ): MediaBucketScanOutcome {
        val scannedByPreset = PresetBackupFolderScanner.scanAllPresetFiles(
            context = context,
            linkedSafFoldersByPreset = linkedSafByPreset,
            excludePatternsRaw = excludePatternsRaw,
            targetPresets = enabledPresets
        )

        val queuedIds = mutableListOf<String>()
        var skippedDuplicates = 0
        var modifiedQueued = 0
        var hierarchyCreated = false
        var discovered = 0

        for (preset in enabledPresets) {
            val rawScanned = scannedByPreset[preset].orEmpty()
            val scanned = rawScanned.filter { sf ->
                if (sf.mimeType.startsWith("video/", ignoreCase = true)) allowVideoUpload else allowOtherUpload
            }
            discovered += scanned.size

            _scanProgress.value = _scanProgress.value.copy(
                currentFolderName = preset.displayName,
                filesDiscovered = discovered
            )

            val existingTracked = backupTrackedFileDao.getByTreeUri(preset.syntheticTreeUri)
            val diffActions = BackupDiffEngine.computeDiff(
                scannedFiles = scanned,
                existingTracked = existingTracked,
                computeSha256 = { sf ->
                    _scanProgress.value = _scanProgress.value.copy(
                        currentFileName = sf.fileName,
                        filesDiscovered = discovered
                    )
                    runCatching {
                        context.contentResolver.openInputStream(Uri.parse(sf.sourceUri))?.use { stream ->
                            HashUtils.sha256(stream)
                        }
                    }.getOrNull()
                }
            )

            for (action in diffActions) {
                when (action) {
                    is BackupDiffAction.NewFile -> {
                        val sf = action.scanned
                        if (CloudHiddenFilter.isBlankImageUri(
                                contentResolver = context.contentResolver,
                                uri = Uri.parse(sf.sourceUri),
                                mimeType = sf.mimeType,
                                fileName = sf.fileName,
                                fileSize = sf.fileSize
                            )
                        ) {
                            continue
                        }

                        val targetFolder = storageRepository.ensureFolderHierarchy(
                            sf.directorySegments,
                            publishToCloud = false
                        )
                        hierarchyCreated = true

                        val exactMatch = if (action.sha256.isNotBlank()) {
                            cloudFileDao.findBackedUpBySha256AndRelativePath(
                                channelId = channelId,
                                sha256 = action.sha256,
                                relativePath = sf.relativePath
                            )
                        } else null
                        val channelShaMatch = exactMatch ?: if (action.sha256.isNotBlank()) {
                            cloudFileDao.findBackedUpBySha256(
                                channelId = channelId,
                                sha256 = action.sha256
                            )?.takeIf {
                                it.originalFilename.equals(sf.fileName, ignoreCase = true) ||
                                    it.relativePath.isNullOrBlank()
                            }
                        } else null

                        if (channelShaMatch != null) {
                            skippedDuplicates++
                            backupTrackedFileDao.upsert(
                                BackupTrackedFileEntity(
                                    sourceUri = sf.sourceUri,
                                    treeUri = preset.syntheticTreeUri,
                                    relativePath = sf.relativePath,
                                    fileName = sf.fileName,
                                    mimeType = sf.mimeType,
                                    fileSize = sf.fileSize,
                                    lastModified = sf.lastModified,
                                    sha256Hash = action.sha256,
                                    folderId = targetFolder?.folderId ?: channelShaMatch.folderId,
                                    cloudFileInternalId = channelShaMatch.internalId,
                                    telegramMessageId = channelShaMatch.telegramMessageId,
                                    telegramFileId = channelShaMatch.telegramFileId,
                                    pendingUploadId = null,
                                    status = BackupFileStatus.BACKED_UP.name
                                )
                            )
                        } else {
                            val existingPending = pendingUploadDao.findBySourceUri(sf.sourceUri)
                                ?: action.sha256.takeIf { it.isNotBlank() }?.let { pendingUploadDao.findBySha256(it) }
                            val uploadId = existingPending?.uploadId ?: UUID.randomUUID().toString()
                            if (existingPending == null) {
                                pendingUploadDao.upsert(
                                    PendingUploadEntity(
                                        uploadId = uploadId,
                                        sourceUri = sf.sourceUri,
                                        stagedFilePath = "",
                                        thumbnailPath = null,
                                        originalFilename = sf.fileName,
                                        mimeType = sf.mimeType,
                                        fileSize = sf.fileSize,
                                        sha256Hash = action.sha256,
                                        folderId = targetFolder?.folderId,
                                        relativePath = sf.relativePath,
                                        albumId = null,
                                        status = SyncStatus.PENDING.name
                                    )
                                )
                                queuedIds.add(uploadId)
                            } else {
                                skippedDuplicates++
                            }
                            backupTrackedFileDao.upsert(
                                BackupTrackedFileEntity(
                                    sourceUri = sf.sourceUri,
                                    treeUri = preset.syntheticTreeUri,
                                    relativePath = sf.relativePath,
                                    fileName = sf.fileName,
                                    mimeType = sf.mimeType,
                                    fileSize = sf.fileSize,
                                    lastModified = sf.lastModified,
                                    sha256Hash = action.sha256,
                                    folderId = targetFolder?.folderId,
                                    pendingUploadId = uploadId,
                                    status = BackupFileStatus.QUEUED.name
                                )
                            )
                        }
                    }

                    is BackupDiffAction.ModifiedFile -> {
                        val sf = action.scanned
                        val targetFolder = storageRepository.ensureFolderHierarchy(
                            sf.directorySegments,
                            publishToCloud = false
                        )
                        hierarchyCreated = true
                        val existingPending = action.existing.pendingUploadId?.let { pendingUploadDao.findById(it) }
                        val uploadId = existingPending?.uploadId ?: UUID.randomUUID().toString()
                        pendingUploadDao.upsert(
                            PendingUploadEntity(
                                uploadId = uploadId,
                                sourceUri = sf.sourceUri,
                                stagedFilePath = "",
                                thumbnailPath = null,
                                originalFilename = sf.fileName,
                                mimeType = sf.mimeType,
                                fileSize = sf.fileSize,
                                sha256Hash = action.newSha256,
                                folderId = targetFolder?.folderId,
                                relativePath = sf.relativePath,
                                albumId = null,
                                status = SyncStatus.PENDING.name
                            )
                        )
                        backupTrackedFileDao.upsert(
                            action.existing.copy(
                                relativePath = sf.relativePath,
                                fileName = sf.fileName,
                                mimeType = sf.mimeType,
                                fileSize = sf.fileSize,
                                lastModified = sf.lastModified,
                                sha256Hash = action.newSha256,
                                folderId = targetFolder?.folderId,
                                pendingUploadId = uploadId,
                                status = BackupFileStatus.MODIFIED.name,
                                lastError = null,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        modifiedQueued++
                        queuedIds.add(uploadId)
                    }

                    is BackupDiffAction.RenamedOrMovedFile -> {
                        val sf = action.scanned
                        val old = action.oldTracked
                        val newFolder = storageRepository.ensureFolderHierarchy(
                            sf.directorySegments,
                            publishToCloud = false
                        )
                        hierarchyCreated = true

                        val cloudId = old.cloudFileInternalId
                        if (cloudId != null) {
                            val cloudEntity = cloudFileDao.getFileById(cloudId)
                            if (cloudEntity != null) {
                                val updatedCloud = cloudEntity.copy(
                                    originalFilename = sf.fileName,
                                    folderId = newFolder?.folderId,
                                    relativePath = sf.relativePath
                                )
                                cloudFileDao.upsert(updatedCloud)
                                storageRepository.syncFileCaptionToTelegram(updatedCloud)
                            }
                        }

                        if (old.sourceUri != sf.sourceUri) {
                            backupTrackedFileDao.deleteBySourceUri(old.sourceUri)
                        }
                        backupTrackedFileDao.upsert(
                            old.copy(
                                sourceUri = sf.sourceUri,
                                treeUri = preset.syntheticTreeUri,
                                relativePath = sf.relativePath,
                                fileName = sf.fileName,
                                lastModified = sf.lastModified,
                                folderId = newFolder?.folderId,
                                status = BackupFileStatus.BACKED_UP.name,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }

                    is BackupDiffAction.TimestampOnlyUpdate -> {
                        backupTrackedFileDao.upsert(
                            action.existing.copy(
                                lastModified = action.lastModified,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }

                    is BackupDiffAction.DeletedLocally -> {
                        action.existing.pendingUploadId?.let { pendingUploadDao.deleteById(it) }
                        backupTrackedFileDao.upsert(
                            action.existing.copy(
                                pendingUploadId = null,
                                status = BackupFileStatus.LOCAL_DELETED.name,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }

                    else -> Unit
                }
            }
        }

        return MediaBucketScanOutcome(
            discoveredCount = discovered,
            skippedDuplicates = skippedDuplicates,
            modifiedQueued = modifiedQueued,
            queuedIds = queuedIds,
            hierarchyCreated = hierarchyCreated
        )
    }

    suspend fun freeSpaceSafLocalCopies(candidates: List<FreeSpaceCandidate.SafDocument>): Pair<Int, Long> =
        FreeSpaceCalculator.deleteSafLocalCopiesOnly(
            context = context,
            candidates = candidates,
            backupTrackedFileDao = backupTrackedFileDao,
            backupHistoryDao = backupHistoryDao
        )

    companion object {
        const val MEDIASTORE_TREE_PREFIX = "mediastore://"

        fun checkRestrictedSafDocumentId(docId: String?): String? {
            if (docId.isNullOrBlank()) return null
            val normalized = docId.trim().trimEnd('/').lowercase()
            if (normalized == "primary" || normalized == "primary:" || normalized == "home:" || normalized == "home") {
                return "Android restricts access to the root storage folder. Choose a subfolder such as DCIM, Pictures, or Documents."
            }
            val subPath = normalized.substringAfter(':', "")
            val disallowed = listOf(
                "android/data",
                "android/obb",
                "android/sandbox",
                "download",
                "downloads"
            )
            // Note: "download"/"downloads" root is restricted on some Android 11+ builds via SAF if exact match, while subpaths work.
            if (subPath == "android" || subPath.startsWith("android/data") ||
                subPath.startsWith("android/obb") || subPath.startsWith("android/sandbox")
            ) {
                return "Android does not allow access to $subPath. Please select another folder."
            }
            return null
        }
    }
}
