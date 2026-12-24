package com.example.storage

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import java.io.File

/**
 * Exports downloaded offline files (music & documents/other files) into standard Android
 * public scoped-storage collections (`Music/TeleVault` and `Downloads/TeleVault`) with zero
 * legacy storage permissions so native Android File Manager, third-party players, and viewers
 * discover them immediately while TeleVault retains its own offline-pinned copy.
 */
object PublicMediaStoreExporter {

    const val SUBFOLDER_NAME = "TeleVault"

    enum class PublicTargetKind {
        AUDIO_MUSIC,
        DOCUMENT_DOWNLOAD
    }

    data class PublicExportSpec(
        val kind: PublicTargetKind,
        val safeFileName: String,
        val resolvedMimeType: String,
        val relativeFolder: String
    )

    internal fun buildExportSpec(
        displayName: String,
        mimeType: String
    ): PublicExportSpec {
        val trimmedName = HashUtils.sanitizeFilename(displayName.ifBlank { "file" })
        val resolvedMime = mimeType.trim().takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: run {
                val ext = trimmedName.substringAfterLast('.', "").lowercase()
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            }
            ?: "application/octet-stream"

        val finalName = if (trimmedName.contains('.')) {
            trimmedName
        } else {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(resolvedMime)
            if (!ext.isNullOrBlank()) "$trimmedName.$ext" else trimmedName
        }

        val isAudio = CloudHiddenFilter.isAudioMimeOrExtension(resolvedMime, finalName)
        return if (isAudio) {
            PublicExportSpec(
                kind = PublicTargetKind.AUDIO_MUSIC,
                safeFileName = finalName,
                resolvedMimeType = if (resolvedMime.startsWith("audio/", ignoreCase = true)) {
                    resolvedMime
                } else {
                    "audio/mpeg"
                },
                relativeFolder = "${Environment.DIRECTORY_MUSIC}/$SUBFOLDER_NAME"
            )
        } else {
            PublicExportSpec(
                kind = PublicTargetKind.DOCUMENT_DOWNLOAD,
                safeFileName = finalName,
                resolvedMimeType = resolvedMime,
                relativeFolder = "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER_NAME"
            )
        }
    }

    fun exportDownloadedFileToPublicStorage(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String
    ): Result<Uri> = runCatching {
        require(sourceFile.exists() && sourceFile.isFile && sourceFile.length() > 0L) {
            "Source download file does not exist or is empty"
        }
        val spec = buildExportSpec(displayName = displayName, mimeType = mimeType)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportScopedQPlus(context = context, sourceFile = sourceFile, spec = spec)
        } else {
            exportLegacyPublicDir(context = context, sourceFile = sourceFile, spec = spec)
        }
    }

    private fun exportScopedQPlus(
        context: Context,
        sourceFile: File,
        spec: PublicExportSpec
    ): Uri {
        val resolver = context.contentResolver
        val collection = when (spec.kind) {
            PublicTargetKind.AUDIO_MUSIC -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            PublicTargetKind.DOCUMENT_DOWNLOAD -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }

        val sourceLength = sourceFile.length()
        findExistingMatchingUriQPlus(
            resolver = resolver,
            collection = collection,
            fileName = spec.safeFileName,
            relativeFolder = spec.relativeFolder,
            expectedSize = sourceLength
        )?.let { return it }

        val audioMeta = if (spec.kind == PublicTargetKind.AUDIO_MUSIC) {
            extractAudioTags(sourceFile)
        } else {
            null
        }

        val titleWithoutExt = spec.safeFileName.substringBeforeLast('.', spec.safeFileName).ifBlank {
            spec.safeFileName
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, spec.safeFileName)
            put(MediaStore.MediaColumns.MIME_TYPE, spec.resolvedMimeType)
            put(MediaStore.MediaColumns.SIZE, sourceLength)
            put(MediaStore.MediaColumns.RELATIVE_PATH, spec.relativeFolder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            if (spec.kind == PublicTargetKind.AUDIO_MUSIC) {
                put(MediaStore.Audio.AudioColumns.TITLE, audioMeta?.title ?: titleWithoutExt)
                put(MediaStore.Audio.AudioColumns.IS_MUSIC, 1)
                audioMeta?.artist?.let { put(MediaStore.Audio.AudioColumns.ARTIST, it) }
                audioMeta?.album?.let { put(MediaStore.Audio.AudioColumns.ALBUM, it) }
                audioMeta?.durationMs?.takeIf { it > 0L }?.let {
                    put(MediaStore.Audio.AudioColumns.DURATION, it)
                }
            }
        }

        val insertedUri = resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore could not create entry in ${spec.relativeFolder}")

        try {
            resolver.openOutputStream(insertedUri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var read = input.read(buffer)
                    while (read >= 0) {
                        if (read > 0) out.write(buffer, 0, read)
                        read = input.read(buffer)
                    }
                    out.flush()
                }
            } ?: throw IllegalStateException("Cannot open output stream for $insertedUri")

            val commitValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(insertedUri, commitValues, null, null)
            return insertedUri
        } catch (t: Throwable) {
            runCatching { resolver.delete(insertedUri, null, null) }
            throw t
        }
    }

    private fun findExistingMatchingUriQPlus(
        resolver: ContentResolver,
        collection: Uri,
        fileName: String,
        relativeFolder: String,
        expectedSize: Long
    ): Uri? {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(fileName)
        return runCatching {
            resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val relIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val rowId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val rowSize = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                    val rowRel = if (relIdx >= 0) cursor.getString(relIdx)?.trimEnd('/') ?: "" else ""
                    if (rowRel.equals(relativeFolder, ignoreCase = true) && rowSize == expectedSize) {
                        val candidate = Uri.withAppendedPath(collection, rowId.toString())
                        val readable = runCatching {
                            resolver.openInputStream(candidate)?.use { true } ?: false
                        }.getOrDefault(false)
                        if (readable) return@use candidate
                    }
                }
                null
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun exportLegacyPublicDir(
        context: Context,
        sourceFile: File,
        spec: PublicExportSpec
    ): Uri {
        val rootDirType = when (spec.kind) {
            PublicTargetKind.AUDIO_MUSIC -> Environment.DIRECTORY_MUSIC
            PublicTargetKind.DOCUMENT_DOWNLOAD -> Environment.DIRECTORY_DOWNLOADS
        }
        val baseDir = Environment.getExternalStoragePublicDirectory(rootDirType)
        val targetDir = File(baseDir, SUBFOLDER_NAME).apply { mkdirs() }
        val targetFile = File(targetDir, spec.safeFileName)
        if (!targetFile.exists() || targetFile.length() != sourceFile.length()) {
            val part = File(targetDir, ".${spec.safeFileName}.part")
            sourceFile.inputStream().use { input ->
                part.outputStream().use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                    out.flush()
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!part.renameTo(targetFile)) {
                part.copyTo(targetFile, overwrite = true)
                part.delete()
            }
        }
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(spec.resolvedMimeType),
                null
            )
        }
        return Uri.fromFile(targetFile)
    }

    private data class AudioTags(
        val title: String?,
        val artist: String?,
        val album: String?,
        val durationMs: Long?
    )

    private fun extractAudioTags(file: File): AudioTags? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf { it.isNotBlank() }
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()?.takeIf { it.isNotBlank() }
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.trim()?.takeIf { it.isNotBlank() }
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0L }
            AudioTags(title = title, artist = artist, album = album, durationMs = durationMs)
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
}
