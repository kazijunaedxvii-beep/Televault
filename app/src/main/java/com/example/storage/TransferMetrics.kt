package com.example.storage

import com.example.core.util.CloudFileCategory
import com.example.core.util.CloudFileClassifier
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class OverallTransferStats(
    val activeCount: Int = 0,
    val queuedCount: Int = 0,
    val completedCount: Int = 0,
    val failedCount: Int = 0,
    val cancelledCount: Int = 0,
    val totalActiveBytes: Long = 0L,
    val transferredActiveBytes: Long = 0L,
    val combinedSpeedBytesPerSec: Long = 0L
) {
    val hasInFlightTransfers: Boolean
        get() = (activeCount + queuedCount) > 0

    val progressFraction: Float
        get() = if (totalActiveBytes > 0L) {
            (transferredActiveBytes.toDouble() / totalActiveBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).roundToInt().coerceIn(0, 100)

    val remainingBytes: Long
        get() = (totalActiveBytes - transferredActiveBytes).coerceAtLeast(0L)
}

/**
 * Thread-safe EWMA speed tracker that prevents 0 B/s flickering between sub-500ms TDLib updates
 * and resets smoothly if a transfer is restarted or retried.
 */
class TransferSpeedTracker {
    private data class TrackState(
        var windowStartMs: Long,
        var windowStartBytes: Long,
        var lastBytes: Long,
        var lastUpdateMs: Long,
        var smoothedBps: Long
    )

    private val states = ConcurrentHashMap<String, TrackState>()

    fun recordAndComputeBps(
        key: String,
        currentBytes: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val safeBytes = currentBytes.coerceAtLeast(0L)
        val state = states[key]
        if (state == null) {
            states[key] = TrackState(
                windowStartMs = nowMs,
                windowStartBytes = safeBytes,
                lastBytes = safeBytes,
                lastUpdateMs = nowMs,
                smoothedBps = 0L
            )
            return 0L
        }

        synchronized(state) {
            // Reset if transfer restarted from fewer bytes
            if (safeBytes < state.lastBytes) {
                state.windowStartMs = nowMs
                state.windowStartBytes = safeBytes
                state.lastBytes = safeBytes
                state.lastUpdateMs = nowMs
                state.smoothedBps = 0L
                return 0L
            }

            state.lastBytes = safeBytes
            val dtMs = nowMs - state.windowStartMs
            val deltaBytes = safeBytes - state.windowStartBytes
            if (dtMs >= 450L && deltaBytes > 0L) {
                val instantBps = ((deltaBytes.toDouble() * 1000.0) / dtMs.toDouble()).roundToLong()
                val nextSmoothed = if (state.smoothedBps <= 0L) {
                    instantBps
                } else {
                    (0.65 * state.smoothedBps + 0.35 * instantBps).roundToLong()
                }
                state.smoothedBps = nextSmoothed.coerceAtLeast(1L)
                state.windowStartMs = nowMs
                state.windowStartBytes = safeBytes
                state.lastUpdateMs = nowMs
            } else if ((nowMs - state.lastUpdateMs) > 6_000L && deltaBytes == 0L) {
                // Stalled for >6 seconds with zero progress
                state.smoothedBps = 0L
            }
            return state.smoothedBps
        }
    }

    fun getLastSpeedBps(key: String): Long = states[key]?.smoothedBps ?: 0L

    fun remove(key: String) {
        states.remove(key)
    }

    fun clear() {
        states.clear()
    }
}

object TransferMetricsFormatter {
    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe <= 0L -> "Calculating..."
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.2f GB/s", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB/s", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.0f KB/s", safe / 1024.0)
            else -> "$safe B/s"
        }
    }

    fun formatEstimatedRemaining(remainingBytes: Long, speedBytesPerSec: Long): String {
        if (remainingBytes <= 0L) return "Almost done"
        if (speedBytesPerSec <= 0L) return "Remaining time: Calculating..."
        val totalSeconds = ((remainingBytes + speedBytesPerSec - 1L) / speedBytesPerSec).coerceAtLeast(1L)
        return when {
            totalSeconds < 60L -> {
                val unit = if (totalSeconds == 1L) "second" else "seconds"
                "Remaining time: Approximately $totalSeconds $unit"
            }
            totalSeconds < 3600L -> {
                val mins = (totalSeconds + 30L) / 60L
                val unit = if (mins == 1L) "minute" else "minutes"
                "Remaining time: Approximately $mins $unit"
            }
            else -> {
                val hours = totalSeconds / 3600L
                val remMins = (totalSeconds % 3600L) / 60L
                if (remMins > 0L) {
                    "Remaining time: Approximately ${hours}h ${remMins}m"
                } else {
                    val unit = if (hours == 1L) "hour" else "hours"
                    "Remaining time: Approximately $hours $unit"
                }
            }
        }
    }

    fun computeOverallStats(
        pendingUploads: List<PendingUploadEntity>,
        transferRecords: List<TransferRecordEntity>
    ): OverallTransferStats {
        val recordMap = transferRecords.associateBy { it.transferId }
        val pendingIds = pendingUploads.map { "up_${it.uploadId}" }.toSet()

        var activeCount = 0
        var queuedCount = 0
        var completedCount = 0
        var failedCount = 0
        var cancelledCount = 0
        var totalBytes = 0L
        var transferredBytes = 0L
        var combinedSpeed = 0L

        for (pending in pendingUploads) {
            val rec = recordMap["up_${pending.uploadId}"]
            val transferred = maxOf(pending.bytesUploaded, rec?.transferredBytes ?: 0L)
                .coerceAtMost(pending.fileSize.coerceAtLeast(0L))
            when (pending.status) {
                SyncStatus.UPLOADING.name -> {
                    activeCount++
                    totalBytes += pending.fileSize.coerceAtLeast(0L)
                    transferredBytes += transferred
                    combinedSpeed += (rec?.speedBytesPerSec ?: 0L).coerceAtLeast(0L)
                }
                SyncStatus.PENDING.name -> {
                    queuedCount++
                    totalBytes += pending.fileSize.coerceAtLeast(0L)
                    transferredBytes += transferred
                }
                SyncStatus.FAILED.name -> failedCount++
            }
        }

        for (rec in transferRecords) {
            // Avoid double-counting uploads still tracked in pendingUploads
            if (rec.direction == TransferDirection.UPLOAD.name && rec.transferId in pendingIds) {
                continue
            }
            when (rec.status) {
                TransferStatus.ACTIVE.name,
                TransferStatus.RETRYING.name -> {
                    activeCount++
                    totalBytes += rec.totalBytes.coerceAtLeast(0L)
                    transferredBytes += rec.transferredBytes.coerceIn(0L, rec.totalBytes.coerceAtLeast(rec.transferredBytes))
                    combinedSpeed += rec.speedBytesPerSec.coerceAtLeast(0L)
                }
                TransferStatus.PENDING.name,
                TransferStatus.PAUSED.name,
                TransferStatus.WAITING_FOR_NETWORK.name -> {
                    queuedCount++
                    totalBytes += rec.totalBytes.coerceAtLeast(0L)
                    transferredBytes += rec.transferredBytes.coerceIn(0L, rec.totalBytes.coerceAtLeast(rec.transferredBytes))
                }
                TransferStatus.COMPLETED.name -> completedCount++
                TransferStatus.FAILED.name -> failedCount++
                TransferStatus.CANCELLED.name -> cancelledCount++
            }
        }

        return OverallTransferStats(
            activeCount = activeCount,
            queuedCount = queuedCount,
            completedCount = completedCount,
            failedCount = failedCount,
            cancelledCount = cancelledCount,
            totalActiveBytes = totalBytes,
            transferredActiveBytes = transferredBytes.coerceAtMost(totalBytes),
            combinedSpeedBytesPerSec = combinedSpeed
        )
    }
}

