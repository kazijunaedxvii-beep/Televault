package com.example.gallery

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForList
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.ui.theme.NeumorphicColors
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.SurfaceShadowStyle
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.VaultGlassColors
import com.example.ui.theme.neuPressed
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Exact colors and shadow specs matching the TeleVault Transfers mockups.
 * Shared theme tokens delegate directly to [NeumorphicColors] as the single source of truth.
 */
object TransfersPalette {
    // Midnight Dim dark tokens (replaces removed Dark Neumorphic)
    val DarkBackground = NeumorphicColors.MidnightDimBackground
    val DarkText = NeumorphicColors.MidnightDimText
    val DarkSecondary = NeumorphicColors.MidnightDimSecondaryText
    val DarkAccent = NeumorphicColors.FlatAccent
    val DarkError = Color(0xFFFF8A80)
    val DarkShadowDark = NeumorphicColors.MidnightDimShadow
    val DarkShadowLight = Color.Transparent
    val DarkTrack = NeumorphicColors.MidnightDimMutedSurface
    val DarkPausedProgress = Color(0xFF6B7382)

    // Soft Light flat theme
    val LightBackground = NeumorphicColors.SoftLightBackground
    val LightText = NeumorphicColors.SoftLightText
    val LightSecondary = NeumorphicColors.SoftLightSecondaryText
    val LightAccent = NeumorphicColors.FlatAccent
    val LightError = Color(0xFFB3261E)
    val LightShadowDark = NeumorphicColors.SoftLightShadow
    val LightShadowLight = Color.Transparent
    val LightTrack = NeumorphicColors.SoftLightMutedSurface
    val LightPausedProgress = Color(0xFF7D8798)
}

@Immutable
private data class ResolvedTransfersTheme(
    val isDark: Boolean,
    val background: Color,
    val cardColor: Color,
    val text: Color,
    val secondary: Color,
    val accent: Color,
    val error: Color,
    val shadowDark: Color,
    val shadowLight: Color,
    val track: Color,
    val pausedProgress: Color,
    val darkOffset: Dp,
    val darkBlur: Dp,
    val lightOffset: Dp,
    val lightBlur: Dp,
    val isFlat: Boolean,
    val shadowStyle: SurfaceShadowStyle
)

private fun transfersThemeFromPalette(colors: VaultGlassColors): ResolvedTransfersTheme =
    if (!colors.isFlat) {
        ResolvedTransfersTheme(
            isDark = false,
            background = TransfersPalette.LightBackground,
            cardColor = TransfersPalette.LightBackground,
            text = TransfersPalette.LightText,
            secondary = TransfersPalette.LightSecondary,
            accent = TransfersPalette.LightAccent,
            error = TransfersPalette.LightError,
            shadowDark = TransfersPalette.LightShadowDark,
            shadowLight = TransfersPalette.LightShadowLight,
            track = TransfersPalette.LightTrack,
            pausedProgress = TransfersPalette.LightPausedProgress,
            darkOffset = 5.dp,
            darkBlur = 12.dp,
            lightOffset = 5.dp,
            lightBlur = 12.dp,
            isFlat = false,
            shadowStyle = SurfaceShadowStyle.NEUMORPHIC
        )
    } else {
        ResolvedTransfersTheme(
            isDark = colors.isDark,
            background = colors.background,
            cardColor = colors.cardColor,
            text = colors.text,
            secondary = colors.mutedText,
            accent = colors.accent,
            error = colors.errorTint,
            shadowDark = colors.shadowDark,
            shadowLight = Color.Transparent,
            track = colors.surfaceMuted,
            pausedProgress = colors.mutedText.copy(alpha = 0.65f),
            darkOffset = if (colors.shadowStyle == SurfaceShadowStyle.SOFT) 3.dp else 2.dp,
            darkBlur = if (colors.shadowStyle == SurfaceShadowStyle.SOFT) 10.dp else 8.dp,
            lightOffset = 0.dp,
            lightBlur = 0.dp,
            isFlat = true,
            shadowStyle = colors.shadowStyle
        )
    }

enum class TransfersTab(val label: String) {
    ALL("All"),
    UPLOADS("Uploads"),
    DOWNLOADS("Downloads"),
    COMPLETED("Completed"),
    FAILED("Failed")
}

enum class TransferRowState {
    ACTIVE_UPLOAD,
    ACTIVE_DOWNLOAD,
    INITIALIZING,
    RETRYING,
    PAUSED,
    WAITING_FOR_NETWORK,
    QUEUED,
    FAILED,
    COMPLETED,
    CANCELLED
}

