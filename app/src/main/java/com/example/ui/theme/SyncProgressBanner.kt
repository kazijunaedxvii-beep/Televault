package com.example.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.sync.GallerySyncPhase
import com.example.sync.SyncProgressHelper
import com.example.sync.SyncProgressState
import kotlinx.coroutines.delay

/**
 * Slim, non-blocking sync indicator banner shared across the gallery and file lists.
 * - Uses an indeterminate bar while total item count is unknown ("Checking for new files").
 * - Smoothly animates to a determinate progress bar ("Syncing X / Y...") once total is known.
 * - Automatically collapses once sync completes.
 */
@Composable
fun SyncProgressBanner(
    syncState: SyncProgressState,
    onRetrySync: () -> Unit,
    modifier: Modifier = Modifier,
    tagPrefix: String = "gallery_sync",
    showUpToDateConfirmation: Boolean = true
) {
    val colors = TeleVaultTheme.colors
    var showUpToDateBanner by remember { mutableStateOf(false) }

    LaunchedEffect(syncState.phase, syncState.lastUpdatedMs, showUpToDateConfirmation) {
        if (showUpToDateConfirmation &&
            syncState.phase == GallerySyncPhase.UP_TO_DATE &&
            syncState.lastUpdatedMs > 0L
        ) {
            showUpToDateBanner = true
            delay(3200L)
            showUpToDateBanner = false
        } else {
            showUpToDateBanner = false
        }
    }

    val isCheckingOrSyncing = syncState.isSyncing || syncState.phase == GallerySyncPhase.CHECKING
    val isVisible = isCheckingOrSyncing ||
        syncState.phase == GallerySyncPhase.ERROR ||
        (showUpToDateConfirmation && syncState.phase == GallerySyncPhase.UP_TO_DATE && showUpToDateBanner)

    val targetFraction = syncState.progressFraction
    val animatedProgress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "${tagPrefix}_progress"
    )

    AnimatedVisibility(
        visible = isVisible,
        enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
        exit = shrinkVertically(animationSpec = tween(220)) + fadeOut(animationSpec = tween(180)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${tagPrefix}_status_strip")
        ) {
            if (isCheckingOrSyncing) {
                if (syncState.totalCount > 0) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        color = colors.accent,
                        trackColor = colors.shadowDark.copy(alpha = 0.22f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .testTag("${tagPrefix}_progress_bar")
                    )
                } else {
                    LinearProgressIndicator(
                        color = colors.accent,
                        trackColor = colors.shadowDark.copy(alpha = 0.22f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .testTag("${tagPrefix}_progress_bar")
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                when {
                    isCheckingOrSyncing -> {
                        Text(
                            text = SyncProgressHelper.formatSyncLabel(syncState),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("${tagPrefix}_status_checking")
                        )
                    }
                    syncState.phase == GallerySyncPhase.UP_TO_DATE -> {
                        Icon(
                            imageVector = Icons.Outlined.CloudDone,
                            contentDescription = "Up to date",
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        val label = if (syncState.newItemsCount > 0) {
                            "Up to date \u2022 ${syncState.newItemsCount} new"
                        } else {
                            "Up to date"
                        }
                        Text(
                            text = label,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("${tagPrefix}_status_up_to_date")
                        )
                    }
                    syncState.phase == GallerySyncPhase.ERROR -> {
                        Icon(
                            imageVector = Icons.Outlined.CloudOff,
                            contentDescription = "Offline or sync failed",
                            tint = colors.errorTint,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (syncState.isOffline) {
                                "Offline \u2022 Showing saved gallery"
                            } else {
                                syncState.errorMessage?.takeIf { it.isNotBlank() }
                                    ?.let { "Sync paused \u2022 Showing saved gallery" }
                                    ?: "Sync failed \u2022 Showing saved gallery"
                            },
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${tagPrefix}_status_error")
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onRetrySync)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("${tagPrefix}_retry_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Retry sync",
                                tint = colors.accent,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Retry",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = colors.accent
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
}
