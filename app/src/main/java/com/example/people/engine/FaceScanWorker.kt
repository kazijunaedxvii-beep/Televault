package com.example.people.engine

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.VerifiedMediaPathCache
import com.example.database.CloudFileDao
import com.example.people.data.FaceInstanceEntity
import com.example.people.data.FaceScanMetaEntity
import com.example.people.data.FaceScanStateEntity
import com.example.people.data.FaceScanStatus
import com.example.people.data.PeopleDao
import com.example.people.domain.FaceClusterEngine
import com.example.people.domain.FaceEmbeddingMath
import com.example.people.domain.FaceScanCandidate
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import com.example.gallery.UnifiedGalleryMerger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Resumable, incremental background scanner that runs completely on-device:
 * - Uses bundled ML Kit Face Detection + CPU-only Qualcomm MobileFaceNet (`face_embedder.tflite`).
 * - Scans local photos (when permitted) and ALREADY-CACHED cloud thumbnails only.
 * - Never uploads face data or auto-downloads cloud originals.
 * - Checkpoints every batch into Room so interrupted scans resume cleanly without re-scanning.
 */
@HiltWorker
class FaceScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val peopleDao: PeopleDao,
    private val deviceMediaRepository: DeviceMediaRepository,
    private val cloudFileDao: CloudFileDao,
    private val settingsRepository: AppSettingsRepository
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val embedder = MobileFaceNetEmbedder(applicationContext)
        val detector = FaceDetectionService(applicationContext)
        try {
            if (!embedder.ensureLoaded()) {
                Log.w(TAG, "MobileFaceNet model unavailable; skipping face scan without fake fallback")
                peopleDao.upsertScanMeta(
                    FaceScanMetaEntity(
                        id = 1,
                        totalPhotos = 0,
                        scannedPhotos = 0,
                        isScanning = false,
                        lastCompletedAt = System.currentTimeMillis()
                    )
                )
                return@withContext Result.success()
            }

            val candidates = collectPhotoCandidates()
            val existingStates = peopleDao.getAllScanStates()
            val plan = FaceClusterEngine.planIncrementalScan(candidates, existingStates)

            val mutablePeople = peopleDao.getAllPeople().toMutableList()
            val allFaces = peopleDao.getAllFaces().toMutableList()
            val facesByPerson = allFaces
                .filter { !it.personId.isNullOrBlank() }
                .groupBy { it.personId!! }
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()

            // Prune deleted photos and their orphan local avatar crops
            if (plan.deletedPhotoKeys.isNotEmpty()) {
                val nowPrune = System.currentTimeMillis()
                val deletedSet = plan.deletedPhotoKeys.toSet()
                val deletedFaces = allFaces.filter { it.photoKey in deletedSet }
                for (df in deletedFaces) {
                    detector.deleteCropFile(df.cropPath)
                }
                val affectedPersonIds = deletedFaces.mapNotNull { it.personId }.toSet()
                allFaces.removeAll { it.photoKey in deletedSet }
                for (pid in affectedPersonIds) {
                    facesByPerson[pid]?.removeAll { it.photoKey in deletedSet }
                }
                val updatedPeople = mutablePeople.mapNotNull { person ->
                    if (person.id !in affectedPersonIds) return@mapNotNull null
                    val updated = FaceClusterEngine.recomputePersonSummary(
                        person = person,
                        personFaces = facesByPerson[person.id].orEmpty(),
                        nowMs = nowPrune
                    )
                    val idx = mutablePeople.indexOfFirst { it.id == person.id }
                    if (idx >= 0) mutablePeople[idx] = updated
                    updated
                }
                peopleDao.replaceDeletedPhotos(plan.deletedPhotoKeys, updatedPeople)
            }

            val totalPhotos = candidates.size
            var alreadyDone = (totalPhotos - plan.toScan.size).coerceAtLeast(0)

            peopleDao.upsertScanMeta(
                FaceScanMetaEntity(
                    id = 1,
                    totalPhotos = totalPhotos,
                    scannedPhotos = alreadyDone,
                    isScanning = plan.toScan.isNotEmpty(),
                    lastCompletedAt = peopleDao.getScanMeta()?.lastCompletedAt ?: 0L
                )
            )

            if (plan.toScan.isEmpty()) {
                peopleDao.upsertScanMeta(
                    FaceScanMetaEntity(
                        id = 1,
                        totalPhotos = totalPhotos,
                        scannedPhotos = totalPhotos,
                        isScanning = false,
                        lastCompletedAt = System.currentTimeMillis()
                    )
                )
                return@withContext Result.success()
            }

            val pendingPeopleUpdates = LinkedHashMap<String, com.example.people.data.PersonEntity>()
            val pendingFaces = ArrayList<FaceInstanceEntity>()
            val pendingStates = ArrayList<FaceScanStateEntity>()

            var processedSinceCommit = 0
            for (candidate in plan.toScan) {
                coroutineContext.ensureActive()
                val nowMs = System.currentTimeMillis()

                // Remove stale faces if this photo was modified since last scan
                val prevFacesForPhoto = allFaces.filter { it.photoKey == candidate.photoKey }
                val prevRejectedEntries = ArrayList<Pair<FloatArray, Set<String>>>()
                if (prevFacesForPhoto.isNotEmpty()) {
                    for (pf in prevFacesForPhoto) {
                        val rejected = FaceClusterEngine.parseRejectedIds(pf.rejectedPersonIds)
                        if (rejected.isNotEmpty()) {
                            prevRejectedEntries.add(FaceEmbeddingMath.fromByteArray(pf.embeddingBlob) to rejected)
                        }
                        detector.deleteCropFile(pf.cropPath)
                    }
                    peopleDao.deleteFacesForPhoto(candidate.photoKey)
                    val affectedIds = prevFacesForPhoto.mapNotNull { it.personId }.toSet()
                    allFaces.removeAll { it.photoKey == candidate.photoKey }
                    for (pid in affectedIds) {
                        facesByPerson[pid]?.removeAll { it.photoKey == candidate.photoKey }
                    }
                }

                val detectResult = detector.detectAndCropFaces(
                    photoKey = candidate.photoKey,
                    localUriString = candidate.localUriString,
                    cachedCloudThumbPath = candidate.cachedCloudThumbPath
                )
                val detected = detectResult.getOrNull()
                if (detected == null) {
                    val err = detectResult.exceptionOrNull()?.message?.take(180)
                    pendingStates.add(
                        FaceScanStateEntity(
                            photoKey = candidate.photoKey,
                            sourceSignature = candidate.sourceSignature,
                            contentHash = candidate.contentHash,
                            faceCount = 0,
                            scanStatus = FaceScanStatus.FAILED,
                            lastScannedAt = nowMs,
                            errorMessage = err
                        )
                    )
                } else if (detected.isEmpty()) {
                    pendingStates.add(
                        FaceScanStateEntity(
                            photoKey = candidate.photoKey,
                            sourceSignature = candidate.sourceSignature,
                            contentHash = candidate.contentHash,
                            faceCount = 0,
                            scanStatus = FaceScanStatus.NO_FACE,
                            lastScannedAt = nowMs,
                            errorMessage = null
                        )
                    )
                } else {
                    val bitmaps = detected.map { it.aligned112 }
                    val embeddings = try {
                        embedder.embedAlignedFaces(bitmaps)
                    } finally {
                        for (bmp in bitmaps) {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }

                    if (embeddings == null) {
                        pendingStates.add(
                            FaceScanStateEntity(
                                photoKey = candidate.photoKey,
                                sourceSignature = candidate.sourceSignature,
                                contentHash = candidate.contentHash,
                                faceCount = 0,
                                scanStatus = FaceScanStatus.FAILED,
                                lastScannedAt = nowMs,
                                errorMessage = "Model inference unavailable"
                            )
                        )
                    } else {
                        var storedFacesForPhoto = 0
                        for (idx in detected.indices) {
                            val emb = embeddings.getOrNull(idx) ?: continue
                            if (emb.size != FaceEmbeddingMath.EMBEDDING_DIM) continue
                            val det = detected[idx]
                            val inheritedRejected = prevRejectedEntries
                                .asSequence()
                                .filter { (oldEmb, _) -> FaceEmbeddingMath.cosineSimilarity(emb, oldEmb) >= 0.70f }
                                .flatMap { (_, ids) -> ids.asSequence() }
                                .toSet()
                            val rawFace = FaceInstanceEntity(
                                id = "face_${UUID.randomUUID()}",
                                photoKey = candidate.photoKey,
                                personId = null,
                                embeddingBlob = FaceEmbeddingMath.toByteArray(emb),
                                cropPath = det.avatarCropPath,
                                boxLeft = det.boxLeftNorm,
                                boxTop = det.boxTopNorm,
                                boxRight = det.boxRightNorm,
                                boxBottom = det.boxBottomNorm,
                                rejectedPersonIds = FaceClusterEngine.formatRejectedIds(inheritedRejected),
                                isManuallyAssigned = false,
                                photoTimestampMs = candidate.timestampMs,
                                sourceSignature = candidate.sourceSignature,
                                createdAt = nowMs
                            )
                            val (assignedFace, updatedPerson) = FaceClusterEngine.assignFaceToCluster(
                                rawFace = rawFace,
                                mutablePeople = mutablePeople,
                                allFacesByPerson = facesByPerson,
                                nowMs = nowMs
                            )
                            allFaces.add(assignedFace)
                            pendingFaces.add(assignedFace)
                            pendingPeopleUpdates[updatedPerson.id] = updatedPerson
                            storedFacesForPhoto++
                        }

                        pendingStates.add(
                            FaceScanStateEntity(
                                photoKey = candidate.photoKey,
                                sourceSignature = candidate.sourceSignature,
                                contentHash = candidate.contentHash,
                                faceCount = storedFacesForPhoto,
                                scanStatus = if (storedFacesForPhoto > 0) FaceScanStatus.SCANNED else FaceScanStatus.NO_FACE,
                                lastScannedAt = nowMs,
                                errorMessage = null
                            )
                        )
                    }
                }

                alreadyDone++
                processedSinceCommit++
                if (processedSinceCommit >= BATCH_SIZE) {
                    peopleDao.applyScanBatch(
                        peopleToUpsert = pendingPeopleUpdates.values.toList(),
                        facesToUpsert = pendingFaces.toList(),
                        statesToUpsert = pendingStates.toList(),
                        meta = FaceScanMetaEntity(
                            id = 1,
                            totalPhotos = totalPhotos,
                            scannedPhotos = alreadyDone.coerceAtMost(totalPhotos),
                            isScanning = true,
                            lastCompletedAt = peopleDao.getScanMeta()?.lastCompletedAt ?: 0L
                        )
                    )
                    pendingPeopleUpdates.clear()
                    pendingFaces.clear()
                    pendingStates.clear()
                    processedSinceCommit = 0
                }
            }

            // Flush final batch and mark scan complete
            peopleDao.applyScanBatch(
                peopleToUpsert = pendingPeopleUpdates.values.toList(),
                facesToUpsert = pendingFaces.toList(),
                statesToUpsert = pendingStates.toList(),
                meta = FaceScanMetaEntity(
                    id = 1,
                    totalPhotos = totalPhotos,
                    scannedPhotos = totalPhotos,
                    isScanning = false,
                    lastCompletedAt = System.currentTimeMillis()
                )
            )
            Result.success()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            runCatching {
                val prev = peopleDao.getScanMeta()
                if (prev != null) {
                    peopleDao.upsertScanMeta(prev.copy(isScanning = false))
                }
            }
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Face scan failed", t)
            runCatching {
                val prev = peopleDao.getScanMeta()
                if (prev != null) {
                    peopleDao.upsertScanMeta(prev.copy(isScanning = false))
                }
            }
            Result.retry()
        } finally {
            detector.close()
            embedder.close()
        }
    }

    private suspend fun collectPhotoCandidates(): List<FaceScanCandidate> {
        val permState = GalleryPermissionHelper.checkPermissionState(applicationContext)
        val hasLocalAccess = permState == GalleryPermissionState.FULL_GRANTED ||
            permState == GalleryPermissionState.PARTIAL_GRANTED

        val localImages = if (hasLocalAccess) {
            var current = deviceMediaRepository.imageItems.value
            if (current.isEmpty()) {
                runCatching { deviceMediaRepository.refresh() }
                current = deviceMediaRepository.imageItems.value
            }
            current.filter { !it.isVideo }
        } else {
            emptyList()
        }

        val candidates = ArrayList<FaceScanCandidate>(localImages.size)
        val coveredNameSizes = HashSet<Pair<String, Long>>(localImages.size)

        for (dev in localImages) {
            val sig = "local:${dev.sizeBytes}:${dev.dateModifiedSec}:${dev.width}x${dev.height}"
            candidates.add(
                FaceScanCandidate(
                    photoKey = "local_${dev.uniqueKey}",
                    sourceSignature = sig,
                    timestampMs = dev.sortTimestampMs,
                    localUriString = dev.contentUriString,
                    cachedCloudThumbPath = null
                )
            )
            if (dev.sizeBytes > 0L) {
                coveredNameSizes.add(dev.displayName.trim().lowercase(Locale.US) to dev.sizeBytes)
            }
        }

        // Cloud-only photos: ONLY include if a thumbnail file is already cached on disk.
        val channelId = runCatching { settingsRepository.getSnapshot().selectedChannelId }.getOrNull()
        if (channelId != null && channelId != 0L) {
            val cloudFiles = runCatching { cloudFileDao.getAllFilesForChannel(channelId) }.getOrDefault(emptyList())
            for (cloud in cloudFiles) {
                if (!cloud.isImage) continue
                if (!UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloud)) continue
                val thumbPath = cloud.thumbnailLocalPath?.takeIf { it.isNotBlank() } ?: continue
                val thumbExists = VerifiedMediaPathCache.peekIfKnownValid(thumbPath)
                    ?: runCatching {
                        val f = File(thumbPath)
                        f.exists() && f.isFile && f.length() > 0L
                    }.getOrDefault(false)
                if (!thumbExists) continue

                val keyPair = cloud.originalFilename.trim().lowercase(Locale.US) to cloud.fileSize
                if (cloud.fileSize > 0L && keyPair in coveredNameSizes) continue

                val sig = "cloud:${cloud.fileSize}:${cloud.versionNumber}:${thumbPath.hashCode()}"
                candidates.add(
                    FaceScanCandidate(
                        photoKey = "cloud_${cloud.internalId}",
                        sourceSignature = sig,
                        timestampMs = UnifiedGalleryMerger.resolveCloudMediaTimestampMs(cloud),
                        localUriString = null,
                        cachedCloudThumbPath = thumbPath,
                        contentHash = cloud.sha256Hash
                    )
                )
            }
        }

        return candidates
    }

    companion object {
        private const val TAG = "FaceScanWorker"
        private const val BATCH_SIZE = 20
        const val UNIQUE_WORK_NAME = "televault_people_face_scan"
    }
}

@Singleton
class FaceScanScheduler @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context
) {
    fun enqueueScan(replace: Boolean = false) {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<FaceScanWorker>()
            .setConstraints(constraints)
            .addTag(FaceScanWorker.UNIQUE_WORK_NAME)
            .build()
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(
            FaceScanWorker.UNIQUE_WORK_NAME,
            policy,
            request
        )
    }
}
