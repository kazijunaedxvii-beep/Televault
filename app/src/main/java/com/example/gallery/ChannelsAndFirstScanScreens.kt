package com.example.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.sync.FirstScanUiState
import com.example.telegram.TelegramChannelInfo
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.RobotoFontFamily
import com.example.ui.theme.TeleVaultTheme
import java.text.NumberFormat

@Immutable
data class ChannelsUiState(
    val channels: List<TelegramChannelInfo> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val isOffline: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Clean creator-only channels list shown after login (or when switching channels).
 * Displays only the title, a circular numbered badge, and the channel name per row.
 */
@Composable
fun ChannelsScreen(
    state: ChannelsUiState,
    canCancel: Boolean,
    onRetry: () -> Unit,
    onSelectChannel: (Long) -> Unit,
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val hairlineColor = if (colors.isDark) {
        colors.mutedText.copy(alpha = 0.22f)
    } else {
        colors.mutedText.copy(alpha = 0.18f)
    }

    if (canCancel) {
        BackHandler(onBack = onCancel)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("channels_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 24.dp)
        ) {
            Spacer(modifier = Modifier.height(28.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (canCancel) {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .testTag("channels_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.text
                        )
                    }
                }
                Text(
                    text = "Channels",
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("channels_title")
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            when {
                state.isLoading && state.channels.isEmpty() -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            trackColor = colors.surfaceMuted,
                            strokeWidth = 3.5.dp,
                            modifier = Modifier
                                .size(44.dp)
                                .testTag("channels_loading_indicator")
                        )
                    }
                }

                state.hasLoaded && state.channels.isEmpty() && state.isOffline -> {
                    ChannelsStatusMessage(
                        icon = Icons.Rounded.CloudOff,
                        title = "You're offline",
                        subtitle = "Check your connection and try again.",
                        onRetry = onRetry,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }

                state.hasLoaded && state.channels.isEmpty() && state.errorMessage != null -> {
                    ChannelsStatusMessage(
                        icon = Icons.Rounded.ErrorOutline,
                        title = "Couldn't load channels",
                        subtitle = state.errorMessage,
                        onRetry = onRetry,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }

                state.hasLoaded && state.channels.isEmpty() -> {
                    ChannelsStatusMessage(
                        icon = Icons.Rounded.FolderOff,
                        title = "No channels found",
                        subtitle = "Create a channel in Telegram to see it here.",
                        onRetry = onRetry,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }

                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("channels_list")
                    ) {
                        itemsIndexed(
                            items = state.channels,
                            key = { _, ch -> ch.chatId }
                        ) { index, channel ->
                            ChannelListRow(
                                index = index + 1,
                                title = channel.title,
                                onClick = { onSelectChannel(channel.chatId) },
                                testTag = "channel_row_${channel.chatId}"
                            )
                            HorizontalDivider(
                                thickness = 0.75.dp,
                                color = hairlineColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelListRow(
    index: Int,
    title: String,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(
                role = Role.Button,
                onClick = onClick
            )
            .padding(vertical = 12.dp)
            .semantics {
                contentDescription = title
            }
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(colors.accent)
        ) {
            Text(
                text = index.toString(),
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = colors.onAccent,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = title,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ChannelsStatusMessage(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.padding(horizontal = 16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = colors.mutedText,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = title,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 19.sp,
            color = colors.text,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            fontFamily = RobotoFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            color = colors.mutedText,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("channels_retry_button")
        ) {
            Text(
                text = "Retry",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }
    }
}

/**
 * First-time channel indexing screen shown only before a channel's initial scan completes.
 * Displays live, deduplicated counts strictly sourced from Telegram history pages.
 */
@Composable
fun FirstScanScreen(
    state: FirstScanUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val numberFormat = remember { NumberFormat.getIntegerInstance() }
    val hairlineColor = if (colors.isDark) {
        colors.mutedText.copy(alpha = 0.22f)
    } else {
        colors.mutedText.copy(alpha = 0.18f)
    }
    val hasStoppedWithError = !state.isScanning && (state.isOffline || state.errorMessage != null)
    val sumTotal = state.photosCount + state.videosCount +
        state.musicCount + state.documentsCount + state.otherCount

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("first_scan_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .align(Alignment.Center)
                .padding(horizontal = 24.dp, vertical = 32.dp)
        ) {
            Spacer(modifier = Modifier.weight(1f))

            if (hasStoppedWithError) {
                Icon(
                    imageVector = if (state.isOffline) Icons.Rounded.CloudOff else Icons.Rounded.ErrorOutline,
                    contentDescription = if (state.isOffline) "Offline" else "Scan paused",
                    tint = colors.mutedText,
                    modifier = Modifier.size(48.dp)
                )
            } else {
                CircularProgressIndicator(
                    color = colors.accent,
                    trackColor = colors.surfaceMuted,
                    strokeWidth = 4.dp,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("first_scan_spinner")
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Scanning your files",
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 23.sp,
                color = colors.text,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "${numberFormat.format(sumTotal)} files found",
                fontFamily = RobotoFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 15.sp,
                color = colors.mutedText,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("first_scan_total_count")
            )

            Spacer(modifier = Modifier.height(32.dp))

            Column(modifier = Modifier.fillMaxWidth()) {
                ScanCountRow(
                    label = "Photos",
                    count = numberFormat.format(state.photosCount),
                    testTag = "first_scan_count_photos"
                )
                HorizontalDivider(thickness = 0.75.dp, color = hairlineColor)
                ScanCountRow(
                    label = "Videos",
                    count = numberFormat.format(state.videosCount),
                    testTag = "first_scan_count_videos"
                )
                HorizontalDivider(thickness = 0.75.dp, color = hairlineColor)
                ScanCountRow(
                    label = "Music",
                    count = numberFormat.format(state.musicCount),
                    testTag = "first_scan_count_music"
                )
                HorizontalDivider(thickness = 0.75.dp, color = hairlineColor)
                ScanCountRow(
                    label = "Documents",
                    count = numberFormat.format(state.documentsCount),
                    testTag = "first_scan_count_documents"
                )
                HorizontalDivider(thickness = 0.75.dp, color = hairlineColor)
                ScanCountRow(
                    label = "Other",
                    count = numberFormat.format(state.otherCount),
                    testTag = "first_scan_count_other"
                )
                HorizontalDivider(thickness = 0.75.dp, color = hairlineColor)
            }

            if (state.rateLimitWaitSeconds != null) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Waiting ${state.rateLimitWaitSeconds}s for Telegram rate limit…",
                    fontFamily = RobotoFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.sp,
                    color = colors.mutedText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("first_scan_rate_limit_text")
                )
            }

            if (hasStoppedWithError) {
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = if (state.isOffline) {
                        "You're offline. Progress is saved and will resume."
                    } else {
                        state.errorMessage ?: "Scan paused. Progress is saved."
                    },
                    fontFamily = RobotoFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 13.5.sp,
                    color = colors.mutedText,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onRetry,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("first_scan_retry_button")
                ) {
                    Text(
                        text = "Retry",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = "This happens only on first setup.",
                fontFamily = RobotoFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                color = colors.mutedText,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(bottom = 16.dp)
                    .testTag("first_scan_footer")
            )
        }
    }
}

@Composable
private fun ScanCountRow(
    label: String,
    count: String,
    testTag: String
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(vertical = 12.dp)
    ) {
        Text(
            text = label,
            fontFamily = RobotoFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            color = colors.text
        )
        Text(
            text = count,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            color = colors.text,
            modifier = Modifier.testTag(testTag)
        )
    }
}
