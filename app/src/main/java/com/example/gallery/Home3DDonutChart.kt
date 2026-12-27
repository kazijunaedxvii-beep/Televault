package com.example.gallery

import android.graphics.CornerPathEffect
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.rememberSweepProgress
import com.example.ui.theme.teleVaultEnter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class HomeStorageCategory(
    val label: String
) {
    PHOTOS(label = "Photos"),
    VIDEOS(label = "Videos"),
    DOCUMENTS(label = "Documents"),
    OTHERS(label = "Others");

    @Composable
    fun resolveColor(): Color {
        val colors = TeleVaultTheme.colors
        return when (this) {
            PHOTOS -> colors.photosColor
            VIDEOS -> colors.videosColor
            DOCUMENTS -> colors.docsColor
            OTHERS -> colors.othersColor
        }
    }
}

@Immutable
data class HomeStorageSlice(
    val category: HomeStorageCategory,
    val bytes: Long,
    val fileCount: Int,
    val percentage: Int
)

@Immutable
data class HomeStorageChartData(
    val slices: List<HomeStorageSlice> = emptyList(),
    val totalBytes: Long = 0L,
    val totalFiles: Int = 0,
    val isEmpty: Boolean = true
)

object HomeStorageChartCalculator {

    /**
     * Strict predicate for files that are genuinely backed up to the cloud channel.
     * Excludes local-only rows (channelId == 0L), unsent/pending/failed rows, deleted files,
     * vault files, and hidden/blank images.
     */
    fun isCloudBackedUp(file: CloudFileEntity): Boolean =
        !file.isDeleted &&
            !file.isVaultLocked &&
            file.telegramChannelId != 0L &&
            file.telegramMessageId > 0L &&
            file.syncStatus == SyncStatus.SYNCED.name &&
            !CloudHiddenFilter.isHiddenOrBlankImage(file)

    fun categoryOf(file: CloudFileEntity): HomeStorageCategory = when {
        file.isImage -> HomeStorageCategory.PHOTOS
        file.isVideo -> HomeStorageCategory.VIDEOS
        file.isDedicatedDocument -> HomeStorageCategory.DOCUMENTS
        else -> HomeStorageCategory.OTHERS
    }

    fun filterCloudBackedUpCategory(
        files: List<CloudFileEntity>,
        category: HomeStorageCategory
    ): List<CloudFileEntity> {
        val seenIds = HashSet<String>(files.size)
        return files.filter { file ->
            isCloudBackedUp(file) &&
                seenIds.add(file.internalId) &&
                categoryOf(file) == category
        }
    }

    fun compute(files: List<CloudFileEntity>): HomeStorageChartData {
        var photosBytes = 0L
        var photosCount = 0
        var videosBytes = 0L
        var videosCount = 0
        var docsBytes = 0L
        var docsCount = 0
        var othersBytes = 0L
        var othersCount = 0
        val seenIds = HashSet<String>(files.size)

        for (file in files) {
            if (!isCloudBackedUp(file) || !seenIds.add(file.internalId)) {
                continue
            }
            val size = file.fileSize.coerceAtLeast(0L)
            when (categoryOf(file)) {
                HomeStorageCategory.PHOTOS -> {
                    photosBytes += size
                    photosCount++
                }
                HomeStorageCategory.VIDEOS -> {
                    videosBytes += size
                    videosCount++
                }
                HomeStorageCategory.DOCUMENTS -> {
                    docsBytes += size
                    docsCount++
                }
                HomeStorageCategory.OTHERS -> {
                    othersBytes += size
                    othersCount++
                }
            }
        }

        val rawBuckets = listOf(
            Triple(HomeStorageCategory.PHOTOS, photosBytes, photosCount),
            Triple(HomeStorageCategory.VIDEOS, videosBytes, videosCount),
            Triple(HomeStorageCategory.DOCUMENTS, docsBytes, docsCount),
            Triple(HomeStorageCategory.OTHERS, othersBytes, othersCount)
        )

        val totalBytes = rawBuckets.sumOf { it.second }
        val totalFiles = rawBuckets.sumOf { it.third }

        if (totalBytes <= 0L) {
            return HomeStorageChartData(
                slices = rawBuckets.map { (cat, bytes, count) ->
                    HomeStorageSlice(cat, bytes, count, 0)
                },
                totalBytes = 0L,
                totalFiles = totalFiles,
                isEmpty = true
            )
        }

        val percentages = distributePercentagesTo100(rawBuckets.map { it.second })
        val slices = rawBuckets.mapIndexed { idx, (cat, bytes, count) ->
            HomeStorageSlice(
                category = cat,
                bytes = bytes,
                fileCount = count,
                percentage = percentages[idx]
            )
        }

        return HomeStorageChartData(
            slices = slices,
            totalBytes = totalBytes,
            totalFiles = totalFiles,
            isEmpty = false
        )
    }

