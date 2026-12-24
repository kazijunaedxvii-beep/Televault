package com.example.storage

import com.example.database.PhotoAlbumEntity
import com.example.database.VirtualFolderEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class FileMetadataPayload(
    val internalId: String,
    val originalFilename: String,
    val mimeType: String,
    val fileSize: Long,
    val sha256Hash: String,
    val uploadTimestamp: Long,
    val folderId: String? = null,
    val folderName: String? = null,
    val relativePath: String? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val durationSeconds: Int = 0,
    val isFavorite: Boolean = false,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val isVaultLocked: Boolean = false,
    val isClientEncrypted: Boolean = false,
    val versionNumber: Int = 1,
    val aiLabels: String? = null,
    val capturedTimestamp: Long? = null
)

@Serializable
data class FolderMetadataPayload(
    val folderId: String,
    val name: String,
    val parentFolderId: String? = null,
    val createdAt: Long,
    val colorHex: String = "#C9CCD6"
)

@Serializable
data class AlbumMetadataPayload(
    val albumId: String,
    val name: String,
    val coverFileId: String? = null,
    val createdAt: Long,
    val isHidden: Boolean = false
)

@Serializable
data class CloudIndexSnapshot(
    val version: Int = 1,
    val updatedAt: Long = System.currentTimeMillis(),
    val folders: List<FolderMetadataPayload> = emptyList(),
    val albums: List<AlbumMetadataPayload> = emptyList()
)

/**
 * Serializes and parses recoverable TeleVault metadata embedded inside Telegram channel
 * message captions and index manifest messages so the entire file tree, folders, albums,
 * favorites, recycle bin, and vault state can be reconstructed from Telegram channel history.
 */
object CloudMetadataCodec {
    const val FILE_META_MARKER = "[TELEVAULT_META_V1]"
    const val INDEX_META_MARKER = "[TELEVAULT_INDEX_V1]"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encodeFileCaption(payload: FileMetadataPayload): String {
        val serialized = json.encodeToString(payload)
        val locationLine = buildString {
            append(payload.originalFilename)
            if (payload.isVaultLocked) append(" [VAULT]")
            if (payload.isClientEncrypted) append(" [AES256]")
            if (!payload.relativePath.isNullOrBlank()) {
                append(" | Path: ").append(payload.relativePath)
            } else if (!payload.folderName.isNullOrBlank()) {
                append(" | Folder: ").append(payload.folderName)
            }
            if (!payload.albumName.isNullOrBlank()) {
                append(" | Album: ").append(payload.albumName)
            }
        }
        val fullCaption = "$locationLine\n$FILE_META_MARKER$serialized"
        if (fullCaption.length <= 1024) return fullCaption

        // Keep full metadata JSON by dropping redundant location header
        val bareMeta = "$FILE_META_MARKER$serialized"
        if (bareMeta.length <= 1024) return bareMeta

        // Compact optional labels while preserving critical identifiers
        val compacted = payload.copy(
            folderName = null,
            albumName = null,
            aiLabels = payload.aiLabels?.take(80),
            relativePath = payload.relativePath?.takeLast(200)
        )
        return "$FILE_META_MARKER${json.encodeToString(compacted)}".take(1024)
    }

    fun decodeFileCaption(caption: String?): FileMetadataPayload? {
        if (caption.isNullOrBlank()) return null
        val markerIdx = caption.indexOf(FILE_META_MARKER)
        if (markerIdx < 0) return null
        val rawJson = caption.substring(markerIdx + FILE_META_MARKER.length).trim()
        return runCatching {
            json.decodeFromString<FileMetadataPayload>(rawJson)
        }.getOrNull()
    }

    fun encodeIndexMessage(
        folders: List<VirtualFolderEntity>,
        albums: List<PhotoAlbumEntity>
    ): String {
        val snapshot = CloudIndexSnapshot(
            version = 1,
            updatedAt = System.currentTimeMillis(),
            folders = folders.map {
                FolderMetadataPayload(
                    folderId = it.folderId,
                    name = it.name,
                    parentFolderId = it.parentFolderId,
                    createdAt = it.createdAt,
                    colorHex = it.colorHex
                )
            },
            albums = albums.map {
                AlbumMetadataPayload(
                    albumId = it.albumId,
                    name = it.name,
                    coverFileId = it.coverFileId,
                    createdAt = it.createdAt,
                    isHidden = it.isHidden
                )
            }
        )
        return "TeleVault Cloud Index (${folders.size} folders, ${albums.size} albums)\n$INDEX_META_MARKER${json.encodeToString(snapshot)}"
    }

    fun decodeIndexMessage(text: String?): CloudIndexSnapshot? {
        if (text.isNullOrBlank()) return null
        val markerIdx = text.indexOf(INDEX_META_MARKER)
        if (markerIdx < 0) return null
        val rawJson = text.substring(markerIdx + INDEX_META_MARKER.length).trim()
        return runCatching {
            json.decodeFromString<CloudIndexSnapshot>(rawJson)
        }.getOrNull()
    }
}
