package com.example

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.ui.theme.EntranceSessionTracker
import com.example.ui.theme.TeleVaultMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeleVaultMotionTest {

    @Test
    fun motionTokens_matchExactSpecification() {
        // Core item enter timing & easing curve behavior
        assertEquals(260, TeleVaultMotion.ItemEnterMs)
        assertEquals(10, TeleVaultMotion.MaxStaggeredItems)
        assertEquals(0f, TeleVaultMotion.DefaultEasing.transform(0f), 0.0001f)
        assertEquals(1f, TeleVaultMotion.DefaultEasing.transform(1f), 0.0001f)
        // CubicBezier(0.25, 1, 0.5, 1) eases out fast past halfway
        assertTrue(TeleVaultMotion.DefaultEasing.transform(0.5f) > 0.75f)

        // Home
        assertEquals(10.dp, TeleVaultMotion.HomeHeaderSlideDp)
        assertEquals(550, TeleVaultMotion.HomeRingDurationMs)
        assertEquals(50, TeleVaultMotion.HomeRingDelayMs)
        assertEquals(17.dp, TeleVaultMotion.HomeCardRiseDp)
        assertEquals(0.96f, TeleVaultMotion.HomeCardStartScale, 0.0001f)
        assertEquals(80, TeleVaultMotion.HomeCardStartDelayMs)
        assertEquals(35, TeleVaultMotion.HomeCardStaggerMs)

        // Open folder / My Files & Back
        assertEquals(220, TeleVaultMotion.FolderFadeMs)
        assertEquals(300, TeleVaultMotion.FolderSlideMs)
        assertEquals(20.dp, TeleVaultMotion.FolderHeaderSlideDp)
        assertEquals(30.dp, TeleVaultMotion.FolderRowSlideDp)
        assertEquals(30, TeleVaultMotion.FolderRowStaggerMs)
        assertEquals(250, TeleVaultMotion.BackSlideOutMs)

        // Bottom bar
        assertEquals(280, TeleVaultMotion.BottomNavPillMs)
        assertEquals(180, TeleVaultMotion.TabCrossfadeMs)

        // Photos
        assertEquals(10.dp, TeleVaultMotion.PhotosFilterRiseDp)
        assertEquals(0.82f, TeleVaultMotion.PhotosThumbStartScale, 0.0001f)
        assertEquals(80, TeleVaultMotion.PhotosThumbBaseDelayMs)
        assertEquals(35, TeleVaultMotion.PhotosThumbStepMs)

        // Videos
        assertEquals(37.dp, TeleVaultMotion.VideoCardRiseDp)
        assertEquals(0.95f, TeleVaultMotion.VideoCardStartScale, 0.0001f)
        assertEquals(45, TeleVaultMotion.VideoCardStaggerMs)

        // Others
        assertEquals(23.dp, TeleVaultMotion.OthersCardRiseDp)
        assertEquals(0.94f, TeleVaultMotion.OthersCardStartScale, 0.0001f)
        assertEquals(50, TeleVaultMotion.OthersCardStaggerMs)

        // Menu & Tap ripple
        assertEquals(300, TeleVaultMotion.MenuOpenMs)
        assertEquals(200, TeleVaultMotion.MenuCloseMs)
        assertEquals(0.30f, TeleVaultMotion.MenuStartScale, 0.0001f)
        assertEquals(Color(0xFF8294B0).copy(alpha = 0.40f), TeleVaultMotion.MenuDimColor)
        assertEquals(Color(0xFF1C5FAA), TeleVaultMotion.RippleBlue)
        assertEquals(300, TeleVaultMotion.RippleDurationMs)
    }

    @Test
    fun staggerAndPhotoDelays_followFormulaAndCap() {
        assertEquals(80, TeleVaultMotion.staggerDelay(0, 35, 80))
        assertEquals(115, TeleVaultMotion.staggerDelay(1, 35, 80))
        // Capped at MaxStaggeredItems - 1 (index 9)
        assertEquals(
            TeleVaultMotion.staggerDelay(9, 45),
            TeleVaultMotion.staggerDelay(25, 45)
        )

        // Photos delay: 80ms + (row + column) * 35ms
        assertEquals(80, TeleVaultMotion.photoThumbDelay(0, 0))
        assertEquals(115, TeleVaultMotion.photoThumbDelay(0, 1))
        assertEquals(150, TeleVaultMotion.photoThumbDelay(1, 1))
        assertEquals(
            TeleVaultMotion.photoThumbDelay(4, 3),
            TeleVaultMotion.photoThumbDelay(10, 10)
        )
    }

    @Test
    fun systemAnimationPreference_andSessionTracker_behaveCorrectly() {
        assertFalse(TeleVaultMotion.isSystemAnimationEnabled(0f))
        assertTrue(TeleVaultMotion.isSystemAnimationEnabled(0.5f))
        assertTrue(TeleVaultMotion.isSystemAnimationEnabled(1f))

        val tracker = EntranceSessionTracker()
        assertTrue(tracker.shouldPlay("item_1"))
        assertFalse(tracker.shouldPlay("item_1"))
        assertTrue(tracker.shouldPlay("item_2"))
    }
}
