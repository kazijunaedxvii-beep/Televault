package com.example.telegram

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates TDLib per-file download commands across full-file offline/export downloads and
 * progressive ExoPlayer/PDF range streams so that:
 * 1) Closing a temporary stream never cancels or deletes an active Keep Offline download.
 * 2) Streaming range requests (`offset, limit`) never leave an active full-file download
 *    permanently truncated to a partial window limit.
 * 3) Concurrent TDLib file state mutations on the same `fileId` are serialized safely.
 */
@Singleton
class TdLibFileTransferCoordinator @Inject constructor() {

    private data class FileState(
        val mutex: Mutex = Mutex(),
        var fullDownloadRefCount: Int = 0,
        var fullDownloadPriority: Int = 24,
        var streamRefCount: Int = 0
    )

    private val states = ConcurrentHashMap<Int, FileState>()

    private fun stateFor(fileId: Int): FileState =
        states.computeIfAbsent(fileId) { FileState() }

    fun hasActiveFullDownload(fileId: Int): Boolean =
        (states[fileId]?.fullDownloadRefCount ?: 0) > 0

    fun hasActiveStream(fileId: Int): Boolean =
        (states[fileId]?.streamRefCount ?: 0) > 0

    suspend fun beginFullDownload(fileId: Int, priority: Int) {
        val state = stateFor(fileId)
        state.mutex.withLock {
            state.fullDownloadRefCount++
            state.fullDownloadPriority = maxOf(state.fullDownloadPriority, priority.coerceIn(1, 32))
        }
    }

    suspend fun endFullDownload(fileId: Int) {
        val state = states[fileId] ?: return
        state.mutex.withLock {
            state.fullDownloadRefCount = (state.fullDownloadRefCount - 1).coerceAtLeast(0)
            if (state.fullDownloadRefCount == 0 && state.streamRefCount == 0) {
                states.remove(fileId, state)
            }
        }
    }

    suspend fun beginStream(fileId: Int) {
        val state = stateFor(fileId)
        state.mutex.withLock {
            state.streamRefCount++
        }
    }

    /**
     * Requests a progressive streaming byte window, skipping the TDLib `DownloadFile(offset, limit)`
     * mutation if the requested byte is already available in TDLib's verified contiguous prefix.
     */
    suspend fun requestStreamRange(
        tdLibGateway: TdLibGateway,
        fileId: Int,
        priority: Int,
        offset: Long,
        limit: Long
    ): Result<TdLibFileStatus?> {
        val state = stateFor(fileId)
        return state.mutex.withLock {
            val statusResult = tdLibGateway.getFileStatus(fileId)
            val status = statusResult.getOrNull()
            if (status != null) {
                if (status.isDownloadingCompleted) {
                    return@withLock Result.success(status)
                }
                val prefixStart = status.downloadOffset.coerceAtLeast(0L)
                val prefixEnd = prefixStart + status.downloadedPrefixSize.coerceAtLeast(0L)
                if (status.downloadedPrefixSize > 0L && offset in prefixStart until prefixEnd) {
                    return@withLock Result.success(status)
                }
            }
            tdLibGateway.downloadFileRange(
                fileId = fileId,
                priority = priority.coerceIn(1, 32),
                offset = offset.coerceAtLeast(0L),
                limit = limit.coerceAtLeast(0L)
            )
        }
    }

    /**
     * Ends a stream session on [fileId]. If a full-file download is still active, preserves the
     * TDLib handle and restores continuous (`limit = 0`) full-file downloading.
     */
    suspend fun endStream(
        tdLibGateway: TdLibGateway,
        fileId: Int,
        deleteTempIfIdle: Boolean
    ) {
        val state = states[fileId]
        if (state == null) {
            if (deleteTempIfIdle) {
                runCatching { tdLibGateway.cancelDownloadFile(fileId) }
                val status = runCatching { tdLibGateway.getFileStatus(fileId).getOrNull() }.getOrNull()
                if (status != null && !status.isDownloadingCompleted) {
                    runCatching { tdLibGateway.deleteTdLibFile(fileId) }
                }
            }
            return
        }
        state.mutex.withLock {
            state.streamRefCount = (state.streamRefCount - 1).coerceAtLeast(0)
            if (state.fullDownloadRefCount > 0) {
                runCatching {
                    tdLibGateway.downloadFileRange(
                        fileId = fileId,
                        priority = state.fullDownloadPriority.coerceIn(1, 32),
                        offset = 0L,
                        limit = 0L
                    )
                }
            } else if (state.streamRefCount == 0) {
                if (deleteTempIfIdle) {
                    runCatching { tdLibGateway.cancelDownloadFile(fileId) }
                    val status = runCatching { tdLibGateway.getFileStatus(fileId).getOrNull() }.getOrNull()
                    if (status != null && !status.isDownloadingCompleted) {
                        runCatching { tdLibGateway.deleteTdLibFile(fileId) }
                    }
                }
                states.remove(fileId, state)
            }
        }
    }

    suspend fun ensureFullDownloadContinuous(
        tdLibGateway: TdLibGateway,
        fileId: Int,
        priority: Int,
        offset: Long = 0L
    ) {
        val state = stateFor(fileId)
        state.mutex.withLock {
            state.fullDownloadPriority = maxOf(state.fullDownloadPriority, priority.coerceIn(1, 32))
            runCatching {
                tdLibGateway.downloadFileRange(
                    fileId = fileId,
                    priority = state.fullDownloadPriority,
                    offset = offset.coerceAtLeast(0L),
                    limit = 0L
                )
            }
        }
    }

    suspend fun cancelFullDownloadIfNoStream(
        tdLibGateway: TdLibGateway,
        fileId: Int,
        deleteIncompleteFile: Boolean = false
    ) {
        val state = states[fileId]
        if (state == null) {
            runCatching { tdLibGateway.cancelDownloadFile(fileId) }
            if (deleteIncompleteFile) {
                val status = runCatching { tdLibGateway.getFileStatus(fileId).getOrNull() }.getOrNull()
                if (status != null && !status.isDownloadingCompleted) {
                    runCatching { tdLibGateway.deleteTdLibFile(fileId) }
                }
            }
            return
        }
        state.mutex.withLock {
            if (state.streamRefCount == 0) {
                runCatching { tdLibGateway.cancelDownloadFile(fileId) }
                if (deleteIncompleteFile) {
                    val status = runCatching { tdLibGateway.getFileStatus(fileId).getOrNull() }.getOrNull()
                    if (status != null && !status.isDownloadingCompleted) {
                        runCatching { tdLibGateway.deleteTdLibFile(fileId) }
                    }
                }
            }
        }
    }

    fun clear() {
        states.clear()
    }

    companion object {
        val shared = TdLibFileTransferCoordinator()
    }
}