    /**
     * Largest-remainder (Hamilton) allocation that always totals strictly 100 across
     * non-empty byte buckets and ensures any non-zero category shows at least 1%.
     */
    internal fun distributePercentagesTo100(byteList: List<Long>): List<Int> {
        val total = byteList.sum()
        if (total <= 0L) return List(byteList.size) { 0 }

        val activeIndices = byteList.indices.filter { byteList[it] > 0L }
        if (activeIndices.size == 1) {
            return List(byteList.size) { idx -> if (idx == activeIndices.first()) 100 else 0 }
        }

        val result = IntArray(byteList.size)
        val remainders = DoubleArray(byteList.size)

        for (i in activeIndices) {
            val exact = (byteList[i].toDouble() / total.toDouble()) * 100.0
            val floored = exact.toInt()
            result[i] = floored
            remainders[i] = exact - floored
        }

        var sum = result.sum()
        val byRemainderDesc = activeIndices.sortedByDescending { remainders[it] }
        var rIdx = 0
        while (sum < 100 && byRemainderDesc.isNotEmpty()) {
            val target = byRemainderDesc[rIdx % byRemainderDesc.size]
            result[target] += 1
            sum++
            rIdx++
        }

        // Guarantee every non-zero category is represented by at least 1%
        for (i in activeIndices) {
            if (result[i] == 0) {
                val donor = activeIndices.maxByOrNull { result[it] } ?: break
                if (result[donor] > 1) {
                    result[donor] -= 1
                    result[i] = 1
                }
            }
        }

        return result.toList()
    }
}

private fun computeTargetSweeps(slices: List<HomeStorageSlice>): Map<HomeStorageCategory, Float> {
    val active = slices.filter { it.bytes > 0L && it.percentage > 0 }
    if (active.isEmpty()) return HomeStorageCategory.entries.associateWith { 0f }
    if (active.size == 1) {
        val sole = active.first().category
        return HomeStorageCategory.entries.associateWith { if (it == sole) 360f else 0f }
    }

    val gapDeg = 7f
    val usableDeg = (360f - gapDeg * active.size).coerceAtLeast(180f)
    val minSweep = 10f
    val totalPct = active.sumOf { it.percentage }.coerceAtLeast(1)

    val rawSweeps = active.associate { slice ->
        slice.category to ((slice.percentage.toFloat() / totalPct.toFloat()) * usableDeg)
    }.toMutableMap()

    // Ensure every visible segment is wide enough to render cleanly with rounded corners
    val deficit = active.sumOf { (minSweep - (rawSweeps[it.category] ?: 0f)).coerceAtLeast(0f).toDouble() }.toFloat()
    if (deficit > 0f) {
        val donors = active.filter { (rawSweeps[it.category] ?: 0f) > minSweep + 2f }
        val donorSurplus = donors.sumOf { ((rawSweeps[it.category] ?: 0f) - minSweep).toDouble() }.toFloat()
        for (slice in active) {
            val cur = rawSweeps[slice.category] ?: 0f
            if (cur < minSweep) {
                rawSweeps[slice.category] = minSweep
            } else if (donorSurplus > 0f && cur > minSweep + 2f) {
                val share = (cur - minSweep) / donorSurplus
                rawSweeps[slice.category] = (cur - deficit * share).coerceAtLeast(minSweep)
            }
        }
    }

    return HomeStorageCategory.entries.associateWith { cat -> rawSweeps[cat] ?: 0f }
}

@Composable
fun Home3DDonutChart(
    data: HomeStorageChartData,
    @Suppress("UNUSED_PARAMETER") isDarkTheme: Boolean,
    modifier: Modifier = Modifier,
    onCategoryClick: ((HomeStorageCategory) -> Unit)? = null
) {
    HomeNeumorphicPieChart(
        data = data,
        modifier = modifier,
        onCategoryClick = onCategoryClick
    )
}

