package com.example.people.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object FaceScanStatus {
    const val SCANNED = "SCANNED"
    const val NO_FACE = "NO_FACE"
    const val FAILED = "FAILED"
    const val SKIPPED = "SKIPPED"
}

@Entity(
    tableName = "people",
    indices = [
        Index(value = ["isHidden"]),
        Index(value = ["faceCount"])
    ]
)
data class PersonEntity(
    @PrimaryKey val id: String,
    val name: String?,
    val coverFaceId: String?,
    val coverThumbPath: String?,
    val centroidBlob: ByteArray?,
    val faceCount: Int,
    val isHidden: Boolean,
    val createdAt: Long,
    val updatedAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PersonEntity) return false
        return id == other.id &&
            name == other.name &&
            coverFaceId == other.coverFaceId &&
            coverThumbPath == other.coverThumbPath &&
            (centroidBlob contentEquals other.centroidBlob) &&
            faceCount == other.faceCount &&
            isHidden == other.isHidden &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + (coverFaceId?.hashCode() ?: 0)
        result = 31 * result + (coverThumbPath?.hashCode() ?: 0)
        result = 31 * result + (centroidBlob?.contentHashCode() ?: 0)
        result = 31 * result + faceCount
        result = 31 * result + isHidden.hashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}

@Entity(
    tableName = "face_instances",
    indices = [
        Index(value = ["photoKey"]),
        Index(value = ["personId"]),
        Index(value = ["personId", "photoTimestampMs"])
    ]
)
data class FaceInstanceEntity(
    @PrimaryKey val id: String,
    val photoKey: String,
    val personId: String?,
    val embeddingBlob: ByteArray,
    val cropPath: String?,
    val boxLeft: Float,
    val boxTop: Float,
    val boxRight: Float,
    val boxBottom: Float,
    val rejectedPersonIds: String,
    val isManuallyAssigned: Boolean,
    val photoTimestampMs: Long,
    val sourceSignature: String,
    val createdAt: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FaceInstanceEntity) return false
        return id == other.id &&
            photoKey == other.photoKey &&
            personId == other.personId &&
            embeddingBlob.contentEquals(other.embeddingBlob) &&
            cropPath == other.cropPath &&
            boxLeft == other.boxLeft &&
            boxTop == other.boxTop &&
            boxRight == other.boxRight &&
            boxBottom == other.boxBottom &&
            rejectedPersonIds == other.rejectedPersonIds &&
            isManuallyAssigned == other.isManuallyAssigned &&
            photoTimestampMs == other.photoTimestampMs &&
            sourceSignature == other.sourceSignature &&
            createdAt == other.createdAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + photoKey.hashCode()
        result = 31 * result + (personId?.hashCode() ?: 0)
        result = 31 * result + embeddingBlob.contentHashCode()
        result = 31 * result + (cropPath?.hashCode() ?: 0)
        result = 31 * result + boxLeft.hashCode()
        result = 31 * result + boxTop.hashCode()
        result = 31 * result + boxRight.hashCode()
        result = 31 * result + boxBottom.hashCode()
        result = 31 * result + rejectedPersonIds.hashCode()
        result = 31 * result + isManuallyAssigned.hashCode()
        result = 31 * result + photoTimestampMs.hashCode()
        result = 31 * result + sourceSignature.hashCode()
        result = 31 * result + createdAt.hashCode()
        return result
    }
}

@Entity(
    tableName = "face_scan_state",
    indices = [
        Index(value = ["scanStatus"])
    ]
)
data class FaceScanStateEntity(
    @PrimaryKey val photoKey: String,
    val sourceSignature: String,
    val contentHash: String,
    val faceCount: Int,
    val scanStatus: String,
    val lastScannedAt: Long,
    val errorMessage: String?
)

@Entity(tableName = "face_scan_meta")
data class FaceScanMetaEntity(
    @PrimaryKey val id: Int,
    val totalPhotos: Int,
    val scannedPhotos: Int,
    val isScanning: Boolean,
    val lastCompletedAt: Long
)
