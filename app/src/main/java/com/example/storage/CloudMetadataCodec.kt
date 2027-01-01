package com.example.storage

import com.example.core.security.VaultKeyEnvelope
import com.example.database.PhotoAlbumEntity
import com.example.database.VirtualFolderEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class VaultCloudManifestPayload(
    val argonMemoryKiB: Int = 32_768,
    val argonIterations: Int = 3,
    val argonParallelism: Int = 1,
    val saltBase64: String,
    val pinWrappedVk: String,
    val recoveryWrappedVk: String,
    val isPasswordMode: Boolean = false,
    val encryptedIndexBase64: String,
    val entryCount: Int,
    val revision: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toKeyEnvelope(recoveryConfirmed: Boolean = true): VaultKeyEnvelope = VaultKeyEnvelope(
        version = 2,
        argonMemoryKiB = argonMemoryKiB,
        argonIterations = argonIterations,
        argonParallelism = argonParallelism,
        saltBase64 = saltBase64,
        pinWrappedVk = pinWrappedVk,
        recoveryWrappedVk = recoveryWrappedVk,
        isPasswordMode = isPasswordMode,
        recoveryConfirmed = recoveryConfirmed,
        revision = revision,
        updatedAt = updatedAt
    )
}

@Serializable
data class VaultManifestDocHeader(
    val version: Int = 1,
    val revision: Int = 1,
    val entryCount: Int = 0
)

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
    val colorHex: String = "#C9CCD6",
    val colorId: String? = null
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
                    colorHex = it.colorHex,
                    colorId = it.colorId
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

    const val TELEVAULT_VAULT_MANIFEST_PREFIX = "[TELEVAULT_VAULT_V1]"
    const val TELEVAULT_VAULT_DOC_PREFIX = "[TELEVAULT_VAULT_DOC_V1]"
    const val TELEVAULT_OPAQUE_PREFIX = "[TELEVAULT_VAULT_ITEM_V1]"

    fun encodeVaultManifestText(payload: VaultCloudManifestPayload): String {
        return "$TELEVAULT_VAULT_MANIFEST_PREFIX\n${json.encodeToString(payload)}"
    }

    fun decodeVaultManifestText(text: String?): VaultCloudManifestPayload? {
        if (text.isNullOrBlank()) return null
        val idx = text.indexOf(TELEVAULT_VAULT_MANIFEST_PREFIX)
        if (idx < 0) return null
        val rawJson = text.substring(idx + TELEVAULT_VAULT_MANIFEST_PREFIX.length).trim()
        return runCatching { json.decodeFromString<VaultCloudManifestPayload>(rawJson) }.getOrNull()
    }

    fun encodeVaultManifestJson(payload: VaultCloudManifestPayload): String =
        json.encodeToString(payload)

    fun decodeVaultManifestJson(jsonStr: String?): VaultCloudManifestPayload? {
        if (jsonStr.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<VaultCloudManifestPayload>(jsonStr.trim()) }.getOrNull()
    }

    fun encodeVaultManifestFileCaption(header: VaultManifestDocHeader): String {
        return "$TELEVAULT_VAULT_DOC_PREFIX\n${json.encodeToString(header)}"
    }

    fun decodeVaultManifestFileCaption(caption: String?): VaultManifestDocHeader? {
        if (caption.isNullOrBlank()) return null
        val idx = caption.indexOf(TELEVAULT_VAULT_DOC_PREFIX)
        if (idx < 0) return null
        val rawJson = caption.substring(idx + TELEVAULT_VAULT_DOC_PREFIX.length).trim()
        return runCatching { json.decodeFromString<VaultManifestDocHeader>(rawJson) }.getOrNull()
    }

    fun encodeOpaqueVaultCaption(internalId: String, partIndex: Int = -1): String {
        return if (partIndex >= 0) {
            "$TELEVAULT_OPAQUE_PREFIX\npart:$partIndex\nid:$internalId"
        } else {
            "$TELEVAULT_OPAQUE_PREFIX\nid:$internalId"
        }
    }

    fun isLegacyPlaintextVaultCaption(caption: String?): Boolean {
        if (caption.isNullOrBlank()) return false
        if (caption.contains(TELEVAULT_OPAQUE_PREFIX) ||
            caption.contains(TELEVAULT_VAULT_MANIFEST_PREFIX) ||
            caption.contains(TELEVAULT_VAULT_DOC_PREFIX)
        ) {
            return false
        }
        return caption.contains("[VAULT]") || caption.contains("[AES256]")
    }

    fun isVaultMessage(caption: String?): Boolean {
        if (caption.isNullOrBlank()) return false
        return caption.contains(TELEVAULT_OPAQUE_PREFIX) ||
            caption.contains(TELEVAULT_VAULT_MANIFEST_PREFIX) ||
            caption.contains(TELEVAULT_VAULT_DOC_PREFIX) ||
            isLegacyPlaintextVaultCaption(caption)
    }
}
