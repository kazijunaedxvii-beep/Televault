package com.example.people.domain

import com.example.people.data.FaceInstanceEntity
import com.example.people.data.FaceScanStateEntity
import com.example.people.data.FaceScanStatus
import com.example.people.data.PersonEntity
import java.util.UUID

/**
 * Represents a candidate photo fed into the incremental face scanner.
 */
data class FaceScanCandidate(
    val photoKey: String,
    val sourceSignature: String,
    val timestampMs: Long,
    val localUriString: String?,
    val cachedCloudThumbPath: String?,
    val contentHash: String = ""
)

data class IncrementalScanPlan(
    val toScan: List<FaceScanCandidate>,
    val deletedPhotoKeys: List<String>
)

data class PersonMergeResult(
    val targetPerson: PersonEntity,
    val updatedFaces: List<FaceInstanceEntity>,
    val deletedSourcePersonId: String
)

data class FaceRemovalResult(
    val updatedFace: FaceInstanceEntity,
    val updatedPeople: List<PersonEntity>,
    val emptyPersonIdsToKeepOrClean: List<String>
)

/**
 * Pure JVM face clustering, merging, rejection preservation, and incremental scan planner.
 */
object FaceClusterEngine {
    /**
     * Cosine similarity threshold for L2-normalized MobileFaceNet float32 embeddings.
     * Tunable to balance false merges vs split clusters.
     */
    const val DEFAULT_MATCH_THRESHOLD: Float = 0.62f
    const val SCAN_SIGNATURE_V2_PREFIX: String = "v2:"

