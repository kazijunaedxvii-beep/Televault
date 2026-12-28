package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.audio.AudioPlaybackState
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import com.example.gallery.AudioListStatus
import com.example.gallery.HomeScreen
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeUiCleanupTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleAudioFile = CloudFileEntity(
        internalId = "audio-1",
        telegramChannelId = -100123L,
        telegramMessageId = 42L,
        telegramFileId = 42,
        thumbnailFileId = null,
        originalFilename = "Wherever You Will Go.mp3",
        mimeType = "audio/mpeg",
        fileSize = 4_194_304L,
        sha256Hash = "hash-audio-1",
        uploadTimestamp = 1_700_000_000_000L
    )

    private val sampleUser = TelegramUserInfo(
        id = 123456L,
        firstName = "Kazi",
        lastName = "Junaed",
        username = "kazijunaed",
        phoneNumber = "+15551234567"
    )

    private fun renderHomeScreen(
        isDarkTheme: Boolean = false,
        onSwitchChannel: () -> Unit = {},
        onOpenMusicPlayer: () -> Unit = {}
    ) {
        composeRule.setContent {
            TeleVaultTheme(
                themePreference = if (isDarkTheme) ThemePreference.MIDNIGHT_DIM else ThemePreference.SOFT_LIGHT
            ) {
                HomeScreen(
                    allFiles = listOf(sampleAudioFile),
                    folders = listOf(
                        VirtualFolderEntity(folderId = "f1", name = "Music", parentFolderId = null, createdAt = 1L),
                        VirtualFolderEntity(folderId = "f2", name = "Docs", parentFolderId = null, createdAt = 2L)
                    ),
                    user = sampleUser,
                    selectedChannelTitle = "TeleVault Storage",
                    isDarkTheme = isDarkTheme,
                    onOpenViewer = {},
                    onSwitchChannel = onSwitchChannel,
                    onOpenMusicPlayer = onOpenMusicPlayer,
                    audioPlaybackState = AudioPlaybackState(
                        activeTrack = sampleAudioFile,
                        queue = listOf(sampleAudioFile),
                        activeIndex = 0,
                        isPlaying = true,
                        positionMs = 15_000L,
                        durationMs = 180_000L
                    ),
                    audioListStatus = AudioListStatus(
                        activeTrackId = sampleAudioFile.internalId,
                        isPlaying = true,
                        hasActiveTrack = true
                    )
                )
            }
        }
    }

    @Test
    fun sideDrawer_showsOnlyRemainingItemsWithoutRemovedEntries() {
        renderHomeScreen(isDarkTheme = false)

        composeRule.onNodeWithTag("header_menu_button").performClick()
        composeRule.onNodeWithTag("home_menu_popup").assertIsDisplayed()

        composeRule.onNodeWithTag("menu_starred").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_trash").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_toggle_theme").assertIsDisplayed()

        assertTrue(composeRule.onAllNodesWithTag("menu_my_files").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("menu_music_player").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("menu_my_vault").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("menu_storage").fetchSemanticsNodes().isEmpty())

        val inDrawer = hasAnyAncestor(hasTestTag("home_menu_popup"))
        assertTrue(composeRule.onAllNodes(inDrawer and hasText("My Files")).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodes(inDrawer and hasText("Music Player")).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodes(inDrawer and hasText("My vault")).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodes(inDrawer and hasText("Storage")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun profileDialog_showsAccountStatsAndActionsWithoutRemovedOptions() {
        var switchClicks = 0
        renderHomeScreen(isDarkTheme = false, onSwitchChannel = { switchClicks++ })

        composeRule.onNodeWithTag("header_avatar_button").performClick()
        composeRule.waitForIdle()

        val inSheet = hasAnyAncestor(hasTestTag("profile_bottom_sheet"))
        composeRule.onNodeWithTag("profile_bottom_sheet").assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Kazi Junaed")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Channel: TeleVault Storage")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Files")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Folders")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Used")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("1")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("2")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("4 MB")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Switch storage channel")).assertIsDisplayed()
        composeRule.onNode(inSheet and hasText("Done")).assertIsDisplayed()

        assertTrue(composeRule.onAllNodesWithText("Backup & Sync").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Photo Albums").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Switch to Graphite Dark theme").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Switch to Light theme").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithText("Switch storage channel").performClick()
        assertEquals(1, switchClicks)
    }

    @Test
    fun homeTabs_neverShowPersistentMiniMusicPlayerEvenWhenAudioIsPlaying() {
        var openedMusicPlayer = 0
        renderHomeScreen(onOpenMusicPlayer = { openedMusicPlayer++ })

        assertTrue(composeRule.onAllNodesWithTag("liquid_audio_mini_player").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("bottom_nav_gallery").performClick()
        assertTrue(composeRule.onAllNodesWithTag("liquid_audio_mini_player").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("bottom_nav_overview").performClick()
        assertTrue(composeRule.onAllNodesWithTag("liquid_audio_mini_player").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("bottom_nav_music").performClick()
        assertEquals(1, openedMusicPlayer)
    }
}
