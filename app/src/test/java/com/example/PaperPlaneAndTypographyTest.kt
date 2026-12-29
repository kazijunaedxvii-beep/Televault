package com.example

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import com.example.audio.ManropeFontFamily
import com.example.core.prefs.AppSettingsRepository
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.PureBlackVaultPalette
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.RobotoFontFamily
import com.example.ui.theme.RobotoLightFontFamily
import com.example.ui.theme.SoftLightVaultPalette
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import com.example.ui.theme.VaultTypography
import com.example.ui.transfer.PaperPlaneDirection
import com.example.ui.transfer.PaperPlaneMath
import com.example.ui.transfer.PaperPlaneStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PaperPlaneAndTypographyTest {

    @Test
    fun paperPlaneMath_curvesAndBezierStayContinuous() {
        assertEquals(0f, PaperPlaneMath.smoothStep(-0.5f), 1e-4f)
        assertEquals(0.5f, PaperPlaneMath.smoothStep(0.5f), 1e-4f)
        assertEquals(1f, PaperPlaneMath.smoothStep(1.5f), 1e-4f)

        assertEquals(1.0f, PaperPlaneMath.thumbnailScale(0f), 1e-3f)
        assertTrue(PaperPlaneMath.thumbnailScale(0.35f) > 1.0f)
        assertEquals(0.45f, PaperPlaneMath.thumbnailScale(1f), 1e-3f)

        assertEquals(42f, PaperPlaneMath.planeSizeDp(0f), 1e-3f)
        assertEquals(60f, PaperPlaneMath.planeSizeDp(0.5f), 1e-3f)
        assertTrue(PaperPlaneMath.planeSizeDp(1f) < 25f)

        assertEquals(0f, PaperPlaneMath.floatingButtonScale(0f), 1e-3f)
        assertEquals(1f, PaperPlaneMath.floatingButtonScale(300f), 1e-3f)
        assertEquals(1.2f, PaperPlaneMath.floatingButtonScale(1650f), 1e-2f)
        assertEquals(1f, PaperPlaneMath.floatingButtonScale(1850f), 1e-3f)

        assertEquals(3.0f, PaperPlaneMath.trailDotRadiusDp(0), 1e-3f)
        assertEquals(0.5f, PaperPlaneMath.trailDotRadiusDp(PaperPlaneMath.TRAIL_DOT_COUNT - 1), 1e-3f)

        val p0 = Offset(100f, 500f)
        val p1 = Offset(400f, 200f)
        val p2 = Offset(900f, 800f)
        assertEquals(p0, PaperPlaneMath.bezierPoint(p0, p1, p2, 0f))
        assertEquals(p2, PaperPlaneMath.bezierPoint(p0, p1, p2, 1f))
        val angleStart = PaperPlaneMath.bezierTangentAngleRad(p0, p1, p2, 0f)
        assertTrue(angleStart.isFinite())
    }

    @Test
    fun paperPlaneMath_controlPointsAndPillLabelsMatchDirections() {
        val start = Offset(300f, 600f)
        val dlControl = PaperPlaneMath.computeControlPoint(
            start = start,
            direction = PaperPlaneDirection.DOWNLOAD,
            containerWidthPx = 1080f,
            edgeInsetPx = 40f,
            downloadAbovePx = 200f,
            uploadAbovePx = 700f
        )
        assertEquals(1040f, dlControl.x, 1e-3f)
        assertEquals(400f, dlControl.y, 1e-3f)

        val ulControl = PaperPlaneMath.computeControlPoint(
            start = start,
            direction = PaperPlaneDirection.UPLOAD,
            containerWidthPx = 1080f,
            edgeInsetPx = 40f,
            downloadAbovePx = 200f,
            uploadAbovePx = 700f
        )
        assertEquals(40f, ulControl.x, 1e-3f)
        assertEquals(40f, ulControl.y, 1e-3f)

        assertEquals("Downloading…", PaperPlaneMath.pillLabel(PaperPlaneDirection.DOWNLOAD, PaperPlaneStatus.IN_PROGRESS))
        assertEquals("Saved to phone", PaperPlaneMath.pillLabel(PaperPlaneDirection.DOWNLOAD, PaperPlaneStatus.SUCCEEDED))
        assertEquals("Uploading…", PaperPlaneMath.pillLabel(PaperPlaneDirection.UPLOAD, PaperPlaneStatus.IN_PROGRESS))
        assertEquals("Backed up to cloud", PaperPlaneMath.pillLabel(PaperPlaneDirection.UPLOAD, PaperPlaneStatus.SUCCEEDED))
        assertEquals("Failed", PaperPlaneMath.pillLabel(PaperPlaneDirection.DOWNLOAD, PaperPlaneStatus.FAILED))
        assertEquals("Failed", PaperPlaneMath.pillLabel(PaperPlaneDirection.UPLOAD, PaperPlaneStatus.FAILED))
    }

    @Test
    fun paperPlaneMath_computeBatchStateDeduplicatesAndTracksRealProgress() {
        val now = 1_760_000_000_000L
        val pending = listOf(
            PendingUploadEntity(
                uploadId = "u1",
                sourceUri = "content://media/1",
                stagedFilePath = "/tmp/a.jpg",
                originalFilename = "a.jpg",
                mimeType = "image/jpeg",
                fileSize = 1000L,
                sha256Hash = "sha_u1",
                status = SyncStatus.UPLOADING.name,
                bytesUploaded = 250L,
                createdAt = now
            ),
            PendingUploadEntity(
                uploadId = "u2",
                sourceUri = "content://media/2",
                stagedFilePath = "/tmp/b.jpg",
                originalFilename = "b.jpg",
                mimeType = "image/jpeg",
                fileSize = 1000L,
                sha256Hash = "sha_u2",
                status = SyncStatus.SYNCED.name,
                bytesUploaded = 1000L,
                createdAt = now
            )
        )
        // Matching up_u1 transfer record must be deduplicated for UPLOAD batch
        val uploadRecords = listOf(
            TransferRecordEntity(
                transferId = "up_u1",
                fileInternalId = "u1",
                direction = TransferDirection.UPLOAD.name,
                status = TransferStatus.ACTIVE.name,
                fileName = "a.jpg",
                mimeType = "image/jpeg",
                totalBytes = 1000L,
                transferredBytes = 500L,
                updatedAt = now
            )
        )
        val batch = PaperPlaneMath.computeBatchState(
            direction = PaperPlaneDirection.UPLOAD,
            pendingUploads = pending,
            transferRecords = uploadRecords,
            uploadProgressMap = mapOf("u1" to 0.5f),
            batchStartedAtMs = now
        )
        assertTrue(batch.hasAny)
        assertEquals(PaperPlaneStatus.IN_PROGRESS, batch.status)
        assertEquals(1, batch.activeCount)
        assertEquals(0.75f, batch.progress, 1e-3f)

        val dlCompleted = listOf(
            TransferRecordEntity(
                transferId = "dl_f1",
                fileInternalId = "f1",
                direction = TransferDirection.DOWNLOAD.name,
                status = TransferStatus.COMPLETED.name,
                fileName = "song.mp3",
                mimeType = "audio/mpeg",
                totalBytes = 2000L,
                transferredBytes = 2000L,
                updatedAt = now
            )
        )
        val dlBatch = PaperPlaneMath.computeBatchState(
            direction = PaperPlaneDirection.DOWNLOAD,
            pendingUploads = emptyList(),
            transferRecords = dlCompleted,
            uploadProgressMap = emptyMap(),
            batchStartedAtMs = now
        )
        assertTrue(dlBatch.hasAny)
        assertEquals(PaperPlaneStatus.SUCCEEDED, dlBatch.status)
        assertEquals(1f, dlBatch.progress, 1e-3f)

        val dlFailed = dlCompleted.map { it.copy(status = TransferStatus.FAILED.name, transferredBytes = 400L) }
        val failBatch = PaperPlaneMath.computeBatchState(
            direction = PaperPlaneDirection.DOWNLOAD,
            pendingUploads = emptyList(),
            transferRecords = dlFailed,
            uploadProgressMap = emptyMap(),
            batchStartedAtMs = now
        )
        assertEquals(PaperPlaneStatus.FAILED, failBatch.status)
        assertFalse(failBatch.activeCount > 0)
    }

    @Test
    fun paperPlaneColorsAndUnifiedRobotoTokensMatchSpec() {
        val darkTokens = TeleVaultTheme.paperPlaneColorsFor(PureBlackVaultPalette, ThemePreference.PURE_BLACK)
        assertEquals(Color(0xFF4A93E6), darkTokens.accent)
        assertEquals(Color(0xFF5ADC8C), darkTokens.success)
        assertEquals(Color(0xFF0E1115), darkTokens.surface)
        assertEquals(Color(0xFF2D3642), darkTokens.border)
        assertEquals(Color(0xFFFFFFFF), darkTokens.text)
        assertEquals(Color(0xFFE1EEFF), darkTokens.wingTop)
        assertEquals(Color(0xFF96C3F8), darkTokens.wingBottom)

        val lightTokens = TeleVaultTheme.paperPlaneColorsFor(SoftLightVaultPalette, ThemePreference.SOFT_LIGHT)
        assertEquals(Color(0xFF4A93E6), lightTokens.accent)
        assertEquals(Color(0xFF5ADC8C), lightTokens.success)
        assertEquals(Color(0xFFFFFFFF), lightTokens.surface)
        assertEquals(Color(0xFFD0D8E4), lightTokens.border)
        assertEquals(Color(0xFF181E28), lightTokens.text)
        assertEquals(Color(0xFF4A93E6), lightTokens.wingTop)
        assertEquals(Color(0xFF82B6F0), lightTokens.wingBottom)

        assertEquals(RobotoFontFamily, ManropeFontFamily)
        assertEquals(RobotoFontFamily, InterFontFamily)
        assertEquals(RobotoFontFamily, VaultTypography.displayLarge.fontFamily)
        assertEquals(RobotoFontFamily, VaultTypography.bodyMedium.fontFamily)
        assertEquals(RobotoFontFamily, VaultTypography.bodySmall.fontFamily)
        assertEquals(RobotoFontFamily, VaultTypography.labelSmall.fontFamily)
        assertEquals(FontWeight.Bold, VaultTypography.displayLarge.fontWeight)
        assertEquals(FontWeight.Normal, VaultTypography.bodySmall.fontWeight)
        assertEquals(FontWeight.Medium, VaultTypography.labelSmall.fontWeight)
        assertTrue(RobotoBoldFontFamily != RobotoLightFontFamily)
    }

    @Test
    fun syncThemePreferenceRoundTripsAcrossAllThemes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemePreference.entries.forEach { pref ->
            AppSettingsRepository.writePersistedThemeSync(context, pref)
            assertEquals(pref, AppSettingsRepository.readPersistedThemeSync(context))
        }
    }
}
