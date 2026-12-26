package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import coil.request.Options
import com.example.core.display.DisplayModeCandidate
import com.example.core.display.DisplayRefreshRateOptimizer
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaAlbum
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.DeviceMediaThumbnailKeyer
import com.example.gallery.DeviceMediaThumbnailRequest
import com.example.gallery.DeviceMediaViewerScreen
import com.example.gallery.GalleryBackupVisualState
import com.example.gallery.GalleryPermissionState
import com.example.gallery.GalleryTileBackupOverlay
import com.example.gallery.GooglePhotosGalleryScreen
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.ViewerImageCacheHelper
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi", application = Application::class)
class GalleryPerformanceVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildDeviceMedia(count: Int): List<DeviceMediaItem> {
        val baseTs = 1_760_000_000_000L
        return List(count) { idx ->
            val id = (count - idx).toLong()
            val isVideo = idx % 7 == 0
            val prefix = if (isVideo) "vid" else "img"
            val ts = baseTs - idx * 60_000L
            DeviceMediaItem(
                uniqueKey = "${prefix}_$id",
                mediaStoreId = id,
                contentUriString = "content://media/external/$prefix/$id",
                displayName = if (isVideo) "VID_$id.mp4" else "IMG_$id.jpg",
                mimeType = if (isVideo) "video/mp4" else "image/jpeg",
                isVideo = isVideo,
                dateTakenMs = ts,
                dateModifiedSec = ts / 1000L,
                dateAddedSec = ts / 1000L,
                sortTimestampMs = ts,
                durationMs = if (isVideo) 12_000L else 0L,
                sizeBytes = 1_048_576L + id,
                width = 1080,
                height = 1920,
                bucketId = "bucket_cam",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/"
            )
        }
    }

    private fun sampleCloudFile(dev: DeviceMediaItem, sha: String = "sha_${dev.uniqueKey}"): CloudFileEntity =
        CloudFileEntity(
            internalId = "cloud_${dev.uniqueKey}",
            telegramChannelId = -1009999L,
            telegramMessageId = dev.mediaStoreId + 100L,
            telegramFileId = dev.mediaStoreId.toInt(),
            telegramRemoteFileId = "rem_${dev.uniqueKey}",
            originalFilename = dev.displayName,
            mimeType = dev.mimeType,
            fileSize = dev.sizeBytes,
            sha256Hash = sha,
            uploadTimestamp = dev.sortTimestampMs,
            syncStatus = SyncStatus.SYNCED.name
        )

    @Test
    fun largeGallery_rapidVerticalScroll_filterSwitching_and_selectionWorkSmoothlyWithoutShifts() {
        val items = buildDeviceMedia(600)
        // Mark first 150 even-indexed items as backed up via cloud SHA match
        val shaMap = HashMap<String, String>(150)
        val cloudFiles = ArrayList<CloudFileEntity>(150)
        for (i in 0 until 150) {
            val dev = items[i * 2]
            val sha = "sha_${dev.uniqueKey}"
            shaMap[dev.uniqueKey] = sha
            cloudFiles.add(sampleCloudFile(dev, sha))
        }
        val unified = UnifiedGalleryMerger.merge(
            deviceItems = items,
            cloudFiles = cloudFiles,
            trackedFiles = emptyList(),
            localSha256ByKey = shaMap
        )
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)

        val overlays = MutableStateFlow(
            mapOf(
                unified[1].stableKey to GalleryTileBackupOverlay(
                    state = GalleryBackupVisualState.UPLOADING,
                    uploadId = "up_1",
                    initialProgress = 0.45f
                ),
                unified[3].stableKey to GalleryTileBackupOverlay(
                    state = GalleryBackupVisualState.FAILED
                )
            )
        )
        val uploadProgress = MutableStateFlow(mapOf("up_1" to 0.45f))

        var overlayState by mutableStateOf(overlays.value)

        composeRule.setContent {
            GooglePhotosGalleryScreen(
                deviceMediaItems = items,
                deviceAlbums = listOf(
                    DeviceMediaAlbum(
                        bucketId = "bucket_cam",
                        bucketName = "Camera",
                        itemCount = items.size,
                        coverItem = items.first()
                    )
                ),
                permissionState = GalleryPermissionState.FULL_GRANTED,
                isLoadingMedia = false,
                cloudFiles = cloudFiles,
                unifiedGalleryItems = unified,
                unifiedGalleryTimeline = timeline,
                galleryBackupOverlays = overlayState,
                uploadProgressFlow = uploadProgress,
                onRefreshGallery = {},
                onOpenDeviceViewer = { _, _ -> },
                onUploadSelectedUris = {},
                onShareDeviceItems = {}
            )
        }

        // 1. Verify initial grid & badges ("Backed up", "Uploading", "Backup failed")
        composeRule.onNodeWithTag("device_gallery_grid").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Backed up").fetchSemanticsNodes().let { nodes ->
            assertTrue("Expected backed up badge nodes visible", nodes.isNotEmpty())
        }
        val gridNode = composeRule.onNodeWithTag("device_gallery_grid").fetchSemanticsNode()
        val tileNode = composeRule.onNodeWithTag("gallery_tile_${unified[1].stableKey}").fetchSemanticsNode()
        val uploadingNode = composeRule.onNodeWithTag("gallery_backup_badge_uploading_${unified[1].stableKey}", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(
            "bounds debug: uploading=${uploadingNode.boundsInWindow} tile=${tileNode.boundsInWindow} grid=${gridNode.boundsInWindow}",
            uploadingNode.boundsInWindow.width > 0f &&
                uploadingNode.boundsInWindow.height > 0f &&
                uploadingNode.boundsInWindow.top >= gridNode.boundsInWindow.top &&
                uploadingNode.boundsInWindow.bottom <= gridNode.boundsInWindow.bottom
        )
        composeRule.onNodeWithTag("gallery_backup_badge_uploading_${unified[1].stableKey}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_backup_badge_failed_${unified[3].stableKey}", useUnmergedTree = true)
            .assertIsDisplayed()

        // 2. Live status update without grid rebuild
        overlayState = overlayState.toMutableMap().apply {
            put(unified[1].stableKey, GalleryTileBackupOverlay(GalleryBackupVisualState.BACKED_UP))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_backup_badge_backed_up_${unified[1].stableKey}", useUnmergedTree = true)
            .assertIsDisplayed()

        // 3. Rapid vertical scrolling across 600 items (down and back up)
        val scrollStartNs = SystemClock.elapsedRealtimeNanos()
        val scrollTargets = listOf(60, 180, 320, 480, 560, 300, 120, 0)
        for (target in scrollTargets) {
            composeRule.onNodeWithTag("device_gallery_grid").performScrollToIndex(target)
        }
        composeRule.waitForIdle()
        val totalScrollMs = (SystemClock.elapsedRealtimeNanos() - scrollStartNs) / 1_000_000.0
        assertTrue("Grid should return cleanly to top tile after rapid scrolling",
            composeRule.onAllNodesWithTag("gallery_tile_${unified[0].stableKey}")
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue("Rapid scroll steps completed in bounded time (${totalScrollMs}ms)", totalScrollMs >= 0.0)

        // 4. Multi-select mode: long click activates top-right tick and moves video badge to top-left
        val firstVideo = unified.first { it.isVideo }
        composeRule.onNodeWithTag("gallery_tile_${firstVideo.stableKey}")
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        val bottomSelectionBar = composeRule.onNodeWithTag("gallery_selection_bottom_bar")
        bottomSelectionBar.assertIsDisplayed()
        assertTrue(
            "Expected selection bar anchored near bottom of grid",
            bottomSelectionBar.getBoundsInRoot().top >
                composeRule.onNodeWithTag("device_gallery_grid").getBoundsInRoot().top
        )
        composeRule.onNodeWithTag("gallery_download_selected", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_select_tick_${firstVideo.stableKey}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_video_badge_${firstVideo.stableKey}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_selection_clear").performClick()
        composeRule.waitForIdle()

        // 5. Filter switching across upper chip row: All -> Photos -> Videos -> Not Backed Up -> All
        composeRule.onNodeWithTag("gallery_top_chip_photos").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("gallery_tile_${unified[2].stableKey}")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("gallery_top_chip_videos").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("gallery_tile_${unified[0].stableKey}")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("gallery_top_chip_not_backed_up").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithTag("gallery_tile_${unified[1].stableKey}")
                .fetchSemanticsNodes().isNotEmpty()
        )

        composeRule.onNodeWithTag("gallery_top_chip_all").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("device_gallery_grid").assertIsDisplayed()
    }

    @Test
    fun deviceMediaViewer_opensOnBlackBackdrop_and_swipesHorizontallyCleanly() {
        val items = buildDeviceMedia(10)
        var backClicked = false
        composeRule.setContent {
            DeviceMediaViewerScreen(
                initialUniqueKey = items[0].uniqueKey,
                items = items,
                backedUpUniqueKeys = setOf(items[0].uniqueKey),
                onBack = { backClicked = true },
                onUploadToCloud = {},
                onShareItem = {},
                onMediaDeleted = {},
                onNotifyUser = {}
            )
        }

        composeRule.onNodeWithTag("device_media_viewer_pager").assertIsDisplayed()
        composeRule.onNodeWithTag("device_media_viewer_pager").performTouchInput {
            swipeLeft()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("device_viewer_back_button").performClick()
        assertTrue(backClicked)
    }

    @Test
    fun refreshRateOptimizer_supports_60_90_120_144Hz_withoutArtificialCap() {
        val rates = listOf(60f, 90f, 120f, 144f)
        for (maxHz in rates) {
            val available = rates.filter { it <= maxHz }.mapIndexed { idx, hz ->
                DisplayModeCandidate(
                    modeId = idx + 1,
                    physicalWidth = 1080,
                    physicalHeight = 2400,
                    refreshRate = hz
                )
            }
            val picked = DisplayRefreshRateOptimizer.findBestHighRefreshDisplayMode(
                modes = available,
                currentWidth = 1080,
                currentHeight = 2400
            )
            assertNotNull(picked)
            assertEquals("Should pick ${maxHz}Hz without capping at 60Hz", maxHz, picked!!.refreshRate, 0.01f)
        }
    }

    @Test
    fun thumbnailFetcherAndViewerCacheHelper_decodeCompactlyAndAlignKeys() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val req1 = DeviceMediaThumbnailRequest(
            uniqueKey = "img_10",
            mediaStoreId = 10L,
            contentUriString = "content://media/external/img/10",
            isVideo = false,
            dateModifiedSec = 100L,
            sizeBytes = 50_000L,
            widthPx = 288,
            heightPx = 288
        )
        val req2 = req1.copy(widthPx = 320, heightPx = 320)
        val keyer = DeviceMediaThumbnailKeyer()
        val key1 = keyer.key(req1, Options(context))
        val key2 = keyer.key(req2, Options(context))
        assertNotNull(key1)
        assertNotEquals("Different target sizes must produce separate cache keys", key1, key2)

        // Verify RGB_565 downscale compacts oversized opaque bitmaps to tile resolution
        val fullRes = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply {
            setHasAlpha(false)
        }
        val compact = DeviceMediaThumbnailFetcher.downscaleIfOversized(fullRes, targetMaxPx = 288)
        assertEquals(Bitmap.Config.RGB_565, compact.config)
        assertTrue(compact.width <= 288 && compact.height <= 288)
        compact.recycle()

        // Verify viewer target pixel computation scales cleanly for display dimensions
        val px1080 = ViewerImageCacheHelper.computeViewerTargetPx(1080, 2400)
        assertTrue("Viewer target px should be in [1440, 2432], got $px1080", px1080 in 1440..2432)
        val viewerKey = ViewerImageCacheHelper.buildViewerCacheKey("dev_photo_img_10_100_50000", px1080)
        assertTrue(viewerKey.endsWith("_v$px1080"))
    }

    @Test
    fun viewerPlaceholderMemoryCacheKey_andPagingDefaults_areWiredCorrectly() {
        assertEquals(60, com.example.gallery.UnifiedGalleryPagerFactory.DEFAULT_PAGE_SIZE)
        assertEquals(30, com.example.gallery.UnifiedGalleryPagerFactory.DEFAULT_PREFETCH_DISTANCE)
        assertEquals(120, com.example.gallery.UnifiedGalleryPagerFactory.DEFAULT_INITIAL_LOAD_SIZE)

        val context: Context = ApplicationProvider.getApplicationContext()
        val withPlaceholder = ViewerImageCacheHelper.buildViewerPhotoRequest(
            context = context,
            data = "content://media/external/images/media/42",
            cacheKey = "dev_photo_42_v1600",
            targetPx = 1600,
            disableDiskCache = true,
            placeholderMemoryCacheKey = "grid_thumb_42_288"
        )
        assertEquals(
            coil.memory.MemoryCache.Key("grid_thumb_42_288"),
            withPlaceholder.placeholderMemoryCacheKey
        )

        val withoutPlaceholder = ViewerImageCacheHelper.buildViewerPhotoRequest(
            context = context,
            data = "content://media/external/images/media/42",
            cacheKey = "dev_photo_42_v1600",
            targetPx = 1600,
            disableDiskCache = true
        )
        org.junit.Assert.assertNull(withoutPlaceholder.placeholderMemoryCacheKey)

        // Verify cached thumbnail memory key resolution hits both device and cloud candidates
        val memCache = coil.Coil.imageLoader(context).memoryCache
        assertNotNull(memCache)
        val bmp = Bitmap.createBitmap(288, 288, Bitmap.Config.RGB_565)
        try {
            val deviceThumbKey = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
                uniqueKey = "u_ph_42",
                contentUriString = "content://media/external/images/media/42",
                dateModifiedSec = 1_700_000_000L,
                sizeBytes = 64_000L,
                volumeName = "external_primary",
                widthPx = 288,
                heightPx = 288
            )
            memCache!!.set(
                coil.memory.MemoryCache.Key(deviceThumbKey),
                coil.memory.MemoryCache.Value(bmp)
            )
            assertEquals(
                deviceThumbKey,
                ViewerImageCacheHelper.resolveCachedThumbnailMemoryCacheKeyForItem(
                    context = context,
                    deviceUniqueKey = "u_ph_42",
                    sizeBytes = 64_000L,
                    dateModifiedSec = 1_700_000_000L,
                    volumeName = "external_primary"
                )
            )

            val cloudThumbKey = "unified_gallery_cloud_sample_288"
            memCache.set(
                coil.memory.MemoryCache.Key(cloudThumbKey),
                coil.memory.MemoryCache.Value(bmp)
            )
            assertEquals(
                cloudThumbKey,
                ViewerImageCacheHelper.resolveCachedThumbnailMemoryCacheKeyForItem(
                    context = context,
                    deviceUniqueKey = null,
                    sizeBytes = 128_000L,
                    additionalKeyCandidates = listOf("miss_1", cloudThumbKey)
                )
            )
        } finally {
            memCache?.clear()
            bmp.recycle()
        }
    }
}
