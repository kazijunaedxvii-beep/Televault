package com.example.search.index

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme

/**
 * Flat, theme-token-only status & action strip for on-device content search indexing.
 * Uses zero neumorphic shadows and adapts across Pure Black, Midnight Dim, and Soft Light.
 */
@Composable
fun ContentIndexStatusStrip(
    meta: SearchIndexMetaEntity?,
    tessStatus: TessDataStatus,
    isWorkActive: Boolean,
    onStartIndex: () -> Unit,
    onStopIndex: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val shape = RoundedCornerShape(TeleVaultTheme.Radii.Card)
    val running = isWorkActive || meta?.isIndexing == true
    val indexedCount = meta?.indexedCount ?: 0
    val totalCandidates = meta?.totalCandidates ?: 0
    val skippedCloud = meta?.skippedCloudOnly ?: 0
    val banglaReady = tessStatus is TessDataStatus.Installed

    val borderStroke = if (palette.borderSubtle.alpha > 0.05f) {
        BorderStroke(1.dp, palette.borderSubtle)
    } else {
        BorderStroke(1.dp, palette.mutedText.copy(alpha = 0.22f))
    }

    Surface(
        shape = shape,
        color = palette.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = borderStroke,
        modifier = modifier
            .fillMaxWidth()
            .testTag("content_index_strip")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Outlined.ImageSearch,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    val progressFraction = if (totalCandidates > 0) {
                        (indexedCount.toFloat() / totalCandidates.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val progressPercent = (progressFraction * 100f).toInt().coerceIn(0, 100)
                    Text(
                        text = when {
                            running && totalCandidates > 0 ->
                                "Indexing on device… $indexedCount/$totalCandidates ($progressPercent%)"
                            running ->
                                "Preparing on-device index…"
                            totalCandidates > 0 ->
                                "$indexedCount of $totalCandidates local files indexed ($progressPercent%)"
                            else ->
                                "Search text & objects inside files"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when {
                        running && !meta?.currentFileName.isNullOrBlank() ->
                            meta?.currentFileName.orEmpty()
                        running && totalCandidates == 0 ->
                            "Scanning local & cached files…"
                        !meta?.lastError.isNullOrBlank() ->
                            meta?.lastError.orEmpty()
                        skippedCloud > 0 ->
                            "$skippedCloud cloud-only skipped • OCR & Objects • BN ${if (banglaReady) "ready" else "off"}"
                        else ->
                            "On-device OCR (Latin${if (banglaReady) " + Bangla" else ""}) & Objects (≥ 0.70)"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!meta?.lastError.isNullOrBlank() && !running) palette.errorTint else palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("content_index_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Indexing and Bangla OCR settings",
                        tint = palette.text
                    )
                }
                if (running) {
                    IconButton(
                        onClick = onStopIndex,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("content_index_stop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.StopCircle,
                            contentDescription = "Stop indexing",
                            tint = palette.errorTint
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                        color = palette.accent,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp, minWidth = 48.dp)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                            .clickable(onClick = onStartIndex)
                            .testTag("content_index_start_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "Index",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.onAccent,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            if (running && totalCandidates > 0) {
                LinearProgressIndicator(
                    progress = { (indexedCount.toFloat() / totalCandidates.toFloat()).coerceIn(0f, 1f) },
                    color = palette.accent,
                    trackColor = palette.surfaceMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            } else if (running) {
                LinearProgressIndicator(
                    color = palette.accent,
                    trackColor = palette.surfaceMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            } else if (totalCandidates > 0) {
                LinearProgressIndicator(
                    progress = { (indexedCount.toFloat() / totalCandidates.toFloat()).coerceIn(0f, 1f) },
                    color = palette.accent,
                    trackColor = palette.surfaceMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

/**
 * Flat, zero-neumorphic filter strip for switching between All / Text / Objects inside the
 * Smart Search bar. Minimum 48.dp touch targets, theme tokens only.
 */
@Composable
fun ContentSearchScopeFilterRow(
    selectedScope: ContentSearchScope,
    onSelectScope: (ContentSearchScope) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val borderColor = if (palette.borderSubtle.alpha > 0.05f) {
        palette.borderSubtle
    } else {
        palette.mutedText.copy(alpha = 0.24f)
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("content_search_scope_row")
    ) {
        ContentSearchScope.entries.forEach { scope ->
            val selected = scope == selectedScope
            Surface(
                shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                color = if (selected) palette.accent else palette.cardColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) palette.accent else borderColor
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp, minWidth = 64.dp)
                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                    .clickable { onSelectScope(scope) }
                    .testTag("content_scope_${scope.name.lowercase(java.util.Locale.ROOT)}")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = scope.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) palette.onAccent else palette.text,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Flat, zero-neumorphic result card displaying a full-text FTS4 hit with highlighted snippet,
 * matching PDF page badge, and script/source pill.
 */
@Composable
fun ContentSearchHitCard(
    hit: ContentSearchHit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val highlightBg = palette.accent.copy(alpha = 0.28f)
    val highlightedSnippet: AnnotatedString = remember(hit.snippet.text, hit.snippet.highlightRanges, highlightBg, palette.text) {
        buildAnnotatedString {
            append(hit.snippet.text)
            for (range in hit.snippet.highlightRanges) {
                val safeStart = range.first.coerceIn(0, hit.snippet.text.length)
                val safeEnd = (range.last + 1).coerceIn(safeStart, hit.snippet.text.length)
                if (safeEnd > safeStart) {
                    addStyle(
                        SpanStyle(
                            background = highlightBg,
                            color = palette.text,
                            fontWeight = FontWeight.Bold
                        ),
                        start = safeStart,
                        end = safeEnd
                    )
                }
            }
        }
    }
    val borderStroke = if (palette.borderSubtle.alpha > 0.05f) {
        BorderStroke(1.dp, palette.borderSubtle)
    } else {
        BorderStroke(1.dp, palette.mutedText.copy(alpha = 0.20f))
    }
    val sourceIcon = when (hit.sourceKind) {
        SearchIndexSourceKind.PDF_TEXT -> Icons.Outlined.PictureAsPdf
        SearchIndexSourceKind.TEXT_FILE -> Icons.Outlined.TextSnippet
        SearchIndexSourceKind.OBJECT_LABEL -> Icons.Outlined.Label
        else -> Icons.Outlined.Description
    }
    val sourceLabel = when (hit.sourceKind) {
        SearchIndexSourceKind.PDF_TEXT -> "PDF"
        SearchIndexSourceKind.TEXT_FILE -> "Text"
        SearchIndexSourceKind.OBJECT_LABEL -> "Object"
        else -> "OCR"
    }

    Surface(
        shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
        color = palette.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = borderStroke,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
            .clickable(onClick = onClick)
            .testTag("content_search_hit_${hit.sourceKey}_${hit.sourceKind}_p${hit.pageNumber}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = sourceIcon,
                    contentDescription = sourceLabel,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = hit.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (hit.pageNumber > 0) {
                    FlatTagPill(
                        label = "Page ${hit.pageNumber}",
                        containerColor = palette.accent.copy(alpha = 0.16f),
                        contentColor = palette.accent
                    )
                } else {
                    FlatTagPill(
                        label = sourceLabel,
                        containerColor = palette.surfaceMuted,
                        contentColor = palette.mutedText
                    )
                }
                if (hit.languageTags.contains("ben")) {
                    FlatTagPill(
                        label = "BN",
                        containerColor = palette.surfaceMuted,
                        contentColor = palette.accent
                    )
                }
            }
            Text(
                text = highlightedSnippet,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                color = palette.mutedText,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FlatTagPill(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = contentColor,
            maxLines = 1
        )
    }
}

/**
 * Flat themed dialog for managing on-device OCR indexing and the Bangla (`ben.traineddata`) pack.
 * Strictly zero neumorphic shadows; uses active theme tokens only.
 */
@Composable
fun ContentIndexSettingsDialog(
    meta: SearchIndexMetaEntity?,
    tessStatus: TessDataStatus,
    isWorkActive: Boolean,
    onDismiss: () -> Unit,
    onStartIndex: () -> Unit,
    onStopIndex: () -> Unit,
    onImportBanglaFile: () -> Unit,
    onDownloadBanglaWifi: () -> Unit,
    onRemoveBangla: () -> Unit,
    onClearIndex: () -> Unit
) {
    val palette = LocalVaultColors.current
    val running = isWorkActive || meta?.isIndexing == true
    val borderColor = if (palette.borderSubtle.alpha > 0.05f) {
        palette.borderSubtle
    } else {
        palette.mutedText.copy(alpha = 0.25f)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
            color = palette.surface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("content_index_settings_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Search Inside Files",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.text
                )
                Text(
                    text = "Runs strictly offline on this device using ML Kit (Latin OCR & Object Labeling at ≥ 0.70 confidence with synonyms) and Tesseract (Bangla). Cloud-only files are never auto-downloaded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )

                // Stats box (flat)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.cardColor)
                        .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Indexed: ${meta?.indexedCount ?: 0} / ${meta?.totalCandidates ?: 0}",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.text
                    )
                    Text(
                        text = "Skipped (cloud-only): ${meta?.skippedCloudOnly ?: 0}   •   Failed: ${meta?.failedCount ?: 0}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }

                // Bangla OCR Pack section
                Text(
                    text = "Bangla OCR Pack (ben.traineddata)",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.text
                )
                when (tessStatus) {
                    is TessDataStatus.Installed -> {
                        val sizeMb = String.format(java.util.Locale.US, "%.1f MB", tessStatus.sizeBytes / (1024f * 1024f))
                        Text(
                            text = "Installed ($sizeMb • ${tessStatus.sourceLabel})",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent
                        )
                        TextButton(
                            onClick = onRemoveBangla,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Remove Bangla pack", color = palette.errorTint)
                        }
                    }
                    is TessDataStatus.Downloading -> {
                        Text(
                            text = "Downloading… ${tessStatus.progressPercent}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.accent
                        )
                        LinearProgressIndicator(
                            progress = { (tessStatus.progressPercent / 100f).coerceIn(0f, 1f) },
                            color = palette.accent,
                            trackColor = palette.surfaceMuted,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TessDataStatus.Error -> {
                        Text(
                            text = tessStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.errorTint
                        )
                    }
                    TessDataStatus.Missing -> {
                        Text(
                            text = "Not installed. Latin OCR works without it; add ben.traineddata to index Bangla text offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText
                        )
                    }
                }

                if (tessStatus !is TessDataStatus.Installed && tessStatus !is TessDataStatus.Downloading) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onImportBanglaFile,
                            border = BorderStroke(1.dp, borderColor),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bangla_import_button")
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onDownloadBanglaWifi,
                            border = BorderStroke(1.dp, palette.accent),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.accent),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bangla_download_button")
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Wi-Fi", maxLines = 1)
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = onClearIndex,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("content_index_clear_button")
                    ) {
                        Text("Clear index", color = palette.errorTint)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text("Close", color = palette.mutedText)
                    }
                    Surface(
                        shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                        color = if (running) palette.errorTint else palette.accent,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp, minWidth = 72.dp)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                            .clickable(onClick = if (running) onStopIndex else onStartIndex)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = if (running) "Stop" else "Index now",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (running) MaterialTheme.colorScheme.onError else palette.onAccent,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
