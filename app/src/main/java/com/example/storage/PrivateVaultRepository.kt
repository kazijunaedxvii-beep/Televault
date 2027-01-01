package com.example.storage

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.VaultCreationOutcome
import com.example.core.security.VaultCryptoManager
import com.example.core.security.VaultEncryptedPartInfo
import com.example.core.security.VaultManifestFileEntry
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.sync.ChannelSyncEngine
import com.example.sync.CloudVaultDiscoveryState
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramMessageRecord
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivateVaultRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tdLibGateway: TdLibGateway,
    private val cloudFileDao: CloudFileDao,
    private val settingsRepository: AppSettingsRepository,
    private val tombstoneStore: DeletedMediaTombstoneStore,
    private val vaultCrypto: VaultCryptoManager,
    private val syncEngine: ChannelSyncEngine
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val manifestMutex = Mutex()
    private val partTransferMutex = Mutex()

    @Volatile
    var splitPlaintextThresholdBytes: Long = VaultCryptoManager.DEFAULT_SPLIT_PLAINTEXT_BYTES

    private val vaultLocalEncryptedDir by lazy {
        File(context.filesDir, "vault_encrypted_local").apply {
            mkdirs()
            CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }

    private val vaultDecryptedTempDir by lazy {
        File(context.cacheDir, "vault_decrypted_tmp").apply { mkdirs() }
    }

    private val vaultUploadTempDir by lazy {
        File(context.cacheDir, "vault_upload_tmp").apply { mkdirs() }
    }

    fun parsePartManifest(rawJson: String?): List<VaultEncryptedPartInfo> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<VaultEncryptedPartInfo>>(rawJson) }.getOrDefault(emptyList())
    }

    fun encodePartManifest(parts: List<VaultEncryptedPartInfo>): String = json.encodeToString(parts)

    suspend fun encryptAndAddUris(
        uris: List<Uri>,
        onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): Result<List<CloudFileEntity>> = withContext(Dispatchers.IO) {
        if (!vaultCrypto.isUnlocked) {
            return@withContext Result.failure(IllegalStateException("Unlock Private Vault before adding files"))
        }
        val snap = settingsRepository.getSnapshot()
        val channelId = snap.selectedChannelId
        val shouldUploadToCloud = snap.vaultEncryptUploads && channelId != null

        val addedEntities = mutableListOf<CloudFileEntity>()
        var anyCloudBackupDone = false

        for ((index, uri) in uris.withIndex()) {
            val meta = HashUtils.resolveFileMetadata(context.contentResolver, uri)
            val safeName = HashUtils.sanitizeFilename(meta.name)
            onProgress(index, uris.size, safeName)

            val internalId = "vault_${UUID.randomUUID().toString().replace("-", "")}"
            val itemDir = File(vaultLocalEncryptedDir, internalId).apply { mkdirs() }

            val splitResult = runCatching {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: error("Unable to open stream for $safeName")
                stream.use { input ->
                    vaultCrypto.splitEncryptStream(
                        input = input,
                        plaintextSize = meta.size,
                        outputDir = itemDir,
                        filePrefix = internalId,
                        splitThresholdBytes = splitPlaintextThresholdBytes
                    )
                }
            }.getOrElse { err ->
                itemDir.deleteRecursively()
                return@withContext Result.failure(err)
            }

            val (mediaW, mediaH, durationSec) = extractMediaDimensions(uri, meta.mimeType)
            val partInfos = splitResult.partFiles.map { p ->
                VaultEncryptedPartInfo(
                    partIndex = p.partIndex,
                    messageId = 0L,
                    fileId = null,
                    remoteFileId = null,
                    encryptedSize = p.encryptedSize,
                    encryptedSha256 = p.encryptedSha256
                )
            }

            val leadPart = splitResult.partFiles.first()
            var entity = CloudFileEntity(
                internalId = internalId,
                telegramChannelId = channelId ?: 0L,
                telegramMessageId = 0L,
                telegramFileId = null,
                telegramRemoteFileId = null,
                originalFilename = safeName,
                mimeType = CloudHiddenFilter.inferMimeType(meta.mimeType, safeName),
                fileSize = splitResult.totalEncryptedSize,
                sha256Hash = leadPart.encryptedSha256,
                uploadTimestamp = System.currentTimeMillis(),
                folderId = null,
                relativePath = null,
                albumId = null,
                thumbnailLocalPath = null,
                thumbnailFileId = null,
                thumbnailRemoteFileId = null,
                localCachedPath = null,
                isOfflinePinned = false,
                mediaWidth = mediaW,
                mediaHeight = mediaH,
                durationSeconds = durationSec,
                syncStatus = SyncStatus.PENDING.name,
                isFavorite = false,
                lastViewedAt = System.currentTimeMillis(),
                isDeleted = false,
                deletedAt = null,
                isVaultLocked = true,
                isClientEncrypted = true,
                versionNumber = 1,
                vaultPartManifestJson = encodePartManifest(partInfos),
                vaultLocalEncryptedPath = leadPart.file.absolutePath,
                plaintextSha256 = splitResult.plaintextSha256,
                plaintextSize = splitResult.plaintextSize,
                vaultSourceUri = uri.toString(),
                vaultBackupVerified = false
            )

            if (shouldUploadToCloud) {
                uploadAndVerifyVaultItem(entity).onSuccess { backedUp ->
                    entity = backedUp
                    anyCloudBackupDone = true
                }
            }

            cloudFileDao.upsert(entity)
            addedEntities.add(entity)
            onProgress(index + 1, uris.size, safeName)
        }

        if (anyCloudBackupDone && channelId != null) {
            publishVaultManifestToCloud(channelId)
        }

        Result.success(addedEntities)
    }

    suspend fun uploadAndVerifyVaultItem(entity: CloudFileEntity): Result<CloudFileEntity> = withContext(Dispatchers.IO) {
        if (!vaultCrypto.isUnlocked) {
            return@withContext Result.failure(IllegalStateException("Unlock Private Vault before backing up"))
        }
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: entity.telegramChannelId.takeIf { it != 0L }
            ?: return@withContext Result.failure(IllegalStateException("Select a Telegram storage channel first"))

        if (entity.isVaultBackedUp && entity.telegramMessageId > 0L) {
            return@withContext Result.success(entity)
        }

        val parts = parsePartManifest(entity.vaultPartManifestJson)
        val leadPartFile = entity.vaultLocalEncryptedPath?.let { File(it) }
        val itemDir = leadPartFile?.parentFile

        val partFiles = if (parts.size <= 1) {
            if (leadPartFile != null && leadPartFile.exists()) {
                listOf(0 to leadPartFile)
            } else {
                emptyList()
            }
        } else {
            val list = mutableListOf<Pair<Int, File>>()
            for (p in parts) {
                val f = itemDir?.let { File(it, "${entity.internalId}.part${p.partIndex}.tve1") }
                    ?: leadPartFile?.takeIf { p.partIndex == 0 }
                if (f != null && f.exists()) {
                    list.add(p.partIndex to f)
                }
            }
            list.sortedBy { it.first }
        }

        if (partFiles.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Local encrypted file missing for ${entity.originalFilename}"))
        }

        if (partFiles.size != parts.size.coerceAtLeast(1)) {
            return@withContext Result.failure(IllegalStateException("No encrypted parts found for ${entity.originalFilename}"))
        }

        val updatedParts = ArrayList<VaultEncryptedPartInfo>(parts.size.coerceAtLeast(1))
        var leadMessageId = 0L
        var leadFileId: Int? = null
        var leadRemoteId: String? = null

        for (part in parts) {
            val partFile = partFiles.firstOrNull { it.first == part.partIndex }?.second
            if (partFile == null || !partFile.exists()) {
                return@withContext Result.failure(IllegalStateException("Encrypted part missing: ${partFile?.name}"))
            }

            val caption = CloudMetadataCodec.encodeOpaqueVaultCaption(
                internalId = entity.internalId,
                partIndex = if (parts.size > 1) part.partIndex else -1
            )

            val sentMsg = runCatching {
                sendDocumentAndAwaitConfirm(
                    channelId = channelId,
                    filePath = partFile.absolutePath,
                    caption = caption
                )
            }.getOrElse { err ->
                return@withContext Result.failure(err)
            }.getOrElse { return@withContext Result.failure(it) }

            val assignedMsgId = sentMsg.messageId
            if (assignedMsgId <= 0L) {
                return@withContext Result.failure(IllegalStateException("Telegram did not assign a valid message ID"))
            }

            val fresh = tdLibGateway.getMessageFresh(channelId, assignedMsgId).getOrNull() ?: sentMsg
            if (CloudMetadataCodec.isLegacyPlaintextVaultCaption(fresh.caption)) {
                return@withContext Result.failure(
                    IllegalStateException("Telegram caption contains plaintext filename. Vault rejected.")
                )
            }

            val verifiedPart = part.copy(
                messageId = assignedMsgId,
                fileId = fresh.fileId ?: sentMsg.fileId,
                remoteFileId = fresh.remoteFileId ?: sentMsg.remoteFileId,
                encryptedSize = partFile.length()
            )
            updatedParts.add(verifiedPart)

            if (part.partIndex == 0 || leadMessageId == 0L) {
                leadMessageId = assignedMsgId
                leadFileId = verifiedPart.fileId
                leadRemoteId = verifiedPart.remoteFileId
            }
        }

        val updatedEntity = entity.copy(
            telegramChannelId = channelId,
            telegramMessageId = leadMessageId,
            telegramFileId = leadFileId,
            telegramRemoteFileId = leadRemoteId,
            syncStatus = SyncStatus.SYNCED.name,
            vaultPartManifestJson = encodePartManifest(updatedParts),
            vaultBackupVerified = true
        )
        cloudFileDao.upsert(updatedEntity)
        Result.success(updatedEntity)
    }

    suspend fun backUpAllPendingVaultItems(
        onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!vaultCrypto.isUnlocked) {
            return@withContext Result.failure(IllegalStateException("Unlock Private Vault first"))
        }
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("Select a Telegram storage channel first"))

        val activeVault = cloudFileDao.getVaultFilesForChannelOrLocal(channelId)
        val pending = activeVault.filter { !it.isVaultBackedUp }
        if (pending.isEmpty()) {
            publishVaultManifestToCloud(channelId)
            return@withContext Result.success(0)
        }

        var backedUpCount = 0
        var firstError: Throwable? = null
        for ((idx, entity) in pending.withIndex()) {
            onProgress(idx, pending.size, entity.originalFilename)
            uploadAndVerifyVaultItem(entity)
                .onSuccess {
                    backedUpCount++
                }
                .onFailure { err ->
                    if (firstError == null) firstError = err
                }
            onProgress(idx + 1, pending.size, entity.originalFilename)
        }

        if (backedUpCount > 0) {
            publishVaultManifestToCloud(channelId)
        }

        if (firstError != null && backedUpCount == 0) {
            Result.failure(firstError)
        } else {
            Result.success(backedUpCount)
        }
    }

    suspend fun publishVaultManifestToCloud(channelIdOverride: Long? = null): Result<Long> = manifestMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!vaultCrypto.isUnlocked) {
                return@withContext Result.failure(IllegalStateException("Unlock Private Vault before syncing manifest"))
            }
            val channelId = channelIdOverride ?: settingsRepository.getSnapshot().selectedChannelId
                ?: return@withContext Result.failure(IllegalStateException("No Telegram channel selected"))
            val envelope = vaultCrypto.readEnvelope()
                ?: return@withContext Result.failure(IllegalStateException("Vault key envelope not configured"))

            if (!syncEngine.canSafelyPublishVaultManifest(channelId)) {
                val discovery = syncEngine.discoverCloudVault(channelId, forceRefresh = true)
                when (discovery) {
                    is CloudVaultDiscoveryState.Error -> {
                        return@withContext Result.failure(IllegalStateException(discovery.message))
                    }
                    is CloudVaultDiscoveryState.Found -> {
                        if (discovery.manifest.saltBase64 != envelope.saltBase64 &&
                            discovery.manifest.recoveryWrappedVk != envelope.recoveryWrappedVk
                        ) {
                            return@withContext Result.failure(
                                IllegalStateException("Existing cloud vault found on Telegram. Restore it first.")
                            )
                        }
                    }
                    CloudVaultDiscoveryState.ConfirmedEmpty,
                    CloudVaultDiscoveryState.Unknown,
                    CloudVaultDiscoveryState.Checking -> Unit
                }
            }

            val vaultEntities = cloudFileDao.getVaultFilesForChannelOrLocal(channelId)
                .filter { it.isVaultBackedUp || (it.telegramChannelId == channelId && it.telegramMessageId > 0L) }

            val entries = vaultEntities.map { e ->
                VaultManifestFileEntry(
                    internalId = e.internalId,
                    originalFilename = e.originalFilename,
                    mimeType = e.mimeType,
                    plaintextSize = e.effectivePlaintextSize,
                    plaintextSha256 = e.plaintextSha256 ?: e.sha256Hash,
                    encryptedSize = e.fileSize,
                    encryptedSha256 = e.sha256Hash,
                    uploadTimestamp = e.uploadTimestamp,
                    mediaWidth = e.mediaWidth,
                    mediaHeight = e.mediaHeight,
                    durationSeconds = e.durationSeconds,
                    telegramMessageId = e.telegramMessageId,
                    telegramRemoteFileId = e.telegramRemoteFileId,
                    parts = parsePartManifest(e.vaultPartManifestJson),
                    versionNumber = e.versionNumber
                )
            }

            val entriesJson = json.encodeToString(entries).toByteArray(Charsets.UTF_8)
            val encryptedEntries = vaultCrypto.encryptBytesWithUnlockedVk(entriesJson, AAD_MANIFEST_INDEX)
            val encryptedIndexBase64 = android.util.Base64.encodeToString(encryptedEntries, android.util.Base64.NO_WRAP)

            val payload = VaultCloudManifestPayload(
                argonMemoryKiB = envelope.argonMemoryKiB,
                argonIterations = envelope.argonIterations,
                argonParallelism = envelope.argonParallelism,
                saltBase64 = envelope.saltBase64,
                pinWrappedVk = envelope.pinWrappedVk,
                recoveryWrappedVk = envelope.recoveryWrappedVk,
                isPasswordMode = envelope.isPasswordMode,
                encryptedIndexBase64 = encryptedIndexBase64,
                entryCount = entries.size,
                revision = envelope.revision,
                updatedAt = System.currentTimeMillis()
            )

            val existingMsgId = settingsRepository.getSnapshot().vaultManifestMessageId
            val inlineText = CloudMetadataCodec.encodeVaultManifestText(payload)
            var finalMsgId = 0L
            var fileBacked = false

            if (inlineText.length <= 3_800) {
                if (existingMsgId > 0L) {
                    val edited = tdLibGateway.editTextMessage(channelId, existingMsgId, inlineText)
                    if (edited.isSuccess) {
                        finalMsgId = existingMsgId
                    }
                }
                if (finalMsgId == 0L) {
                    val sent = tdLibGateway.uploadTextMessage(channelId, inlineText)
                        .getOrElse { return@withContext Result.failure(it) }
                    finalMsgId = sent.messageId
                }
            } else {
                fileBacked = true
                val manifestFile = File(vaultUploadTempDir, "televault_vault_manifest_v${payload.revision}.tvmeta")
                manifestFile.writeText(CloudMetadataCodec.encodeVaultManifestJson(payload), Charsets.UTF_8)
                val caption = CloudMetadataCodec.encodeVaultManifestFileCaption(
                    VaultManifestDocHeader(
                        version = 1,
                        revision = payload.revision,
                        entryCount = entries.size
                    )
                )
                val sent = try {
                    sendDocumentAndAwaitConfirm(channelId, manifestFile.absolutePath, caption)
                } finally {
                    runCatching { manifestFile.delete() }
                }.getOrElse { return@withContext Result.failure(it) }
                finalMsgId = sent.messageId
            }

            settingsRepository.setVaultManifestMeta(finalMsgId, payload.revision)
            syncEngine.markCloudVaultAdopted(payload, finalMsgId, isFileBacked = fileBacked)
            Result.success(finalMsgId)
        }
    }

    suspend fun restoreVaultFromCloudDiscovery(
        found: CloudVaultDiscoveryState.Found,
        credential: String,
        isRecoveryKey: Boolean,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<Int> = withContext(Dispatchers.IO) {
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("Select a Telegram storage channel first"))

        vaultCrypto.restoreFromCloudEnvelope(
            envelope = found.manifest.toKeyEnvelope(recoveryConfirmed = true),
            credential = credential,
            isRecoveryKey = isRecoveryKey
        ).onFailure { err ->
            return@withContext Result.failure(err)
        }

        val decryptedEntries: List<VaultManifestFileEntry> = runCatching {
            val cipherBytes = android.util.Base64.decode(found.manifest.encryptedIndexBase64, android.util.Base64.NO_WRAP)
            val plainJson = vaultCrypto.decryptBytesWithUnlockedVk(cipherBytes, AAD_MANIFEST_INDEX)
                .toString(Charsets.UTF_8)
            json.decodeFromString<List<VaultManifestFileEntry>>(plainJson)
        }.getOrElse { err ->
            vaultCrypto.lockAndZeroKey()
            return@withContext Result.failure(IllegalStateException("Unable to decrypt cloud vault index: ${err.message}", err))
        }

        val existingMap = cloudFileDao.getVaultFilesForChannelOrLocal(channelId).associateBy { it.internalId }
        val toUpsert = ArrayList<CloudFileEntity>(decryptedEntries.size)
        val total = decryptedEntries.size

        for ((idx, entry) in decryptedEntries.withIndex()) {
            val prev = existingMap[entry.internalId]
            val mergedParts = entry.parts.ifEmpty {
                parsePartManifest(prev?.vaultPartManifestJson)
            }
            val leadMsgId = entry.telegramMessageId.takeIf { it > 0L }
                ?: mergedParts.firstOrNull()?.messageId
                ?: prev?.telegramMessageId
                ?: 0L

            toUpsert.add(
                CloudFileEntity(
                    internalId = entry.internalId,
                    telegramChannelId = channelId,
                    telegramMessageId = leadMsgId,
                    telegramFileId = mergedParts.firstOrNull()?.fileId ?: prev?.telegramFileId,
                    telegramRemoteFileId = entry.telegramRemoteFileId
                        ?: mergedParts.firstOrNull()?.remoteFileId
                        ?: prev?.telegramRemoteFileId,
                    originalFilename = entry.originalFilename,
                    mimeType = CloudHiddenFilter.inferMimeType(entry.mimeType, entry.originalFilename),
                    fileSize = entry.encryptedSize.takeIf { it > 0L } ?: entry.plaintextSize,
                    sha256Hash = entry.encryptedSha256.ifBlank { entry.plaintextSha256 },
                    uploadTimestamp = entry.uploadTimestamp,
                    localCachedPath = prev?.localCachedPath,
                    thumbnailLocalPath = prev?.thumbnailLocalPath,
                    mediaWidth = entry.mediaWidth,
                    mediaHeight = entry.mediaHeight,
                    durationSeconds = entry.durationSeconds,
                    syncStatus = SyncStatus.SYNCED.name,
                    isVaultLocked = true,
                    isClientEncrypted = true,
                    versionNumber = entry.versionNumber,
                    vaultPartManifestJson = if (mergedParts.isNotEmpty()) encodePartManifest(mergedParts) else prev?.vaultPartManifestJson,
                    vaultLocalEncryptedPath = prev?.vaultLocalEncryptedPath,
                    plaintextSha256 = entry.plaintextSha256.takeIf { it.isNotBlank() },
                    plaintextSize = entry.plaintextSize,
                    vaultSourceUri = prev?.vaultSourceUri,
                    vaultBackupVerified = leadMsgId > 0L || mergedParts.isNotEmpty()
                )
            )
            onProgress(idx + 1, total)
        }

        if (toUpsert.isNotEmpty()) {
            cloudFileDao.upsertAll(toUpsert)
        }
        settingsRepository.setVaultManifestMeta(found.manifestMessageId, found.manifest.revision)
        syncEngine.markCloudVaultAdopted(found.manifest, found.manifestMessageId, found.isFileBacked)
        Result.success(toUpsert.size)
    }

    suspend fun migrateLegacyVaultAndSync(
        legacyPin: String,
        upgradedPinOrPassword: String?,
        isPasswordMode: Boolean
    ): Result<VaultCreationOutcome> = withContext(Dispatchers.IO) {
        val outcome = vaultCrypto.migrateLegacyVault(
            legacyPin = legacyPin,
            upgradedPinOrPassword = upgradedPinOrPassword,
            isPasswordMode = isPasswordMode
        ).getOrElse { return@withContext Result.failure(it) }

        val channelId = settingsRepository.getSnapshot().selectedChannelId
        if (channelId != null) {
            val activeVault = cloudFileDao.getVaultFilesForChannelOrLocal(channelId)
            val updatedRows = activeVault.map { e ->
                if (e.isClientEncrypted && !e.vaultBackupVerified && e.telegramMessageId > 0L) {
                    e.copy(vaultBackupVerified = true)
                } else {
                    e
                }
            }
            if (updatedRows.isNotEmpty()) {
                cloudFileDao.upsertAll(updatedRows)
            }

            if (!syncEngine.canSafelyPublishVaultManifest(channelId)) {
                syncEngine.discoverCloudVault(channelId, forceRefresh = false)
            }
            val manifestRes = publishVaultManifestToCloud(channelId)
            if (manifestRes.isSuccess) {
                scrubLegacyVaultCaptions(channelId)
            }
        }
        Result.success(outcome)
    }

    suspend fun scrubLegacyVaultCaptions(channelIdOverride: Long? = null): Result<Int> = withContext(Dispatchers.IO) {
        if (!vaultCrypto.needsLegacyCaptionScrub()) {
            return@withContext Result.success(0)
        }
        val channelId = channelIdOverride ?: settingsRepository.getSnapshot().selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("No active Telegram channel"))
        if (settingsRepository.getSnapshot().vaultManifestMessageId <= 0L) {
            return@withContext Result.failure(IllegalStateException("Manifest must sync before scrubbing captions"))
        }

        val vaultItems = cloudFileDao.getVaultFilesForChannelOrLocal(channelId)
            .filter { it.telegramChannelId == channelId && it.telegramMessageId > 0L }

        var scrubbedCount = 0
        var allSucceeded = true
        for (item in vaultItems) {
            val fresh = tdLibGateway.getMessageFresh(channelId, item.telegramMessageId).getOrNull()
            val needsScrub = fresh == null || CloudMetadataCodec.isLegacyPlaintextVaultCaption(fresh.caption)
            if (needsScrub) {
                val opaque = CloudMetadataCodec.encodeOpaqueVaultCaption(item.internalId, partIndex = -1)
                val editRes = tdLibGateway.editMessageCaption(channelId, item.telegramMessageId, opaque)
                if (editRes.isSuccess) {
                    scrubbedCount++
                } else {
                    allSucceeded = false
                }
            }
            val parts = parsePartManifest(item.vaultPartManifestJson)
            for (part in parts) {
                if (part.messageId > 0L && part.messageId != item.telegramMessageId) {
                    val partFresh = tdLibGateway.getMessageFresh(channelId, part.messageId).getOrNull()
                    if (partFresh == null || CloudMetadataCodec.isLegacyPlaintextVaultCaption(partFresh.caption)) {
                        val partOpaque = CloudMetadataCodec.encodeOpaqueVaultCaption(item.internalId, partIndex = part.partIndex)
                        if (tdLibGateway.editMessageCaption(channelId, part.messageId, partOpaque).isSuccess) {
                            scrubbedCount++
                        } else {
                            allSucceeded = false
                        }
                    }
                }
            }
        }
        if (allSucceeded) {
            vaultCrypto.markLegacyCaptionsScrubbed()
        }
        Result.success(scrubbedCount)
    }

    suspend fun decryptVaultItemToEphemeralTemp(entity: CloudFileEntity): Result<File> = withContext(Dispatchers.IO) {
        if (!vaultCrypto.isUnlocked) {
            return@withContext Result.failure(IllegalStateException("Private Vault is locked"))
        }
        val target = File(vaultDecryptedTempDir, MediaIdentityUtils.buildVaultDecryptedFilename(entity))
        if (target.exists() && target.length() > 0L) {
            val expectedSha = entity.plaintextSha256
            if (expectedSha.isNullOrBlank() || HashUtils.sha256(target).equals(expectedSha, ignoreCase = true)) {
                return@withContext Result.success(target)
            }
        }

        val partFiles = resolveOrderedEncryptedPartFiles(entity)
            .getOrElse { return@withContext Result.failure(it) }

        val tempOut = File(vaultDecryptedTempDir, "${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        return@withContext runCatching {
            FileOutputStream(tempOut).use { out ->
                vaultCrypto.decryptVaultPartFilesToStream(
                    partFiles = partFiles,
                    output = out,
                    expectedPlaintextSha256 = entity.plaintextSha256
                )
            }
            if (target.exists()) target.delete()
            if (!tempOut.renameTo(target)) {
                tempOut.copyTo(target, overwrite = true)
                tempOut.delete()
            }
            target
        }.onFailure {
            runCatching { tempOut.delete() }
        }
    }

    suspend fun restoreVaultItemToPhone(internalId: String): Result<Uri> = withContext(Dispatchers.IO) {
        if (!vaultCrypto.isUnlocked) {
            return@withContext Result.failure(IllegalStateException("Unlock Private Vault to restore files"))
        }
        val entity = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("Vault item not found"))

        val decryptedTemp = decryptVaultItemToEphemeralTemp(entity)
            .getOrElse { return@withContext Result.failure(it) }

        try {
            val resolvedMime = CloudHiddenFilter.inferMimeType(entity.mimeType, entity.originalFilename)
            val isMedia = entity.isImage || entity.isVideo
            if (isMedia) {
                MediaStoreExporter.exportToTeleVaultMediaStore(
                    context = context,
                    sourceFile = decryptedTemp,
                    displayName = entity.originalFilename,
                    mimeType = resolvedMime,
                    isVideo = entity.isVideo
                )
            } else {
                PublicMediaStoreExporter.exportDownloadedFileToPublicStorage(
                    context = context,
                    sourceFile = decryptedTemp,
                    displayName = entity.originalFilename,
                    mimeType = resolvedMime
                )
            }
        } finally {
            runCatching { decryptedTemp.delete() }
        }
    }

    suspend fun removeOriginalSourceFromPhone(internalId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("Vault item not found"))
        if (!entity.isVaultBackedUp) {
            return@withContext Result.failure(
                IllegalStateException("Cannot remove original from phone until Telegram backup is verified")
            )
        }
        val rawUri = entity.vaultSourceUri
            ?: return@withContext Result.success(Unit)
        val parsedUri = runCatching { Uri.parse(rawUri) }.getOrNull()
            ?: return@withContext Result.success(Unit)

        val deleted = runCatching {
            val count = context.contentResolver.delete(parsedUri, null, null)
            count > 0 || (DocumentFile.fromSingleUri(context, parsedUri)?.delete() == true)
        }.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        if (!deleted) {
            return@withContext Result.failure(IllegalStateException("Unable to delete original file on this Android version"))
        }

        cloudFileDao.upsert(entity.copy(vaultSourceUri = null))
        Result.success(Unit)
    }

    suspend fun permanentlyDeleteVaultItems(ids: List<String>): Result<Unit> = withContext(Dispatchers.IO) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return@withContext Result.success(Unit)

        val entities = distinctIds.chunked(500).flatMap { cloudFileDao.getFilesByIds(it) }
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: entities.firstOrNull { it.telegramChannelId != 0L }?.telegramChannelId

        val messageIds = LinkedHashSet<Long>()
        val channelPairs = mutableListOf<Pair<Long, Long>>()
        for (entity in entities) {
            val ch = entity.telegramChannelId.takeIf { it != 0L } ?: channelId ?: 0L
            if (entity.telegramMessageId > 0L) {
                messageIds.add(entity.telegramMessageId)
                if (ch != 0L) channelPairs.add(ch to entity.telegramMessageId)
            }
            for (part in parsePartManifest(entity.vaultPartManifestJson)) {
                if (part.messageId > 0L) {
                    messageIds.add(part.messageId)
                    if (ch != 0L) channelPairs.add(ch to part.messageId)
                }
            }
        }

        if (channelId != null && messageIds.isNotEmpty()) {
            tdLibGateway.deleteMessages(channelId, messageIds.toList())
                .onFailure { return@withContext Result.failure(it) }
        }

        tombstoneStore.markCloudDeleted(internalIds = distinctIds, channelMessagePairs = channelPairs)

        for (entity in entities) {
            entity.vaultLocalEncryptedPath?.let { path ->
                runCatching { File(path).deleteRecursively() }
            }
            val itemDir = File(vaultLocalEncryptedDir, entity.internalId)
            if (itemDir.exists()) {
                runCatching { itemDir.deleteRecursively() }
            }
        }

        cloudFileDao.deleteByIds(distinctIds)

        if (channelId != null) {
            publishVaultManifestToCloud(channelId)
        }

        Result.success(Unit)
    }

    fun wipeDecryptedCache() {
        runCatching { vaultDecryptedTempDir.deleteRecursively() }
        vaultDecryptedTempDir.mkdirs()
    }

    private suspend fun resolveOrderedEncryptedPartFiles(entity: CloudFileEntity): Result<List<File>> = partTransferMutex.withLock {
        val parts = parsePartManifest(entity.vaultPartManifestJson)
        val leadPath = entity.vaultLocalEncryptedPath
        val leadFile = leadPath?.let { File(it) }

        if (parts.size <= 1) {
            if (leadFile != null && leadFile.exists() && leadFile.length() > 0L) {
                return@withLock Result.success(listOf(leadFile))
            }
            val fileId = entity.telegramFileId
                ?: return@withLock Result.failure(IllegalStateException("No remote file ID to download vault file"))
            val dl = tdLibGateway.downloadFile(fileId, priority = 32)
                .getOrElse { return@withLock Result.failure(it) }
            return@withLock Result.success(listOf(File(dl)))
        }

        val itemDir = File(vaultLocalEncryptedDir, entity.internalId).apply { mkdirs() }
        val resolved = mutableListOf<File>()

        for (part in parts.sortedBy { it.partIndex }) {
            val localPart = File(itemDir, "${entity.internalId}.part${part.partIndex}.tve1")
            if (localPart.exists() && localPart.length() == part.encryptedSize) {
                resolved.add(localPart)
                continue
            }
            val fileId = part.fileId
                ?: return@withLock Result.failure(IllegalStateException("Missing Telegram file ID for part ${part.partIndex}"))
            val dlPath = tdLibGateway.downloadFile(fileId, priority = 32)
                .getOrElse { return@withLock Result.failure(it) }
            val downloaded = File(dlPath)
            if (localPart.exists()) localPart.delete()
            if (!downloaded.renameTo(localPart)) {
                downloaded.copyTo(localPart, overwrite = true)
                downloaded.delete()
            }
            resolved.add(localPart)
        }

        Result.success(resolved)
    }

    private suspend fun sendDocumentAndAwaitConfirm(
        channelId: Long,
        filePath: String,
        caption: String
    ): Result<TelegramMessageRecord> = coroutineScope {
        val deferred = CompletableDeferred<TelegramMessageRecord>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            tdLibGateway.updates.collect { event ->
                if (event is TdLibUpdateEvent.MessageSent && event.chatId == channelId) {
                    deferred.complete(
                        TelegramMessageRecord(
                            messageId = event.messageId,
                            chatId = event.chatId,
                            dateEpochSeconds = System.currentTimeMillis() / 1000L,
                            caption = caption,
                            fileId = event.fileId,
                            remoteFileId = null,
                            fileName = File(filePath).name,
                            mimeType = "application/octet-stream",
                            fileSize = File(filePath).length()
                        )
                    )
                }
            }
        }

        try {
            val sendResult = tdLibGateway.uploadDocumentMessage(
                chatId = channelId,
                localFilePath = filePath,
                thumbnailPath = null,
                caption = caption
            )
            val initialRecord = sendResult.getOrElse {
                job.cancel()
                return@coroutineScope Result.failure(it)
            }

            if (initialRecord.messageId > 0L) {
                job.cancel()
                return@coroutineScope Result.success(initialRecord)
            }

            val confirmed = withTimeout(15_000L) { deferred.await() }
            job.cancel()
            Result.success(confirmed)
        } catch (e: Throwable) {
            job.cancel()
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private fun extractMediaDimensions(uri: Uri, mimeType: String): Triple<Int, Int, Int> {
        if (CloudHiddenFilter.isImageMimeOrExtension(mimeType, "")) {
            return runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(stream, null, opts)
                    Triple(opts.outWidth.coerceAtLeast(0), opts.outHeight.coerceAtLeast(0), 0)
                }
            }.getOrNull() ?: Triple(0, 0, 0)
        }

        if (CloudHiddenFilter.isVideoMimeOrExtension(mimeType, "")) {
            return runCatching {
                MediaMetadataRetriever().use { mmr ->
                    mmr.setDataSource(context, uri)
                    val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    Triple(w, h, (durMs / 1000L).toInt())
                }
            }.getOrDefault(Triple(0, 0, 0))
        }

        return Triple(0, 0, 0)
    }

    companion object {
        internal val AAD_MANIFEST_INDEX = "televault_manifest_index_v1".toByteArray(Charsets.UTF_8)
    }
}
