package com.example.core.util

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.DecimalFormat
import kotlin.math.log10
import kotlin.math.pow

data class CopyHashResult(
    val bytesCopied: Long,
    val sha256: String
)

object HashUtils {

    private const val STREAM_BUFFER_BYTES = 64 * 1024

    fun sha256(file: File): String {
        return file.inputStream().use { sha256(it) }
    }

    fun sha256(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var bytesRead = inputStream.read(buffer)
        while (bytesRead >= 0) {
            if (bytesRead > 0) {
                digest.update(buffer, 0, bytesRead)
            }
            bytesRead = inputStream.read(buffer)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Streams bytes from [inputStream] into [outputStream] in fixed 64 KB chunks while computing
     * SHA-256 in a single pass so large videos never load into RAM or get read twice.
     */
    fun sha256AndCopy(inputStream: InputStream, outputStream: OutputStream): CopyHashResult {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var totalBytes = 0L
        var bytesRead = inputStream.read(buffer)
        while (bytesRead >= 0) {
            if (bytesRead > 0) {
                digest.update(buffer, 0, bytesRead)
                outputStream.write(buffer, 0, bytesRead)
                totalBytes += bytesRead
            }
            bytesRead = inputStream.read(buffer)
        }
        outputStream.flush()
        return CopyHashResult(
            bytesCopied = totalBytes,
            sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
            .coerceIn(0, units.lastIndex)
        val formatter = DecimalFormat("#,##0.#")
        return "${formatter.format(bytes / 1024.0.pow(digitGroups.toDouble()))} ${units[digitGroups]}"
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return "0:00"
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hrs > 0) {
            "%d:%02d:%02d".format(hrs, mins, secs)
        } else {
            "%d:%02d".format(mins, secs)
        }
    }

    fun resolveFileMetadata(contentResolver: ContentResolver, uri: Uri): UriMetadata {
        var name: String? = null
        var size = 0L
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }
        val resolvedName = name
            ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBefore('?')?.takeIf { it.isNotBlank() }
            ?: "file_${System.currentTimeMillis()}"
        if (size <= 0L && uri.scheme.equals("file", ignoreCase = true)) {
            size = uri.path?.let { File(it).takeIf(File::exists)?.length() } ?: 0L
        }
        val detectedMime = contentResolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                resolvedName.substringAfterLast('.', "").lowercase()
            )
            ?: "application/octet-stream"
        return UriMetadata(name = resolvedName, size = size, mimeType = detectedMime)
    }

    fun sanitizeFilename(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "unnamed_file" }
    }
}

data class UriMetadata(
    val name: String,
    val size: Long,
    val mimeType: String
)
