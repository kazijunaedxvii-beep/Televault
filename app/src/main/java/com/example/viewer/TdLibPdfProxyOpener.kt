package com.example.viewer

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import com.example.telegram.TdLibFileTransferCoordinator
import com.example.telegram.TdLibGateway
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Pure seekable range-reader backed by [TdLibGateway.downloadFileRange] so Android's
 * [android.graphics.pdf.PdfRenderer] can render pages on demand directly from Telegram Cloud
 * without downloading the entire PDF or saving any permanent copy to device storage.
 */
internal class TdLibPdfRangeReader(
    private val tdLibGateway: TdLibGateway,
    private val fileId: Int,
    initialKnownSize: Long,
    private val deleteTdLibTempOnRelease: Boolean = true,
    private val timeoutMs: Long = DEFAULT_READ_TIMEOUT_MS,
    private val transferCoordinator: TdLibFileTransferCoordinator = TdLibFileTransferCoordinator.shared
) {
    @Volatile
    private var resolvedSize: Long = initialKnownSize.coerceAtLeast(0L)

    @Volatile
    private var localPath: String = ""

    @Volatile
    private var released = false

    @Volatile
    private var streamRegistered = false

    private var raf: RandomAccessFile? = null

    fun getSize(): Long {
        if (resolvedSize > 0L) return resolvedSize
        val status = runBlocking { tdLibGateway.getFileStatus(fileId).getOrNull() }
        if (status != null) {
            val len = maxOf(status.size, status.expectedSize)
            if (len > 0L) resolvedSize = len
            if (status.localPath.isNotBlank()) localPath = status.localPath
        }
        return resolvedSize
    }

    fun readAt(offset: Long, size: Int, data: ByteArray): Int {
        if (released) throw IOException("PDF reader closed")
        if (size <= 0) return 0
        val total = getSize()
        if (total > 0L && offset >= total) return 0

        val requested = if (total > 0L) {
            min(size.toLong(), (total - offset).coerceAtLeast(0L)).toInt()
        } else {
            size
        }
        if (requested <= 0) return 0

        val windowSize = if (total > 0L) {
            min(RANGE_WINDOW_BYTES, (total - offset).coerceAtLeast(requested.toLong()))
        } else {
            maxOf(RANGE_WINDOW_BYTES, requested.toLong())
        }

        val readyFile = ensureRangeAvailable(offset, requested, windowSize)
        val handle = synchronized(this) {
            if (released) throw IOException("PDF reader closed")
            val current = raf
            if (current != null && localPath == readyFile.absolutePath) {
                current
            } else {
                runCatching { current?.close() }
                RandomAccessFile(readyFile, "r").also { raf = it }
            }
        }
        return synchronized(handle) {
            if (released) throw IOException("PDF reader closed")
            handle.seek(offset)
            val bytesRead = handle.read(data, 0, requested)
            if (bytesRead < 0) 0 else bytesRead
        }
    }

    private fun ensureRangeAvailable(offset: Long, requested: Int, windowSize: Long): File {
        return runBlocking {
            if (!streamRegistered) {
                streamRegistered = true
                transferCoordinator.beginStream(fileId)
            }
            val neededEnd = offset + requested
            var status = tdLibGateway.getFileStatus(fileId).getOrNull()
            if (status != null) {
                val len = maxOf(status.size, status.expectedSize)
                if (len > 0L) resolvedSize = len
                if (status.localPath.isNotBlank()) localPath = status.localPath
            }

            if (isRangeReady(status, offset, neededEnd)) {
                return@runBlocking File(localPath)
            }

            transferCoordinator.requestStreamRange(
                tdLibGateway = tdLibGateway,
                fileId = fileId,
                priority = 32,
                offset = offset,
                limit = windowSize
            )

            val deadline = System.currentTimeMillis() + timeoutMs
            var lastRetriggerMs = System.currentTimeMillis()
            while (!released && System.currentTimeMillis() < deadline) {
                status = tdLibGateway.getFileStatus(fileId).getOrNull()
                if (status != null) {
                    val len = maxOf(status.size, status.expectedSize)
                    if (len > 0L) resolvedSize = len
                    if (status.localPath.isNotBlank()) localPath = status.localPath
                    if (isRangeReady(status, offset, neededEnd)) {
                        return@runBlocking File(localPath)
                    }
                    val now = System.currentTimeMillis()
                    if (!status.isDownloadingActive && !status.isDownloadingCompleted && now - lastRetriggerMs >= 900L) {
                        lastRetriggerMs = now
                        transferCoordinator.requestStreamRange(
                            tdLibGateway = tdLibGateway,
                            fileId = fileId,
                            priority = 32,
                            offset = offset,
                            limit = windowSize
                        )
                    }
                }
                delay(35L)
            }
            if (released) throw IOException("PDF reader closed")

            val fallbackStatus = tdLibGateway.getFileStatus(fileId).getOrNull()
            val fallbackFile = localPath.takeIf { it.isNotBlank() }?.let { File(it) }
            if (isRangeReady(fallbackStatus, offset, neededEnd) && fallbackFile != null) {
                return@runBlocking fallbackFile
            }
            throw IOException("Timed out streaming PDF range from Telegram Cloud")
        }
    }

    private fun isRangeReady(
        status: com.example.telegram.TdLibFileStatus?,
        offset: Long,
        neededEnd: Long
    ): Boolean {
        if (status == null) return false
        val path = status.localPath.ifBlank { localPath }
        if (path.isBlank()) return false
        val f = File(path)
        if (!f.exists()) return false
        val fileLen = f.length()
        if (status.isDownloadingCompleted && fileLen > offset) {
            return true
        }
        val coveredByPrefix = status.downloadOffset <= offset &&
            (status.downloadOffset + status.downloadedPrefixSize) >= neededEnd
        return coveredByPrefix && fileLen >= neededEnd
    }

    fun release() {
        released = true
        synchronized(this) {
            runCatching { raf?.close() }
            raf = null
        }
        val shouldEnd = streamRegistered || deleteTdLibTempOnRelease
        streamRegistered = false
        if (shouldEnd) {
            runBlocking {
                transferCoordinator.endStream(
                    tdLibGateway = tdLibGateway,
                    fileId = fileId,
                    deleteTempIfIdle = deleteTdLibTempOnRelease
                )
            }
        }
    }

    companion object {
        private const val RANGE_WINDOW_BYTES = 1024L * 1024L
        private const val DEFAULT_READ_TIMEOUT_MS = 25_000L
    }
}

