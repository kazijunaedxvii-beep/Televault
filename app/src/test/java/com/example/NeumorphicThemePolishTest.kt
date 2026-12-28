package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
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
import com.example.ui.theme.MidnightDimNeumorphColors
import com.example.ui.theme.MidnightDimVaultPalette
import com.example.ui.theme.MusicNeumorphicTokens
import com.example.ui.theme.PureBlackNeumorphColors
import com.example.ui.theme.PureBlackVaultPalette
import com.example.ui.theme.SoftLightNeumorphColors
import com.example.ui.theme.SoftLightVaultPalette
import com.example.ui.theme.SurfaceShadowStyle
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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
        // Strictly 3 themes remain: Black (default), Midnight Dim, Soft Light
        assertEquals(
            listOf(ThemePreference.PURE_BLACK, ThemePreference.MIDNIGHT_DIM, ThemePreference.SOFT_LIGHT),
            ThemePreference.entries
        )
        assertEquals(ThemePreference.PURE_BLACK, AppSettings().themePreference)

        // Midnight Dim exact hexes (replaces removed Dark Neumorphic)
        assertEquals(Color(0xFF1C1F26), MidnightDimVaultPalette.background)
        assertEquals(Color(0xFF21252E), MidnightDimVaultPalette.cardColor)
        assertEquals(Color(0xFF252934), MidnightDimVaultPalette.bottomNavColor)
        assertEquals(Color(0xFFF2F3F7), MidnightDimVaultPalette.text)
        assertEquals(Color(0xFFC9CCD4), MidnightDimVaultPalette.mutedText)
        assertEquals(Color(0xFF6AA9F0), MidnightDimVaultPalette.activeNavColor)
        assertEquals(Color(0xFF2C4765), MidnightDimVaultPalette.toggleTrackColor)
        assertEquals(Color(0xFF4E95E7), MidnightDimVaultPalette.accent)
        assertEquals(Color(0xFFBE3C5E), MidnightDimVaultPalette.photosColor)
        assertEquals(Color(0xFF498CF5), MidnightDimVaultPalette.videosColor)
        assertEquals(Color(0xFFF4D031), MidnightDimVaultPalette.docsColor)
        assertEquals(Color(0xFFF59638), MidnightDimVaultPalette.othersColor)
        assertEquals(SurfaceShadowStyle.SUBTLE, MidnightDimVaultPalette.shadowStyle)
        assertTrue(MidnightDimVaultPalette.isFlat)
        assertEquals(Color.Transparent, MidnightDimVaultPalette.glassBorder)
        assertEquals(Color.Transparent, MidnightDimVaultPalette.tileBorder)
        assertNotEquals(Color.White, MidnightDimVaultPalette.shadowLight)
        assertNotEquals(Color.White, MidnightDimVaultPalette.glassTopHighlight)

        // Soft Light exact hexes
        assertEquals(Color(0xFFEEF1F6), SoftLightVaultPalette.background)
        assertEquals(Color(0xFFFFFFFF), SoftLightVaultPalette.cardColor)
        assertEquals(Color(0xFFFFFFFF), SoftLightVaultPalette.bottomNavColor)
        assertEquals(Color(0xFF1A1C20), SoftLightVaultPalette.text)
        assertEquals(Color(0xFF44474F), SoftLightVaultPalette.mutedText)
        assertEquals(Color(0xFF1565C0), SoftLightVaultPalette.activeNavColor)
        assertEquals(Color(0xFFBCD6F7), SoftLightVaultPalette.toggleTrackColor)
        assertEquals(Color(0xFF4E95E7), SoftLightVaultPalette.accent)
        assertEquals(Color(0xFFBE3C5E), SoftLightVaultPalette.photosColor)
        assertEquals(Color(0xFF498CF5), SoftLightVaultPalette.videosColor)
        assertEquals(Color(0xFFF4D031), SoftLightVaultPalette.docsColor)
        assertEquals(Color(0xFFF59638), SoftLightVaultPalette.othersColor)
        assertEquals(SurfaceShadowStyle.SOFT, SoftLightVaultPalette.shadowStyle)
        assertTrue(SoftLightVaultPalette.isFlat)
        assertFalse(SoftLightVaultPalette.isDark)

        // Pure Black exact hexes (zero shadows)
        assertEquals(Color(0xFF000000), PureBlackVaultPalette.background)
        assertEquals(Color(0xFF111214), PureBlackVaultPalette.cardColor)
        assertEquals(Color(0xFF141519), PureBlackVaultPalette.bottomNavColor)
        assertEquals(Color(0xFFF2F3F7), PureBlackVaultPalette.text)
        assertEquals(Color(0xFFC9CCD4), PureBlackVaultPalette.mutedText)
        assertEquals(Color(0xFF6AA9F0), PureBlackVaultPalette.activeNavColor)
        assertEquals(Color(0xFF2C4765), PureBlackVaultPalette.toggleTrackColor)
        assertEquals(Color(0xFF4E95E7), PureBlackVaultPalette.accent)
        assertEquals(Color(0xFFBE3C5E), PureBlackVaultPalette.photosColor)
        assertEquals(Color(0xFF498CF5), PureBlackVaultPalette.videosColor)
        assertEquals(Color(0xFFF4D031), PureBlackVaultPalette.docsColor)
        assertEquals(Color(0xFFF59638), PureBlackVaultPalette.othersColor)
        assertEquals(SurfaceShadowStyle.NONE, PureBlackVaultPalette.shadowStyle)
        assertEquals(Color.Transparent, PureBlackVaultPalette.shadowDark)
        assertEquals(Color.Transparent, PureBlackVaultPalette.shadowLight)
        assertTrue(PureBlackVaultPalette.isFlat)
        assertTrue(PureBlackVaultPalette.isDark)

        // Legacy Dark Neumorphic stored values migrate cleanly to Midnight Dim;
        // removed Light Neumorphic / System / blank / unknown migrate cleanly to Black.
        assertEquals(ThemePreference.MIDNIGHT_DIM, ThemePreference.fromStoredValue("DARK"))
        assertEquals(ThemePreference.MIDNIGHT_DIM, ThemePreference.fromStoredValue("DARK_NEUMORPHIC"))
        assertEquals(ThemePreference.MIDNIGHT_DIM, ThemePreference.fromStoredValue("GRAPHITE_DARK"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("PURE_BLACK"))
        assertEquals(ThemePreference.SOFT_LIGHT, ThemePreference.fromStoredValue("SOFT_LIGHT"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("LIGHT"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("LIGHT_NEUMORPHIC"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("SYSTEM"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue(null))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("UNKNOWN_THEME"))

        // Login & Music palettes stay aligned
        assertEquals(MidnightDimVaultPalette.background, MidnightDimNeumorphColors.bg)
        assertEquals(MidnightDimVaultPalette.cardColor, MidnightDimNeumorphColors.surface)
        assertEquals(MidnightDimVaultPalette.shadowLight, MidnightDimNeumorphColors.shadowLight)
        assertEquals(SoftLightVaultPalette.background, SoftLightNeumorphColors.bg)
        assertEquals(PureBlackVaultPalette.background, PureBlackNeumorphColors.bg)
        assertEquals(SoftLightVaultPalette, MusicDayPalette)
        assertEquals(MidnightDimVaultPalette, MusicNightPalette)
        assertEquals(MidnightDimVaultPalette.shadowLight, MusicNeumorphicTokens.DarkShadowLight)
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
            TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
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
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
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
            TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
                SettingsScreen(
                    user = sampleUser,
                    connectionStatus = ConnectionStatus.READY,
                    settings = AppSettings(themePreference = ThemePreference.MIDNIGHT_DIM),
                    cacheSizeBytes = 1024L * 1024L,
                    onBack = {},
                    onSetMaxCacheMb = {},
                    onClearCache = {},
                    onDisconnectTelegram = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_local_cache_card")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
