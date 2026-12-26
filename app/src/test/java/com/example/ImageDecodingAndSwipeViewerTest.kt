package com.example

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.DeviceMediaViewerScreen
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import com.example.gallery.MediaStoreUriResolver
import com.example.gallery.UriRecoveryResult
import com.example.gallery.ViewerImageCacheHelper
import com.example.storage.DeleteMediaScope
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.SavedEditResult
import com.example.storage.TrashRestoreSnapshot
import com.example.viewer.ResilientImageDecoder
import com.example.viewer.TeleVaultPhotoViewer
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi", application = Application::class)
class ImageDecodingAndSwipeViewerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
        FakeStreamDocumentProvider.streamsBySegment = emptyMap()
        FakeRecoveryProvider.rows = emptyList()
        FakeRecoveryProvider.backingFile = null
    }

    private fun createDistinctBitmap(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(20, 90, 170))
        val p = android.graphics.Paint()
        p.color = Color.RED
        c.drawRect(0f, 0f, w * 0.4f, h * 0.4f, p)
        p.color = Color.GREEN
        c.drawRect(w * 0.6f, h * 0.6f, w.toFloat(), h.toFloat(), p)
        return bmp
    }

    private fun writeCompressedImage(
        prefix: String,
        ext: String,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
        quality: Int = 92
    ): File {
        val file = File.createTempFile(prefix, ext, context.cacheDir).also { tempFiles.add(it) }
        val bmp = createDistinctBitmap(width, height)
        FileOutputStream(file).use { out ->
            bmp.compress(format, quality, out)
            out.flush()
        }
        bmp.recycle()
        return file
    }

    @Test
    fun resilientImageDecoder_handlesFormatsMismatchedExtensionsAndLargePanoramas() = runTest {
        val jpegFile = writeCompressedImage("test_jpeg_", ".jpg", 1200, 900, Bitmap.CompressFormat.JPEG)
        val pngMismatchedExt = writeCompressedImage("test_png_as_jpg_", ".jpg", 800, 600, Bitmap.CompressFormat.PNG)
        @Suppress("DEPRECATION")
        val webpNoExt = writeCompressedImage("test_webp_noext_", ".dat", 900, 700, Bitmap.CompressFormat.WEBP)
        val panorama = writeCompressedImage("test_pano_", ".jpg", 4800, 180, Bitmap.CompressFormat.JPEG)

        val decodedJpg = ResilientImageDecoder.decodePayloadSafely(context, jpegFile, 1440)
        assertNotNull("JPEG should decode cleanly", decodedJpg)
        assertEquals(1200, decodedJpg!!.width)
        assertEquals(900, decodedJpg.height)
        decodedJpg.recycle()

        val decodedPng = ResilientImageDecoder.decodePayloadSafely(context, pngMismatchedExt, 1440)
        assertNotNull("PNG with .jpg extension should decode cleanly", decodedPng)
        assertEquals(800, decodedPng!!.width)
        decodedPng.recycle()

        val decodedWebp = ResilientImageDecoder.decodePayloadSafely(context, webpNoExt, 1440)
        assertNotNull("WebP with .dat extension should decode cleanly", decodedWebp)
        assertEquals(900, decodedWebp!!.width)
        decodedWebp.recycle()

        val decodedPano = ResilientImageDecoder.decodePayloadSafely(context, panorama, 1440)
        assertNotNull("Wide panorama should downsample safely within budget", decodedPano)
        assertTrue("Panorama width should be bounded <= 1700px, was ${decodedPano!!.width}", decodedPano.width <= 1700)
        assertTrue("Panorama byte allocation should remain bounded", decodedPano.allocationByteCount < 10_000_000)
        decodedPano.recycle()

        // Raw ByteArray payload (e.g., decrypted Telegram Cloud image memory stream)
        val byteStream = ByteArrayOutputStream()
        val src = createDistinctBitmap(640, 480)
        src.compress(Bitmap.CompressFormat.JPEG, 90, byteStream)
        src.recycle()
        val decodedBytes = ResilientImageDecoder.decodePayloadSafely(context, byteStream.toByteArray(), 1080)
        assertNotNull("ByteArray JPEG should decode cleanly", decodedBytes)
        assertEquals(640, decodedBytes!!.width)
        decodedBytes.recycle()
    }

    @Test
    fun resilientImageDecoder_appliesExifOrientationAndSkipsAnimatedContainers() = runTest {
        val rotFile = writeCompressedImage("exif_rot90_", ".jpg", 400, 200, Bitmap.CompressFormat.JPEG)
        val exif = ExifInterface(rotFile.absolutePath)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        exif.saveAttributes()

        val rotated = ResilientImageDecoder.decodePayloadSafely(context, rotFile, 1440)
        assertNotNull("EXIF rotated photo should decode", rotated)
        assertEquals("Rotate 90 should swap width and height to portrait", 200, rotated!!.width)
        assertEquals(400, rotated.height)
        rotated.recycle()

        val flipFile = writeCompressedImage("exif_flip_", ".jpg", 320, 240, Bitmap.CompressFormat.JPEG)
        val flipExif = ExifInterface(flipFile.absolutePath)
        flipExif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_TRANSPOSE.toString())
        flipExif.saveAttributes()
        val transposed = ResilientImageDecoder.decodePayloadSafely(context, flipFile, 1440)
        assertNotNull("EXIF transposed photo should decode", transposed)
        assertEquals(240, transposed!!.width)
        assertEquals(320, transposed.height)
        transposed.recycle()

        // Verify animated GIF & animated WebP are bypassed by ResilientImageDecoder so Coil Gif/ImageDecoder handles animation
        val gifBuf = Buffer().writeUtf8("GIF89a\u0001\u0000\u0001\u0000")
        assertTrue(ResilientImageDecoder.isAnimatedContainer(gifBuf))

        val animWebpBytes = ByteArray(24).apply {
            "RIFF".toByteArray().copyInto(this, 0)
            "WEBP".toByteArray().copyInto(this, 8)
            "VP8X".toByteArray().copyInto(this, 12)
            this[20] = 0x02 // ANIM bit set
        }
        val animWebpBuf = Buffer().write(animWebpBytes)
        assertTrue(ResilientImageDecoder.isAnimatedContainer(animWebpBuf))

        val staticJpegBuf = Buffer().write(rotFile.readBytes())
        assertFalse(ResilientImageDecoder.isAnimatedContainer(staticJpegBuf))
    }

    @Test
    fun streamOnlyDocumentUri_verifiesAndDecodesWithoutSharedTempCollision() = runTest {
        val jpegFile = writeCompressedImage("saf_stream_", ".jpg", 640, 480, Bitmap.CompressFormat.JPEG)
        val jpegBytes = jpegFile.readBytes()

        FakeStreamDocumentProvider.streamsBySegment = mapOf(
            "doc_img" to jpegBytes,
            "doc_empty" to ByteArray(0)
        )
        Robolectric.buildContentProvider(FakeStreamDocumentProvider::class.java)
            .create("com.example.test.docprovider")

        val resolver = MediaStoreUriResolver(context)
        val validStreamUri = Uri.parse("content://com.example.test.docprovider/document/doc_img")
        val emptyStreamUri = Uri.parse("content://com.example.test.docprovider/document/doc_empty")

        assertTrue("Stream-only SAF image URI should verify readable", resolver.verifyUriExistsSync(validStreamUri.toString()))
        assertFalse("Empty stream URI must be rejected", resolver.verifyUriExistsSync(emptyStreamUri.toString()))

        val decoded = ResilientImageDecoder.decodePayloadSafely(context, validStreamUri, 1200)
        assertNotNull("Stream-only SAF URI should decode cleanly", decoded)
        assertEquals(640, decoded!!.width)
        assertEquals(480, decoded.height)
        decoded.recycle()

        val residualTemp = File(context.cacheDir, "viewer_decode_tmp").listFiles().orEmpty()
        assertTrue("Scoped decode temp files must be cleaned up after decode", residualTemp.isEmpty())
    }

    @Test
    fun deviceMediaRepository_preservesUniqueKeyIdentityWhenRecoveringMovedMediaStoreUri() = runTest {
        val app = context as Application
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)

        val payloadFile = writeCompressedImage("moved_orig_", ".jpg", 1024, 768, Bitmap.CompressFormat.JPEG)
        FakeRecoveryProvider.backingFile = payloadFile
        val initialRow = MediaStoreRecoveryAndViewerTest.FakeMediaRow(
            id = 42L,
            displayName = "FAMILY_PORTRAIT.jpg",
            mimeType = "image/jpeg",
            size = payloadFile.length(),
            dateTakenMs = 1_760_000_000_000L,
            dateModifiedSec = 1_760_000_050L,
            dateAddedSec = 1_760_000_050L,
            width = 1024,
            height = 768,
            bucketId = "b_cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/"
        )
        FakeRecoveryProvider.rows = listOf(initialRow)
        Robolectric.buildContentProvider(FakeRecoveryProvider::class.java).create(MediaStore.AUTHORITY)

        val resolver = MediaStoreUriResolver(context)
        val repo = DeviceMediaRepository(context, resolver, DeletedMediaTombstoneStore(context))
        repo.refresh()
        assertEquals(1, repo.mediaItems.value.size)
        val itemBefore = repo.mediaItems.value.first()
        assertEquals("img_42", itemBefore.uniqueKey)

        // Simulate MediaStore re-indexing moved file under ID 905
        FakeRecoveryProvider.rows = listOf(
            initialRow.copy(
                id = 905L,
                bucketId = "b_pictures",
                bucketName = "Pictures",
                relativePath = "Pictures/Restored/"
            )
        )
        val result = repo.verifyOrRecoverDeviceItem(itemBefore, forceRetry = true)
        assertTrue("Expected UriRecoveryResult.Recovered, got $result", result is UriRecoveryResult.Recovered)

        val itemAfter = repo.mediaItems.value.first()
        assertEquals("Pager identity uniqueKey must stay stable across recovery", "img_42", itemAfter.uniqueKey)
        assertEquals(905L, itemAfter.mediaStoreId)
        assertTrue(itemAfter.contentUriString.endsWith("/905"))
    }

    @Test
    fun teleVaultPhotoViewer_opensExactMiddlePhoto_survivesListUpdate_supports60RapidSwipes_and_retriesFailedImage() {
        val sampleFile = writeCompressedImage("viewer_sample_", ".jpg", 400, 300, Bitmap.CompressFormat.JPEG)
        val sampleUri = Uri.fromFile(sampleFile).toString()

        var photosState by mutableStateOf(
            List(65) { idx ->
                MediaItemEntity(
                    id = "photo_$idx",
                    deviceUniqueKey = "img_$idx",
                    localUri = if (idx == 64) {
                        Uri.fromFile(File(context.cacheDir, "initially_missing_retry_photo.jpg")).toString()
                    } else {
                        sampleUri
                    },
                    displayName = "Photo_$idx.jpg",
                    mimeType = "image/jpeg",
                    type = MediaItemType.PHOTO.name,
                    size = sampleFile.length(),
                    width = 400,
                    height = 300,
                    dateTaken = 1_760_000_000_000L - idx * 1000L
                )
            }
        )

        val visitedIds = mutableListOf<String>()
        composeRule.setContent {
            TeleVaultPhotoViewer(
                photos = photosState,
                initialMediaId = "photo_10",
                transferStates = emptyMap(),
                albums = emptyList(),
                hasVaultPin = false,
                vaultBiometricEnabled = false,
                onBack = {},
                onActivePhotoChanged = { visitedIds.add(it.id) },
                onToggleFavorite = {},
                onBackup = {},
                onDownloadToGallery = { error("unused") },
                onCancelDownload = {},
                onPrepareShare = { _, _ -> Result.failure(IllegalStateException("unused")) },
                onCancelShare = {},
                onCleanupShareTemp = {},
                onSaveRotated = { _, _, _ -> Result.success(SavedEditResult(Uri.EMPTY, "copy.jpg", null, null)) },
                onSaveCropped = { _, _, _ -> Result.success(SavedEditResult(Uri.EMPTY, "copy.jpg", null, null)) },
                onUndoEdit = { _, _ -> Result.success(Unit) },
                onMoveToTrash = { _, scope -> Result.success(TrashRestoreSnapshot("t", false, scope)) },
                onRestoreTrash = { Result.success(Unit) },
                onRequestDeviceDelete = { _, _ -> },
                onRename = { _, _ -> },
                onAssignAlbum = { _, _ -> },
                onCreateAlbumAndAssign = { _, _ -> },
                onHideInVault = {},
                onVerifyVaultPin = { true },
                onRefreshGallery = {},
                onNotifyUser = {}
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_viewer_pager").assertIsDisplayed()
        composeRule.onNodeWithText("Photo_10.jpg").assertIsDisplayed()
        composeRule.onNodeWithText("11 / 65").assertIsDisplayed()

        // Dynamically prepend new gallery items -> viewer must remain locked on Photo_10.jpg!
        photosState = listOf(
            photosState.first().copy(id = "photo_new_a", displayName = "NewA.jpg"),
            photosState.first().copy(id = "photo_new_b", displayName = "NewB.jpg")
        ) + photosState
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Photo_10.jpg").assertIsDisplayed()
        composeRule.onNodeWithText("13 / 67").assertIsDisplayed()

        // Perform 55 consecutive swipes forward and back across the 67-item list
        repeat(55) { step ->
            composeRule.onNodeWithTag("photo_viewer_pager").performTouchInput {
                if (step < 52) swipeLeft() else swipeRight()
            }
        }
        composeRule.waitForIdle()
        assertTrue("Expected visitedIds to advance cleanly across swipes", visitedIds.distinct().size >= 3)
        // Missing image box must NOT appear on valid item index ~61
        assertEquals(0, composeRule.onAllNodesWithTag("viewer_photo_error_box").fetchSemanticsNodes().size)

        // Swipe to the initially missing final item (photo_64), verify error UI + retry recovery after file arrives
        repeat(10) {
            composeRule.onNodeWithTag("photo_viewer_pager").performTouchInput { swipeLeft() }
        }
        composeRule.waitForIdle()
        assertEquals("photo_64", visitedIds.lastOrNull())
        // TeleVaultPhotoViewer debounces settled-page checks (120ms) and verifies local URIs on Dispatchers.IO.
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("viewer_photo_error_box").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("viewer_photo_error_box").assertIsDisplayed()
        // If chrome auto-hid during 65+ swipes, reveal chrome or confirm current title
        if (composeRule.onAllNodesWithText("Photo_64.jpg").fetchSemanticsNodes().isEmpty()) {
            composeRule.onNodeWithTag("photo_viewer_pager").performTouchInput {
                click(androidx.compose.ui.geometry.Offset(30f, 30f))
            }
            composeRule.mainClock.advanceTimeBy(450L)
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithText("Photo_64.jpg").assertIsDisplayed()

        val targetMissingFile = File(context.cacheDir, "initially_missing_retry_photo.jpg").also {
            tempFiles.add(it)
            it.writeBytes(sampleFile.readBytes())
        }
        assertTrue(targetMissingFile.exists())
        composeRule.onNodeWithTag("viewer_photo_retry").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("viewer_photo_error_box").fetchSemanticsNodes().isEmpty()
        }
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()
        assertEquals(
            "Error box must disappear after file is restored and retried",
            0,
            composeRule.onAllNodesWithTag("viewer_photo_error_box").fetchSemanticsNodes().size
        )
    }

    @Test
    fun deviceMediaViewer_preservesExactIndex_swipesRapidly_and_handlesRevokedAccess() {
        val sampleFile = writeCompressedImage("dev_sample_", ".jpg", 480, 360, Bitmap.CompressFormat.JPEG)
        val sampleUri = Uri.fromFile(sampleFile).toString()

        val sampleBytes = sampleFile.readBytes()
        val items = List(60) { idx ->
            val itemFile = File(context.cacheDir, "dev_sample_${idx}.jpg").also {
                it.writeBytes(sampleBytes)
                tempFiles.add(it)
            }
            DeviceMediaItem(
                uniqueKey = "img_$idx",
                mediaStoreId = idx.toLong() + 1L,
                contentUriString = Uri.fromFile(itemFile).toString(),
                displayName = "Device_$idx.jpg",
                mimeType = "image/jpeg",
                isVideo = false,
                dateTakenMs = 1_760_000_000_000L - idx * 1000L,
                dateModifiedSec = 1_760_000_000L,
                dateAddedSec = 1_760_000_000L,
                sortTimestampMs = 1_760_000_000_000L - idx * 1000L,
                durationMs = 0L,
                sizeBytes = sampleFile.length(),
                width = 480,
                height = 360,
                bucketId = "b_cam",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/"
            )
        }

        var viewerOpen by mutableStateOf(true)
        var initialKey by mutableStateOf("img_24")

        composeRule.setContent {
            if (viewerOpen) {
                DeviceMediaViewerScreen(
                    initialUniqueKey = initialKey,
                    items = items,
                    onBack = { viewerOpen = false },
                    onUploadToCloud = {},
                    onShareItem = {},
                    onMediaDeleted = {},
                    onNotifyUser = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Device_24.jpg").assertIsDisplayed()
        composeRule.onNodeWithText("25 / 60").assertIsDisplayed()

        // Rapid consecutive horizontal swipes forward & backward
        repeat(50) { idx ->
            composeRule.onNodeWithTag("device_media_viewer_pager").performTouchInput {
                if (idx % 3 != 2) swipeLeft() else swipeRight()
            }
        }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("viewer_photo_error_box").fetchSemanticsNodes().size)

        // Close viewer cleanly and reopen on a different index
        composeRule.onNodeWithTag("device_viewer_back_button").performClick()
        composeRule.waitForIdle()
        assertFalse(viewerOpen)

        initialKey = "img_5"
        viewerOpen = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Device_5.jpg").assertIsDisplayed()
        composeRule.onNodeWithText("6 / 60").assertIsDisplayed()

        // Also check Coil cache key differentiation when URI changes for the same device key
        val keyA = ViewerImageCacheHelper.buildViewerCacheKey("dev_photo_img_5_100_500_${sampleUri.hashCode()}", 1440)
        val keyB = ViewerImageCacheHelper.buildViewerCacheKey("dev_photo_img_5_100_500_${"content://media/external/images/media/999".hashCode()}", 1440)
        assertTrue(keyA != keyB)

        // Verify Android 14+ partial access -> revocation detection
        val partialState = GalleryPermissionHelper.evaluatePermissionState(34) {
            it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        assertEquals(GalleryPermissionState.PARTIAL_GRANTED, partialState)
        val revokedState = GalleryPermissionHelper.evaluatePermissionState(34) { false }
        assertEquals(GalleryPermissionState.DENIED, revokedState)
    }

    class FakeStreamDocumentProvider : ContentProvider() {
        companion object {
            var streamsBySegment: Map<String, ByteArray> = emptyMap()
        }

        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(emptyArray())

        override fun getType(uri: Uri): String = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
            val bytes = streamsBySegment[uri.lastPathSegment]
                ?: throw java.io.FileNotFoundException("Missing stream for $uri")
            val backingDir = File(context!!.cacheDir, "fake_provider_streams").apply { mkdirs() }
            val backing = File.createTempFile("prov_${uri.lastPathSegment}_", ".bin", backingDir).apply {
                deleteOnExit()
                writeBytes(bytes)
            }
            val pfd = ParcelFileDescriptor.open(backing, ParcelFileDescriptor.MODE_READ_ONLY)
            return AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
    }

    class FakeRecoveryProvider : ContentProvider() {
        companion object {
            var backingFile: File? = null
            var rows: List<MediaStoreRecoveryAndViewerTest.FakeMediaRow> = emptyList()
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.BUCKET_ID,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.VOLUME_NAME,
                MediaStore.MediaColumns.IS_PENDING
            )
            val cursor = MatrixCursor(cols)
            val reqId = uri.lastPathSegment?.toLongOrNull()
            val matched = if (reqId != null) rows.filter { it.id == reqId } else rows
            for (row in matched) {
                val vals = cols.map<String, Any?> { col ->
                    when (col) {
                        MediaStore.MediaColumns._ID -> row.id
                        MediaStore.MediaColumns.DISPLAY_NAME -> row.displayName
                        MediaStore.MediaColumns.MIME_TYPE -> row.mimeType
                        MediaStore.MediaColumns.SIZE -> row.size
                        MediaStore.MediaColumns.DATE_TAKEN -> row.dateTakenMs
                        MediaStore.MediaColumns.DATE_MODIFIED -> row.dateModifiedSec
                        MediaStore.MediaColumns.DATE_ADDED -> row.dateAddedSec
                        MediaStore.MediaColumns.WIDTH -> row.width
                        MediaStore.MediaColumns.HEIGHT -> row.height
                        MediaStore.MediaColumns.BUCKET_ID -> row.bucketId
                        MediaStore.MediaColumns.BUCKET_DISPLAY_NAME -> row.bucketName
                        MediaStore.MediaColumns.RELATIVE_PATH -> row.relativePath
                        MediaStore.MediaColumns.VOLUME_NAME -> MediaStore.VOLUME_EXTERNAL_PRIMARY
                        MediaStore.MediaColumns.IS_PENDING -> 0
                        else -> null
                    }
                }.toTypedArray()
                cursor.addRow(vals)
            }
            return cursor
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
            val id = uri.lastPathSegment?.toLongOrNull() ?: return null
            if (rows.none { it.id == id }) throw java.io.FileNotFoundException("No item $uri")
            val f = backingFile ?: throw java.io.FileNotFoundException("No file")
            val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            return AssetFileDescriptor(pfd, 0L, pfd.statSize)
        }

        override fun getType(uri: Uri): String = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
