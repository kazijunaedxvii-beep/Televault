package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.text.font.FontWeight
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateScanPhase
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.DeviceDuplicateSourceType
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.search.ContentIndexer
import com.example.storage.CloudViewTarget
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.StorageRepository
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.RobotoFontFamily
import com.example.ui.theme.VaultTypography
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DuplicatesAndViewerFixTest {

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val netCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(netCaps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, netCaps)
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("televault_dup_viewer_test").toFile()
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private fun dupItem(
        key: String,
        size: Long,
        mtime: Long,
        folder: String = "Camera",
        canonicalPath: String? = null
    ) = DeviceDuplicateItem(
        key = key,
        uriString = "content://media/$key",
        safTreeUri = null,
        sourceType = DeviceDuplicateSourceType.MEDIASTORE,
        displayName = "$key.jpg",
        folderName = folder,
        dateModifiedMs = mtime,
        sizeBytes = size,
        mimeType = "image/jpeg",
        canonicalPathKey = canonicalPath
    )

    @Test
    fun duplicateLogic_comparesSizeFirstThenSha256AndPreventsSelectingAllCopies() = runBlocking {
        val hashedKeys = mutableListOf<String>()
        val candidates = listOf(
            dupItem("unique_size", size = 500L, mtime = 100L),
            dupItem("dup_a1", size = 1024L, mtime = 100L, folder = "Camera"),
            dupItem("dup_a2", size = 1024L, mtime = 200L, folder = "Downloads"),
            dupItem("same_size_diff_hash", size = 1024L, mtime = 300L, folder = "Pictures"),
            // Same canonical file listed twice via MediaStore + SAF must not self-duplicate
            dupItem("saf_only", size = 2048L, mtime = 150L, canonicalPath = "/storage/DCIM/only.jpg"),
            dupItem("ms_only", size = 2048L, mtime = 150L, canonicalPath = "/storage/DCIM/only.jpg")
        )

        val groups = DeviceDuplicateLogic.findExactDuplicatesFromCandidates(
            candidates = candidates,
            hashProvider = { item ->
                hashedKeys += item.key
                when (item.key) {
                    "dup_a1", "dup_a2" -> "sha_match_1"
                    "same_size_diff_hash" -> "sha_other_2"
                    else -> "sha_${item.key}"
                }
            }
        )

        assertFalse("Unique size file should not even be hashed", "unique_size" in hashedKeys)
        assertEquals(1, groups.size)
        val g = groups.single()
        assertEquals(2, g.items.size)
        assertEquals(1024L, g.reclaimableBytes)

        // Default selection keeps one copy (oldest) unselected
        val defaultSel = DeviceDuplicateLogic.defaultKeepOneSelectedKeys(groups)
        assertEquals(setOf("dup_a2"), defaultSel)

        // Attempting to select the last remaining copy in group must be rejected
        assertFalse(DeviceDuplicateLogic.canSelectItem(g, "dup_a1", defaultSel))
        val blockedToggle = DeviceDuplicateLogic.toggleSelection(groups, defaultSel, "dup_a1")
        assertEquals(defaultSel, blockedToggle)

        // Deselecting dup_a2 allows selecting dup_a1
        val afterUnselect = DeviceDuplicateLogic.toggleSelection(groups, defaultSel, "dup_a2")
        assertTrue(afterUnselect.isEmpty())
        val afterSelectOther = DeviceDuplicateLogic.toggleSelection(groups, afterUnselect, "dup_a1")
        assertEquals(setOf("dup_a1"), afterSelectOther)

        // Deleting selected copy removes group & leaves "No duplicates" state
        val (remainingGroups, remainingSel) = DeviceDuplicateLogic.removeDeletedKeys(
            groups = groups,
            selectedKeys = afterSelectOther,
            deletedKeys = setOf("dup_a1")
        )
        assertTrue(remainingGroups.isEmpty())
        assertTrue(remainingSel.isEmpty())
    }

    @Test
    fun duplicateScanState_formatsHomeSubtitlesAccurately() {
        assertEquals("Scan now", DeviceDuplicateScanState(phase = DeviceDuplicateScanPhase.IDLE).homeSubtitle)
        assertEquals("Scanning…", DeviceDuplicateScanState(phase = DeviceDuplicateScanPhase.SCANNING).homeSubtitle)
        assertEquals("Scan now", DeviceDuplicateScanState(phase = DeviceDuplicateScanPhase.CANCELLED).homeSubtitle)
        assertEquals(
            "No duplicates",
            DeviceDuplicateScanState(phase = DeviceDuplicateScanPhase.COMPLETED, groups = emptyList()).homeSubtitle
        )

        val group = com.example.backup.DeviceDuplicateGroup(
            sha256Hash = "abc",
            fileSize = 40L * 1024L * 1024L,
            items = listOf(
                dupItem("a", 40L * 1024L * 1024L, 1L),
                dupItem("b", 40L * 1024L * 1024L, 2L),
                dupItem("c", 40L * 1024L * 1024L, 3L)
            )
        )
        val completed = DeviceDuplicateScanState(
            phase = DeviceDuplicateScanPhase.COMPLETED,
            groups = listOf(group)
        )
        assertEquals("2 found • ${HashUtils.formatBytes(80L * 1024L * 1024L)}", completed.homeSubtitle)
    }

    @Test
    fun vaultTypography_usesUnifiedRobotoFontFamilyAndProperWeights() {
        val styles = listOf(
            VaultTypography.displayLarge,
            VaultTypography.headlineMedium,
            VaultTypography.titleLarge,
            VaultTypography.titleMedium,
            VaultTypography.titleSmall,
            VaultTypography.bodyLarge,
            VaultTypography.bodyMedium,
            VaultTypography.bodySmall,
            VaultTypography.labelLarge,
            VaultTypography.labelSmall
        )
        styles.forEach { style ->
            assertEquals(RobotoFontFamily, style.fontFamily)
        }
        assertEquals(FontWeight.Bold, VaultTypography.titleLarge.fontWeight)
        assertEquals(FontWeight.Normal, VaultTypography.bodySmall.fontWeight)
        assertEquals(FontWeight.Medium, VaultTypography.labelSmall.fontWeight)
    }

    @Test
    fun viewerImageCache_sharesTelegramUniqueIdCoalescesDownloadsAndRecoversExpiredFileRef() = runBlocking {
        val gateway = FakeViewerTdLibGateway(tempDir)
        val payloadBytes = "JPEG_BINARY_TEST_PAYLOAD_VALID_LENGTH".toByteArray() + ByteArray(256) { 0x42 }
        val sha = HashUtils.sha256(payloadBytes.inputStream())

        // Stale initial fileId=100 fails download; fresh message lookup returns fileId=200 which succeeds
        gateway.registerMessage(
            chatId = -100999L,
            messageId = 77L,
            freshFileId = 200,
            remoteFileId = "AgAC_UNIQUE_TELEGRAM_ID_999",
            fileBytes = payloadBytes
        )

        val entity = CloudFileEntity(
            internalId = "cf_viewer_1",
            telegramChannelId = -100999L,
            telegramMessageId = 77L,
            telegramFileId = 100, // stale!
            telegramRemoteFileId = "AgAC_UNIQUE_TELEGRAM_ID_999",
            originalFilename = "vacation.jpg",
            mimeType = "image/jpeg",
            fileSize = payloadBytes.size.toLong(),
            sha256Hash = sha,
            uploadTimestamp = 1_760_000_000_000L
        )
        db.cloudFileDao().upsert(entity)

        // Second entry with same Telegram unique remoteFileId shares the exact same cache key
        val duplicateRefEntity = entity.copy(
            internalId = "cf_viewer_2",
            telegramMessageId = 78L
        )
        db.cloudFileDao().upsert(duplicateRefEntity)
        assertEquals(
            MediaIdentityUtils.buildViewerImageCacheKey(entity),
            MediaIdentityUtils.buildViewerImageCacheKey(duplicateRefEntity)
        )

        val repo = StorageRepository(
            context = context,
            tdLibGateway = gateway,
            cloudFileDao = db.cloudFileDao(),
            virtualFolderDao = db.virtualFolderDao(),
            photoAlbumDao = db.photoAlbumDao(),
            pendingUploadDao = db.pendingUploadDao(),
            fileVersionDao = db.fileVersionDao(),
            transferRecordDao = db.transferRecordDao(),
            backupFolderDao = db.backupFolderDao(),
            backupTrackedFileDao = db.backupTrackedFileDao(),
            backupHistoryDao = db.backupHistoryDao(),
            settingsRepository = AppSettingsRepository(context),
            cryptoManager = KeystoreCryptoManager(context),
            contentIndexer = ContentIndexer(),
            tombstoneStore = DeletedMediaTombstoneStore(context)
        )

        // Concurrent opens share a single in-flight download and recover from stale fileId=100
        val results = listOf(
            async { repo.openFileFromTelegramCloud("cf_viewer_1") },
            async { repo.openFileFromTelegramCloud("cf_viewer_2") }
        ).awaitAll()

        val targets = results.map { it.getOrThrow() as CloudViewTarget.LocalFileTarget }
        assertTrue(targets.all { it.file.exists() && it.file.length() == payloadBytes.size.toLong() })
        assertEquals(1, gateway.freshDownloadsCount.get())

        // Re-opening again hits viewer_image_cache with 0 additional TDLib downloads
        val cachedTarget = repo.openFileFromTelegramCloud("cf_viewer_1").getOrThrow() as CloudViewTarget.LocalFileTarget
        assertNotNull(cachedTarget.file)
        assertEquals(1, gateway.freshDownloadsCount.get())
    }

    @Test
    fun corruptPayloadDetector_flagsEmptyOrHtmlPayloadsOnly() {
        val emptyFile = File(tempDir, "empty.jpg").apply { createNewFile() }
        val htmlErrorFile = File(tempDir, "error.jpg").apply {
            writeText("<!DOCTYPE html><html><body>502 Bad Gateway</body></html>")
        }
        val validBinary = File(tempDir, "photo.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x10, 0x20))
        }

        assertTrue(MediaIdentityUtils.isLikelyCorruptTextErrorPayload(emptyFile))
        assertTrue(MediaIdentityUtils.isLikelyCorruptTextErrorPayload(htmlErrorFile))
        assertFalse(MediaIdentityUtils.isLikelyCorruptTextErrorPayload(validBinary))
    }
}

