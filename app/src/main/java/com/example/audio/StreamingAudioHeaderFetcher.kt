package com.example.audio

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.example.database.CloudFileEntity
import com.example.storage.StorageRepository
import com.example.telegram.TdLibGateway
import com.example.viewer.TdLibVideoDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Deduplicated, bounded-memory background header & embedded artwork extractor for
 * cloud-streamed audio files (TDLib `televault-stream://` and HTTP/HTTPS range links).
 *
 * Reuses bytes already buffered in Media3's `SimpleCache` whenever available, expands
 * dynamically using [StreamingHeaderProbe] so large covers (>64 KB) are not truncated,
 * and enforces a strict hard cap so full lossless audio payloads are never downloaded.
 */
@Singleton
class StreamingAudioHeaderFetcher @Inject constructor(
    private val tdLibGateway: TdLibGateway,
    private val storageRepository: StorageRepository,
    private val audioMetadataReader: AudioMetadataReader,
    private val transportBridge: MusicServiceTransportBridge
) {
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()

    /**
     * Extracts embedded header tags (`TITLE`, `ARTIST`, `ALBUM`, `STREAMINFO`, etc.) and
     * full-resolution cover art (`METADATA_BLOCK_PICTURE`, `ID3v2 APIC`, `MP4 covr`) from
     * a streaming cloud track without blocking playback start.
     *
     * Returns the updated [AudioTrackMeta] when new tags or artwork were extracted, or `null`
     * if skipped (already cached, duplicate in-flight, or header unreadable).
     */
    @OptIn(UnstableApi::class)
    suspend fun fetchAndCacheHeaderMetadata(
        cloudFile: CloudFileEntity,
        streamUri: Uri,
        media3BitrateBps: Int = -1,
        media3AverageBitrateBps: Int = -1,
        forceRefresh: Boolean = false
    ): AudioTrackMeta? = withContext(Dispatchers.IO) {
        val trackKey = cloudFile.internalId
        if (!forceRefresh && audioMetadataReader.hasVerifiedEmbeddedArt(cloudFile)) {
            return@withContext null
        }
        if (!inFlightKeys.add(trackKey)) {
            return@withContext null
        }
        try {
            currentCoroutineContext().ensureActive()
            val maxCapBytes = StreamingHeaderProbe.HARD_MAX_HEADER_BYTES
            val prefixBytes = when (streamUri.scheme?.lowercase()) {
                "televault-stream" -> readTdLibPrefix(cloudFile, streamUri, maxCapBytes)
                "http", "https" -> readHttpRangePrefix(streamUri.toString(), maxCapBytes)
                else -> null
            }
            if (prefixBytes == null || prefixBytes.size < 12) {
                return@withContext null
            }
            currentCoroutineContext().ensureActive()
            val parsed = AudioTagParser.parseFromBytes(prefixBytes)
            val hasUsefulData = parsed.artworkBytes != null ||
                !parsed.title.isNullOrBlank() ||
                !parsed.artist.isNullOrBlank() ||
                !parsed.album.isNullOrBlank() ||
                parsed.sampleRateHz > 0 ||
                parsed.durationMs > 0L
            if (!hasUsefulData) {
                return@withContext null
            }
            audioMetadataReader.saveExtractedStreamTags(
                file = cloudFile,
                parsed = parsed,
                media3BitrateBps = media3BitrateBps,
                media3AverageBitrateBps = media3AverageBitrateBps
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Stream header extraction skipped for ${cloudFile.internalId}: ${t.message}")
            null
        } finally {
            inFlightKeys.remove(trackKey)
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun readTdLibPrefix(
        cloudFile: CloudFileEntity,
        streamUri: Uri,
        maxCapBytes: Int
    ): ByteArray? {
        val cacheKey = TdLibVideoDataSource.buildStableCacheKey(streamUri)
        val cachedInitial = runCatching {
            transportBridge.readCachedStreamPrefix?.invoke(cacheKey, maxCapBytes)
        }.getOrNull()

        if (cachedInitial != null && cachedInitial.size >= 12) {
            val nextNeed = StreamingHeaderProbe.nextRequiredPrefixBytes(
                loaded = cachedInitial,
                loadedLength = cachedInitial.size,
                maxCapBytes = maxCapBytes
            )
            // Already have the complete header in SimpleCache — zero extra network I/O!
            if (nextNeed == null) {
                return cachedInitial
            }
        }

        val initialFileId = TdLibVideoDataSource.parseFileId(streamUri)
            ?: cloudFile.telegramFileId
            ?: return cachedInitial
        val knownSize = streamUri.getQueryParameter("size")?.toLongOrNull()
            ?: cloudFile.fileSize.coerceAtLeast(0L)
        val fileLimit = if (knownSize > 0L) min(knownSize, maxCapBytes.toLong()).toInt() else maxCapBytes
        if (fileLimit < 12) return cachedInitial

        val refresher: suspend () -> Int? = {
            storageRepository.refreshLiveTdLibFileId(cloudFile.internalId)?.first
        }
        val source = TdLibVideoDataSource(
            tdLibGateway = tdLibGateway,
            fileId = initialFileId,
            knownSize = knownSize,
            deleteTdLibTempOnClose = false,
            refreshFileId = refresher
        )
        return try {
            val acc = ByteArrayOutputStream(StreamingHeaderProbe.INITIAL_PROBE_BYTES)
            val chunk = ByteArray(16 * 1024)
            var currentTarget = min(StreamingHeaderProbe.INITIAL_PROBE_BYTES, fileLimit)
            var offset = cachedInitial?.size?.toLong()?.takeIf { it > 0L } ?: 0L
            if (cachedInitial != null && cachedInitial.isNotEmpty()) {
                acc.write(cachedInitial)
            }

            while (offset < fileLimit.toLong()) {
                currentCoroutineContext().ensureActive()
                val reqTarget = min(currentTarget, fileLimit)
                val remainingForTarget = (reqTarget.toLong() - offset).coerceAtLeast(0L)
                if (remainingForTarget > 0L) {
                    val dataSpec = DataSpec.Builder()
                        .setUri(streamUri)
                        .setPosition(offset)
                        .setLength(remainingForTarget)
                        .build()
                    source.open(dataSpec)
                    try {
                        var readInWindow = 0L
                        while (readInWindow < remainingForTarget) {
                            currentCoroutineContext().ensureActive()
                            val toRead = min(chunk.size.toLong(), remainingForTarget - readInWindow).toInt()
                            val n = source.read(chunk, 0, toRead)
                            if (n == C.RESULT_END_OF_INPUT || n <= 0) break
                            acc.write(chunk, 0, n)
                            readInWindow += n.toLong()
                            offset += n.toLong()
                        }
                    } finally {
                        runCatching { source.close() }
                    }
                    if (offset < reqTarget.toLong()) {
                        // Reached EOF before target window
                        break
                    }
                }

                val currentBytes = acc.toByteArray()
                val nextTarget = StreamingHeaderProbe.nextRequiredPrefixBytes(
                    loaded = currentBytes,
                    loadedLength = currentBytes.size,
                    maxCapBytes = fileLimit
                ) ?: return currentBytes
                if (nextTarget <= currentBytes.size) return currentBytes
                currentTarget = min(nextTarget, fileLimit)
            }
            acc.toByteArray().takeIf { it.size >= 12 }
        } finally {
            runCatching { source.close() }
        }
    }

    /**
     * Reads a bounded header prefix from an HTTP/HTTPS URL using `Range: bytes=start-end`.
     * Gracefully caps the stream if the origin server ignores `Range` and replies `200 OK`.
     */
    private suspend fun readHttpRangePrefix(
        urlString: String,
        maxCapBytes: Int
    ): ByteArray? {
        val acc = ByteArrayOutputStream(StreamingHeaderProbe.INITIAL_PROBE_BYTES)
        var offset = 0
        var target = min(StreamingHeaderProbe.INITIAL_PROBE_BYTES, maxCapBytes)

        while (offset < maxCapBytes) {
            currentCoroutineContext().ensureActive()
            val endInclusive = (target - 1).coerceAtLeast(offset)
            val conn = (URL(urlString).openConnection() as? HttpURLConnection) ?: return null
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Range", "bytes=$offset-$endInclusive")
            try {
                val code = conn.responseCode
                if (code !in setOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL)) {
                    return acc.toByteArray().takeIf { it.size >= 12 }
                }
                val serverIgnoredRange = code == HttpURLConnection.HTTP_OK && offset > 0
                if (serverIgnoredRange) {
                    // Server ignored Range header on an expansion read; keep what we already fetched.
                    return acc.toByteArray().takeIf { it.size >= 12 }
                }
                val stream: InputStream = conn.inputStream ?: return null
                val chunk = ByteArray(16 * 1024)
                val maxToReadThisCall = (target - offset).coerceAtLeast(0)
                var readThisCall = 0
                while (readThisCall < maxToReadThisCall) {
                    currentCoroutineContext().ensureActive()
                    val n = stream.read(chunk, 0, min(chunk.size, maxToReadThisCall - readThisCall))
                    if (n <= 0) break
                    acc.write(chunk, 0, n)
                    readThisCall += n
                    offset += n
                }
                if (code == HttpURLConnection.HTTP_OK && offset >= maxCapBytes) {
                    return acc.toByteArray()
                }
                if (readThisCall < maxToReadThisCall) {
                    return acc.toByteArray().takeIf { it.size >= 12 }
                }
            } finally {
                runCatching { conn.disconnect() }
            }

            val loaded = acc.toByteArray()
            val nextTarget = StreamingHeaderProbe.nextRequiredPrefixBytes(
                loaded = loaded,
                loadedLength = loaded.size,
                maxCapBytes = maxCapBytes
            ) ?: return loaded
            if (nextTarget <= loaded.size) return loaded
            target = min(nextTarget, maxCapBytes)
        }
        return acc.toByteArray().takeIf { it.size >= 12 }
    }

    companion object {
        private const val TAG = "StreamHeaderFetcher"
    }
}
