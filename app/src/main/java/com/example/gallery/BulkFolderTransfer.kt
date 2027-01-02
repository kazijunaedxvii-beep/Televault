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
 * UI-observable state for an app/ViewModel-scoped bulk add/move transfer.
 * Survives bottom sheet or dialog dismissal so large transfers (50–1,000+ items)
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
)

/**
 * Fault-isolated, bounded-concurrency, rate-limit-aware executor for unlimited bulk folder
 * assignments.
 *
 * - Separates local-only Room updates (fast chunked `@Transaction`, 400 IDs per chunk) from
 *   remote Telegram caption syncs.
 * - Uses [supervisorScope] + per-item `try/catch` + per-item timeout so a single failing or
 *   hanging item (e.g., item #20 hitting FLOOD_WAIT or throwing) NEVER aborts the remaining batch.
 * - Commits succeeded items in batches so progress persists even on cancellation or partial error.
 */
object BulkFolderExecutor {

    const val DEFAULT_DB_CHUNK_SIZE = 400
    const val DEFAULT_REMOTE_CONCURRENCY = 3
    const val DEFAULT_PER_ITEM_TIMEOUT_MS = 15_000L
    const val DEFAULT_MAX_FLOOD_WAIT_CAP_MS = 15_000L
    const val DEFAULT_COMMIT_BATCH_SIZE = 40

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
        delayFn: suspend (Long) -> Unit = { ms -> delay(ms) }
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
            return BulkFolderRunReport(
                addedIds = emptyList(),
                skippedAlreadyInFolderIds = skippedIds,
                failedIds = emptyList()
            )
        }

        onProgress(0, totalToProcess)

        val addedIds = ArrayList<String>(totalToProcess)
        val failedIds = ArrayList<String>()
        val doneCounter = AtomicInteger(0)
        val stateMutex = Mutex()
        val rateLimitUntilMs = AtomicLong(0L)
        var firstError: String? = null
        var cancelled = false

        // Phase A: Commit local-only items immediately in SQLite-safe transactional chunks.
        if (localItems.isNotEmpty()) {
            val safeChunk = dbChunkSize.coerceIn(1, 500)
            for (chunk in localItems.chunked(safeChunk)) {
                coroutineContext.ensureActive()
                val chunkIds = chunk.map { it.internalId }
                try {
                    commitFolderBatch(chunkIds, targetFolderId)
                    addedIds.addAll(chunkIds)
                } catch (ce: CancellationException) {
                    cancelled = true
                    throw ce
                } catch (t: Throwable) {
                    failedIds.addAll(chunkIds)
                    if (firstError == null) firstError = t.message ?: "Local folder update failed"
                }
                val done = doneCounter.addAndGet(chunkIds.size)
                onProgress(done, totalToProcess)
            }
        }

        // Phase B: Sync remote items with bounded concurrency, per-item timeout, FloodWait pacing,
        // and fault isolation.
        if (remoteItems.isNotEmpty()) {
            val pendingCommitIds = ArrayList<String>(commitBatchSize)
            val semaphore = Semaphore(maxConcurrency.coerceIn(1, 6))

            suspend fun flushPendingLocked() {
                if (pendingCommitIds.isEmpty()) return
                val batch = pendingCommitIds.toList()
                pendingCommitIds.clear()
                try {
                    commitFolderBatch(batch, targetFolderId)
                    addedIds.addAll(batch)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    failedIds.addAll(batch)
                    if (firstError == null) firstError = t.message ?: "Database commit failed"
                }
            }

            try {
                supervisorScope {
                    val jobs = remoteItems.map { entity ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                coroutineContext.ensureActive()
                                val waitTarget = rateLimitUntilMs.get()
                                val now = clockMs()
                                if (waitTarget > now) {
                                    delayFn((waitTarget - now).coerceAtMost(maxRateLimitWaitMs))
                                }

                                val updated = entity.copy(folderId = targetFolderId)
                                val syncResult: Result<Unit> = try {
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

                                if (syncResult.isSuccess) {
                                    stateMutex.withLock {
                                        pendingCommitIds.add(entity.internalId)
                                        if (pendingCommitIds.size >= commitBatchSize) {
                                            flushPendingLocked()
                                        }
                                    }
                                } else {
                                    val err = syncResult.exceptionOrNull()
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
                                    }
                                    stateMutex.withLock {
                                        failedIds.add(entity.internalId)
                                        if (firstError == null) {
                                            firstError = err?.message ?: "Telegram sync failed"
                                        }
                                    }
                                }
                                val done = doneCounter.incrementAndGet()
                                onProgress(done, totalToProcess)
                            }
                        }
                    }
                    jobs.awaitAll()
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
}

/**
 * ViewModel/app-scoped coordinator for non-blocking bulk folder transfers with live progress,
 * cancellation, summary display, and one-tap "Retry Failed".
 */
class BulkFolderTransferCoordinator(
    private val scope: CoroutineScope,
    private val executeAdd: suspend (
        ids: List<String>,
        folderId: String,
        onProgress: (done: Int, total: Int) -> Unit
    ) -> Result<AddToFolderResult>,
    private val onFinished: (BulkFolderTransferState) -> Unit = {}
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
            val result = executeAdd(distinctIds, folder.folderId) { done, total ->
                val current = _state.value
                if (current != null && current.folderId == folder.folderId && current.isRunning) {
                    _state.value = current.copy(
                        processed = done,
                        total = total.coerceAtLeast(done),
                        phaseLabel = "Adding $done of $total to ${folder.name}…"
                    )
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
                        addedCount = 0,
                        skippedCount = 0,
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
