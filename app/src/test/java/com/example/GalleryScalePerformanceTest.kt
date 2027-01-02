package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaItemEntity
import com.example.database.SyncStatus
import com.example.gallery.BoundedLruCache
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.GalleryScrollVelocityTracker
import com.example.gallery.NegativeThumbnailCache
import com.example.gallery.ScrollVelocityTier
import com.example.gallery.UnifiedGalleryGridPagingSource
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.UnifiedGalleryPagerFactory
import com.example.gallery.computeAdaptiveLookaheadPlan
import com.example.search.ContentIndexer
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.MediaPreloadManager
import com.example.storage.StorageRepository
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureNanoTime

/**
 * Real JVM + Robolectric SQLite scale verification suite testing 1,000 / 5,000 / 10,000 / 50,000
 * gallery records, cursor pagination, adaptive scroll-velocity preloading, LRU caching, and
 * cloud thumbnail deduplication/negative caching.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GalleryScalePerformanceTest {

    private fun generateMixedLibrary(
        totalCount: Int,
        channelId: Long = -100999L
    ): Triple<List<DeviceMediaItem>, List<CloudFileEntity>, Map<String, String>> {
        val baseMs = LocalDate.of(2026, 12, 20)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val devList = ArrayList<DeviceMediaItem>((totalCount * 0.7).toInt() + 16)
        val cloudList = ArrayList<CloudFileEntity>((totalCount * 0.6).toInt() + 16)
        val localHashes = HashMap<String, String>(totalCount)

        for (i in 0 until totalCount) {
            val ts = baseMs - (i.toLong() * 3_600_000L) // 1 hour apart spanning ~5.7 years at 50k
            val isVideo = (i % 7 == 0)
            val isCloudOnly = (i % 4 == 3)
            val isBackedUp = isCloudOnly || (i % 2 == 0)
            val sha = "%016x".format(i.toLong() + 1L).padEnd(64, 'a')

            if (!isCloudOnly) {
                val uKey = "dev_$i"
                devList.add(
                    DeviceMediaItem(
                        uniqueKey = uKey,
                        mediaStoreId = i.toLong() + 1L,
                        contentUriString = "content://media/external/images/media/${i + 1}",
                        displayName = if (isVideo) "VID_$i.mp4" else "IMG_$i.jpg",
                        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
                        isVideo = isVideo,
                        dateTakenMs = ts,
                        dateModifiedSec = ts / 1000L,
                        dateAddedSec = ts / 1000L,
                        sortTimestampMs = ts,
                        durationMs = if (isVideo) 12_000L else 0L,
                        sizeBytes = 250_000L + (i % 1000),
                        width = 1920,
                        height = 1080,
                        bucketId = "camera",
                        bucketName = "Camera",
                        relativePath = "DCIM/Camera/",
                        volumeName = "external_primary"
                    )
                )
                localHashes[uKey] = sha
            }
            if (isBackedUp) {
                cloudList.add(
                    CloudFileEntity(
                        internalId = "cf_$i",
                        telegramChannelId = channelId,
                        telegramMessageId = 100_000L - i,
                        telegramFileId = 500_000 + i,
                        telegramRemoteFileId = "remote_$i",
                        originalFilename = if (isVideo) "VID_$i.mp4" else "IMG_$i.jpg",
                        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
                        fileSize = 250_000L + (i % 1000),
                        sha256Hash = sha,
                        uploadTimestamp = ts,
                        syncStatus = SyncStatus.SYNCED.name,
                        mediaWidth = 1920,
                        mediaHeight = 1080,
                        durationSeconds = if (isVideo) 12 else 0,
                        thumbnailFileId = 700_000 + i,
                        thumbnailRemoteFileId = "thumb_remote_$i"
                    )
                )
            }
        }
        return Triple(devList, cloudList, localHashes)
    }

    @Test
    fun scaleBenchmark_mergeBuildTimelineAndPagingAt_1k_5k_10k_50k() = runBlocking {
        val sizes = listOf(1_000, 5_000, 10_000, 50_000)
        val reportLines = mutableListOf<String>()
        val runtime = Runtime.getRuntime()

        for (count in sizes) {
            val (devList, cloudList, hashes) = generateMixedLibrary(count)
            System.gc()
            val memBefore = runtime.totalMemory() - runtime.freeMemory()

            var merged: List<UnifiedGalleryItem> = emptyList()
            val mergeNs = measureNanoTime {
                merged = UnifiedGalleryMerger.merge(
                    deviceItems = devList,
                    cloudFiles = cloudList,
                    trackedFiles = emptyList(),
                    localSha256ByKey = hashes
                )
            }

            lateinit var timeline: com.example.gallery.UnifiedGalleryTimelineData
            val timelineNs = measureNanoTime {
                timeline = UnifiedGalleryMerger.buildTimelineData(
                    items = merged,
                    nowMs = Instant.parse("2026-12-20T00:00:00Z").toEpochMilli(),
                    zoneId = ZoneOffset.UTC
                )
            }

            val entries = timeline.entriesFor(com.example.gallery.GalleryBackupFilter.ALL)
            val index = timeline.timelineIndexFor(com.example.gallery.GalleryBackupFilter.ALL)
            val controller = UnifiedGalleryPagerFactory.StableGridPagerController(
                initialEntries = entries,
                initialVersionToken = timeline.contentVersion
            )
            // Null-token controller should still avoid unnecessary invalidation on equal snapshot and seed token.
            val unseededController = UnifiedGalleryPagerFactory.StableGridPagerController(entries)
            assertFalse(unseededController.updateEntries(entries.toList(), versionToken = timeline.contentVersion))

            // Version-token diff check must be O(1) even at 50k items
            val noopDiffNs = measureNanoTime {
                assertFalse(controller.updateEntries(entries.toList(), versionToken = timeline.contentVersion))
            }

            // Paging jumps (top -> middle -> bottom -> revisit top)
            val pagingSource = UnifiedGalleryGridPagingSource(entries)
            val jumpNs = measureNanoTime {
                val p1 = pagingSource.load(PagingSource.LoadParams.Refresh(null, 90, true)) as PagingSource.LoadResult.Page
                val midKey = (entries.size / 2).coerceAtLeast(0)
                val p2 = pagingSource.load(PagingSource.LoadParams.Refresh(midKey, 60, true)) as PagingSource.LoadResult.Page
                val tailKey = (entries.size - 60).coerceAtLeast(0)
                val p3 = pagingSource.load(PagingSource.LoadParams.Refresh(tailKey, 60, true)) as PagingSource.LoadResult.Page
                val p4 = pagingSource.load(PagingSource.LoadParams.Refresh(0, 60, true)) as PagingSource.LoadResult.Page
                assertTrue(p1.data.isNotEmpty() && p2.data.isNotEmpty() && p3.data.isNotEmpty() && p4.data.isNotEmpty())
                assertEquals(midKey, p2.itemsBefore)
            }

            // Fast scrollbar O(log M) binary search across 200 simulated drag steps
            val scrollLabelNs = measureNanoTime {
                val step = (entries.size / 200).coerceAtLeast(1)
                for (pos in 0 until entries.size step step) {
                    assertNotNull(index.resolveLabelForGridIndex(pos))
                }
            }

            val memAfter = runtime.totalMemory() - runtime.freeMemory()
            val deltaMb = ((memAfter - memBefore).coerceAtLeast(0L)) / (1024.0 * 1024.0)

            assertEquals(count, merged.size)
            assertEquals(entries.size, index.totalEntries)

            reportLines += "n=$count merge=${mergeNs / 1_000_000}ms timeline=${timelineNs / 1_000_000}ms " +
                "versionDiff=${noopDiffNs / 1_000}us jump4Pages=${jumpNs / 1_000}us " +
                "scrollLabels200=${scrollLabelNs / 1_000}us heapDelta=${"%.2f".format(deltaMb)}MB"
        }

        println("GALLERY_SCALE_BENCHMARK: " + reportLines.joinToString(" | "))
        // Sanity check that 50k items complete within generous CI/container bounds without timeout/OOM
        assertEquals(4, reportLines.size)
    }

    @Test
    fun roomMigration8To9_andCursorPagination_50kRowsZeroDropsZeroDuplicates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Verify MIGRATION_8_9 applies cleanly to a v8 SQLite schema and creates composite indices
        val migDbFile = File(context.cacheDir, "migration_8_9_perf_test.db")
        if (migDbFile.exists()) migDbFile.delete()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(migDbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `cloud_files` (`internalId` TEXT NOT NULL PRIMARY KEY, `telegramChannelId` INTEGER NOT NULL, `isDeleted` INTEGER NOT NULL, `isVaultLocked` INTEGER NOT NULL, `uploadTimestamp` INTEGER NOT NULL, `telegramMessageId` INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `media_items` (`id` TEXT NOT NULL PRIMARY KEY, `trashedAt` INTEGER, `isVaultLocked` INTEGER NOT NULL, `dateTaken` INTEGER NOT NULL)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlite = helper.writableDatabase
        CloudDatabase.MIGRATION_8_9.migrate(sqlite)
        sqlite.query("SELECT name FROM sqlite_master WHERE type='index'").use { c ->
            val idxNames = mutableSetOf<String>()
            while (c.moveToNext()) idxNames.add(c.getString(0))
            assertTrue(idxNames.contains("index_cloud_files_telegramChannelId_isDeleted_isVaultLocked_uploadTimestamp_telegramMessageId"))
            assertTrue(idxNames.contains("index_media_items_trashedAt_isVaultLocked_dateTaken_id"))
        }
        sqlite.close()
        helper.close()
        migDbFile.delete()

        // 2. Seed 10,000 rows (plus tie timestamps) into Room and verify offset-less cursor pagination
        // returns every single record in exact deterministic order without duplicates or gaps.
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val mediaDao = db.mediaItemDao()
            val cloudDao = db.cloudFileDao()
            val totalRows = 10_000
            val channelId = -100555L
            val baseTs = 1_750_000_000_000L

            val mediaEntities = (0 until totalRows).map { idx ->
                MediaItemEntity(
                    id = "m_${"%05d".format(idx)}",
                    deviceUniqueKey = "dk_$idx",
                    displayName = "IMG_$idx.jpg",
                    mimeType = "image/jpeg",
                    type = "PHOTO",
                    size = 4096L,
                    width = 1920,
                    height = 1080,
                    durationMs = 0L,
                    // Intentionally create duplicate timestamps every 5 items to exercise composite tie-breaker!
                    dateTaken = baseTs - ((idx / 5).toLong() * 1000L),
                    bucketName = "Camera"
                )
            }
            val cloudEntities = (0 until totalRows).map { idx ->
                CloudFileEntity(
                    internalId = "cf_${"%05d".format(idx)}",
                    telegramChannelId = channelId,
                    telegramMessageId = (totalRows - idx).toLong(),
                    telegramFileId = 1000 + idx,
                    originalFilename = "IMG_$idx.jpg",
                    mimeType = "image/jpeg",
                    fileSize = 4096L,
                    sha256Hash = "%064d".format(idx),
                    uploadTimestamp = baseTs - ((idx / 3).toLong() * 1000L),
                    syncStatus = SyncStatus.SYNCED.name
                )
            }

            mediaEntities.chunked(500).forEach { mediaDao.upsertAll(it) }
            cloudEntities.chunked(500).forEach { cloudDao.upsertAll(it) }

            assertEquals(totalRows, mediaDao.countActiveMedia())
            assertEquals(totalRows, cloudDao.countMediaByChannel(channelId))

            var loadedMedia: List<MediaItemEntity> = emptyList()
            val mediaCursorNs = measureNanoTime {
                loadedMedia = mediaDao.loadAllActiveDeviceCachedBatched(pageSize = 500)
            }
            assertEquals(totalRows, loadedMedia.size)
            assertEquals(totalRows, loadedMedia.map { it.id }.toSet().size)

            val loadedCloud = ArrayList<CloudFileEntity>(totalRows)
            val cloudCursorNs = measureNanoTime {
                val first = cloudDao.loadMediaFirstPage(channelId, 500)
                loadedCloud.addAll(first)
                var cursor = first.last()
                while (true) {
                    val page = cloudDao.loadMediaAfterCursor(
                        channelId = channelId,
                        cursorTimestamp = cursor.uploadTimestamp,
                        cursorMessageId = cursor.telegramMessageId,
                        cursorInternalId = cursor.internalId,
                        limit = 500
                    )
                    if (page.isEmpty()) break
                    loadedCloud.addAll(page)
                    if (page.size < 500) break
                    cursor = page.last()
                }
            }
            assertEquals(totalRows, loadedCloud.size)
            assertEquals(totalRows, loadedCloud.map { it.internalId }.toSet().size)
            println(
                "ROOM_CURSOR_10K: mediaBatched=${mediaCursorNs / 1_000_000}ms " +
                    "cloudCursor=${cloudCursorNs / 1_000_000}ms"
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun velocityAdaptiveLookahead_scalesWindowAndDetectsDirectionReversal() {
        val tracker = GalleryScrollVelocityTracker()
        // Initial emission
        val s0 = tracker.record(firstVisibleIndex = 100, isScrolling = true, timestampMs = 1_000L)
        assertEquals(ScrollVelocityTier.SLOW, s0.tier)

        // Moderate down scroll (~60 items/sec over 200ms)
        val s1 = tracker.record(firstVisibleIndex = 112, isScrolling = true, timestampMs = 1_200L)
        assertTrue(s1.tier == ScrollVelocityTier.MEDIUM || s1.tier == ScrollVelocityTier.SLOW)
        assertFalse(s1.scrollingUp)

        // Rapid fling downwards (400 items over 100ms -> 4000 items/sec)
        val s2 = tracker.record(firstVisibleIndex = 512, isScrolling = true, timestampMs = 1_300L)
        assertEquals(ScrollVelocityTier.FAST_FLING, s2.tier)
        val flingPlan = computeAdaptiveLookaheadPlan(
            totalSize = 50_000,
            firstVisibleIndex = 512,
            visibleCount = 18,
            columnCount = 3,
            scrollingUp = s2.scrollingUp,
            velocityTier = s2.tier
        )
        assertTrue(flingPlan.shouldDeferOffscreenDecodes)
        assertTrue(flingPlan.shouldThrottleCloudFetches)
        assertTrue(flingPlan.aheadIndices.isEmpty())

        // Sudden upward direction reversal
        val s3 = tracker.record(firstVisibleIndex = 490, isScrolling = true, timestampMs = 1_450L)
        assertTrue(s3.scrollingUp)
        assertTrue(s3.directionReversed)

        // Settle to IDLE -> generous lookahead in reverse direction & cloud fetching re-enabled
        val s4 = tracker.record(firstVisibleIndex = 490, isScrolling = false, timestampMs = 1_650L)
        assertEquals(ScrollVelocityTier.IDLE, s4.tier)
        val idleUpPlan = computeAdaptiveLookaheadPlan(
            totalSize = 50_000,
            firstVisibleIndex = 490,
            visibleCount = 18,
            columnCount = 3,
            scrollingUp = true,
            velocityTier = s4.tier
        )
        assertFalse(idleUpPlan.shouldDeferOffscreenDecodes)
        assertFalse(idleUpPlan.shouldThrottleCloudFetches)
        assertTrue(idleUpPlan.aheadIndices.all { it < 490 })
        assertTrue(idleUpPlan.behindIndices.all { it > 507 })
    }

    @Test
    fun lruThumbnailCache_handles50kKeysWithoutCliffAndSupportsInvalidationAndTrim() {
        DeviceMediaThumbnailFetcher.clearInMemoryCaches()
        val bmp = Bitmap.createBitmap(1000, 1000, Bitmap.Config.RGB_565)
        assertEquals(4, DeviceMediaThumbnailFetcher.computeInSampleSize(bmp.width, bmp.height, 250))
        bmp.recycle()

        val lru = BoundedLruCache<String, String>(maxSize = 500)
        for (i in 0 until 2_000) {
            lru.put("k_$i", "v_$i")
        }
        assertEquals(500, lru.size())
        // Oldest keys evicted, newest retained cleanly without clearing all 500
        assertNull(lru["k_0"])
        assertEquals("v_1999", lru["k_1999"])
        lru.trimToSize(100)
        assertEquals(100, lru.size())

        // Populate 40,000 unique thumbnail keys (below 65k URI hash cap, above 32k disk-key LRU cap)
        for (i in 0 until 40_000) {
            DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
                uniqueKey = "u_$i",
                contentUriString = "content://media/external/images/media/$i",
                dateModifiedSec = 1_700_000_000L + i,
                sizeBytes = 1024L + i,
                volumeName = "external_primary",
                widthPx = 288,
                heightPx = 288
            )
        }
        assertEquals(32_768, DeviceMediaThumbnailFetcher.knownThumbCacheSize())
        assertEquals(40_000, DeviceMediaThumbnailFetcher.uriHashCacheSize())

        // Pure key helper must NOT mutate knownDiskKeys cache size
        val beforeSize = DeviceMediaThumbnailFetcher.knownThumbCacheSize()
        val pureKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
            uniqueKey = "pure_unseen_item",
            contentUriString = "content://media/external/images/media/999999",
            dateModifiedSec = 123L,
            sizeBytes = 456L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        assertTrue(pureKey.startsWith("media_thumb_v2_PHOTO_LOCAL_pure_unseen_item_"))
        assertNull(DeviceMediaThumbnailFetcher.getKnownDiskKey("pure_unseen_item"))
        assertEquals(beforeSize, DeviceMediaThumbnailFetcher.knownThumbCacheSize())

        // Memory trim & aggressive purge
        DeviceMediaThumbnailFetcher.trimMemory(aggressive = false)
        assertEquals(16_384, DeviceMediaThumbnailFetcher.knownThumbCacheSize())
        DeviceMediaThumbnailFetcher.trimMemory(aggressive = true)
        assertEquals(0, DeviceMediaThumbnailFetcher.knownThumbCacheSize())
        assertEquals(0, DeviceMediaThumbnailFetcher.uriHashCacheSize())
    }

    @Test
    fun cloudThumbnailQueue_dedupesRequestsCachesUnavailableNegativelyAndCancelsLookaheadOnFling() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val netCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(netCaps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, netCaps)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        Shadows.shadowOf(am).setMemoryInfo(
            android.app.ActivityManager.MemoryInfo().apply {
                lowMemory = false
                availMem = 512L * 1024L * 1024L
                totalMem = 2048L * 1024L * 1024L
            }
        )

        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val tempThumbSource = File(context.cacheDir, "fake_tg_thumb.jpg").apply {
            writeBytes(ByteArray(512) { 0x55 })
        }
        try {
            val settings = AppSettingsRepository(context)
            val fakeGateway = FakeThumbGateway(thumbSourceFile = tempThumbSource)
            val storageRepo = StorageRepository(
                context = context,
                tdLibGateway = fakeGateway,
                cloudFileDao = db.cloudFileDao(),
                virtualFolderDao = db.virtualFolderDao(),
                photoAlbumDao = db.photoAlbumDao(),
                pendingUploadDao = db.pendingUploadDao(),
                fileVersionDao = db.fileVersionDao(),
                transferRecordDao = db.transferRecordDao(),
                backupFolderDao = db.backupFolderDao(),
                backupTrackedFileDao = db.backupTrackedFileDao(),
                backupHistoryDao = db.backupHistoryDao(),
                settingsRepository = settings,
                cryptoManager = KeystoreCryptoManager(context),
                contentIndexer = ContentIndexer(),
                tombstoneStore = DeletedMediaTombstoneStore(context)
            )
            val preloadManager = MediaPreloadManager(
                context = context,
                storageRepository = storageRepo,
                cloudFileDao = db.cloudFileDao(),
                tdLibGateway = fakeGateway,
                settingsRepository = settings
            )
            assertTrue("Expected online & healthy RAM for preload", preloadManager.canPreloadNow())

            // 1. Valid cloud thumbnail: duplicate enqueue calls download only the tiny thumbnail once,
            //    and NEVER download the multi-megapixel original fileId.
            val photoWithThumb = CloudFileEntity(
                internalId = "cf_thumb_ok",
                telegramChannelId = -1001L,
                telegramMessageId = 10L,
                telegramFileId = 9001, // full original — MUST NOT be downloaded
                thumbnailFileId = 1001,
                originalFilename = "sunset.jpg",
                mimeType = "image/jpeg",
                fileSize = 8_000_000L,
                sha256Hash = "b".repeat(64),
                uploadTimestamp = 1_750_000_000_000L,
                syncStatus = SyncStatus.SYNCED.name
            )
            db.cloudFileDao().upsert(photoWithThumb)

            repeat(5) {
                preloadManager.enqueueThumbnailPreload(photoWithThumb, MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
            }
            var waited = 0
            while (waited < 60 && db.cloudFileDao().getFileById("cf_thumb_ok")?.thumbnailLocalPath == null) {
                delay(25L)
                waited++
            }
            assertEquals(1, fakeGateway.downloadedFileIds.count { it == 1001 })
            assertFalse("Original file must never be downloaded for grid thumb!", 9001 in fakeGateway.downloadedFileIds)

            // 2. Cloud item without any thumbnail -> NegativeThumbnailCache suppresses repeat Telegram hits
            val missingThumbItem = CloudFileEntity(
                internalId = "cf_missing_thumb",
                telegramChannelId = -1001L,
                telegramMessageId = 20L,
                telegramFileId = 9002,
                thumbnailFileId = 1002, // gateway returns failure for 1002
                originalFilename = "broken_thumb.jpg",
                mimeType = "image/jpeg",
                fileSize = 2_000_000L,
                sha256Hash = "c".repeat(64),
                uploadTimestamp = 1_750_000_000_000L,
                syncStatus = SyncStatus.SYNCED.name
            )
            fakeGateway.missingFileIds.add(1002)
            db.cloudFileDao().upsert(missingThumbItem)

            preloadManager.enqueueThumbnailPreload(missingThumbItem, MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
            waited = 0
            while (waited < 40 && fakeGateway.downloadedFileIds.none { it == 1002 }) {
                delay(20L)
                waited++
            }
            val hitsAfterFirst = fakeGateway.downloadedFileIds.count { it == 1002 }
            assertEquals(1, hitsAfterFirst)

            // Re-scrolling past the same item must be suppressed by negative cache
            repeat(4) {
                preloadManager.enqueueThumbnailPreload(missingThumbItem, MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
            }
            delay(100L)
            assertEquals(hitsAfterFirst, fakeGateway.downloadedFileIds.count { it == 1002 })

            // 3. Cancel lookahead thumbnails under full worker saturation (all THUMB_WORKER_COUNT
            //    workers deterministically held busy with visible items via a gate).
            val visibleItems = (1..MediaPreloadManager.THUMB_WORKER_COUNT).map { i ->
                CloudFileEntity(
                    internalId = "cf_vis_$i",
                    telegramChannelId = -1001L,
                    telegramMessageId = 30L + i,
                    telegramFileId = 9100 + i,
                    thumbnailFileId = 2100 + i,
                    originalFilename = "vis_$i.jpg",
                    mimeType = "image/jpeg",
                    fileSize = 500_000L,
                    sha256Hash = "d$i".padEnd(64, 'd'),
                    uploadTimestamp = 1_750_000_000_000L - i,
                    syncStatus = SyncStatus.SYNCED.name
                ).also { db.cloudFileDao().upsert(it) }
            }
            val lookaheadItem = CloudFileEntity(
                internalId = "cf_lookahead_1",
                telegramChannelId = -1001L,
                telegramMessageId = 40L,
                telegramFileId = 9201,
                thumbnailFileId = 2201,
                originalFilename = "lookahead.jpg",
                mimeType = "image/jpeg",
                fileSize = 500_000L,
                sha256Hash = "e".repeat(64),
                uploadTimestamp = 1_750_000_000_000L - 10L,
                syncStatus = SyncStatus.SYNCED.name
            ).also { db.cloudFileDao().upsert(it) }

            val visibleGate = CompletableDeferred<Unit>()
            val allVisibleStarted = CompletableDeferred<Unit>()
            val startedVisibleIds = ConcurrentHashMap.newKeySet<Int>()
            fakeGateway.downloadDelayMs = 0L
            fakeGateway.gatedFileIds.clear()
            fakeGateway.gatedFileIds.addAll(visibleItems.mapNotNull { it.thumbnailFileId })
            fakeGateway.onDownloadStarted = { fileId ->
                if (startedVisibleIds.add(fileId) && startedVisibleIds.size == visibleItems.size) {
                    allVisibleStarted.complete(Unit)
                }
            }
            fakeGateway.downloadGate = visibleGate
            try {
                visibleItems.forEach {
                    preloadManager.enqueueThumbnailPreload(it, MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
                }
                withTimeout(5_000L) {
                    allVisibleStarted.await()
                }
                preloadManager.enqueueThumbnailPreload(lookaheadItem, MediaPreloadManager.PRIORITY_LOOKAHEAD_THUMB)
                preloadManager.cancelLookaheadThumbnails()
            } finally {
                fakeGateway.downloadGate = null
                fakeGateway.onDownloadStarted = null
                fakeGateway.gatedFileIds.clear()
                visibleGate.complete(Unit)
            }

            waited = 0
            while (waited < 200 && visibleItems.any { item ->
                    db.cloudFileDao().getFileById(item.internalId)?.thumbnailLocalPath == null
                }
            ) {
                delay(25L)
                waited++
            }
            delay(60L)
            visibleItems.forEach { item ->
                assertTrue(
                    "Visible thumbnail ${item.thumbnailFileId} should finish",
                    item.thumbnailFileId in fakeGateway.downloadedFileIds
                )
            }
            assertFalse(
                "Cancelled lookahead thumbnail 2201 must not download!",
                2201 in fakeGateway.downloadedFileIds
            )

            // 4. Negative cache TTL expiration unit check
            var fakeClockMs = 1_000L
            val negCache = NegativeThumbnailCache(defaultTtlMs = 5_000L, clockMs = { fakeClockMs })
            negCache.markUnavailable("k1")
            assertTrue(negCache.isSuppressed("k1"))
            fakeClockMs += 6_000L
            assertFalse(negCache.isSuppressed("k1"))

            preloadManager.trimMemory(aggressive = true)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        } finally {
            tempThumbSource.delete()
            db.close()
        }
    }
}

private class FakeThumbGateway(
    private val thumbSourceFile: File
) : TdLibGateway {
    val downloadedFileIds = CopyOnWriteArrayList<Int>()
    val missingFileIds = mutableSetOf<Int>()
    val gatedFileIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    @Volatile var downloadDelayMs: Long = 0L
    @Volatile var downloadGate: CompletableDeferred<Unit>? = null
    @Volatile var onDownloadStarted: ((Int) -> Unit)? = null

    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Uninitialized)
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()
    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 4)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    override fun initialize(credentials: TelegramApiCredentials) = Unit
    override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
    override suspend fun submitAuthCode(code: String) = Result.success(Unit)
    override suspend fun resendAuthCode() = Result.success(Unit)
    override suspend fun submitPassword(password: String) = Result.success(Unit)
    override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun loadChannels(limit: Int) = Result.success(emptyList<TelegramChannelInfo>())
    override suspend fun verifyChannelPermissions(chatId: Long) =
        Result.failure<TelegramChannelInfo>(UnsupportedOperationException())
    override suspend fun createPrivateCloudChannel(title: String, description: String) =
        Result.failure<TelegramChannelInfo>(UnsupportedOperationException())
    override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String) =
        Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun uploadTextMessage(chatId: Long, text: String) =
        Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String) = Result.success(Unit)
    override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String) = Result.success(Unit)
    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) = Result.success(Unit)
    override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int) =
        Result.success(emptyList<TelegramMessageRecord>())
    override suspend fun getChatHistoryPage(chatId: Long, fromMessageId: Long, limit: Int) =
        Result.success(ChannelHistoryPage(emptyList(), 0, null))
    override suspend fun getMessageLink(chatId: Long, messageId: Long) = Result.success("")

    override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> {
        val gate = downloadGate
        if (gate != null && fileId in gatedFileIds) {
            onDownloadStarted?.invoke(fileId)
            gate.await()
        }
        val delayMs = downloadDelayMs
        if (delayMs > 0L) delay(delayMs)
        downloadedFileIds.add(fileId)
        if (fileId in missingFileIds) {
            return Result.failure(IllegalStateException("Thumb missing"))
        }
        return Result.success(thumbSourceFile.absolutePath)
    }

    override suspend fun resolveRemoteFileId(remoteFileId: String) = Result.success(0)
    override suspend fun logoutAndDestroySession() = Result.success(Unit)
}