/**
 * Single source of truth for transfer category, source, destination labels, and deterministic
 * idempotency keys across uploads, downloads, Keep Offline pins, and Share Sheet imports.
 */
object TransferMetadataHelper {
    const val SOURCE_CLOUD = "TeleVault Cloud"
    const val SOURCE_DEVICE = "Device"
    const val SOURCE_SHARE_SHEET = "Share Sheet"

    fun resolveCategory(mimeType: String?, fileName: String?): CloudFileCategory =
        CloudFileClassifier.classifyMeta(mimeType, fileName)

    fun resolveUploadDestination(mimeType: String?, fileName: String?): String =
        resolveCategory(mimeType, fileName).displayLabel

    fun resolveDownloadDestination(
        mimeType: String?,
        fileName: String?,
        pinOffline: Boolean,
        exportToGallery: Boolean
    ): String {
        val cat = resolveCategory(mimeType, fileName)
        return when {
            exportToGallery && cat == CloudFileCategory.VIDEO -> "Movies/TeleVault"
            exportToGallery -> "Pictures/TeleVault"
            pinOffline && cat == CloudFileCategory.MUSIC -> "Offline & Music/TeleVault"
            pinOffline && (cat == CloudFileCategory.DOCUMENT || cat == CloudFileCategory.ARCHIVE || cat == CloudFileCategory.OTHER) ->
                "Offline & Downloads/TeleVault"
            pinOffline -> "Offline Vault"
            else -> "Device Cache"
        }
    }

    fun downloadIdempotencyKey(internalId: String): String = "dl:$internalId"

    fun uploadIdempotencyKey(uploadId: String, sha256: String? = null): String =
        if (!sha256.isNullOrBlank()) "up:sha:${sha256.lowercase()}" else "up:id:$uploadId"

    fun shareIntentIdempotencyKey(uriStrings: List<String>, sha256: String? = null): String =
        if (!sha256.isNullOrBlank()) {
            "share:sha:${sha256.lowercase()}"
        } else {
            val joined = uriStrings.sorted().joinToString("|")
            "share:uri:${joined.hashCode().toUInt().toString(16)}"
        }

    fun isNetworkFailure(error: Throwable?): Boolean {
        if (error == null) return false
        if (error is java.net.UnknownHostException ||
            error is java.net.SocketTimeoutException ||
            error is java.net.ConnectException ||
            error is java.io.IOException
        ) {
            return true
        }
        val msg = error.message?.lowercase().orEmpty()
        return msg.contains("no network") ||
            msg.contains("offline") ||
            msg.contains("connection") ||
            msg.contains("timeout") ||
            msg.contains("timed out") ||
            msg.contains("network") ||
            msg.contains("unreachable") ||
            msg.contains("reset by peer")
    }
}
