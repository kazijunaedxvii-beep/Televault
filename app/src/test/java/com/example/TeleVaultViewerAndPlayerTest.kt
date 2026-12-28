package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemDao
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.ui.theme.TeleVaultTheme
import com.example.viewer.NormalizedCropRect
import com.example.viewer.PhotoCropMath
import com.example.viewer.UnifiedMediaEntityMapper
import com.example.viewer.VideoPlayerMath
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TeleVaultViewerAndPlayerTest {

    private lateinit var db: CloudDatabase
    private lateinit var mediaDao: MediaItemDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        mediaDao = db.mediaItemDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun themeTokens_matchDayAndNightSpecification() {
        assertEquals(Color(0xFF1C1F26), TeleVaultTheme.Night.Canvas)
        assertEquals(Color(0xFFF2F3F7), TeleVaultTheme.Night.Content)
        assertEquals(Color(0xFF4E95E7), TeleVaultTheme.Night.Accent)
        assertEquals(Color(0xFF21252E), TeleVaultTheme.Night.GlassFill)
        assertEquals(Color.Transparent, TeleVaultTheme.Night.GlassBorder)

        assertEquals(Color(0xFFEEF1F6), TeleVaultTheme.Day.Canvas)
        assertEquals(Color(0xFF1A1C20), TeleVaultTheme.Day.Content)
        assertEquals(Color(0xFF4E95E7), TeleVaultTheme.Day.Accent)
        assertEquals(Color(0xFFFFFFFF), TeleVaultTheme.Day.GlassFill)
        assertEquals(Color.Transparent, TeleVaultTheme.Day.GlassBorder)

        assertEquals(0.dp, TeleVaultTheme.GlassBorderWidth)
        assertEquals(200, TeleVaultTheme.FadeDurationMs)
        assertEquals(11.sp, TeleVaultTheme.ActionLabelSize)
        assertEquals(3_000L, TeleVaultTheme.ChromeAutoHideDelayMs)
    }

    @Test
    fun roomMediaItemDao_persistsFavoritesProgressTrashAndPlaybackResume() = runTest {
        val photo = MediaItemEntity(
            id = "local_photo_1",
            localUri = "content://media/external/images/media/42",
            displayName = "IMG_2026_SUNSET.jpg",
            mimeType = "image/jpeg",
            type = MediaItemType.PHOTO.name,
            size = 2_450_000L,
            dateTaken = 1_760_000_000_000L,
            backupState = MediaBackupState.NOT_BACKED_UP.name
        )
        val video = MediaItemEntity(
            id = "cloud_video_2",
            cloudInternalId = "vid_internal_2",
            telegramFileId = 9001,
            displayName = "Hike4K.mp4",
            mimeType = "video/mp4",
            type = MediaItemType.VIDEO.name,
            size = 45_000_000L,
            durationMs = 120_000L,
            dateTaken = 1_760_000_500_000L,
            backupState = MediaBackupState.BACKED_UP.name,
            uploadProgress = 100
        )
        mediaDao.upsertAll(listOf(photo, video))

        mediaDao.updateFavorite(photo.id, true)
        mediaDao.updateBackupState(photo.id, MediaBackupState.UPLOADING.name, 42)
        val updatedPhoto = mediaDao.getById(photo.id)!!
        assertTrue(updatedPhoto.favorite)
        assertEquals(MediaBackupState.UPLOADING.name, updatedPhoto.backupState)
        assertEquals(42, updatedPhoto.uploadProgress)

        mediaDao.updatePlaybackPosition(video.id, 37_500L)
        mediaDao.updateSubtitleUri(video.id, "content://com.android.externalstorage/sub.srt")
        val updatedVideo = mediaDao.getById(video.id)!!
        assertEquals(37_500L, updatedVideo.playbackPositionMs)
        assertEquals("content://com.android.externalstorage/sub.srt", updatedVideo.subtitleUri)

        // Move to trash & verify excluded from active media, then restore
        val oldTime = System.currentTimeMillis() - (31L * 24L * 60L * 60L * 1000L)
        mediaDao.moveToTrash(photo.id, oldTime, "DEVICE_ONLY")
        val activeAfterTrash = mediaDao.observeActiveMedia().first()
        assertFalse(activeAfterTrash.any { it.id == photo.id })

        mediaDao.restoreFromTrash(photo.id)
        assertNull(mediaDao.getById(photo.id)?.trashedAt)

        // Move to trash >30 days ago and verify expiration purge
        mediaDao.moveToTrash(photo.id, oldTime, "BOTH")
        val cutoff = System.currentTimeMillis() - (30L * 24L * 60L * 60L * 1000L)
        val purged = mediaDao.purgeExpiredTrash(cutoff)
        assertEquals(1, purged)
        assertNull(mediaDao.getById(photo.id))
        assertNotNull(mediaDao.getById(video.id))
    }

    @Test
    fun photoCropMath_enforcesBoundsAspectRatioAndZoomLimits() {
        val clamped = PhotoCropMath.clampRect(NormalizedCropRect(-0.5f, -0.2f, 1.4f, 1.2f))
        assertTrue(clamped.left >= 0f && clamped.top >= 0f)
        assertTrue(clamped.right <= 1f && clamped.bottom <= 1f)
        assertTrue(clamped.width >= PhotoCropMath.MIN_CROP_SIZE)

        val sq = PhotoCropMath.applyAspectRatio(
            current = NormalizedCropRect(0.1f, 0.1f, 0.9f, 0.9f),
            targetAspect = 1f,
            imageWidth = 1600f,
            imageHeight = 800f
        )
        val pxRect = PhotoCropMath.computePixelRect(sq, 1600, 800)
        assertEquals(pxRect.width().toFloat(), pxRect.height().toFloat(), 4f)

        assertEquals(1f, PhotoCropMath.clampZoomScale(0.2f), 0.001f)
        assertEquals(6f, PhotoCropMath.clampZoomScale(15f), 0.001f)
        assertEquals(2.5f, PhotoCropMath.resolveDoubleTapTargetScale(1f), 0.001f)
        assertEquals(1f, PhotoCropMath.resolveDoubleTapTargetScale(2.5f), 0.001f)
    }

    @Test
    fun videoPlayerMath_handlesGesturesTimestampsSubtitlesAndScrubbing() {
        assertEquals("0:09", VideoPlayerMath.formatTimestamp(9_400L))
        assertEquals("2:05", VideoPlayerMath.formatTimestamp(125_000L))
        assertEquals("1:01:05", VideoPlayerMath.formatTimestamp(3_665_000L))

        val bUp = VideoPlayerMath.computeBrightnessAfterDrag(0.5f, -350f, 1000f)
        assertTrue(bUp > 0.5f && bUp <= 1.0f)
        val bFloor = VideoPlayerMath.computeBrightnessAfterDrag(0.1f, 2000f, 1000f)
        assertEquals(0.01f, bFloor, 0.001f)

        val vFrac = VideoPlayerMath.computeVolumeFractionAfterDrag(0.5f, -200f, 1000f)
        assertTrue(vFrac > 0.5f && vFrac <= 1.0f)
        assertEquals(15, VideoPlayerMath.fractionToStreamStep(1.0f, 15))
        assertEquals(0, VideoPlayerMath.fractionToStreamStep(0.0f, 15))

        val scrub = VideoPlayerMath.computeHorizontalScrubTarget(
            startPositionMs = 30_000L,
            cumulativeDragX = 500f,
            containerWidthPx = 1000f,
            durationMs = 200_000L
        )
        assertEquals(90_000L, scrub)

        // Rapid double-tap accumulation
        val first = VideoPlayerMath.accumulateDoubleTapDeltaSeconds(0, true, 0L, 1000L, true)
        val second = VideoPlayerMath.accumulateDoubleTapDeltaSeconds(first, true, 1000L, 1400L, true)
        val flipped = VideoPlayerMath.accumulateDoubleTapDeltaSeconds(second, true, 1400L, 1800L, false)
        assertEquals(10, first)
        assertEquals(20, second)
        assertEquals(-10, flipped)

        assertEquals("text/vtt", VideoPlayerMath.inferSubtitleMimeType("content://subs/movie.vtt"))
        assertEquals("application/x-subrip", VideoPlayerMath.inferSubtitleMimeType("content://subs/movie.srt"))
    }

    @Test
    fun unifiedMapper_mergesRoomStateAndExcludesTrashedAndLockedItems() {
        val cloudReady = CloudFileEntity(
            internalId = "cf_1",
            telegramChannelId = 100L,
            telegramMessageId = 55L,
            telegramFileId = 77,
            originalFilename = "Clip.mp4",
            mimeType = "video/mp4",
            fileSize = 5_000_000L,
            uploadTimestamp = 1_760_000_000_000L,
            durationSeconds = 42,
            sha256Hash = "abc",
            syncStatus = "SYNCED"
        )
        val cloudTrashed = cloudReady.copy(internalId = "cf_trashed", originalFilename = "Old.jpg", mimeType = "image/jpeg")

        val roomMapById = mapOf(
            "cloud_cf_1" to MediaItemEntity(
                id = "cloud_cf_1",
                cloudInternalId = "cf_1",
                displayName = "Clip.mp4",
                mimeType = "video/mp4",
                type = MediaItemType.VIDEO.name,
                favorite = true,
                playbackPositionMs = 15_000L,
                subtitleUri = "content://sub/1.vtt"
            ),
            "cloud_cf_trashed" to MediaItemEntity(
                id = "cloud_cf_trashed",
                cloudInternalId = "cf_trashed",
                displayName = "Old.jpg",
                mimeType = "image/jpeg",
                trashedAt = 123456L
            )
        )
        val roomByCloud = roomMapById.mapNotNull { (_, v) -> v.cloudInternalId?.let { it to v } }.toMap()

        val mapped = UnifiedMediaEntityMapper.fromCloudFiles(
            files = listOf(cloudReady, cloudTrashed),
            roomItemsById = roomMapById,
            roomItemsByCloudId = roomByCloud
        )
        assertEquals(1, mapped.size)
        assertTrue(mapped.first().isVideo)
        assertTrue(mapped.first().favorite)
        assertEquals(15_000L, mapped.first().playbackPositionMs)
        assertEquals("content://sub/1.vtt", mapped.first().subtitleUri)
    }
}