@Immutable
data class TransferQueueItem(
    val id: String,
    val fileName: String,
    val isUpload: Boolean,
    val state: TransferRowState,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSec: Long,
    val errorMessage: String?,
    val updatedAt: Long,
    val source: String = "",
    val destination: String = "",
    val category: String = "",
    val isKeepOffline: Boolean = false
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (transferredBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else 0f

    val remainingBytes: Long
        get() = (totalBytes - transferredBytes).coerceAtLeast(0L)

    val isInActiveSection: Boolean
        get() = state == TransferRowState.ACTIVE_UPLOAD ||
            state == TransferRowState.ACTIVE_DOWNLOAD ||
            state == TransferRowState.INITIALIZING ||
            state == TransferRowState.RETRYING ||
            state == TransferRowState.PAUSED
}

@Immutable
data class TransfersSummary(
    val totalPercent: Int,
    val progressFraction: Float,
    val totalFiles: Int,
    val activeCount: Int,
    val pausedCount: Int,
    val queuedCount: Int,
    val combinedSpeedBps: Long,
    val downloadedBytes: Long,
    val remainingBytes: Long,
    val totalBytes: Long
)

object TransfersQueueMapper {
    fun buildItems(
        pendingUploads: List<PendingUploadEntity>,
        transferRecords: List<TransferRecordEntity>
    ): List<TransferQueueItem> {
        val recordMap = transferRecords.associateBy { it.transferId }
        val pendingIds = pendingUploads.map { "up_${it.uploadId}" }.toSet()
        val items = mutableListOf<TransferQueueItem>()

        for (pending in pendingUploads) {
            val transferId = "up_${pending.uploadId}"
            val rec = recordMap[transferId]
            if (pending.status == SyncStatus.SYNCED.name ||
                rec?.status == TransferStatus.COMPLETED.name ||
                rec?.status == TransferStatus.CANCELLED.name
            ) {
                continue
            }
            val transferred = maxOf(pending.bytesUploaded, rec?.transferredBytes ?: 0L)
                .coerceIn(0L, pending.fileSize.coerceAtLeast(pending.bytesUploaded))
            val rowState = when {
                pending.status == SyncStatus.FAILED.name || rec?.status == TransferStatus.FAILED.name -> TransferRowState.FAILED
                rec?.status == TransferStatus.WAITING_FOR_NETWORK.name -> TransferRowState.WAITING_FOR_NETWORK
                rec?.status == TransferStatus.RETRYING.name -> TransferRowState.RETRYING
                rec?.status == TransferStatus.PAUSED.name -> TransferRowState.PAUSED
                pending.status == SyncStatus.UPLOADING.name -> TransferRowState.ACTIVE_UPLOAD
                else -> TransferRowState.QUEUED
            }
            items.add(
                TransferQueueItem(
                    id = transferId,
                    fileName = pending.originalFilename,
                    isUpload = true,
                    state = rowState,
                    totalBytes = pending.fileSize.coerceAtLeast(0L),
                    transferredBytes = transferred,
                    speedBytesPerSec = if (rowState == TransferRowState.ACTIVE_UPLOAD || rowState == TransferRowState.RETRYING) {
                        (rec?.speedBytesPerSec ?: 0L).coerceAtLeast(0L)
                    } else 0L,
                    errorMessage = pending.lastError ?: rec?.errorMessage,
                    updatedAt = maxOf(pending.createdAt, rec?.updatedAt ?: 0L),
                    source = rec?.source.orEmpty(),
                    destination = rec?.destination.orEmpty(),
                    category = rec?.category.orEmpty(),
                    isKeepOffline = false
                )
            )
        }

        for (rec in transferRecords) {
            if (rec.direction == TransferDirection.UPLOAD.name && rec.transferId in pendingIds) {
                continue
            }
            val rowState = when (rec.status) {
                TransferStatus.ACTIVE.name -> if (rec.direction == TransferDirection.UPLOAD.name) {
                    TransferRowState.ACTIVE_UPLOAD
                } else {
                    TransferRowState.ACTIVE_DOWNLOAD
                }
                TransferStatus.INITIALIZING.name -> TransferRowState.INITIALIZING
                TransferStatus.RETRYING.name -> TransferRowState.RETRYING
                TransferStatus.PAUSED.name -> TransferRowState.PAUSED
                TransferStatus.WAITING_FOR_NETWORK.name -> TransferRowState.WAITING_FOR_NETWORK
                TransferStatus.PENDING.name -> TransferRowState.QUEUED
                TransferStatus.FAILED.name -> TransferRowState.FAILED
                else -> continue // Exclude COMPLETED / CANCELLED from live queue view
            }
            items.add(
                TransferQueueItem(
                    id = rec.transferId,
                    fileName = rec.fileName,
                    isUpload = rec.direction == TransferDirection.UPLOAD.name,
                    state = rowState,
                    totalBytes = rec.totalBytes.coerceAtLeast(0L),
                    transferredBytes = rec.transferredBytes.coerceIn(0L, rec.totalBytes.coerceAtLeast(rec.transferredBytes)),
                    speedBytesPerSec = if (rowState == TransferRowState.ACTIVE_UPLOAD ||
                        rowState == TransferRowState.ACTIVE_DOWNLOAD ||
                        rowState == TransferRowState.RETRYING
                    ) {
                        rec.speedBytesPerSec.coerceAtLeast(0L)
                    } else 0L,
                    errorMessage = rec.errorMessage,
                    updatedAt = rec.updatedAt,
                    source = rec.source,
                    destination = rec.destination,
                    category = rec.category,
                    isKeepOffline = rec.isKeepOffline
                )
            )
        }

        val rank = { s: TransferRowState ->
            when (s) {
                TransferRowState.ACTIVE_UPLOAD -> 0
                TransferRowState.ACTIVE_DOWNLOAD -> 1
                TransferRowState.RETRYING -> 2
                TransferRowState.INITIALIZING -> 3
                TransferRowState.PAUSED -> 4
                TransferRowState.WAITING_FOR_NETWORK -> 5
                TransferRowState.QUEUED -> 6
                TransferRowState.FAILED -> 7
                TransferRowState.CANCELLED -> 8
                TransferRowState.COMPLETED -> 9
            }
        }
        return items.sortedWith(compareBy<TransferQueueItem> { rank(it.state) }.thenByDescending { it.updatedAt })
    }

    fun buildCompletedItems(transferRecords: List<TransferRecordEntity>): List<TransferQueueItem> {
        return transferRecords
            .filter {
                it.status == TransferStatus.COMPLETED.name || it.status == TransferStatus.CANCELLED.name
            }
            .sortedByDescending { it.updatedAt }
            .map { rec ->
                TransferQueueItem(
                    id = rec.transferId,
                    fileName = rec.fileName,
                    isUpload = rec.direction == TransferDirection.UPLOAD.name,
                    state = if (rec.status == TransferStatus.COMPLETED.name) {
                        TransferRowState.COMPLETED
                    } else {
                        TransferRowState.CANCELLED
                    },
                    totalBytes = rec.totalBytes.coerceAtLeast(0L),
                    transferredBytes = rec.transferredBytes.coerceIn(0L, rec.totalBytes.coerceAtLeast(rec.transferredBytes)),
                    speedBytesPerSec = 0L,
                    errorMessage = rec.errorMessage,
                    updatedAt = rec.updatedAt,
                    source = rec.source,
                    destination = rec.destination,
                    category = rec.category,
                    isKeepOffline = rec.isKeepOffline
                )
            }
    }

    fun computeSummary(items: List<TransferQueueItem>): TransfersSummary {
        var totalFiles = 0
        var activeCount = 0
        var pausedCount = 0
        var queuedCount = 0
        var totalBytes = 0L
        var transferredBytes = 0L
        var speedBps = 0L

        for (item in items) {
            when (item.state) {
                TransferRowState.ACTIVE_UPLOAD, TransferRowState.ACTIVE_DOWNLOAD -> {
                    totalFiles++
                    activeCount++
                    totalBytes += item.totalBytes
                    transferredBytes += item.transferredBytes.coerceAtMost(item.totalBytes)
                    speedBps += item.speedBytesPerSec
                }
                TransferRowState.INITIALIZING,
                TransferRowState.RETRYING -> {
                    totalFiles++
                    activeCount++
                    totalBytes += item.totalBytes
                    transferredBytes += item.transferredBytes.coerceAtMost(item.totalBytes)
                }
                TransferRowState.PAUSED -> {
                    totalFiles++
                    pausedCount++
                    totalBytes += item.totalBytes
                    transferredBytes += item.transferredBytes.coerceAtMost(item.totalBytes)
                }
                TransferRowState.QUEUED,
                TransferRowState.WAITING_FOR_NETWORK -> {
                    totalFiles++
                    queuedCount++
                    totalBytes += item.totalBytes
                    transferredBytes += item.transferredBytes.coerceAtMost(item.totalBytes)
                }
                TransferRowState.FAILED,
                TransferRowState.COMPLETED,
                TransferRowState.CANCELLED -> Unit
            }
        }
        val fraction = if (totalBytes > 0L) {
            (transferredBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else 0f
        return TransfersSummary(
            totalPercent = (fraction * 100f).roundToInt().coerceIn(0, 100),
            progressFraction = fraction,
            totalFiles = totalFiles,
            activeCount = activeCount,
            pausedCount = pausedCount,
            queuedCount = queuedCount,
            combinedSpeedBps = speedBps,
            downloadedBytes = transferredBytes,
            remainingBytes = (totalBytes - transferredBytes).coerceAtLeast(0L),
            totalBytes = totalBytes
        )
    }

    fun formatCompactBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> {
                val gb = safe / (1024.0 * 1024.0 * 1024.0)
                if (gb >= 10.0) "${gb.roundToInt()} GB" else String.format(Locale.US, "%.1f GB", gb)
            }
            safe >= 1024L * 1024L -> {
                val mb = safe / (1024.0 * 1024.0)
                "${mb.roundToInt().coerceAtLeast(1)} MB"
            }
            safe >= 1024L -> "${(safe / 1024.0).roundToInt().coerceAtLeast(1)} KB"
            else -> "$safe B"
        }
    }

    fun formatCompactPair(doneBytes: Long, totalBytes: Long): String {
        if (totalBytes <= 0L) return formatCompactBytes(doneBytes)
        val safeDone = doneBytes.coerceIn(0L, totalBytes)
        return if (totalBytes >= 1024L * 1024L && totalBytes < 1024L * 1024L * 1024L) {
            val doneMb = (safeDone / (1024.0 * 1024.0)).roundToInt()
            val totalMb = (totalBytes / (1024.0 * 1024.0)).roundToInt().coerceAtLeast(1)
            "$doneMb of $totalMb MB"
        } else {
            "${formatCompactBytes(safeDone)} of ${formatCompactBytes(totalBytes)}"
        }
    }

    fun formatSpeed(bps: Long): String {
        val safe = bps.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB/s", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", safe / (1024.0 * 1024.0))
            safe >= 1024L -> "${(safe / 1024.0).roundToInt()} KB/s"
            safe > 0L -> "$safe B/s"
            else -> "0 B/s"
        }
    }

    fun formatEta(remainingBytes: Long, speedBps: Long): String? {
        if (remainingBytes <= 0L || speedBps <= 0L) return null
        val secs = ((remainingBytes + speedBps - 1L) / speedBps).coerceAtLeast(1L)
        return when {
            secs < 60L -> "$secs sec left"
            secs < 3600L -> "${((secs + 30L) / 60L).coerceAtLeast(1L)} min left"
            else -> {
                val hrs = secs / 3600L
                val mins = (secs % 3600L) / 60L
                if (mins > 0L) "${hrs}h ${mins}m left" else "$hrs hr left"
            }
        }
    }

    fun formatSummaryMeta(summary: TransfersSummary): String {
        if (summary.activeCount == 0 && summary.pausedCount == 0 && summary.queuedCount == 0) {
            return "No active transfers"
        }
        val parts = mutableListOf<String>()
        if (summary.activeCount > 0) {
            parts.add("${summary.activeCount} active")
        } else if (summary.pausedCount > 0) {
            parts.add("${summary.pausedCount} paused")
        } else {
            parts.add("${summary.queuedCount} queued")
        }
        if (summary.combinedSpeedBps > 0L) {
            parts.add(formatSpeed(summary.combinedSpeedBps))
            formatEta(summary.remainingBytes, summary.combinedSpeedBps)?.let { parts.add(it) }
        }
        return parts.joinToString(" · ")
    }
}

