package com.example

import com.example.core.util.FastDateFormatter
import com.example.core.util.VerifiedMediaPathCache
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.sync.SyncConflictResolver
import com.example.telegram.TtlAsyncCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class PerformanceOptimizationTest {

    @Test
    fun `FastDateFormatter formats relative and calendar dates accurately`() {
        val zone = ZoneId.of("UTC")
        val nowZoned = ZonedDateTime.of(2026, 12, 12, 14, 30, 0, 0, zone)
        val nowMs = nowZoned.toInstant().toEpochMilli()
        val todayMs = nowZoned.minusHours(2).toInstant().toEpochMilli()
        val yesterdayMs = nowZoned.minusDays(1).toInstant().toEpochMilli()
        val olderMs = ZonedDateTime.of(2026, 11, 20, 9, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals("today", FastDateFormatter.formatRelativeFileDate(todayMs, nowMs, zone))
        assertEquals("yesterday", FastDateFormatter.formatRelativeFileDate(yesterdayMs, nowMs, zone))
        assertEquals("20 Nov", FastDateFormatter.formatRelativeFileDate(olderMs, nowMs, zone))

        assertEquals("Today", FastDateFormatter.formatHomeMosaicDateLabel(todayMs, nowMs, zone))
        assertEquals("Yesterday", FastDateFormatter.formatHomeMosaicDateLabel(yesterdayMs, nowMs, zone))
        assertEquals("20 November", FastDateFormatter.formatHomeMosaicDateLabel(olderMs, nowMs, zone))

        val todayDate = LocalDate.of(2026, 12, 12)
        val yesterdayDate = todayDate.minusDays(1)
        assertEquals("Today", FastDateFormatter.formatPhotoDayHeader(todayMs, todayDate, yesterdayDate, zone))
        assertEquals("Yesterday", FastDateFormatter.formatPhotoDayHeader(yesterdayMs, todayDate, yesterdayDate, zone))
    }

    @Test
    fun `VerifiedMediaPathCache caches validity and invalidates entries cleanly`() {
        VerifiedMediaPathCache.clear()
        val path = "/tmp/televault_perf_test_thumb.jpg"

        assertNull(VerifiedMediaPathCache.peekIfKnownValid(path))
        VerifiedMediaPathCache.markValidity(path, true)
        assertEquals(true, VerifiedMediaPathCache.peekIfKnownValid(path))

        VerifiedMediaPathCache.invalidate(path)
        assertNull(VerifiedMediaPathCache.peekIfKnownValid(path))
        assertEquals(false, VerifiedMediaPathCache.peekIfKnownValid(""))
    }

    @Test
    fun `TtlAsyncCache deduplicates concurrent callers and respects TTL and invalidation`() = runBlocking {
        val fakeNow = AtomicLong(1_000L)
        val calls = AtomicInteger(0)
        val cache = TtlAsyncCache<String, String>(
            ttlMs = 5_000L,
            maxEntries = 16,
            nowMs = { fakeNow.get() }
        )

        // 6 concurrent callers for the same key should trigger only 1 loader execution
        val concurrentResults = (1..6).map {
            async {
                cache.getOrLoad("doc_1") {
                    calls.incrementAndGet()
                    delay(40)
                    Result.success("payload_v1")
                }
            }
        }.awaitAll()

        assertEquals(1, calls.get())
        assertTrue(concurrentResults.all { it.getOrNull() == "payload_v1" })

        // Warm cache hit within TTL
        val cachedHit = cache.getOrLoad("doc_1") {
            calls.incrementAndGet()
            Result.success("payload_v2")
        }
        assertEquals("payload_v1", cachedHit.getOrNull())
        assertEquals(1, calls.get())

        // After TTL expires, loader is called again
        fakeNow.addAndGet(6_000L)
        val refreshed = cache.getOrLoad("doc_1") {
            calls.incrementAndGet()
            Result.success("payload_v3")
        }
        assertEquals("payload_v3", refreshed.getOrNull())
        assertEquals(2, calls.get())

        // Explicit invalidation forces reload immediately
        cache.invalidate("doc_1")
        val afterInvalidate = cache.getOrLoad("doc_1") {
            calls.incrementAndGet()
            Result.success("payload_v4")
        }
        assertEquals("payload_v4", afterInvalidate.getOrNull())
        assertEquals(3, calls.get())
    }

    @Test
    fun `TtlAsyncCache does not repopulate cache from stale in-flight load after invalidation`() = runBlocking {
        val fakeNow = AtomicLong(1_000L)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val cache = TtlAsyncCache<String, String>(
            ttlMs = 5_000L,
            maxEntries = 16,
            nowMs = { fakeNow.get() }
        )

        val firstCall = async {
            cache.getOrLoad("doc_race") {
                firstStarted.complete(Unit)
                releaseFirst.await()
                Result.success("stale_value")
            }
        }
        firstStarted.await()

        cache.invalidate("doc_race")

        val postInvalidate = cache.getOrLoad("doc_race") {
            Result.success("fresh_value")
        }
        assertEquals("fresh_value", postInvalidate.getOrNull())

        releaseFirst.complete(Unit)
        assertEquals("stale_value", firstCall.await().getOrNull())

        val subsequent = cache.getOrLoad("doc_race") {
            Result.success("should_not_load")
        }
        assertEquals("fresh_value", subsequent.getOrNull())
    }

    @Test
    fun `SyncConflictResolver computeChangedEntities skips no-op sync passes and returns only diffs`() {
        val f1 = sampleEntity("id-1", messageId = 101L, name = "photo_1.jpg", sha = "aaa")
        val f2 = sampleEntity("id-2", messageId = 102L, name = "notes.pdf", sha = "bbb")
        val existing = listOf(f1, f2)

        // Identical synced batch -> empty diff (skips Room upsertAll)
        val noOpDiff = SyncConflictResolver.computeChangedEntities(
            existing = existing,
            merged = listOf(f1.copy(), f2.copy())
        )
        assertTrue(noOpDiff.isEmpty())

        // 1 new file added alongside unchanged existing file -> only the new file is returned
        val f3 = sampleEntity("id-3", messageId = 103L, name = "video.mp4", sha = "ccc")
        val incrementalDiff = SyncConflictResolver.computeChangedEntities(
            existing = existing,
            merged = listOf(f1.copy(), f3)
        )
        assertEquals(listOf(f3), incrementalDiff)
    }

    private fun sampleEntity(
        internalId: String,
        messageId: Long,
        name: String,
        sha: String
    ): CloudFileEntity = CloudFileEntity(
        internalId = internalId,
        telegramChannelId = -1001234567890L,
        telegramMessageId = messageId,
        telegramFileId = 10,
        telegramRemoteFileId = "remote_$messageId",
        originalFilename = name,
        mimeType = "application/octet-stream",
        fileSize = 1024L,
        sha256Hash = sha,
        uploadTimestamp = 1_700_000_000_000L,
        folderId = null,
        relativePath = null,
        albumId = null,
        thumbnailLocalPath = null,
        thumbnailFileId = null,
        thumbnailRemoteFileId = null,
        localCachedPath = null,
        isOfflinePinned = false,
        mediaWidth = 0,
        mediaHeight = 0,
        durationSeconds = 0,
        syncStatus = SyncStatus.SYNCED.name,
        isFavorite = false,
        lastViewedAt = 0L,
        isDeleted = false,
        deletedAt = null,
        isVaultLocked = false,
        isClientEncrypted = false,
        ocrText = null,
        aiLabels = null,
        exifSummary = null,
        versionNumber = 1,
        conflictNote = null
    )
}
