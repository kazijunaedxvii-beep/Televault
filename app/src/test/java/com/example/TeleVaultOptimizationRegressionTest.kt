package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.gallery.DeviceMediaAlbum
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.GalleryPermissionState
import com.example.gallery.GooglePhotosGalleryScreen
import com.example.gallery.MediaStoreUriResolver
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.player.VideoAspectRatioMode
import com.example.player.VideoPlayerOverlay
import com.example.storage.DeletedMediaTombstoneStore
import com.example.viewer.VideoDetailedMetadata
import com.example.viewer.VideoMetadataExtractor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi", application = Application::class)
class TeleVaultOptimizationRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DeletedMediaTombstoneStore(context).clearAll()
        File(context.filesDir, "device_media_snapshot_v1.json").delete()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
        DeletedMediaTombstoneStore(context).clearAll()
        File(context.filesDir, "device_media_snapshot_v1.json").delete()
        ImageDecodingAndSwipeViewerTest.FakeRecoveryProvider.rows = emptyList()
        ImageDecodingAndSwipeViewerTest.FakeRecoveryProvider.backingFile = null
    }

    @Test
    fun videoMetadataExtractor_extractsRealFields_andFallsBackToUnavailable() = runBlocking {
        assertEquals("MP4", VideoMetadataExtractor.formatContainerFormat("video/mp4", "clip.mp4"))
        assertEquals("MKV", VideoMetadataExtractor.formatContainerFormat(null, "movie.mkv"))
        assertEquals(VideoDetailedMetadata.UNAVAILABLE, VideoMetadataExtractor.formatContainerFormat(null, null))
        assertEquals("H.264 (AVC)", VideoMetadataExtractor.formatCodecLabel("avc1.640028", null, isAudio = false))
        assertEquals("AAC", VideoMetadataExtractor.formatCodecLabel("mp4a.40.2", null, isAudio = true))
        assertEquals(VideoDetailedMetadata.UNAVAILABLE, VideoMetadataExtractor.formatCodecLabel(null, null, isAudio = true))

        val fakeVideoFile = File.createTempFile("sample_clip_", ".mp4", context.cacheDir).also {
            tempFiles.add(it)
            it.writeBytes(ByteArray(2048) { 0x1A })
        }
        fakeVideoFile.setLastModified(1_760_100_000_000L)

        val entity = MediaItemEntity(
            id = "dev_vid_1",
            deviceUniqueKey = "vid_1",
            localUri = Uri.fromFile(fakeVideoFile).toString(),
            displayName = "Sunset_Drive.mp4",
            mimeType = "video/mp4",
            type = MediaItemType.VIDEO.name,
            size = 2048L,
            width = 1920,
            height = 1080,
            durationMs = 95_000L,
            dateTaken = 0L,
            dateModifiedSec = 1_760_100_000L,
            bucketName = "Camera"
        )

        val meta = VideoMetadataExtractor.extract(
            context = context,
            uri = Uri.fromFile(fakeVideoFile),
            mediaItem = entity
        )

        assertEquals("Sunset_Drive.mp4", meta.filename)
        assertEquals("MP4", meta.fileFormat)
        assertEquals("2 KB", meta.fileSize)
        assertEquals("1920 × 1080 px", meta.resolution)
        assertEquals("1:35", meta.duration)
        assertEquals(VideoDetailedMetadata.UNAVAILABLE, meta.frameRate)
        assertEquals(VideoDetailedMetadata.UNAVAILABLE, meta.videoCodec)
        assertEquals(VideoDetailedMetadata.UNAVAILABLE, meta.audioCodec)
        assertEquals(VideoDetailedMetadata.UNAVAILABLE, meta.creationDate)
        assertTrue(meta.lastModifiedDate != VideoDetailedMetadata.UNAVAILABLE)
        assertEquals(fakeVideoFile.absolutePath, meta.storageLocation)
    }

    @Test
    fun videoPlayerOverlay_opensAndClosesVideoDetailsSheetWithoutDisruptingControls() {
        var showDetails by mutableStateOf(false)
        val details = VideoDetailedMetadata(
            filename = "Beach_4K.mp4",
            fileFormat = "MP4",
            fileSize = "48.2 MB",
            resolution = "3840 × 2160 px",
            duration = "02:14",
            frameRate = "60 fps",
            videoCodec = "H.265 (HEVC)",
            audioCodec = "AAC",
            creationDate = VideoDetailedMetadata.UNAVAILABLE,
            lastModifiedDate = "Oct 10, 2025 at 4:20 PM",
            storageLocation = "/storage/emulated/0/DCIM/Camera/Beach_4K.mp4"
        )

        composeRule.setContent {
            VideoPlayerOverlay(
                title = "Beach_4K.mp4",
                isPlaying = true,
                isBuffering = false,
                isDownloading = false,
                downloadProgress = null,
                downloadLabel = null,
                errorMessage = null,
                positionMs = 15_000L,
                durationMs = 134_000L,
                bufferedPositionMs = 45_000L,
                controlsVisible = true,
                isLocked = false,
                isLooping = false,
                isBackgroundAudioEnabled = false,
                playbackSpeed = 1f,
                aspectRatioMode = VideoAspectRatioMode.FIT,
                supportsPip = true,
                isInPipMode = false,
                doubleTapDeltaSeconds = null,
                doubleTapIsForward = true,
                statusToast = null,
                onBack = {},
                onToggleControls = {},
                onDoubleTapSeek = {},
                onTogglePlayPause = {},
                onSeekByMs = {},
                onSeekToMs = {},
                onToggleLock = {},
                onTogglePip = {},
                onToggleRotation = {},
                onCycleAspectRatio = {},
                onSelectSpeed = {},
                onToggleLoop = {},
                onToggleBackgroundAudio = {},
                onRetry = {},
                showDetailsSheet = showDetails,
                detailsMetadata = details,
                isLoadingDetails = false,
                onOpenDetails = { showDetails = true },
                onDismissDetails = { showDetails = false }
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player_details_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player_details_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Video Details").assertIsDisplayed()
        composeRule.onNodeWithText("3840 × 2160 px").assertIsDisplayed()
        composeRule.onNodeWithText("60 fps").assertIsDisplayed()
        composeRule.onNodeWithText("H.265 (HEVC)").assertIsDisplayed()
        composeRule.onNodeWithText(VideoDetailedMetadata.UNAVAILABLE).assertIsDisplayed()

        composeRule.onNodeWithTag("player_details_close_button").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("player_details_sheet").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun deviceMediaRepository_tombstonesPreventResurrection_and_snapshotHydratesOnColdStart() = runBlocking {
        val app = context as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)

        val dummyJpg = File.createTempFile("repo_tomb_", ".jpg", context.cacheDir).also { tempFiles.add(it) }
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        FileOutputStream(dummyJpg).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()

        ImageDecodingAndSwipeViewerTest.FakeRecoveryProvider.backingFile = dummyJpg
        ImageDecodingAndSwipeViewerTest.FakeRecoveryProvider.rows = listOf(
            MediaStoreRecoveryAndViewerTest.FakeMediaRow(
                id = 1L,
                displayName = "DeleteMe.jpg",
                mimeType = "image/jpeg",
                size = dummyJpg.length(),
                dateTakenMs = 1_760_000_000_000L,
                dateModifiedSec = 1_760_000_000L,
                dateAddedSec = 1_760_000_000L,
                width = 100,
                height = 100,
                bucketId = "cam",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/"
            ),
            MediaStoreRecoveryAndViewerTest.FakeMediaRow(
                id = 2L,
                displayName = "KeepMe.jpg",
                mimeType = "image/jpeg",
                size = dummyJpg.length(),
                dateTakenMs = 1_760_000_010_000L,
                dateModifiedSec = 1_760_000_010L,
                dateAddedSec = 1_760_000_010L,
                width = 100,
                height = 100,
                bucketId = "cam",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/"
            )
        )
        Robolectric.buildContentProvider(ImageDecodingAndSwipeViewerTest.FakeRecoveryProvider::class.java)
            .create(MediaStore.AUTHORITY)

        val tombstoneStore = DeletedMediaTombstoneStore(context)
        val resolver = MediaStoreUriResolver(context)
        val repo1 = DeviceMediaRepository(context, resolver, tombstoneStore)
        repo1.refresh()
        assertEquals(listOf("img_2", "img_1"), repo1.mediaItems.value.map { it.uniqueKey })

        // Wait briefly for snapshot save triggered by refreshInternal()
        val snapshotFile = File(context.filesDir, "device_media_snapshot_v1.json")
        repeat(20) {
            if (snapshotFile.exists()) return@repeat
            delay(25)
        }
        assertTrue("Expected device media snapshot file to be persisted", snapshotFile.exists())

        // Optimistically delete img_1 while FakeRecoveryProvider STILL contains id=1 (MediaStore lag)
        repo1.optimisticallyDeleteItems(listOf("img_1"))
        assertEquals(listOf("img_2"), repo1.mediaItems.value.map { it.uniqueKey })
        assertTrue(tombstoneStore.isDeviceDeleted("img_1"))

        // Subsequent MediaStore refresh must NOT resurrect img_1 while tombstoned
        repo1.refresh()
        assertEquals(listOf("img_2"), repo1.mediaItems.value.map { it.uniqueKey })

        // Simulate cold restart with a fresh DeviceMediaRepository + fresh TombstoneStore
        val coldTombstones = DeletedMediaTombstoneStore(context)
        val coldRepo = DeviceMediaRepository(context, resolver, coldTombstones)
        repeat(20) {
            if (coldRepo.mediaItems.value.isNotEmpty()) return@repeat
            delay(25)
        }
        assertEquals(
            "Cold start snapshot hydration should immediately restore img_2 without img_1",
            listOf("img_2"),
            coldRepo.mediaItems.value.map { it.uniqueKey }
        )

        // Rollback removes tombstone cleanly
        coldRepo.rollbackDeletedItems(listOf("img_1"))
        assertFalse(coldTombstones.isDeviceDeleted("img_1"))
    }

    @Test
    fun galleryBottomSelectionToolbar_invokesDownloadCallbackAndSitsAtBottom() {
        val sampleItems = List(6) { idx ->
            val id = (100 + idx).toLong()
            DeviceMediaItem(
                uniqueKey = "img_$id",
                mediaStoreId = id,
                contentUriString = "content://media/external/img/$id",
                displayName = "Photo_$id.jpg",
                mimeType = "image/jpeg",
                isVideo = false,
                dateTakenMs = 1_760_000_000_000L - idx * 5_000L,
                dateModifiedSec = 1_760_000_000L,
                dateAddedSec = 1_760_000_000L,
                sortTimestampMs = 1_760_000_000_000L - idx * 5_000L,
                durationMs = 0L,
                sizeBytes = 1024L * 512L,
                width = 1080,
                height = 1920,
                bucketId = "cam",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/"
            )
        }
        val unified = UnifiedGalleryMerger.merge(sampleItems, emptyList(), emptyList())
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)
        val downloadedBatches = mutableListOf<List<UnifiedGalleryItem>>()
        val selectionStates = mutableListOf<Boolean>()

        composeRule.setContent {
            GooglePhotosGalleryScreen(
                deviceMediaItems = sampleItems,
                deviceAlbums = listOf(DeviceMediaAlbum("cam", "Camera", sampleItems.size, sampleItems.first())),
                permissionState = GalleryPermissionState.FULL_GRANTED,
                isLoadingMedia = false,
                unifiedGalleryItems = unified,
                unifiedGalleryTimeline = timeline,
                onRefreshGallery = {},
                onOpenDeviceViewer = { _, _ -> },
                onUploadSelectedUris = {},
                onShareDeviceItems = {},
                onDownloadSelectedItems = { downloadedBatches += it },
                onSelectionModeChanged = { selectionStates += it }
            )
        }
        composeRule.waitForIdle()

        val firstKey = unified.first().stableKey
        composeRule.onNodeWithTag("gallery_tile_$firstKey").performTouchInput { longClick() }
        composeRule.waitForIdle()

        val bar = composeRule.onNodeWithTag("gallery_selection_bottom_bar")
        val grid = composeRule.onNodeWithTag("device_gallery_grid")
        bar.assertIsDisplayed()
        assertTrue("Selection mode callback should notify true", selectionStates.lastOrNull() == true)
        assertTrue(
            "Bottom selection toolbar should sit in the lower region of the screen",
            bar.getBoundsInRoot().top.value > grid.getBoundsInRoot().top.value + 100f
        )

        composeRule.onNodeWithTag("gallery_download_selected", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        assertEquals(1, downloadedBatches.size)
        assertEquals(firstKey, downloadedBatches.single().single().stableKey)
    }
}
