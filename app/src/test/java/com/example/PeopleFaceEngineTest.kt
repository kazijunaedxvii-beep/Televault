package com.example

import com.example.people.data.FaceInstanceEntity
import com.example.people.data.FaceScanStateEntity
import com.example.people.data.FaceScanStatus
import com.example.people.data.PeoplePersonUi
import com.example.people.data.PeopleUiState
import com.example.people.data.PersonEntity
import com.example.people.domain.FaceClusterEngine
import com.example.people.domain.FaceEmbeddingMath
import com.example.people.domain.FaceScanCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class PeopleFaceEngineTest {

    private fun basisEmbedding(dimIndex: Int, wobble: Float = 0f): FloatArray {
        val v = FloatArray(FaceEmbeddingMath.EMBEDDING_DIM)
        v[dimIndex % v.size] = 1f
        if (wobble != 0f) {
            v[(dimIndex + 1) % v.size] = wobble
        }
        return FaceEmbeddingMath.l2Normalize(v)
    }

    private fun makeFace(
        id: String,
        photoKey: String,
        embedding: FloatArray,
        timestampMs: Long = 1000L,
        cropPath: String? = "/crops/$id.jpg",
        rejected: String = ""
    ): FaceInstanceEntity = FaceInstanceEntity(
        id = id,
        photoKey = photoKey,
        personId = null,
        embeddingBlob = FaceEmbeddingMath.toByteArray(embedding),
        cropPath = cropPath,
        boxLeft = 0.2f,
        boxTop = 0.2f,
        boxRight = 0.6f,
        boxBottom = 0.6f,
        rejectedPersonIds = rejected,
        isManuallyAssigned = false,
        photoTimestampMs = timestampMs,
        sourceSignature = "sig_$photoKey",
        createdAt = timestampMs
    )

    @Test
    fun packArgbToNchwFloatArray_usesRgbPlanesScaledBy255() {
        val planeSize = FaceEmbeddingMath.INPUT_SIZE * FaceEmbeddingMath.INPUT_SIZE
        val pixels = IntArray(planeSize)
        // Pixel 0: pure red (255, 0, 0)
        pixels[0] = (0xFF shl 24) or (255 shl 16) or (0 shl 8) or 0
        // Pixel 1: (51, 102, 204) -> (0.2, 0.4, 0.8)
        pixels[1] = (0xFF shl 24) or (51 shl 16) or (102 shl 8) or 204

        val tensor = FaceEmbeddingMath.packArgbToNchwFloatArray(pixels)
        assertEquals(3 * planeSize, tensor.size)

        // R plane
        assertEquals(1.0f, tensor[0], 1e-5f)
        assertEquals(51f / 255f, tensor[1], 1e-5f)
        // G plane
        assertEquals(0.0f, tensor[planeSize], 1e-5f)
        assertEquals(102f / 255f, tensor[planeSize + 1], 1e-5f)
        // B plane
        assertEquals(0.0f, tensor[planeSize * 2], 1e-5f)
        assertEquals(204f / 255f, tensor[planeSize * 2 + 1], 1e-5f)
    }

    @Test
    fun l2NormalizeAndCosineSimilarity_handleValidZeroAndNonFiniteVectors() {
        val norm = FaceEmbeddingMath.l2Normalize(floatArrayOf(3f, 4f))
        val length = sqrt(norm[0] * norm[0] + norm[1] * norm[1])
        assertEquals(1f, length, 1e-5f)
        assertEquals(1f, FaceEmbeddingMath.cosineSimilarity(norm, norm), 1e-5f)

        val zero = FaceEmbeddingMath.l2Normalize(floatArrayOf(0f, 0f, 0f))
        assertEquals(0f, FaceEmbeddingMath.cosineSimilarity(zero, zero), 1e-5f)

        val nanVec = floatArrayOf(Float.NaN, 1f)
        assertEquals(0f, FaceEmbeddingMath.cosineSimilarity(nanVec, floatArrayOf(1f, 1f)), 1e-5f)
        assertTrue(FaceEmbeddingMath.l2Normalize(nanVec).all { it == 0f })

        val roundTrip = FaceEmbeddingMath.fromByteArray(FaceEmbeddingMath.toByteArray(norm))
        assertEquals(norm.size, roundTrip.size)
        assertTrue(abs(norm[0] - roundTrip[0]) < 1e-6f)
        assertTrue(abs(norm[1] - roundTrip[1]) < 1e-6f)
    }

    @Test
    fun clustering_groupsSimilarFaces_separatesDifferent_andCountsMultiFacePhotosPerPerson() {
        val people = mutableListOf<PersonEntity>()
        val facesByPerson = mutableMapOf<String, MutableList<FaceInstanceEntity>>()

        val alice1 = makeFace("f1", "photo_1", basisEmbedding(0, 0.01f), timestampMs = 100L)
        val alice2 = makeFace("f2", "photo_2", basisEmbedding(0, 0.04f), timestampMs = 200L)
        val bob1 = makeFace("f3", "photo_2", basisEmbedding(10, 0.02f), timestampMs = 200L) // Same photo as alice2!

        val (_, pAlice1) = FaceClusterEngine.assignFaceToCluster(alice1, people, facesByPerson, nowMs = 100L)
        val (assignedAlice2, pAlice2) = FaceClusterEngine.assignFaceToCluster(alice2, people, facesByPerson, nowMs = 200L)
        val (assignedBob1, pBob) = FaceClusterEngine.assignFaceToCluster(bob1, people, facesByPerson, nowMs = 200L)

        assertEquals(2, people.size)
        assertEquals(pAlice1.id, pAlice2.id)
        assertEquals(pAlice1.id, assignedAlice2.personId)
        assertEquals(2, pAlice2.faceCount) // photo_1 + photo_2
        assertEquals(1, pBob.faceCount) // photo_2
        assertEquals(pBob.id, assignedBob1.personId)
        assertTrue(pAlice2.id != pBob.id)
    }

    @Test
    fun mergePeople_preservesName_combinesDistinctPhotoCount_andClearsRejectionForTarget() {
        val people = mutableListOf<PersonEntity>()
        val facesByPerson = mutableMapOf<String, MutableList<FaceInstanceEntity>>()

        val (f1, pTargetRaw) = FaceClusterEngine.assignFaceToCluster(
            makeFace("f1", "p1", basisEmbedding(0)), people, facesByPerson, nowMs = 1L
        )
        val (f2, pSourceRaw) = FaceClusterEngine.assignFaceToCluster(
            makeFace("f2", "p2", basisEmbedding(5)), people, facesByPerson, nowMs = 2L
        )
        val (f3, _) = FaceClusterEngine.assignFaceToCluster(
            makeFace("f3", "p1", basisEmbedding(5, 0.02f)), people, facesByPerson, nowMs = 3L
        )

        val targetNamed = pTargetRaw.copy(name = "Alice")
        val sourceNamed = pSourceRaw.copy(name = "Alias")

        val mergeResult = FaceClusterEngine.mergePeople(
            sourcePerson = sourceNamed,
            targetPerson = targetNamed,
            sourceFaces = listOf(f2, f3),
            targetFaces = listOf(f1),
            nowMs = 10L
        )

        assertEquals("Alice", mergeResult.targetPerson.name)
        assertEquals(sourceNamed.id, mergeResult.deletedSourcePersonId)
        // photo p1 contains both f1 and f3, photo p2 contains f2 => distinct photo count = 2
        assertEquals(2, mergeResult.targetPerson.faceCount)
        assertTrue(mergeResult.updatedFaces.all { it.personId == targetNamed.id && it.isManuallyAssigned })
    }

    @Test
    fun notThisPerson_persistsRejectionAcrossRescans_andRecomputesCount() {
        val people = mutableListOf<PersonEntity>()
        val facesByPerson = mutableMapOf<String, MutableList<FaceInstanceEntity>>()

        val (f1, p1Raw) = FaceClusterEngine.assignFaceToCluster(
            makeFace("f1", "photo_a", basisEmbedding(2)), people, facesByPerson, nowMs = 1L
        )
        val (f2, p1Updated) = FaceClusterEngine.assignFaceToCluster(
            makeFace("f2", "photo_b", basisEmbedding(2, 0.05f)), people, facesByPerson, nowMs = 2L
        )

        val removal = FaceClusterEngine.removeFaceFromPerson(
            face = f2,
            removedFromPersonId = p1Updated.id,
            allPeople = people,
            allFaces = listOf(f1, f2),
            nowMs = 3L
        )

        assertNull(removal.updatedFace.personId)
        assertTrue(FaceClusterEngine.parseRejectedIds(removal.updatedFace.rejectedPersonIds).contains(p1Raw.id))
        val updatedP1 = removal.updatedPeople.first { it.id == p1Raw.id }
        assertEquals(1, updatedP1.faceCount)

        // Attempt to re-cluster the rejected face -> must NOT match p1 again!
        val matched = FaceClusterEngine.findBestMatchingPerson(
            embedding = FaceEmbeddingMath.fromByteArray(removal.updatedFace.embeddingBlob),
            people = listOf(updatedP1),
            rejectedPersonIds = FaceClusterEngine.parseRejectedIds(removal.updatedFace.rejectedPersonIds)
        )
        assertNull(matched)

        // Verify another similar unrejected face still matches p1
        val otherMatch = FaceClusterEngine.findBestMatchingPerson(
            embedding = basisEmbedding(2, 0.03f),
            people = listOf(updatedP1),
            rejectedPersonIds = emptySet()
        )
        assertNotNull(otherMatch)
        assertEquals(p1Raw.id, otherMatch?.id)
    }

    @Test
    fun planIncrementalScan_skipsUnchanged_rescansModified_ordersNewestFirst_andPrunesDeleted() {
        val current = listOf(
            FaceScanCandidate("local_same", "sig_1", 100L, "content://1", null),
            FaceScanCandidate("local_changed", "sig_2_new", 200L, "content://2", null),
            FaceScanCandidate("local_new", "sig_3", 300L, "content://3", null)
        )
        val states = listOf(
            FaceScanStateEntity("local_same", "sig_1", "", 1, FaceScanStatus.SCANNED, 10L, null),
            FaceScanStateEntity("local_changed", "sig_2_old", "", 1, FaceScanStatus.SCANNED, 10L, null),
            FaceScanStateEntity("local_deleted", "sig_del", "", 2, FaceScanStatus.SCANNED, 10L, null)
        )

        val plan = FaceClusterEngine.planIncrementalScan(current, states)
        assertEquals(listOf("local_new", "local_changed"), plan.toScan.map { it.photoKey })
        assertEquals(listOf("local_deleted"), plan.deletedPhotoKeys)
    }

    @Test
    fun planIncrementalScan_retriesFailedAndV1NoFace_whilePreservingV1Scanned() {
        val current = listOf(
            FaceScanCandidate("p_scanned_v1", "${FaceClusterEngine.SCAN_SIGNATURE_V2_PREFIX}local:1", 400L, "content://1", null),
            FaceScanCandidate("p_noface_v1", "${FaceClusterEngine.SCAN_SIGNATURE_V2_PREFIX}local:2", 300L, "content://2", null),
            FaceScanCandidate("p_noface_v2", "${FaceClusterEngine.SCAN_SIGNATURE_V2_PREFIX}local:3", 200L, "content://3", null),
            FaceScanCandidate("p_failed_v2", "${FaceClusterEngine.SCAN_SIGNATURE_V2_PREFIX}local:4", 100L, "content://4", null)
        )
        val states = listOf(
            FaceScanStateEntity("p_scanned_v1", "local:1", "", 1, FaceScanStatus.SCANNED, 10L, null),
            FaceScanStateEntity("p_noface_v1", "local:2", "", 0, FaceScanStatus.NO_FACE, 10L, null),
            FaceScanStateEntity("p_noface_v2", "${FaceClusterEngine.SCAN_SIGNATURE_V2_PREFIX}local:3", "", 0, FaceScanStatus.NO_FACE, 10L, null),
            FaceScanStateEntity("p_failed_v2", "${FaceClusterEngine.SCAN_SIGNATURE_V2_PREFIX}local:4", "", 0, FaceScanStatus.FAILED, 10L, "boom")
        )

        val plan = FaceClusterEngine.planIncrementalScan(current, states)
        assertEquals(listOf("p_noface_v1", "p_failed_v2"), plan.toScan.map { it.photoKey })
        assertTrue(plan.deletedPhotoKeys.isEmpty())
    }

    @Test
    fun peopleUiState_shouldShowRow_staysVisibleWhileScanningOrWhenNoFacesFoundYet() {
        val initialEmpty = PeopleUiState()
        assertTrue(initialEmpty.shouldShowRow)
        assertFalse(initialEmpty.hasCompletedScan)

        assertTrue(PeopleUiState(isScanning = true).shouldShowRow)
        assertTrue(PeopleUiState(isScanning = false, hasCompletedScan = true, totalPhotos = 25).shouldShowRow)
        assertTrue(
            PeopleUiState(
                people = listOf(PeoplePersonUi(id = "p1", name = null, coverThumbPath = null, photoCount = 3)),
                isScanning = false,
                hasCompletedScan = true
            ).shouldShowRow
        )
    }
}
