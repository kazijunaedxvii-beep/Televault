package com.example.people.data

import androidx.compose.runtime.Immutable
import com.example.people.domain.FaceClusterEngine
import com.example.people.engine.FaceScanScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class PeoplePersonUi(
    val id: String,
    val name: String?,
    val coverThumbPath: String?,
    val photoCount: Int
) {
    val displayName: String
        get() = name?.trim()?.takeIf { it.isNotEmpty() } ?: "Add name"

    val hasCustomName: Boolean
        get() = !name.isNullOrBlank()
}

@Immutable
data class PeopleUiState(
    val people: List<PeoplePersonUi> = emptyList(),
    val isScanning: Boolean = false,
    val scannedPhotos: Int = 0,
    val totalPhotos: Int = 0
) {
    val scanProgress: Float
        get() = if (totalPhotos > 0) (scannedPhotos.toFloat() / totalPhotos.toFloat()).coerceIn(0f, 1f) else 0f

    val shouldShowRow: Boolean
        get() = people.isNotEmpty() || isScanning
}

@Singleton
class PeopleRepository @Inject constructor(
    private val peopleDao: PeopleDao,
    private val scanScheduler: FaceScanScheduler
) {
    val peopleUiState: Flow<PeopleUiState> = combine(
        peopleDao.observeVisiblePeople(),
        peopleDao.observeScanMeta(),
        scanScheduler.observeWorkActive()
    ) { people, meta, workActive ->
        val showInitialWorkActive = workActive && (meta == null || meta.lastCompletedAt == 0L)
        PeopleUiState(
            people = people.map { p ->
                PeoplePersonUi(
                    id = p.id,
                    name = p.name,
                    coverThumbPath = p.coverThumbPath,
                    photoCount = p.faceCount
                )
            },
            isScanning = (meta?.isScanning == true) || showInitialWorkActive,
            scannedPhotos = meta?.scannedPhotos ?: 0,
            totalPhotos = meta?.totalPhotos ?: 0
        )
    }.distinctUntilChanged()

    fun observePhotoKeysForPerson(personId: String): Flow<List<String>> =
        peopleDao.observePhotoKeysForPerson(personId).distinctUntilChanged()

    fun requestIncrementalScan(replace: Boolean = false) {
        scanScheduler.enqueueScan(replace = replace)
    }

    suspend fun renamePerson(personId: String, newName: String?) = withContext(Dispatchers.IO) {
        val cleaned = newName?.trim()?.takeIf { it.isNotEmpty() }
        peopleDao.renamePerson(personId, cleaned, System.currentTimeMillis())
    }

    suspend fun hidePerson(personId: String) = withContext(Dispatchers.IO) {
        peopleDao.setPersonHidden(personId, true, System.currentTimeMillis())
    }

    suspend fun mergePeople(sourcePersonId: String, targetPersonId: String) = withContext(Dispatchers.IO) {
        if (sourcePersonId == targetPersonId) return@withContext
        val source = peopleDao.getPersonById(sourcePersonId) ?: return@withContext
        val target = peopleDao.getPersonById(targetPersonId) ?: return@withContext
        val sourceFaces = peopleDao.getFacesForPerson(sourcePersonId)
        val targetFaces = peopleDao.getFacesForPerson(targetPersonId)
        val merged = FaceClusterEngine.mergePeople(
            sourcePerson = source,
            targetPerson = target,
            sourceFaces = sourceFaces,
            targetFaces = targetFaces,
            nowMs = System.currentTimeMillis()
        )
        if (merged.updatedFaces.isNotEmpty()) {
            peopleDao.upsertFaces(merged.updatedFaces)
        }
        peopleDao.upsertPerson(merged.targetPerson)
        peopleDao.deletePersonById(merged.deletedSourcePersonId)
    }

    /**
     * Removes a wrong match ("Not this person") from [personId] for the given [photoKey].
     * Persists the rejection so future rescans never put this face back under [personId].
     */
    suspend fun removePhotoFromPerson(photoKey: String, personId: String) = withContext(Dispatchers.IO) {
        val matchingFaces = peopleDao.getFacesForPhotoAndPerson(photoKey, personId)
        if (matchingFaces.isEmpty()) return@withContext
        val allPeople = peopleDao.getAllPeople().toMutableList()
        val allFaces = peopleDao.getAllFaces().toMutableList()
        val nowMs = System.currentTimeMillis()

        for (face in matchingFaces) {
            val res = FaceClusterEngine.removeFaceFromPerson(
                face = face,
                removedFromPersonId = personId,
                allPeople = allPeople,
                allFaces = allFaces,
                nowMs = nowMs
            )
            peopleDao.updateFace(res.updatedFace)
            val faceIdx = allFaces.indexOfFirst { it.id == res.updatedFace.id }
            if (faceIdx >= 0) allFaces[faceIdx] = res.updatedFace

            for (updatedPerson in res.updatedPeople) {
                peopleDao.upsertPerson(updatedPerson)
                val pIdx = allPeople.indexOfFirst { it.id == updatedPerson.id }
                if (pIdx >= 0) allPeople[pIdx] = updatedPerson
            }
        }
    }
}
