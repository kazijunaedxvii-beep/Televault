package com.example

import com.example.backup.BackupDiffAction
import com.example.backup.BackupDiffEngine
import com.example.backup.ScannedSafFile
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.gallery.MediaViewerMetadataHelper
import com.example.storage.CloudMetadataCodec
import com.example.storage.FileMetadataPayload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

class SmartBackupEngineTest {

    private val treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"

    private fun scanned(
        relPath: String,
        size: Long = 1024L,
        mtime: Long = 1000L,
        mime: String = "application/pdf",
        uri: String = "content://doc/${relPath.hashCode()}"
    ): ScannedSafFile {
        val segments = relPath.split('/').dropLast(1)
        val name = relPath.substringAfterLast('/')
        return ScannedSafFile(
            sourceUri = uri,
            treeUri = treeUri,
            relativePath = relPath,
            directorySegments = segments,
            fileName = name,
            mimeType = mime,
            fileSize = size,
            lastModified = mtime
        )
    }

    private fun tracked(
        relPath: String,
        sha256: String,
        size: Long = 1024L,
        mtime: Long = 1000L,
        status: BackupFileStatus = BackupFileStatus.BACKED_UP,
        cloudId: String? = "cf_${relPath.hashCode()}",
        uri: String = "content://doc/${relPath.hashCode()}"
    ): BackupTrackedFileEntity {
        return BackupTrackedFileEntity(
            sourceUri = uri,
            treeUri = treeUri,
            relativePath = relPath,
            fileName = relPath.substringAfterLast('/'),
            mimeType = "application/pdf",
            fileSize = size,
            lastModified = mtime,
            sha256Hash = sha256,
            cloudFileInternalId = cloudId,
            status = status.name
        )
    }

    @Test
    fun `detects new files recursively across nested subfolders while excluding dot-hidden entries`() = runBlocking {
        val candidates = listOf(
            scanned("Documents/University/Notes.pdf", size = 5000L),
            scanned("Documents/University/Sem2/Slides/Lecture1.pptx", size = 12000L),
            scanned("Documents/.hidden/config.env", size = 128L, mime = "text/plain"),
            scanned("DCIM/.thumbnails/thumb_1.jpg", size = 1024L, mime = "image/jpeg"),
            scanned("Camera/empty.png", size = 0L, mime = "image/png")
        ).filterNot {
            BackupDiffEngine.shouldExcludeFromScan(
                relativePath = it.relativePath,
                fileName = it.fileName,
                mimeType = it.mimeType,
                fileSize = it.fileSize,
                excludePatternsRaw = ""
            )
        }

        val actions = BackupDiffEngine.computeDiff(
            scannedFiles = candidates,
            existingTracked = emptyList(),
            computeSha256 = { "sha_${it.fileName}" }
        )

        assertEquals(2, actions.size)
        assertTrue(actions.all { it is BackupDiffAction.NewFile })
        assertEquals("Documents/University/Notes.pdf", (actions[0] as BackupDiffAction.NewFile).scanned.relativePath)
    }

    @Test
    fun `dot-prefixed hidden files and folders are always excluded even when patterns are blank`() {
        assertTrue(BackupDiffEngine.isExcludedByUser("Documents/.nomedia", ".nomedia", ""))
        assertTrue(BackupDiffEngine.isExcludedByUser("Pictures/.hidden/vacation.jpg", "vacation.jpg", ""))
        assertFalse(BackupDiffEngine.isExcludedByUser("Documents/Photo.jpg", "Photo.jpg", "*.tmp, *.bak"))
        assertTrue(BackupDiffEngine.isExcludedByUser("Documents/cache/temp.tmp", "temp.tmp", "*.tmp, *.bak"))
        assertTrue(BackupDiffEngine.isExcludedByUser("Documents/.Trash/old.pdf", "old.pdf", ""))
    }