@Composable
fun HomeNeumorphicPieChart(
    data: HomeStorageChartData,
    modifier: Modifier = Modifier,
    onCategoryClick: ((HomeStorageCategory) -> Unit)? = null
) {
    val colors = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val targetSweeps = remember(data) { computeTargetSweeps(data.slices) }
    val sweepSpec = remember(animationsEnabled) {
        tween<Float>(
            durationMillis = if (animationsEnabled) TeleVaultMotion.HomeRingDurationMs else 0,
            easing = TeleVaultMotion.DefaultEasing
        )
    }

    // Clockwise reveal sweep multiplier (0 -> 1) on screen open: 550ms, 50ms delay
    val revealProgress = rememberSweepProgress(
        triggerKey = "home_ring_reveal",
        durationMs = TeleVaultMotion.HomeRingDurationMs,
        delayMs = TeleVaultMotion.HomeRingDelayMs,
        easing = TeleVaultMotion.DefaultEasing
    )

    val photosSweep by animateFloatAsState(
        targetValue = targetSweeps[HomeStorageCategory.PHOTOS] ?: 0f,
        animationSpec = sweepSpec,
        label = "pie_photos_sweep"
    )
    val videosSweep by animateFloatAsState(
        targetValue = targetSweeps[HomeStorageCategory.VIDEOS] ?: 0f,
        animationSpec = sweepSpec,
        label = "pie_videos_sweep"
    )
    val docsSweep by animateFloatAsState(
        targetValue = targetSweeps[HomeStorageCategory.DOCUMENTS] ?: 0f,
        animationSpec = sweepSpec,
        label = "pie_docs_sweep"
    )
    val othersSweep by animateFloatAsState(
        targetValue = targetSweeps[HomeStorageCategory.OTHERS] ?: 0f,
        animationSpec = sweepSpec,
        label = "pie_others_sweep"
    )

    val animatedSweeps = listOf(
        HomeStorageCategory.PHOTOS to photosSweep,
        HomeStorageCategory.VIDEOS to videosSweep,
        HomeStorageCategory.DOCUMENTS to docsSweep,
        HomeStorageCategory.OTHERS to othersSweep
    ).filter { it.second > 0.6f }
    val legendSession = rememberEntranceSession("home_legend")

    val segmentColors = mapOf(
        HomeStorageCategory.PHOTOS to colors.photosColor,
        HomeStorageCategory.VIDEOS to colors.videosColor,
        HomeStorageCategory.DOCUMENTS to colors.docsColor,
        HomeStorageCategory.OTHERS to colors.othersColor
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_3d_donut_chart")
    ) {
        Spacer(modifier = Modifier.height(4.dp))

        // 212dp outer ring container (neumorphic in Light Neu, clean flat ring in flat themes)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(212.dp)
                .then(
                    if (colors.isFlat) {
                        Modifier.neuRaised(
                            shape = CircleShape,
                            fillColor = colors.cardColor,
                            shadowOffset = TeleVaultTheme.Shadows.PieOuterOffset,
                            blurRadius = TeleVaultTheme.Shadows.PieOuterBlur
                        )
                    } else {
                        Modifier.neuRaised(
                            shape = CircleShape,
                            fillColor = colors.surface,
                            shadowOffset = TeleVaultTheme.Shadows.PieOuterOffset,
                            blurRadius = TeleVaultTheme.Shadows.PieOuterBlur
                        )
                    }
                )
        ) {
            // Annular track (pressed-in in Light Neu, clean flat background in flat themes)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(196.dp)
                    .then(
                        if (colors.isFlat) {
                            Modifier
                                .clip(CircleShape)
                                .background(colors.background)
                        } else {
                            Modifier.neuPressed(
                                shape = CircleShape,
                                fillColor = colors.surface,
                                shadowOffset = TeleVaultTheme.Shadows.PieTrackOffset,
                                blurRadius = TeleVaultTheme.Shadows.PieTrackBlur
                            )
                        }
                    )
            ) {
                // Reusable Canvas drawing objects cached across frames to prevent GC jank
                val drawScratch = remember {
                    object {
                        val fullRingPath = AndroidPath()
                        val clipPath = AndroidPath()
                        val segPath = AndroidPath()
                        val outerRect = RectF()
                        val innerRect = RectF()
                        val clipRect = RectF()
                        val solidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            style = AndroidPaint.Style.FILL
                        }
                        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            style = AndroidPaint.Style.FILL
                        }
                        val depthPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            style = AndroidPaint.Style.FILL
                        }
                        var cachedCornerPx = -1f
                        var cachedDepthKey = 0
                    }
                }

                Canvas(modifier = Modifier.size(196.dp)) {
                    if (animatedSweeps.isEmpty()) return@Canvas

                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val outerR = 94.dp.toPx()
                    val innerR = 62.dp.toPx()

                    if (animatedSweeps.size == 1 && animatedSweeps.first().second >= 358f) {
                        val soleCat = animatedSweeps.first().first
                        val fill = segmentColors[soleCat] ?: colors.photosColor
                        drawScratch.fullRingPath.reset()
                        drawScratch.fullRingPath.addCircle(cx, cy, outerR, AndroidPath.Direction.CW)
                        drawScratch.fullRingPath.addCircle(cx, cy, innerR, AndroidPath.Direction.CCW)
                        drawScratch.solidPaint.color = fill.toArgb()
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawPath(drawScratch.fullRingPath, drawScratch.solidPaint)
                        }
                        return@Canvas
                    }

                    val activeCount = animatedSweeps.size
                    val gapDeg = if (activeCount > 1) 6.5f else 0f
                    val totalRaw = animatedSweeps.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1f)
                    val availableDeg = (360f - gapDeg * activeCount).coerceAtLeast(1f)
                    var cursorDeg = -90f
                    val revealAngle = (360f * revealProgress).coerceIn(0f, 360f)
                    if (revealAngle <= 0.5f) return@Canvas

                    val cornerPx = 2.dp.toPx()
                    if (drawScratch.cachedCornerPx != cornerPx) {
                        drawScratch.cachedCornerPx = cornerPx
                        drawScratch.fillPaint.pathEffect = CornerPathEffect(cornerPx)
                    }

                    val depthKey = ((size.width.toInt() shl 16) xor size.height.toInt()) * 31 + (if (colors.isDark) 1 else 0)
                    if (drawScratch.cachedDepthKey != depthKey) {
                        drawScratch.cachedDepthKey = depthKey
                        drawScratch.depthPaint.shader = android.graphics.RadialGradient(
                            cx,
                            cy,
                            outerR,
                            intArrayOf(
                                android.graphics.Color.argb(if (colors.isDark) 52 else 40, 0, 0, 0),
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.TRANSPARENT,
                                android.graphics.Color.argb(if (colors.isDark) 28 else 22, 255, 255, 255)
                            ),
                            floatArrayOf(innerR / outerR, (innerR + 10.dp.toPx()) / outerR, (outerR - 6.dp.toPx()) / outerR, 1f),
                            android.graphics.Shader.TileMode.CLAMP
                        )
                    }

                    drawScratch.outerRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
                    drawScratch.innerRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        val clipActive = revealAngle < 359.5f
                        val saveCount = if (clipActive) nc.save() else 0
                        if (clipActive) {
                            drawScratch.clipPath.reset()
                            drawScratch.clipPath.moveTo(cx, cy)
                            drawScratch.clipRect.set(cx - outerR - 8f, cy - outerR - 8f, cx + outerR + 8f, cy + outerR + 8f)
                            drawScratch.clipPath.arcTo(drawScratch.clipRect, -90f, revealAngle, false)
                            drawScratch.clipPath.close()
                            nc.clipPath(drawScratch.clipPath)
                        }

                        for ((category, rawSweep) in animatedSweeps) {
                            val sweep = ((rawSweep / totalRaw) * availableDeg).coerceAtLeast(1f)
                            val startDeg = cursorDeg
                            val endDeg = startDeg + sweep
                            val startRad = startDeg * PI / 180.0
                            val endRad = endDeg * PI / 180.0

                            drawScratch.segPath.reset()
                            drawScratch.segPath.moveTo(
                                (cx + outerR * cos(startRad)).toFloat(),
                                (cy + outerR * sin(startRad)).toFloat()
                            )
                            drawScratch.segPath.arcTo(drawScratch.outerRect, startDeg, sweep, false)
                            drawScratch.segPath.lineTo(
                                (cx + innerR * cos(endRad)).toFloat(),
                                (cy + innerR * sin(endRad)).toFloat()
                            )
                            drawScratch.segPath.arcTo(drawScratch.innerRect, endDeg, -sweep, false)
                            drawScratch.segPath.close()

                            val baseColor = segmentColors[category] ?: colors.accent
                            drawScratch.fillPaint.color = baseColor.toArgb()
                            nc.drawPath(drawScratch.segPath, drawScratch.fillPaint)
                            if (!colors.isFlat) {
                                nc.drawPath(drawScratch.segPath, drawScratch.depthPaint)
                            }

                            cursorDeg += sweep + gapDeg
                        }

                        if (clipActive) {
                            nc.restoreToCount(saveCount)
                        }
                    }
                }
            }

            // 126dp center circle showing total size and file count
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .size(126.dp)
                    .then(
                        if (colors.isFlat) {
                            Modifier
                                .clip(CircleShape)
                                .background(colors.background)
                        } else {
                            Modifier.neuRaised(
                                shape = CircleShape,
                                fillColor = colors.surface,
                                shadowOffset = TeleVaultTheme.Shadows.PieCentreOffset,
                                blurRadius = TeleVaultTheme.Shadows.PieCentreBlur
                            )
                        }
                    )
                    .padding(horizontal = 10.dp)
            ) {
                Text(
                    text = if (data.isEmpty) "0 B" else HashUtils.formatBytes(data.totalBytes),
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("overview_donut_total_size")
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "${data.totalFiles} ${if (data.totalFiles == 1) "file" else "files"}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("overview_donut_file_count")
                )
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        // 2x2 raised-pill legend cards matching Main@2x.png
        val row1 = data.slices.take(2)
        val row2 = data.slices.drop(2).take(2)
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            LegendPairRow(
                left = row1.getOrNull(0),
                right = row1.getOrNull(1),
                startIndex = 0,
                sessionTracker = legendSession,
                onCategoryClick = onCategoryClick
            )
            LegendPairRow(
                left = row2.getOrNull(0),
                right = row2.getOrNull(1),
                startIndex = 2,
                sessionTracker = legendSession,
                onCategoryClick = onCategoryClick
            )
        }
    }
}

