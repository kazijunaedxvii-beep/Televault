package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.audio.AudioPlaybackState
import com.example.audio.MusicLibraryGrouper
import com.example.audio.MusicPlayerPalette
import com.example.audio.MusicPlayerScreen
import com.example.audio.MusicPlaylist
import com.example.audio.MusicSortOption
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicPlayerRedesignTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val trackA = MusicTrack(
        id = "track-a",
        sourceType = MusicSourceType.VAULT_CLOUD,
        title = "Glass Rivers",
        artist = "Aro Vale",
        album = "Lantern Days",
        filename = "Glass Rivers.mp3",
        mimeType = "audio/mpeg",
        formatLabel = "MP3",
        fileSizeBytes = 4_000_000L,
        durationMs = 210_000L,
        isFavorite = true,
        playCount = 5,
        lastPlayedAtMs = 1_700_000_500_000L,
        addedAtMs = 1_700_000_400_000L
    )

    private val trackB = MusicTrack(
        id = "track-b",
        sourceType = MusicSourceType.DEVICE_URI,
        title = "City Sleeps",
        artist = "Kite Club",
        album = "Monsoon Tape",
        filename = "City Sleeps.flac",
        mimeType = "audio/flac",
        formatLabel = "FLAC",
        fileSizeBytes = 24_000_000L,
        durationMs = 323_000L,
        isFavorite = false,
        playCount = 2,
        lastPlayedAtMs = 1_700_000_100_000L,
        addedAtMs = 1_700_000_600_000L
    )

    private val samplePlaylist = MusicPlaylist(
        id = "pl-1",
        name = "English Mix",
        trackIds = listOf("track-a", "track-b"),
        createdAtMs = 1_700_000_000_000L
    )

    @Test
    fun exactLightAndGraphiteDarkPalettes_matchMockups() {
        assertEquals(Color(0xFFE6E9EF), MusicPlayerPalette.LightBackground)
        assertEquals(Color(0xFF2B303B), MusicPlayerPalette.LightText)
        assertEquals(Color(0xFF545B69), MusicPlayerPalette.LightSecondary)
        assertEquals(Color(0xFF2F5FC4), MusicPlayerPalette.LightAccent)
        assertEquals(Color(0xFFC3C8D2), MusicPlayerPalette.LightShadowDark)
        assertEquals(Color(0xFFFFFFFF), MusicPlayerPalette.LightShadowLight)

        assertEquals(Color(0xFF242629), MusicPlayerPalette.DarkBackground)
        assertEquals(Color(0xFFECEEF2), MusicPlayerPalette.DarkText)
        assertEquals(Color(0xFFA6ACB7), MusicPlayerPalette.DarkSecondary)
        assertEquals(Color(0xFF8AB4F8), MusicPlayerPalette.DarkAccent)
        assertEquals(Color(0xFF17181A), MusicPlayerPalette.DarkShadowDark)
        assertEquals(Color(0xFF2E3135), MusicPlayerPalette.DarkShadowLight)
        assertNotEquals(Color.White, MusicPlayerPalette.DarkShadowLight)
        assertEquals(Color.Transparent, MusicPlayerPalette.DarkVaultColors.glassBorder)
        assertEquals(Color.Transparent, MusicPlayerPalette.DarkVaultColors.glassTopHighlight)
    }

    @Test
    fun musicLibraryGrouper_groupsFiltersAndSortsRealTracks() {
        val tracks = listOf(trackA, trackB)

        val albumsAsc = MusicLibraryGrouper.groupAlbums(tracks, sort = MusicSortOption.NAME_ASC)
        assertEquals(listOf("Lantern Days", "Monsoon Tape"), albumsAsc.map { it.name })

        val albumsDesc = MusicLibraryGrouper.groupAlbums(tracks, sort = MusicSortOption.NAME_DESC)
        assertEquals(listOf("Monsoon Tape", "Lantern Days"), albumsDesc.map { it.name })

        val artists = MusicLibraryGrouper.groupArtists(tracks, sort = MusicSortOption.NAME_ASC)
        assertEquals(listOf("Aro Vale", "Kite Club"), artists.map { it.name })

        val favorites = MusicLibraryGrouper.favorites(tracks)
        assertEquals(listOf("track-a"), favorites.map { it.id })

        val history = MusicLibraryGrouper.history(tracks)
        assertEquals(listOf("track-a", "track-b"), history.map { it.id })

        val mostPlayed = MusicLibraryGrouper.mostPlayed(tracks)
        assertEquals(listOf("track-a", "track-b"), mostPlayed.map { it.id })

        val recentlyAdded = MusicLibraryGrouper.recentlyAdded(tracks)
        assertEquals(listOf("track-b", "track-a"), recentlyAdded.map { it.id })

        val filtered = MusicLibraryGrouper.filterTracks(tracks, "kite")
        assertEquals(listOf("track-b"), filtered.map { it.id })

        val folders = MusicLibraryGrouper.groupFolders(tracks)
        assertEquals(listOf("Device Storage", "TeleVault Cloud"), folders.map { it.name })
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun homeTab_showsQuickActionsSectionsMiniPlayerAndSelectedOnlyTabLabel() {
        composeRule.setContent {
            MusicPlayerScreen(
                playbackState = AudioPlaybackState(
                    activeMusicTrack = trackA,
                    musicQueue = listOf(trackA, trackB),
                    activeIndex = 0,
                    isPlaying = false,
                    positionMs = 90_000L,
                    durationMs = 210_000L,
                    playlists = listOf(samplePlaylist)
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
                onDismissBanner = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("music_search_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Search your music").assertIsDisplayed()
        composeRule.onNodeWithTag("music_quick_history").assertIsDisplayed()
        composeRule.onNodeWithTag("music_quick_favorites").assertIsDisplayed()
        composeRule.onNodeWithTag("music_quick_most_played").assertIsDisplayed()
        composeRule.onNodeWithTag("music_quick_shuffle").assertIsDisplayed()
        composeRule.onNodeWithText("Recently added songs").assertIsDisplayed()
        composeRule.onNodeWithTag("music_mini_player").assertIsDisplayed()
        composeRule.onNodeWithTag("music_mini_progress_track", useUnmergedTree = true).assertIsDisplayed()

        // Only the selected bottom tab ("Home") displays a visible text label.
        composeRule.onNodeWithText("Home").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Albums").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Songs").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Playlists").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Artists").fetchSemanticsNodes().isEmpty())

        // Switch tabs and verify label updates
        composeRule.onNodeWithTag("music_tab_albums").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("music_tab_content_albums").assertIsDisplayed()
        composeRule.onNodeWithText("Albums").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Home").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("music_tab_songs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("music_tab_content_songs").assertIsDisplayed()
        composeRule.onNodeWithText("2 songs").assertIsDisplayed()

        composeRule.onNodeWithTag("music_tab_playlists").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("music_tab_content_playlists").assertIsDisplayed()
        composeRule.onNodeWithTag("music_create_playlist_fab").assertIsDisplayed()
        composeRule.onNodeWithText("English Mix").assertIsDisplayed()

        composeRule.onNodeWithTag("music_tab_artists").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("music_tab_content_artists").assertIsDisplayed()
        composeRule.onNode(
            hasText("Aro Vale") and hasAnyAncestor(hasTestTag("music_tab_content_artists"))
        ).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun sideDrawer_showsAllExpectedItemsAndNoUpgradeBannerInDarkTheme() {
        composeRule.setContent {
            MusicPlayerScreen(
                playbackState = AudioPlaybackState(
                    activeMusicTrack = trackA,
                    musicQueue = listOf(trackA, trackB),
                    activeIndex = 0,
                    isPlaying = true,
                    durationMs = 210_000L,
                    playlists = listOf(samplePlaylist)
                ),
                isDarkTheme = true,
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
                onDismissBanner = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("music_drawer_button").performClick()
        composeRule.waitForIdle()

        listOf(
            "Library",
            "Folders",
            "Playing queue",
            "Equalizer",
            "Scan media",
            "Settings",
            "About",
            "Donate"
        ).forEach { label ->
            composeRule.onNodeWithText(label).assertIsDisplayed()
        }

        // TeleVault+ upgrade banner must not exist anywhere.
        assertTrue(composeRule.onAllNodesWithText("TeleVault+", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Get TeleVault+", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Unlock everything", substring = true).fetchSemanticsNodes().isEmpty())
    }
}
