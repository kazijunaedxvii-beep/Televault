package com.example

import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileEntity
import com.example.storage.MediaPreloadManager
import com.example.sync.SyncConflictResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileIdentityAndViewerIntegrityTest {

    private fun sampleFile(
        internalId: String,
        channelId: Long = -100111222333L,
        messageId: Long = 100L,
        filename: String = "photo.jpg",
        mimeType: String = "image/jpeg",
        fileSize: Long = 1024L,
        sha256: String = "abcdef1234567890",
        versionNumber: Int = 1,
        localCachedPath: String? = null,
        thumbnailLocalPath: String? = null
    ) = CloudFileEntity(
        internalId = internalId,
        telegramChannelId = channelId,
        telegramMessageId = messageId,
        telegramFileId = messageId.toInt(),
        telegramRemoteFileId = "remote_$messageId",
        originalFilename = filename,
        mimeType = mimeType,
        fileSize = fileSize,
        sha256Hash = sha256,
        uploadTimestamp = 1_700_000_000_000L + messageId,
        localCachedPath = localCachedPath,
        thumbnailLocalPath = thumbnailLocalPath,
        versionNumber = versionNumber
    )

    @Test
    fun `identical filenames across different messages and channels produce distinct identity and cache keys`() {
        val fileA = sampleFile(
            internalId = "id_a",
            channelId = -1001L,
            messageId = 10L,
            filename = "IMG_0001.jpg",
            sha256 = "1111aaaa2222bbbb"
        )
        val fileB = sampleFile(
            internalId = "id_b",
            channelId = -1001L,
            messageId = 11L,
            filename = "IMG_0001.jpg",
            sha256 = "3333cccc4444dddd"
        )
        val fileC = sampleFile(
            internalId = "id_c",
            channelId = -1002L,
            messageId = 10L,
            filename = "IMG_0001.jpg",
            sha256 = "5555eeee6666ffff"
        )

        val caches = setOf(
            MediaIdentityUtils.buildDiskCacheFilename(fileA),
            MediaIdentityUtils.buildDiskCacheFilename(fileB),
            MediaIdentityUtils.buildDiskCacheFilename(fileC)
        )
        assertEquals(3, caches.size)

        val thumbs = setOf(
            MediaIdentityUtils.buildThumbnailFilename(fileA),
            MediaIdentityUtils.buildThumbnailFilename(fileB),
            MediaIdentityUtils.buildThumbnailFilename(fileC)
        )
        assertEquals(3, thumbs.size)

        val vaultDecrypted = setOf(
            MediaIdentityUtils.buildVaultDecryptedFilename(fileA),
            MediaIdentityUtils.buildVaultDecryptedFilename(fileB),
            MediaIdentityUtils.buildVaultDecryptedFilename(fileC)
        )
        assertEquals(3, vaultDecrypted.size)

        val sharedTemp = File("/tmp/dummy_preview.jpg")
        val coilKeys = setOf(
            MediaIdentityUtils.coilCacheKey("viewer_orig", fileA, sharedTemp),
            MediaIdentityUtils.coilCacheKey("viewer_orig", fileB, sharedTemp),
            MediaIdentityUtils.coilCacheKey("viewer_orig", fileC, sharedTemp)
        )
        assertEquals(3, coilKeys.size)
    }

    @Test
    fun `forwarded or duplicate caption internalId resolves uniquely without overwriting existing file`() {
        val existingOwner = sampleFile(
            internalId = "shared-uuid",
            channelId = -1001L,
            messageId = 42L,
            filename = "first.jpg"
        )

        val resolvedSame = MediaIdentityUtils.resolveUniqueInternalId(
            preferredId = "shared-uuid",
            channelId = -1001L,
            messageId = 42L,
            existingOwner = existingOwner
        )
        assertEquals("shared-uuid", resolvedSame)

        val resolvedDifferentMessage = MediaIdentityUtils.resolveUniqueInternalId(
            preferredId = "shared-uuid",
            channelId = -1001L,
            messageId = 99L,
            existingOwner = existingOwner
        )
        assertNotEquals("shared-uuid", resolvedDifferentMessage)
        assertTrue(resolvedDifferentMessage.contains("99"))

        val resolvedInBatchCollision = MediaIdentityUtils.resolveUniqueInternalId(
            preferredId = "batch-uuid",
            channelId = -1001L,
            messageId = 105L,
            existingOwner = null,
            inBatchIds = mapOf("batch-uuid" to (-1001L to 104L))
        )
        assertNotEquals("batch-uuid", resolvedInBatchCollision)
    }

    @Test
    fun `cache validation rejects corrupt size, wrong sha256, and stale version token`() {
        val tempDir = Files.createTempDirectory("televault_identity_test").toFile()
        try {
            val contentA = "REAL_IMAGE_A_BYTES_0123456789".toByteArray()
            val contentB = "WRONG_IMAGE_B_BYTES_987654321".toByteArray()
            val shaA = HashUtils.sha256(contentA.inputStream())

            val fileEntityV1 = sampleFile(
                internalId = "img_1",
                channelId = -1005L,
                messageId = 50L,
                filename = "sunset.jpg",
                fileSize = contentA.size.toLong(),
                sha256 = shaA,
                versionNumber = 1
            )

            val v1CacheFile = File(tempDir, MediaIdentityUtils.buildDiskCacheFilename(fileEntityV1))
            v1CacheFile.writeBytes(contentA)

            assertTrue(
                MediaIdentityUtils.validateCachedMediaFile(
                    file = v1CacheFile,
                    expectedSize = fileEntityV1.fileSize,
                    expectedSha256 = shaA,
                    verifySha256 = true
                )
            )
            assertTrue(MediaIdentityUtils.doesCachePathMatchEntityVersion(v1CacheFile.absolutePath, fileEntityV1))

            // Corrupt bytes (same size, wrong SHA-256)
            v1CacheFile.writeBytes(contentB)
            assertFalse(
                MediaIdentityUtils.validateCachedMediaFile(
                    file = v1CacheFile,
                    expectedSize = fileEntityV1.fileSize,
                    expectedSha256 = shaA,
                    verifySha256 = true
                )
            )

            // Wrong file length
            v1CacheFile.writeBytes("SHORT".toByteArray())
            assertFalse(
                MediaIdentityUtils.validateCachedMediaFile(
                    file = v1CacheFile,
                    expectedSize = fileEntityV1.fileSize,
                    expectedSha256 = shaA,
                    verifySha256 = false
                )
            )

            // Version upgrade invalidates v1 cache path token
            val fileEntityV2 = fileEntityV1.copy(versionNumber = 2, telegramMessageId = 51L)
            assertFalse(MediaIdentityUtils.doesCachePathMatchEntityVersion(v1CacheFile.absolutePath, fileEntityV2))
            assertTrue(
                MediaIdentityUtils.hasContentIdentityChanged(
                    old = fileEntityV1,
                    newSize = fileEntityV2.fileSize,
                    newSha256 = fileEntityV2.sha256Hash,
                    newVersion = fileEntityV2.versionNumber,
                    newMessageId = fileEntityV2.telegramMessageId
                )
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `preload planner re-queues files whose cached file fails size or version checks`() {
        val tempDir = Files.createTempDirectory("televault_preload_identity").toFile()
        try {
            val bytes = ByteArray(512) { 42 }
            val sha = HashUtils.sha256(bytes.inputStream())

            val validFile = sampleFile(
                internalId = "valid_1",
                messageId = 1L,
                fileSize = bytes.size.toLong(),
                sha256 = sha,
                versionNumber = 1
            )
            val validCache = File(tempDir, MediaIdentityUtils.buildDiskCacheFilename(validFile)).apply {
                writeBytes(bytes)
            }

            val corruptFile = sampleFile(
                internalId = "corrupt_2",
                messageId = 2L,
                fileSize = 2048L,
                sha256 = "deadbeef",
                versionNumber = 1
            )
            val corruptCache = File(tempDir, MediaIdentityUtils.buildDiskCacheFilename(corruptFile)).apply {
                writeBytes(ByteArray(128))
            }

            val staleVersionFile = sampleFile(
                internalId = "stale_3",
                messageId = 3L,
                fileSize = bytes.size.toLong(),
                sha256 = sha,
                versionNumber = 2
            )
            val staleV1Cache = File(
                tempDir,
                MediaIdentityUtils.buildDiskCacheFilename(staleVersionFile.copy(versionNumber = 1))
            ).apply {
                writeBytes(bytes)
            }

            val items = listOf(
                validFile.copy(localCachedPath = validCache.absolutePath),
                corruptFile.copy(localCachedPath = corruptCache.absolutePath),
                staleVersionFile.copy(localCachedPath = staleV1Cache.absolutePath)
            )

            val plan = MediaPreloadManager.computeViewerPreloadPlan(items, activeIndex = 0, photoRadius = 4)
            val queuedIds = plan.map { it.file.internalId }.toSet()
            assertFalse(queuedIds.contains("valid_1"))
            assertTrue(queuedIds.contains("corrupt_2"))
            assertTrue(queuedIds.contains("stale_3"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `audio metadata keys and multi-device conflict resolution preserve distinct same-name tracks`() {
        val trackA = sampleFile(
            internalId = "audio_1",
            channelId = -1001L,
            messageId = 201L,
            filename = "track.mp3",
            mimeType = "audio/mpeg",
            fileSize = 1000L,
            sha256 = "aaaa1111"
        )
        val trackB = sampleFile(
            internalId = "audio_2",
            channelId = -1001L,
            messageId = 202L,
            filename = "track.mp3",
            mimeType = "audio/mpeg",
            fileSize = 2000L,
            sha256 = "bbbb2222"
        )
        assertNotEquals(MediaIdentityUtils.buildAudioMetaKey(trackA), MediaIdentityUtils.buildAudioMetaKey(trackB))

        val resolved = SyncConflictResolver.resolvePathConflicts(listOf(trackA, trackB))
        assertEquals(2, resolved.size)
        assertTrue(resolved.all { !it.conflictNote.isNullOrBlank() })
    }
}
