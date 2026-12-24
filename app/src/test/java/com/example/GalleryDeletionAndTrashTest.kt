package com.example

import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.app.RemoteAction
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.util.VerifiedMediaPathCache
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.gallery.DeleteBatchPlan
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.GalleryBackupFilter
import com.example.gallery.MediaDeletionCoordinator
import com.example.gallery.MediaDeletionState
import com.example.gallery.MediaStoreUriResolver
import com.example.gallery.PlatformMediaTrashHelper
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.search.ContentIndexer
import com.example.storage.CloudOperationsRepository
import com.example.storage.DeleteMediaScope
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.MediaRepository
import com.example.storage.StorageRepository
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GalleryDeletionAndTrashTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private lateinit var cryptoManager: KeystoreCryptoManager

    private class FakeTdLibGateway(
        var slowCaptionDelayMs: Long = 0L
    ) : TdLibGateway {
        private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
        override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
        private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
        override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()
        private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 8)
        override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

        override fun initialize(credentials: TelegramApiCredentials) {}
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> = Result.success(Unit)
        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> = Result.failure(UnsupportedOperationException())
        override suspend fun refreshRemoteFileId(remoteFileId: String): Result<Int> = Result.success(100)
        override suspend fun getMessage(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> = Result.success(null)
        override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> = Result.success(null)
        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> {
            if (slowCaptionDelayMs > 0L) delay(slowCaptionDelayMs)
            return Result.success(Unit)
        }
        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> = Result.success(Unit)
        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> = Result.success(emptyList())
        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }

    /** Fake ContentProvider simulating recoverable security grants, FileNotFound, and active/trashed rows. */
    class FakeMediaDeleteProvider : ContentProvider() {
        companion object {
            const val AUTHORITY = "com.example.test.mediadelete"
            val activePaths = mutableSetOf("/media/1", "/media/2", "/media/4")
            val trashedPaths = mutableSetOf<String>()
            val requiresRecoverableOnce = mutableSetOf("/media/2")
            val missingPaths = mutableSetOf("/media/3")
            val forbiddenPaths = mutableSetOf("/media/5")

            fun reset() {
                activePaths.clear()
                activePaths.addAll(listOf("/media/1", "/media/2", "/media/4"))
                trashedPaths.clear()
                requiresRecoverableOnce.clear()
                requiresRecoverableOnce.add("/media/2")
                missingPaths.clear()
                missingPaths.add("/media/3")
                forbiddenPaths.clear()
                forbiddenPaths.add("/media/5")
            }

            fun uriFor(path: String): Uri = Uri.parse("content://$AUTHORITY$path")
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val path = uri.path.orEmpty()
            val cursor = MatrixCursor(
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED)
            )
            if (path in activePaths) {
                cursor.addRow(arrayOf<Any>(1L, 0))
            } else if (path in trashedPaths) {
                cursor.addRow(arrayOf<Any>(1L, 1))
            }
            return cursor
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val path = uri.path.orEmpty()
            if (path in forbiddenPaths) {
                throw SecurityException("Permission permanently denied for $path")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && requiresRecoverableOnce.remove(path)) {
                val pending = PendingIntent.getActivity(
                    context,
                    100,
                    Intent("com.example.TEST_RECOVER"),
                    PendingIntent.FLAG_IMMUTABLE
                )
                val action = RemoteAction(
                    Icon.createWithContentUri("content://dummy/icon"),
                    "Allow",
                    "Allow delete",
                    pending
                )
                throw RecoverableSecurityException(SecurityException("Needs user consent"), "Allow delete?", action)
            }
            if (path in missingPaths) {
                throw FileNotFoundException("Missing $path")
            }
            return if (activePaths.remove(path)) 1 else 0
        }

        override fun getType(uri: Uri): String? = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cryptoManager = KeystoreCryptoManager(context)
        FakeMediaDeleteProvider.reset()
        DeviceMediaThumbnailFetcher.clearInMemoryCaches()
        DeviceMediaThumbnailFetcher.isDeviceKeyDeletedGuard = null
        VerifiedMediaPathCache.clear()
    }

    @After
    fun tearDown() {
        DeviceMediaThumbnailFetcher.isDeviceKeyDeletedGuard = null
        DeviceMediaThumbnailFetcher.clearInMemoryCaches()
        db.close()
    }

    private fun devItem(
        key: String,
        name: String = "IMG_$key.jpg",
        bucket: String = "Camera",
        isVideo: Boolean = false
    ) = DeviceMediaItem(
        uniqueKey = key,
        mediaStoreId = key.hashCode().toLong(),
        contentUriString = "content://media/external/images/media/${key.hashCode()}",
        displayName = name,
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        isVideo = isVideo,
        dateTakenMs = 1_760_000_000_000L,
        dateModifiedSec = 1_760_000_000L,
        dateAddedSec = 1_760_000_000L,
        sortTimestampMs = 1_760_000_000_000L,
        durationMs = if (isVideo) 15_000L else 0L,
        sizeBytes = 1024L,
        width = 1920,
        height = 1080,
        bucketId = "b_$bucket",
        bucketName = bucket
    )

    private fun cloudEntity(
        id: String,
        name: String = "Cloud_$id.jpg",
        sha: String = "sha_$id"
    ): CloudFileEntity {
        val positiveHash = kotlin.math.abs(id.hashCode().toLong()).coerceAtLeast(1L)
        return CloudFileEntity(
            internalId = id,
            telegramChannelId = -1001L,
            telegramMessageId = positiveHash + 100L,
            telegramFileId = (positiveHash + 1000L).toInt(),
            originalFilename = name,
            mimeType = "image/jpeg",
            fileSize = 2048L,
            sha256Hash = sha,
            uploadTimestamp = 1_760_000_100_000L,
            syncStatus = com.example.database.SyncStatus.SYNCED.name,
            isDeleted = false
        )
    }

    @Test
    fun deleteBatchPlan_isolatesBackedUpLocalFromCloudOnly_soDeviceOnlyDeleteNeverTouchesCloudBackup() {
        val localOnly = UnifiedGalleryItem(
            stableKey = "local_k1",
            deviceItem = devItem("k1"),
            cloudFile = null,
            isBackedUp = false,
            isCloudOnly = false,
            displayName = "local1.jpg",
            isVideo = false,
            sortTimestampMs = 100L,
            durationMs = 0L,
            sizeBytes = 100L,
            bucketName = "Camera",
            mimeType = "image/jpeg"
        )
        val backedUpBoth = UnifiedGalleryItem(
            stableKey = "local_k2",
            deviceItem = devItem("k2"),
            cloudFile = cloudEntity("cloud_backed_2"),
            isBackedUp = true,
            isCloudOnly = false,
            displayName = "both.jpg",
            isVideo = false,
            sortTimestampMs = 200L,
            durationMs = 0L,
            sizeBytes = 200L,
            bucketName = "Camera",
            mimeType = "image/jpeg"
        )
        val cloudOnly = UnifiedGalleryItem(
            stableKey = "cloud_cloud_only_3",
            deviceItem = null,
            cloudFile = cloudEntity("cloud_only_3"),
            isBackedUp = true,
            isCloudOnly = true,
            displayName = "cloud3.jpg",
            isVideo = false,
            sortTimestampMs = 300L,
            durationMs = 0L,
            sizeBytes = 300L,
            bucketName = "Cloud",
            mimeType = "image/jpeg"
        )

        val plan = DeleteBatchPlan.fromSelection(listOf(localOnly, backedUpBoth, cloudOnly))
        assertEquals(listOf("k1", "k2"), plan.localTargets.map { it.uniqueKey })
        assertEquals(listOf("cloud_only_3"), plan.cloudOnlyIds)
        assertEquals(listOf("cloud_backed_2"), plan.backedUpCloudIds)
        assertTrue(plan.hasBackedUpLocal)
    }

    @Test
    fun deletionCoordinator_tracksLifecycleStates_andPreventsConcurrentDuplicateRequests() {
        val coordinator = MediaDeletionCoordinator()

        val firstReservation = coordinator.tryBeginTrash(
            stableKeys = listOf("local_k1", "cloud_c2"),
            deviceKeys = listOf("k1"),
            cloudIds = listOf("c2")
        )
        assertEquals(listOf("local_k1", "cloud_c2"), firstReservation)
        assertEquals(MediaDeletionState.PENDING_TRASH, coordinator.stateOf("local_k1"))
        assertTrue(coordinator.isInFlight("local_k1"))
        assertTrue("k1" in coordinator.hiddenDeviceKeys.value)
        assertTrue("c2" in coordinator.hiddenCloudIds.value)

        // Rapid double-tap on the same item must be rejected
        val duplicateReservation = coordinator.tryBeginTrash(
            stableKeys = listOf("local_k1"),
            deviceKeys = listOf("k1")
        )
        assertTrue(duplicateReservation.isEmpty())

        // Mark trashed -> ERROR on rollback -> RESTORING -> NORMAL
        coordinator.markTrashed(listOf("local_k1"), deviceKeys = listOf("k1"))
        assertEquals(MediaDeletionState.TRASHED, coordinator.stateOf("local_k1"))
        assertFalse(coordinator.isInFlight("local_k1"))

        coordinator.rollback(
            stableKeys = listOf("cloud_c2"),
            cloudIds = listOf("c2"),
            markAsError = true
        )
        assertEquals(MediaDeletionState.ERROR, coordinator.stateOf("cloud_c2"))
        assertFalse("c2" in coordinator.hiddenCloudIds.value)

        coordinator.markRestoring(listOf("local_k1"), deviceKeys = listOf("k1"))
        assertEquals(MediaDeletionState.RESTORING, coordinator.stateOf("local_k1"))
        assertFalse("k1" in coordinator.hiddenDeviceKeys.value)

        coordinator.markNormal(listOf("local_k1"))
        assertEquals(MediaDeletionState.NORMAL, coordinator.stateOf("local_k1"))
    }

    @Test
    fun optimisticRemoval_immediatelyUpdatesGalleryTimelineAndCounts_andRollsBackOnCancel() {
        val coordinator = MediaDeletionCoordinator()
        val dev1 = devItem("dev_1")
        val dev2 = devItem("dev_2")
        val cloudOnly = cloudEntity("cloud_3")

        val allDev = listOf(dev1, dev2)
        val allCloud = listOf(
            cloudEntity("cloud_2"),
            cloudOnly
        )
        val hashes = mapOf("dev_2" to "sha_cloud_2")

        fun buildCurrentTimeline() = UnifiedGalleryMerger.buildTimelineData(
            UnifiedGalleryMerger.merge(
                deviceItems = allDev.filterNot { it.uniqueKey in coordinator.hiddenDeviceKeys.value },
                cloudFiles = allCloud.filterNot { it.internalId in coordinator.hiddenCloudIds.value },
                trackedFiles = emptyList(),
                localSha256ByKey = hashes
            )
        )

        val initial = buildCurrentTimeline()
        assertEquals(3, initial.allItems.size)
        assertEquals(2, initial.backedUpCount)
        assertEquals(1, initial.notBackedUpCount)

        // Optimistically remove local unbacked item + cloud-only item
        coordinator.hideOptimistically(deviceKeys = listOf("dev_1"), cloudIds = listOf("cloud_3"))
        val afterOptimisticDelete = buildCurrentTimeline()
        assertEquals(1, afterOptimisticDelete.allItems.size)
        assertEquals(1, afterOptimisticDelete.backedUpCount)
        assertEquals(0, afterOptimisticDelete.notBackedUpCount)
        assertTrue(afterOptimisticDelete.itemsFor(GalleryBackupFilter.NOT_BACKED_UP).isEmpty())

        // Rollback if user cancels permission dialog
        coordinator.rollback(deviceKeys = listOf("dev_1"), cloudIds = listOf("cloud_3"))
        val afterCancel = buildCurrentTimeline()
        assertEquals(3, afterCancel.allItems.size)
        assertEquals(2, afterCancel.backedUpCount)
        assertEquals(1, afterCancel.notBackedUpCount)
    }

    @Test
    fun roomDaoAndMediaRepository_preserveCloudBackupWhenDeletingDeviceCopy_andSyncTrash() = runBlocking {
        val fakeTdLib = FakeTdLibGateway(slowCaptionDelayMs = 3_000L)
        val tombstoneStore = DeletedMediaTombstoneStore(context)
        val settingsRepo = AppSettingsRepository(context)
        val storageRepo = StorageRepository(
            context = context,
            tdLibGateway = fakeTdLib,
            cloudFileDao = db.cloudFileDao(),
            virtualFolderDao = db.virtualFolderDao(),
            photoAlbumDao = db.photoAlbumDao(),
            pendingUploadDao = db.pendingUploadDao(),
            fileVersionDao = db.fileVersionDao(),
            transferRecordDao = db.transferRecordDao(),
            backupFolderDao = db.backupFolderDao(),
            backupTrackedFileDao = db.backupTrackedFileDao(),
            backupHistoryDao = db.backupHistoryDao(),
            settingsRepository = settingsRepo,
            cryptoManager = cryptoManager,
            contentIndexer = ContentIndexer(),
            tombstoneStore = tombstoneStore
        )
        val opsRepo = CloudOperationsRepository(
            context = context,
            tdLibGateway = fakeTdLib,
            cloudFileDao = db.cloudFileDao(),
            fileVersionDao = db.fileVersionDao(),
            pendingUploadDao = db.pendingUploadDao(),
            transferRecordDao = db.transferRecordDao(),
            settingsRepository = settingsRepo,
            storageRepository = storageRepo,
            cryptoManager = cryptoManager,
            contentIndexer = ContentIndexer(),
            tombstoneStore = tombstoneStore
        )
        opsRepo.attachMediaItemDao(db.mediaItemDao())
        val uriResolver = MediaStoreUriResolver(context)
        val deviceMediaRepo = DeviceMediaRepository(context, uriResolver, tombstoneStore)
        val mediaRepo = MediaRepository(
            context = context,
            mediaItemDao = db.mediaItemDao(),
            cloudFileDao = db.cloudFileDao(),
            storageRepository = storageRepo,
            cloudOperationsRepository = opsRepo,
            settingsRepository = settingsRepo,
            uriResolver = uriResolver,
            deviceMediaRepository = deviceMediaRepo
        )

        val cloudBacked = cloudEntity("cloud_backed_1")
        db.cloudFileDao().upsert(cloudBacked)
        db.mediaItemDao().upsertAll(
            listOf(
                MediaItemEntity(
                    id = "local_dev_local_only",
                    deviceUniqueKey = "dev_local_only",
                    localUri = "content://media/external/images/media/10",
                    displayName = "LocalOnly.jpg",
                    mimeType = "image/jpeg",
                    type = MediaItemType.PHOTO.name,
                    size = 1000L,
                    dateTaken = 1_760_000_000_000L
                ),
                MediaItemEntity(
                    id = "local_dev_backed",
                    cloudInternalId = "cloud_backed_1",
                    deviceUniqueKey = "dev_backed",
                    localUri = "content://media/external/images/media/20",
                    displayName = "BackedUp.jpg",
                    mimeType = "image/jpeg",
                    type = MediaItemType.PHOTO.name,
                    size = 2000L,
                    dateTaken = 1_760_000_100_000L,
                    backupState = MediaBackupState.BACKED_UP.name
                )
            )
        )

        // 1. Delete device copy only on a backed-up photo:
        val deviceOnlyResult = mediaRepo.moveToTrash("local_dev_backed", DeleteMediaScope.DEVICE_ONLY)
        assertTrue(deviceOnlyResult.isSuccess)
        val backedRowAfterDeviceDelete = db.mediaItemDao().getById("local_dev_backed")!!
        assertNull(backedRowAfterDeviceDelete.localUri)
        assertNull(backedRowAfterDeviceDelete.deviceUniqueKey)
        assertNull(backedRowAfterDeviceDelete.trashedAt)
        assertFalse(db.cloudFileDao().getFileById("cloud_backed_1")!!.isDeleted)

        // 2. trashByDeviceKeys must NEVER touch backed-up cloud rows, only local-only rows:
        db.mediaItemDao().trashByDeviceKeys(listOf("dev_local_only", "dev_backed"), 12345L, "DEVICE_ONLY")
        assertNotNull(db.mediaItemDao().getById("local_dev_local_only")!!.trashedAt)
        assertTrue(db.mediaItemDao().loadAllActiveDeviceCachedBatched().isEmpty())

        // 3. Instant Recycle Bin move should not block on slow 3s Telegram caption sync, and syncs media_items:
        val startMs = System.currentTimeMillis()
        val moveCloudRes = opsRepo.moveToRecycleBin(listOf("cloud_backed_1"))
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue(moveCloudRes.isSuccess)
        assertTrue("moveToRecycleBin must complete locally without awaiting slow caption sync ($elapsedMs ms)", elapsedMs < 1_500L)
        assertTrue(db.cloudFileDao().getFileById("cloud_backed_1")!!.isDeleted)
        assertNotNull(db.mediaItemDao().getById("local_dev_backed")!!.trashedAt)

        // 4. Restore from Recycle Bin must restore both cloud_files and media_items:
        val restoreRes = opsRepo.restoreFromRecycleBin(listOf("cloud_backed_1"))
        assertTrue(restoreRes.isSuccess)
        assertFalse(db.cloudFileDao().getFileById("cloud_backed_1")!!.isDeleted)
        assertNull(db.mediaItemDao().getById("local_dev_backed")!!.trashedAt)
    }

    @Test
    fun platformMediaTrashHelper_handlesRecoverableSecurityRetry_missingFiles_andInvalidUris() = runBlocking {
        Robolectric.buildContentProvider(FakeMediaDeleteProvider::class.java)
            .create(FakeMediaDeleteProvider.AUTHORITY)

        // Filters out null and non-content URIs safely
        val filtered = PlatformMediaTrashHelper.filterValidMediaUris(
            listOf(
                null,
                Uri.parse("file:///sdcard/DCIM/bad.jpg"),
                Uri.EMPTY,
                FakeMediaDeleteProvider.uriFor("/media/1"),
                FakeMediaDeleteProvider.uriFor("/media/1")
            )
        )
        assertEquals(1, filtered.size)

        val batchUris = listOf(
            FakeMediaDeleteProvider.uriFor("/media/1"), // succeeds immediately
            FakeMediaDeleteProvider.uriFor("/media/2"), // throws RecoverableSecurityException first time
            FakeMediaDeleteProvider.uriFor("/media/3"), // FileNotFoundException -> treated as alreadyMissing
            FakeMediaDeleteProvider.uriFor("/media/4"), // succeeds after retry
            FakeMediaDeleteProvider.uriFor("/media/5")  // SecurityException -> isolated failure
        )

        val firstPass = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
            contentResolver = context.contentResolver,
            uris = batchUris
        )
        assertEquals(listOf(batchUris[0]), firstPass.deletedUris)
        assertEquals(batchUris[1], firstPass.recoverableUri)
        assertNotNull(firstPass.recoverableSender)
        assertEquals(batchUris.subList(1, 5), firstPass.remainingUris)

        // Retry remaining URIs after user authorizes RecoverableSecurityException
        val secondPass = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
            contentResolver = context.contentResolver,
            uris = firstPass.remainingUris
        )
        assertNull(secondPass.recoverableSender)
        assertTrue(batchUris[1] in secondPass.deletedUris)
        assertTrue(batchUris[3] in secondPass.deletedUris)
        assertTrue(batchUris[2] in secondPass.alreadyMissingUris)
        assertEquals(listOf(batchUris[4]), secondPass.failedUris)

        // Verify URI state checker
        assertTrue(PlatformMediaTrashHelper.isUriMissingOrTrashed(context.contentResolver, batchUris[0]))
        assertTrue(PlatformMediaTrashHelper.isUriMissingOrTrashed(context.contentResolver, batchUris[2]))
    }

    @Test
    fun thumbnailFetcher_evictsAllMultiSizeKeys_cancelsActiveDecodes_andGuardsDeletedKeys() = runBlocking {
        val uniqueKey = "img_991"
        val uri = "content://media/external/images/media/991"
        val keySmall = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = uniqueKey,
            contentUriString = uri,
            dateModifiedSec = 100L,
            sizeBytes = 5000L,
            widthPx = 288,
            heightPx = 288
        )
        val keyLarge = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = uniqueKey,
            contentUriString = uri,
            dateModifiedSec = 100L,
            sizeBytes = 5000L,
            widthPx = 420,
            heightPx = 420
        )
        assertNotNull(keySmall)
        assertNotNull(keyLarge)
        assertNotNull(DeviceMediaThumbnailFetcher.getKnownDiskKey(uniqueKey))

        val signal = CancellationSignal()
        DeviceMediaThumbnailFetcher.registerActiveSignalForTest(uniqueKey, signal)
        assertFalse(signal.isCanceled)

        // Mark deleted + invalidate -> cancels active decode signal and clears known cache entries
        DeviceMediaThumbnailFetcher.isDeviceKeyDeletedGuard = { it == uniqueKey }
        DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, uniqueKey, uri)
        assertTrue(signal.isCanceled)
        assertNull(DeviceMediaThumbnailFetcher.getKnownDiskKey(uniqueKey))

        // Cloud thumbnail invalidation clears VerifiedMediaPathCache cleanly
        val tempThumb = File.createTempFile("cloud_thumb", ".jpg", context.cacheDir).apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        VerifiedMediaPathCache.markValidity(tempThumb.absolutePath, true)
        assertEquals(true, VerifiedMediaPathCache.peekIfKnownValid(tempThumb.absolutePath))
        DeviceMediaThumbnailFetcher.invalidateCloudThumbnailsFor(
            context = context,
            internalId = "cloud_del_1",
            candidatePaths = listOf(tempThumb.absolutePath)
        )
        assertNull(VerifiedMediaPathCache.peekIfKnownValid(tempThumb.absolutePath))
        tempThumb.delete()
        Unit
    }

    @Test
    fun coverThumb_showsPlaceholderInsteadOfBlackTileWhenModelNull() {
        composeRule.setContent {
            CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                TeleVaultTheme {
                    CoverThumb(
                        model = null,
                        contentDescription = "Missing item",
                        smoothReveal = true,
                        placeholder = { Text("No Preview") }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No Preview").assertIsDisplayed()
    }
}