    fun parseRejectedIds(raw: String): Set<String> {
        if (raw.isBlank()) return emptySet()
        return raw.split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun formatRejectedIds(ids: Set<String>): String =
        ids.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .joinToString(",")

    /**
     * Diffs the current gallery photo list against stored [scanStates] so unchanged photos are skipped,
     * new or modified photos are queued (newest first), and deleted photos are pruned.
     */
    fun planIncrementalScan(
        currentPhotos: List<FaceScanCandidate>,
        scanStates: List<FaceScanStateEntity>
    ): IncrementalScanPlan {
        val stateByKey = scanStates.associateBy { it.photoKey }
        val currentKeys = HashSet<String>(currentPhotos.size)
        val toScan = ArrayList<FaceScanCandidate>()

        for (candidate in currentPhotos) {
            currentKeys.add(candidate.photoKey)
            val prev = stateByKey[candidate.photoKey]
            val matchesLegacyScanned = prev != null &&
                prev.scanStatus == FaceScanStatus.SCANNED &&
                candidate.sourceSignature.startsWith(SCAN_SIGNATURE_V2_PREFIX) &&
                prev.sourceSignature == candidate.sourceSignature.removePrefix(SCAN_SIGNATURE_V2_PREFIX)
            val isUnchangedAndFinal = prev != null &&
                (prev.sourceSignature == candidate.sourceSignature || matchesLegacyScanned) &&
                (prev.scanStatus == FaceScanStatus.SCANNED ||
                    (prev.scanStatus == FaceScanStatus.NO_FACE && prev.sourceSignature == candidate.sourceSignature))
            if (!isUnchangedAndFinal) {
                toScan.add(candidate)
            }
        }
        toScan.sortByDescending { it.timestampMs }

        val deletedKeys = scanStates
            .asSequence()
            .map { it.photoKey }
            .filter { it !in currentKeys }
            .toList()

        return IncrementalScanPlan(
            toScan = toScan,
            deletedPhotoKeys = deletedKeys
        )
    }

    /**
     * Finds the best matching person for [embedding], respecting [rejectedPersonIds].
     * Hidden people are still eligible so their faces are not recreated as new unknown clusters on rescans.
     */
    fun findBestMatchingPerson(
        embedding: FloatArray,
        people: List<PersonEntity>,
        rejectedPersonIds: Set<String> = emptySet(),
        threshold: Float = DEFAULT_MATCH_THRESHOLD
    ): PersonEntity? {
        var bestPerson: PersonEntity? = null
        var bestScore = threshold
        for (person in people) {
            if (person.id in rejectedPersonIds) continue
            val centroid = FaceEmbeddingMath.fromByteArray(person.centroidBlob)
            if (centroid.size != embedding.size || centroid.isEmpty()) continue
            val score = FaceEmbeddingMath.cosineSimilarity(embedding, centroid)
            if (score >= bestScore) {
                bestScore = score
                bestPerson = person
            }
        }
        return bestPerson
    }

    /**
     * Assigns a single detected face to an existing cluster or creates a new [PersonEntity],
     * preserving existing names, hidden flags, and rejections.
     * Mutates [mutablePeople] in place so subsequent faces in the same batch can match it immediately.
     */
    fun assignFaceToCluster(
        rawFace: FaceInstanceEntity,
        mutablePeople: MutableList<PersonEntity>,
        allFacesByPerson: MutableMap<String, MutableList<FaceInstanceEntity>>,
        nowMs: Long,
        threshold: Float = DEFAULT_MATCH_THRESHOLD
    ): Pair<FaceInstanceEntity, PersonEntity> {
        val embedding = FaceEmbeddingMath.l2Normalize(
            FaceEmbeddingMath.fromByteArray(rawFace.embeddingBlob)
        )
        val rejected = parseRejectedIds(rawFace.rejectedPersonIds)
        val matched = findBestMatchingPerson(
            embedding = embedding,
            people = mutablePeople,
            rejectedPersonIds = rejected,
            threshold = threshold
        )

        val normBlob = FaceEmbeddingMath.toByteArray(embedding)
        if (matched != null) {
            val assignedFace = rawFace.copy(
                personId = matched.id,
                embeddingBlob = normBlob
            )
            val clusterFaces = allFacesByPerson.getOrPut(matched.id) { mutableListOf() }
            clusterFaces.removeAll { it.id == assignedFace.id }
            clusterFaces.add(assignedFace)

            val refreshedPerson = recomputePersonSummary(matched, clusterFaces, nowMs)
            val idx = mutablePeople.indexOfFirst { it.id == matched.id }
            if (idx >= 0) mutablePeople[idx] = refreshedPerson
            return assignedFace to refreshedPerson
        }

        val newPersonId = "person_${UUID.randomUUID()}"
        val assignedFace = rawFace.copy(
            personId = newPersonId,
            embeddingBlob = normBlob
        )
        val newPerson = PersonEntity(
            id = newPersonId,
            name = null,
            coverFaceId = assignedFace.id,
            coverThumbPath = assignedFace.cropPath,
            centroidBlob = normBlob,
            faceCount = 1,
            isHidden = false,
            createdAt = nowMs,
            updatedAt = nowMs
        )
        mutablePeople.add(newPerson)
        allFacesByPerson[newPersonId] = mutableListOf(assignedFace)
        return assignedFace to newPerson
    }

    /**
     * Recomputes centroid, distinct photo count, and best cover crop while keeping name and hidden flag.
     * Note: a photo with multiple people appears once under each person.
     */
    fun recomputePersonSummary(
        person: PersonEntity,
        personFaces: List<FaceInstanceEntity>,
        nowMs: Long
    ): PersonEntity {
        if (personFaces.isEmpty()) {
            return person.copy(
                faceCount = 0,
                coverFaceId = null,
                coverThumbPath = null,
                centroidBlob = null,
                updatedAt = nowMs
            )
        }
        val embeddings = personFaces.map { FaceEmbeddingMath.fromByteArray(it.embeddingBlob) }
        val newCentroid = FaceEmbeddingMath.computeCentroid(embeddings)
        val distinctPhotoCount = personFaces.asSequence().map { it.photoKey }.distinct().count()

        // Preserve existing cover if it still belongs to this person and has a crop path;
        // otherwise pick the largest face bounding box with a crop path.
        val existingCover = person.coverFaceId?.let { cid ->
            personFaces.firstOrNull { it.id == cid && !it.cropPath.isNullOrBlank() }
        }
        val bestCover = existingCover ?: personFaces.maxByOrNull { face ->
            val area = (face.boxRight - face.boxLeft).coerceAtLeast(0f) *
                (face.boxBottom - face.boxTop).coerceAtLeast(0f)
            val hasCropBonus = if (!face.cropPath.isNullOrBlank()) 10f else 0f
            hasCropBonus + area
        }
        return person.copy(
            coverFaceId = bestCover?.id,
            coverThumbPath = bestCover?.cropPath,
            centroidBlob = FaceEmbeddingMath.toByteArray(newCentroid),
            faceCount = distinctPhotoCount,
            updatedAt = nowMs
        )
    }

    /**
     * Merges [sourcePerson] into [targetPerson].
     * Keeps [targetPerson]'s name unless blank/null (in which case it inherits [sourcePerson]'s name).
     */
    fun mergePeople(
        sourcePerson: PersonEntity,
        targetPerson: PersonEntity,
        sourceFaces: List<FaceInstanceEntity>,
        targetFaces: List<FaceInstanceEntity>,
        nowMs: Long
    ): PersonMergeResult {
        require(sourcePerson.id != targetPerson.id) { "Cannot merge a person into themselves" }
        val reassigned = sourceFaces.map { face ->
            val updatedRejected = parseRejectedIds(face.rejectedPersonIds) - targetPerson.id
            face.copy(
                personId = targetPerson.id,
                isManuallyAssigned = true,
                rejectedPersonIds = formatRejectedIds(updatedRejected)
            )
        }
        val combined = ArrayList<FaceInstanceEntity>(targetFaces.size + reassigned.size)
        val seenIds = HashSet<String>()
        for (f in targetFaces) {
            if (seenIds.add(f.id)) combined.add(f)
        }
        for (f in reassigned) {
            if (seenIds.add(f.id)) combined.add(f)
        }
        val mergedName = targetPerson.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: sourcePerson.name?.trim()?.takeIf { it.isNotEmpty() }
        val baseMerged = targetPerson.copy(
            name = mergedName,
            isHidden = targetPerson.isHidden
        )
        return PersonMergeResult(
            targetPerson = recomputePersonSummary(baseMerged, combined, nowMs),
            updatedFaces = reassigned,
            deletedSourcePersonId = sourcePerson.id
        )
    }

    /**
     * Handles "Not this person": records [removedFromPersonId] in [rejectedPersonIds] so rescans
     * never place this face back under that person, clears manual assignment, optionally re-matches
     * to another eligible non-rejected person above [threshold], and recomputes affected summaries.
     */
    fun removeFaceFromPerson(
        face: FaceInstanceEntity,
        removedFromPersonId: String,
        allPeople: List<PersonEntity>,
        allFaces: List<FaceInstanceEntity>,
        nowMs: Long,
        threshold: Float = DEFAULT_MATCH_THRESHOLD
    ): FaceRemovalResult {
        val rejected = parseRejectedIds(face.rejectedPersonIds) + removedFromPersonId
        val embedding = FaceEmbeddingMath.fromByteArray(face.embeddingBlob)
        val alternatePerson = findBestMatchingPerson(
            embedding = embedding,
            people = allPeople.filter { it.id != removedFromPersonId },
            rejectedPersonIds = rejected,
            threshold = threshold
        )
        val updatedFace = face.copy(
            personId = alternatePerson?.id,
            rejectedPersonIds = formatRejectedIds(rejected),
            isManuallyAssigned = false
        )

        val affectedIds = linkedSetOf(removedFromPersonId)
        if (alternatePerson != null) affectedIds.add(alternatePerson.id)

        val peopleById = allPeople.associateBy { it.id }
        val replacedFaces = allFaces.map { if (it.id == updatedFace.id) updatedFace else it }
        val updatedPeople = ArrayList<PersonEntity>()
        val emptyIds = ArrayList<String>()

        for (pid in affectedIds) {
            val person = peopleById[pid] ?: continue
            val clusterFaces = replacedFaces.filter { it.personId == pid }
            val updatedPerson = recomputePersonSummary(person, clusterFaces, nowMs)
            updatedPeople.add(updatedPerson)
            if (updatedPerson.faceCount == 0) emptyIds.add(pid)
        }

        return FaceRemovalResult(
            updatedFace = updatedFace,
            updatedPeople = updatedPeople,
            emptyPersonIdsToKeepOrClean = emptyIds
        )
    }
}
