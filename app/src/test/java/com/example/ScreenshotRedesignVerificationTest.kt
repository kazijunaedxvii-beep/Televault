package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import com.example.gallery.DeviceMediaItem
import com.example.gallery.FilesScreen
import com.example.gallery.GalleryPermissionState
import com.example.gallery.Home3DDonutChart
import com.example.gallery.HomeScreen
import com.example.gallery.HomeStorageChartCalculator
import com.example.gallery.RecycleBinScreen
import com.example.gallery.TransfersQueueScreen
import com.example.gallery.UnifiedGalleryMerger
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.LocalAnimationsEnabled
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
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class ScreenshotRedesignVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleUser = TelegramUserInfo(
        id = 123L,
        firstName = "Kazi",
        lastName = "Junaed",
        username = "kazijunaed",
        phoneNumber = "+15551234567"
    )

    private fun renderFilesScreen(
        files: List<CloudFileEntity>,
        folders: List<VirtualFolderEntity>,
        onCreateFolder: (String, String?) -> Unit = { _, _ -> }
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                    FilesScreen(
                        allFiles = files,
                        folders = folders,
                        pendingUploads = emptyList(),
                        onSwitchToPhotos = {},
                        onOpenAlbums = {},
                        onOpenVideos = {},
                        onOpenSettings = {},
                        onOpenUploadSheet = {},
                        onUploadDocuments = { _, _ -> },
                        onCreateFolder = onCreateFolder,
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
        }
    }

    @Test
    fun filesScreen_emptyFolderTabShowsExactEmptyStateAndFourTabBar() {
        renderFilesScreen(files = emptyList(), folders = emptyList())
        composeRule.waitForIdle()

        composeRule.onNodeWithText("No folders yet").assertIsDisplayed()
        composeRule.onNodeWithText("Tap + to create a folder").assertIsDisplayed()
        composeRule.onNodeWithTag("files_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("files_sort_button").assertIsDisplayed()
        composeRule.onNodeWithTag("files_view_mode_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("files_fab_create_folder").assertIsDisplayed()

        // 4-tab Files bottom bar override: Folder, Document, All files, Recent
        composeRule.onNodeWithTag("files_bottom_nav_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("files_nav_folder").assertIsDisplayed()
        composeRule.onNodeWithTag("files_nav_document").assertIsDisplayed()
        composeRule.onNodeWithTag("files_nav_all_files").assertIsDisplayed()
        composeRule.onNodeWithTag("files_nav_recent").assertIsDisplayed()
    }

    @Test
    fun filesScreen_populatedFoldersShowCreatedFoldersAndCountsWithoutBrackets() {
        val folder = VirtualFolderEntity("f1", "Travel Docs", null, 1L)
        val file1 = CloudFileEntity(
            internalId = "c1",
            telegramChannelId = -1001L,
            telegramMessageId = 1L,
            originalFilename = "ticket.pdf",
            mimeType = "application/pdf",
            fileSize = 2048L,
            sha256Hash = "h1",
            uploadTimestamp = 1_700_000_000_000L,
            folderId = "f1"
        )
        var createdName: String? = null
        renderFilesScreen(
            files = listOf(file1),
            folders = listOf(folder),
            onCreateFolder = { name, _ -> createdName = name }
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Created folders").assertIsDisplayed()
        composeRule.onNodeWithText("Travel Docs").assertIsDisplayed()
        composeRule.onNodeWithText("1 file").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("[1] files").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("files_fab_create_folder")
            .assertIsDisplayed()
            .assertHasClickAction()
        assertEquals(null, createdName)
    }

    @Test
    fun starredEmptyState_showsCardMessageBrowseGalleryAndMainFiveSlotBar() {
        val samplePhoto = DeviceMediaItem(
            uniqueKey = "img_1",
            mediaStoreId = 1L,
            contentUriString = "content://media/external/images/media/1",
            displayName = "IMG_1.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            dateTakenMs = 1_735_000_000_000L,
            dateModifiedSec = 1_735_000_000L,
            dateAddedSec = 1_735_000_000L,
            sortTimestampMs = 1_735_000_000_000L,
            durationMs = 0L,
            sizeBytes = 1_000_000L,
            width = 1000,
            height = 1000,
            bucketId = "cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/"
        )
        val unified = UnifiedGalleryMerger.merge(listOf(samplePhoto), emptyList(), emptyList())
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)
        composeRule.setContent {
            CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                    HomeScreen(
                        allFiles = emptyList(),
                        folders = emptyList(),
                        user = sampleUser,
                        selectedChannelTitle = "TeleVault Cloud",
                        onOpenViewer = {},
                        deviceMediaItems = listOf(samplePhoto),
                        galleryPermissionState = GalleryPermissionState.FULL_GRANTED,
                        unifiedGalleryItems = unified,
                        unifiedGalleryTimeline = timeline
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("header_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_starred").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("starred_empty_card").assertIsDisplayed()
        composeRule.onNodeWithText("No starred files yet").assertIsDisplayed()
        composeRule.onNodeWithText("Tap the star on any photo, video or file to keep it here.").assertIsDisplayed()
        composeRule.onNodeWithTag("starred_browse_gallery_button").assertIsDisplayed()

        // Main 5-slot bar stays visible on Starred
        composeRule.onNodeWithTag("bottom_nav_gallery").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_files").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_upload").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_music").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_overview").assertIsDisplayed()

        composeRule.onNodeWithTag("starred_browse_gallery_button").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("starred_empty_card").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("device_gallery_grid").assertIsDisplayed()
    }

    @Test
    fun recycleBinEmptyState_showsZeroItemsAndEmptyCardCopy() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                RecycleBinScreen(
                    deletedFiles = emptyList(),
                    onBack = {},
                    onRestoreFiles = {},
                    onPermanentDelete = {},
                    onEmptyBin = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("recycle_bin_count_subtitle").assertIsDisplayed()
        composeRule.onNodeWithText("0 items").assertIsDisplayed()
        composeRule.onNodeWithTag("recycle_bin_empty_state").assertIsDisplayed()
        composeRule.onNodeWithText("Trash is empty").assertIsDisplayed()
        composeRule.onNodeWithText("Deleted files stay here until you remove them for good.").assertIsDisplayed()
    }

    @Test
    fun transfersEmptyState_showsRingIdleZeroStatsAndExactEmptyCopy() {
        composeRule.setContent {
            TransfersQueueScreen(
                pendingUploads = emptyList(),
                transferRecords = emptyList(),
                isDarkTheme = false,
                onBack = {},
                onPauseTransfer = {},
                onResumeTransfer = {},
                onCancelTransfer = {},
                onRetryTransfer = {},
                onPauseAll = {},
                onResumeAll = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Transfers").assertIsDisplayed()
        composeRule.onNodeWithText("0%").assertIsDisplayed()
        composeRule.onNodeWithText("Idle").assertIsDisplayed()
        composeRule.onNodeWithText("Total files").assertIsDisplayed()
        composeRule.onNodeWithText("Total size").assertIsDisplayed()
        composeRule.onNodeWithText("Downloaded").assertIsDisplayed()
        composeRule.onNodeWithText("Remaining").assertIsDisplayed()
        composeRule.onNodeWithText("No transfers yet").assertIsDisplayed()
        composeRule.onNodeWithText("Uploads and downloads will show up here.").assertIsDisplayed()
    }

    @Test
    fun overviewDonutChart_showsZeroStateAndPopulatedLegendPills() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                Home3DDonutChart(
                    data = HomeStorageChartCalculator.compute(emptyList()),
                    isDarkTheme = false
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("overview_donut_total_size")
            .assertIsDisplayed()
            .assertTextEquals("0 B")
        composeRule.onNodeWithTag("overview_donut_file_count")
            .assertIsDisplayed()
            .assertTextEquals("0 files")
        composeRule.onNodeWithTag("overview_legend_photos").assertIsDisplayed()
        composeRule.onNodeWithTag("overview_legend_videos").assertIsDisplayed()
        composeRule.onNodeWithTag("overview_legend_documents").assertIsDisplayed()
        composeRule.onNodeWithTag("overview_legend_others").assertIsDisplayed()
    }
}
