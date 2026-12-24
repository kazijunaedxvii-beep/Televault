package com.example.gallery

import android.graphics.BitmapFactory
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.core.util.MediaIdentityUtils
import com.example.core.util.pressScale
import com.example.core.util.rememberVerifiedMediaFile
import com.example.database.CloudFileEntity
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.LocalVaultColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class PhotoMonthSection(
    val key: String,
    val label: String,
    val items: List<CloudFileEntity>
)

/**
 * Organizes photos chronologically (newest first) into month/year sections.
 * Current-year sections display standalone month names (e.g. "December"); prior years include the
 * year (e.g. "November 2025").
 */
fun groupPhotosByMonthYear(
    photos: List<CloudFileEntity>,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): List<PhotoMonthSection> {
    if (photos.isEmpty()) return emptyList()
    val currentYear = Instant.ofEpochMilli(nowMs).atZone(zoneId).year
    val sameYearFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())
    val withYearFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

    val sorted = photos.sortedWith(
        compareByDescending<CloudFileEntity> { it.uploadTimestamp }
            .thenByDescending { it.telegramMessageId }
            .thenBy { it.internalId }
    )

    val grouped = LinkedHashMap<YearMonth, MutableList<CloudFileEntity>>()
    for (item in sorted) {
        val ts = item.uploadTimestamp.coerceAtLeast(0L)
        val localDate = Instant.ofEpochMilli(ts).atZone(zoneId).toLocalDate()
        val ym = YearMonth.from(localDate)
        grouped.getOrPut(ym) { mutableListOf() }.add(item)
    }

    return grouped.entries.map { (ym, items) ->
        val sampleDate = ym.atDay(1)
        val label = if (ym.year == currentYear) {
            sameYearFormatter.format(sampleDate)
        } else {
            withYearFormatter.format(sampleDate)
        }
        PhotoMonthSection(
            key = "${ym.year}-${ym.monthValue}",
            label = label,
            items = items
        )
    }
}

/**
 * Returns 4 columns on mobile phones and adapts upward cleanly on wider foldables/tablets.
 */
fun computeMasonryColumnCount(availableWidth: Dp): Int {
    return when {
        availableWidth < 600.dp -> 4
        availableWidth < 840.dp -> (availableWidth / 112.dp).toInt().coerceIn(5, 6)
        else -> (availableWidth / 120.dp).toInt().coerceIn(6, 8)
    }
}

object PhotoAspectRatioCache {
    private const val MIN_RATIO = 0.45f
    private const val MAX_RATIO = 2.2f
    private val cache = ConcurrentHashMap<String, Float>(512)

    fun clampRatio(rawRatio: Float): Float {
        if (rawRatio.isNaN() || rawRatio.isInfinite() || rawRatio <= 0f) return 1f
        return rawRatio.coerceIn(MIN_RATIO, MAX_RATIO)
    }

    fun peek(internalId: String): Float? = cache[internalId]

    fun put(internalId: String, rawRatio: Float): Float {
        val clamped = clampRatio(rawRatio)
        if (cache.size > 2048) {
            cache.clear()
        }
        cache[internalId] = clamped
        return clamped
    }

    fun resolveKnownRatio(file: CloudFileEntity): Float {
        if (file.mediaWidth > 0 && file.mediaHeight > 0) {
            return clampRatio(file.mediaWidth.toFloat() / file.mediaHeight.toFloat())
        }
        return cache[file.internalId] ?: 1f
    }

    fun clear() {
        cache.clear()
    }
}

private fun readOrientedAspectRatio(file: File): Float? {
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        val rawW = opts.outWidth
        val rawH = opts.outHeight
        if (rawW <= 0 || rawH <= 0) return null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val (w, h) = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE -> rawH to rawW
            else -> rawW to rawH
        }
        PhotoAspectRatioCache.clampRatio(w.toFloat() / h.toFloat())
    }.getOrNull()
}

