package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.backup.DeviceDuplicateGroup
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateScanPhase
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.DeviceDuplicateSourceType
import com.example.backup.PerceptualImageHasher
import com.example.backup.SimilarPhotoGroup
import com.example.gallery.DuplicatesScreen
import com.example.gallery.MediaViewerMetadataHelper
import com.example.gallery.computeGalleryColumnCount
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class GalleryAuditFixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun packRgb(r: Int, g: Int, b: Int): Int {
        val rc = r.coerceIn(0, 255)
        val gc = g.coerceIn(0, 255)
        val bc = b.coerceIn(0, 255)
        return (0xFF shl 24) or (rc shl 16) or (gc shl 8) or bc
    }

    /** Generates a smooth scenic-like gradient + shapes image (sky, hills, bright sun). */
    private fun syntheticScene(
        width: Int,
        height: Int,
        brightnessShift: Int = 0,
        variantAlt: Boolean = false
    ): IntArray {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val ny = y.toFloat() / height
            for (x in 0 until width) {
                val nx = x.toFloat() / width
                val r: Double
                val g: Double
                val b: Double
                if (!variantAlt) {
                    val hill = 0.58 + 0.14 * sin(nx * 5.2) + 0.06 * cos(nx * 11.0)
                    val dxSun = nx - 0.72
                    val dySun = ny - 0.25
                    val sunDist = dxSun * dxSun + dySun * dySun
                    if (sunDist < 0.012) {
                        r = 250.0; g = 232.0; b = 135.0
                    } else if (ny < hill) {
                        r = 70.0 + ny * 90.0
                        g = 125.0 + ny * 70.0
                        b = 215.0 - ny * 40.0
                    } else {
                        r = 35.0 + (1.0 - nx) * 45.0
                        g = 110.0 + (1.0 - ny) * 60.0
                        b = 45.0
                    }
                } else {
                    // Completely different high-contrast diagonal stripe / checkerboard scene
                    val diag = ((nx * 8.0).toInt() + (ny * 8.0).toInt()) % 2 == 0
                    val ring = abs((nx - 0.25) * (nx - 0.25) + (ny - 0.75) * (ny - 0.75) - 0.09) < 0.03
                    if (ring) {
                        r = 240.0; g = 40.0; b = 160.0
                    } else if (diag) {
                        r = 25.0; g = 25.0; b = 30.0
                    } else {
                        r = 230.0; g = 225.0; b = 210.0
                    }
                }
                pixels[y * width + x] = packRgb(
                    (r + brightnessShift).toInt(),
                    (g + brightnessShift).toInt(),
                    (b + brightnessShift).toInt()
                )
            }
        }
        return pixels
    }

    private fun dupPhoto(
        key: String,
        size: Long,
        mtime: Long,
        width: Int,
        height: Int,
        folder: String = "Camera"
    ) = DeviceDuplicateItem(
        key = key,
        uriString = "content://media/external/images/media/$key",
        safTreeUri = null,
        sourceType = DeviceDuplicateSourceType.MEDIASTORE,
        displayName = "$key.jpg",
        folderName = folder,
        dateModifiedMs = mtime,
        sizeBytes = size,
        mimeType = "image/jpeg",
        width = width,
        height = height
    )

    @Test
    fun focalPinchTransform_anchorsArbitraryCentroidAndClampsBounds() {
        val w = 1000f
        val h = 2000f
        // Zoom in 2x centered near (300, 700) — offset from screen center (-200, -300)
        val (scale, ox, oy) = MediaViewerMetadataHelper.computeFocalPinchTransform(
            oldScale = 1f,
            oldOffsetX = 0f,
            oldOffsetY = 0f,
            zoomChange = 2f,
            panChangeX = 0f,
            panChangeY = 0f,
            centroidX = 300f,
            centroidY = 700f,
            containerWidth = w,
            containerHeight = h,
            imageWidth = 1000f,
            imageHeight = 2000f
        )
        assertEquals(2f, scale, 0.001f)
        // Expected shift: -c0 * (ratio - 1) = -(-200)*1 = +200, -(-300)*1 = +300
        assertEquals(200f, ox, 0.5f)
        assertEquals(300f, oy, 0.5f)

        // Clamp upper bound at 6x
        val (maxed, _, _) = MediaViewerMetadataHelper.computeFocalPinchTransform(
            oldScale = 4f,
            oldOffsetX = 0f,
            oldOffsetY = 0f,
            zoomChange = 5f,
            panChangeX = 0f,
            panChangeY = 0f,
            centroidX = 500f,
            centroidY = 1000f,
            containerWidth = w,
            containerHeight = h
        )
        assertEquals(6f, maxed, 0.001f)

        // Zoom out back to 1x resets pan cleanly to (0, 0)
        val (resetScale, rx, ry) = MediaViewerMetadataHelper.computeFocalPinchTransform(
            oldScale = 2f,
            oldOffsetX = 200f,
            oldOffsetY = 300f,
            zoomChange = 0.4f,
            panChangeX = 20f,
            panChangeY = -15f,
            centroidX = 500f,
            centroidY = 1000f,
            containerWidth = w,
            containerHeight = h
        )
        assertEquals(1f, resetScale, 0.001f)
        assertEquals(0f, rx, 0.001f)
        assertEquals(0f, ry, 0.001f)
    }

    @Test
    fun doubleTapAndClampPan_respectContentScaleFitRenderedBounds() {
        val cw = 1000f
        val ch = 2000f
        // Landscape photo (4000x2000) fitted inside portrait container -> 1000x500 rendered
        val (fitW, fitH) = MediaViewerMetadataHelper.computeFitImageSize(4000f, 2000f, cw, ch)
        assertEquals(1000f, fitW, 0.5f)
        assertEquals(500f, fitH, 0.5f)

        // At 2x zoom, rendered height is 500 * 2 = 1000 <= container height 2000 -> vertical pan must stay 0!
        val (dx, dy) = MediaViewerMetadataHelper.computeDoubleTapTargetOffset(
            tapX = 850f,
            tapY = 200f,
            targetScale = 2f,
            containerWidth = cw,
            containerHeight = ch,
            imageWidth = 4000f,
            imageHeight = 2000f
        )
        assertEquals(-350f, dx, 0.5f)
        assertEquals(0f, dy, 0.001f)

        // At 5x zoom, rendered height is 2500 -> maxY is (2500 - 2000)/2 = 250f
        val (_, clampedY) = MediaViewerMetadataHelper.clampPanOffset(
            offsetX = 0f,
            offsetY = 999f,
            scale = 5f,
            containerWidth = cw,
            containerHeight = ch,
            imageWidth = 4000f,
            imageHeight = 2000f
        )
        assertEquals(250f, clampedY, 0.5f)
    }

    @Test
    fun perceptualHasher_detectsIdenticalResizedAndExposureShifted_rejectsDistinctAndMismatch() {
        val original = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(128, 96), 128, 96)
        val resized = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(64, 48), 64, 48)
        val brighter = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(128, 96, brightnessShift = 35), 128, 96)
        val distinct = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(128, 96, variantAlt = true), 128, 96)
        val portrait = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(64, 128), 64, 128)

        assertNotNull(original)
        assertNotNull(resized)
        assertNotNull(brighter)
        assertNotNull(distinct)
        assertNotNull(portrait)

        val selfMatch = PerceptualImageHasher.compare(original!!, original)
        assertTrue(selfMatch.isSimilar)
        assertEquals(100, selfMatch.similarityPercent)

        val resizedMatch = PerceptualImageHasher.compare(original, resized!!)
        assertTrue("Resized copy should match perceptually: $resizedMatch", resizedMatch.isSimilar)

        val exposureMatch = PerceptualImageHasher.compare(original, brighter!!)
        assertTrue("Exposure-shifted copy should match perceptually: $exposureMatch", exposureMatch.isSimilar)

        val distinctMatch = PerceptualImageHasher.compare(original, distinct!!)
        assertFalse("Distinct scene must NOT match: $distinctMatch", distinctMatch.isSimilar)

        val aspectMatch = PerceptualImageHasher.compare(original, portrait!!)
        assertFalse("Portrait vs landscape must NOT match: $aspectMatch", aspectMatch.isSimilar)
    }

    @Test
    fun duplicateLogic_separatesExactAndSimilar_ordersBestFirst_andProtectsBothGroups() = runBlocking {
        val fpA = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(128, 96), 128, 96)!!
        val fpAResized = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(64, 48), 64, 48)!!
        val fpOther = PerceptualImageHasher.computeFingerprintFromPixels(syntheticScene(128, 96, variantAlt = true), 128, 96)!!

        val exactHigh = dupPhoto("exact_1", size = 3_000_000L, mtime = 100L, width = 4000, height = 3000)
        val exactCopy = dupPhoto("exact_2", size = 3_000_000L, mtime = 200L, width = 4000, height = 3000, folder = "Downloads")
        val similarSmaller = dupPhoto("sim_low", size = 400_000L, mtime = 300L, width = 1280, height = 960, folder = "WhatsApp")
        val unrelated = dupPhoto("other", size = 1_500_000L, mtime = 400L, width = 4000, height = 3000)

        val candidates = listOf(similarSmaller, exactCopy, exactHigh, unrelated)
        val exactGroups = DeviceDuplicateLogic.findExactDuplicatesFromCandidates(
            candidates = candidates,
            hashProvider = { item ->
                if (item.key.startsWith("exact_")) "sha_identical" else "sha_${item.key}"
            }
        )
        assertEquals(1, exactGroups.size)
        assertEquals(listOf("exact_1", "exact_2"), exactGroups.single().items.map { it.key })

        val similarGroups = DeviceDuplicateLogic.findSimilarPhotoGroupsFromCandidates(
            candidates = candidates,
            exactGroups = exactGroups,
            fingerprintProvider = { item ->
                when (item.key) {
                    "exact_1", "exact_2" -> fpA
                    "sim_low" -> fpAResized
                    else -> fpOther
                }
            }
        )
        // Secondary exact copy (exact_2) must NOT be duplicated into similarGroups
        assertEquals(1, similarGroups.size)
        assertEquals(listOf("exact_1", "sim_low"), similarGroups.single().items.map { it.key })

        // Default selection selects ONLY exact extras — NEVER similar photos
        val defaultSel = DeviceDuplicateLogic.defaultKeepOneSelectedKeys(exactGroups)
        assertEquals(setOf("exact_2"), defaultSel)
        assertFalse("sim_low" in defaultSel)

        // Bridge protection: exact_1 is in BOTH exactGroups and similarGroups.
        // If sim_low is selected and exact_2 is unselected, selecting exact_1 must be BLOCKED
        // so similarGroups retains at least 1 kept copy!
        val selWithSimLow = DeviceDuplicateLogic.toggleSelection(exactGroups, emptySet(), "sim_low", similarGroups)
        assertEquals(setOf("sim_low"), selWithSimLow)
        val blockedBridge = DeviceDuplicateLogic.toggleSelection(exactGroups, selWithSimLow, "exact_1", similarGroups)
        assertEquals(setOf("sim_low"), blockedBridge)

        // Deleting sim_low cleanly collapses similarGroups while preserving exactGroups
        val (remExact, remSim, remSel) = DeviceDuplicateLogic.removeDeletedKeysAll(
            exactGroups = exactGroups,
            similarGroups = similarGroups,
            selectedKeys = selWithSimLow,
            deletedKeys = setOf("sim_low")
        )
        assertEquals(1, remExact.size)
        assertTrue(remSim.isEmpty())
        assertTrue(remSel.isEmpty())
    }

    @Test
    fun galleryColumnCount_adaptsAcrossPhoneFoldableAndTabletWidths() {
        assertEquals(3, computeGalleryColumnCount(360.dp))
        assertEquals(3, computeGalleryColumnCount(420.dp))
        assertEquals(4, computeGalleryColumnCount(540.dp))
        assertEquals(5, computeGalleryColumnCount(800.dp))
        assertEquals(6, computeGalleryColumnCount(1080.dp))
    }

    @Test
    fun duplicatesScreen_showsIndependentTabs_andCompareModalForSimilarPhotos() {
        val exactA = dupPhoto("ex_1", 2_000_000L, 100L, 4000, 3000)
        val exactB = dupPhoto("ex_2", 2_000_000L, 200L, 4000, 3000, folder = "Downloads")
        val simHigh = dupPhoto("sm_hi", 3_200_000L, 150L, 4032, 3024)
        val simLow = dupPhoto("sm_lo", 450_000L, 250L, 1280, 960, folder = "WhatsApp")

        val state = DeviceDuplicateScanState(
            phase = DeviceDuplicateScanPhase.COMPLETED,
            hasSelectedFolders = true,
            groups = listOf(DeviceDuplicateGroup("abcdef123456", 2_000_000L, listOf(exactA, exactB))),
            similarGroups = listOf(SimilarPhotoGroup("sim_grp_1", 94, listOf(simHigh, simLow))),
            selectedKeys = setOf("ex_2") // only exact extra auto-selected, NOT similar
        )

        composeRule.setContent {
            TeleVaultTheme {
                DuplicatesScreen(
                    scanState = state,
                    onBack = {},
                    onStartScan = {},
                    onCancelScan = {},
                    onToggleSelect = {},
                    onSelectExtras = {},
                    onClearSelection = {},
                    onDeleteSafItems = {},
                    onMediaStoreDeleted = {},
                    onNotifyUser = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("duplicates_tab_exact").assertIsDisplayed()
        composeRule.onNodeWithTag("duplicates_tab_similar").assertIsDisplayed()
        composeRule.onNodeWithText("Exact (1)").assertIsDisplayed()
        composeRule.onNodeWithText("Similar (1)").assertIsDisplayed()

        // Switch to Similar Photos tab
        composeRule.onNodeWithTag("duplicates_tab_similar").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2 similar photos • 94% match").assertIsDisplayed()
        composeRule.onNodeWithText("sm_hi.jpg").assertIsDisplayed()
        composeRule.onNodeWithText("sm_lo.jpg").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Best Quality", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Open side-by-side compare modal
        composeRule.onNodeWithTag("similar_compare_sim_grp_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("compare_toggle_sm_hi.jpg").assertExists()
        assertTrue(composeRule.onAllNodesWithText("4032×3024", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("1280×960", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun photoViewer_removesThumbnailStrip_keepsAllFiveActions_andShowsNoLoadingSpinner() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val items = (0 until 5).map { idx ->
            com.example.database.MediaItemEntity(
                id = "pv_strip_test_$idx",
                displayName = "Sunset_$idx.jpg",
                mimeType = "image/jpeg",
                localUri = "content://media/external/images/media/${9000 + idx}",
                size = 2_000_000L,
                width = 4000,
                height = 3000,
                dateTaken = 1_760_000_000_000L - idx * 60_000L
            )
        }

        composeRule.setContent {
            TeleVaultTheme {
                com.example.viewer.TeleVaultPhotoViewer(
                    photos = items,
                    initialMediaId = items[1].id,
                    transferStates = emptyMap(),
                    albums = emptyList(),
                    hasVaultPin = false,
                    vaultBiometricEnabled = false,
                    onBack = {},
                    onVerifyOrRecoverLocalUri = { _, _ ->
                        kotlinx.coroutines.delay(500L)
                        com.example.gallery.UriRecoveryResult.Unavailable("Waiting")
                    },
                    onToggleFavorite = {},
                    onBackup = {},
                    onDownloadToGallery = { com.example.storage.DownloadToGalleryOutcome.AlreadyOnDevice(null) },
                    onCancelDownload = {},
                    onPrepareShare = { _, _ -> Result.failure(IllegalStateException("unused")) },
                    onCancelShare = {},
                    onCleanupShareTemp = {},
                    onSaveRotated = { _, _, _ -> Result.failure(IllegalStateException("unused")) },
                    onSaveCropped = { _, _, _ -> Result.failure(IllegalStateException("unused")) },
                    onUndoEdit = { _, _ -> Result.success(Unit) },
                    onMoveToTrash = { _, _ -> Result.failure(IllegalStateException("unused")) },
                    onRestoreTrash = { Result.success(Unit) },
                    onRequestDeviceDelete = { _, _ -> },
                    onRename = { _, _ -> },
                    onAssignAlbum = { _, _ -> },
                    onCreateAlbumAndAssign = { _, _ -> },
                    onHideInVault = {},
                    onVerifyVaultPin = { false },
                    onRefreshGallery = {},
                    onNotifyUser = {}
                )
            }
        }

        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()

        // Red-marked bottom thumbnail filmstrip must be completely gone
        assertEquals(0, composeRule.onAllNodesWithTag("photo_viewer_filmstrip").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("filmstrip_thumb_0").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("filmstrip_thumb_1").fetchSemanticsNodes().size)

        // No loading spinner overlay while photo resolves
        assertEquals(0, composeRule.onAllNodesWithTag("viewer_photo_loading").fetchSemanticsNodes().size)

        // All five required bottom action buttons remain present and interactive
        composeRule.onNodeWithTag("photo_action_share").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_action_download").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_action_backup").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_action_rotate").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_action_crop").assertIsDisplayed()

        // Memory cache presence helper accurately reports miss/hit for both primary and _sw keys
        val cacheKey = "test_instant_reveal_key_v1920"
        val bmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        assertFalse(com.example.gallery.ViewerImageCacheHelper.hasViewerBitmapInMemory(context, cacheKey))
        coil.Coil.imageLoader(context).memoryCache?.set(
            coil.memory.MemoryCache.Key("${cacheKey}_sw"),
            coil.memory.MemoryCache.Value(bmp)
        )
        assertTrue(com.example.gallery.ViewerImageCacheHelper.hasViewerBitmapInMemory(context, cacheKey))
    }
}