    @Test
    fun `unchanged files skip hashing and prevent duplicate uploads`() = runBlocking {
        var shaCalls = 0
        val f1 = scanned("Documents/University/Notes.pdf", size = 4096L, mtime = 5555L)
        val existing = listOf(
            tracked("Documents/University/Notes.pdf", sha256 = "abc123", size = 4096L, mtime = 5555L)
        )

        val actions = BackupDiffEngine.computeDiff(
            scannedFiles = listOf(f1),
            existingTracked = existing,
            computeSha256 = {
                shaCalls++
                "abc123"
            }
        )

        assertEquals(0, shaCalls)
        assertEquals(1, actions.size)
        assertTrue(actions.first() is BackupDiffAction.Unchanged)
    }

    @Test
    fun `modified file triggers re-upload while timestamp-only touch updates without upload`() = runBlocking {
        val modified = scanned("Documents/Report.docx", size = 9000L, mtime = 2000L)
        val touched = scanned("Documents/Static.pdf", size = 3000L, mtime = 9999L)
        val existing = listOf(
            tracked("Documents/Report.docx", sha256 = "old_hash", size = 8000L, mtime = 1000L),
            tracked("Documents/Static.pdf", sha256 = "same_hash", size = 3000L, mtime = 1000L)
        )

        val actions = BackupDiffEngine.computeDiff(
            scannedFiles = listOf(modified, touched),
            existingTracked = existing,
            computeSha256 = {
                if (it.fileName == "Report.docx") "new_hash" else "same_hash"
            }
        )

        assertEquals(2, actions.size)
        assertTrue(actions[0] is BackupDiffAction.ModifiedFile)
        assertEquals("new_hash", (actions[0] as BackupDiffAction.ModifiedFile).newSha256)
        assertTrue(actions[1] is BackupDiffAction.TimestampOnlyUpdate)
    }

    @Test
    fun `renamed or moved file matches by sha256 and size without triggering duplicate upload`() = runBlocking {
        val movedScanned = scanned(
            relPath = "Documents/Archive/2026/Tax_Final.pdf",
            size = 64000L,
            mtime = 2000L,
            uri = "content://doc/new_uri_99"
        )
        val oldTracked = tracked(
            relPath = "Documents/Tax_Draft.pdf",
            sha256 = "identical_sha256_value",
            size = 64000L,
            mtime = 1000L,
            uri = "content://doc/old_uri_11"
        )

        val actions = BackupDiffEngine.computeDiff(
            scannedFiles = listOf(movedScanned),
            existingTracked = listOf(oldTracked),
            computeSha256 = { "identical_sha256_value" }
        )

        assertEquals(1, actions.size)
        val renamed = actions.first() as BackupDiffAction.RenamedOrMovedFile
        assertEquals("Documents/Tax_Draft.pdf", renamed.oldTracked.relativePath)
        assertEquals("Documents/Archive/2026/Tax_Final.pdf", renamed.scanned.relativePath)
    }

    @Test
    fun `locally removed file produces DeletedLocally while preserving cloud record`() = runBlocking {
        val existing = listOf(
            tracked("Documents/DeletedOnPhone.zip", sha256 = "hash_zip", size = 2048L)
        )

        val actions = BackupDiffEngine.computeDiff(
            scannedFiles = emptyList(),
            existingTracked = existing,
            computeSha256 = { null }
        )

        assertEquals(1, actions.size)
        assertTrue(actions.first() is BackupDiffAction.DeletedLocally)
    }

