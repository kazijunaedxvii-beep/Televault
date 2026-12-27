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
import okhttp3.OkHttpClient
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
 * Uses seekable [RangeByteSource] and [AudioTagReader] to reach trailing metadata blocks
 * (WAV LIST/INFO, id3, M4A/ALAC moov/udta/meta/ilst) while respecting strict byte caps.
 */
@Singleton
class StreamingAudioHeaderFetcher @Inject constructor(
    private val tdLibGateway: TdLibGateway,
    private val storageRepository: StorageRepository,
    private val audioMetadataReader: AudioMetadataReader,
    private val transportBridge: MusicServiceTransportBridge,
    private val okHttpClient: OkHttpClient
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
        if (!audioMetadataReader.isStreamHeaderBackfillNeededAsync(cloudFile, forceRefresh = forceRefresh)) {
            return@withContext null
        }
        if (!inFlightKeys.add(trackKey)) {
            return@withContext null
        }
        try {
            currentCoroutineContext().ensureActive()

            // 1. Primary: Unified seekable RangeByteSource + AudioTagReader (supports WAV LIST/INFO/id3, M4A/ALAC moov/ilst, FLAC, MP3)
            val rangeSource = RangeByteSourceFactory.createForCloud(
                cloudFile = cloudFile,
                streamUri = streamUri,
                tdLibGateway = tdLibGateway,
                storageRepository = storageRepository,
                okHttpClient = okHttpClient
            )

            var parsed: ParsedAudioTags? = null
            if (rangeSource != null) {
                runCatching {
                    rangeSource.use { source ->
                        val result = AudioTagReader.parse(source)
                        parsed = result.toParsedAudioTags()
                    }
                }
            }

            // 2. Secondary fallback: Prefix probe if seekable source yielded no tags
            val tagFound = parsed != null && (
                parsed!!.artworkBytes != null ||
                !parsed!!.title.isNullOrBlank() ||
                !parsed!!.artist.isNullOrBlank() ||
                !parsed!!.albumArtist.isNullOrBlank() ||
                !parsed!!.album.isNullOrBlank() ||
                !parsed!!.genre.isNullOrBlank() ||
                parsed!!.sampleRateHz > 0 ||
                parsed!!.durationMs > 0L
            )

            if (!tagFound) {
                val maxCapBytes = StreamingHeaderProbe.HARD_MAX_HEADER_BYTES
                val scheme = streamUri.scheme?.lowercase()
                val prefixBytes = when (scheme) {
                    "televault-stream" -> readTdLibPrefix(cloudFile, streamUri, maxCapBytes)
                    "http", "https" -> readHttpRangePrefix(streamUri.toString(), maxCapBytes)
                    else -> null
                }
                if (prefixBytes != null && prefixBytes.size >= 12) {
                    var fallbackParsed = AudioTagParser.parseFromBytes(prefixBytes)
                    val isWavRiff = prefixBytes.size >= 12 &&
                        prefixBytes[0] == 'R'.code.toByte() &&
                        prefixBytes[1] == 'I'.code.toByte() &&
                        prefixBytes[2] == 'F'.code.toByte() &&
                        prefixBytes[3] == 'F'.code.toByte() &&
                        prefixBytes[8] == 'W'.code.toByte() &&
                        prefixBytes[9] == 'A'.code.toByte() &&
                        prefixBytes[10] == 'V'.code.toByte() &&
                        prefixBytes[11] == 'E'.code.toByte()
                    val needsWavTail = isWavRiff &&
                        fallbackParsed.title.isNullOrBlank() &&
                        fallbackParsed.artist.isNullOrBlank() &&
                        fallbackParsed.album.isNullOrBlank() &&
                        fallbackParsed.artworkBytes == null
                    val knownSize = streamUri.getQueryParameter("size")?.toLongOrNull()
                        ?: cloudFile.fileSize.coerceAtLeast(0L)
                    if (needsWavTail && scheme == "televault-stream" && knownSize > prefixBytes.size.toLong()) {
                        val tailBytes = readTdLibWavTail(
                            cloudFile = cloudFile,
                            streamUri = streamUri,
                            knownSize = knownSize,
                            prefixEndOffset = prefixBytes.size.toLong()
                        )
                        if (tailBytes != null && tailBytes.size >= 16) {
                            val tailParsed = AudioTagParser.parseWavTrailingChunks(tailBytes)
                            fallbackParsed = mergeParsedTags(primary = tailParsed, secondary = fallbackParsed)
                        }
                    }
                    parsed = if (parsed != null) mergeParsedTags(primary = parsed!!, secondary = fallbackParsed) else fallbackParsed
                }
            }

            val finalParsed = parsed
            val hasUsefulData = finalParsed != null && (
                finalParsed.artworkBytes != null ||
                !finalParsed.title.isNullOrBlank() ||
                !finalParsed.artist.isNullOrBlank() ||
                !finalParsed.albumArtist.isNullOrBlank() ||
                !finalParsed.album.isNullOrBlank() ||
                !finalParsed.genre.isNullOrBlank() ||
                finalParsed.sampleRateHz > 0 ||
                finalParsed.durationMs > 0L
            )
            if (!hasUsefulData || finalParsed == null) {
                audioMetadataReader.markStreamHeaderAttempted(cloudFile, isTransientError = false)
                return@withContext null
            }
            audioMetadataReader.saveExtractedStreamTags(
                file = cloudFile,
                parsed = finalParsed,
                media3BitrateBps = media3BitrateBps,
                media3AverageBitrateBps = media3AverageBitrateBps
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Stream header extraction skipped for ${cloudFile.internalId}: ${t.message}")
            runCatching { audioMetadataReader.markStreamHeaderAttempted(cloudFile, isTransientError = true) }
            null
        } finally {
            inFlightKeys.remove(trackKey)
        }
    }

    private fun mergeParsedTags(primary: ParsedAudioTags, secondary: ParsedAudioTags): ParsedAudioTags {
        return ParsedAudioTags(
            title = primary.title ?: secondary.title,
            artist = primary.artist ?: secondary.artist,
            albumArtist = primary.albumArtist ?: secondary.albumArtist,
            album = primary.album ?: secondary.album,
            trackNumber = primary.trackNumber ?: secondary.trackNumber,
            discNumber = primary.discNumber ?: secondary.discNumber,
            year = primary.year ?: secondary.year,
            genre = primary.genre ?: secondary.genre,
            durationMs = if (primary.durationMs > 0L) primary.durationMs else secondary.durationMs,
            sampleRateHz = if (primary.sampleRateHz > 0) primary.sampleRateHz else secondary.sampleRateHz,
            bitDepth = if (primary.bitDepth > 0) primary.bitDepth else secondary.bitDepth,
            channels = if (primary.channels > 0) primary.channels else secondary.channels,
            bitrateKbps = if (primary.bitrateKbps > 0) primary.bitrateKbps else secondary.bitrateKbps,
            artworkBytes = primary.artworkBytes ?: secondary.artworkBytes,
            artworkMimeType = primary.artworkMimeType ?: secondary.artworkMimeType,
            embeddedArtworkBytes = maxOf(primary.embeddedArtworkBytes, secondary.embeddedArtworkBytes)
        )
    }

    @OptIn(UnstableApi::class)
    private suspend fun readTdLibWavTail(
        cloudFile: CloudFileEntity,
        streamUri: Uri,
        knownSize: Long,
        prefixEndOffset: Long
    ): ByteArray? {
        if (knownSize <= prefixEndOffset) return null
        val tailStart = maxOf(prefixEndOffset, knownSize - MAX_WAV_TAIL_BYTES)
        val tailLen = (knownSize - tailStart).toInt()
        if (tailLen < 16) return null
        val fileId = TdLibVideoDataSource.parseFileId(streamUri)
            ?: cloudFile.telegramFileId
            ?: return null
        val refresher: suspend () -> Int? = {
            storageRepository.refreshLiveTdLibFileId(cloudFile.internalId)?.first
        }
        val source = TdLibVideoDataSource(
            tdLibGateway = tdLibGateway,
            fileId = fileId,
            knownSize = knownSize,
            deleteTdLibTempOnClose = false,
            refreshFileId = refresher
        )
        return try {
            val acc = ByteArrayOutputStream(tailLen)
            val chunk = ByteArray(16 * 1024)
            val dataSpec = DataSpec.Builder()
                .setUri(streamUri)
                .setPosition(tailStart)
                .setLength(tailLen.toLong())
                .build()
            source.open(dataSpec)
            var total = 0
            while (total < tailLen) {
                currentCoroutineContext().ensureActive()
                val toRead = min(chunk.size, tailLen - total)
                val n = source.read(chunk, 0, toRead)
                if (n == C.RESULT_END_OF_INPUT || n <= 0) break
                acc.write(chunk, 0, n)
                total += n
            }
            acc.toByteArray().takeIf { it.size >= 16 }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { source.close() }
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
        private const val MAX_WAV_TAIL_BYTES = 256L * 1024L
    }
}
