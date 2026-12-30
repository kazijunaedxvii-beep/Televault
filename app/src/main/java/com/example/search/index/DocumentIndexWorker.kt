package com.example.search.index

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.prefs.AppSettingsRepository
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

private sealed interface IndexCandidateKind {
    data class PdfFile(val file: File) : IndexCandidateKind
    data class ImageFile(val file: File) : IndexCandidateKind
    data class ImageUri(val uriString: String) : IndexCandidateKind
    data class TextFile(val file: File) : IndexCandidateKind
    data object CloudOnlySkipped : IndexCandidateKind
}

private data class IndexCandidate(
    val sourceKey: String,
    val cloudInternalId: String?,
    val localUniqueKey: String?,
    val displayName: String,
    val mimeType: String,
    val sourceSignature: String,
    val contentHash: String,
    val kind: IndexCandidateKind
)

/**
 * Resumable, batched, battery- and storage-aware background worker that indexes text inside
 * local documents, PDFs (page by page), plain text files, and local/already-cached images using
 * strictly on-device OCR (ML Kit Latin + Tesseract4Android Bangla).
 *
 * Cloud-only files without a local cached copy are NEVER auto-downloaded.
 */
@HiltWorker
class DocumentIndexWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val searchIndexDao: SearchIndexDao,
    private val cloudFileDao: CloudFileDao,
    private val deviceMediaRepository: DeviceMediaRepository,
    private val settingsRepository: AppSettingsRepository,
    private val tessDataManager: BanglaTessDataManager
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ocrEngine = OnDeviceOcrEngine(applicationContext, tessDataManager)
        val objectLabeler = OnDeviceObjectLabeler(ObjectLabelSynonyms.MIN_CONFIDENCE)
        try {
            if (!hasSafeFreeStorage()) {
                val prev = searchIndexDao.getMeta() ?: SearchIndexMetaEntity()
                searchIndexDao.upsertMeta(
                    prev.copy(
                        isIndexing = false,
                        currentFileName = null,
                        lastError = "Low storage: free at least 50 MB to run content indexing.",
                        lastUpdatedAt = System.currentTimeMillis()
                    )
                )
                return@withContext Result.retry()
            }

            tessDataManager.ensureBundledAssetCopied()
            val hasBanglaModel = tessDataManager.isInstalled()

            val candidates = collectCandidates()
            val existingStates = searchIndexDao.getAllStates().associateBy { it.sourceKey }
            val activeKeys = candidates.mapTo(HashSet(candidates.size)) { it.sourceKey }

            // Prune deleted files from FTS & state tables
            val staleKeys = existingStates.keys.filter { it !in activeKeys }
            if (staleKeys.isNotEmpty()) {
                searchIndexDao.deleteStaleSources(staleKeys)
            }

            val skippedCloud = ArrayList<IndexCandidate>()
            val toProcess = ArrayList<IndexCandidate>()
            var alreadyIndexedCount = 0
            var failedCount = 0

            for (candidate in candidates) {
                if (candidate.kind is IndexCandidateKind.CloudOnlySkipped) {
                    skippedCloud.add(candidate)
                    continue
                }
                val prev = existingStates[candidate.sourceKey]
                val isImageCandidate = candidate.kind is IndexCandidateKind.ImageFile ||
                    candidate.kind is IndexCandidateKind.ImageUri
                val expectedBaseSig = if (isImageCandidate) {
                    "${candidate.sourceSignature}|obj=1"
                } else {
                    candidate.sourceSignature
                }
                val expectedSig = if (hasBanglaModel) {
                    "$expectedBaseSig|ben=1"
                } else {
                    expectedBaseSig
                }
                val needsBanglaUpgrade = hasBanglaModel &&
                    prev != null &&
                    prev.status == SearchIndexStatus.INDEXED &&
                    !prev.hasBangla &&
                    !prev.sourceSignature.contains("|ben=1")
                val needsObjectUpgrade = isImageCandidate &&
                    prev != null &&
                    prev.status == SearchIndexStatus.INDEXED &&
                    !prev.sourceSignature.contains("|obj=1")
                val sameSignature = prev != null &&
                    (prev.sourceSignature == expectedSig || prev.sourceSignature == expectedBaseSig)
                if (sameSignature &&
                    prev.status == SearchIndexStatus.INDEXED &&
                    !needsBanglaUpgrade &&
                    !needsObjectUpgrade
                ) {
                    alreadyIndexedCount++
                    continue
                }
                if (sameSignature && prev.status == SearchIndexStatus.UNSUPPORTED) {
                    continue
                }
                toProcess.add(candidate)
            }

            // Record cloud-only skipped items without downloading anything
            val nowStart = System.currentTimeMillis()
            if (skippedCloud.isNotEmpty()) {
                val skippedStates = skippedCloud.map { c ->
                    SearchIndexStateEntity(
                        sourceKey = c.sourceKey,
                        sourceSignature = c.sourceSignature,
                        contentHash = c.contentHash,
                        status = SearchIndexStatus.SKIPPED_CLOUD_ONLY,
                        updatedAt = nowStart
                    )
                }
                skippedStates.chunked(100).forEach { searchIndexDao.upsertStates(it) }
            }

            val totalIndexable = candidates.size - skippedCloud.size
            searchIndexDao.upsertMeta(
                SearchIndexMetaEntity(
                    id = 1,
                    totalCandidates = totalIndexable,
                    indexedCount = alreadyIndexedCount,
                    skippedCloudOnly = skippedCloud.size,
                    failedCount = failedCount,
                    isIndexing = toProcess.isNotEmpty(),
                    currentFileName = toProcess.firstOrNull()?.displayName,
                    lastError = null,
                    lastCompletedAt = searchIndexDao.getMeta()?.lastCompletedAt ?: 0L,
                    lastUpdatedAt = nowStart
                )
            )

            if (toProcess.isEmpty()) {
                searchIndexDao.upsertMeta(
                    SearchIndexMetaEntity(
                        id = 1,
                        totalCandidates = totalIndexable,
                        indexedCount = alreadyIndexedCount,
                        skippedCloudOnly = skippedCloud.size,
                        failedCount = failedCount,
                        isIndexing = false,
                        currentFileName = null,
                        lastError = null,
                        lastCompletedAt = System.currentTimeMillis(),
                        lastUpdatedAt = System.currentTimeMillis()
                    )
                )
                return@withContext Result.success()
            }

            var processedInBatch = 0
            for (candidate in toProcess) {
                coroutineContext.ensureActive()
                if (!hasSafeFreeStorage()) {
                    searchIndexDao.upsertMeta(
                        SearchIndexMetaEntity(
                            id = 1,
                            totalCandidates = totalIndexable,
                            indexedCount = alreadyIndexedCount,
                            skippedCloudOnly = skippedCloud.size,
                            failedCount = failedCount,
                            isIndexing = false,
                            currentFileName = null,
                            lastError = "Paused: low device storage (< 50 MB free).",
                            lastCompletedAt = searchIndexDao.getMeta()?.lastCompletedAt ?: 0L,
                            lastUpdatedAt = System.currentTimeMillis()
                        )
                    )
                    return@withContext Result.retry()
                }

                val prevState = existingStates[candidate.sourceKey]
                val isImageCandidate = candidate.kind is IndexCandidateKind.ImageFile ||
                    candidate.kind is IndexCandidateKind.ImageUri
                val baseSignature = if (isImageCandidate) {
                    "${candidate.sourceSignature}|obj=1"
                } else {
                    candidate.sourceSignature
                }
                val effectiveSignature = if (hasBanglaModel) {
                    "$baseSignature|ben=1"
                } else {
                    baseSignature
                }

                val success = try {
                    when (val kind = candidate.kind) {
                        is IndexCandidateKind.PdfFile -> {
                            indexPdfCandidate(
                                ocrEngine = ocrEngine,
                                candidate = candidate,
                                pdfFile = kind.file,
                                prevState = prevState,
                                effectiveSignature = effectiveSignature
                            )
                        }
                        is IndexCandidateKind.ImageFile -> {
                            val bmp = ocrEngine.decodeDownsampledFile(kind.file, maxDimensionPx = 1600)
                            val (ocrOut, labelOut) = if (bmp != null) {
                                try {
                                    ocrEngine.recognizeBitmap(bmp) to objectLabeler.labelBitmap(bmp)
                                } finally {
                                    if (!bmp.isRecycled) bmp.recycle()
                                }
                            } else {
                                null to null
                            }
                            commitImageResult(
                                candidate = candidate,
                                ocrOutput = ocrOut,
                                labelOutput = labelOut,
                                effectiveSignature = effectiveSignature
                            )
                            true
                        }
                        is IndexCandidateKind.ImageUri -> {
                            val bmp = ocrEngine.decodeDownsampledUri(Uri.parse(kind.uriString), maxDimensionPx = 1600)
                            val (ocrOut, labelOut) = if (bmp != null) {
                                try {
                                    ocrEngine.recognizeBitmap(bmp) to objectLabeler.labelBitmap(bmp)
                                } finally {
                                    if (!bmp.isRecycled) bmp.recycle()
                                }
                            } else {
                                null to null
                            }
                            commitImageResult(
                                candidate = candidate,
                                ocrOutput = ocrOut,
                                labelOutput = labelOut,
                                effectiveSignature = effectiveSignature
                            )
                            true
                        }
                        is IndexCandidateKind.TextFile -> {
                            val out = ocrEngine.readPlainTextFile(kind.file)
                            commitSinglePageResult(
                                candidate = candidate,
                                sourceKind = SearchIndexSourceKind.TEXT_FILE,
                                output = out,
                                effectiveSignature = effectiveSignature
                            )
                            true
                        }
                        IndexCandidateKind.CloudOnlySkipped -> false
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed indexing ${candidate.displayName}: ${t.message}")
                    searchIndexDao.upsertState(
                        SearchIndexStateEntity(
                            sourceKey = candidate.sourceKey,
                            sourceSignature = effectiveSignature,
                            contentHash = candidate.contentHash,
                            status = SearchIndexStatus.FAILED,
                            errorMessage = t.message?.take(180),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    false
                }

                if (success) {
                    alreadyIndexedCount++
                } else {
                    failedCount++
                }
                processedInBatch++

                if (processedInBatch >= BATCH_SIZE) {
                    processedInBatch = 0
                    searchIndexDao.upsertMeta(
                        SearchIndexMetaEntity(
                            id = 1,
                            totalCandidates = totalIndexable,
                            indexedCount = alreadyIndexedCount.coerceAtMost(totalIndexable),
                            skippedCloudOnly = skippedCloud.size,
                            failedCount = failedCount,
                            isIndexing = true,
                            currentFileName = candidate.displayName,
                            lastError = null,
                            lastCompletedAt = searchIndexDao.getMeta()?.lastCompletedAt ?: 0L,
                            lastUpdatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }

            val doneAt = System.currentTimeMillis()
            searchIndexDao.upsertMeta(
                SearchIndexMetaEntity(
                    id = 1,
                    totalCandidates = totalIndexable,
                    indexedCount = alreadyIndexedCount.coerceAtMost(totalIndexable),
                    skippedCloudOnly = skippedCloud.size,
                    failedCount = failedCount,
                    isIndexing = false,
                    currentFileName = null,
                    lastError = null,
                    lastCompletedAt = doneAt,
                    lastUpdatedAt = doneAt
                )
            )
            Result.success()
        } catch (ce: CancellationException) {
            runCatching {
                val prev = searchIndexDao.getMeta()
                if (prev != null) {
                    searchIndexDao.upsertMeta(
                        prev.copy(isIndexing = false, currentFileName = null, lastUpdatedAt = System.currentTimeMillis())
                    )
                }
            }
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Content indexing worker failed", t)
            runCatching {
                val prev = searchIndexDao.getMeta() ?: SearchIndexMetaEntity()
                searchIndexDao.upsertMeta(
                    prev.copy(
                        isIndexing = false,
                        currentFileName = null,
                        lastError = t.message?.take(180) ?: "Content indexing failed",
                        lastUpdatedAt = System.currentTimeMillis()
                    )
                )
            }
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        } finally {
            objectLabeler.close()
            ocrEngine.close()
        }
    }

    private suspend fun indexPdfCandidate(
        ocrEngine: OnDeviceOcrEngine,
        candidate: IndexCandidate,
        pdfFile: File,
        prevState: SearchIndexStateEntity?,
        effectiveSignature: String
    ): Boolean {
        val canResume = prevState != null &&
            prevState.sourceSignature == effectiveSignature &&
            prevState.status == SearchIndexStatus.PENDING &&
            prevState.lastPageDone > 0
        val startPageIndex = if (canResume) prevState!!.lastPageDone else 0
        if (!canResume) {
            searchIndexDao.deleteEntriesForSource(candidate.sourceKey)
        }

        var anyBangla = canResume && prevState!!.hasBangla
        var anyLatin = canResume && prevState!!.hasLatin
        var lastPageCount = 0

        val totalPages = ocrEngine.indexPdfPages(
            pdfFile = pdfFile,
            startPageIndex = startPageIndex,
            maxRenderWidthPx = 1400
        ) { pageNumber1Based, pageCount, output ->
            lastPageCount = pageCount
            if (output.hasBangla) anyBangla = true
            if (output.hasLatin) anyLatin = true
            val now = System.currentTimeMillis()
            val state = SearchIndexStateEntity(
                sourceKey = candidate.sourceKey,
                sourceSignature = effectiveSignature,
                contentHash = candidate.contentHash,
                status = if (pageNumber1Based >= pageCount) SearchIndexStatus.INDEXED else SearchIndexStatus.PENDING,
                pageCount = pageCount,
                lastPageDone = pageNumber1Based,
                hasBangla = anyBangla,
                hasLatin = anyLatin,
                updatedAt = now
            )
            if (output.text.isNotBlank()) {
                searchIndexDao.replaceEntriesForPage(
                    entry = SearchIndexEntryEntity(
                        sourceKey = candidate.sourceKey,
                        cloudInternalId = candidate.cloudInternalId,
                        localUniqueKey = candidate.localUniqueKey,
                        displayName = candidate.displayName,
                        mimeType = candidate.mimeType,
                        sourceKind = SearchIndexSourceKind.PDF_TEXT,
                        pageNumber = pageNumber1Based,
                        languageTags = output.languageTags,
                        extractedText = output.text,
                        indexedAt = now
                    ),
                    state = state
                )
            } else {
                searchIndexDao.upsertState(state)
            }
        }

        // Handle 0-page PDF or resumed finalization cleanly
        searchIndexDao.upsertState(
            SearchIndexStateEntity(
                sourceKey = candidate.sourceKey,
                sourceSignature = effectiveSignature,
                contentHash = candidate.contentHash,
                status = SearchIndexStatus.INDEXED,
                pageCount = maxOf(totalPages, lastPageCount),
                lastPageDone = maxOf(totalPages, lastPageCount),
                hasBangla = anyBangla,
                hasLatin = anyLatin,
                updatedAt = System.currentTimeMillis()
            )
        )
        return true
    }

    private suspend fun commitSinglePageResult(
        candidate: IndexCandidate,
        sourceKind: String,
        output: OcrPageOutput?,
        effectiveSignature: String
    ) {
        val now = System.currentTimeMillis()
        val entries = if (output != null && output.text.isNotBlank()) {
            listOf(
                SearchIndexEntryEntity(
                    sourceKey = candidate.sourceKey,
                    cloudInternalId = candidate.cloudInternalId,
                    localUniqueKey = candidate.localUniqueKey,
                    displayName = candidate.displayName,
                    mimeType = candidate.mimeType,
                    sourceKind = sourceKind,
                    pageNumber = 0,
                    languageTags = output.languageTags,
                    extractedText = output.text,
                    indexedAt = now
                )
            )
        } else {
            emptyList()
        }
        searchIndexDao.replaceSourceEntriesAndState(
            sourceKey = candidate.sourceKey,
            entries = entries,
            state = SearchIndexStateEntity(
                sourceKey = candidate.sourceKey,
                sourceSignature = effectiveSignature,
                contentHash = candidate.contentHash,
                status = SearchIndexStatus.INDEXED,
                pageCount = 1,
                lastPageDone = 1,
                hasBangla = output?.hasBangla == true,
                hasLatin = output?.hasLatin == true,
                updatedAt = now
            )
        )
    }

    private suspend fun commitImageResult(
        candidate: IndexCandidate,
        ocrOutput: OcrPageOutput?,
        labelOutput: ObjectLabelOutput?,
        effectiveSignature: String
    ) {
        val now = System.currentTimeMillis()
        val entries = ArrayList<SearchIndexEntryEntity>(2)
        if (ocrOutput != null && ocrOutput.text.isNotBlank()) {
            entries.add(
                SearchIndexEntryEntity(
                    sourceKey = candidate.sourceKey,
                    cloudInternalId = candidate.cloudInternalId,
                    localUniqueKey = candidate.localUniqueKey,
                    displayName = candidate.displayName,
                    mimeType = candidate.mimeType,
                    sourceKind = SearchIndexSourceKind.OCR_TEXT,
                    pageNumber = 0,
                    languageTags = ocrOutput.languageTags,
                    extractedText = ocrOutput.text,
                    indexedAt = now
                )
            )
        }
        if (labelOutput != null && labelOutput.indexedText.isNotBlank()) {
            entries.add(
                SearchIndexEntryEntity(
                    sourceKey = candidate.sourceKey,
                    cloudInternalId = candidate.cloudInternalId,
                    localUniqueKey = candidate.localUniqueKey,
                    displayName = candidate.displayName,
                    mimeType = candidate.mimeType,
                    sourceKind = SearchIndexSourceKind.OBJECT_LABEL,
                    pageNumber = 0,
                    languageTags = labelOutput.languageTags,
                    extractedText = labelOutput.indexedText,
                    indexedAt = now
                )
            )
        }
        searchIndexDao.replaceSourceEntriesAndState(
            sourceKey = candidate.sourceKey,
            entries = entries,
            state = SearchIndexStateEntity(
                sourceKey = candidate.sourceKey,
                sourceSignature = effectiveSignature,
                contentHash = candidate.contentHash,
                status = SearchIndexStatus.INDEXED,
                pageCount = 1,
                lastPageDone = 1,
                hasBangla = ocrOutput?.hasBangla == true,
                hasLatin = ocrOutput?.hasLatin == true,
                updatedAt = now
            )
        )
    }

    private suspend fun collectCandidates(): List<IndexCandidate> {
        val result = ArrayList<IndexCandidate>()
        val coveredCloudNames = HashSet<Pair<String, Long>>()

        // 1. Cloud files: ONLY index files that ALREADY have a valid local copy on disk.
        //    Cloud-only files are recorded as SKIPPED_CLOUD_ONLY and never downloaded.
        val channelId = runCatching { settingsRepository.getSnapshot().selectedChannelId }.getOrNull()
        if (channelId != null && channelId != 0L) {
            val cloudFiles = runCatching { cloudFileDao.getAllFilesForChannel(channelId) }.getOrDefault(emptyList())
            for (cloud in cloudFiles) {
                if (cloud.isDeleted || cloud.isVaultLocked || cloud.isClientEncrypted) continue
                if (!cloud.isImage && !cloud.isDocument) continue
                val cached = existingReadableFile(cloud.localCachedPath)
                val sig = "cloud:${cloud.fileSize}:${cloud.versionNumber}:${cached?.lastModified() ?: 0L}"
                val kind = if (cached != null) {
                    classifyLocalFileKind(cloud, cached)
                } else {
                    IndexCandidateKind.CloudOnlySkipped
                }
                result.add(
                    IndexCandidate(
                        sourceKey = "cloud_${cloud.internalId}",
                        cloudInternalId = cloud.internalId,
                        localUniqueKey = null,
                        displayName = cloud.originalFilename,
                        mimeType = cloud.mimeType,
                        sourceSignature = sig,
                        contentHash = cloud.sha256Hash,
                        kind = kind
                    )
                )
                if (cached != null && cloud.fileSize > 0L) {
                    coveredCloudNames.add(cloud.originalFilename.trim().lowercase(Locale.ROOT) to cloud.fileSize)
                }
            }
        }

        // 2. Local device images (only when storage permission is granted)
        val permState = GalleryPermissionHelper.checkPermissionState(applicationContext)
        val hasLocalAccess = permState == GalleryPermissionState.FULL_GRANTED ||
            permState == GalleryPermissionState.PARTIAL_GRANTED
        if (hasLocalAccess) {
            runCatching { deviceMediaRepository.refresh() }
            val localImages = deviceMediaRepository.imageItems.value.filter { !it.isVideo }
            for (dev in localImages) {
                val keyPair = dev.displayName.trim().lowercase(Locale.ROOT) to dev.sizeBytes
                if (dev.sizeBytes > 0L && keyPair in coveredCloudNames) continue
                result.add(
                    IndexCandidate(
                        sourceKey = "local_${dev.uniqueKey}",
                        cloudInternalId = null,
                        localUniqueKey = dev.uniqueKey,
                        displayName = dev.displayName,
                        mimeType = "image/*",
                        sourceSignature = "local:${dev.sizeBytes}:${dev.dateModifiedSec}:${dev.width}x${dev.height}",
                        contentHash = "",
                        kind = IndexCandidateKind.ImageUri(dev.contentUriString)
                    )
                )
            }
        }

        return result
    }

    private fun classifyLocalFileKind(cloud: CloudFileEntity, file: File): IndexCandidateKind {
        val nameLower = cloud.originalFilename.lowercase(Locale.ROOT)
        val mimeLower = cloud.mimeType.lowercase(Locale.ROOT)
        return when {
            mimeLower == "application/pdf" || nameLower.endsWith(".pdf") -> IndexCandidateKind.PdfFile(file)
            cloud.isImage || mimeLower.startsWith("image/") -> IndexCandidateKind.ImageFile(file)
            mimeLower.startsWith("text/") ||
                nameLower.endsWith(".txt") ||
                nameLower.endsWith(".md") ||
                nameLower.endsWith(".csv") ||
                nameLower.endsWith(".json") ||
                nameLower.endsWith(".log") -> IndexCandidateKind.TextFile(file)
            else -> IndexCandidateKind.CloudOnlySkipped
        }
    }

    private fun existingReadableFile(path: String?): File? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val f = File(path)
            if (f.exists() && f.isFile && f.canRead() && f.length() > 0L) f else null
        }.getOrNull()
    }

    private fun hasSafeFreeStorage(): Boolean {
        return runCatching {
            val stat = StatFs(applicationContext.filesDir.absolutePath)
            stat.availableBytes >= MIN_FREE_STORAGE_BYTES
        }.getOrDefault(true)
    }

    companion object {
        private const val TAG = "DocumentIndexWorker"
        private const val BATCH_SIZE = 8
        private const val MIN_FREE_STORAGE_BYTES = 50L * 1024L * 1024L
        const val UNIQUE_WORK_NAME = "televault_content_search_index"
    }
}

@Singleton
class DocumentIndexScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun observeWorkActive(): Flow<Boolean> =
        runCatching {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(DocumentIndexWorker.UNIQUE_WORK_NAME)
                .map { infos ->
                    infos.any { info ->
                        info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.RUNNING
                    }
                }
        }.getOrElse { flowOf(false) }

    fun enqueueIndexing(replace: Boolean = false, requireBatteryNotLow: Boolean = true) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(requireBatteryNotLow)
            .setRequiresStorageNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<DocumentIndexWorker>()
            .setConstraints(constraints)
            .addTag(DocumentIndexWorker.UNIQUE_WORK_NAME)
            .build()
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(
                DocumentIndexWorker.UNIQUE_WORK_NAME,
                policy,
                request
            )
        }
    }

    fun cancelIndexing() {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(DocumentIndexWorker.UNIQUE_WORK_NAME)
        }
    }
}
