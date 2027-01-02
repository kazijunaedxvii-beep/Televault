package com.example.gallery

import androidx.compose.runtime.Immutable
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import com.example.telegram.TdLibException
import com.example.telegram.TdLibRateLimitParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * Live progress snapshot emitted by [BulkFolderExecutor] during bulk folder transfers.
 */
@Immutable
data class BulkFolderProgress(
    val processed: Int,
    val total: Int,
    val succeeded: Int,
    val skippedAlreadyInFolder: Int,
    val failed: Int
)

/**
 * Outcome of an isolated bulk folder assignment run.
 */
data class BulkFolderRunReport(
    val addedIds: List<String>,
    val skippedAlreadyInFolderIds: List<String>,
    val failedIds: List<String>,
    val firstError: String? = null,
    val cancelled: Boolean = false
)

/**
 * UI-observable state for an app/repository-scoped bulk add/move transfer.
 * Survives bottom sheet, dialog, or screen dismissal so large transfers (50–1,000+ items)
 * never cancel unexpectedly.
 */
@Immutable
data class BulkFolderTransferState(
    val folderId: String,
    val folderName: String,
    val total: Int,
    val processed: Int = 0,
    val addedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedIds: List<String> = emptyList(),
    val firstError: String? = null,
    val isRunning: Boolean = false,
    val isCancelled: Boolean = false,
    val isComplete: Boolean = false,
    val phaseLabel: String = "Preparing..."
) {
    val failedCount: Int
        get() = failedIds.size
}

/**
 * Fault-isolated, bounded-concurrency, rate-limit-aware executor for unlimited bulk folder
 * assignments.
 *
 * - Separates local-only Room updates (fast chunked `@Transaction`, 400 IDs per chunk) from
 *   remote Telegram caption syncs.
 * - Processes remote items in sequential chunks (default 32) with bounded concurrency (default 3),
 *   FloodWait/backoff retries, per-item `try/catch`, and per-item timeout so a single failing or
 *   hanging item (e.g., item #25 hitting FLOOD_WAIT or throwing) NEVER aborts the remaining batch.
 * - Commits succeeded items immediately per chunk and in `finally` so progress persists even on
 *   cancellation or partial error, while rethrowing real coroutine [CancellationException].
 */
object BulkFolderExecutor {

    const val DEFAULT_DB_CHUNK_SIZE = 400
    const val DEFAULT_REMOTE_CONCURRENCY = 3
    const val DEFAULT_PER_ITEM_TIMEOUT_MS = 15_000L
    const val DEFAULT_MAX_FLOOD_WAIT_CAP_MS = 15_000L
    const val DEFAULT_COMMIT_BATCH_SIZE = 32
    const val DEFAULT_MAX_RATE_LIMIT_RETRIES = 2

