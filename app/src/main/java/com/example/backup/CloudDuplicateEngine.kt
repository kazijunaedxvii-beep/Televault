package com.example.backup

import android.content.Context
import android.os.StatFs
import com.example.core.prefs.AppSettingsRepository
import com.example.database.CloudDuplicateCheckpointDao
import com.example.database.CloudDuplicateDeleteLogDao
import com.example.database.CloudDuplicateScanCheckpointEntity
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.CloudFileFingerprintDao
import com.example.database.CloudFileFingerprintEntity
import com.example.database.DuplicateIndexStatus
import com.example.database.FingerprintStatus
import com.example.storage.StorageRepository
import com.example.telegram.TdLibRateLimitParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Enterprise-grade, zero-full-res-download Cloud Duplicate Detection & Safe Cleanup Engine.
 *
 * Architecture guarantees:
 * 1. Never loads full-resolution cloud images during normal scanning (lightweight thumbnails fetched
 *    into bounded memory bytes, hashed, and immediately discarded — zero persistent scan media cache).
 * 2. Cursor-paginates Room metadata in bounded batches (500 rows) + flushes index batches cleanly.
 * 3. Bounded concurrency (Semaphore(4)) + rate-limit exponential backoff for Telegram flood waits.
 * 4. Persists scan checkpoints in Room for crash/restart/pause-resume recovery.
 * 5. Single-scan Mutex prevents overlapping scans.
 * 6. Streaming SHA-256 verification runs ONLY when explicitly opted in via
 *    `allowFullFileExactVerification = true` AND strictly for size-collision candidates lacking a
 *    verified 64-char SHA-256 hash.
 * 7. Never auto-selects or auto-deletes any cloud files.
 */
