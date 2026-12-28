package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.audio.AudioPlaybackState
import com.example.audio.MusicLibraryScreen
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.audio.NowPlayingContent
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateSourceType
import com.example.backup.PerceptualFingerprint
import com.example.backup.PerceptualImageHasher
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.gallery.FilesScreen
import com.example.gallery.Home3DDonutChart
import com.example.gallery.HomeStorageCategory
import com.example.gallery.HomeStorageChartCalculator
import com.example.gallery.TransfersQueueScreen
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MasterFeaturesVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleCloudFile(
        id: String,
        name: String,
        mime: String = "image/jpeg",
        size: Long = 2_000L,
        channelId: Long = -100123L,
        msgId: Long = 100L,
        syncStatus: String = SyncStatus.SYNCED.name,
        isDeleted: Boolean = false,
        isVaultLocked: Boolean = false
    ) = CloudFileEntity(
        internalId = id,
        telegramChannelId = channelId,
        telegramMessageId = msgId,
        telegramFileId = 1,
        thumbnailFileId = null,
        originalFilename = name,
        mimeType = mime,
        fileSize = size,
        sha256Hash = "sha_$id".padEnd(64, '0'),
        uploadTimestamp = 1_700_000_000_000L,
        syncStatus = syncStatus,
        isDeleted = isDeleted,
        isVaultLocked = isVaultLocked
    )

    private fun cloudDupItem(
        id: String,
        name: String,
        mime: String = "image/jpeg",
        size: Long = 1_500_000L,
        sha: String = "a".repeat(64),
        durationSeconds: Int = 0
    ) = DeviceDuplicateItem(
        key = "cloud:$id",
        uriString = "cloud://$id",
        safTreeUri = null,
        sourceType = DeviceDuplicateSourceType.CLOUD,
        displayName = name,
        folderName = "Cloud",
        dateModifiedMs = 1_700_000_000_000L,
        sizeBytes = size,
        mimeType = mime,
        width = 1080,
        height = 1920,
        isBackedUp = true,
        cloudInternalId = id,
        durationSeconds = durationSeconds,
        sha256Hint = sha
    )

    @Test
    fun cloudExactDuplicates_groupsThreeIdenticalBoatPhotosAndIgnoresSingletons() = runTest {
        val sharedSha = "b".repeat(64)
        val items = listOf(
            cloudDupItem("boat_1", "IMG_BOAT_1.jpg", sha = sharedSha, size = 2_000_000L),
            cloudDupItem("boat_2", "IMG_BOAT_2.jpg", sha = sharedSha, size = 2_000_000L),
            cloudDupItem("boat_3", "IMG_BOAT_3.jpg", sha = sharedSha, size = 2_000_000L),
            cloudDupItem("unique_1", "IMG_SUNSET.jpg", sha = "c".repeat(64), size = 1_000_000L)
        )
        val groups = DeviceDuplicateLogic.findCloudExactDuplicates(items)
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].items.size)
        assertEquals(2, groups[0].extraCount)
        assertEquals(4_000_000L, groups[0].reclaimableBytes)
    }

    @Test
    fun potentialDuplicates_normalizesNamesAndGroupsDocsAndVideos() {
        assertEquals("report.pdf", DeviceDuplicateLogic.normalizeBaseFilename("report (1).pdf"))
        assertEquals("clip.mp4", DeviceDuplicateLogic.normalizeBaseFilename("clip_copy.mp4"))
        assertEquals("archive.zip", DeviceDuplicateLogic.normalizeBaseFilename("archive - Copy 2.zip"))

        val candidates = listOf(
            cloudDupItem("doc_1", "invoice.pdf", mime = "application/pdf", size = 500_000L, sha = "1".repeat(64)),
            cloudDupItem("doc_2", "invoice (1).pdf", mime = "application/pdf", size = 500_000L, sha = "2".repeat(64)),
            cloudDupItem("vid_1", "trip_a.mp4", mime = "video/mp4", size = 20_000_000L, sha = "3".repeat(64), durationSeconds = 42),
            cloudDupItem("vid_2", "trip_b.mp4", mime = "video/mp4", size = 20_000_000L, sha = "4".repeat(64), durationSeconds = 42)
        )
        val potential = DeviceDuplicateLogic.findPotentialDuplicates(
            candidates = candidates,
            exactGroups = emptyList(),
            similarGroups = emptyList()
        )
        assertEquals(2, potential.size)
        assertTrue(potential.all { it.items.size == 2 })
    }

    @Test
    fun perceptualCompare_rejectsBelow80PercentAndMatchesIdentical() {
        val base = PerceptualFingerprint(
            pHash = 0L,
            dHash = 0L,
            normHash = 0L,
            aspectRatio = 1.0f,
            widthPx = 1000,
            heightPx = 1000
        )
        val identical = base.copy()
        val matchSame = PerceptualImageHasher.compare(base, identical)
        assertTrue(matchSame.isSimilar)
        assertTrue(matchSame.similarityPercent >= 80)

        // Invert half the bits across all hashes -> ~50% similarity, strictly rejected
        val veryDifferent = base.copy(
            pHash = 0x0000_0000_FFFF_FFFFL,
            dHash = 0x0000_0000_FFFF_FFFFL,
            normHash = 0x0000_0000_FFFF_FFFFL
        )
        val matchDiff = PerceptualImageHasher.compare(base, veryDifferent)
        assertFalse(matchDiff.isSimilar)
    }

    @Test
    fun homeStorageChartCalculator_countsOnlySyncedCloudBackedUpFilesAndDeduplicates() {
        val syncedPhoto = sampleCloudFile("p1", "boat.jpg", "image/jpeg", 1_000L)
        val dupEntry = sampleCloudFile("p1", "boat.jpg", "image/jpeg", 1_000L)
        val localOnly = sampleCloudFile("p2", "local.jpg", "image/jpeg", 9_000L, channelId = 0L)
        val unsentMsg = sampleCloudFile("p3", "unsent.jpg", "image/jpeg", 9_000L, msgId = 0L)
        val pendingRow = sampleCloudFile("p4", "pending.jpg", "image/jpeg", 9_000L, syncStatus = SyncStatus.PENDING.name)
        val syncedDoc = sampleCloudFile("d1", "spec.pdf", "application/pdf", 3_000L)

        val all = listOf(syncedPhoto, dupEntry, localOnly, unsentMsg, pendingRow, syncedDoc)
        val data = HomeStorageChartCalculator.compute(all)

        assertEquals(2, data.totalFiles)
        assertEquals(4_000L, data.totalBytes)
        assertEquals(100, data.slices.sumOf { it.percentage })

        val cloudPhotos = HomeStorageChartCalculator.filterCloudBackedUpCategory(all, HomeStorageCategory.PHOTOS)
        assertEquals(listOf("p1"), cloudPhotos.map { it.internalId })

        val cloudDocs = HomeStorageChartCalculator.filterCloudBackedUpCategory(all, HomeStorageCategory.DOCUMENTS)
        assertEquals(listOf("d1"), cloudDocs.map { it.internalId })
    }

    @Test
    fun overviewCategoryCards_triggerCategoryCallback() {
        val clicked = mutableListOf<HomeStorageCategory>()
        val files = listOf(
            sampleCloudFile("p1", "a.jpg", "image/jpeg", 1_000L),
            sampleCloudFile("v1", "b.mp4", "video/mp4", 2_000L),
            sampleCloudFile("d1", "c.pdf", "application/pdf", 500L),
            sampleCloudFile("o1", "d.zip", "application/zip", 500L)
        )
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                Home3DDonutChart(
                    data = HomeStorageChartCalculator.compute(files),
                    isDarkTheme = false,
                    onCategoryClick = { clicked.add(it) }
                )
            }
        }
        composeRule.onNodeWithTag("overview_legend_photos").performClick()
        composeRule.onNodeWithTag("overview_legend_videos").performClick()
        composeRule.onNodeWithTag("overview_legend_documents").performClick()
        composeRule.onNodeWithTag("overview_legend_others").performClick()
        assertEquals(
            listOf(
                HomeStorageCategory.PHOTOS,
                HomeStorageCategory.VIDEOS,
                HomeStorageCategory.DOCUMENTS,
                HomeStorageCategory.OTHERS
            ),
            clicked
        )
    }

    @Test
    fun filesFab_opensMenuWithCreateFolderAndAddFile() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                FilesScreen(
                    allFiles = emptyList(),
                    folders = emptyList(),
                    pendingUploads = emptyList(),
                    onSwitchToPhotos = {},
                    onOpenAlbums = {},
                    onOpenVideos = {},
                    onOpenSettings = {},
                    onOpenUploadSheet = {},
                    onUploadDocuments = { _, _ -> },
                    onCreateFolder = { _, _ -> },
                    onDeleteFolder = {},
                    onOpenViewer = {},
                    onDownloadOffline = {},
                    onShareFile = {},
                    onRenameFile = { _, _ -> },
                    onMoveFiles = { _, _ -> },
                    onDeleteFiles = {}
                )
            }
        }
        composeRule.onNodeWithTag("files_fab_create_folder").performClick()
        composeRule.onNodeWithTag("files_menu_create_folder").assertIsDisplayed()
        composeRule.onNodeWithTag("files_menu_add_file").assertIsDisplayed()
    }

    @Test
    fun transfersQueueScreen_supportsMultiSelectRedownloadAndConfirmedDelete() {
        val deleted = mutableListOf<List<String>>()
        val redownloaded = mutableListOf<List<String>>()
        val records = listOf(
            TransferRecordEntity(
                transferId = "dl_1",
                fileInternalId = "f1",
                fileName = "movie.mp4",
                mimeType = "video/mp4",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 10_000L,
                transferredBytes = 0L,
                status = TransferStatus.FAILED.name,
                errorMessage = "Network lost"
            ),
            TransferRecordEntity(
                transferId = "dl_2",
                fileInternalId = "f2",
                fileName = "song.mp3",
                mimeType = "audio/mpeg",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 5_000L,
                transferredBytes = 0L,
                status = TransferStatus.PENDING.name
            )
        )
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                TransfersQueueScreen(
                    pendingUploads = emptyList(),
                    transferRecords = records,
                    isDarkTheme = false,
                    onBack = {},
                    onPauseTransfer = {},
                    onResumeTransfer = {},
                    onCancelTransfer = {},
                    onRetryTransfer = {},
                    onPauseAll = {},
                    onResumeAll = {},
                    onDeleteSelected = { deleted.add(it) },
                    onRedownloadSelected = { redownloaded.add(it) }
                )
            }
        }
        composeRule.onNodeWithTag("transfers_select_mode_button").performClick()
        composeRule.onNodeWithTag("transfers_select_all_button").performClick()
        composeRule.onNodeWithTag("transfers_redownload_selected_button").performClick()
        assertEquals(1, redownloaded.size)
        assertEquals(setOf("dl_1", "dl_2"), redownloaded.first().toSet())

        // Enter again and delete with confirmation
        composeRule.onNodeWithTag("transfers_select_mode_button").performClick()
        composeRule.onNodeWithTag("transfers_select_all_button").performClick()
        composeRule.onNodeWithTag("transfers_delete_selected_button").performClick()
        composeRule.onNodeWithTag("transfers_delete_confirm_button").performClick()
        assertEquals(1, deleted.size)
        assertEquals(setOf("dl_1", "dl_2"), deleted.first().toSet())
    }

    @Test
    fun musicLibraryMultiSelect_andNowPlayingDownloadButton_workCorrectly() {
        val tracks = listOf(
            MusicTrack(
                id = "t1",
                sourceType = MusicSourceType.VAULT_CLOUD,
                title = "Track One",
                filename = "track_one.mp3",
                mimeType = "audio/mpeg",
                formatLabel = "MP3",
                fileSizeBytes = 3_000_000L,
                durationMs = 180_000L
            ),
            MusicTrack(
                id = "t2",
                sourceType = MusicSourceType.VAULT_CLOUD,
                title = "Track Two",
                filename = "track_two.mp3",
                mimeType = "audio/mpeg",
                formatLabel = "MP3",
                fileSizeBytes = 3_500_000L,
                durationMs = 210_000L
            )
        )
        val downloaded = mutableListOf<List<String>>()
        val deleted = mutableListOf<List<String>>()
        var singleDownloadClicked = false

        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                MusicLibraryScreen(
                    playbackState = AudioPlaybackState(musicQueue = tracks, activeIndex = 0),
                    onBackToNowPlaying = {},
                    onPlayTrackFromList = { _, _ -> },
                    onTogglePlayPause = {},
                    onToggleFavorite = {},
                    onSelectSortMode = {},
                    onToggleFavoritesOnly = {},
                    onAddSongs = {},
                    onDownloadSelected = { downloaded.add(it) },
                    onDeleteSelected = { deleted.add(it) }
                )
            }
        }
        composeRule.onNodeWithTag("library_select_mode_button").performClick()
        composeRule.onNodeWithTag("library_select_all_button").performClick()
        composeRule.onNodeWithTag("library_download_selected_button").performClick()
        assertEquals(listOf(listOf("t1", "t2")), downloaded)

        composeRule.onNodeWithTag("library_select_mode_button").performClick()
        composeRule.onNodeWithTag("library_select_all_button").performClick()
        composeRule.onNodeWithTag("library_delete_selected_button").performClick()
        composeRule.onNodeWithTag("library_delete_confirm_button").performClick()
        assertEquals(listOf(listOf("t1", "t2")), deleted)
    }

    @Test
    fun nowPlayingDownloadButton_triggersCallback() {
        val tracks = listOf(
            MusicTrack(
                id = "t1",
                sourceType = MusicSourceType.VAULT_CLOUD,
                title = "Track One",
                filename = "track_one.mp3",
                mimeType = "audio/mpeg",
                formatLabel = "MP3",
                fileSizeBytes = 3_000_000L,
                durationMs = 180_000L
            )
        )
        var singleDownloadClicked = false

        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                NowPlayingContent(
                    playbackState = AudioPlaybackState(
                        activeMusicTrack = tracks.first(),
                        musicQueue = tracks,
                        activeIndex = 0
                    ),
                    isDarkTheme = false,
                    onBack = {},
                    onOpenLibrary = {},
                    onToggleTheme = {},
                    onTogglePlayPause = {},
                    onSeekTo = {},
                    onNext = {},
                    onPrevious = {},
                    onToggleShuffle = {},
                    onCycleRepeat = {},
                    onOpenEqualizer = {},
                    onToggleFavorite = {},
                    onAddSongs = {},
                    onShareTrack = {},
                    onKeepOffline = {},
                    onOpenDetails = {},
                    onRequestDelete = {},
                    onDismissBanner = {},
                    onRetryTrack = {},
                    onPickAiSong = {},
                    onToggleAiOnlineMode = {},
                    onDismissAiReason = {},
                    onDownloadTrack = { singleDownloadClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("music_download_button").performClick()
        assertTrue(singleDownloadClicked)
    }
}