    @Test
    fun `chunked streaming sha256AndCopy handles large multi-megabyte stream with exact checksum`() {
        val totalSize = 6 * 1024 * 1024 + 137 // ~6 MB unaligned stream
        val syntheticStream = object : InputStream() {
            var remaining = totalSize
            override fun read(): Int {
                if (remaining <= 0) return -1
                remaining--
                return (remaining and 0xFF)
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val toRead = minOf(len, remaining)
                for (i in 0 until toRead) {
                    b[off + i] = ((remaining - i) and 0xFF).toByte()
                }
                remaining -= toRead
                return toRead
            }
        }

        val sink = ByteArrayOutputStream()
        val copyResult = HashUtils.sha256AndCopy(syntheticStream, sink)

        assertEquals(totalSize.toLong(), copyResult.bytesCopied)
        assertEquals(totalSize, sink.size())

        val directVerifySha = HashUtils.sha256(ByteArrayInputStream(sink.toByteArray()))
        assertEquals(directVerifySha, copyResult.sha256)
    }

    @Test
    fun `caption metadata preserves original filename quality fields and relative folder path`() {
        val payload = FileMetadataPayload(
            internalId = "backup-vid-1",
            originalFilename = "4K_Master_HDR.mp4",
            mimeType = "video/mp4",
            fileSize = 420_000_000L,
            sha256Hash = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            uploadTimestamp = 1800000000000L,
            folderId = "fld-4",
            folderName = "Media",
            relativePath = "DCIM/Trip/4K_Master_HDR.mp4",
            mediaWidth = 3840,
            mediaHeight = 2160,
            durationSeconds = 95
        )
        val encoded = CloudMetadataCodec.encodeFileCaption(payload)
        val decoded = CloudMetadataCodec.decodeFileCaption(encoded)

        assertNotNull(decoded)
        assertEquals("DCIM/Trip/4K_Master_HDR.mp4", decoded?.relativePath)
        assertEquals("4K_Master_HDR.mp4", decoded?.originalFilename)
        assertEquals(420_000_000L, decoded?.fileSize)
        assertEquals(3840, decoded?.mediaWidth)
        assertEquals(2160, decoded?.mediaHeight)
    }

    @Test
    fun `deeply nested relative path caption stays within Telegram 1024 char limit and decodes cleanly`() {
        val deepPath = "DCIM/" + (1..25).joinToString("/") { "NestedSubfolderLevel_$it" } + "/IMG_Original.heic"
        val payload = FileMetadataPayload(
            internalId = "photo-deep-1",
            originalFilename = "IMG_Original.heic",
            mimeType = "image/heic",
            fileSize = 8_540_221L,
            sha256Hash = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            uploadTimestamp = 1600000000000L,
            folderId = "fld-deep",
            folderName = "VeryLongFolderLabel",
            relativePath = deepPath,
            albumName = "ArchiveAlbum"
        )
        val encoded = CloudMetadataCodec.encodeFileCaption(payload)
        assertTrue(encoded.length <= 1024)
        val decoded = CloudMetadataCodec.decodeFileCaption(encoded)
        assertNotNull(decoded)
        assertEquals("photo-deep-1", decoded?.internalId)
        assertEquals("IMG_Original.heic", decoded?.originalFilename)
    }

    @Test
    fun `detects old pre-existing photos of all formats regardless of timestamp`() = runBlocking {
        val oldTimestamp = 1546300800000L // Jan 2019 photo predating app installation
        val scannedPhotos = listOf(
            scanned("Camera/2019/IMG_20190101.jpg", size = 3_200_000L, mtime = oldTimestamp, mime = "image/jpeg"),
            scanned("Camera/2021/Portrait.heic", size = 4_100_000L, mtime = oldTimestamp, mime = "image/heic"),
            scanned("Camera/Screenshots/UI.png", size = 1_500_000L, mtime = oldTimestamp, mime = "image/png"),
            scanned("Camera/Stickers/Anim.webp", size = 420_000L, mtime = oldTimestamp, mime = "image/webp"),
            scanned("Camera/Scan.bmp", size = 2_100_000L, mtime = oldTimestamp, mime = "image/bmp"),
            scanned("Camera/Loop.gif", size = 900_000L, mtime = oldTimestamp, mime = "image/gif")
        )

        val actions = BackupDiffEngine.computeDiff(
            scannedFiles = scannedPhotos,
            existingTracked = emptyList(),
            computeSha256 = { "sha_${it.fileName}" }
        )

        assertEquals(6, actions.size)
        assertTrue(actions.all { it is BackupDiffAction.NewFile })
    }