private fun Modifier.transferNeuRaised(
    shape: Shape,
    theme: ResolvedTransfersTheme
): Modifier = this.drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }.asAndroidPath()
    val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = theme.cardColor.toArgb()
        style = AndroidPaint.Style.FILL
    }
    val darkPaint: AndroidPaint?
    val lightPaint: AndroidPaint?
    val darkPath: AndroidPath?
    val lightPath: AndroidPath?

    when (theme.shadowStyle) {
        SurfaceShadowStyle.NEUMORPHIC -> {
            val darkOffsetPx = theme.darkOffset.toPx()
            val darkBlurPx = theme.darkBlur.toPx().coerceAtLeast(0.5f)
            val lightOffsetPx = theme.lightOffset.toPx()
            val lightBlurPx = theme.lightBlur.toPx().coerceAtLeast(0.5f)
            darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = theme.shadowDark.toArgb()
                style = AndroidPaint.Style.FILL
                maskFilter = BlurMaskFilter(darkBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
            lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = theme.shadowLight.toArgb()
                style = AndroidPaint.Style.FILL
                maskFilter = BlurMaskFilter(lightBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
            darkPath = AndroidPath(path).apply { offset(darkOffsetPx, darkOffsetPx) }
            lightPath = AndroidPath(path).apply { offset(-lightOffsetPx, -lightOffsetPx) }
        }
        SurfaceShadowStyle.SOFT, SurfaceShadowStyle.SUBTLE -> {
            if (theme.shadowDark.alpha > 0f) {
                val dropY = theme.darkOffset.toPx()
                val dropBlur = theme.darkBlur.toPx().coerceAtLeast(0.5f)
                darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    color = theme.shadowDark.toArgb()
                    style = AndroidPaint.Style.FILL
                    maskFilter = BlurMaskFilter(dropBlur, BlurMaskFilter.Blur.NORMAL)
                }
                darkPath = AndroidPath(path).apply { offset(0f, dropY) }
            } else {
                darkPaint = null
                darkPath = null
            }
            lightPaint = null
            lightPath = null
        }
        SurfaceShadowStyle.NONE -> {
            darkPaint = null
            lightPaint = null
            darkPath = null
            lightPath = null
        }
    }

    onDrawWithContent {
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            if (lightPath != null && lightPaint != null) {
                nc.drawPath(lightPath, lightPaint)
            }
            if (darkPath != null && darkPaint != null) {
                nc.drawPath(darkPath, darkPaint)
            }
            nc.drawPath(path, fillPaint)
        }
        drawContent()
    }
}