    suspend fun execute(
        items: List<CloudFileEntity>,
        targetFolderId: String?,
        isRemoteItem: (CloudFileEntity) -> Boolean = { it.telegramChannelId != 0L && it.telegramMessageId > 0L },
        commitFolderBatch: suspend (ids: List<String>, folderId: String?) -> Unit,
        syncRemoteItem: suspend (CloudFileEntity) -> Result<Unit>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        maxConcurrency: Int = DEFAULT_REMOTE_CONCURRENCY,
        perItemTimeoutMs: Long = DEFAULT_PER_ITEM_TIMEOUT_MS,
        commitBatchSize: Int = DEFAULT_COMMIT_BATCH_SIZE,
        dbChunkSize: Int = DEFAULT_DB_CHUNK_SIZE,
        maxRateLimitWaitMs: Long = DEFAULT_MAX_FLOOD_WAIT_CAP_MS,
        clockMs: () -> Long = { System.currentTimeMillis() },
        delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
        maxRateLimitRetries: Int = DEFAULT_MAX_RATE_LIMIT_RETRIES,
        onProgressDetail: (BulkFolderProgress) -> Unit = {}
    ): BulkFolderRunReport {
        val uniqueItems = items.distinctBy { it.internalId }
        val skippedIds = ArrayList<String>()
        val localItems = ArrayList<CloudFileEntity>()
        val remoteItems = ArrayList<CloudFileEntity>()

        for (item in uniqueItems) {
            if (item.folderId == targetFolderId) {
                skippedIds.add(item.internalId)
            } else if (isRemoteItem(item)) {
                remoteItems.add(item)
            } else {
                localItems.add(item)
            }
        }

        val totalToProcess = localItems.size + remoteItems.size
        if (totalToProcess == 0) {
            onProgressDetail(
                BulkFolderProgress(
                    processed = 0,
                    total = 0,
                    succeeded = 0,
                    skippedAlreadyInFolder = skippedIds.size,
                    failed = 0
                )
            )
            return BulkFolderRunReport(
                addedIds = emptyList(),
                skippedAlreadyInFolderIds = skippedIds,
                failedIds = emptyList()
            )
        }

        onProgress(0, totalToProcess)
        onProgressDetail(
            BulkFolderProgress(
                processed = 0,
                total = totalToProcess,
                succeeded = 0,
                skippedAlreadyInFolder = skippedIds.size,
                failed = 0
            )
        )

        val addedIds = ArrayList<String>(totalToProcess)
        val failedIds = ArrayList<String>()
        val doneCounter = AtomicInteger(0)
        val succeededCounter = AtomicInteger(0)
        val failedCounter = AtomicInteger(0)
        val stateMutex = Mutex()
        val rateLimitUntilMs = AtomicLong(0L)
        var firstError: String? = null
        var cancelled = false

        fun emitProgress(done: Int) {
            onProgress(done, totalToProcess)
            onProgressDetail(
                BulkFolderProgress(
                    processed = done,
                    total = totalToProcess,
                    succeeded = succeededCounter.get(),
                    skippedAlreadyInFolder = skippedIds.size,
                    failed = failedCounter.get()
                )
            )
        }

        // Phase A: Commit local-only items immediately in SQLite-safe transactional chunks.
        if (localItems.isNotEmpty()) {
            val safeChunk = dbChunkSize.coerceIn(1, 500)
            for (chunk in localItems.chunked(safeChunk)) {
                coroutineContext.ensureActive()
                val chunkIds = chunk.map { it.internalId }
                try {
                    commitFolderBatch(chunkIds, targetFolderId)
                    addedIds.addAll(chunkIds)
                    succeededCounter.addAndGet(chunkIds.size)
                } catch (ce: CancellationException) {
                    cancelled = true
                    throw ce
                } catch (t: Throwable) {
                    failedIds.addAll(chunkIds)
                    failedCounter.addAndGet(chunkIds.size)
                    if (firstError == null) firstError = t.message ?: "Local folder update failed"
                }
                emitProgress(doneCounter.addAndGet(chunkIds.size))
            }
        }

        // Phase B: Sync remote items in sequential chunks with bounded concurrency, per-item
        // timeout, FloodWait/backoff retry, and strict fault isolation.
        if (remoteItems.isNotEmpty()) {
            val safeCommitBatch = commitBatchSize.coerceIn(1, 200)
            val safeRetries = maxRateLimitRetries.coerceIn(0, 4)
            val pendingCommitIds = ArrayList<String>(safeCommitBatch)
            val semaphore = Semaphore(maxConcurrency.coerceIn(1, 4))

            suspend fun flushPendingLocked() {
                if (pendingCommitIds.isEmpty()) return
                val batch = pendingCommitIds.toList()
                pendingCommitIds.clear()
                try {
                    commitFolderBatch(batch, targetFolderId)
                    addedIds.addAll(batch)
                    succeededCounter.addAndGet(batch.size)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    failedIds.addAll(batch)
                    failedCounter.addAndGet(batch.size)
                    if (firstError == null) firstError = t.message ?: "Database commit failed"
                }
            }

            try {
                for (remoteChunk in remoteItems.chunked(safeCommitBatch)) {
                    coroutineContext.ensureActive()
                    supervisorScope {
                        val jobs = remoteChunk.map { entity ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    val updated = entity.copy(folderId = targetFolderId)
                                    var finalResult: Result<Unit> = Result.failure(
                                        IllegalStateException("Telegram sync failed")
                                    )
                                    var attempt = 0
                                    while (attempt <= safeRetries) {
                                        coroutineContext.ensureActive()
                                        val waitTarget = rateLimitUntilMs.get()
                                        val now = clockMs()
                                        if (waitTarget > now) {
                                            delayFn((waitTarget - now).coerceAtMost(maxRateLimitWaitMs))
                                        }

                                        finalResult = try {
                                            withTimeout(perItemTimeoutMs) {
                                                syncRemoteItem(updated)
                                            }
                                        } catch (timeout: TimeoutCancellationException) {
                                            Result.failure(
                                                IllegalStateException("Timed out updating ${entity.originalFilename}")
                                            )
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (t: Throwable) {
                                            Result.failure(t)
                                        }

                                        if (finalResult.isSuccess) break

                                        val err = finalResult.exceptionOrNull()
                                        val tdErr = err as? TdLibException
                                        val retrySec = TdLibRateLimitParser.parseRetryAfterSeconds(
                                            tdErr?.code ?: 0,
                                            err?.message
                                        )
                                        if (retrySec != null) {
                                            val cooldownMs = (retrySec * 1000L + 250L)
                                                .coerceAtMost(maxRateLimitWaitMs)
                                            val nextUntil = clockMs() + cooldownMs
                                            rateLimitUntilMs.accumulateAndGet(nextUntil) { prev, candidate ->
                                                maxOf(prev, candidate)
                                            }
                                            if (attempt < safeRetries) {
                                                attempt++
                                                delayFn(cooldownMs)
                                                continue
                                            }
                                        } else if (attempt < safeRetries && isTransientFailure(err)) {
                                            val backoffMs = (400L * (1L shl attempt))
                                                .coerceAtMost(maxRateLimitWaitMs)
                                            attempt++
                                            delayFn(backoffMs)
                                            continue
                                        }
                                        break
                                    }

                                    if (finalResult.isSuccess) {
                                        stateMutex.withLock {
                                            pendingCommitIds.add(entity.internalId)
                                            if (pendingCommitIds.size >= safeCommitBatch) {
                                                flushPendingLocked()
                                            }
                                        }
                                    } else {
                                        val err = finalResult.exceptionOrNull()
                                        stateMutex.withLock {
                                            failedIds.add(entity.internalId)
                                            failedCounter.incrementAndGet()
                                            if (firstError == null) {
                                                firstError = err?.message ?: "Telegram sync failed"
                                            }
                                        }
                                    }
                                    emitProgress(doneCounter.incrementAndGet())
                                }
                            }
                        }
                        jobs.awaitAll()
                    }
                    // Commit each chunk immediately so the target folder refreshes progressively.
                    stateMutex.withLock {
                        flushPendingLocked()
                    }
                    emitProgress(doneCounter.get())
                }
            } catch (_: CancellationException) {
                cancelled = true
            } finally {
                // Always flush any remote items that Telegram already accepted before cancellation/exit.
                stateMutex.withLock {
                    if (pendingCommitIds.isNotEmpty()) {
                        runCatching {
                            val batch = pendingCommitIds.toList()
                            pendingCommitIds.clear()
                            commitFolderBatch(batch, targetFolderId)
                            addedIds.addAll(batch)
                            succeededCounter.addAndGet(batch.size)
                        }.onFailure { err ->
                            if (firstError == null) firstError = err.message ?: "Database commit failed"
                        }
                    }
                }
            }
        }