@Singleton
class CloudDuplicateEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cloudFileDao: CloudFileDao,
    private val fingerprintDao: CloudFileFingerprintDao,
    private val checkpointDao: CloudDuplicateCheckpointDao,
    private val deleteLogDao: CloudDuplicateDeleteLogDao,
    private val storageRepository: StorageRepository,
    private val settingsRepository: AppSettingsRepository
) {
    private val _scanState = MutableStateFlow(CloudDuplicateScanState())
    val scanState: StateFlow<CloudDuplicateScanState> = _scanState.asStateFlow()

    private val scanMutex = Mutex()
    private val tempScanDir by lazy { File(context.cacheDir, "duplicate_scan_tmp").apply { mkdirs() } }

    @Volatile
    private var pausedRequested: Boolean = false

    @Volatile
    private var cancelledRequested: Boolean = false

    private var activeJob: Job? = null

    init {
        storageRepository.attachedFingerprintDao = fingerprintDao
        storageRepository.attachedCheckpointDao = checkpointDao
        storageRepository.attachedDeleteLogDao = deleteLogDao
    }

    fun refreshWifiPreference(wifiOnly: Boolean) {
        _scanState.update { it.copy(wifiOnly = wifiOnly) }
    }

    fun pause() {
        pausedRequested = true
        _scanState.update {
            if (it.phase == CloudDuplicateScanPhase.SCANNING) {
                it.copy(
                    phase = CloudDuplicateScanPhase.PAUSED,
                    scanStage = CloudDuplicateScanStage.PAUSED,
                    stageLabel = "Paused — checkpoint saved"
                )
            } else it
        }
    }

    fun resumeFlag() {
        pausedRequested = false
        cancelledRequested = false
    }

    fun cancel() {
        cancelledRequested = true
        pausedRequested = false
        activeJob?.cancel()
        cleanupTempDir()
        _scanState.update {
            it.copy(
                phase = CloudDuplicateScanPhase.CANCELLED,
                scanStage = CloudDuplicateScanStage.IDLE,
                currentFileName = "",
                stageLabel = "Scan cancelled"
            )
        }
    }

    fun keepCopyInGroup(groupId: String, internalId: String) {
        _scanState.update { current ->
            val nextOverrides = current.keptOverridesByGroupId.toMutableMap()
            nextOverrides[groupId] = internalId
            // Never allow the user-chosen keep copy to remain selected for deletion
            val nextSelected = current.selectedIds - internalId
            current.copy(
                keptOverridesByGroupId = nextOverrides,
                selectedIds = nextSelected
            )
        }
    }

    fun selectAllDuplicatesInGroup(groupId: String) {
        _scanState.update { current ->
            val group = (current.exactGroups + current.similarGroups).firstOrNull { it.groupId == groupId }
                ?: return@update current
            val keepId = current.keptOverridesByGroupId[groupId]
            val groupExtras = CloudDuplicateLogic.selectGroupDuplicatesKeepingCopy(group, keepId)
            val nextSelected = current.selectedIds.toMutableSet()
            nextSelected.addAll(groupExtras)
            // Guarantee kept copy is never selected
            val resolvedKeep = keepId?.takeIf { id -> group.items.any { it.internalId == id } }
                ?: group.items.firstOrNull()?.internalId
            if (resolvedKeep != null) nextSelected.remove(resolvedKeep)
            current.copy(selectedIds = nextSelected)
        }
    }

    fun deselectAllInGroup(groupId: String) {
        _scanState.update { current ->
            val group = (current.exactGroups + current.similarGroups).firstOrNull { it.groupId == groupId }
                ?: return@update current
            val groupIds = group.items.map { it.internalId }.toSet()
            current.copy(selectedIds = current.selectedIds - groupIds)
        }
    }

    fun toggleSelection(internalId: String) {
        _scanState.update { current ->
            val next = current.selectedIds.toMutableSet()
            if (internalId in next) {
                next.remove(internalId)
            } else {
                // Prevent selecting the last remaining copy of any group
                val wouldEmptyGroup = (current.exactGroups + current.similarGroups).any { g ->
                    g.items.any { it.internalId == internalId } &&
                        g.items.count { it.internalId !in next } <= 1
                }
                if (!wouldEmptyGroup) next.add(internalId)
            }
            current.copy(selectedIds = next)
        }
    }

    fun selectAllExactExtrasKeepBest() {
        _scanState.update { current ->
            // STRICT RULE: Never pre-select HIGH_CONFIDENCE_VISUAL or POSSIBLE_SIMILAR files
            current.copy(
                selectedIds = CloudDuplicateLogic.selectExactExtrasKeepBest(
                    exactGroups = current.exactGroups,
                    keptOverridesByGroupId = current.keptOverridesByGroupId
                )
            )
        }
    }

    fun clearSelection() {
        _scanState.update { it.copy(selectedIds = emptySet()) }
    }

    fun dismissDeleteSummary() {
        _scanState.update { it.copy(lastDeleteSummary = null) }
    }

    fun markWaitingForWifi() {
        _scanState.update { current ->
            if (current.phase == CloudDuplicateScanPhase.SCANNING) current
            else current.copy(
                phase = CloudDuplicateScanPhase.WAITING_FOR_WIFI,
                scanStage = CloudDuplicateScanStage.IDLE,
                stageLabel = "Waiting for Wi-Fi connection"
            )
        }
    }

    suspend fun loadLastStatus(channelId: Long) = withContext(Dispatchers.IO) {
        val cp = checkpointDao.getForChannel(channelId) ?: return@withContext
        val channelSafety = storageRepository.inspectDuplicateChannelSafety(channelId).getOrNull()
        val snapshot = _scanState.value
        val shouldRestoreCompleted = cp.phase == CloudDuplicateScanPhase.COMPLETED.name &&
            snapshot.phase != CloudDuplicateScanPhase.SCANNING &&
            (snapshot.phase == CloudDuplicateScanPhase.IDLE ||
                (cp.lastScanCompletedAt > 0L && snapshot.lastCompletedAt != cp.lastScanCompletedAt))
        val shouldRestorePaused = cp.phase == CloudDuplicateScanPhase.PAUSED.name &&
            snapshot.phase == CloudDuplicateScanPhase.IDLE

        val restoredExact: List<CloudDuplicateGroup>?
        val restoredSimilar: List<CloudDuplicateGroup>?
        val restoredTotalCount: Int
        if (shouldRestoreCompleted) {
            val allActive = cloudFileDao.getBackedUpFilesForChannel(channelId)
            val cachedMap = fingerprintDao.getAllForChannel(channelId).associateBy { it.internalId }
            val exact = CloudDuplicateLogic.buildExactGroups(allActive, cachedMap, channelId)
            val similar = CloudDuplicateLogic.buildSimilarGroups(allActive, cachedMap, exact, channelId)
            restoredExact = exact
            restoredSimilar = similar
            restoredTotalCount = CloudDuplicateLogic.toLogicalEntries(allActive, channelId).size
                .takeIf { it > 0 } ?: cp.totalCloudFiles
        } else {
            restoredExact = null
            restoredSimilar = null
            restoredTotalCount = cp.totalCloudFiles
        }

        _scanState.update { current ->
            if (current.phase == CloudDuplicateScanPhase.SCANNING) return@update current
            val nextPhase = when {
                restoredExact != null -> CloudDuplicateScanPhase.COMPLETED
                shouldRestorePaused -> CloudDuplicateScanPhase.PAUSED
                else -> current.phase
            }
            val nextStage = when {
                restoredExact != null -> CloudDuplicateScanStage.COMPLETED
                shouldRestorePaused -> CloudDuplicateScanStage.PAUSED
                else -> current.scanStage
            }
            val nextTotal = when {
                restoredExact != null -> restoredTotalCount
                shouldRestorePaused -> cp.totalCloudFiles
                else -> current.totalCount
            }
            val nextScanned = when {
                restoredExact != null && restoredTotalCount > 0 -> cp.scannedCount.coerceIn(0, restoredTotalCount)
                restoredExact != null -> cp.scannedCount
                shouldRestorePaused -> cp.scannedCount
                else -> cp.scannedCount
            }
            val nextLabel = when {
                restoredExact != null -> "Scan complete in ${formatDuration(cp.lastScanDurationMs)}"
                shouldRestorePaused -> "Paused at ${cp.scannedCount} of ${cp.totalCloudFiles}"
                else -> current.stageLabel
            }
            current.copy(
                phase = nextPhase,
                scanStage = nextStage,
                stageProgress = when {
                    restoredExact != null -> 1f
                    shouldRestorePaused && cp.totalCloudFiles > 0 ->
                        (cp.scannedCount.toFloat() / cp.totalCloudFiles.toFloat()).coerceIn(0f, 1f)
                    else -> current.stageProgress
                },
                totalCount = nextTotal,
                totalCloudFiles = cp.totalCloudFiles,
                totalCloudPhotos = cp.totalCloudPhotos,
                totalIndexedCount = cp.totalIndexed,
                scannedCount = nextScanned,
                bytesDownloadedForScan = cp.downloadedBytes,
                scanDurationMs = cp.lastScanDurationMs,
                stageLabel = nextLabel,
                exactGroups = restoredExact ?: current.exactGroups,
                similarGroups = restoredSimilar ?: current.similarGroups,
                lastCompletedAt = cp.lastScanCompletedAt,
                isSharedChannel = channelSafety?.let { it.memberCount > 1 || !it.isPrivate } ?: current.isSharedChannel,
                canDeleteInChannel = channelSafety?.permissions?.canDeleteMessages ?: current.canDeleteInChannel,
                sharedChannelWarning = channelSafety?.takeIf { it.memberCount > 1 || !it.isPrivate }?.let {
                    "Shared channel (${it.memberCount} members): deleting messages removes them for all members."
                }
            )
        }
    }

    suspend fun clearFingerprintsForChannel(channelId: Long) = withContext(Dispatchers.IO) {
        fingerprintDao.deleteForChannel(channelId)
        checkpointDao.deleteForChannel(channelId)
        cleanupTempDir()
        _scanState.value = CloudDuplicateScanState(
            wifiOnly = settingsRepository.getSnapshot().duplicateScanWifiOnly
        )
    }

    suspend fun scanCloudDuplicates(
        channelId: Long,
        batchSize: Int = 100,
        pageSize: Int = 500,
        concurrency: Int = 4,
        allowFullFileExactVerification: Boolean = false
    ): Result<CloudDuplicateScanState> = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) {
            return@withContext Result.success(_scanState.value)
        }
        activeJob = currentCoroutineContext()[Job]
        pausedRequested = false
        cancelledRequested = false
        val startedAtMs = System.currentTimeMillis()
        val settings = settingsRepository.getSnapshot()
        settingsRepository.setDuplicateScanPaused(false)

        // Inspect channel safety permissions up front for honest UI warnings
        val channelInfo = storageRepository.inspectDuplicateChannelSafety(channelId).getOrNull()
        val isSharedChannel = channelInfo != null && (channelInfo.memberCount > 1 || !channelInfo.isPrivate)
        val canDelete = channelInfo?.permissions?.canDeleteMessages ?: true
        val sharedWarning = if (isSharedChannel) {
            "Shared channel (${channelInfo!!.memberCount} members): deleting messages removes them for all members."
        } else null

        try {
            // ---- STAGE 1: Paged Cloud Metadata Retrieval ----
            _scanState.update {
                CloudDuplicateScanState(
                    phase = CloudDuplicateScanPhase.SCANNING,
                    scanStage = CloudDuplicateScanStage.METADATA_RETRIEVAL,
                    stageProgress = 0.05f,
                    stageLabel = "Loading cloud metadata index…",
                    wifiOnly = settings.duplicateScanWifiOnly,
                    isSharedChannel = isSharedChannel,
                    canDeleteInChannel = canDelete,
                    sharedChannelWarning = sharedWarning,
                    lastCompletedAt = settings.duplicateScanLastCompletedAt
                )
            }

            // SQL-level orphan cleanup (no full-library ID set allocated in RAM)
            fingerprintDao.deleteOrphansForChannel(channelId)

            val allBackedUp = ArrayList<CloudFileEntity>()
            var lastTs = Long.MAX_VALUE
            var lastMsgId = Long.MAX_VALUE
            var lastId = ""
            var pageIdx = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val page = if (pageIdx == 0) {
                    cloudFileDao.loadBackedUpFilesFirstPage(channelId, pageSize)
                } else {
                    cloudFileDao.loadBackedUpFilesAfterCursor(channelId, lastTs, lastMsgId, lastId, pageSize)
                }
                if (page.isEmpty()) break
                allBackedUp.addAll(page)
                val tail = page.last()
                lastTs = tail.uploadTimestamp
                lastMsgId = tail.telegramMessageId
                lastId = tail.internalId
                pageIdx++
                if (pageIdx % 4 == 0) {
                    _scanState.update {
                        it.copy(
                            totalCloudFiles = allBackedUp.size,
                            stageLabel = "Indexed ${allBackedUp.size} cloud records…"
                        )
                    }
                }
                if (page.size < pageSize) break
            }

            val totalCloudPhotos = allBackedUp.count { it.isImage }
            val duplicateCandidateSizes = cloudFileDao.getDuplicateCandidateFileSizes(channelId).toHashSet()
            val logicalGroups = CloudDuplicateLogic.toLogicalEntries(allBackedUp, channelId)

            // ---- STAGE 2: Local Index Comparison (Paged) ----
            _scanState.update {
                it.copy(
                    scanStage = CloudDuplicateScanStage.INDEX_COMPARISON,
                    stageProgress = 0.25f,
                    totalCount = logicalGroups.size,
                    totalCloudFiles = allBackedUp.size,
                    totalCloudPhotos = totalCloudPhotos,
                    stageLabel = "Comparing local fingerprint index…"
                )
            }

            val cachedMap = HashMap<String, CloudFileFingerprintEntity>(min(allBackedUp.size, 16_384))
            var fpCursor = ""
            var fpPageIdx = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val fpPage = if (fpPageIdx == 0) {
                    fingerprintDao.loadPageFirst(channelId, pageSize)
                } else {
                    fingerprintDao.loadPageAfter(channelId, fpCursor, pageSize)
                }
                if (fpPage.isEmpty()) break
                for (fp in fpPage) cachedMap[fp.internalId] = fp
                fpCursor = fpPage.last().internalId
                fpPageIdx++
                if (fpPage.size < pageSize) break
            }

            var skippedCount = 0
            var exactPendingVerificationCount = 0
            val pendingWork = ArrayList<LogicalCloudFileGroup<CloudFileEntity>>()

            for (lg in logicalGroups) {
                val primary = lg.primaryItem
                val cached = cachedMap[primary.internalId]
                val sizeCollides = lg.totalSizeBytes > 0L && lg.totalSizeBytes in duplicateCandidateSizes
                val hasVerifiedSha = CloudDuplicateLogic.isVerifiedSha256Hex(cached?.sha256Hash.orEmpty()) ||
                    CloudDuplicateLogic.isVerifiedSha256Hex(primary.sha256Hash)
                val needsExactHash = sizeCollides && !hasVerifiedSha

                if (needsExactHash) {
                    exactPendingVerificationCount++
                }

                val mediaType = CloudDuplicateLogic.classifyMediaFilter(primary.mimeType, lg.baseFilename)
                val needsPhotoThumbHash = mediaType == CloudDuplicateMediaFilter.PHOTOS &&
                    !lg.isSplit &&
                    (cached?.photoPHash == null || cached.photoDHash == null || cached.photoNormHash == null)

                val fresh = CloudDuplicateLogic.isFingerprintFresh(primary, cached, lg.isSplit)
                val shouldQueue = !fresh || needsPhotoThumbHash || (allowFullFileExactVerification && needsExactHash)
                if (!shouldQueue) {
                    skippedCount++
                } else {
                    pendingWork.add(lg)
                }
            }

            // Show cached results immediately so the screen is responsive before network work
            val initialExact = CloudDuplicateLogic.buildExactGroups(allBackedUp, cachedMap, channelId)
            val initialSimilar = CloudDuplicateLogic.buildSimilarGroups(allBackedUp, cachedMap, initialExact, channelId)
            val initialIndexedCount = cachedMap.values.count {
                it.indexStatus == DuplicateIndexStatus.INDEXED_THUMBNAIL.name ||
                    it.indexStatus == DuplicateIndexStatus.VERIFIED_EXACT.name
            }

            _scanState.update {
                it.copy(
                    scanStage = if (pendingWork.isEmpty()) {
                        CloudDuplicateScanStage.DUPLICATE_GROUPING
                    } else if (allowFullFileExactVerification) {
                        CloudDuplicateScanStage.EXACT_HASH_VERIFICATION
                    } else {
                        CloudDuplicateScanStage.FINGERPRINT_VERIFICATION
                    },
                    stageProgress = if (pendingWork.isEmpty()) 0.9f else 0.0f,
                    scannedCount = skippedCount,
                    totalCount = logicalGroups.size,
                    totalIndexedCount = initialIndexedCount,
                    skippedCachedCount = skippedCount,
                    exactVerificationPendingCount = exactPendingVerificationCount,
                    exactGroups = initialExact,
                    similarGroups = initialSimilar,
                    selectedIds = emptySet(), // STRICT RULE: NEVER auto-select
                    stageLabel = if (pendingWork.isEmpty()) {
                        "Index up to date — grouping duplicates…"
                    } else {
                        "Checking ${pendingWork.size} unindexed cloud file(s)…"
                    }
                )
            }

            val downloadedCount = AtomicInteger(0)
            val bytesDownloaded = AtomicLong(0L)
            val fullResSkipped = AtomicInteger(0)
            val failedCount = AtomicInteger(0)
            val scannedSoFar = AtomicInteger(skippedCount)
            val safeConcurrency = concurrency.coerceIn(1, 6)
            val semaphore = Semaphore(safeConcurrency)

            // ---- STAGE 3: Thumbnail Fingerprint Verification (ZERO full-res downloads by default!) ----
            val chunkSize = batchSize.coerceIn(25, 250)
            val workChunks = pendingWork.chunked(chunkSize)

            for ((chunkIndex, chunk) in workChunks.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (cancelledRequested) {
                    persistCheckpoint(
                        channelId = channelId,
                        phase = CloudDuplicateScanPhase.CANCELLED.name,
                        totalCloudFiles = allBackedUp.size,
                        totalCloudPhotos = totalCloudPhotos,
                        totalIndexed = cachedMap.size,
                        scannedCount = scannedSoFar.get(),
                        downloadedBytes = bytesDownloaded.get(),
                        startedAtMs = startedAtMs,
                        completedAtMs = 0L
                    )
                    return@withContext Result.success(_scanState.value)
                }
                if (pausedRequested) {
                    settingsRepository.setDuplicateScanPaused(true)
                    persistCheckpoint(
                        channelId = channelId,
                        phase = CloudDuplicateScanPhase.PAUSED.name,
                        totalCloudFiles = allBackedUp.size,
                        totalCloudPhotos = totalCloudPhotos,
                        totalIndexed = cachedMap.size,
                        scannedCount = scannedSoFar.get(),
                        downloadedBytes = bytesDownloaded.get(),
                        startedAtMs = startedAtMs,
                        completedAtMs = 0L
                    )
                    _scanState.update {
                        it.copy(
                            phase = CloudDuplicateScanPhase.PAUSED,
                            scanStage = CloudDuplicateScanStage.PAUSED,
                            scannedCount = scannedSoFar.get(),
                            bytesDownloadedForScan = bytesDownloaded.get(),
                            fullResDownloadsSkippedCount = fullResSkipped.get(),
                            stageLabel = "Paused at ${scannedSoFar.get()} of ${logicalGroups.size}"
                        )
                    }
                    return@withContext Result.success(_scanState.value)
                }

                val results = coroutineScope {
                    chunk.map { logical ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                currentCoroutineContext().ensureActive()
                                val primary = logical.primaryItem
                                val cached = cachedMap[primary.internalId]
                                val mediaType = CloudDuplicateLogic.classifyMediaFilter(primary.mimeType, logical.baseFilename)
                                val sizeCollides = logical.totalSizeBytes > 0L && logical.totalSizeBytes in duplicateCandidateSizes
                                val needsExactHash = sizeCollides && (
                                    (logical.isSplit && !CloudDuplicateLogic.isVerifiedSha256Hex(cached?.sha256Hash.orEmpty())) ||
                                        (!logical.isSplit && !CloudDuplicateLogic.isVerifiedSha256Hex(primary.sha256Hash) &&
                                            !CloudDuplicateLogic.isVerifiedSha256Hex(cached?.sha256Hash.orEmpty()))
                                    )
                                try {
                                    val rawFp = if (logical.isSplit) {
                                        if (allowFullFileExactVerification && needsExactHash) {
                                            computeSplitFingerprint(logical, channelId) { b ->
                                                downloadedCount.incrementAndGet()
                                                bytesDownloaded.addAndGet(b)
                                            }
                                        } else {
                                            if (needsExactHash) fullResSkipped.incrementAndGet()
                                            buildMetadataOnlyFingerprint(primary, cached)
                                        }
                                    } else {
                                        computeSingleFileFingerprintSafe(
                                            entity = primary,
                                            mediaType = mediaType,
                                            existing = cached,
                                            allowFullFileExactVerification = allowFullFileExactVerification,
                                            needsExactHash = needsExactHash,
                                            onBytesDownloaded = { b, counted ->
                                                if (counted) downloadedCount.incrementAndGet()
                                                bytesDownloaded.addAndGet(b)
                                            },
                                            onFullResSkipped = { fullResSkipped.incrementAndGet() }
                                        )
                                    }
                                    CloudDuplicateLogic.populateIndexFields(rawFp, primary)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    failedCount.incrementAndGet()
                                    CloudDuplicateLogic.populateIndexFields(
                                        CloudFileFingerprintEntity(
                                            internalId = primary.internalId,
                                            telegramChannelId = channelId,
                                            fileSize = logical.totalSizeBytes,
                                            versionNumber = primary.versionNumber,
                                            sha256Hash = primary.sha256Hash,
                                            fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                                            status = FingerprintStatus.FAILED.name,
                                            errorMessage = t.message?.take(200) ?: "Failed to fingerprint file",
                                            updatedAt = System.currentTimeMillis()
                                        ),
                                        primary
                                    )
                                }
                            }
                        }
                    }.awaitAll()
                }

                // Batch persist into Room (single transaction per chunk!)
                fingerprintDao.upsertAll(results)
                for (fp in results) cachedMap[fp.internalId] = fp
                val processedNow = scannedSoFar.addAndGet(results.size)
                val progress = if (pendingWork.isEmpty()) 1f else ((chunkIndex + 1).toFloat() / workChunks.size.toFloat()).coerceIn(0f, 1f)

                persistCheckpoint(
                    channelId = channelId,
                    phase = CloudDuplicateScanPhase.SCANNING.name,
                    totalCloudFiles = allBackedUp.size,
                    totalCloudPhotos = totalCloudPhotos,
                    totalIndexed = cachedMap.values.count {
                        it.indexStatus == DuplicateIndexStatus.INDEXED_THUMBNAIL.name ||
                            it.indexStatus == DuplicateIndexStatus.VERIFIED_EXACT.name
                    },
                    scannedCount = processedNow,
                    downloadedBytes = bytesDownloaded.get(),
                    startedAtMs = startedAtMs,
                    completedAtMs = 0L
                )

                _scanState.update {
                    it.copy(
                        scannedCount = processedNow,
                        stageProgress = progress,
                        downloadedForHashCount = downloadedCount.get(),
                        bytesDownloadedForScan = bytesDownloaded.get(),
                        fullResDownloadsSkippedCount = fullResSkipped.get(),
                        failedFingerprintCount = failedCount.get(),
                        totalIndexedCount = cachedMap.values.count { fp ->
                            fp.indexStatus == DuplicateIndexStatus.INDEXED_THUMBNAIL.name ||
                                fp.indexStatus == DuplicateIndexStatus.VERIFIED_EXACT.name
                        },
                        currentFileName = chunk.lastOrNull()?.baseFilename.orEmpty(),
                        stageLabel = if (allowFullFileExactVerification) {
                            "Verifying SHA-256 ($processedNow/${logicalGroups.size})"
                        } else {
                            "Fingerprinting thumbnails ($processedNow/${logicalGroups.size})"
                        }
                    )
                }
            }

            cleanupTempDir()

            // ---- STAGE 4: O(N) Duplicate Grouping ----
            _scanState.update {
                it.copy(
                    scanStage = CloudDuplicateScanStage.DUPLICATE_GROUPING,
                    stageProgress = 0.9f,
                    stageLabel = "Grouping exact & visual duplicates…"
                )
            }

            val finalExact = CloudDuplicateLogic.buildExactGroups(allBackedUp, cachedMap, channelId)
            val finalSimilar = CloudDuplicateLogic.buildSimilarGroups(allBackedUp, cachedMap, finalExact, channelId)
            val completedAt = System.currentTimeMillis()
            val durationMs = (completedAt - startedAtMs).coerceAtLeast(0L)
            val finalIndexedCount = cachedMap.values.count {
                it.indexStatus == DuplicateIndexStatus.INDEXED_THUMBNAIL.name ||
                    it.indexStatus == DuplicateIndexStatus.VERIFIED_EXACT.name
            }

            // Recompute remaining legacy unverified same-size collisions
            val stillUnverifiedExactCount = logicalGroups.count { lg ->
                val sizeCollides = lg.totalSizeBytes > 0L && lg.totalSizeBytes in duplicateCandidateSizes
                if (!sizeCollides) return@count false
                val fp = cachedMap[lg.primaryItem.internalId]
                !(fp?.sha256Verified == true || CloudDuplicateLogic.isVerifiedSha256Hex(lg.primaryItem.sha256Hash))
            }

            settingsRepository.setDuplicateScanLastCompletedAt(completedAt)
            persistCheckpoint(
                channelId = channelId,
                phase = CloudDuplicateScanPhase.COMPLETED.name,
                totalCloudFiles = allBackedUp.size,
                totalCloudPhotos = totalCloudPhotos,
                totalIndexed = finalIndexedCount,
                scannedCount = scannedSoFar.get(),
                downloadedBytes = bytesDownloaded.get(),
                startedAtMs = startedAtMs,
                completedAtMs = completedAt
            )

            val finalState = CloudDuplicateScanState(
                phase = CloudDuplicateScanPhase.COMPLETED,
                scanStage = CloudDuplicateScanStage.COMPLETED,
                stageProgress = 1f,
                scannedCount = scannedSoFar.get(),
                totalCount = logicalGroups.size,
                totalCloudFiles = allBackedUp.size,
                totalCloudPhotos = totalCloudPhotos,
                totalIndexedCount = finalIndexedCount,
                skippedCachedCount = skippedCount,
                downloadedForHashCount = downloadedCount.get(),
                bytesDownloadedForScan = bytesDownloaded.get(),
                fullResDownloadsSkippedCount = fullResSkipped.get(),
                exactVerificationPendingCount = stillUnverifiedExactCount,
                failedFingerprintCount = failedCount.get(),
                scanDurationMs = durationMs,
                currentFileName = "",
                stageLabel = "Scan complete in ${formatDuration(durationMs)}",
                wifiOnly = settingsRepository.getSnapshot().duplicateScanWifiOnly,
                exactGroups = finalExact,
                similarGroups = finalSimilar,
                // STRICT RULE: Never pre-select any files automatically
                selectedIds = emptySet(),
                isSharedChannel = isSharedChannel,
                canDeleteInChannel = canDelete,
                sharedChannelWarning = sharedWarning,
                lastCompletedAt = completedAt
            )
            _scanState.value = finalState
            Result.success(finalState)
        } catch (e: CancellationException) {
            cleanupTempDir()
            _scanState.update {
                it.copy(
                    phase = if (pausedRequested) CloudDuplicateScanPhase.PAUSED else CloudDuplicateScanPhase.CANCELLED,
                    scanStage = if (pausedRequested) CloudDuplicateScanStage.PAUSED else CloudDuplicateScanStage.IDLE,
                    stageLabel = if (pausedRequested) "Paused — progress saved" else "Scan cancelled"
                )
            }
            throw e
        } catch (t: Throwable) {
            cleanupTempDir()
            persistCheckpoint(
                channelId = channelId,
                phase = CloudDuplicateScanPhase.ERROR.name,
                totalCloudFiles = _scanState.value.totalCloudFiles,
                totalCloudPhotos = _scanState.value.totalCloudPhotos,
                totalIndexed = _scanState.value.totalIndexedCount,
                scannedCount = _scanState.value.scannedCount,
                downloadedBytes = _scanState.value.bytesDownloadedForScan,
                startedAtMs = startedAtMs,
                completedAtMs = 0L,
                errorSummary = t.message?.take(250)
            )
            _scanState.update {
                it.copy(
                    phase = CloudDuplicateScanPhase.ERROR,
                    scanStage = CloudDuplicateScanStage.ERROR,
                    errorMessage = t.message ?: "Cloud duplicate scan failed",
                    stageLabel = "Scan paused due to error"
                )
            }
            Result.failure(t)
        } finally {
            activeJob = null
            scanMutex.unlock()
        }
    }

    private suspend fun persistCheckpoint(
        channelId: Long,
        phase: String,
        totalCloudFiles: Int,
        totalCloudPhotos: Int,
        totalIndexed: Int,
        scannedCount: Int,
        downloadedBytes: Long,
        startedAtMs: Long,
        completedAtMs: Long,
        errorSummary: String? = null
    ) {
        val now = System.currentTimeMillis()
        runCatching {
            checkpointDao.upsert(
                CloudDuplicateScanCheckpointEntity(
                    channelId = channelId,
                    phase = phase,
                    totalCloudFiles = totalCloudFiles,
                    totalCloudPhotos = totalCloudPhotos,
                    totalIndexed = totalIndexed,
                    scannedCount = scannedCount,
                    downloadedBytes = downloadedBytes,
                    lastScanDurationMs = if (completedAtMs > startedAtMs) completedAtMs - startedAtMs else (now - startedAtMs).coerceAtLeast(0L),
                    lastScanStartedAt = startedAtMs,
                    lastScanCompletedAt = completedAtMs,
                    errorSummary = errorSummary,
                    updatedAt = now
                )
            )
        }
    }

    private fun buildMetadataOnlyFingerprint(
        entity: CloudFileEntity,
        existing: CloudFileFingerprintEntity?
    ): CloudFileFingerprintEntity = CloudFileFingerprintEntity(
        internalId = entity.internalId,
        telegramChannelId = entity.telegramChannelId,
        fileSize = entity.fileSize,
        versionNumber = entity.versionNumber,
        sha256Hash = existing?.sha256Hash?.ifBlank { entity.sha256Hash } ?: entity.sha256Hash,
        photoPHash = existing?.photoPHash,
        photoDHash = existing?.photoDHash,
        photoNormHash = existing?.photoNormHash,
        photoAspectRatio = existing?.photoAspectRatio ?: 0f,
        photoWidth = existing?.photoWidth ?: entity.mediaWidth,
        photoHeight = existing?.photoHeight ?: entity.mediaHeight,
        videoDurationSec = existing?.videoDurationSec ?: entity.durationSeconds,
        videoFrameHashes = existing?.videoFrameHashes,
        audioChromaprint = existing?.audioChromaprint,
        audioDurationSec = existing?.audioDurationSec ?: entity.durationSeconds,
        docSimHash = existing?.docSimHash,
        docTokenSignature = existing?.docTokenSignature,
        docCharCount = existing?.docCharCount ?: 0,
        fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
        status = FingerprintStatus.OK.name,
        updatedAt = System.currentTimeMillis()
    )

    private suspend fun computeSplitFingerprint(
        logical: LogicalCloudFileGroup<CloudFileEntity>,
        channelId: Long,
        onBytesDownloaded: (Long) -> Unit
    ): CloudFileFingerprintEntity {
        val primary = logical.primaryItem
        val neededBytes = logical.totalSizeBytes
        if (neededBytes > 0L && !hasEnoughFreeSpace(neededBytes + 32L * 1024L * 1024L)) {
            return CloudFileFingerprintEntity(
                internalId = primary.internalId,
                telegramChannelId = channelId,
                fileSize = logical.totalSizeBytes,
                versionNumber = primary.versionNumber,
                fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                status = FingerprintStatus.FAILED.name,
                errorMessage = "Insufficient free space to rejoin split file for hashing",
                updatedAt = System.currentTimeMillis()
            )
        }
        val partFiles = ArrayList<File>(logical.parts.size)
        try {
            for ((_, part) in logical.parts) {
                currentCoroutineContext().ensureActive()
                val file = downloadWithRateLimitRetry(part)
                onBytesDownloaded(file.length())
                partFiles.add(file)
            }
            val combinedSha = SplitFileHashHelper.computeCombinedSha256(partFiles)
            return CloudFileFingerprintEntity(
                internalId = primary.internalId,
                telegramChannelId = channelId,
                fileSize = logical.totalSizeBytes,
                versionNumber = primary.versionNumber,
                sha256Hash = combinedSha,
                fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                status = FingerprintStatus.OK.name,
                sha256Verified = CloudDuplicateLogic.isVerifiedSha256Hex(combinedSha),
                updatedAt = System.currentTimeMillis()
            )
        } finally {
            partFiles.forEach { file ->
                if (file.parentFile?.canonicalPath == tempScanDir.canonicalPath) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    /**
     * Zero-full-resolution-download fingerprint path:
     * - Photos: ONLY uses local thumbnail OR lightweight Telegram thumbnail bytes (<= 512 KB,
     *   in-memory decode, immediately discarded, ZERO disk cache writes). Never downloads full originals!
     * - Full-file streaming SHA-256 runs ONLY if [allowFullFileExactVerification] is explicitly true
     *   AND the file is a size-collision candidate lacking a verified 64-char SHA-256 hash.
     */
    private suspend fun computeSingleFileFingerprintSafe(
        entity: CloudFileEntity,
        mediaType: CloudDuplicateMediaFilter,
        existing: CloudFileFingerprintEntity?,
        allowFullFileExactVerification: Boolean,
        needsExactHash: Boolean,
        onBytesDownloaded: (bytes: Long, countedFile: Boolean) -> Unit,
        onFullResSkipped: () -> Unit
    ): CloudFileFingerprintEntity {
        var sha = existing?.sha256Hash?.ifBlank { entity.sha256Hash } ?: entity.sha256Hash
        var photoFp: PerceptualFingerprint? = existing?.takeIf {
            it.photoPHash != null && it.photoDHash != null && it.photoNormHash != null
        }?.let {
            PerceptualFingerprint(
                pHash = it.photoPHash!!,
                dHash = it.photoDHash!!,
                normHash = it.photoNormHash!!,
                aspectRatio = it.photoAspectRatio,
                widthPx = it.photoWidth,
                heightPx = it.photoHeight
            )
        }
        var videoDur = existing?.videoDurationSec ?: entity.durationSeconds
        var videoFrames = existing?.videoFrameHashes
        var audioDur = existing?.audioDurationSec ?: entity.durationSeconds
        var audioFp = existing?.audioChromaprint
        var docSim = existing?.docSimHash
        var docSig = existing?.docTokenSignature
        var docChars = existing?.docCharCount ?: 0

        // 1. Photos fast-path: local thumbnail -> lightweight Telegram thumbnail bytes in memory (NO full-res download!)
        if (mediaType == CloudDuplicateMediaFilter.PHOTOS && photoFp == null) {
            val localThumb = entity.thumbnailLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (localThumb != null) {
                photoFp = PerceptualImageHasher.computeFingerprintFromFile(
                    file = localThumb,
                    knownWidth = entity.mediaWidth,
                    knownHeight = entity.mediaHeight
                )
            }
            if (photoFp == null && !entity.isClientEncrypted) {
                val thumbBytes = storageRepository.downloadThumbnailBytesForScan(entity)
                if (thumbBytes != null && thumbBytes.isNotEmpty()) {
                    onBytesDownloaded(thumbBytes.size.toLong(), false)
                    photoFp = PerceptualImageHasher.computeFingerprintFromBytes(
                        bytes = thumbBytes,
                        knownWidth = entity.mediaWidth,
                        knownHeight = entity.mediaHeight
                    )
                }
            }
        }

        // 2. Local cached original (already on device — zero network bandwidth!)
        val localCached = entity.localCachedPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val needsFullShaNow = needsExactHash && !CloudDuplicateLogic.isVerifiedSha256Hex(sha)
        var tempDownloaded: File? = null
        try {
            val targetFile: File? = when {
                localCached != null -> localCached
                allowFullFileExactVerification && needsFullShaNow -> {
                    val estBytes = entity.fileSize.coerceAtLeast(0L)
                    if (estBytes > 0L && !hasEnoughFreeSpace(estBytes + 32L * 1024L * 1024L)) {
                        return CloudFileFingerprintEntity(
                            internalId = entity.internalId,
                            telegramChannelId = entity.telegramChannelId,
                            fileSize = entity.fileSize,
                            versionNumber = entity.versionNumber,
                            sha256Hash = sha,
                            photoPHash = photoFp?.pHash,
                            photoDHash = photoFp?.dHash,
                            photoNormHash = photoFp?.normHash,
                            photoAspectRatio = photoFp?.aspectRatio ?: 0f,
                            photoWidth = photoFp?.widthPx ?: entity.mediaWidth,
                            photoHeight = photoFp?.heightPx ?: entity.mediaHeight,
                            fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                            status = FingerprintStatus.FAILED.name,
                            errorMessage = "Insufficient free space to verify SHA-256",
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                    downloadWithRateLimitRetry(entity).also {
                        tempDownloaded = it
                        onBytesDownloaded(it.length(), true)
                    }
                }
                else -> {
                    // Normal scan strictly refuses full-resolution cloud downloads!
                    if (needsFullShaNow || (mediaType == CloudDuplicateMediaFilter.PHOTOS && photoFp == null)) {
                        onFullResSkipped()
                    }
                    null
                }
            }

            if (targetFile != null && targetFile.exists() && targetFile.length() > 0L) {
                if (needsFullShaNow) {
                    sha = com.example.core.util.HashUtils.sha256(targetFile)
                }
                when (mediaType) {
                    CloudDuplicateMediaFilter.PHOTOS -> if (photoFp == null) {
                        photoFp = PerceptualImageHasher.computeFingerprintFromFile(
                            file = targetFile,
                            knownWidth = entity.mediaWidth,
                            knownHeight = entity.mediaHeight
                        )
                    }
                    CloudDuplicateMediaFilter.VIDEOS -> if (videoFrames.isNullOrBlank()) {
                        val vf = MediaContentFingerprinter.extractVideoFingerprint(targetFile, entity.durationSeconds)
                        if (vf != null) {
                            videoDur = vf.durationSec
                            videoFrames = MediaContentFingerprinter.encodeFrameHashes(vf.frameHashes)
                        }
                    }
                    CloudDuplicateMediaFilter.AUDIO -> if (audioFp.isNullOrBlank()) {
                        val af = MediaContentFingerprinter.extractAudioChromaFingerprint(targetFile, entity.durationSeconds)
                        if (af != null) {
                            audioDur = af.durationSec
                            audioFp = af.subFingerprintsHex
                        }
                    }
                    CloudDuplicateMediaFilter.DOCUMENTS -> if (docSim == null) {
                        val rawText = MediaContentFingerprinter.extractDocumentText(
                            file = targetFile,
                            filename = entity.originalFilename,
                            mimeType = entity.mimeType
                        )
                        val df = rawText?.let { MediaContentFingerprinter.computeDocumentFingerprintFromText(it) }
                        if (df != null) {
                            docSim = df.simHash
                            docSig = df.tokenSignature
                            docChars = df.charCount
                        }
                    }
                    CloudDuplicateMediaFilter.ALL -> Unit
                }
            }

            return CloudFileFingerprintEntity(
                internalId = entity.internalId,
                telegramChannelId = entity.telegramChannelId,
                fileSize = entity.fileSize,
                versionNumber = entity.versionNumber,
                sha256Hash = sha,
                photoPHash = photoFp?.pHash,
                photoDHash = photoFp?.dHash,
                photoNormHash = photoFp?.normHash,
                photoAspectRatio = photoFp?.aspectRatio ?: 0f,
                photoWidth = photoFp?.widthPx ?: entity.mediaWidth,
                photoHeight = photoFp?.heightPx ?: entity.mediaHeight,
                videoDurationSec = videoDur,
                videoFrameHashes = videoFrames,
                audioChromaprint = audioFp,
                audioDurationSec = audioDur,
                docSimHash = docSim,
                docTokenSignature = docSig,
                docCharCount = docChars,
                fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                status = FingerprintStatus.OK.name,
                sha256Verified = CloudDuplicateLogic.isVerifiedSha256Hex(sha),
                updatedAt = System.currentTimeMillis()
            )
        } finally {
            tempDownloaded?.let { file ->
                if (file.parentFile?.canonicalPath == tempScanDir.canonicalPath) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private suspend fun downloadWithRateLimitRetry(entity: CloudFileEntity): File {
        var lastError: Throwable? = null
        val maxAttempts = 4
        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            val res = storageRepository.downloadCloudFileToTempDir(entity.internalId, tempScanDir)
            if (res.isSuccess) return res.getOrThrow()
            val err = res.exceptionOrNull() ?: IllegalStateException("Download failed")
            lastError = err
            val waitSec = TdLibRateLimitParser.parseRetryAfterSeconds(429, err.message)
            val delayMs = if (waitSec != null) {
                (waitSec.coerceIn(1L, 60L) * 1000L)
            } else {
                min(30_000L, 1_500L * (1L shl (attempt - 1)))
            }
            if (attempt < maxAttempts) {
                _scanState.update {
                    it.copy(
                        stageLabel = if (waitSec != null) {
                            "Telegram rate limit — waiting ${waitSec}s…"
                        } else {
                            "Retrying transfer ($attempt/$maxAttempts)…"
                        }
                    )
                }
                delay(delayMs)
            }
        }
        throw lastError ?: IllegalStateException("Download failed after $maxAttempts attempts")
    }

    private fun hasEnoughFreeSpace(requiredBytes: Long): Boolean {
        return runCatching {
            val stat = StatFs(tempScanDir.absolutePath)
            stat.availableBytes >= requiredBytes
        }.getOrDefault(true)
    }

    private fun cleanupTempDir() {
        runCatching {
            tempScanDir.listFiles()?.forEach { child -> child.deleteRecursively() }
        }
    }

    suspend fun deleteSelectedCloudDuplicates(channelId: Long): CloudDuplicateDeleteSummary = withContext(Dispatchers.IO) {
        val current = _scanState.value
        if (current.selectedIds.isEmpty() || current.isDeleting) {
            return@withContext CloudDuplicateDeleteSummary()
        }

        _scanState.update { it.copy(isDeleting = true, errorMessage = null, lastDeleteSummary = null) }
        try {
            val allActive = cloudFileDao.getBackedUpFilesForChannel(channelId)
            val allGroups = current.exactGroups + current.similarGroups
            val plan = CloudDuplicateLogic.planSafeDeletion(
                selectedEntryIds = current.selectedIds,
                allGroups = allGroups,
                allActiveChannelFiles = allActive,
                keptOverridesByGroupId = current.keptOverridesByGroupId
            )

            val result = storageRepository.deleteCloudDuplicatesConfirmed(
                channelId = channelId,
                plan = plan
            )

            val deletedSet = result.deletedIds.toSet()
            val refreshedFiles = cloudFileDao.getBackedUpFilesForChannel(channelId)
            val cachedMap = fingerprintDao.getAllForChannel(channelId).associateBy { it.internalId }
            val nextExact = CloudDuplicateLogic.buildExactGroups(refreshedFiles, cachedMap, channelId)
            val nextSimilar = CloudDuplicateLogic.buildSimilarGroups(refreshedFiles, cachedMap, nextExact, channelId)

            val errSummary = when {
                !result.permissionDeniedError.isNullOrBlank() -> result.permissionDeniedError
                result.failedItems.isNotEmpty() -> {
                    val sample = result.failedItems.values.firstOrNull().orEmpty()
                    "${result.failedItems.size} file(s) failed to delete on Telegram${if (sample.isNotBlank()) ": $sample" else ""}"
                }
                else -> null
            }

            _scanState.update {
                it.copy(
                    isDeleting = false,
                    exactGroups = nextExact,
                    similarGroups = nextSimilar,
                    // Clear only successfully deleted items; keep failed items selectable for retry
                    selectedIds = it.selectedIds - deletedSet,
                    lastDeleteSummary = result,
                    errorMessage = errSummary
                )
            }
            result
        } finally {
            _scanState.update { it.copy(isDeleting = false) }
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        return if (totalSec >= 60L) {
            "${totalSec / 60L}m ${totalSec % 60L}s"
        } else {
            val tenths = ((durationMs % 1000L) / 100L)
            "${totalSec}.${tenths}s"
        }
    }
}
