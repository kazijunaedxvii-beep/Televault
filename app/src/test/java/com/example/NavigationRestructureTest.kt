package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderEntity
import com.example.gallery.DeviceMediaItem
import com.example.gallery.GalleryPermissionState
import com.example.gallery.HomeScreen
import com.example.gallery.UnifiedGalleryMerger
import com.example.telegram.TelegramUserInfo
import androidx.compose.runtime.CompositionLocalProvider
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.NeuNavDestination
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
@Config(sdk = [36], application = Application::class)
class NavigationRestructureTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleUser = TelegramUserInfo(
        id = 123L,
        firstName = "Kazi",
        lastName = "Junaed",
        username = "kazijunaed",
        phoneNumber = "+15551234567"
    )

    private val devicePhoto = DeviceMediaItem(
        uniqueKey = "img_101",
        mediaStoreId = 101L,
        contentUriString = "content://media/external/images/media/101",
        displayName = "IMG_20261220.jpg",
        mimeType = "image/jpeg",
        isVideo = false,
        dateTakenMs = 1_735_000_000_000L,
        dateModifiedSec = 1_735_000_000L,
        dateAddedSec = 1_735_000_000L,
        sortTimestampMs = 1_735_000_000_000L,
        durationMs = 0L,
        sizeBytes = 2_400_000L,
        width = 1200,
        height = 1600,
        bucketId = "cam",
        bucketName = "Camera",
        relativePath = "DCIM/Camera/"
    )

    private val deviceVideo = DeviceMediaItem(
        uniqueKey = "vid_102",
        mediaStoreId = 102L,
        contentUriString = "content://media/external/video/media/102",
        displayName = "VID_20261220.mp4",
        mimeType = "video/mp4",
        isVideo = true,
        dateTakenMs = 1_735_000_100_000L,
        dateModifiedSec = 1_735_000_100L,
        dateAddedSec = 1_735_000_100L,
        sortTimestampMs = 1_735_000_100_000L,
        durationMs = 14_000L,
        sizeBytes = 12_500_000L,
        width = 1920,
        height = 1080,
        bucketId = "cam",
        bucketName = "Camera",
        relativePath = "DCIM/Camera/"
    )

    private val cloudVideo = CloudFileEntity(
        internalId = "cloud-vid-1",
        telegramChannelId = -100123L,
        telegramMessageId = 900L,
        telegramFileId = 900,
        telegramRemoteFileId = "remote-vid-900",
        thumbnailFileId = null,
        originalFilename = "Trip_Drone.mp4",
        mimeType = "video/mp4",
        fileSize = 18_000_000L,
        sha256Hash = "hash-cloud-vid-1",
        uploadTimestamp = 1_735_000_200_000L,
        syncStatus = SyncStatus.SYNCED.name,
        durationSeconds = 22
    )

    private val docFile = CloudFileEntity(
        internalId = "doc-1",
        telegramChannelId = -100123L,
        telegramMessageId = 901L,
        telegramFileId = 901,
        telegramRemoteFileId = "remote-doc-901",
        thumbnailFileId = null,
        originalFilename = "Notes.pdf",
        mimeType = "application/pdf",
        fileSize = 512_000L,
        sha256Hash = "hash-doc-1",
        uploadTimestamp = 1_735_000_300_000L,
        syncStatus = SyncStatus.SYNCED.name
    )

    private val musicFile = CloudFileEntity(
        internalId = "audio-1",
        telegramChannelId = -100123L,
        telegramMessageId = 902L,
        telegramFileId = 902,
        telegramRemoteFileId = "remote-audio-902",
        thumbnailFileId = null,
        originalFilename = "Track.mp3",
        mimeType = "audio/mpeg",
        fileSize = 3_200_000L,
        sha256Hash = "hash-audio-1",
        uploadTimestamp = 1_735_000_400_000L,
        syncStatus = SyncStatus.SYNCED.name
    )

    private val miscFile = CloudFileEntity(
        internalId = "zip-1",
        telegramChannelId = -100123L,
        telegramMessageId = 903L,
        telegramFileId = 903,
        telegramRemoteFileId = "remote-zip-903",
        thumbnailFileId = null,
        originalFilename = "Backup.zip",
        mimeType = "application/zip",
        fileSize = 4_000_000L,
        sha256Hash = "hash-zip-1",
        uploadTimestamp = 1_735_000_500_000L,
        syncStatus = SyncStatus.SYNCED.name
    )

    @Test
    fun bottomNavDestinations_haveExactGalleryFilesMusicOverviewOrder() {
        assertEquals(
            listOf("Gallery", "Files", "Music", "Overview"),
            NeuNavDestination.entries.map { it.label }
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun homeScreen_opensDirectlyIntoGalleryWithPhotosAndVideos_andSwitchesCleanlyAcrossFiveSlotBar() {
        val deviceItems = listOf(devicePhoto, deviceVideo)
        val cloudFiles = listOf(cloudVideo, docFile, musicFile, miscFile)
        val unified = UnifiedGalleryMerger.merge(
            deviceItems = deviceItems,
            cloudFiles = cloudFiles,
            trackedFiles = emptyList()
        )
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)

        var openedDeviceKey: String? = null
        var openedCloudId: String? = null
        var openedFilesCount = 0
        var openedMusicCount = 0
        var openedUploadCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                    HomeScreen(
                        allFiles = cloudFiles,
                        folders = listOf(VirtualFolderEntity("f1", "Docs", null, 1L)),
                        user = sampleUser,
                        selectedChannelTitle = "TeleVault Cloud",
                        onOpenViewer = {},
                        onOpenCloudPhotoViewer = { openedCloudId = it },
                        onOpenDeviceViewer = { item, _ -> openedDeviceKey = item.uniqueKey },
                        onOpenMyFiles = { openedFilesCount++ },
                        onOpenMusicPlayer = { openedMusicCount++ },
                        onOpenUploadSheet = { openedUploadCount++ },
                        deviceMediaItems = deviceItems,
                        galleryPermissionState = GalleryPermissionState.FULL_GRANTED,
                        unifiedGalleryItems = unified,
                        unifiedGalleryTimeline = timeline
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Default opening screen MUST be Gallery with the new 5-slot bottom bar
        composeRule.onNodeWithTag("bottom_nav_gallery").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_files").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_upload").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_music").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_overview").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("bottom_nav_others").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("bottom_nav_home").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("bottom_nav_photos").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("bottom_nav_videos").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("home_dashboard_root").fetchSemanticsNodes().isEmpty())

        // Gallery renders both photos and videos together in the same grid
        composeRule.onNodeWithTag("device_gallery_grid").assertIsDisplayed()
        val photoTileKey = unified.first { !it.isVideo }.stableKey
        val deviceVideoTileKey = unified.first { it.isVideo && it.deviceItem != null }.stableKey
        val cloudVideoTileKey = unified.first { it.isVideo && it.cloudFile != null }.stableKey

        composeRule.onNodeWithTag("gallery_tile_$photoTileKey").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_tile_$deviceVideoTileKey").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_tile_$cloudVideoTileKey").assertIsDisplayed()

        // Opening device video & cloud video from Gallery dispatches properly
        composeRule.onNodeWithTag("gallery_tile_$deviceVideoTileKey").performClick()
        assertEquals(deviceVideo.uniqueKey, openedDeviceKey)
        composeRule.onNodeWithTag("gallery_tile_$cloudVideoTileKey").performClick()
        assertEquals(cloudVideo.internalId, openedCloudId)

        // Ensure bottom nav order visually left -> right: Gallery < Files < Upload < Music < Overview
        val galleryLeft = composeRule.onNodeWithTag("bottom_nav_gallery").getBoundsInRoot().left
        val filesLeft = composeRule.onNodeWithTag("bottom_nav_files").getBoundsInRoot().left
        val uploadLeft = composeRule.onNodeWithTag("bottom_nav_upload").getBoundsInRoot().left
        val musicLeft = composeRule.onNodeWithTag("bottom_nav_music").getBoundsInRoot().left
        val overviewLeft = composeRule.onNodeWithTag("bottom_nav_overview").getBoundsInRoot().left
        assertTrue(galleryLeft < filesLeft && filesLeft < uploadLeft && uploadLeft < musicLeft && musicLeft < overviewLeft)

        // 2. Files and Music dispatch to their handlers
        composeRule.onNodeWithTag("bottom_nav_files").performClick()
        composeRule.onNodeWithTag("bottom_nav_music").performClick()
        assertEquals(1, openedFilesCount)
        assertEquals(1, openedMusicCount)

        // 3. Navigate to Overview (My Files section removed; donut & tools preserved)
        composeRule.onNodeWithTag("bottom_nav_overview").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_dashboard_root").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("home_card_my_files").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("My Files").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("overview_donut_total_size").assertIsDisplayed()
        composeRule.onNodeWithTag("overview_donut_file_count").assertIsDisplayed()
        composeRule.onNodeWithTag("home_tile_vault").assertIsDisplayed()
        composeRule.onNodeWithTag("home_tile_duplicates").assertIsDisplayed()
        composeRule.onNodeWithTag("home_auto_backup_row").assertIsDisplayed()
        composeRule.onNodeWithTag("home_backup_folders_row").assertIsDisplayed()

        // 4. Return to Gallery cleanly
        composeRule.onNodeWithTag("bottom_nav_gallery").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("device_gallery_grid").assertIsDisplayed()

        // 5. Center Upload button opens the upload menu popup
        composeRule.onNodeWithTag("bottom_nav_upload").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("upload_files_action").assertIsDisplayed()
    }
}
