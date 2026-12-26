package com.example

import com.example.gallery.GalleryMonthJumpEntry
import com.example.gallery.GalleryPinchZoomLogic
import com.example.gallery.UnifiedGalleryGridEntry
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.UnifiedGalleryMonthSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryPinchZoomLogicTest {

    @Test
    fun sharedThumbnailBucket_isConstantAcrossColumnsAndValid() {
        val phoneBucket = GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(1080f)
        assertEquals(360, phoneBucket)
        assertEquals(420, GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(1440f))
        assertEquals(360, GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(Float.NaN))
        assertEquals(360, GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(-100f))
        assertEquals(360, GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(0f))
        assertEquals(360, GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(Float.POSITIVE_INFINITY))
    }

    @Test
    fun clampColumns_enforcesTwoToFiveRange() {
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(-10))
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(1))
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(2))
        assertEquals(3, GalleryPinchZoomLogic.clampColumns(3))
        assertEquals(4, GalleryPinchZoomLogic.clampColumns(4))
        assertEquals(5, GalleryPinchZoomLogic.clampColumns(5))
        assertEquals(5, GalleryPinchZoomLogic.clampColumns(9))
    }

    @Test
    fun computeFingerSpanAndCentroid_rejectNonFiniteInputs() {
        assertNull(GalleryPinchZoomLogic.computeFingerSpan(Float.NaN, 0f, 100f, 0f))
        assertNull(GalleryPinchZoomLogic.computeFingerSpan(0f, Float.POSITIVE_INFINITY, 100f, 0f))
        assertNull(GalleryPinchZoomLogic.computeFingerSpan(10f, 10f, 10f, 10f))
        assertNull(GalleryPinchZoomLogic.computeCentroid(Float.NaN, 0f, 100f, 0f))
        assertNull(GalleryPinchZoomLogic.computeCentroid(0f, Float.NEGATIVE_INFINITY, 100f, 0f))

        val span = GalleryPinchZoomLogic.computeFingerSpan(0f, 0f, 300f, 400f)
        assertNotNull(span)
        assertEquals(500f, span!!, 0.001f)

        val centroid = GalleryPinchZoomLogic.computeCentroid(100f, 200f, 300f, 400f)
        assertEquals(200f to 300f, centroid)
    }

    @Test
    fun pinchTracker_ignoresAccidentalSmallJitterBelowTouchSlop() {
        val tracker = GalleryPinchZoomLogic.PinchStepTracker(minSpanSlopPx = 24f)
        val first = tracker.onTwoFingerSpan(300f, currentColumns = 3)
        assertFalse(first.engaged)
        assertFalse(first.stepped)

        val jitter = tracker.onTwoFingerSpan(318f, currentColumns = 3)
        assertFalse(jitter.engaged)
        assertFalse(jitter.stepped)
        assertEquals(3, jitter.newColumns)

        val engaged = tracker.onTwoFingerSpan(330f, currentColumns = 3)
        assertTrue(engaged.engaged)
        assertFalse(engaged.stepped)
        assertEquals(1f, engaged.previewScale, 0.001f)
    }

    @Test
    fun pinchTracker_stepsSpreadAndPinchWithHysteresisAndClamping() {
        val tracker = GalleryPinchZoomLogic.PinchStepTracker(minSpanSlopPx = 16f)
        // Initial contact + engage
        tracker.onTwoFingerSpan(300f, 3)
        val engage = tracker.onTwoFingerSpan(320f, 3)
        assertTrue(engage.engaged)

        // Spread past ~1.22x threshold: 3 -> 2 (fewer columns, bigger thumbnails)
        val stepSpread = tracker.onTwoFingerSpan(410f, 3)
        assertTrue(stepSpread.stepped)
        assertEquals(2, stepSpread.newColumns)

        // Slight bounce back should NOT immediately reverse 2 -> 3 due to hysteresis dead-zone
        val bounce = tracker.onTwoFingerSpan(345f, 2)
        assertFalse(bounce.stepped)
        assertEquals(2, bounce.newColumns)

        // Further spread at min edge (2 cols) stays clamped at 2 with finite soft rubber-band scale
        val atEdge = tracker.onTwoFingerSpan(800f, 2)
        assertFalse(atEdge.stepped)
        assertEquals(2, atEdge.newColumns)
        assertTrue(atEdge.previewScale.isFinite() && atEdge.previewScale in 1f..1.07f)

        // Pinching together strongly from 2 steps to 3, 4, 5 and clamps at 5
        tracker.reset()
        tracker.onTwoFingerSpan(500f, 4)
        tracker.onTwoFingerSpan(480f, 4)
        val stepToFive = tracker.onTwoFingerSpan(380f, 4)
        assertTrue(stepToFive.stepped)
        assertEquals(5, stepToFive.newColumns)

        val clampedFive = tracker.onTwoFingerSpan(120f, 5)
        assertFalse(clampedFive.stepped)
        assertEquals(5, clampedFive.newColumns)
        assertTrue(clampedFive.previewScale.isFinite() && clampedFive.previewScale in 0.93f..1f)
    }

    @Test
    fun pinchTracker_survivesInvalidSpanAndRatioValues() {
        val tracker = GalleryPinchZoomLogic.PinchStepTracker(minSpanSlopPx = 16f)
        tracker.onTwoFingerSpan(300f, 3)
        tracker.onTwoFingerSpan(320f, 3)

        val nanStep = tracker.onTwoFingerSpan(Float.NaN, 3)
        assertFalse(nanStep.stepped)
        assertTrue(nanStep.previewScale.isFinite() && nanStep.previewScale > 0f)

        val infStep = tracker.onTwoFingerSpan(Float.POSITIVE_INFINITY, 3)
        assertFalse(infStep.stepped)
        assertTrue(infStep.previewScale.isFinite() && infStep.previewScale > 0f)

        val zeroStep = tracker.onTwoFingerSpan(0f, 3)
        assertFalse(zeroStep.stepped)
        assertTrue(zeroStep.previewScale.isFinite() && zeroStep.previewScale > 0f)

        val negStep = tracker.onTwoFingerSpan(-50f, 3)
        assertFalse(negStep.stepped)
        assertTrue(negStep.previewScale.isFinite() && negStep.previewScale > 0f)
    }

    @Test
    fun selectAnchor_prefersMediaTileOverMonthHeader() {
        val candidates = listOf(
            GalleryPinchZoomLogic.AnchorCandidate(
                index = 0, key = "header_2026-12", isMediaTile = false,
                x = 0, y = 0, width = 1080, height = 120
            ),
            GalleryPinchZoomLogic.AnchorCandidate(
                index = 1, key = "local_1", isMediaTile = true,
                x = 0, y = 126, width = 356, height = 356
            ),
            GalleryPinchZoomLogic.AnchorCandidate(
                index = 2, key = "local_2", isMediaTile = true,
                x = 362, y = 126, width = 356, height = 356
            )
        )
        // Even if finger lands directly on header, anchor prefers nearest media tile.
        val anchor = GalleryPinchZoomLogic.selectAnchor(candidates, centroidX = 180f, contentCentroidY = 60f)
        assertNotNull(anchor)
        assertEquals("local_1", anchor!!.key)
        assertTrue(anchor.isMediaTile)
        assertEquals(126, anchor.topOffsetY)

        // Direct hit on tile 2 picks tile 2.
        val direct = GalleryPinchZoomLogic.selectAnchor(candidates, centroidX = 500f, contentCentroidY = 300f)
        assertNotNull(direct)
        assertEquals("local_2", direct!!.key)
    }

    @Test
    fun computeScrollTarget_producesNonNegativeOffsetAcrossSectionBoundaries() {
        val sections = listOf(
            GalleryMonthJumpEntry("2026-12", "December 2026", headerGridIndex = 0, itemCount = 5),
            GalleryMonthJumpEntry("2026-11", "November 2026", headerGridIndex = 6, itemCount = 12)
        )
        // Anchor on item 8 (second item of Nov 2026) sitting at y = 500px in viewport, resizing to 4 cols.
        val target = GalleryPinchZoomLogic.computeScrollTarget(
            anchorIndex = 8,
            desiredTopOffsetY = 500,
            totalCount = 19,
            newColumns = 4,
            gridWidthPx = 1080f,
            horizontalSpacingPx = 6f,
            verticalSpacingPx = 6f,
            headerHeightPx = 120f,
            monthSections = sections
        )
        assertNotNull(target)
        assertTrue("index must be in bounds", target!!.index in 0 until 19)
        assertTrue("scrollOffset must NEVER be negative", target.scrollOffset >= 0)
    }

    @Test
    fun computeScrollTarget_handlesEmptySingleAndNegativeDesiredOffset() {
        assertNull(
            GalleryPinchZoomLogic.computeScrollTarget(
                anchorIndex = 0,
                desiredTopOffsetY = 100,
                totalCount = 0,
                newColumns = 3,
                gridWidthPx = 1080f,
                horizontalSpacingPx = 6f,
                verticalSpacingPx = 6f,
                headerHeightPx = 120f,
                monthSections = emptyList()
            )
        )

        val single = GalleryPinchZoomLogic.computeScrollTarget(
            anchorIndex = 5, // stale out-of-bounds index after list shrink
            desiredTopOffsetY = 300,
            totalCount = 1,
            newColumns = 4,
            gridWidthPx = 1080f,
            horizontalSpacingPx = 6f,
            verticalSpacingPx = 6f,
            headerHeightPx = 120f,
            monthSections = emptyList()
        )
        assertEquals(GalleryPinchZoomLogic.ScrollTarget(index = 0, scrollOffset = 0), single)

        val partialTop = GalleryPinchZoomLogic.computeScrollTarget(
            anchorIndex = 10,
            desiredTopOffsetY = -120,
            totalCount = 50,
            newColumns = 3,
            gridWidthPx = 1080f,
            horizontalSpacingPx = 6f,
            verticalSpacingPx = 6f,
            headerHeightPx = 120f,
            monthSections = emptyList()
        )
        assertEquals(GalleryPinchZoomLogic.ScrollTarget(index = 9, scrollOffset = 120), partialTop)
    }

    @Test
    fun buildLoadedKeyIndexMap_andResolveAnchor_handleSyncShiftsAndShrinks() {
        val keys = listOf("h0", "k1", "k2", "k3", "k4", "k5")
        val map = GalleryPinchZoomLogic.buildLoadedKeyIndexMap(
            totalCount = keys.size,
            centerIndex = 2,
            windowRadius = 2
        ) { idx -> keys.getOrNull(idx) }

        val shiftedAnchor = GalleryPinchZoomLogic.AnchorSnapshot(
            key = "k3", fallbackIndex = 2, topOffsetY = 200, isMediaTile = true
        )
        assertEquals(3, GalleryPinchZoomLogic.resolveAnchorIndex(shiftedAnchor, keys.size, map))

        val missingShrunk = GalleryPinchZoomLogic.AnchorSnapshot(
            key = "deleted", fallbackIndex = 99, topOffsetY = 200, isMediaTile = true
        )
        assertEquals(keys.lastIndex, GalleryPinchZoomLogic.resolveAnchorIndex(missingShrunk, keys.size, map))
        assertNull(GalleryPinchZoomLogic.resolveAnchorIndex(missingShrunk, 0, emptyMap()))
    }

    @Test
    fun buildFlattenedGridEntries_deduplicatesKeysAndPreservesUniqueSectionSelectionIds() {
        val itemA = UnifiedGalleryItem(
            stableKey = "cloud_1",
            deviceItem = null,
            cloudFile = null,
            isBackedUp = true,
            isCloudOnly = true,
            displayName = "A.jpg",
            isVideo = false,
            sortTimestampMs = 1_700_000_000_000L,
            durationMs = 0L,
            sizeBytes = 100L,
            bucketName = "Cloud",
            mimeType = "image/jpeg"
        )
        val itemB = itemA.copy(stableKey = "cloud_2", displayName = "B.jpg")
        val duplicateSection = UnifiedGalleryMonthSection(
            key = "2026-12",
            label = "December 2026",
            items = listOf(itemA, itemA, itemB)
        )
        val entries = UnifiedGalleryMerger.buildFlattenedGridEntries(listOf(duplicateSection, duplicateSection))
        val gridKeys = entries.map { it.gridKey }
        assertEquals("all LazyVerticalGrid keys must be unique", gridKeys.size, gridKeys.toSet().size)

        val firstHeader = entries.first() as UnifiedGalleryGridEntry.MonthHeader
        assertEquals(listOf("cloud_1", "cloud_2"), firstHeader.itemKeys)
        assertEquals(2, firstHeader.itemCount)
    }

    @Test
    fun computeSafePivot_clampsInvalidAndExtremeCoordinates() {
        assertEquals(0.5f, GalleryPinchZoomLogic.computeSafePivot(Float.NaN, 1000f), 0.001f)
        assertEquals(0.5f, GalleryPinchZoomLogic.computeSafePivot(500f, 0f), 0.001f)
        assertEquals(0.12f, GalleryPinchZoomLogic.computeSafePivot(-500f, 1000f), 0.001f)
        assertEquals(0.88f, GalleryPinchZoomLogic.computeSafePivot(2000f, 1000f), 0.001f)
        assertEquals(0.5f, GalleryPinchZoomLogic.computeSafePivot(500f, 1000f), 0.001f)
    }
}