    @Test
    fun `hidden and blank image filters catch dot files, dot folders, zero-byte images, and uniform pixels`() {
        assertTrue(CloudHiddenFilter.isHiddenDotEntry(".DS_Store", null))
        assertTrue(CloudHiddenFilter.isHiddenDotEntry("photo.jpg", "DCIM/.thumbnails/photo.jpg"))
        assertFalse(CloudHiddenFilter.isHiddenDotEntry("IMG_2026.jpg", "DCIM/Camera/IMG_2026.jpg"))

        assertTrue(CloudHiddenFilter.isBlankImageMetadata("image/jpeg", 0L, "blank.jpg"))
        assertTrue(CloudHiddenFilter.isBlankImageMetadata("application/octet-stream", 0L, "zero.png"))
        assertFalse(CloudHiddenFilter.isBlankImageMetadata("image/jpeg", 2048L, "valid.jpg"))
        assertFalse(CloudHiddenFilter.isBlankImageMetadata("text/plain", 0L, "note.txt"))

        val solidWhite = IntArray(64) { 0xFFFFFFFF.toInt() }
        val transparent = IntArray(64) { 0x00000000 }
        val varied = IntArray(64) { idx -> if (idx % 2 == 0) 0xFF102030.toInt() else 0xFFD0E0F0.toInt() }
        assertTrue(CloudHiddenFilter.isBlankBitmapPixels(solidWhite))
        assertTrue(CloudHiddenFilter.isBlankBitmapPixels(transparent))
        assertFalse(CloudHiddenFilter.isBlankBitmapPixels(varied))
    }

    @Test
    fun `viewer metadata helper formats exif date, format labels, storage location, and pan clamp`() {
        assertEquals("JPEG", MediaViewerMetadataHelper.resolveFormatLabel("image/jpeg", "IMG_1.jpg"))
        assertEquals("MP4", MediaViewerMetadataHelper.resolveFormatLabel("video/mp4", "Clip.mp4"))
        assertEquals("HEIC", MediaViewerMetadataHelper.resolveFormatLabel("application/octet-stream", "Live.heic"))

        val exifMillis = MediaViewerMetadataHelper.parseExifDateMillis("2025:08:14 17:32:10")
        assertNotNull(exifMillis)
        val extracted = MediaViewerMetadataHelper.extractCapturedDateFromSummary("Google Pixel 9 • Captured: 2025:08:14 17:32:10 • f/1.7")
        assertNotNull(extracted)

        val (cx, cy) = MediaViewerMetadataHelper.clampPanOffset(5000f, -5000f, scale = 2f, containerWidth = 1000f, containerHeight = 2000f)
        assertEquals(500f, cx)
        assertEquals(-1000f, cy)
        assertEquals(0f to 0f, MediaViewerMetadataHelper.clampPanOffset(120f, 90f, scale = 1f, containerWidth = 1000f, containerHeight = 2000f))

        val entity = CloudFileEntity(
            internalId = "p1",
            telegramChannelId = -100123456L,
            telegramMessageId = 777L,
            originalFilename = "Sunset.jpg",
            mimeType = "image/jpeg",
            fileSize = 2_000_000L,
            sha256Hash = "h",
            uploadTimestamp = 1700000000000L,
            relativePath = "DCIM/Camera/Sunset.jpg"
        )
        val location = MediaViewerMetadataHelper.buildStorageLocationLabel(entity, "My TeleVault", -100123456L, null)
        assertTrue(location.contains("My TeleVault (-100123456)"))
        assertTrue(location.contains("DCIM/Camera"))
        assertTrue(location.contains("Msg #777"))
    }
}
