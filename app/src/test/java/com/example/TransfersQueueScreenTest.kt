package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.gallery.HomeScreen
import com.example.gallery.TransferRowState
import com.example.gallery.TransfersPalette
import com.example.gallery.TransfersQueueMapper
import com.example.gallery.TransfersQueueScreen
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
class TransfersQueueScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val mb = 1024L * 1024L

    private val samplePendingUpload = PendingUploadEntity(
        uploadId = "u1",
        sourceUri = "content://media/1",
        stagedFilePath = "",
        originalFilename = "Goa_trip_4K.mp4",
        mimeType = "video/mp4",
        fileSize = 640L * mb,
        bytesUploaded = 412L * mb,
        sha256Hash = "h1",
        status = SyncStatus.UPLOADING.name,
        createdAt = 1_700_000_000_500L
    )

    private val sampleQueuedUpload = PendingUploadEntity(
        uploadId = "u2",
        sourceUri = "content://media/2",
        stagedFilePath = "",
        originalFilename = "Playlist_mix.flac",
        mimeType = "audio/flac",
        fileSize = 54L * mb,
        bytesUploaded = 0L,
        sha256Hash = "h2",
        status = SyncStatus.PENDING.name,
        createdAt = 1_700_000_000_300L
    )

    private val sampleRecords = listOf(
        TransferRecordEntity(
            transferId = "up_u1",
            fileInternalId = "u1",
            fileName = "Goa_trip_4K.mp4",
            mimeType = "video/mp4",
            direction = TransferDirection.UPLOAD.name,
            totalBytes = 640L * mb,
            transferredBytes = 412L * mb,
            speedBytesPerSec = (2.6 * mb).toLong(),
            status = TransferStatus.ACTIVE.name,
            updatedAt = 1_700_000_000_500L
        ),
        TransferRecordEntity(
            transferId = "dl_d1",
            fileInternalId = "d1",
            fileName = "Semester_notes.zip",
            mimeType = "application/zip",
            direction = TransferDirection.DOWNLOAD.name,
            totalBytes = 90L * mb,
            transferredBytes = 38L * mb,
            speedBytesPerSec = (1.2 * mb).toLong(),
            status = TransferStatus.ACTIVE.name,
            updatedAt = 1_700_000_000_400L
        ),
        TransferRecordEntity(
            transferId = "dl_p1",
            fileInternalId = "p1",
            fileName = "Camera_backup_0412.jpg",
            mimeType = "image/jpeg",
            direction = TransferDirection.DOWNLOAD.name,
            totalBytes = 8L * mb,
            transferredBytes = 3L * mb,
            speedBytesPerSec = 0L,
            status = TransferStatus.PAUSED.name,
            updatedAt = 1_700_000_000_350L
        ),
        TransferRecordEntity(
            transferId = "up_f1",
            fileInternalId = "f1",
            fileName = "Invoice_scan.pdf",
            mimeType = "application/pdf",
            direction = TransferDirection.UPLOAD.name,
            totalBytes = 4L * mb,
            transferredBytes = 0L,
            speedBytesPerSec = 0L,
            status = TransferStatus.FAILED.name,
            errorMessage = "No connection",
            updatedAt = 1_700_000_000_200L
        ),
        TransferRecordEntity(
            transferId = "dl_done",
            fileInternalId = "done",
            fileName = "Finished.png",
            mimeType = "image/png",
            direction = TransferDirection.DOWNLOAD.name,
            totalBytes = 2L * mb,
            transferredBytes = 2L * mb,
            speedBytesPerSec = 0L,
            status = TransferStatus.COMPLETED.name,
            updatedAt = 1_700_000_000_100L
        )
    )

    @Test
    fun paletteTokens_matchExactDarkAndLightSpecs() {
        assertEquals(Color(0xFF1C1F26), TransfersPalette.DarkBackground)
        assertEquals(Color(0xFFF2F3F7), TransfersPalette.DarkText)
        assertEquals(Color(0xFFC9CCD4), TransfersPalette.DarkSecondary)
        assertEquals(Color(0xFF4E95E7), TransfersPalette.DarkAccent)
        assertEquals(Color(0xFFFF8A80), TransfersPalette.DarkError)
        assertEquals(Color(0x3D090B0F), TransfersPalette.DarkShadowDark)
        assertEquals(Color.Transparent, TransfersPalette.DarkShadowLight)

        assertEquals(Color(0xFFE6EAF2), TransfersPalette.LightBackground)
        assertEquals(Color(0xFF14213D), TransfersPalette.LightText)
        assertEquals(Color(0xFF475571), TransfersPalette.LightSecondary)
        assertEquals(Color(0xFF1D5EAA), TransfersPalette.LightAccent)
        assertEquals(Color(0xFFB3261E), TransfersPalette.LightError)
        assertEquals(Color(0xFFC3CCD9), TransfersPalette.LightShadowDark)
        assertEquals(Color(0xFFFFFFFF), TransfersPalette.LightShadowLight)
    }

    @Test
    fun mapper_deduplicatesUploadsExcludesCompletedAndComputesSummary() {
        val items = TransfersQueueMapper.buildItems(
            pendingUploads = listOf(samplePendingUpload, sampleQueuedUpload),
            transferRecords = sampleRecords
        )
        assertEquals(5, items.size)
        assertEquals(
            listOf(
                TransferRowState.ACTIVE_UPLOAD,
                TransferRowState.ACTIVE_DOWNLOAD,
                TransferRowState.PAUSED,
                TransferRowState.QUEUED,
                TransferRowState.FAILED
            ),
            items.map { it.state }
        )

        val summary = TransfersQueueMapper.computeSummary(items)
        assertEquals(2, summary.activeCount)
        assertEquals(1, summary.pausedCount)
        assertEquals(1, summary.queuedCount)
        assertEquals(57, summary.totalPercent)
        assertTrue(TransfersQueueMapper.formatSummaryMeta(summary).contains("2 active"))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun transfersScreen_rendersSectionsProgressRulesTabsAndWiresAllButtons() {
        var pausedId: String? = null
        var resumedId: String? = null
        var cancelledId: String? = null
        var retriedId: String? = null
        var pauseAllCount = 0
        var backCount = 0

        composeRule.setContent {
            TransfersQueueScreen(
                pendingUploads = listOf(samplePendingUpload, sampleQueuedUpload),
                transferRecords = sampleRecords,
                isDarkTheme = true,
                onBack = { backCount++ },
                onPauseTransfer = { pausedId = it },
                onResumeTransfer = { resumedId = it },
                onCancelTransfer = { cancelledId = it },
                onRetryTransfer = { retriedId = it },
                onPauseAll = { pauseAllCount++ },
                onResumeAll = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Transfers").assertIsDisplayed()
        composeRule.onNodeWithTag("transfers_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("transfers_section_active").assertIsDisplayed()
        composeRule.onNodeWithTag("transfer_progress_up_u1").assertIsDisplayed()
        composeRule.onNodeWithTag("transfers_lazy_list")
            .performScrollToNode(hasTestTag("transfer_progress_dl_d1"))
        composeRule.onNodeWithTag("transfer_progress_dl_d1").assertIsDisplayed()
        composeRule.onNodeWithTag("transfers_lazy_list")
            .performScrollToNode(hasTestTag("transfer_progress_dl_p1"))
        composeRule.onNodeWithTag("transfer_progress_dl_p1").assertIsDisplayed()
        composeRule.onNodeWithTag("transfers_lazy_list")
            .performScrollToNode(hasText("Waiting and failed"))
        composeRule.onNodeWithText("Waiting and failed").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("transfer_progress_up_u2").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("transfer_progress_up_f1").fetchSemanticsNodes().isEmpty())

        // All buttons work
        composeRule.onNodeWithTag("transfer_action_up_u1").performScrollTo().performClick()
        assertEquals("up_u1", pausedId)

        composeRule.onNodeWithTag("transfer_action_dl_p1").performScrollTo().performClick()
        assertEquals("dl_p1", resumedId)

        composeRule.onNodeWithTag("transfer_action_up_u2").performScrollTo().performClick()
        assertEquals("up_u2", cancelledId)

        composeRule.onNodeWithTag("transfer_action_up_f1").performScrollTo().performClick()
        assertEquals("up_f1", retriedId)

        composeRule.onNodeWithTag("transfers_pause_all_button").performClick()
        assertEquals(1, pauseAllCount)

        composeRule.onNodeWithTag("transfers_back_button").performClick()
        assertEquals(1, backCount)

        // Tabs filter cleanly
        composeRule.onNodeWithTag("transfers_tab_uploads").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Goa_trip_4K.mp4").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Semester_notes.zip").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("transfers_tab_downloads").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Semester_notes.zip").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Goa_trip_4K.mp4").fetchSemanticsNodes().isEmpty())
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun threeBarMenu_showsTransfersAboveStarredAndNowhereElseOnHome() {
        var openedTransfers = 0
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
                HomeScreen(
                    allFiles = emptyList(),
                    folders = emptyList(),
                    user = TelegramUserInfo(1L, "Kazi", "Junaed", "junaed", "+1"),
                    selectedChannelTitle = "TeleVault Storage",
                    isDarkTheme = true,
                    onOpenViewer = {},
                    onOpenTransfers = { openedTransfers++ }
                )
            }
        }
        composeRule.waitForIdle()

        // Not visible on Home, bottom bar, or top bar when menu is closed
        assertTrue(composeRule.onAllNodesWithText("Transfers").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("header_menu_button").performClick()
        composeRule.waitForIdle()

        val transfersNode = composeRule.onNodeWithTag("menu_transfers")
        val starredNode = composeRule.onNodeWithTag("menu_starred")
        transfersNode.assertIsDisplayed()
        starredNode.assertIsDisplayed()

        assertTrue(transfersNode.getBoundsInRoot().top < starredNode.getBoundsInRoot().top)

        transfersNode.performClick()
        assertEquals(1, openedTransfers)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun transfersScreen_showsCompact2x2StatsAndInitializingStateWithoutProgressBarOnSmallScreen() {
        val initRecord = TransferRecordEntity(
            transferId = "dl_init_1",
            fileInternalId = "init_1",
            fileName = "Lecture_Recording.mp4",
            mimeType = "video/mp4",
            direction = TransferDirection.DOWNLOAD.name,
            totalBytes = 120L * mb,
            transferredBytes = 0L,
            speedBytesPerSec = 0L,
            status = TransferStatus.INITIALIZING.name,
            updatedAt = 1_700_000_001_000L
        )
        val activeDownload = sampleRecords[1]
        val items = TransfersQueueMapper.buildItems(
            pendingUploads = emptyList(),
            transferRecords = listOf(activeDownload, initRecord)
        )
        assertEquals(2, items.size)
        val initItem = items.first { it.id == "dl_init_1" }
        assertEquals(TransferRowState.INITIALIZING, initItem.state)
        assertTrue(initItem.isInActiveSection)

        val summary = TransfersQueueMapper.computeSummary(items)
        assertEquals(2, summary.totalFiles)
        assertEquals(2, summary.activeCount)
        assertEquals(210L * mb, summary.totalBytes)
        assertEquals(38L * mb, summary.downloadedBytes)
        assertEquals(172L * mb, summary.remainingBytes)

        composeRule.setContent {
            TransfersQueueScreen(
                pendingUploads = emptyList(),
                transferRecords = listOf(activeDownload, initRecord),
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

        // Compact 2x2 summary grid items visible with short single-row labels
        val totalFilesNode = composeRule.onNodeWithTag("transfers_stat_total_files", useUnmergedTree = true)
        val totalSizeNode = composeRule.onNodeWithTag("transfers_stat_total_size", useUnmergedTree = true)
        val downloadedNode = composeRule.onNodeWithTag("transfers_stat_downloaded", useUnmergedTree = true)
        val remainingNode = composeRule.onNodeWithTag("transfers_stat_remaining", useUnmergedTree = true)
        totalFilesNode.assertIsDisplayed()
        totalSizeNode.assertIsDisplayed()
        downloadedNode.assertIsDisplayed()
        remainingNode.assertIsDisplayed()

        // Top row sits above bottom row cleanly on narrow w320dp screen
        assertTrue(totalFilesNode.getBoundsInRoot().bottom <= downloadedNode.getBoundsInRoot().top)
        assertTrue(totalSizeNode.getBoundsInRoot().bottom <= remainingNode.getBoundsInRoot().top)

        // INITIALIZING download appears under Active with compact Initializing status and NO progress bar
        composeRule.onNodeWithTag("transfers_lazy_list")
            .performScrollToNode(hasTestTag("transfer_row_dl_init_1"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transfer_row_dl_init_1").assertIsDisplayed()
        composeRule.onNodeWithText("Lecture_Recording.mp4").assertIsDisplayed()
        composeRule.onNodeWithText("Initializing · 120 MB").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("transfer_progress_dl_init_1").fetchSemanticsNodes().isEmpty())
    }
}