@Composable
fun TransfersQueueScreen(
    pendingUploads: List<PendingUploadEntity>,
    transferRecords: List<TransferRecordEntity>,
    isDarkTheme: Boolean,
    onBack: () -> Unit,
    onPauseTransfer: (String) -> Unit,
    onResumeTransfer: (String) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onRetryTransfer: (String) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onDeleteSelected: (List<String>) -> Unit = {},
    onRedownloadSelected: (List<String>) -> Unit = {},
    onClearCompleted: () -> Unit = {}
) {
    val palette = TeleVaultTheme.colors
    val theme = remember(palette) { transfersThemeFromPalette(palette) }
    var selectedTab by rememberSaveable { mutableStateOf(TransfersTab.ALL) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val allItems = remember(pendingUploads, transferRecords) {
        TransfersQueueMapper.buildItems(pendingUploads, transferRecords)
    }
    val completedItems = remember(transferRecords) {
        TransfersQueueMapper.buildCompletedItems(transferRecords)
    }
    val failedOnlyItems = remember(allItems) {
        allItems.filter { it.state == TransferRowState.FAILED }
    }
    val filteredItems = remember(allItems, completedItems, failedOnlyItems, selectedTab) {
        when (selectedTab) {
            TransfersTab.ALL -> allItems
            TransfersTab.UPLOADS -> allItems.filter { it.isUpload }
            TransfersTab.DOWNLOADS -> allItems.filter { !it.isUpload }
            TransfersTab.COMPLETED -> completedItems
            TransfersTab.FAILED -> failedOnlyItems
        }
    }
    val visibleIds = remember(filteredItems) { filteredItems.map { it.id }.toSet() }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }
    val selectedDownloadIds = remember(allItems, completedItems, selectedIds) {
        (allItems + completedItems).filter { it.id in selectedIds && !it.isUpload }.map { it.id }.distinct()
    }

    val exitSelection = {
        selectionMode = false
        selectedIds = emptySet()
    }

    BackHandler(enabled = selectionMode) {
        exitSelection()
    }

    val summary = remember(filteredItems) {
        TransfersQueueMapper.computeSummary(filteredItems)
    }
    val activeItems = remember(filteredItems) {
        filteredItems.filter { it.isInActiveSection }
    }
    val waitingAndFailedItems = remember(filteredItems) {
        filteredItems.filter { !it.isInActiveSection }
    }

    val hasActiveRunning = allItems.any {
        it.state == TransferRowState.ACTIVE_UPLOAD ||
            it.state == TransferRowState.ACTIVE_DOWNLOAD ||
            it.state == TransferRowState.INITIALIZING
    }
    val hasPaused = allItems.any { it.state == TransferRowState.PAUSED }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("transfers_screen")
    ) {
        // 1. Header: back button, "Transfers" (or selection actions), select / pause-all button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            TransferSquareButton(
                theme = theme,
                contentDescription = if (selectionMode) "Cancel selection" else "Back",
                onClick = { if (selectionMode) exitSelection() else onBack() },
                modifier = Modifier.testTag("transfers_back_button")
            ) {
                Icon(
                    imageVector = if (selectionMode) Icons.Rounded.Close else Icons.Rounded.ChevronLeft,
                    contentDescription = null,
                    tint = theme.text,
                    modifier = Modifier.size(24.dp)
                )
            }
            Text(
                text = if (selectionMode) "${selectedIds.size} selected" else "Transfers",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = if (selectionMode) 20.sp else 23.sp,
                color = theme.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            )
            if (selectionMode) {
                TransferSquareButton(
                    theme = theme,
                    contentDescription = if (allVisibleSelected) "Deselect all" else "Select all",
                    onClick = {
                        selectedIds = if (allVisibleSelected) {
                            selectedIds - visibleIds
                        } else {
                            selectedIds + visibleIds
                        }
                    },
                    modifier = Modifier.testTag("transfers_select_all_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SelectAll,
                        contentDescription = null,
                        tint = if (allVisibleSelected) theme.accent else theme.text,
                        modifier = Modifier.size(21.dp)
                    )
                }
                TransferSquareButton(
                    theme = theme,
                    contentDescription = "Re-download selected files",
                    enabled = selectedDownloadIds.isNotEmpty(),
                    onClick = {
                        if (selectedDownloadIds.isNotEmpty()) {
                            onRedownloadSelected(selectedDownloadIds)
                            exitSelection()
                        }
                    },
                    modifier = Modifier.testTag("transfers_redownload_selected_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = if (selectedDownloadIds.isNotEmpty()) theme.accent else theme.secondary.copy(alpha = 0.45f),
                        modifier = Modifier.size(21.dp)
                    )
                }
                TransferSquareButton(
                    theme = theme,
                    contentDescription = "Delete selected files",
                    enabled = selectedIds.isNotEmpty(),
                    onClick = {
                        if (selectedIds.isNotEmpty()) showDeleteConfirm = true
                    },
                    modifier = Modifier.testTag("transfers_delete_selected_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = if (selectedIds.isNotEmpty()) theme.error else theme.secondary.copy(alpha = 0.45f),
                        modifier = Modifier.size(21.dp)
                    )
                }
            } else {
                if (filteredItems.isNotEmpty()) {
                    TransferSquareButton(
                        theme = theme,
                        contentDescription = "Select transfers",
                        onClick = { selectionMode = true },
                        modifier = Modifier.testTag("transfers_select_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = null,
                            tint = theme.text,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
                val showResumeAll = !hasActiveRunning && hasPaused
                TransferSquareButton(
                    theme = theme,
                    contentDescription = if (showResumeAll) "Resume all transfers" else "Pause all transfers",
                    enabled = hasActiveRunning || hasPaused,
                    onClick = { if (showResumeAll) onResumeAll() else onPauseAll() },
                    modifier = Modifier.testTag("transfers_pause_all_button")
                ) {
                    Icon(
                        imageVector = if (showResumeAll) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        tint = if (hasActiveRunning || hasPaused) theme.text else theme.secondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        val transfersListState = rememberLazyListState()
        val transfersDragActive = remember { BooleanArray(1) }
        val orderedTransferRowKeys = remember(activeItems, waitingAndFailedItems) {
            activeItems.map { "active_${it.id}" } + waitingAndFailedItems.map { "wait_${it.id}" }
        }
        val transferSelectableKeySet = remember(orderedTransferRowKeys) { orderedTransferRowKeys.toHashSet() }
        val activeRowIdsByBase = remember(activeItems, waitingAndFailedItems) {
            val map = HashMap<String, String>(activeItems.size + waitingAndFailedItems.size)
            activeItems.forEach { map[it.id] = "active_${it.id}" }
            waitingAndFailedItems.forEach { map[it.id] = "wait_${it.id}" }
            map
        }
        val selectedTransferRowKeys = remember(selectedIds, activeRowIdsByBase) {
            selectedIds.mapNotNull { activeRowIdsByBase[it] }.toSet()
        }
        LazyColumn(
            state = transfersListState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .dragSelectForList(
                    listState = transfersListState,
                    orderedSelectableKeysProvider = { orderedTransferRowKeys },
                    selectedKeysProvider = { selectedTransferRowKeys },
                    isSelectionModeProvider = { selectionMode },
                    onSelectionChanged = { nextRowKeys ->
                        val nextIds = nextRowKeys.mapTo(HashSet(nextRowKeys.size)) { k ->
                            when {
                                k.startsWith("active_") -> k.removePrefix("active_")
                                k.startsWith("wait_") -> k.removePrefix("wait_")
                                else -> k
                            }
                        }
                        if (nextIds.isNotEmpty() && !selectionMode) selectionMode = true
                        selectedIds = nextIds
                    },
                    onDragSelectActiveChanged = { transfersDragActive[0] = it },
                    isSelectableKey = { k -> k in transferSelectableKeySet },
                    resetKey = selectedTab.name,
                    bottomInsetDp = 28.dp,
                    checkboxCorner = DragSelectCheckboxCorner.CENTER_START,
                    checkboxHitZoneDp = 56.dp
                )
                .testTag("transfers_lazy_list")
        ) {
            // 2. Summary card: total percent, active count, speed, time left, progress bar
            item(key = "transfers_summary_card") {
                TransfersSummaryCard(
                    summary = summary,
                    theme = theme
                )
            }

            // 3. Scrollable pill filter track: All / Uploads / Downloads / Completed / Failed
            item(key = "transfers_tabs_row") {
                Spacer(Modifier.height(6.dp))
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .neuPressed(
                            shape = CircleShape,
                            fillColor = theme.background,
                            shadowOffset = 3.dp,
                            blurRadius = 6.dp
                        )
                        .padding(4.dp)
                        .testTag("transfers_tabs_row")
                ) {
                    val isCompactWidth = maxWidth < 400.dp
                    val pillHorizontalPad = if (isCompactWidth) 11.dp else 13.dp
                    val pillFontSize = if (isCompactWidth) 12.5.sp else 13.sp
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(rememberScrollState())
                            .padding(end = 2.dp)
                    ) {
                        TransfersTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            val badgeCount = when (tab) {
                                TransfersTab.COMPLETED -> completedItems.size
                                TransfersTab.FAILED -> failedOnlyItems.size
                                else -> 0
                            }
                            val labelText = if (badgeCount > 0) "${tab.label} ($badgeCount)" else tab.label
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(if (selected) theme.accent else Color.Transparent)
                                    .clickable(role = Role.Tab, onClick = { selectedTab = tab })
                                    .padding(horizontal = pillHorizontalPad)
                                    .testTag("transfers_tab_${tab.name.lowercase()}")
                            ) {
                                Text(
                                    text = labelText,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    fontSize = pillFontSize,
                                    color = if (selected) Color.White else theme.secondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // 4a. "Active" section
            if (activeItems.isNotEmpty()) {
                item(key = "section_active") {
                    Text(
                        text = "Active",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = theme.secondary,
                        modifier = Modifier
                            .padding(top = 2.dp, bottom = 2.dp)
                            .testTag("transfers_section_active")
                    )
                }
                items(activeItems, key = { "active_${it.id}" }) { item ->
                    val isSelected = item.id in selectedIds
                    TransferQueueRow(
                        item = item,
                        theme = theme,
                        selectionMode = selectionMode,
                        isSelected = isSelected,
                        onRowClick = {
                            if (selectionMode) {
                                selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                            }
                        },
                        onRowLongClick = {
                            if (!transfersDragActive[0]) {
                                if (!selectionMode) selectionMode = true
                                selectedIds = selectedIds + item.id
                            }
                        },
                        onAction = {
                            if (item.state == TransferRowState.PAUSED) {
                                onResumeTransfer(item.id)
                            } else {
                                onPauseTransfer(item.id)
                            }
                        }
                    )
                }
            }

            // 4b. "Waiting and failed" / "Completed" section
            if (waitingAndFailedItems.isNotEmpty()) {
                item(key = "section_waiting_failed") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 2.dp)
                    ) {
                        val headerText = when (selectedTab) {
                            TransfersTab.COMPLETED -> "Completed (${waitingAndFailedItems.size})"
                            TransfersTab.FAILED -> "Failed (${waitingAndFailedItems.size})"
                            else -> "Waiting and failed"
                        }
                        Text(
                            text = headerText,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = theme.secondary
                        )
                        if (selectedTab == TransfersTab.COMPLETED && completedItems.isNotEmpty()) {
                            Text(
                                text = "Clear history",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                color = theme.accent,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button, onClick = onClearCompleted)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("transfers_clear_completed_button")
                            )
                        }
                    }
                }
                items(waitingAndFailedItems, key = { "wait_${it.id}" }) { item ->
                    val isSelected = item.id in selectedIds
                    TransferQueueRow(
                        item = item,
                        theme = theme,
                        selectionMode = selectionMode,
                        isSelected = isSelected,
                        onRowClick = {
                            if (selectionMode) {
                                selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                            }
                        },
                        onRowLongClick = {
                            if (!transfersDragActive[0]) {
                                if (!selectionMode) selectionMode = true
                                selectedIds = selectedIds + item.id
                            }
                        },
                        onAction = {
                            when (item.state) {
                                TransferRowState.FAILED,
                                TransferRowState.WAITING_FOR_NETWORK,
                                TransferRowState.CANCELLED -> onRetryTransfer(item.id)
                                TransferRowState.COMPLETED -> onRedownloadSelected(listOf(item.id))
                                else -> onCancelTransfer(item.id)
                            }
                        }
                    )
                }
            }

            if (activeItems.isEmpty() && waitingAndFailedItems.isEmpty()) {
                item(key = "transfers_empty") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 56.dp, bottom = 32.dp, start = 16.dp, end = 16.dp)
                            .testTag("transfers_empty_state")
                    ) {
                        val title = when (selectedTab) {
                            TransfersTab.ALL -> "No transfers yet"
                            TransfersTab.UPLOADS -> "No uploads yet"
                            TransfersTab.DOWNLOADS -> "No downloads yet"
                            TransfersTab.COMPLETED -> "No completed transfers"
                            TransfersTab.FAILED -> "No failed transfers"
                        }
                        val subtitle = when (selectedTab) {
                            TransfersTab.ALL -> "Uploads and downloads will show up here."
                            TransfersTab.UPLOADS -> "Files you upload will show up here."
                            TransfersTab.DOWNLOADS -> "Files you download will show up here."
                            TransfersTab.COMPLETED -> "Finished uploads and downloads appear here."
                            TransfersTab.FAILED -> "Transfers that need retry appear here."
                        }
                        Text(
                            text = title,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = theme.text,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = subtitle,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.5.sp,
                            color = theme.secondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val count = selectedIds.size
        NeuDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "Delete $count ${if (count == 1) "transfer" else "transfers"}?"
        ) {
            Text(
                text = "Selected transfer records and staged artifacts will be permanently removed from the queue.",
                fontFamily = RobotoBoldFontFamily,
                fontSize = 13.sp,
                color = theme.secondary
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, color = theme.text)
                }
                NeuPillButton(
                    onClick = {
                        val ids = selectedIds.toList()
                        showDeleteConfirm = false
                        exitSelection()
                        onDeleteSelected(ids)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("transfers_delete_confirm_button")
                ) {
                    Text("Delete", fontFamily = RobotoBoldFontFamily, color = theme.error)
                }
            }
        }
    }
}

@Composable
private fun TransfersSummaryCard(
    summary: TransfersSummary,
    theme: ResolvedTransfersTheme
) {
    val cardShape = RoundedCornerShape(26.dp)
    val statusLabel = when {
        summary.activeCount > 0 -> "Active"
        summary.pausedCount > 0 -> "Paused"
        summary.queuedCount > 0 -> "Queued"
        else -> "Idle"
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .transferNeuRaised(cardShape, theme)
            .padding(horizontal = 20.dp, vertical = 22.dp)
            .testTag("transfers_summary_card")
    ) {
        // Centered neumorphic circular progress ring matching Transfers@2x.png
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(164.dp)
                .transferNeuRaised(CircleShape, theme)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(144.dp)
                    .neuPressed(
                        shape = CircleShape,
                        fillColor = theme.background,
                        shadowOffset = 4.dp,
                        blurRadius = 8.dp
                    )
            ) {
                Canvas(modifier = Modifier.size(144.dp)) {
                    val strokePx = 11.dp.toPx()
                    val inset = strokePx / 2f + 3.dp.toPx()
                    val arcSize = androidx.compose.ui.geometry.Size(
                        size.width - inset * 2f,
                        size.height - inset * 2f
                    )
                    val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    val sweep = (summary.progressFraction.coerceIn(0f, 1f) * 360f)
                    if (sweep > 0.5f) {
                        drawArc(
                            color = if (summary.activeCount > 0) theme.accent else theme.pausedProgress,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .size(106.dp)
                    .transferNeuRaised(CircleShape, theme)
                    .padding(horizontal = 6.dp)
            ) {
                Text(
                    text = "${summary.totalPercent}%",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 30.sp,
                    color = theme.accent,
                    maxLines = 1,
                    modifier = Modifier.testTag("transfers_summary_percent")
                )
                Text(
                    text = statusLabel,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.5.sp,
                    color = theme.secondary,
                    maxLines = 1
                )
            }
        }

        // 2x2 inset metric tiles
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TransferCompactStatItem(
                    label = "Total files",
                    value = "${summary.totalFiles}",
                    theme = theme,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("transfers_stat_total_files")
                )
                TransferCompactStatItem(
                    label = "Total size",
                    value = TransfersQueueMapper.formatCompactBytes(summary.totalBytes),
                    theme = theme,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("transfers_stat_total_size")
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TransferCompactStatItem(
                    label = "Downloaded",
                    value = TransfersQueueMapper.formatCompactBytes(summary.downloadedBytes),
                    theme = theme,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("transfers_stat_downloaded")
                )
                TransferCompactStatItem(
                    label = "Remaining",
                    value = TransfersQueueMapper.formatCompactBytes(summary.remainingBytes),
                    theme = theme,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("transfers_stat_remaining")
                )
            }
        }
    }
}

@Composable
private fun TransferCompactStatItem(
    label: String,
    value: String,
    theme: ResolvedTransfersTheme,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .neuPressed(
                shape = RoundedCornerShape(16.dp),
                fillColor = theme.background,
                shadowOffset = 3.dp,
                blurRadius = 6.dp
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 11.5.sp,
            color = theme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            color = theme.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TransferQueueRow(
    item: TransferQueueItem,
    theme: ResolvedTransfersTheme,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onRowClick: () -> Unit = {},
    onRowLongClick: () -> Unit = {},
    onAction: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val showProgressBar = item.state == TransferRowState.ACTIVE_UPLOAD ||
        item.state == TransferRowState.ACTIVE_DOWNLOAD ||
        item.state == TransferRowState.RETRYING ||
        item.state == TransferRowState.PAUSED

    val leadingIcon = when (item.state) {
        TransferRowState.ACTIVE_UPLOAD -> Icons.Rounded.ArrowUpward
        TransferRowState.ACTIVE_DOWNLOAD -> Icons.Rounded.ArrowDownward
        TransferRowState.INITIALIZING -> Icons.Rounded.ArrowDownward
        TransferRowState.RETRYING -> Icons.Rounded.Refresh
        TransferRowState.PAUSED -> Icons.Rounded.Pause
        TransferRowState.WAITING_FOR_NETWORK -> Icons.Rounded.WifiOff
        TransferRowState.QUEUED -> Icons.Rounded.Schedule
        TransferRowState.COMPLETED -> Icons.Rounded.CheckCircleOutline
        TransferRowState.FAILED,
        TransferRowState.CANCELLED -> Icons.Rounded.Close
    }
    val leadingTint = when (item.state) {
        TransferRowState.ACTIVE_UPLOAD,
        TransferRowState.ACTIVE_DOWNLOAD,
        TransferRowState.RETRYING,
        TransferRowState.INITIALIZING,
        TransferRowState.COMPLETED -> theme.accent
        TransferRowState.PAUSED,
        TransferRowState.WAITING_FOR_NETWORK,
        TransferRowState.QUEUED,
        TransferRowState.CANCELLED -> theme.secondary
        TransferRowState.FAILED -> theme.error
    }

    val statusText = when (item.state) {
        TransferRowState.ACTIVE_UPLOAD, TransferRowState.ACTIVE_DOWNLOAD, TransferRowState.RETRYING -> {
            val pair = TransfersQueueMapper.formatCompactPair(item.transferredBytes, item.totalBytes)
            val eta = TransfersQueueMapper.formatEta(item.remainingBytes, item.speedBytesPerSec)
            val prefix = if (item.state == TransferRowState.RETRYING) {
                val reason = item.errorMessage?.takeIf { it.isNotBlank() } ?: "Retrying after stall"
                "$reason · "
            } else {
                ""
            }
            buildString {
                append(prefix)
                append(pair)
                if (item.speedBytesPerSec > 0L) {
                    append(" · ")
                    append(TransfersQueueMapper.formatSpeed(item.speedBytesPerSec))
                }
                if (eta != null) {
                    append(" · ")
                    append(eta)
                }
            }
        }
        TransferRowState.INITIALIZING -> {
            if (item.totalBytes > 0L) {
                "Initializing · ${TransfersQueueMapper.formatCompactBytes(item.totalBytes)}"
            } else {
                "Initializing..."
            }
        }
        TransferRowState.PAUSED -> {
            "Paused · ${TransfersQueueMapper.formatCompactPair(item.transferredBytes, item.totalBytes)}"
        }
        TransferRowState.WAITING_FOR_NETWORK -> {
            "Waiting for network · ${TransfersQueueMapper.formatCompactBytes(item.totalBytes)}"
        }
        TransferRowState.QUEUED -> {
            if (item.totalBytes > 0L) "Queued · ${TransfersQueueMapper.formatCompactBytes(item.totalBytes)}" else "Queued"
        }
        TransferRowState.COMPLETED -> {
            val dest = item.destination.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            "Completed · ${TransfersQueueMapper.formatCompactBytes(item.totalBytes)}$dest"
        }
        TransferRowState.CANCELLED -> {
            "Cancelled · ${TransfersQueueMapper.formatCompactBytes(item.totalBytes)}"
        }
        TransferRowState.FAILED -> {
            val reason = item.errorMessage?.takeIf { it.isNotBlank() } ?: "No connection"
            "Failed · $reason"
        }
    }
    val statusColor = if (item.state == TransferRowState.FAILED) theme.error else theme.secondary

    val actionIcon = when (item.state) {
        TransferRowState.ACTIVE_UPLOAD,
        TransferRowState.ACTIVE_DOWNLOAD,
        TransferRowState.RETRYING,
        TransferRowState.INITIALIZING -> Icons.Rounded.Pause
        TransferRowState.PAUSED -> Icons.Rounded.PlayArrow
        TransferRowState.QUEUED -> Icons.Rounded.Close
        TransferRowState.WAITING_FOR_NETWORK,
        TransferRowState.FAILED,
        TransferRowState.CANCELLED,
        TransferRowState.COMPLETED -> Icons.Rounded.Refresh
    }
    val actionDescription = when (item.state) {
        TransferRowState.ACTIVE_UPLOAD,
        TransferRowState.ACTIVE_DOWNLOAD,
        TransferRowState.RETRYING,
        TransferRowState.INITIALIZING -> "Pause ${item.fileName}"
        TransferRowState.PAUSED -> "Resume ${item.fileName}"
        TransferRowState.QUEUED -> "Cancel ${item.fileName}"
        TransferRowState.WAITING_FOR_NETWORK,
        TransferRowState.FAILED,
        TransferRowState.CANCELLED -> "Retry ${item.fileName}"
        TransferRowState.COMPLETED -> "Re-download ${item.fileName}"
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .then(
                if (isSelected) {
                    Modifier.neuPressed(
                        shape = shape,
                        fillColor = theme.background,
                        shadowOffset = 3.dp,
                        blurRadius = 6.dp
                    )
                } else {
                    Modifier.transferNeuRaised(shape, theme)
                }
            )
            .clip(shape)
            .pointerInput(selectionMode, item.id) {
                detectTapGestures(
                    onTap = { if (selectionMode) onRowClick() },
                    onLongPress = { onRowLongClick() }
                )
            }
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
            .testTag("transfer_row_${item.id}")
    ) {
        if (selectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) theme.accent else theme.secondary,
                modifier = Modifier
                    .size(24.dp)
                    .testTag("transfer_checkbox_${item.id}")
            )
            Spacer(Modifier.width(12.dp))
        }
        Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = leadingTint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = item.fileName,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = theme.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = statusText,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.5.sp,
                color = statusColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val routeMeta = remember(item.source, item.destination, item.isKeepOffline, item.state) {
                if (item.state == TransferRowState.COMPLETED || item.state == TransferRowState.INITIALIZING) {
                    ""
                } else {
                    buildString {
                        if (item.isKeepOffline) append("Keep Offline")
                        if (item.source.isNotBlank() && item.destination.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append("${item.source} → ${item.destination}")
                        } else if (item.destination.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(item.destination)
                        }
                    }
                }
            }
            if (routeMeta.isNotEmpty()) {
                Text(
                    text = routeMeta,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.sp,
                    color = theme.secondary.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showProgressBar) {
                Spacer(Modifier.height(3.dp))
                TransferProgressBar(
                    progress = item.progressFraction,
                    fillColor = if (item.state == TransferRowState.PAUSED) theme.pausedProgress else theme.accent,
                    trackColor = theme.track,
                    modifier = Modifier.testTag("transfer_progress_${item.id}")
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        TransferSquareButton(
            theme = theme,
            contentDescription = actionDescription,
            onClick = onAction,
            modifier = Modifier.testTag("transfer_action_${item.id}")
        ) {
            Icon(
                imageVector = actionIcon,
                contentDescription = null,
                tint = theme.text,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun TransferProgressBar(
    progress: Float,
    fillColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor)
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(clamped)
                    .clip(RoundedCornerShape(999.dp))
                    .background(fillColor)
            )
        }
    }
}

@Composable
private fun TransferSquareButton(
    theme: ResolvedTransfersTheme,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .transferNeuRaised(CircleShape, theme)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
    ) {
        content()
    }
}
