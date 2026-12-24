package com.example.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.core.util.HashUtils
import java.io.File

object MediaStoreExporter {

    fun exportToTeleVaultMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Result<Uri> = runCatching {
        val safeName = HashUtils.sanitizeFilename(displayName)
        val resolvedMime = mimeType.ifBlank { if (isVideo) "video/mp4" else "image/jpeg" }
        val resolver = context.contentResolver
        val isAudio = resolvedMime.startsWith("audio/", ignoreCase = true)
        val collection = when {
            isVideo -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
            }
            isAudio -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                }
            }
            else -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
            }
        }

        val relativeFolder = when {
            isVideo -> "${Environment.DIRECTORY_MOVIES}/TeleVault"
            isAudio -> "${Environment.DIRECTORY_MUSIC}/TeleVault"
            else -> "${Environment.DIRECTORY_PICTURES}/TeleVault"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeFolder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val insertedUri = resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore failed to allocate destination")

        try {
            resolver.openOutputStream(insertedUri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var read = input.read(buf)
                    while (read >= 0) {
                        if (read > 0) out.write(buf, 0, read)
                        read = input.read(buf)
                    }
                    out.flush()
                }
            } ?: throw IllegalStateException("Cannot open MediaStore output stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(insertedUri, doneValues, null, null)
            }
            insertedUri
        } catch (t: Throwable) {
            runCatching { resolver.delete(insertedUri, null, null) }
            throw t
        }
    }
}