        return BulkFolderRunReport(
            addedIds = addedIds,
            skippedAlreadyInFolderIds = skippedIds,
            failedIds = failedIds,
            firstError = firstError,
            cancelled = cancelled
        )
    }

    private fun isTransientFailure(err: Throwable?): Boolean {
        val msg = err?.message?.lowercase().orEmpty()
        return msg.contains("timeout") ||
            msg.contains("timed out") ||
            msg.contains("temporarily") ||
            msg.contains("retry") ||
            msg.contains("500") ||
            msg.contains("502") ||
            msg.contains("503") ||
            msg.contains("internal server")
    }
}

/**
 * App/repository-scoped coordinator for non-blocking bulk folder transfers with live progress,
 * cancellation, summary display, and one-tap "Retry Failed".
 */
class BulkFolderTransferCoordinator(
    private val scope: CoroutineScope,
    private val executeAdd: suspend (
        ids: List<String>,
        folderId: String,
        onProgress: (done: Int, total: Int) -> Unit
    ) -> Result<AddToFolderResult>,
    private val onFinished: (BulkFolderTransferState) -> Unit = {},
    private val executeAddDetailed: (suspend (
        ids: List<String>,
        folderId: String,
        onProgressDetail: (BulkFolderProgress) -> Unit
    ) -> Result<AddToFolderResult>)? = null
) {
    private val _state = MutableStateFlow<BulkFolderTransferState?>(null)
    val state: StateFlow<BulkFolderTransferState?> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var lastFolder: VirtualFolderEntity? = null

    fun start(
        ids: List<String>,
        folder: VirtualFolderEntity
    ) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return
        activeJob?.cancel()
        lastFolder = folder
        _state.value = BulkFolderTransferState(
            folderId = folder.folderId,
            folderName = folder.name,
            total = distinctIds.size,
            processed = 0,
            isRunning = true,
            phaseLabel = "Adding ${distinctIds.size} item(s) to ${folder.name}…"
        )
        activeJob = scope.launch(Dispatchers.IO) {
            val result = if (executeAddDetailed != null) {
                executeAddDetailed.invoke(distinctIds, folder.folderId) { progress ->
                    val current = _state.value
                    if (current != null && current.folderId == folder.folderId && current.isRunning) {
                        val effectiveTotal = (progress.total + progress.skippedAlreadyInFolder)
                            .coerceAtLeast(progress.processed)
                            .coerceAtLeast(1)
                        val detailParts = buildList {
                            if (progress.succeeded > 0) add("${progress.succeeded} added")
                            if (progress.skippedAlreadyInFolder > 0) add("${progress.skippedAlreadyInFolder} skipped")
                            if (progress.failed > 0) add("${progress.failed} failed")
                        }
                        val detailSuffix = if (detailParts.isNotEmpty()) " (${detailParts.joinToString(", ")})" else ""
                        _state.value = current.copy(
                            processed = progress.processed,
                            total = progress.total.coerceAtLeast(progress.processed).coerceAtLeast(effectiveTotal - progress.skippedAlreadyInFolder),
                            addedCount = progress.succeeded,
                            skippedCount = progress.skippedAlreadyInFolder,
                            phaseLabel = "Adding ${progress.processed} of ${progress.total} to ${folder.name}$detailSuffix…"
                        )
                    }
                }
            } else {
                executeAdd(distinctIds, folder.folderId) { done, total ->
                    val current = _state.value
                    if (current != null && current.folderId == folder.folderId && current.isRunning) {
                        _state.value = current.copy(
                            processed = done,
                            total = total.coerceAtLeast(done),
                            phaseLabel = "Adding $done of $total to ${folder.name}…"
                        )
                    }
                }
            }
            val finalState = result.fold(
                onSuccess = { res ->
                    BulkFolderTransferState(
                        folderId = folder.folderId,
                        folderName = folder.name,
                        total = (res.addedCount + res.skippedAlreadyInFolderCount + res.failedIds.size)
                            .coerceAtLeast(distinctIds.size),
                        processed = res.addedCount + res.skippedAlreadyInFolderCount + res.failedIds.size,
                        addedCount = res.addedCount,
                        skippedCount = res.skippedAlreadyInFolderCount,
                        failedIds = res.failedIds,
                        firstError = res.firstError,
                        isRunning = false,
                        isCancelled = res.cancelled,
                        isComplete = true,
                        phaseLabel = AddToFolderHelper.buildAddedMessage(
                            folderName = folder.name,
                            addedCount = res.addedCount,
                            skippedAlreadyInFolder = res.skippedAlreadyInFolderCount,
                            failedCount = res.failedIds.size,
                            cancelled = res.cancelled
                        )
                    )
                },
                onFailure = { err ->
                    val isCancelled = err is CancellationException
                    BulkFolderTransferState(
                        folderId = folder.folderId,
                        folderName = folder.name,
                        total = distinctIds.size,
                        processed = _state.value?.processed ?: 0,
                        addedCount = _state.value?.addedCount ?: 0,
                        skippedCount = _state.value?.skippedCount ?: 0,
                        failedIds = if (isCancelled) emptyList() else distinctIds,
                        firstError = if (isCancelled) null else (err.message ?: "Transfer failed"),
                        isRunning = false,
                        isCancelled = isCancelled,
                        isComplete = true,
                        phaseLabel = if (isCancelled) {
                            "Cancelled adding to ${folder.name}"
                        } else {
                            err.message ?: "Couldn't add items to ${folder.name}"
                        }
                    )
                }
            )
            _state.value = finalState
            onFinished(finalState)
        }
    }

    fun cancel() {
        val current = _state.value ?: return
        if (!current.isRunning) return
        activeJob?.cancel()
        _state.value = current.copy(
            isRunning = false,
            isCancelled = true,
            isComplete = true,
            phaseLabel = "Cancelling…"
        )
    }

    fun retryFailed() {
        val current = _state.value ?: return
        val folder = lastFolder ?: return
        if (current.failedIds.isEmpty()) return
        start(ids = current.failedIds, folder = folder)
    }

    fun dismiss() {
        if (_state.value?.isRunning == true) return
        _state.value = null
    }
}

