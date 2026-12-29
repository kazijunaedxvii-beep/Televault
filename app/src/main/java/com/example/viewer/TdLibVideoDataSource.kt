package com.example.viewer

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.example.telegram.TdLibFileStatus
import com.example.telegram.TdLibFileTransferCoordinator
import com.example.telegram.TdLibGateway
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Custom Media3 [BaseDataSource] that streams media bytes directly from Telegram via TDLib
 * progressive offset/limit downloads (`DownloadFile(..., offset, limit, synchronous = false)`),
 * supporting arbitrary seek offsets without saving a permanent full file to phone storage.
 *
 * CRITICAL CORRUPTION FIX: TDLib pre-allocates sparse files on disk, so `file.length() > position`
 * can be true for un-downloaded regions filled with zeroes. Reading past TDLib's verified
 * contiguous prefix (`[downloadOffset, downloadOffset + downloadedPrefixSize)`) feeds corrupted
 * zeroed frames into MediaCodec (producing coloured lines / frozen frames). Every read is
 * strictly clamped to [computeVerifiedContiguousBytes] or merged verified intervals.
 */
@OptIn(UnstableApi::class)
class TdLibVideoDataSource(
    private val tdLibGateway: TdLibGateway,
    private val fileId: Int,
    private val knownSize: Long,
    private val deleteTdLibTempOnClose: Boolean = true,
    private val refreshFileId: (suspend () -> Int?)? = null,
    private val transferCoordinator: TdLibFileTransferCoordinator = TdLibFileTransferCoordinator.shared
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val tdLibGateway: TdLibGateway,
        private val fileId: Int,
        private val knownSize: Long,
        private val deleteTdLibTempOnClose: Boolean = true,
        private val refreshFileId: (suspend () -> Int?)? = null,
        private val transferCoordinator: TdLibFileTransferCoordinator = TdLibFileTransferCoordinator.shared
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = TdLibVideoDataSource(
            tdLibGateway = tdLibGateway,
            fileId = fileId,
            knownSize = knownSize,
            deleteTdLibTempOnClose = deleteTdLibTempOnClose,
            refreshFileId = refreshFileId,
            transferCoordinator = transferCoordinator
        )
    }

    private data class ByteRange(val start: Long, val end: Long)

    @Volatile
    private var activeFileId: Int = fileId
    @Volatile
    private var registeredStreamFileId: Int? = null
    private var refreshAttempted: Boolean = false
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
    private val verifiedRanges = ArrayList<ByteRange>(4)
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
        if (position < 0L) {
            throw IOException("Invalid negative stream position: $position")
        }

        val initialStatus = runBlocking {
            if (registeredStreamFileId != activeFileId) {
                registeredStreamFileId?.let { prevId ->
                    transferCoordinator.endStream(tdLibGateway, prevId, deleteTempIfIdle = false)
                }
                transferCoordinator.beginStream(activeFileId)
                registeredStreamFileId = activeFileId
            }
            val statusResult = tdLibGateway.getFileStatus(activeFileId)
            val status = statusResult.getOrNull()
            if (statusResult.isFailure && !refreshAttempted && refreshFileId != null) {
                tryRefreshFileId(statusResult.exceptionOrNull())
            }
            if (status != null) {
                applyStatusMetadata(status)
                val existingLocal = status.localPath.takeIf { it.isNotBlank() }?.let(::File)
                val existingLen = if (existingLocal != null && existingLocal.exists()) existingLocal.length() else 0L
                val alreadyReady = computeVerifiedContiguousBytes(status, existingLen, position) > 0L ||
                    verifiedBytesAt(position) > 0L
                if (alreadyReady) {
                    return@runBlocking status
                }
            }
            val windowSize = computeWindowLimit(position)
            val rangeRes = transferCoordinator.requestStreamRange(
                tdLibGateway = tdLibGateway,
                fileId = activeFileId,
                priority = 32,
                offset = position,
                limit = windowSize
            )
            if (rangeRes.isFailure && !refreshAttempted && refreshFileId != null) {
                val refreshed = tryRefreshFileId(rangeRes.exceptionOrNull())
                if (refreshed) {
                    return@runBlocking transferCoordinator.requestStreamRange(
                        tdLibGateway = tdLibGateway,
                        fileId = activeFileId,
                        priority = 32,
                        offset = position,
                        limit = computeWindowLimit(position)
                    ).getOrNull()
                }
            }
            rangeRes.getOrNull()
        }

        if (initialStatus != null) {
            applyStatusMetadata(initialStatus)
        } else {
            verifiedRanges.clear()
        }

        if (totalLength > 0L && position > totalLength) {
            throw IOException(EOFException("Requested position $position exceeds length $totalLength"))
        }

        readPosition = position
        lastRequestedWindowStart = position
        lastRequestedWindowEnd = position + computeWindowLimit(position)

        bytesRemaining = when {
            requestedLength != C.LENGTH_UNSET.toLong() && totalLength > 0L ->
                min(requestedLength.coerceAtLeast(0L), (totalLength - position).coerceAtLeast(0L))
            requestedLength != C.LENGTH_UNSET.toLong() ->
                requestedLength.coerceAtLeast(0L)
            totalLength > 0L ->
                (totalLength - position).coerceAtLeast(0L)
            else ->
                C.LENGTH_UNSET.toLong()
        }

        opened = true
        if (dataSpec != null) {
            transferStarted(dataSpec)
        }
        return bytesRemaining
    }

    private suspend fun tryRefreshFileId(cause: Throwable?): Boolean {
        if (refreshAttempted) return false
        val refresher = refreshFileId ?: return false
        refreshAttempted = true
        Log.w(TAG, "Attempting one-shot TDLib fileId refresh for fileId=$activeFileId (cause=${cause?.message})")
        val freshId = runCatching { refresher() }.getOrNull()
        if (freshId != null && freshId > 0) {
            if (freshId != activeFileId) {
                Log.i(TAG, "Refreshed TDLib fileId $activeFileId -> $freshId")
                registeredStreamFileId?.let { prevId ->
                    transferCoordinator.endStream(tdLibGateway, prevId, deleteTempIfIdle = false)
                }
                activeFileId = freshId
                transferCoordinator.beginStream(freshId)
                registeredStreamFileId = freshId
                verifiedRanges.clear()
                verifiedFile = null
                localPath = ""
                isFileCompleted = false
                runCatching { randomAccessFile?.close() }
                randomAccessFile = null
                lastRequestedWindowStart = -1L
                lastRequestedWindowEnd = -1L
            }
            return true
        }
        Log.w(TAG, "TDLib fileId refresh returned null for fileId=$activeFileId")
        return false
    }

    private fun computeWindowLimit(position: Long): Long {
        return if (totalLength > 0L) {
            min(READ_AHEAD_CHUNK_BYTES, (totalLength - position).coerceAtLeast(1L))
        } else {
            READ_AHEAD_CHUNK_BYTES
        }
    }

    private fun applyStatusMetadata(status: TdLibFileStatus) {
        val resolvedLen = when {
            status.size > 0L -> maxOf(totalLength, status.size)
            status.expectedSize > 0L -> maxOf(totalLength, status.expectedSize)
            else -> totalLength
        }
        if (resolvedLen > 0L) totalLength = resolvedLen
        if (status.localPath.isNotBlank()) {
            if (localPath != status.localPath) {
                verifiedRanges.clear()
                runCatching { randomAccessFile?.close() }
                randomAccessFile = null
            }
            localPath = status.localPath
        }
        updateVerifiedRange(status)
    }

    private fun updateVerifiedRange(status: TdLibFileStatus) {
        val file = localPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() } ?: return
        val fileLen = file.length()
        if (fileLen <= 0L) return
        verifiedFile = file
        isFileCompleted = status.isDownloadingCompleted
        if (status.isDownloadingCompleted) {
            verifiedRanges.clear()
            verifiedRanges.add(ByteRange(0L, fileLen))
            return
        }
        if (status.downloadedPrefixSize > 0L) {
            val prefixStart = status.downloadOffset.coerceAtLeast(0L)
            val prefixEnd = min(fileLen, prefixStart + status.downloadedPrefixSize)
            if (prefixEnd > prefixStart) {
                addVerifiedRange(prefixStart, prefixEnd)
            }
        }
    }

    private fun addVerifiedRange(start: Long, end: Long) {
        if (end <= start) return
        var mergedStart = start
        var mergedEnd = end
        val iterator = verifiedRanges.iterator()
        while (iterator.hasNext()) {
            val existing = iterator.next()
            if (existing.end >= mergedStart && existing.start <= mergedEnd) {
                mergedStart = min(mergedStart, existing.start)
                mergedEnd = maxOf(mergedEnd, existing.end)
                iterator.remove()
            }
        }
        verifiedRanges.add(ByteRange(mergedStart, mergedEnd))
        if (verifiedRanges.size > MAX_TRACKED_RANGES) {
            verifiedRanges.sortBy { it.start }
            verifiedRanges.removeAt(0)
        }
    }

    private fun verifiedBytesAt(position: Long): Long {
        if (position < 0L) return 0L
        val file = verifiedFile ?: return 0L
        if (!file.exists()) return 0L
        val fileLen = file.length()
        if (position >= fileLen) return 0L
        if (isFileCompleted) return (fileLen - position).coerceAtLeast(0L)
        for (i in verifiedRanges.indices) {
            val r = verifiedRanges[i]
            if (position >= r.start && position < r.end) {
                return (min(fileLen, r.end) - position).coerceAtLeast(0L)
            }
        }
        return 0L
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (closed) throw IOException("Stream data source closed")
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        if (totalLength > 0L && readPosition >= totalLength) return C.RESULT_END_OF_INPUT

        val maxToRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            min(length.toLong(), bytesRemaining).toInt()
        }
        if (maxToRead <= 0) return C.RESULT_END_OF_INPUT

        // Trigger read-ahead only when bytes ahead of readPosition are not already verified on disk
        val remainingVerifiedAhead = verifiedBytesAt(readPosition)
        val needReadAhead = !isFileCompleted &&
            remainingVerifiedAhead < PREFETCH_THRESHOLD_BYTES &&
            (readPosition < lastRequestedWindowStart || readPosition + PREFETCH_THRESHOLD_BYTES > lastRequestedWindowEnd)
        if (needReadAhead) {
            val nextStart = readPosition + remainingVerifiedAhead
            if (totalLength <= 0L || nextStart < totalLength) {
                val nextLimit = computeWindowLimit(nextStart)
                runBlocking {
                    val curStatus = tdLibGateway.getFileStatus(activeFileId).getOrNull()
                    if (curStatus != null) applyStatusMetadata(curStatus)
                    val stillNeedsFetch = (curStatus == null || !curStatus.isDownloadingCompleted) &&
                        verifiedBytesAt(nextStart) == 0L
                    if (stillNeedsFetch) {
                        transferCoordinator.requestStreamRange(
                            tdLibGateway = tdLibGateway,
                            fileId = activeFileId,
                            priority = 32,
                            offset = nextStart,
                            limit = nextLimit
                        )
                    }
                }
                lastRequestedWindowStart = min(readPosition, nextStart)
                lastRequestedWindowEnd = nextStart + nextLimit
            }
        }

        val (readyFile, verifiedAvailable) = ensureBytesAvailable(readPosition)
            ?: return C.RESULT_END_OF_INPUT

        val safeReadLen = min(maxToRead.toLong(), verifiedAvailable).toInt().coerceAtLeast(1)

        val raf = randomAccessFile?.takeIf { localPath == readyFile.absolutePath } ?: run {
            runCatching { randomAccessFile?.close() }
            RandomAccessFile(readyFile, "r").also { randomAccessFile = it }
        }

        synchronized(raf) {
            if (closed) throw IOException("Stream data source closed")
            raf.seek(readPosition)
            val bytesRead = raf.read(buffer, offset, safeReadLen)
            if (bytesRead <= 0) {
                if (totalLength > 0L && readPosition < totalLength && !isFileCompleted) {
                    Log.w(TAG, "Premature EOF on partial stream fileId=$activeFileId pos=$readPosition/$totalLength len=${readyFile.length()}")
                    throw IOException("Incomplete Telegram stream chunk at offset $readPosition of $totalLength (fileId=$activeFileId)")
                }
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
        val fastBytes = verifiedBytesAt(position)
        val cachedFile = verifiedFile
        if (cachedFile != null && fastBytes > 0L) {
            return cachedFile to fastBytes
        }
        return runBlocking {
            val startMs = System.currentTimeMillis()
            val deadlineMs = startMs + WAIT_TIMEOUT_MS
            var lastProgressMs = startMs
            var lastObservedDownloaded = -1L
            var lastRetriggerMs = 0L
            var pollDelayMs = INITIAL_POLL_DELAY_MS

            while (!closed && System.currentTimeMillis() < deadlineMs) {
                if (totalLength > 0L && position >= totalLength) {
                    return@runBlocking null
                }
                val statusResult = tdLibGateway.getFileStatus(activeFileId)
                val status = statusResult.getOrNull()
                if (status != null) {
                    applyStatusMetadata(status)

                    val downloadedNow = maxOf(status.downloadedSize, status.downloadedPrefixSize)
                    if (downloadedNow > lastObservedDownloaded) {
                        lastObservedDownloaded = downloadedNow
                        lastProgressMs = System.currentTimeMillis()
                        pollDelayMs = INITIAL_POLL_DELAY_MS
                    }

                    val file = verifiedFile ?: if (localPath.isNotBlank()) File(localPath) else null
                    if (file != null && file.exists()) {
                        val fileLen = file.length()
                        val verifiedBytes = maxOf(
                            computeVerifiedContiguousBytes(status, fileLen, position),
                            verifiedBytesAt(position)
                        )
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
                        val limit = computeWindowLimit(position)
                        val rangeRes = transferCoordinator.requestStreamRange(
                            tdLibGateway = tdLibGateway,
                            fileId = activeFileId,
                            priority = 32,
                            offset = position,
                            limit = limit
                        )
                        if (rangeRes.isFailure && !refreshAttempted && refreshFileId != null) {
                            if (tryRefreshFileId(rangeRes.exceptionOrNull())) {
                                lastProgressMs = System.currentTimeMillis()
                                lastRetriggerMs = 0L
                                pollDelayMs = INITIAL_POLL_DELAY_MS
                                continue
                            }
                        }
                    }

                    if (!status.isDownloadingActive &&
                        now - lastProgressMs >= STALL_TIMEOUT_MS
                    ) {
                        if (!refreshAttempted && refreshFileId != null && tryRefreshFileId(null)) {
                            lastProgressMs = System.currentTimeMillis()
                            lastRetriggerMs = 0L
                            pollDelayMs = INITIAL_POLL_DELAY_MS
                            continue
                        }
                        Log.w(TAG, "TDLib stream stalled at offset=$position fileId=$activeFileId")
                        throw IOException("Stream stalled while downloading Telegram chunk at offset $position")
                    }
                } else if (statusResult.isFailure && !refreshAttempted && refreshFileId != null) {
                    if (tryRefreshFileId(statusResult.exceptionOrNull())) {
                        lastProgressMs = System.currentTimeMillis()
                        lastRetriggerMs = 0L
                        pollDelayMs = INITIAL_POLL_DELAY_MS
                        continue
                    }
                }

                delay(pollDelayMs)
                pollDelayMs = min(MAX_POLL_DELAY_MS, (pollDelayMs * 3L) / 2L)
            }
            if (closed) {
                throw IOException("Stream cancelled")
            }
            val finalStatus = tdLibGateway.getFileStatus(activeFileId).getOrNull()
            val finalFile = if (localPath.isNotBlank()) File(localPath) else null
            if (finalStatus != null && finalFile != null && finalFile.exists()) {
                val verified = maxOf(
                    computeVerifiedContiguousBytes(finalStatus, finalFile.length(), position),
                    verifiedBytesAt(position)
                )
                if (verified > 0L) {
                    return@runBlocking finalFile to verified
                }
            }
            Log.e(TAG, "Timed out waiting for TDLib chunk offset=$position fileId=$activeFileId")
            throw IOException("Timed out streaming Telegram chunk at offset $position (fileId=$activeFileId)")
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        closed = true
        currentUri = null
        runCatching { randomAccessFile?.close() }
        randomAccessFile = null
        val targetFileId = registeredStreamFileId ?: activeFileId
        val wasRegistered = registeredStreamFileId != null
        registeredStreamFileId = null
        if (wasRegistered || deleteTdLibTempOnClose) {
            runBlocking {
                transferCoordinator.endStream(
                    tdLibGateway = tdLibGateway,
                    fileId = targetFileId,
                    deleteTempIfIdle = deleteTdLibTempOnClose
                )
            }
        }
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    companion object {
        private const val TAG = "TdLibStreamDS"
        private const val READ_AHEAD_CHUNK_BYTES = 2L * 1024L * 1024L
        private const val PREFETCH_THRESHOLD_BYTES = 512L * 1024L
        private const val WAIT_TIMEOUT_MS = 25_000L
        private const val STALL_TIMEOUT_MS = 18_000L
        private const val RETRIGGER_INTERVAL_MS = 750L
        private const val INITIAL_POLL_DELAY_MS = 40L
        private const val MAX_POLL_DELAY_MS = 150L
        private const val MAX_TRACKED_RANGES = 12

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

        fun parseFileId(uri: Uri?): Int? =
            uri?.pathSegments?.firstOrNull()?.toIntOrNull()

        fun parseInternalId(uri: Uri?): String? =
            uri?.pathSegments?.getOrNull(1)?.takeIf { it.isNotBlank() }

        /**
         * Builds a stable cache key keyed on TeleVault's `internalId` instead of ephemeral
         * TDLib numeric `fileId`s so cached audio/video bytes remain reusable after handle refreshes.
         */
        fun buildStableCacheKey(uri: Uri?, explicitKey: String? = null): String {
            if (!explicitKey.isNullOrBlank()) return explicitKey
            val internalId = parseInternalId(uri)
            if (internalId != null) {
                val size = uri?.getQueryParameter("size")?.toLongOrNull() ?: 0L
                return if (size > 0L) "tv_stream_${internalId}_$size" else "tv_stream_$internalId"
            }
            return uri?.toString().orEmpty()
        }
    }
}