@Composable
fun GooglePhotosMasonryGrid(
    photos: List<CloudFileEntity>,
    selectedIds: Set<String>,
    selectionMode: Boolean,
    bottomContentPadding: Dp,
    onRequestThumb: (CloudFileEntity) -> Unit,
    onPhotoClick: (CloudFileEntity) -> Unit,
    onPhotoLongClick: (CloudFileEntity) -> Unit,
    onToggleSelectIds: ((List<String>, Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val sections = remember(photos) { groupPhotosByMonthYear(photos) }
    val gridState = rememberLazyStaggeredGridState()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columnCount = remember(maxWidth) { computeMasonryColumnCount(maxWidth) }

        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(columnCount),
            state = gridState,
            contentPadding = PaddingValues(
                start = 0.dp,
                end = 0.dp,
                top = 2.dp,
                bottom = bottomContentPadding
            ),
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            verticalItemSpacing = 2.5.dp,
            modifier = Modifier
                .fillMaxSize()
                .testTag("photos_masonry_grid")
        ) {
            sections.forEachIndexed { sectionIndex, section ->
                item(
                    key = "month_${section.key}",
                    span = StaggeredGridItemSpan.FullLine,
                    contentType = "photo_month_header"
                ) {
                    val allMonthSelected = selectionMode &&
                        section.items.isNotEmpty() &&
                        section.items.all { it.internalId in selectedIds }

                    PhotoMonthHeader(
                        label = section.label,
                        photoCount = section.items.size,
                        isFirst = sectionIndex == 0,
                        selectionMode = selectionMode,
                        allMonthSelected = allMonthSelected,
                        onToggleMonthSelect = if (onToggleSelectIds != null) {
                            {
                                onToggleSelectIds(
                                    section.items.map { it.internalId },
                                    !allMonthSelected
                                )
                            }
                        } else null
                    )
                }

                items(
                    items = section.items,
                    key = { it.internalId },
                    contentType = { "photo_masonry_tile" }
                ) { file ->
                    val isSelected = file.internalId in selectedIds
                    PhotoMasonryTile(
                        file = file,
                        isSelected = isSelected,
                        selectionMode = selectionMode,
                        onRequestThumb = { onRequestThumb(file) },
                        onClick = { onPhotoClick(file) },
                        onLongClick = { onPhotoLongClick(file) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoMonthHeader(
    label: String,
    photoCount: Int,
    isFirst: Boolean,
    selectionMode: Boolean,
    allMonthSelected: Boolean,
    onToggleMonthSelect: (() -> Unit)?
) {
    val palette = LocalVaultColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 20.dp,
                end = 20.dp,
                top = if (isFirst) 4.dp else 16.dp,
                bottom = 8.dp
            )
            .testTag("photo_month_header_$label")
    ) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            letterSpacing = (-0.2).sp,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (selectionMode && onToggleMonthSelect != null) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onToggleMonthSelect)
                    .padding(horizontal = 4.dp)
            ) {
                Icon(
                    imageVector = if (allMonthSelected) Icons.Default.CheckCircle else Icons.Outlined.Circle,
                    contentDescription = if (allMonthSelected) "Deselect $label" else "Select all in $label",
                    tint = if (allMonthSelected) palette.accent else palette.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            Text(
                text = if (photoCount == 1) "1 photo" else "$photoCount photos",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.textSecondary
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoMasonryTile(
    file: CloudFileEntity,
    isSelected: Boolean,
    selectionMode: Boolean,
    onRequestThumb: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current

    val thumbFile = rememberVerifiedMediaFile(
        identityKey = "${file.internalId}|${file.telegramChannelId}|${file.telegramMessageId}|${file.versionNumber}|${file.fileSize}|${file.isClientEncrypted}",
        file.thumbnailLocalPath,
        if (!file.isClientEncrypted) file.localCachedPath else null
    )

    LaunchedEffect(file.internalId, file.telegramMessageId, file.versionNumber, thumbFile?.absolutePath) {
        if (thumbFile == null && !file.isClientEncrypted &&
            (file.thumbnailFileId != null || file.thumbnailRemoteFileId != null || file.telegramMessageId > 0L)
        ) {
            onRequestThumb()
        }
    }

    var aspectRatio by remember(file.internalId, file.mediaWidth, file.mediaHeight) {
        mutableFloatStateOf(PhotoAspectRatioCache.resolveKnownRatio(file))
    }

    // Resolve natural orientation off-main-thread when DB row lacks mediaWidth/mediaHeight.
    LaunchedEffect(file.internalId, file.mediaWidth, file.mediaHeight, thumbFile?.absolutePath) {
        if ((file.mediaWidth <= 0 || file.mediaHeight <= 0) &&
            thumbFile != null &&
            PhotoAspectRatioCache.peek(file.internalId) == null
        ) {
            val resolved = withContext(Dispatchers.IO) { readOrientedAspectRatio(thumbFile) }
            if (resolved != null) {
                aspectRatio = PhotoAspectRatioCache.put(file.internalId, resolved)
            }
        }
    }

    val insetPadding by animateDpAsState(
        targetValue = if (isSelected) 7.dp else 0.dp,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "photo_select_inset"
    )
    val selectedCorner by animateDpAsState(
        targetValue = if (isSelected) 8.dp else 0.dp,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "photo_select_corner"
    )

    val placeholderColor = palette.shadowDark.copy(alpha = if (palette.isDark) 0.55f else 0.35f)
    val selectionContainerColor = if (isSelected) {
        palette.accent
    } else {
        placeholderColor
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .background(selectionContainerColor)
            .pressScale(pressedScale = 0.96f)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("photo_item_${file.internalId}")
    ) {
        val thumbKey = remember(
            file.internalId,
            file.telegramChannelId,
            file.telegramMessageId,
            file.versionNumber,
            file.fileSize,
            file.sha256Hash,
            thumbFile?.absolutePath,
            thumbFile?.lastModified(),
            thumbFile?.length()
        ) {
            if (thumbFile != null) {
                MediaIdentityUtils.coilCacheKey("photos_masonry", file, thumbFile)
            } else null
        }
        val thumbRequest = remember(thumbKey, thumbFile, context) {
            if (thumbFile != null && thumbKey != null) {
                ImageRequest.Builder(context)
                    .data(thumbFile)
                    .size(420, 420)
                    .precision(Precision.INEXACT)
                    .allowRgb565(true)
                    .scale(Scale.FILL)
                    .memoryCacheKey(thumbKey)
                    .diskCacheKey(thumbKey)
                    .placeholder(null)
                    .error(null)
                    .crossfade(false)
                    .build()
            } else null
        }
        CoverThumb(
            model = thumbRequest,
            cacheKey = thumbKey,
            contentDescription = file.originalFilename,
            outerRadius = selectedCorner,
            gap = 0.dp,
            showShadow = false,
            surfaceColor = Color.Transparent,
            placeholderColor = placeholderColor,
            onSuccess = { success ->
                if (file.mediaWidth <= 0 || file.mediaHeight <= 0) {
                    val drawable = success.result.drawable
                    val dw = drawable.intrinsicWidth
                    val dh = drawable.intrinsicHeight
                    if (dw > 0 && dh > 0) {
                        aspectRatio = PhotoAspectRatioCache.put(
                            file.internalId,
                            dw.toFloat() / dh.toFloat()
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(insetPadding),
            placeholder = {
                Icon(
                    imageVector = if (file.isClientEncrypted) Icons.Outlined.Lock else Icons.Outlined.Image,
                    contentDescription = file.originalFilename,
                    tint = palette.textSecondary.copy(alpha = 0.55f),
                    modifier = Modifier.size(22.dp)
                )
            }
        )

        if (selectionMode) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) palette.accent else palette.surface.copy(alpha = 0.85f)
                    )
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.Check else Icons.Outlined.Circle,
                    contentDescription = if (isSelected) "Selected" else "Select photo",
                    tint = if (isSelected) palette.onAccent else palette.text,
                    modifier = Modifier.size(if (isSelected) 14.dp else 20.dp)
                )
            }
        }
    }
}

@Composable
fun PhotoMasonrySkeletonGrid(
    bottomContentPadding: Dp = 128.dp,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val transition = rememberInfiniteTransition(label = "photos_skeleton")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "photos_skeleton_alpha"
    )
    val shimmerColor = if (palette.isDark) {
        palette.shadowLight.copy(alpha = pulseAlpha * 0.55f)
    } else {
        palette.shadowDark.copy(alpha = pulseAlpha * 0.45f)
    }
    val sampleRatios = remember {
        listOf(0.75f, 1.33f, 0.8f, 1.0f, 1.4f, 0.72f, 1.25f, 0.78f, 1.0f, 0.68f, 1.33f, 0.85f)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columns = remember(maxWidth) { computeMasonryColumnCount(maxWidth) }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(columns),
            userScrollEnabled = false,
            contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 4.dp, bottom = bottomContentPadding),
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            verticalItemSpacing = 2.5.dp,
            modifier = Modifier.fillMaxSize()
        ) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .size(width = 110.dp, height = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(shimmerColor)
                )
            }
            items(count = 16) { idx ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(sampleRatios[idx % sampleRatios.size])
                        .background(shimmerColor)
                )
            }
        }
    }
}