/**
 * Formats the exact folder-scoped download summary message required by multi-select Download.
 */
fun buildFolderDownloadSummaryMessage(
    folderName: String,
    queuedCount: Int,
    alreadyActiveCount: Int = 0,
    alreadyOnDeviceCount: Int = 0,
    skippedStorageFullCount: Int = 0
): String {
    val safeFolder = folderName.ifBlank { "Folder" }
    val activeTotal = queuedCount + alreadyActiveCount
    val base = when {
        queuedCount > 0 -> {
            val fileWord = if (queuedCount == 1) "file" else "files"
            if (alreadyOnDeviceCount > 0) {
                "Downloading $queuedCount $fileWord from $safeFolder ($alreadyOnDeviceCount already on device)"
            } else {
                "Downloading $queuedCount $fileWord from $safeFolder"
            }
        }
        alreadyActiveCount > 0 -> {
            val fileWord = if (alreadyActiveCount == 1) "file" else "files"
            "Already downloading $alreadyActiveCount $fileWord from $safeFolder"
        }
        alreadyOnDeviceCount > 0 && skippedStorageFullCount == 0 -> {
            val fileWord = if (alreadyOnDeviceCount == 1) "file is" else "files are"
            "$alreadyOnDeviceCount selected $fileWord already on device"
        }
        else -> "No files queued from $safeFolder"
    }
    return if (skippedStorageFullCount > 0) {
        val skippedWord = if (skippedStorageFullCount == 1) "1 file skipped" else "$skippedStorageFullCount files skipped"
        if (activeTotal > 0) "$base • $skippedWord (low storage)"
        else "Not enough free storage ($skippedWord)"
    } else {
        base
    }
}