object TdLibPdfProxyOpener {

    fun openProxyPdf(
        context: Context,
        tdLibGateway: TdLibGateway,
        fileId: Int,
        knownFileSize: Long,
        deleteTdLibTempOnRelease: Boolean = true
    ): Pair<ParcelFileDescriptor, () -> Unit> {
        val storageManager = context.getSystemService(StorageManager::class.java)
            ?: throw IllegalStateException("StorageManager unavailable")
        val handlerThread = HandlerThread("TdLibPdfProxy_$fileId").apply { start() }
        val handler = Handler(handlerThread.looper)
        val reader = TdLibPdfRangeReader(
            tdLibGateway = tdLibGateway,
            fileId = fileId,
            initialKnownSize = knownFileSize,
            deleteTdLibTempOnRelease = deleteTdLibTempOnRelease
        )

        val callback = object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long {
                val sz = reader.getSize()
                if (sz <= 0L) throw ErrnoException("onGetSize", OsConstants.EIO)
                return sz
            }

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                return try {
                    reader.readAt(offset, size, data)
                } catch (_: Throwable) {
                    throw ErrnoException("onRead", OsConstants.EIO)
                }
            }

            override fun onRelease() {
                runCatching { reader.release() }
                runCatching { handlerThread.quitSafely() }
            }
        }

        val pfd = storageManager.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            callback,
            handler
        )
        val cleanup: () -> Unit = {
            runCatching { pfd.close() }
            runCatching { reader.release() }
            runCatching { handlerThread.quitSafely() }
        }
        return pfd to cleanup
    }
}
