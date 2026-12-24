package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.example.audio.AudioPlaybackState
import com.example.audio.MusicDayPalette
import com.example.audio.MusicNightPalette
import com.example.audio.MusicPlayerScreen
import com.example.core.prefs.AppSettings
import com.example.database.CloudFileEntity
import com.example.gallery.HomeScreen
import com.example.gallery.SettingsScreen
import com.example.telegram.ConnectionStatus
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.DarkNeumorphColors
import com.example.ui.theme.DayVaultPalette
import com.example.ui.theme.LightNeumorphColors
import com.example.ui.theme.MusicNeumorphicTokens
import com.example.ui.theme.NightVaultPalette
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeumorphicThemePolishTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleUser = TelegramUserInfo(
        id = 123L,
        firstName = "Kazi",
        lastName = "Junaed",
        username = "junaed_xvii",
        phoneNumber = "+15551234567"
    )

    private val sampleTrack = CloudFileEntity(
        internalId = "track-1",
        telegramChannelId = -1001L,
        telegramMessageId = 10L,
        telegramFileId = 10,
        thumbnailFileId = null,
        originalFilename = "Wherever You Will Go.mp3",
        mimeType = "audio/mpeg",
        fileSize = 3_500_000L,
        sha256Hash = "hash-1",
        uploadTimestamp = 1_700_000_000_000L
    )

    @Test
    fun lightAndDarkPalettes_matchExactNeumorphicTokens() {
        // Light Theme exact hexes
        assertEquals(Color(0xFFE6EAF2), DayVaultPalette.background)
        assertEquals(Color(0xFFECEFF5), DayVaultPalette.surface)
        assertEquals(Color(0xFFC3CCD9), DayVaultPalette.shadowDark)
        assertEquals(Color(0xFFFFFFFF), DayVaultPalette.shadowLight)
        assertEquals(Color(0xFF14213D), DayVaultPalette.text)
        assertEquals(Color(0xFF475571), DayVaultPalette.mutedText)
        assertEquals(Color(0xFF1D5EAA), DayVaultPalette.accent)

        // Dark Theme exact hexes and zero white/light-grey shadows or borders
        assertEquals(Color(0xFF1B1F26), NightVaultPalette.background)
        assertEquals(Color(0xFF20252D), NightVaultPalette.surface)
        assertEquals(Color(0xFF12151A), NightVaultPalette.shadowDark)
        assertEquals(Color(0xFF272D37), NightVaultPalette.shadowLight)
        assertEquals(Color(0xFF272D37), NightVaultPalette.glassTopHighlight)
        assertEquals(Color(0xFFF1F4F8), NightVaultPalette.text)
        assertEquals(Color(0xFFAEB9CA), NightVaultPalette.mutedText)
        assertEquals(Color(0xFF4C95E6), NightVaultPalette.accent)
        assertEquals(Color.Transparent, NightVaultPalette.glassBorder)
        assertEquals(Color.Transparent, NightVaultPalette.tileBorder)
        assertNotEquals(Color.White, NightVaultPalette.shadowLight)
        assertNotEquals(Color.White, NightVaultPalette.glassTopHighlight)

        // Login & Music palettes stay aligned
        assertEquals(DayVaultPalette.background, LightNeumorphColors.bg)
        assertEquals(DayVaultPalette.surface, LightNeumorphColors.surface)
        assertEquals(NightVaultPalette.background, DarkNeumorphColors.bg)
        assertEquals(NightVaultPalette.surface, DarkNeumorphColors.surface)
        assertEquals(NightVaultPalette.shadowLight, DarkNeumorphColors.shadowLight)
        assertEquals(DayVaultPalette, MusicDayPalette)
        assertEquals(NightVaultPalette, MusicNightPalette)
        assertEquals(NightVaultPalette.shadowLight, MusicNeumorphicTokens.DarkShadowLight)
    }

    @Test
    fun depthRadiiAndSpacingTokens_matchSpec() {
        assertEquals(3.dp, TeleVaultTheme.Shadows.RaisedOffset)
        assertEquals(7.dp, TeleVaultTheme.Shadows.RaisedBlur)
        assertEquals(2.dp, TeleVaultTheme.Shadows.TileOffset)
        assertEquals(4.dp, TeleVaultTheme.Shadows.TileBlur)
        assertEquals(3.dp, TeleVaultTheme.Shadows.PressedOffset)
        assertEquals(7.dp, TeleVaultTheme.Shadows.PressedBlur)
        assertEquals(2.dp, TeleVaultTheme.Shadows.TilePressedOffset)
        assertEquals(4.dp, TeleVaultTheme.Shadows.TilePressedBlur)

        assertEquals(20.dp, TeleVaultTheme.Spacing.ScreenSide)
        assertEquals(14.dp, TeleVaultTheme.Spacing.SectionGap)
        assertEquals(16.dp, TeleVaultTheme.Spacing.CardPadding)

        assertEquals(20.dp, TeleVaultTheme.Radii.Card)
        assertEquals(12.dp, TeleVaultTheme.Radii.IconWell)
        assertEquals(12.dp, TeleVaultTheme.Radii.Thumbnail)
        assertEquals(28.dp, TeleVaultTheme.Radii.NavBar)
        assertEquals(0.dp, TeleVaultTheme.GlassBorderWidth)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun homeAndSettings_renderInDarkThemeWithFullTouchTargets() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.DARK) {
                HomeScreen(
                    allFiles = listOf(sampleTrack),
                    folders = emptyList(),
                    user = sampleUser,
                    selectedChannelTitle = "TeleVault Storage",
                    isDarkTheme = true,
                    onOpenViewer = {}
                )
            }
        }
        composeRule.waitForIdle()

        listOf(
            "header_menu_button",
            "header_avatar_button",
            "bottom_nav_gallery",
            "bottom_nav_files",
            "bottom_nav_upload",
            "bottom_nav_music",
            "bottom_nav_overview"
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp")
    fun compactScreen_rendersMusicAndSettingsCleanlyWithAccessibleTouchTargets() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.LIGHT) {
                MusicPlayerScreen(
                    playbackState = AudioPlaybackState(
                        activeTrack = sampleTrack,
                        queue = listOf(sampleTrack),
                        activeIndex = 0,
                        isPlaying = false,
                        positionMs = 30_000L,
                        durationMs = 180_000L
                    ),
                    isDarkTheme = false,
                    onBack = {},
                    onToggleTheme = {},
                    onPlayTrack = {},
                    onTogglePlayPause = {},
                    onSeekTo = {},
                    onSeekBy = {},
                    onNext = {},
                    onPrevious = {},
                    onToggleShuffle = {},
                    onCycleRepeat = {},
                    onSelectSpeed = {},
                    onSelectSleepTimer = {},
                    onToggleFavorite = {},
                    onAddSongsFromUri = {},
                    onShareTrack = {},
                    onKeepOffline = {},
                    onRemoveFromPlayer = {},
                    onDismissBanner = {},
                    initialShowNowPlaying = true
                )
            }
        }
        composeRule.waitForIdle()

        listOf(
            "music_play_pause_button",
            "music_previous_button",
            "music_next_button",
            "music_repeat_button",
            "music_equalizer_button"
        ).forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun settingsScreen_rendersInDarkTheme() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.DARK) {
                SettingsScreen(
                    user = sampleUser,
                    connectionStatus = ConnectionStatus.READY,
                    settings = AppSettings(themePreference = ThemePreference.DARK),
                    cacheSizeBytes = 1024L * 1024L,
                    onBack = {},
                    onSetMaxCacheMb = {},
                    onClearCache = {},
                    onDisconnectTelegram = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_local_cache_card").assertIsDisplayed()
    }
}