@Composable
private fun LegendPairRow(
    left: HomeStorageSlice?,
    right: HomeStorageSlice?,
    startIndex: Int,
    sessionTracker: com.example.ui.theme.EntranceSessionTracker,
    onCategoryClick: ((HomeStorageCategory) -> Unit)? = null
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        if (left != null) {
            HomeLegendItem(
                slice = left,
                onClick = onCategoryClick?.let { cb -> { cb(left.category) } },
                modifier = Modifier
                    .weight(1f)
                    .teleVaultEnter(
                        entranceKey = "legend_${left.category.name}",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(
                            index = startIndex,
                            stepMs = TeleVaultMotion.HomeCardStaggerMs,
                            baseDelayMs = TeleVaultMotion.HomeCardStartDelayMs
                        ),
                        sessionTracker = sessionTracker
                    )
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (right != null) {
            HomeLegendItem(
                slice = right,
                onClick = onCategoryClick?.let { cb -> { cb(right.category) } },
                modifier = Modifier
                    .weight(1f)
                    .teleVaultEnter(
                        entranceKey = "legend_${right.category.name}",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(
                            index = startIndex + 1,
                            stepMs = TeleVaultMotion.HomeCardStaggerMs,
                            baseDelayMs = TeleVaultMotion.HomeCardStartDelayMs
                        ),
                        sessionTracker = sessionTracker
                    )
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun HomeLegendItem(
    slice: HomeStorageSlice,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val dotColor = slice.category.resolveColor()
    val pillShape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 56.dp)
            .neuRaised(
                shape = pillShape,
                fillColor = if (colors.isFlat) colors.cardColor else colors.surface,
                shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                blurRadius = TeleVaultTheme.Shadows.RaisedBlur
            )
            .clip(pillShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("overview_legend_${slice.category.name.lowercase()}")
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = slice.category.label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "${slice.percentage}%",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = colors.text,
                    textAlign = TextAlign.End,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = HashUtils.formatBytes(slice.bytes),
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = colors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