private class FakeViewerTdLibGateway(private val tempDir: File) : TdLibGateway {
    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()
    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 8)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    private val freshMessages = mutableMapOf<Pair<Long, Long>, TelegramMessageRecord>()
    private val downloadableFiles = mutableMapOf<Int, ByteArray>()
    val freshDownloadsCount = AtomicInteger(0)

    fun registerMessage(
        chatId: Long,
        messageId: Long,
        freshFileId: Int,
        remoteFileId: String,
        fileBytes: ByteArray
    ) {
        downloadableFiles[freshFileId] = fileBytes
        freshMessages[chatId to messageId] = TelegramMessageRecord(
            messageId = messageId,
            chatId = chatId,
            dateEpochSeconds = 1_760_000_000L,
            caption = "",
            fileId = freshFileId,
            remoteFileId = remoteFileId,
            fileName = "vacation.jpg",
            mimeType = "image/jpeg",
            fileSize = fileBytes.size.toLong(),
            thumbnailFileId = null,
            thumbnailRemoteFileId = null
        )
    }

    override suspend fun getMessage(chatId: Long, messageId: Long) = Result.success<TelegramMessageRecord?>(null)

    override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
        return Result.success(freshMessages[chatId to messageId])
    }

    override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> {
        delay(50)
        val bytes = downloadableFiles[fileId]
            ?: return Result.failure(IllegalStateException("FILE_REFERENCE_EXPIRED for fileId=$fileId"))
        freshDownloadsCount.incrementAndGet()
        val f = File(tempDir, "td_dl_${fileId}_${System.nanoTime()}.jpg").apply { writeBytes(bytes) }
        return Result.success(f.absolutePath)
    }

    override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> =
        Result.failure(IllegalStateException("Cached remote mapping stale"))

    override suspend fun refreshRemoteFileId(remoteFileId: String): Result<Int> =
        Result.success(200)

    override fun initialize(credentials: TelegramApiCredentials) {}
    override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
    override suspend fun submitAuthCode(code: String) = Result.success(Unit)
    override suspend fun resendAuthCode() = Result.success(Unit)
    override suspend fun submitPassword(password: String) = Result.success(Unit)
    override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
    override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
    override suspend fun verifyChannelPermissions(chatId: Long) = Result.failure<TelegramChannelInfo>(UnsupportedOperationException())
    override suspend fun createPrivateCloudChannel(title: String, description: String) = Result.failure<TelegramChannelInfo>(UnsupportedOperationException())
    override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String) = Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun uploadTextMessage(chatId: Long, text: String) = Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String) = Result.success(Unit)
    override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String) = Result.success(Unit)
    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) = Result.success(Unit)
    override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int) = Result.success(emptyList<TelegramMessageRecord>())
    override suspend fun getMessageLink(chatId: Long, messageId: Long) = Result.failure<String>(UnsupportedOperationException())
    override suspend fun logoutAndDestroySession() = Result.success(Unit)
}
