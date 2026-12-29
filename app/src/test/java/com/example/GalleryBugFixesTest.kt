package com.example

import com.example.core.util.VerifiedMediaPathCache
import com.example.gallery.GalleryFastScrollMath
import com.example.gallery.GalleryPinchZoomLogic
import com.example.gallery.GalleryTimelineIndex
import com.example.gallery.UnifiedGalleryGridEntry
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.UnifiedGalleryMonthSection
import com.example.gallery.UnifiedGalleryPagerFactory
import com.example.storage.MediaPreloadManager
import com.example.sync.GallerySyncPhase
import com.example.sync.SyncProgressHelper
import com.example.sync.SyncProgressState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryBugFixesTest {

    @Test
    fun pinchPreviewScaleAndPivot_strictlyBoundNonFiniteAndExtremeValues() {
        assertEquals(1f, GalleryPinchZoomLogic.clampPreviewScale(Float.NaN), 0.0001f)
        assertEquals(1f, GalleryPinchZoomLogic.clampPreviewScale(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(1f, GalleryPinchZoomLogic.clampPreviewScale(Float.NEGATIVE_INFINITY), 0.0001f)
        assertEquals(1f, GalleryPinchZoomLogic.clampPreviewScale(0f), 0.0001f)
        assertEquals(1f, GalleryPinchZoomLogic.clampPreviewScale(-1.5f), 0.0001f)

        assertEquals(GalleryPinchZoomLogic.MIN_PREVIEW_SCALE, GalleryPinchZoomLogic.clampPreviewScale(0.25f), 0.0001f)
        assertEquals(GalleryPinchZoomLogic.MAX_PREVIEW_SCALE, GalleryPinchZoomLogic.clampPreviewScale(3.5f), 0.0001f)
        assertEquals(1.04f, GalleryPinchZoomLogic.clampPreviewScale(1.04f), 0.0001f)

        assertEquals(0.5f, GalleryPinchZoomLogic.sanitizePivot(Float.NaN), 0.0001f)
        assertEquals(0.5f, GalleryPinchZoomLogic.sanitizePivot(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.12f, GalleryPinchZoomLogic.sanitizePivot(-2f), 0.0001f)
        assertEquals(0.88f, GalleryPinchZoomLogic.sanitizePivot(2f), 0.0001f)
        assertEquals(0.42f, GalleryPinchZoomLogic.sanitizePivot(0.42f), 0.0001f)
    }

    @Test
    fun pinchStepTracker_preservesEngagementAcrossCooldownReAnchor() {
        val tracker = GalleryPinchZoomLogic.PinchStepTracker(minSpanSlopPx = 16f)
        tracker.onTwoFingerSpan(300f, currentColumns = 3)
        val engaged = tracker.onTwoFingerSpan(322f, currentColumns = 3)
        assertTrue(engaged.engaged)
        assertTrue(tracker.isEngaged)

        // Simulate cooldown re-anchor while fingers stay down.
        tracker.onPointersReleasedToSingleOrNone()
        assertTrue(tracker.isEngaged)

        val nextSample = tracker.onTwoFingerSpan(340f, currentColumns = 3)
        assertTrue(nextSample.engaged)
        assertTrue(nextSample.previewScale.isFinite() && nextSample.previewScale > 0f)
    }

    @Test
    fun fastScrollMath_handlesEmptySingleOutOfBoundsAndNaN() {
        assertEquals(0f, GalleryFastScrollMath.computeScrollFraction(0, totalEntries = 0, visibleCount = 12), 0.0001f)
        assertEquals(0f, GalleryFastScrollMath.computeScrollFraction(5, totalEntries = 1, visibleCount = 12), 0.0001f)
        assertEquals(0f, GalleryFastScrollMath.computeScrollFraction(500, totalEntries = 100, visibleCount = 12, canScrollBackward = false, canScrollForward = true), 0.0001f)
        assertEquals(1f, GalleryFastScrollMath.computeScrollFraction(5, totalEntries = 100, visibleCount = 12, canScrollBackward = true, canScrollForward = false), 0.0001f)

        assertEquals(0, GalleryFastScrollMath.computeTargetEntryIndex(Float.NaN, totalEntries = 500, visibleCount = 12))
        assertEquals(0, GalleryFastScrollMath.computeTargetEntryIndex(-0.4f, totalEntries = 500, visibleCount = 12))
        assertEquals(0, GalleryFastScrollMath.computeTargetEntryIndex(0.5f, totalEntries = 0, visibleCount = 12))
        assertEquals(488, GalleryFastScrollMath.computeTargetEntryIndex(Float.POSITIVE_INFINITY, totalEntries = 500, visibleCount = 12))

        assertNull(GalleryFastScrollMath.resolveDateLabel(emptyList(), entryIndex = 0))
        assertNull(GalleryFastScrollMath.resolveDateLabel(emptyList(), entryIndex = -10))

        val timelineIndex = GalleryTimelineIndex(totalEntries = 0, totalItems = 0, monthSections = emptyList())
        assertNull(timelineIndex.resolveLabelForGridIndex(-1))
        assertNull(timelineIndex.resolveLabelForGridIndex(99))
    }

    @Test
    fun verifiedMediaPathCache_usesLruWithoutClearCliffPast2048Entries() {
        VerifiedMediaPathCache.clear()
        try {
            val total = 3000
            for (i in 0 until total) {
                VerifiedMediaPathCache.markValidity("/cache/thumb_$i.jpg", true)
            }
            // Oldest (0..2999 kept inside 8192 LRU capacity) must still remain cached with zero cliff wipe.
            assertEquals(true, VerifiedMediaPathCache.peekIfKnownValid("/cache/thumb_0.jpg"))
            assertEquals(true, VerifiedMediaPathCache.peekIfKnownValid("/cache/thumb_2500.jpg"))
            assertEquals(false, VerifiedMediaPathCache.peekIfKnownValid(""))
            assertEquals(false, VerifiedMediaPathCache.peekIfKnownValid(null))

            VerifiedMediaPathCache.invalidate("/cache/thumb_2500.jpg")
            assertNull(VerifiedMediaPathCache.peekIfKnownValid("/cache/thumb_2500.jpg"))
        } finally {
            VerifiedMediaPathCache.clear()
        }
    }

    @Test
    fun mediaPreloadManager_hasExpandedThumbQueueAndBoundedWorkers() {
        assertEquals(6, MediaPreloadManager.THUMB_WORKER_COUNT)
        assertTrue(MediaPreloadManager.MAX_PENDING_THUMBS >= 128)
    }

    @Test
    fun monthHeaderCountsAndSyncLabels_remainConsistentForIdleAndSyncing() {
        val sampleItems = (1..5).map { idx ->
            UnifiedGalleryItem(
                stableKey = "cloud_$idx",
                deviceItem = null,
                cloudFile = null,
                isBackedUp = true,
                isCloudOnly = true,
                displayName = "photo_$idx.jpg",
                isVideo = false,
                sortTimestampMs = 1_765_000_000_000L - idx * 1_000L,
                durationMs = 0L,
                sizeBytes = 1024L,
                bucketName = "Cloud",
                mimeType = "image/jpeg"
            )
        }
        val section = UnifiedGalleryMonthSection(
            key = "2025-12",
            label = "December 2025",
            items = sampleItems
        )
        val entries = UnifiedGalleryMerger.buildFlattenedGridEntries(listOf(section))
        val header = entries.firstOrNull() as? UnifiedGalleryGridEntry.MonthHeader
        assertNotNull(header)
        assertEquals(5, header!!.itemCount)

        val index = UnifiedGalleryPagerFactory.buildTimelineIndex(entries)
        assertEquals(6, index.totalEntries)
        assertEquals("December 2025", index.resolveLabelForGridIndex(0))
        assertEquals("December 2025", index.resolveLabelForGridIndex(4))
        assertFalse(index.resolveLabelForGridIndex(5).isNullOrBlank())

        val checkingState = SyncProgressState(isSyncing = true, phase = GallerySyncPhase.CHECKING, totalCount = 0)
        assertEquals("Checking for new files", SyncProgressHelper.formatSyncLabel(checkingState))
    }
}
