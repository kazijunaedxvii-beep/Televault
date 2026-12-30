package com.example.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.AudioPlaybackState
import com.example.audio.GlossyPlayPauseButton
import com.example.audio.MusicControlIconButton
import com.example.audio.MusicCoverGlowBackdrop
import com.example.audio.MusicDayPalette
import com.example.audio.MusicNightPalette
import com.example.audio.MusicPlaybackChipsRow
import com.example.audio.RepeatMode
import com.example.audio.SleepTimerOption
import com.example.audio.VinylCircularSeekDisc
import com.example.audio.musicMaterialColorScheme
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.storage.CloudViewTarget
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.VaultShapes
import com.example.ui.theme.VaultTypography
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import com.example.search.index.BanglaTessDataManager
import com.example.search.index.NormalizedWordBox
import com.example.search.index.OnDeviceOcrEngine
import com.example.search.index.SearchTextUtils
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun UniversalFileViewerContent(
    cloudFile: CloudFileEntity,
    localFile: File?,
    viewerKind: DocumentViewerKind,
    audioPlaybackState: AudioPlaybackState,
    onPlayAudioTrack: () -> Unit,
    onToggleAudioPlayPause: () -> Unit,
    onSeekAudio: (Long) -> Unit,
    onNextAudio: () -> Unit,
    onPrevAudio: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onChromeToggle: () -> Unit,
    modifier: Modifier = Modifier,
    chromeVisible: Boolean = true,
    onZoomChanged: (Boolean) -> Unit = {},
    cloudPdfStream: CloudViewTarget.CloudPdfStream? = null,
    onOpenCloudPdfProxy: (suspend (Int, Long) -> Result<Pair<ParcelFileDescriptor, () -> Unit>>)? = null,
    initialPage: Int = 0,
    highlightQuery: String? = null
) {
    when (viewerKind) {
        DocumentViewerKind.PDF -> PdfDocumentViewer(
            pdfFile = localFile,
            cloudPdfStream = cloudPdfStream,
            onOpenCloudPdfProxy = onOpenCloudPdfProxy,
            fileNameOverride = cloudFile.originalFilename,
            fileSizeOverride = cloudFile.fileSize,
            onOpenExternal = onOpenExternal,
            onShare = onShare,
            onChromeToggle = onChromeToggle,
            chromeVisible = chromeVisible,
            onZoomChanged = onZoomChanged,
            initialPage = initialPage,
            highlightQuery = highlightQuery,
            modifier = modifier
        )
        DocumentViewerKind.WORD -> if (localFile != null) {
            WordDocumentViewer(
                docFile = localFile,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Loading document...", modifier = modifier)
        }
        DocumentViewerKind.EXCEL -> if (localFile != null) {
            ExcelSpreadsheetViewer(
                sheetFile = localFile,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Loading spreadsheet...", modifier = modifier)
        }
        DocumentViewerKind.POWERPOINT -> if (localFile != null) {
            PowerPointSlideViewer(
                deckFile = localFile,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Loading presentation...", modifier = modifier)
        }
        DocumentViewerKind.EPUB -> if (localFile != null) {
            EpubBookViewer(
                epubFile = localFile,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Opening book...", modifier = modifier)
        }
        DocumentViewerKind.CSV -> if (localFile != null) {
            TextAndCsvViewer(
                file = localFile,
                isCsv = true,
                isRtf = false,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Loading CSV...", modifier = modifier)
        }
        DocumentViewerKind.RTF -> if (localFile != null) {
            TextAndCsvViewer(
                file = localFile,
                isCsv = false,
                isRtf = true,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Loading text...", modifier = modifier)
        }
        DocumentViewerKind.TEXT -> if (localFile != null) {
            TextAndCsvViewer(
                file = localFile,
                isCsv = false,
                isRtf = false,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Loading text...", modifier = modifier)
        }
        DocumentViewerKind.ZIP -> if (localFile != null) {
            ZipArchiveViewer(
                zipFile = localFile,
                onOpenExternal = onOpenExternal,
                modifier = modifier
            )
        } else {
            ViewerLoadingIndicator(label = "Inspecting archive...", modifier = modifier)
        }
        DocumentViewerKind.AUDIO -> IntegratedAudioViewerCard(
            cloudFile = cloudFile,
            playbackState = audioPlaybackState,
            onPlayThisTrack = onPlayAudioTrack,
            onTogglePlayPause = onToggleAudioPlayPause,
            onSeek = onSeekAudio,
            onNext = onNextAudio,
            onPrev = onPrevAudio,
            onOpenExternal = onOpenExternal,
            onShare = onShare,
            modifier = modifier
        )
        DocumentViewerKind.IMAGE,
        DocumentViewerKind.VIDEO,
        DocumentViewerKind.UNSUPPORTED -> UnsupportedFileFallbackCard(
            fileName = cloudFile.originalFilename,
            mimeType = cloudFile.mimeType,
            fileSize = cloudFile.fileSize,
            onOpenExternal = onOpenExternal,
            onShare = onShare,
            modifier = modifier
        )
    }
}

private sealed interface PdfOpenResult {
    data object Loading : PdfOpenResult
    data class Ready(val holder: PdfRendererHolder) : PdfOpenResult
    data class Failed(val errorMessage: String?) : PdfOpenResult
}

internal object PdfViewerHelpers {
    fun classifyOpenError(t: Throwable): String = when (t) {
        is SecurityException ->
            "This PDF is password-protected or encrypted and cannot be opened."
        is FileNotFoundException ->
            "This PDF file could not be found on device storage."
        is OutOfMemoryError ->
            "Not enough memory to open this PDF."
        is IOException -> {
            val msg = t.message.orEmpty()
            when {
                msg.contains("password", ignoreCase = true) || msg.contains("encrypt", ignoreCase = true) ->
                    "This PDF is password-protected or encrypted and cannot be opened."
                msg.contains("Timed out", ignoreCase = true) || msg.contains("stream", ignoreCase = true) ->
                    msg
                msg.contains("cannot create document", ignoreCase = true) ||
                    msg.contains("not in PDF format", ignoreCase = true) ||
                    msg.contains("corrupt", ignoreCase = true) ->
                    "This PDF file appears corrupted or malformed."
                else -> msg.ifBlank { "Unable to read this PDF file." }
            }
        }
        else -> {
            val msg = t.localizedMessage.orEmpty()
            when {
                msg.contains("password", ignoreCase = true) || msg.contains("security", ignoreCase = true) ->
                    "This PDF is password-protected or encrypted and cannot be opened."
                else -> msg.ifBlank { "Unable to open this PDF natively." }
            }
        }
    }

    fun computeTargetRenderWidthPx(viewportWidthPx: Int, zoomScale: Float): Int {
        val bucketZoom = when {
            zoomScale <= 1.15f -> 1.0f
            zoomScale <= 1.85f -> 1.5f
            zoomScale <= 2.65f -> 2.25f
            else -> 3.0f
        }
        return (viewportWidthPx.coerceAtLeast(360) * bucketZoom)
            .roundToInt()
            .coerceIn(720, 2400)
    }
}

@Composable
fun PdfDocumentViewer(
    pdfFile: File?,
    onOpenExternal: () -> Unit,
    onChromeToggle: () -> Unit,
    modifier: Modifier = Modifier,
    chromeVisible: Boolean = true,
    onZoomChanged: (Boolean) -> Unit = {},
    cloudPdfStream: CloudViewTarget.CloudPdfStream? = null,
    onOpenCloudPdfProxy: (suspend (Int, Long) -> Result<Pair<ParcelFileDescriptor, () -> Unit>>)? = null,
    fileNameOverride: String? = null,
    fileSizeOverride: Long = 0L,
    onShare: () -> Unit = onOpenExternal,
    initialPage: Int = 0,
    highlightQuery: String? = null
) {
    val palette = LocalVaultColors.current
    val animationsEnabled = LocalAnimationsEnabled.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val appContext = LocalContext.current.applicationContext

    val resolvedName = fileNameOverride ?: pdfFile?.name ?: cloudPdfStream?.fileName ?: "Document.pdf"
    val resolvedSize = when {
        fileSizeOverride > 0L -> fileSizeOverride
        pdfFile != null -> pdfFile.length()
        cloudPdfStream != null -> cloudPdfStream.fileSize
        else -> 0L
    }
    val pdfIdentityKey = if (pdfFile != null) {
        "file_${pdfFile.absolutePath}_${pdfFile.lastModified()}_${pdfFile.length()}"
    } else if (cloudPdfStream != null) {
        "cloud_${cloudPdfStream.internalId}_${cloudPdfStream.tdLibFileId}_${cloudPdfStream.fileSize}"
    } else {
        "empty_pdf"
    }

    val listState = androidx.compose.runtime.key(pdfIdentityKey) { rememberLazyListState() }
    var zoomScale by remember(pdfIdentityKey) { mutableFloatStateOf(1.0f) }
    var panOffsetX by remember(pdfIdentityKey) { mutableFloatStateOf(0f) }
    var showJumpDialog by remember(pdfIdentityKey) { mutableStateOf(false) }
    var retryCounter by remember(pdfIdentityKey) { mutableIntStateOf(0) }
    var activeHighlightQuery by remember(pdfIdentityKey, highlightQuery) {
        mutableStateOf(highlightQuery?.trim()?.takeIf { it.isNotEmpty() })
    }
    var didJumpToInitialPage by remember(pdfIdentityKey, initialPage) { mutableStateOf(false) }
    val hasHighlightQuery = !activeHighlightQuery.isNullOrBlank()
    val highlightOcrEngine = remember(pdfIdentityKey, hasHighlightQuery) {
        if (hasHighlightQuery) {
            OnDeviceOcrEngine(appContext, BanglaTessDataManager(appContext, OkHttpClient()))
        } else {
            null
        }
    }
    DisposableEffect(highlightOcrEngine) {
        onDispose { highlightOcrEngine?.close() }
    }

    val openState = produceState<PdfOpenResult>(
        initialValue = PdfOpenResult.Loading,
        key1 = pdfIdentityKey,
        key2 = retryCounter
    ) {
        value = PdfOpenResult.Loading
        value = withContext(Dispatchers.IO) {
            try {
                if (pdfFile != null) {
                    if (!pdfFile.exists() || pdfFile.length() <= 0L) {
                        return@withContext PdfOpenResult.Failed("This PDF file is missing or empty.")
                    }
                    val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = try {
                        PdfRenderer(pfd)
                    } catch (t: Throwable) {
                        runCatching { pfd.close() }
                        throw t
                    }
                    PdfOpenResult.Ready(PdfRendererHolder(pfd, renderer))
                } else if (cloudPdfStream != null && onOpenCloudPdfProxy != null) {
                    val (pfd, cleanup) = onOpenCloudPdfProxy(
                        cloudPdfStream.tdLibFileId,
                        cloudPdfStream.fileSize
                    ).getOrThrow()
                    val renderer = try {
                        PdfRenderer(pfd)
                    } catch (t: Throwable) {
                        runCatching { pfd.close() }
                        runCatching { cleanup() }
                        throw t
                    }
                    PdfOpenResult.Ready(PdfRendererHolder(pfd, renderer, cleanup))
                } else {
                    PdfOpenResult.Failed("Cloud PDF stream is unavailable")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (oom: OutOfMemoryError) {
                PdfOpenResult.Failed(PdfViewerHelpers.classifyOpenError(oom))
            } catch (t: Throwable) {
                PdfOpenResult.Failed(PdfViewerHelpers.classifyOpenError(t))
            }
        }
    }

    val readyHolder = (openState.value as? PdfOpenResult.Ready)?.holder
    DisposableEffect(readyHolder) {
        onDispose {
            onZoomChanged(false)
            readyHolder?.closeQuietly()
        }
    }

    LaunchedEffect(zoomScale) {
        if (zoomScale <= 1.01f) {
            panOffsetX = 0f
            onZoomChanged(false)
        } else {
            onZoomChanged(true)
        }
    }

    if (openState.value is PdfOpenResult.Loading) {
        ViewerLoadingIndicator(
            label = if (cloudPdfStream != null && pdfFile == null) "Streaming PDF from Telegram Cloud..." else "Opening PDF...",
            modifier = modifier
        )
        return
    }
    if (readyHolder == null || readyHolder.pageCount <= 0) {
        val failureMsg = (openState.value as? PdfOpenResult.Failed)?.errorMessage
        UnsupportedFileFallbackCard(
            fileName = resolvedName,
            mimeType = "application/pdf",
            fileSize = resolvedSize,
            subtitleOverride = failureMsg ?: "This PDF could not be rendered natively or has no pages.",
            onOpenExternal = onOpenExternal,
            onShare = onShare,
            onRetry = { retryCounter += 1 },
            modifier = modifier
        )
        return
    }
    val holder = readyHolder

    LaunchedEffect(holder, initialPage) {
        if (!didJumpToInitialPage && initialPage > 0) {
            didJumpToInitialPage = true
            listState.scrollToItem((initialPage - 1).coerceIn(0, holder.pageCount - 1))
        }
    }

    val currentPage by remember(pdfIdentityKey, holder.pageCount) {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, holder.pageCount) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewportWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(360f) }
        val renderWidthPx = PdfViewerHelpers.computeTargetRenderWidthPx(viewportWidthPx.toInt(), zoomScale)
        val maxPanPx = ((viewportWidthPx * (zoomScale - 1f)) * 0.5f).coerceAtLeast(0f)

        val gestureModifier = Modifier
            .fillMaxSize()
            .pointerInput(pdfIdentityKey, maxPanPx) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val pan = event.calculatePan()
                            if (zoomChange != 1f || pan != androidx.compose.ui.geometry.Offset.Zero) {
                                val nextZoom = (zoomScale * zoomChange).coerceIn(1.0f, 4.0f)
                                val nextMaxPan = ((viewportWidthPx * (nextZoom - 1f)) * 0.5f).coerceAtLeast(0f)
                                zoomScale = nextZoom
                                panOffsetX = if (nextZoom <= 1.01f) {
                                    0f
                                } else {
                                    (panOffsetX + pan.x).coerceIn(-nextMaxPan, nextMaxPan)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (zoomScale > 1.02f && pressedCount == 1) {
                            val pan = event.calculatePan()
                            // Consume horizontal panning when zoomed in so vertical scroll remains smooth
                            if (abs(pan.x) > abs(pan.y) && abs(pan.x) > 0.5f) {
                                panOffsetX = (panOffsetX + pan.x).coerceIn(-maxPanPx, maxPanPx)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(pdfIdentityKey, viewportWidthPx) {
                detectTapGestures(
                    onTap = { onChromeToggle() },
                    onDoubleTap = { tapOffset ->
                        if (zoomScale > 1.15f) {
                            zoomScale = 1.0f
                            panOffsetX = 0f
                        } else {
                            val targetZoom = 2.25f
                            val nextMaxPan = ((viewportWidthPx * (targetZoom - 1f)) * 0.5f).coerceAtLeast(0f)
                            val centerBiasX = (viewportWidthPx * 0.5f - tapOffset.x) * (targetZoom - 1f)
                            zoomScale = targetZoom
                            panOffsetX = centerBiasX.coerceIn(-nextMaxPan, nextMaxPan)
                        }
                    }
                )
            }

        Box(modifier = gestureModifier) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = if (chromeVisible) 92.dp else 18.dp,
                    bottom = if (chromeVisible) 144.dp else 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .testTag("pdf_viewer_list")
            ) {
                items(holder.pageCount, key = { pageIdx -> "${pdfIdentityKey}_$pageIdx" }) { pageIndex ->
                    val safePanX = panOffsetX.coerceIn(-maxPanPx, maxPanPx)
                    PdfPageCard(
                        holder = holder,
                        pageIndex = pageIndex,
                        renderWidthPx = renderWidthPx,
                        highlightQuery = activeHighlightQuery,
                        highlightOcrEngine = highlightOcrEngine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .layout { measurable, constraints ->
                                val baseWidth = constraints.maxWidth.coerceAtLeast(1)
                                val zoomedWidth = (baseWidth * zoomScale).roundToInt().coerceAtLeast(baseWidth)
                                val placeable = measurable.measure(
                                    constraints.copy(minWidth = zoomedWidth, maxWidth = zoomedWidth)
                                )
                                val xOffset = ((baseWidth - zoomedWidth) / 2f + safePanX).roundToInt()
                                layout(baseWidth, placeable.height) {
                                    placeable.placeRelative(x = xOffset, y = 0)
                                }
                            }
                    )
                }
            }
        }

        // Flat themed search-match banner (zero neumorphic shadows)
        val bannerQuery = activeHighlightQuery
        if (!bannerQuery.isNullOrBlank()) {
            val borderColor = if (palette.borderSubtle.alpha > 0.05f) {
                palette.borderSubtle
            } else {
                palette.accent.copy(alpha = 0.4f)
            }
            Surface(
                shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                color = palette.cardColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 74.dp, end = 96.dp)
                    .testTag("pdf_highlight_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (SearchTextUtils.containsBanglaScript(bannerQuery)) {
                            "Matched: \"$bannerQuery\" (Page $currentPage)"
                        } else {
                            "Highlighting: \"$bannerQuery\""
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    IconButton(
                        onClick = { activeHighlightQuery = null },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_highlight_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear highlight",
                            tint = palette.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Top-right compact fullscreen / page badge
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(if (animationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (animationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 74.dp, end = 20.dp)
        ) {
            CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .neuRaised(
                            shape = CircleShape,
                            shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                            blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                        )
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${(zoomScale * 100f).roundToInt()}%",
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                    IconButton(
                        onClick = onChromeToggle,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_fullscreen_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fullscreen,
                            contentDescription = "Full-screen reading mode",
                            tint = palette.accent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        // Subtle fullscreen restore pill when chrome is hidden
        AnimatedVisibility(
            visible = !chromeVisible,
            enter = fadeIn(tween(if (animationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (animationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp, end = 20.dp)
        ) {
            IconButton(
                onClick = onChromeToggle,
                modifier = Modifier
                    .size(48.dp)
                    .neuRaised(
                        shape = CircleShape,
                        shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                        blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                    )
                    .testTag("pdf_exit_fullscreen_button")
            ) {
                Icon(
                    imageVector = Icons.Default.FullscreenExit,
                    contentDescription = "Show PDF controls",
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Compact floating PDF reader toolbar above MediaViewerScreen bottom action bar
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(if (animationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (animationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 78.dp)
        ) {
            CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .neuRaised(
                            shape = CircleShape,
                            shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                            blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    IconButton(
                        onClick = {
                            val targetIdx = (currentPage - 2).coerceAtLeast(0)
                            scope.launch { listState.animateScrollToItem(targetIdx) }
                        },
                        enabled = currentPage > 1,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_prev_page")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous page",
                            tint = if (currentPage > 1) palette.text else palette.mutedText.copy(alpha = 0.45f)
                        )
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable { showJumpDialog = true }
                            .padding(horizontal = 8.dp)
                            .testTag("pdf_page_indicator")
                    ) {
                        Text(
                            text = "$currentPage / ${holder.pageCount}",
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.text
                        )
                    }

                    IconButton(
                        onClick = {
                            val targetIdx = currentPage.coerceAtMost(holder.pageCount - 1)
                            scope.launch { listState.animateScrollToItem(targetIdx) }
                        },
                        enabled = currentPage < holder.pageCount,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_next_page")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next page",
                            tint = if (currentPage < holder.pageCount) palette.text else palette.mutedText.copy(alpha = 0.45f)
                        )
                    }

                    IconButton(
                        onClick = {
                            val next = (zoomScale - 0.5f).coerceIn(1.0f, 4.0f)
                            zoomScale = next
                            if (next <= 1.01f) panOffsetX = 0f
                        },
                        enabled = zoomScale > 1.02f,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_zoom_out")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ZoomOut,
                            contentDescription = "Zoom out",
                            tint = if (zoomScale > 1.02f) palette.accent else palette.mutedText.copy(alpha = 0.45f),
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            zoomScale = 1.0f
                            panOffsetX = 0f
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_fit_width")
                    ) {
                        Icon(
                            imageVector = Icons.Default.FitScreen,
                            contentDescription = "Fit to width",
                            tint = if (zoomScale > 1.02f) palette.accent else palette.mutedText,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            zoomScale = (zoomScale + 0.5f).coerceIn(1.0f, 4.0f)
                        },
                        enabled = zoomScale < 3.95f,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pdf_zoom_in")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ZoomIn,
                            contentDescription = "Zoom in",
                            tint = if (zoomScale < 3.95f) palette.accent else palette.mutedText.copy(alpha = 0.45f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    if (showJumpDialog) {
        var pageInput by remember(currentPage) { mutableStateOf(currentPage.toString()) }
        var pageError by remember { mutableStateOf<String?>(null) }
        NeuDialog(
            onDismissRequest = { showJumpDialog = false },
            title = "Jump to Page"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter a page number between 1 and ${holder.pageCount}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText
                )
                NeuTextField(
                    value = pageInput,
                    onValueChange = { raw ->
                        pageInput = raw.filter { it.isDigit() }
                        pageError = null
                    },
                    placeholder = "Page (1-${holder.pageCount})",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.testTag("pdf_jump_input")
                )
                if (pageError != null) {
                    Text(
                        text = pageError ?: "",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.errorTint
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    NeuPillButton(
                        onClick = { showJumpDialog = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
                    }
                    NeuPillButton(
                        onClick = {
                            val parsed = pageInput.toIntOrNull()
                            if (parsed == null || parsed !in 1..holder.pageCount) {
                                pageError = "Enter 1 to ${holder.pageCount}"
                            } else {
                                showJumpDialog = false
                                scope.launch { listState.scrollToItem(parsed - 1) }
                            }
                        },
                        isAccent = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pdf_jump_go_button")
                    ) {
                        Text("Go", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.onAccent)
                    }
                }
            }
        }
    }
}

private data class PdfCacheKey(val pageIndex: Int, val widthPx: Int)

private class PdfRendererHolder(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val onCloseCleanup: (() -> Unit)? = null
) {
    val pageCount: Int = renderer.pageCount
    private val mutex = Mutex()

    @Volatile
    private var closed = false
    private val aspectRatios = HashMap<Int, Float>()

    private val pageCache = object : LruCache<PdfCacheKey, Bitmap>(computeCacheBudgetKb()) {
        override fun sizeOf(key: PdfCacheKey, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun getCachedAspectRatio(index: Int): Float? = synchronized(aspectRatios) { aspectRatios[index] }

    suspend fun renderPage(index: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (closed || index !in 0 until pageCount) return@withContext null
        val requestedWidth = targetWidthPx.coerceIn(720, 2400)
        val cacheKey = PdfCacheKey(index, requestedWidth)
        pageCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        mutex.withLock {
            coroutineContext.ensureActive()
            if (closed) return@withLock null
            pageCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withLock it }

            var attemptWidth = requestedWidth
            for (attempt in 0..1) {
                try {
                    return@withLock renderer.openPage(index).use { page ->
                        val ratioAspect = page.width.toFloat() / page.height.coerceAtLeast(1).toFloat()
                        synchronized(aspectRatios) { aspectRatios[index] = ratioAspect }

                        val ratio = attemptWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetHeight = (page.height * ratio).toInt().coerceIn(240, 4096)
                        val bitmap = Bitmap.createBitmap(attemptWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(AndroidColor.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pageCache.put(PdfCacheKey(index, attemptWidth), bitmap)
                        bitmap
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: OutOfMemoryError) {
                    pageCache.trimToSize(pageCache.maxSize() / 3)
                    attemptWidth = 720
                } catch (_: Throwable) {
                    return@withLock null
                }
            }
            null
        }
    }

    fun closeQuietly() {
        closed = true
        runCatching { renderer.close() }
        runCatching { pfd.close() }
        runCatching { onCloseCleanup?.invoke() }
        pageCache.evictAll()
    }

    companion object {
        private fun computeCacheBudgetKb(): Int {
            val maxAppHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt().coerceAtLeast(32_768)
            return (maxAppHeapKb / 8).coerceIn(16_384, 49_152)
        }
    }
}

@Composable
private fun PdfPageCard(
    holder: PdfRendererHolder,
    pageIndex: Int,
    renderWidthPx: Int,
    highlightQuery: String? = null,
    highlightOcrEngine: OnDeviceOcrEngine? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    var currentBitmap by remember(holder, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var renderFailed by remember(holder, pageIndex) { mutableStateOf(false) }
    var highlightBoxes by remember(holder, pageIndex, highlightQuery) {
        mutableStateOf<List<NormalizedWordBox>>(emptyList())
    }

    LaunchedEffect(holder, pageIndex, renderWidthPx) {
        renderFailed = false
        val bmp = holder.renderPage(pageIndex, renderWidthPx)
        if (bmp != null) {
            currentBitmap = bmp
        } else if (currentBitmap == null) {
            renderFailed = true
        }
    }

    LaunchedEffect(currentBitmap, highlightQuery, highlightOcrEngine) {
        val bmp = currentBitmap
        val query = highlightQuery?.trim().orEmpty()
        if (bmp == null || bmp.isRecycled || query.isEmpty() || highlightOcrEngine == null ||
            SearchTextUtils.containsBanglaScript(query)
        ) {
            highlightBoxes = emptyList()
            return@LaunchedEffect
        }
        highlightBoxes = highlightOcrEngine.findWordBoxes(bmp, query)
    }

    val knownAspect = currentBitmap?.let {
        it.width.toFloat() / it.height.coerceAtLeast(1).toFloat()
    } ?: holder.getCachedAspectRatio(pageIndex) ?: 0.707f // standard A4/Letter ratio fallback

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .neuRaised(
                shape = RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail),
                shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                blurRadius = TeleVaultTheme.Shadows.RaisedBlur
            )
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
            .background(Color.White)
    ) {
        val bmp = currentBitmap
        if (bmp != null && !bmp.isRecycled) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(knownAspect.coerceIn(0.35f, 2.8f))
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "PDF page ${pageIndex + 1}",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxSize()
                )
                if (highlightBoxes.isNotEmpty()) {
                    val fillColor = palette.accent.copy(alpha = 0.28f)
                    val strokeColor = palette.accent.copy(alpha = 0.85f)
                    ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                        for (box in highlightBoxes) {
                            val left = box.left * size.width
                            val top = box.top * size.height
                            val w = ((box.right - box.left) * size.width).coerceAtLeast(4f)
                            val h = ((box.bottom - box.top) * size.height).coerceAtLeast(4f)
                            drawRect(
                                color = fillColor,
                                topLeft = Offset(left, top),
                                size = Size(w, h)
                            )
                            drawRect(
                                color = strokeColor,
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                                style = Stroke(width = 2f)
                            )
                        }
                    }
                }
            }
        } else if (renderFailed) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(knownAspect.coerceIn(0.35f, 2.8f))
                    .padding(16.dp)
            ) {
                Text(
                    text = "Could not render page ${pageIndex + 1}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.mutedText,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(knownAspect.coerceIn(0.35f, 2.8f))
            ) {
                CircularProgressIndicator(color = palette.accent, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
fun WordDocumentViewer(
    docFile: File,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val parsed by produceState<Result<ParsedWordDocument>?>(initialValue = null, docFile.absolutePath, docFile.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { DocumentParsers.parseWordDocument(docFile) } }
    }

    val result = parsed
    if (result == null) {
        ViewerLoadingIndicator("Loading document...", modifier)
        return
    }
    val doc = result.getOrNull()
    if (doc == null || doc.blocks.isEmpty()) {
        UnsupportedFileFallbackCard(
            fileName = docFile.name,
            mimeType = "application/msword",
            fileSize = docFile.length(),
            subtitleOverride = doc?.note ?: "Could not render this Word file natively.",
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 96.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("word_document_viewer")
    ) {
        if (!doc.note.isNullOrBlank()) {
            item {
                ViewerNoticeBanner(text = doc.note, onOpenExternal = onOpenExternal)
            }
        }
        items(doc.blocks) { block ->
            NeuCard(cornerRadius = TeleVaultTheme.Radii.Card, modifier = Modifier.fillMaxWidth()) {
                when (block) {
                    is WordBlock.Heading -> Text(
                        text = block.text,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = when (block.level) {
                            1 -> 20.sp
                            2 -> 17.sp
                            else -> 15.sp
                        },
                        color = palette.text
                    )
                    is WordBlock.Paragraph -> Text(
                        text = block.text,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = palette.text
                    )
                    is WordBlock.Table -> Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        block.rows.forEachIndexed { rIdx, row ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                                    .then(
                                        if (rIdx == 0) {
                                            Modifier.neuPressed(
                                                shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                                                shadowOffset = TeleVaultTheme.Shadows.TilePressedOffset,
                                                blurRadius = TeleVaultTheme.Shadows.TilePressedBlur
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                row.forEach { cell ->
                                    Text(
                                        text = cell.ifBlank { " " },
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = if (rIdx == 0) palette.accent else palette.text,
                                        modifier = Modifier.width(120.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ExcelSpreadsheetViewer(
    sheetFile: File,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val parsed by produceState<Result<ParsedWorkbook>?>(initialValue = null, sheetFile.absolutePath, sheetFile.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { DocumentParsers.parseExcelWorkbook(sheetFile) } }
    }
    val result = parsed
    if (result == null) {
        ViewerLoadingIndicator("Loading spreadsheet...", modifier)
        return
    }
    val workbook = result.getOrNull()
    if (workbook == null || workbook.sheets.isEmpty()) {
        UnsupportedFileFallbackCard(
            fileName = sheetFile.name,
            mimeType = "application/vnd.ms-excel",
            fileSize = sheetFile.length(),
            subtitleOverride = workbook?.note ?: "Unable to render this spreadsheet natively.",
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
        return
    }

    var selectedSheetIdx by remember(sheetFile.absolutePath, sheetFile.lastModified()) { mutableIntStateOf(0) }
    val activeSheet = workbook.sheets[selectedSheetIdx.coerceIn(0, workbook.sheets.lastIndex)]

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 86.dp, bottom = 96.dp)
            .testTag("excel_spreadsheet_viewer")
    ) {
        if (!workbook.note.isNullOrBlank()) {
            Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                ViewerNoticeBanner(text = workbook.note, onOpenExternal = onOpenExternal)
            }
        }
        if (workbook.sheets.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(workbook.sheets) { idx, sheet ->
                    val selected = idx == selectedSheetIdx
                    NeuChip(
                        label = sheet.name,
                        selected = selected,
                        onClick = { selectedSheetIdx = idx }
                    )
                }
            }
        }

        val horizScroll = androidx.compose.runtime.key(sheetFile.absolutePath, selectedSheetIdx) { rememberScrollState() }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (activeSheet.rows.isEmpty()) {
                item {
                    NeuCard(cornerRadius = TeleVaultTheme.Radii.Card, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "This sheet is empty.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.mutedText
                        )
                    }
                }
            } else {
                itemsIndexed(activeSheet.rows) { rIdx, row ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (rIdx == 0) {
                                    Modifier.neuPressed(
                                        shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                                        shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                                        blurRadius = TeleVaultTheme.Shadows.PressedBlur
                                    )
                                } else {
                                    Modifier.neuRaised(
                                        shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                                        shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                                        blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                                    )
                                }
                            )
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .horizontalScroll(horizScroll)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "${rIdx + 1}",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.mutedText,
                                modifier = Modifier.width(28.dp)
                            )
                            row.forEach { cell ->
                                Text(
                                    text = cell.ifBlank { "—" },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = if (rIdx == 0) palette.accent else palette.text,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(116.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PowerPointSlideViewer(
    deckFile: File,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val parsed by produceState<Result<ParsedPresentation>?>(initialValue = null, deckFile.absolutePath, deckFile.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { DocumentParsers.parsePowerPointDeck(deckFile) } }
    }
    val result = parsed
    if (result == null) {
        ViewerLoadingIndicator("Loading presentation...", modifier)
        return
    }
    val deck = result.getOrNull()
    if (deck == null || deck.slides.isEmpty()) {
        UnsupportedFileFallbackCard(
            fileName = deckFile.name,
            mimeType = "application/vnd.ms-powerpoint",
            fileSize = deckFile.length(),
            subtitleOverride = deck?.note ?: "Unable to render slides natively.",
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 92.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("powerpoint_slide_viewer")
    ) {
        if (!deck.note.isNullOrBlank()) {
            item { ViewerNoticeBanner(text = deck.note, onOpenExternal = onOpenExternal) }
        }
        items(deck.slides, key = { "${deckFile.absolutePath}_${deckFile.lastModified()}_${it.number}" }) { slide ->
            var showNotes by remember(deckFile.absolutePath, deckFile.lastModified(), slide.number) { mutableStateOf(false) }
            NeuCard(cornerRadius = TeleVaultTheme.Radii.Card, modifier = Modifier.fillMaxWidth()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Slideshow,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Slide ${slide.number}",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.accent
                        )
                    }
                    if (!slide.title.isNullOrBlank()) {
                        Text(
                            text = slide.title,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = palette.text
                        )
                    }
                    slide.bodyLines.forEach { line ->
                        Text(
                            text = "• $line",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = palette.text
                        )
                    }
                    if (!slide.notes.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showNotes = !showNotes }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (showNotes) "Hide speaker notes" else "Speaker notes",
                                fontFamily = RobotoBoldFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.accent
                            )
                            Icon(
                                imageVector = if (showNotes) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (showNotes) {
                            Text(
                                text = slide.notes,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = palette.mutedText
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EpubBookViewer(
    epubFile: File,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val parsed by produceState<Result<ParsedEpubBook>?>(initialValue = null, epubFile.absolutePath, epubFile.lastModified()) {
        value = withContext(Dispatchers.IO) { runCatching { DocumentParsers.parseEpubBook(epubFile) } }
    }
    val result = parsed
    if (result == null) {
        ViewerLoadingIndicator("Opening book...", modifier)
        return
    }
    val book = result.getOrNull()
    if (book == null || book.chapters.isEmpty()) {
        UnsupportedFileFallbackCard(
            fileName = epubFile.name,
            mimeType = "application/epub+zip",
            fileSize = epubFile.length(),
            subtitleOverride = "No readable chapters found in this EPUB archive.",
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
        return
    }

    var chapterIdx by remember(epubFile.absolutePath) { mutableIntStateOf(0) }
    val activeChapter = book.chapters[chapterIdx.coerceIn(0, book.chapters.lastIndex)]

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 86.dp, bottom = 96.dp)
            .testTag("epub_book_viewer")
    ) {
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuIconWell(size = 40.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                    Icon(Icons.Default.MenuBook, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!book.author.isNullOrBlank()) {
                        Text(
                            text = book.author,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = "${chapterIdx + 1}/${book.chapters.size}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.accent
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(book.chapters) { idx, ch ->
                val selected = idx == chapterIdx
                NeuChip(
                    label = ch.title,
                    selected = selected,
                    onClick = { chapterIdx = idx }
                )
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            item {
                Text(
                    text = activeChapter.title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = palette.text
                )
            }
            items(activeChapter.paragraphs) { para ->
                Text(
                    text = para,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    lineHeight = 23.sp,
                    color = palette.text
                )
            }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    NeuPillButton(
                        onClick = { if (chapterIdx > 0) chapterIdx-- },
                        enabled = chapterIdx > 0,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Previous",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = if (chapterIdx > 0) palette.text else palette.mutedText
                        )
                    }
                    NeuPillButton(
                        onClick = { if (chapterIdx < book.chapters.lastIndex) chapterIdx++ },
                        enabled = chapterIdx < book.chapters.lastIndex,
                        isAccent = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Next Chapter",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.onAccent
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TextAndCsvViewer(
    file: File,
    isCsv: Boolean,
    isRtf: Boolean,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    var showRawCsvText by remember(file.absolutePath) { mutableStateOf(false) }

    if (isCsv && !showRawCsvText) {
        val parsed by produceState<Result<ParsedCsvData>?>(initialValue = null, file.absolutePath, file.lastModified()) {
            value = withContext(Dispatchers.IO) { runCatching { DocumentParsers.parseCsvRows(file) } }
        }
        val res = parsed
        if (res == null) {
            ViewerLoadingIndicator("Loading CSV table...", modifier)
            return
        }
        val csv = res.getOrNull()
        if (csv != null && csv.rows.isNotEmpty()) {
            val horizScroll = rememberScrollState()
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = 86.dp, bottom = 96.dp)
                    .testTag("csv_table_viewer")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.TableChart, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${csv.rows.size} row(s)" + if (csv.truncated) " (preview)" else "",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText,
                        modifier = Modifier.weight(1f)
                    )
                    NeuChip(
                        label = "Raw Text",
                        selected = false,
                        onClick = { showRawCsvText = true }
                    )
                }
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(csv.rows) { rIdx, row ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (rIdx == 0) {
                                        Modifier.neuPressed(
                                            shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                                            shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                                            blurRadius = TeleVaultTheme.Shadows.PressedBlur
                                        )
                                    } else {
                                        Modifier.neuRaised(
                                            shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                                            shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                                            blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                                        )
                                    }
                                )
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .horizontalScroll(horizScroll)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                row.forEach { cell ->
                                    Text(
                                        text = cell.ifBlank { "—" },
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = if (rIdx == 0) palette.accent else palette.text,
                                        modifier = Modifier.width(120.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            return
        }
    }

    val textState by produceState<Result<ParsedTextData>?>(initialValue = null, file.absolutePath, file.lastModified(), isRtf) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (isRtf) DocumentParsers.parseRtfPreview(file)
                else DocumentParsers.parsePlainTextPreview(file)
            }
        }
    }
    val textRes = textState
    if (textRes == null) {
        ViewerLoadingIndicator("Loading text...", modifier)
        return
    }
    val parsedText = textRes.getOrNull()
    if (parsedText == null) {
        UnsupportedFileFallbackCard(
            fileName = file.name,
            mimeType = "text/plain",
            fileSize = file.length(),
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 88.dp, bottom = 96.dp)
            .testTag("text_file_viewer")
    ) {
        if (isCsv) {
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                NeuChip(
                    label = "Table View",
                    selected = false,
                    onClick = { showRawCsvText = false }
                )
            }
        }
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                if (parsedText.truncated) {
                    Text(
                        text = "Showing initial text preview for smooth performance.",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.accent,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }
                Text(
                    text = parsedText.text.ifBlank { "(Empty file)" },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = palette.text
                )
            }
        }
    }
}

@Composable
fun ZipArchiveViewer(
    zipFile: File,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val parsed by produceState<Result<List<ZipEntrySummary>>?>(
        initialValue = null,
        zipFile.absolutePath,
        zipFile.lastModified(),
        zipFile.length()
    ) {
        value = withContext(Dispatchers.IO) { runCatching { DocumentParsers.parseZipEntries(zipFile) } }
    }
    var previewEntry by remember(zipFile.absolutePath, zipFile.lastModified()) { mutableStateOf<ZipEntrySummary?>(null) }

    val res = parsed
    if (res == null) {
        ViewerLoadingIndicator("Inspecting archive...", modifier)
        return
    }
    val entries = res.getOrNull()
    if (entries == null || entries.isEmpty()) {
        UnsupportedFileFallbackCard(
            fileName = zipFile.name,
            mimeType = "application/zip",
            fileSize = zipFile.length(),
            subtitleOverride = "Archive is empty or could not be opened.",
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 92.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("zip_archive_viewer")
    ) {
        item {
            NeuCard(cornerRadius = TeleVaultTheme.Radii.Card, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuIconWell(size = 40.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                        Icon(Icons.Default.FolderZip, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "${entries.size} item(s) in archive",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    NeuChip(
                        label = "Open App",
                        selected = false,
                        onClick = onOpenExternal
                    )
                }
            }
        }
        items(entries, key = { it.name }) { entry ->
            val ext = entry.name.substringAfterLast('.', "").lowercase()
            val canPreview = !entry.isDirectory && ext in setOf(
                "txt", "md", "json", "xml", "csv", "log", "png", "jpg", "jpeg", "webp"
            )
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                onClick = if (canPreview) ({ previewEntry = entry }) else null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuIconWell(size = 40.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                        Icon(
                            imageVector = if (entry.isDirectory) Icons.Default.Archive else Icons.Default.InsertDriveFile,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.name,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!entry.isDirectory) {
                            Text(
                                text = HashUtils.formatBytes(entry.sizeBytes) + if (canPreview) " • Tap to preview" else "",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.mutedText
                            )
                        }
                    }
                }
            }
        }
    }

    previewEntry?.let { entry ->
        val entryBytesState by produceState<ByteArray?>(
            initialValue = null,
            zipFile.absolutePath,
            zipFile.lastModified(),
            entry.name
        ) {
            value = withContext(Dispatchers.IO) {
                DocumentParsers.readZipEntryBytes(zipFile, entry.name)
            }
        }
        NeuDialog(
            onDismissRequest = { previewEntry = null },
            title = entry.name.substringAfterLast('/')
        ) {
            val bytes = entryBytesState
            val ext = entry.name.substringAfterLast('.', "").lowercase()
            when {
                bytes == null -> Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                ) {
                    CircularProgressIndicator(color = palette.accent)
                }
                ext in setOf("png", "jpg", "jpeg", "webp") -> {
                    val bmp = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = entry.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(14.dp))
                        )
                    } else {
                        Text(
                            text = "Could not decode image inside archive.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.mutedText
                        )
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .neuPressed(
                                shape = RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail),
                                shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                                blurRadius = TeleVaultTheme.Shadows.PressedBlur
                            )
                            .padding(12.dp)
                    ) {
                        Text(
                            text = bytes.toString(Charsets.UTF_8).take(12_000),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.text,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            NeuPillButton(
                onClick = { previewEntry = null },
                isAccent = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Close",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.onAccent
                )
            }
        }
    }
}

@Composable
fun IntegratedAudioViewerCard(
    cloudFile: CloudFileEntity,
    playbackState: AudioPlaybackState,
    onPlayThisTrack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    isDarkTheme: Boolean = LocalVaultColors.current.isDark,
    onSeekBy: (Long) -> Unit = { delta ->
        val next = (playbackState.positionMs + delta).coerceAtLeast(0L)
        onSeek(next)
    },
    onToggleShuffle: () -> Unit = {},
    onCycleRepeat: () -> Unit = {},
    onSelectSpeed: (Float) -> Unit = {},
    onSelectSleepTimer: (SleepTimerOption) -> Unit = {},
    onOpenMusicPlayer: (() -> Unit)? = null,
    extractGlowColors: suspend (String?) -> Pair<Color, Color>? = { null }
) {
    val playerPalette = if (isDarkTheme) MusicNightPalette else MusicDayPalette
    val activeTrack = playbackState.activeTrack
    val isThisActive = activeTrack != null &&
        activeTrack.internalId == cloudFile.internalId &&
        activeTrack.telegramChannelId == cloudFile.telegramChannelId &&
        activeTrack.telegramMessageId == cloudFile.telegramMessageId
    val trackMeta = playbackState.trackMetadataMap[cloudFile.internalId]
        ?: if (isThisActive) playbackState.activeMeta else null
    val artPath = trackMeta?.artworkPath ?: cloudFile.thumbnailLocalPath

    LaunchedEffect(
        cloudFile.internalId,
        cloudFile.telegramChannelId,
        cloudFile.telegramMessageId,
        cloudFile.versionNumber
    ) {
        if (!isThisActive) {
            onPlayThisTrack()
        }
    }

    val totalMs = if (isThisActive && playbackState.durationMs > 0L) {
        playbackState.durationMs
    } else {
        (trackMeta?.durationMs ?: (cloudFile.durationSeconds * 1000L)).coerceAtLeast(0L)
    }
    var scrubbingFraction by remember(cloudFile.internalId) { mutableStateOf<Float?>(null) }
    val liveProgress = if (isThisActive && totalMs > 0L) {
        (playbackState.positionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val displayProgress = scrubbingFraction ?: liveProgress
    val displayPosMs = if (scrubbingFraction != null && totalMs > 0L) {
        ((scrubbingFraction ?: 0f) * totalMs).toLong()
    } else if (isThisActive) {
        playbackState.positionMs.coerceIn(0L, totalMs.coerceAtLeast(1L))
    } else {
        0L
    }

    val defaultGlowA = playerPalette.accent
    val defaultGlowB = playerPalette.videosColor
    var targetGlowPair by remember { mutableStateOf(defaultGlowA to defaultGlowB) }
    LaunchedEffect(cloudFile.internalId, artPath, isDarkTheme) {
        val extracted = extractGlowColors(artPath)
        targetGlowPair = extracted ?: (playerPalette.accent to defaultGlowB)
    }
    val animatedGlowA by animateColorAsState(targetValue = targetGlowPair.first, animationSpec = tween(520), label = "viewer_glow_a")
    val animatedGlowB by animateColorAsState(targetValue = targetGlowPair.second, animationSpec = tween(520), label = "viewer_glow_b")

    CompositionLocalProvider(
        LocalVaultColors provides playerPalette
    ) {
        MaterialTheme(
            colorScheme = musicMaterialColorScheme(isDarkTheme),
            typography = VaultTypography,
            shapes = VaultShapes
        ) {
            val palette = LocalVaultColors.current
            val isSpinning = isThisActive &&
                playbackState.isPlaying &&
                !playbackState.isLoadingFile &&
                !playbackState.isBuffering

            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(palette.background)
                    .testTag("integrated_audio_viewer_card")
            ) {
                MusicCoverGlowBackdrop(
                    backgroundColor = palette.background,
                    primaryGlow = animatedGlowA,
                    secondaryGlow = animatedGlowB,
                    isDark = palette.isDark
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 74.dp, bottom = 92.dp)
                ) {
                    VinylCircularSeekDisc(
                        trackId = cloudFile.internalId,
                        artworkPath = artPath,
                        progress = displayProgress,
                        isSpinning = isSpinning,
                        canSeek = isThisActive && totalMs > 0L,
                        onScrubFraction = { frac -> scrubbingFraction = frac },
                        onSeekCommitFraction = { frac ->
                            scrubbingFraction = null
                            if (totalMs > 0L) onSeek((frac * totalMs).toLong())
                        },
                        ringSize = 236.dp,
                        discSize = 174.dp,
                        modifier = Modifier.testTag("viewer_audio_seek_slider")
                    )

                    Spacer(Modifier.height(14.dp))

                    val viewerTitle = com.example.audio.AudioMetadataNormalizer.cleanDisplayTitle(
                        trackMeta?.title,
                        cloudFile.originalFilename
                    )
                    val viewerArtist = com.example.audio.AudioMetadataNormalizer.displayArtistOrDefault(
                        com.example.audio.AudioMetadataNormalizer.cleanDisplayArtist(
                            trackMeta?.artist,
                            cloudFile.originalFilename
                        )
                    )
                    val viewerFormat = com.example.audio.MusicQueueEngine.inferAudioFormatLabel(
                        cloudFile.originalFilename,
                        cloudFile.mimeType
                    )
                    Text(
                        text = viewerTitle,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = palette.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = viewerArtist,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(6.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (viewerFormat.isNotBlank()) {
                            Text(
                                text = viewerFormat,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.accent
                            )
                            Box(
                                modifier = Modifier
                                    .size(4.dp)
                                    .clip(CircleShape)
                                    .background(palette.textTertiary)
                            )
                        }
                        Text(
                            text = HashUtils.formatBytes(cloudFile.fileSize),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(palette.textTertiary)
                        )
                        Text(
                            text = "${HashUtils.formatDuration((displayPosMs / 1000L).toInt())} / ${HashUtils.formatDuration((totalMs / 1000L).toInt())}",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.accent
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MusicControlIconButton(
                            icon = Icons.Rounded.Shuffle,
                            contentDescription = if (playbackState.shuffleEnabled) "Shuffle on" else "Shuffle off",
                            active = playbackState.shuffleEnabled,
                            enabled = isThisActive,
                            onClick = onToggleShuffle,
                            testTag = "viewer_audio_shuffle"
                        )
                        MusicControlIconButton(
                            icon = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous track",
                            active = false,
                            enabled = playbackState.canSkipPrevious,
                            iconSize = 28.dp,
                            onClick = onPrev,
                            testTag = "viewer_audio_prev"
                        )
                        Box(modifier = Modifier.testTag("viewer_audio_play_pause")) {
                            GlossyPlayPauseButton(
                                isPlaying = isThisActive && playbackState.isPlaying,
                                isLoading = isThisActive && (playbackState.isLoadingFile || playbackState.isBuffering),
                                enabled = true,
                                onClick = {
                                    if (isThisActive) onTogglePlayPause() else onPlayThisTrack()
                                }
                            )
                        }
                        MusicControlIconButton(
                            icon = Icons.Rounded.SkipNext,
                            contentDescription = "Next track",
                            active = false,
                            enabled = playbackState.canSkipNext,
                            iconSize = 28.dp,
                            onClick = onNext,
                            testTag = "viewer_audio_next"
                        )
                        MusicControlIconButton(
                            icon = if (playbackState.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            contentDescription = "Repeat mode",
                            active = playbackState.repeatMode != RepeatMode.OFF,
                            enabled = isThisActive,
                            onClick = onCycleRepeat,
                            testTag = "viewer_audio_repeat"
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    MusicPlaybackChipsRow(
                        enabled = isThisActive,
                        playbackSpeed = playbackState.playbackSpeed,
                        sleepTimerOption = playbackState.sleepTimerOption,
                        sleepTimerRemainingMs = playbackState.sleepTimerRemainingMs,
                        onSeekBackward = { onSeekBy(-10_000L) },
                        onSeekForward = { onSeekBy(10_000L) },
                        onSelectSpeed = onSelectSpeed,
                        onSelectSleepTimer = onSelectSleepTimer
                    )

                    if (isThisActive && !playbackState.errorMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = playbackState.errorMessage,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.errorTint,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(Modifier.height(14.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuRaised(
                                shape = CircleShape,
                                shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                                blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            if (onOpenMusicPlayer != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = onOpenMusicPlayer)
                                        .padding(horizontal = 8.dp)
                                ) {
                                    Icon(Icons.Outlined.LibraryMusic, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Full Player", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onOpenExternal)
                                    .padding(horizontal = 8.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Open App", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onShare)
                                    .padding(horizontal = 8.dp)
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Share", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun UnsupportedFileFallbackCard(
    fileName: String,
    mimeType: String,
    fileSize: Long,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleOverride: String? = null,
    onRetry: (() -> Unit)? = null
) {
    val palette = LocalVaultColors.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp)
    ) {
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("unsupported_file_fallback_card")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuIconWell(size = 64.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Text(
                    text = fileName,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = palette.text,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleOverride ?: "${HashUtils.formatBytes(fileSize)} • $mimeType",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.mutedText,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                if (onRetry != null) {
                    NeuPillButton(
                        onClick = onRetry,
                        isAccent = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .sizeIn(minHeight = 48.dp)
                            .testTag("viewer_retry_stream_button")
                    ) {
                        Icon(Icons.Default.Refresh, null, tint = palette.onAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Retry Loading",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.onAccent
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuPillButton(
                        onClick = onOpenExternal,
                        isAccent = true,
                        modifier = Modifier
                            .weight(1f)
                            .sizeIn(minHeight = 48.dp)
                            .testTag("fallback_open_external_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = palette.onAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Open With",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.onAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    NeuPillButton(
                        onClick = onShare,
                        modifier = Modifier
                            .weight(1f)
                            .sizeIn(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Default.Share, null, tint = palette.text, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Share",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerLoadingIndicator(
    label: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    Box(contentAlignment = Alignment.Center, modifier = modifier.fillMaxSize()) {
        NeuCard(cornerRadius = TeleVaultTheme.Radii.Card) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                CircularProgressIndicator(color = palette.accent, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(
                    text = label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.text
                )
            }
        }
    }
}

@Composable
private fun ViewerLoadingOrErrorBox(
    label: String,
    isLoading: Boolean,
    fileName: String,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (isLoading) {
        ViewerLoadingIndicator(label, modifier)
    } else {
        UnsupportedFileFallbackCard(
            fileName = fileName,
            mimeType = "application/pdf",
            fileSize = 0L,
            onOpenExternal = onOpenExternal,
            onShare = onOpenExternal,
            modifier = modifier
        )
    }
}

@Composable
private fun ViewerNoticeBanner(
    text: String,
    onOpenExternal: () -> Unit
) {
    val palette = LocalVaultColors.current
    NeuCard(cornerRadius = TeleVaultTheme.Radii.Card, modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = text,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            NeuChip(
                label = "Open App",
                selected = false,
                onClick = onOpenExternal
            )
        }
    }
}
