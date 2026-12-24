package com.example

import android.os.Environment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.audio.AudioPlaybackState
import com.example.audio.AudioTrackMeta
import com.example.audio.EqualizerState
import com.example.audio.FloatingMusicMiniPlayerBar
import com.example.audio.LibrarySortMode
import com.example.audio.MiniPlayerVisibilityTracker
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.audio.RestoredMusicPlayerScreen
import com.example.backup.DeviceDuplicateGroup
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateScanPhase
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.DeviceDuplicateSourceType
import com.example.backup.PerceptualImageHasher
import com.example.gallery.DuplicatesScreen
import com.example.gallery.GalleryFastScrollMath
import com.example.gallery.UnifiedGalleryGridEntry
import com.example.storage.PublicMediaStoreExporter
import com.example.ui.theme.NeuProfileAvatar
import com.example.ui.theme.TeleVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MasterOptimizationFeaturesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun galleryFastScrollMath_mapsLargeCollectionFractionsAndTargetsAccurately() {
        val total = 2_500
        assertEquals(
            0f,
            GalleryFastScrollMath.computeScrollFraction(0, total, 12, canScrollBackward = false, canScrollForward = true),
            0.0001f
        )
        assertEquals(
            1f,
            GalleryFastScrollMath.computeScrollFraction(2488, total, 12, canScrollBackward = true, canScrollForward = false),
            0.0001f
        )
        val midFraction = GalleryFastScrollMath.computeScrollFraction(1244, total, 12, canScrollBackward = true, canScrollForward = true)
        assertEquals(0.5f, midFraction, 0.01f)

        val midTarget = GalleryFastScrollMath.computeTargetEntryIndex(0.5f, total, 12)
        assertEquals(1244, midTarget)
        assertEquals(0, GalleryFastScrollMath.computeTargetEntryIndex(0f, total, 12))
        assertEquals(2488, GalleryFastScrollMath.computeTargetEntryIndex(1f, total, 12))

        val entries = listOf(
            UnifiedGalleryGridEntry.MonthHeader("h1", "2026_11", "November 2026", 1, listOf("k1")),
            UnifiedGalleryGridEntry.MonthHeader("h2", "2025_08", "August 2025", 1, listOf("k2"))
        )
        assertEquals("November 2026", GalleryFastScrollMath.resolveDateLabel(entries, 0))
        assertEquals("August 2025", GalleryFastScrollMath.resolveDateLabel(entries, 1))
    }

    @Test
    fun profileAvatar_showsInitialsFallbackWhenMissing_andShowsImageWhenFileExists() {
        val tempFile = File.createTempFile("avatar_test_", ".jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }

        var avatarPath by mutableStateOf<String?>(null)
        var contentDesc by mutableStateOf("Test profile avatar")

        composeRule.setContent {
            TeleVaultTheme {
                NeuProfileAvatar(
                    photoPath = avatarPath,
                    initials = "KJ",
                    size = 48.dp,
                    contentDescription = contentDesc
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("KJ").assertIsDisplayed()

        // Existing photo file -> AsyncImage with contentDescription mounted
        avatarPath = tempFile.absolutePath
        contentDesc = "User profile image"
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithContentDescription("User profile image").fetchSemanticsNodes().isNotEmpty()
        )
    }

    @Test
    fun publicMediaStoreExporter_routesAudioToMusicTeleVault_andDocsToDownloadsTeleVault() {
        val audioSpec = PublicMediaStoreExporter.buildExportSpec("Midnight Track", "audio/mpeg")
        assertEquals(PublicMediaStoreExporter.PublicTargetKind.AUDIO_MUSIC, audioSpec.kind)
        assertEquals("${Environment.DIRECTORY_MUSIC}/TeleVault", audioSpec.relativeFolder)
        assertTrue(audioSpec.safeFileName.endsWith(".mp3") || audioSpec.safeFileName.endsWith(".mpga"))

        val flacSpec = PublicMediaStoreExporter.buildExportSpec("lossless_master.flac", "application/octet-stream")
        assertEquals(PublicMediaStoreExporter.PublicTargetKind.AUDIO_MUSIC, flacSpec.kind)
        assertEquals("lossless_master.flac", flacSpec.safeFileName)
        assertEquals("${Environment.DIRECTORY_MUSIC}/TeleVault", flacSpec.relativeFolder)

        val docSpec = PublicMediaStoreExporter.buildExportSpec("Contract Scan.pdf", "application/pdf")
        assertEquals(PublicMediaStoreExporter.PublicTargetKind.DOCUMENT_DOWNLOAD, docSpec.kind)
        assertEquals("Contract Scan.pdf", docSpec.safeFileName)
        assertEquals("application/pdf", docSpec.resolvedMimeType)
        assertEquals("${Environment.DIRECTORY_DOWNLOADS}/TeleVault", docSpec.relativeFolder)

        val apkSpec = PublicMediaStoreExporter.buildExportSpec("TeleVault-release.apk", "application/vnd.android.package-archive")
        assertEquals(PublicMediaStoreExporter.PublicTargetKind.DOCUMENT_DOWNLOAD, apkSpec.kind)
        assertEquals("${Environment.DIRECTORY_DOWNLOADS}/TeleVault", apkSpec.relativeFolder)
    }

    @Test
    fun duplicateLogic_rejectsZeroResolutionVideoFalsePositives_andValidatesSha256Hex() {
        assertTrue(DeviceDuplicateLogic.isValidSha256Hex("a".repeat(64)))
        assertTrue(DeviceDuplicateLogic.isValidSha256Hex("0123456789abcdef".repeat(4)))
        assertFalse(DeviceDuplicateLogic.isValidSha256Hex("short_hash"))
        assertFalse(DeviceDuplicateLogic.isValidSha256Hex("z".repeat(64)))

        val vidA = DeviceDuplicateItem(
            key = "ms://vid_1",
            uriString = "content://media/external/video/media/1",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.MEDIASTORE,
            displayName = "concert_clip.mp4",
            folderName = "Camera",
            dateModifiedMs = 1_000L,
            sizeBytes = 10_000_000L,
            mimeType = "video/mp4",
            width = 0,
            height = 0,
            durationSeconds = 30
        )
        val vidB = DeviceDuplicateItem(
            key = "ms://vid_2",
            uriString = "content://media/external/video/media/2",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.MEDIASTORE,
            displayName = "family_dinner.mp4",
            folderName = "Camera",
            dateModifiedMs = 2_000L,
            sizeBytes = 10_100_000L,
            mimeType = "video/mp4",
            width = 0,
            height = 0,
            durationSeconds = 30
        )
        // Unknown 0x0 resolution videos without matching partial content fingerprint must NOT false-positive group!
        val potentialWithoutFp = DeviceDuplicateLogic.findPotentialDuplicates(
            candidates = listOf(vidA, vidB),
            exactGroups = emptyList(),
            similarGroups = emptyList()
        )
        assertTrue(potentialWithoutFp.isEmpty())

        // With matching sampled content fingerprint, they DO match cleanly!
        val potentialWithFp = DeviceDuplicateLogic.findPotentialDuplicates(
            candidates = listOf(vidA, vidB),
            exactGroups = emptyList(),
            similarGroups = emptyList(),
            partialHashByKey = mapOf(
                vidA.key to "fp_same_123",
                vidB.key to "fp_same_123"
            )
        )
        assertEquals(1, potentialWithFp.size)
        assertEquals(2, potentialWithFp.first().items.size)
    }

    @Test
    fun duplicatesScreen_togglingSelectionAndCloudThumbnailRequestWorksCleanly() {
        val requestedThumbIds = mutableListOf<String>()
        val toggledKeys = mutableListOf<String>()
        val item1 = DeviceDuplicateItem(
            key = "cloud://c1",
            uriString = "",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.CLOUD,
            displayName = "photo_copy_1.jpg",
            folderName = "Cloud",
            dateModifiedMs = 1_000L,
            sizeBytes = 2_000_000L,
            mimeType = "image/jpeg",
            width = 1080,
            height = 1920,
            isBackedUp = true,
            cloudInternalId = "c1"
        )
        val item2 = item1.copy(
            key = "cloud://c2",
            displayName = "photo_copy_2.jpg",
            cloudInternalId = "c2"
        )
        val cloudFile1 = com.example.database.CloudFileEntity(
            internalId = "c1",
            telegramChannelId = -1001L,
            telegramMessageId = 10L,
            telegramFileId = 101,
            thumbnailFileId = 201,
            originalFilename = "photo_copy_1.jpg",
            mimeType = "image/jpeg",
            fileSize = 2_000_000L,
            sha256Hash = "a".repeat(64),
            uploadTimestamp = 1_000L
        )
        val state = DeviceDuplicateScanState(
            phase = DeviceDuplicateScanPhase.COMPLETED,
            hasSelectedFolders = true,
            groups = listOf(DeviceDuplicateGroup("a".repeat(64), 2_000_000L, listOf(item1, item2))),
            selectedKeys = setOf(item2.key)
        )

        composeRule.setContent {
            TeleVaultTheme {
                DuplicatesScreen(
                    scanState = state,
                    onBack = {},
                    onStartScan = {},
                    onCancelScan = {},
                    onToggleSelect = { toggledKeys.add(it) },
                    onSelectExtras = {},
                    onClearSelection = {},
                    onDeleteSafItems = {},
                    onMediaStoreDeleted = {},
                    onNotifyUser = {},
                    cloudFiles = listOf(cloudFile1),
                    onRequestCloudThumb = { requestedThumbIds.add(it.internalId) }
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue("c1" in requestedThumbIds)
        composeRule.onNodeWithTag("duplicate_item_photo_copy_2.jpg")
            .performScrollTo()
            .performClick()
        assertEquals(listOf(item2.key), toggledKeys)
    }

    @Test
    fun miniPlayerVisibilityTracker_enforcesPlayOnlyXCloseAndResumeResetSemantics() {
        val tracker = MiniPlayerVisibilityTracker()

        // Hidden initially when paused
        tracker.onPlaybackUpdated(isPlaying = false, activeTrackId = "track_1")
        assertFalse(tracker.shouldShow(isPlaying = false, hasActiveTrack = true, isHiddenRoute = false))

        // Appears when playing starts
        tracker.onPlaybackUpdated(isPlaying = true, activeTrackId = "track_1")
        assertTrue(tracker.shouldShow(isPlaying = true, hasActiveTrack = true, isHiddenRoute = false))

        // Hidden on Now Playing / excluded routes without losing session
        assertFalse(tracker.shouldShow(isPlaying = true, hasActiveTrack = true, isHiddenRoute = true))
        assertTrue(tracker.shouldShow(isPlaying = true, hasActiveTrack = true, isHiddenRoute = false))

        // Pressing X hides mini player while same track keeps playing
        tracker.dismiss()
        tracker.onPlaybackUpdated(isPlaying = true, activeTrackId = "track_1")
        assertFalse(tracker.shouldShow(isPlaying = true, hasActiveTrack = true, isHiddenRoute = false))

        // Switching to a new track re-shows mini player
        tracker.onPlaybackUpdated(isPlaying = true, activeTrackId = "track_2")
        assertTrue(tracker.shouldShow(isPlaying = true, hasActiveTrack = true, isHiddenRoute = false))

        // Dismiss again, then pause & resume -> hides on pause, re-appears on resume
        tracker.dismiss()
        tracker.onPlaybackUpdated(isPlaying = false, activeTrackId = "track_2")
        assertFalse(tracker.shouldShow(isPlaying = false, hasActiveTrack = true, isHiddenRoute = false))

        tracker.onPlaybackUpdated(isPlaying = true, activeTrackId = "track_2")
        assertTrue(tracker.shouldShow(isPlaying = true, hasActiveTrack = true, isHiddenRoute = false))
    }

    @Test
    fun floatingMiniPlayerBar_uiButtonsWorkAndCloseDoesNotPauseOrDelete() {
        var openedNowPlaying = 0
        var toggledPlayPause = 0
        var closedMiniBar = 0

        val track = MusicTrack(
            id = "t_1",
            sourceType = MusicSourceType.DEVICE_URI,
            title = "Ocean Breeze",
            artist = "K. Jay",
            album = "Coastal Waves",
            filename = "Ocean Breeze.mp3",
            mimeType = "audio/mpeg",
            formatLabel = "MP3",
            fileSizeBytes = 5_000_000L,
            durationMs = 180_000L
        )
        val state = AudioPlaybackState(
            activeMusicTrack = track,
            musicQueue = listOf(track),
            activeIndex = 0,
            isPlaying = true,
            positionMs = 45_000L,
            durationMs = 180_000L,
            activeMeta = AudioTrackMeta(
                internalId = track.id,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs
            )
        )

        composeRule.setContent {
            TeleVaultTheme {
                FloatingMusicMiniPlayerBar(
                    playbackState = state,
                    visible = true,
                    bottomClearance = 16.dp,
                    onOpenNowPlaying = { openedNowPlaying++ },
                    onTogglePlayPause = { toggledPlayPause++ },
                    onDismiss = { closedMiniBar++ }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_mini_player_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_player_title", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("mini_player_artist", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("mini_player_play_pause_button").performClick()
        assertEquals(1, toggledPlayPause)

        composeRule.onNodeWithTag("mini_player_close_button").performClick()
        assertEquals(1, closedMiniBar)
        // Pressing X only triggers onDismiss and never calls pause/toggle
        assertEquals(1, toggledPlayPause)

        composeRule.onNodeWithTag("floating_mini_player_bar").performClick()
        assertEquals(1, openedNowPlaying)
    }

    @Test
    fun restoredMusicPlayerScreen_opensDirectlyInNowPlayingWhenRequested() {
        val track = MusicTrack(
            id = "direct_track",
            sourceType = MusicSourceType.DEVICE_URI,
            title = "Instant Track",
            artist = "Artist One",
            album = "Direct Album",
            filename = "Instant Track.mp3",
            mimeType = "audio/mpeg",
            formatLabel = "MP3",
            fileSizeBytes = 3_200_000L,
            durationMs = 210_000L
        )
        val state = AudioPlaybackState(
            activeMusicTrack = track,
            musicQueue = listOf(track),
            activeIndex = 0,
            isPlaying = true,
            positionMs = 1_000L,
            durationMs = track.durationMs,
            sortMode = LibrarySortMode.RECENT,
            equalizerState = EqualizerState()
        )
        var backCalls = 0

        composeRule.setContent {
            TeleVaultTheme {
                CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                    RestoredMusicPlayerScreen(
                        playbackState = state,
                        isDarkTheme = false,
                        onBack = { backCalls++ },
                        onToggleTheme = {},
                        onPlayTrack = {},
                        onTogglePlayPause = {},
                        onSeekTo = {},
                        onNext = {},
                        onPrevious = {},
                        onToggleShuffle = {},
                        onCycleRepeat = {},
                        onToggleFavorite = {},
                        onAddSongsFromUri = {},
                        onShareTrack = {},
                        onKeepOffline = {},
                        onRemoveFromPlayer = {},
                        onDismissBanner = {},
                        onSetQueueAndPlay = { _, _ -> },
                        onSelectSortMode = {},
                        onToggleFavoritesOnly = {},
                        onPickAiSong = {},
                        onToggleAiOnlineMode = {},
                        onDismissAiReason = {},
                        onSetEqualizerEnabled = {},
                        onSelectEqualizerPreset = {},
                        onSetEqualizerBandLevel = { _, _ -> },
                        initialShowNowPlaying = true
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("music_now_playing_header").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("music_library_screen").fetchSemanticsNodes().size)
    }
}
