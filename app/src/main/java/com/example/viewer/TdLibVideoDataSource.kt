package com.example.viewer

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.example.telegram.TdLibFileStatus
import com.example.telegram.TdLibGateway
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Custom Media3 [BaseDataSource] that streams video bytes directly from Telegram via TDLib
 * progressive offset/limit downloads (`DownloadFile(..., offset, limit, synchronous = false)`),
 * supporting arbitrary seek offsets without saving a permanent full file to phone storage.
 *
 * CRITICAL CORRUPTION FIX: TDLib pre-allocates sparse files on disk, so `file.length() > position`
 * can be true for un-downloaded regions filled with zeroes. Reading past TDLib's verified
 * contiguous prefix (`[downloadOffset, downloadOffset + downloadedPrefixSize)`) feeds corrupted
 * zeroed frames into MediaCodec (producing coloured lines / frozen frames). Every read is
 * strictly clamped to [computeVerifiedContiguousBytes].
 */
@OptIn(UnstableApi::class)
class TdLibVideoDataSource(
    private val tdLibGateway: TdLibGateway,
    private val fileId: Int,
    private val knownSize: Long,
    private val deleteTdLibTempOnClose: Boolean = true
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val tdLibGateway: TdLibGateway,
        private val fileId: Int,
        private val knownSize: Long,
        private val deleteTdLibTempOnClose: Boolean = true
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = TdLibVideoDataSource(
            tdLibGateway = tdLibGateway,
            fileId = fileId,
            knownSize = knownSize,
            deleteTdLibTempOnClose = deleteTdLibTempOnClose
        )
    }

    private var currentUri: Uri? = null
    private var opened = false

    @Volatile
    private var closed = false
    private var readPosition = 0L
    private var totalLength: Long = knownSize
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var randomAccessFile: RandomAccessFile? = null
    private var localPath: String = ""
    private var lastRequestedWindowStart = -1L
    private var lastRequestedWindowEnd = -1L
    private var verifiedFile: File? = null
    private var verifiedStartOffset = -1L
    private var verifiedEndOffset = -1L
    private var isFileCompleted = false

    override fun open(dataSpec: DataSpec): Long {
        closed = false
        currentUri = dataSpec.uri
        transferInitializing(dataSpec)
        return openRange(
            position = dataSpec.position,
            requestedLength = dataSpec.length,
            dataSpec = dataSpec
        )
    }

    internal fun openRange(
        position: Long,
        requestedLength: Long = C.LENGTH_UNSET.toLong(),
        dataSpec: DataSpec? = null
    ): Long {
        closed = false
        val initialStatus = runBlocking {
            val status = tdLibGateway.getFileStatus(fileId).getOrNull()
            if (status != null) {
                val resolvedLen = when {
                    status.size > 0L -> status.size
                    status.expectedSize > 0L -> status.expectedSize
                    else -> knownSize
                }
                if (resolvedLen > 0L) totalLength = resolvedLen
                if (status.localPath.isNotBlank()) localPath = status.localPath
                val existingLocal = status.localPath.takeIf { it.isNotBlank() }?.let(::File)
                val existingLen = if (existingLocal != null && existingLocal.exists()) existingLocal.length() else 0L
                val alreadyReady = computeVerifiedContiguousBytes(status, existingLen, position) > 0L
                if (alreadyReady) {
                    return@runBlocking status
                }
            }
            val windowSize = if (totalLength > 0L) {
                min(READ_AHEAD_CHUNK_BYTES, (totalLength - position).coerceAtLeast(1L))
            } else {
                READ_AHEAD_CHUNK_BYTES
            }
            tdLibGateway.downloadFileRange(
                fileId = fileId,
                priority = 32,
                offset = position,
                limit = windowSize
            ).getOrNull()
        }

        if (initialStatus != null) {
            val resolvedLen = when {
                initialStatus.size > 0L -> initialStatus.size
                initialStatus.expectedSize > 0L -> initialStatus.expectedSize
                else -> totalLength
            }
            if (resolvedLen > 0L) totalLength = resolvedLen
            if (initialStatus.localPath.isNotBlank()) localPath = initialStatus.localPath
            isFileCompleted = initialStatus.isDownloadingCompleted
            updateVerifiedRange(initialStatus)
        } else {
            verifiedStartOffset = -1L
            verifiedEndOffset = -1L
        }

        if (totalLength > 0L && position > totalLength) {
            throw IOException(EOFException())
        }

        readPosition = position
        lastRequestedWindowStart = position
        lastRequestedWindowEnd = position + READ_AHEAD_CHUNK_BYTES

        bytesRemaining = when {
            requestedLength != C.LENGTH_UNSET.toLong() -> requestedLength
            totalLength > 0L -> (totalLength - position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        opened = true
        if (dataSpec != null) {
            transferStarted(dataSpec)
        }
        return bytesRemaining
    }

    private fun updateVerifiedRange(status: TdLibFileStatus) {
        val file = localPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() } ?: return
        val fileLen = file.length()
        if (fileLen <= 0L) return
        verifiedFile = file
        isFileCompleted = status.isDownloadingCompleted
        if (status.isDownloadingCompleted) {
            verifiedStartOffset = 0L
            verifiedEndOffset = fileLen
        } else if (status.downloadedPrefixSize > 0L) {
            val prefixStart = status.downloadOffset.coerceAtLeast(0L)
            val prefixEnd = min(fileLen, prefixStart + status.downloadedPrefixSize)
            if (prefixEnd > prefixStart) {
                verifiedStartOffset = prefixStart
                verifiedEndOffset = prefixEnd
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (closed) throw IOException("Video data source closed")
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        if (totalLength > 0L && readPosition >= totalLength) return C.RESULT_END_OF_INPUT

        val maxToRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            min(length.toLong(), bytesRemaining).toInt()
        }
        if (maxToRead <= 0) return C.RESULT_END_OF_INPUT

        // Trigger read-ahead only when the next chunk is not yet verified on disk
        val needReadAhead = !isFileCompleted &&
            (verifiedEndOffset < readPosition + PREFETCH_THRESHOLD_BYTES) &&
            (readPosition < lastRequestedWindowStart || readPosition + PREFETCH_THRESHOLD_BYTES > lastRequestedWindowEnd)
        if (needReadAhead) {
            val nextStart = readPosition
            val nextLimit = if (totalLength > 0L) {
                min(READ_AHEAD_CHUNK_BYTES, (totalLength - nextStart).coerceAtLeast(1L))
            } else {
                READ_AHEAD_CHUNK_BYTES
            }
            runBlocking {
                val curStatus = tdLibGateway.getFileStatus(fileId).getOrNull()
                if (curStatus != null) updateVerifiedRange(curStatus)
                if (curStatus == null || !curStatus.isDownloadingCompleted) {
                    tdLibGateway.downloadFileRange(
                        fileId = fileId,
                        priority = 32,
                        offset = nextStart,
                        limit = nextLimit
                    )
                }
            }
            lastRequestedWindowStart = nextStart
            lastRequestedWindowEnd = nextStart + nextLimit
        }

        val (readyFile, verifiedAvailable) = ensureBytesAvailable(readPosition)
            ?: return C.RESULT_END_OF_INPUT

        val safeReadLen = min(maxToRead.toLong(), verifiedAvailable).toInt().coerceAtLeast(1)

        val raf = randomAccessFile?.takeIf { localPath == readyFile.absolutePath } ?: run {
            runCatching { randomAccessFile?.close() }
            RandomAccessFile(readyFile, "r").also { randomAccessFile = it }
        }

        synchronized(raf) {
            if (closed) throw IOException("Video data source closed")
            raf.seek(readPosition)
            val bytesRead = raf.read(buffer, offset, safeReadLen)
            if (bytesRead <= 0) {
                return C.RESULT_END_OF_INPUT
            }
            readPosition += bytesRead
            if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                bytesRemaining -= bytesRead
            }
            bytesTransferred(bytesRead)
            return bytesRead
        }
    }

    private fun ensureBytesAvailable(position: Long): Pair<File, Long>? {
        val cachedFile = verifiedFile
        if (cachedFile != null && position >= verifiedStartOffset && position < verifiedEndOffset) {
            return cachedFile to (verifiedEndOffset - position)
        }
        return runBlocking {
            val deadlineMs = System.currentTimeMillis() + WAIT_TIMEOUT_MS
            var lastRetriggerMs = 0L
            while (!closed && System.currentTimeMillis() < deadlineMs) {
                if (totalLength > 0L && position >= totalLength) {
                    return@runBlocking null
                }
                val status = tdLibGateway.getFileStatus(fileId).getOrNull()
                if (status != null) {
                    val resolvedLen = when {
                        status.size > 0L -> status.size
                        status.expectedSize > 0L -> status.expectedSize
                        else -> totalLength
                    }
                    if (resolvedLen > 0L) totalLength = resolvedLen
                    if (status.localPath.isNotBlank()) localPath = status.localPath
                    updateVerifiedRange(status)

                    val file = verifiedFile ?: if (localPath.isNotBlank()) File(localPath) else null
                    if (file != null && file.exists()) {
                        val fileLen = file.length()
                        val verifiedBytes = computeVerifiedContiguousBytes(status, fileLen, position)
                        if (verifiedBytes > 0L) {
                            return@runBlocking file to verifiedBytes
                        }
                    }

                    val now = System.currentTimeMillis()
                    val needsRangeRequest = !status.isDownloadingCompleted &&
                        (!status.isDownloadingActive || status.downloadOffset > position) &&
                        (now - lastRetriggerMs >= RETRIGGER_INTERVAL_MS)
                    if (needsRangeRequest) {
                        lastRetriggerMs = now
                        val limit = if (totalLength > 0L) {
                            min(READ_AHEAD_CHUNK_BYTES, (totalLength - position).coerceAtLeast(1L))
                        } else {
                            READ_AHEAD_CHUNK_BYTES
                        }
                        tdLibGateway.downloadFileRange(
                            fileId = fileId,
                            priority = 32,
                            offset = position,
                            limit = limit
                        )
                    }
                }
                delay(35L)
            }
            if (closed) {
                throw IOException("Video stream cancelled")
            }
            val finalStatus = tdLibGateway.getFileStatus(fileId).getOrNull()
            val finalFile = if (localPath.isNotBlank()) File(localPath) else null
            if (finalStatus != null && finalFile != null && finalFile.exists()) {
                val verified = computeVerifiedContiguousBytes(finalStatus, finalFile.length(), position)
                if (verified > 0L) {
                    return@runBlocking finalFile to verified
                }
            }
            throw IOException("Timed out streaming Telegram video chunk at offset $position")
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        closed = true
        currentUri = null
        runCatching { randomAccessFile?.close() }
        randomAccessFile = null
        if (deleteTdLibTempOnClose) {
            runBlocking {
                runCatching { tdLibGateway.cancelDownloadFile(fileId) }
                val status = runCatching { tdLibGateway.getFileStatus(fileId).getOrNull() }.getOrNull()
                if (status != null && !status.isDownloadingCompleted) {
                    runCatching { tdLibGateway.deleteTdLibFile(fileId) }
                }
            }
        }
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    companion object {
        private const val READ_AHEAD_CHUNK_BYTES = 2L * 1024L * 1024L
        private const val PREFETCH_THRESHOLD_BYTES = 512L * 1024L
        private const val WAIT_TIMEOUT_MS = 25_000L
        private const val RETRIGGER_INTERVAL_MS = 650L

        /**
         * Returns the exact number of verified contiguous bytes readable at [position] without
         * ever crossing into uninitialized sparse zeros in TDLib's partial file on disk.
         */
        internal fun computeVerifiedContiguousBytes(
            status: TdLibFileStatus,
            fileLengthOnDisk: Long,
            position: Long
        ): Long {
            if (position < 0L || fileLengthOnDisk <= position) return 0L
            if (status.isDownloadingCompleted) {
                return (fileLengthOnDisk - position).coerceAtLeast(0L)
            }
            if (status.downloadedPrefixSize <= 0L) return 0L
            val prefixStart = status.downloadOffset.coerceAtLeast(0L)
            if (position < prefixStart) return 0L
            val prefixEnd = min(fileLengthOnDisk, prefixStart + status.downloadedPrefixSize)
            return (prefixEnd - position).coerceAtLeast(0L)
        }

        fun buildCloudStreamUriString(fileId: Int, internalId: String, fileSize: Long = 0L): String =
            buildString {
                append("televault-stream://tdlib/").append(fileId).append('/').append(internalId)
                if (fileSize > 0L) append("?size=").append(fileSize)
            }

        fun buildCloudStreamUri(fileId: Int, internalId: String, fileSize: Long = 0L): Uri =
            Uri.parse(buildCloudStreamUriString(fileId, internalId, fileSize))
    }
}
