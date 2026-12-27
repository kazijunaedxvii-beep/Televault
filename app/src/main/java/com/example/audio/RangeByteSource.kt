package com.example.audio

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.example.database.CloudFileEntity
import com.example.storage.StorageRepository
import com.example.telegram.TdLibGateway
import com.example.viewer.TdLibVideoDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Unified seekable byte source interface supporting random-access reads across local files,
 * HTTP/HTTPS Range connections, TDLib cloud streams, and in-memory byte arrays.
 *
 * Enables format parsers to SEEK directly past massive audio payloads (`data` in WAV,
 * `mdat` in MP4/M4A/ALAC, `SSND` in AIFF) to reach trailing metadata (`LIST`/`INFO`, `id3 `,
 * `moov -> udta -> meta -> ilst`) without ever downloading or buffering the entire track.
 */
interface RangeByteSource : AutoCloseable {
    val length: Long

    /**
     * Reads up to [length] bytes starting at [position] into [buffer] starting at [offset].
     * Returns the actual number of bytes read, or -1 if [position] is at or beyond [length].
     */
    fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int

    fun readExactAt(position: Long, length: Int): ByteArray? {
        if (length <= 0) return ByteArray(0)
        val fileLen = this.length
        if (fileLen in 0L..position) return null
        val toRead = if (fileLen > 0L) minOf(length.toLong(), fileLen - position).toInt() else length
        if (toRead <= 0) return null
        val buf = ByteArray(toRead)
        var total = 0
        while (total < toRead) {
            val n = readAt(position + total, buf, total, toRead - total)
            if (n <= 0) break
            total += n
        }
        return if (total == toRead) buf else null
    }

    fun readAsciiStringAt(position: Long, length: Int): String? {
        val bytes = readExactAt(position, length) ?: return null
        return String(bytes, StandardCharsets.ISO_8859_1)
    }

    fun readLittleEndianShortAt(position: Long): Int {
        val bytes = readExactAt(position, 2) ?: return -1
        return (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
    }

    fun readLittleEndianIntAt(position: Long): Int {
        val bytes = readExactAt(position, 4) ?: return -1
        return (bytes[0].toInt() and 0xFF) or
            ((bytes[1].toInt() and 0xFF) shl 8) or
            ((bytes[2].toInt() and 0xFF) shl 16) or
            ((bytes[3].toInt() and 0xFF) shl 24)
    }

    fun readBigEndianIntAt(position: Long): Int {
        val bytes = readExactAt(position, 4) ?: return -1
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }

    fun readBigEndianLongAt(position: Long): Long {
        val bytes = readExactAt(position, 8) ?: return -1L
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (bytes[i].toLong() and 0xFFL)
        }
        return v
    }

    override fun close() {}
}

/**
 * In-memory seekable byte source for raw byte arrays and unit tests.
 */
class ByteArrayRangeByteSource(private val data: ByteArray) : RangeByteSource {
    override val length: Long = data.size.toLong()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (position < 0L || position >= data.size.toLong()) return -1
        val available = (data.size.toLong() - position).toInt()
        val toRead = min(length, available)
        if (toRead <= 0) return -1
        System.arraycopy(data, position.toInt(), buffer, offset, toRead)
        return toRead
    }
}

/**
 * High-performance file seekable source backed by [RandomAccessFile].
 */
class FileRangeByteSource(private val file: File) : RangeByteSource {
    private val lock = Any()
    private val raf: RandomAccessFile = RandomAccessFile(file, "r")
    override val length: Long = file.length()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int = synchronized(lock) {
        if (position < 0L || position >= raf.length()) return -1
        raf.seek(position)
        return raf.read(buffer, offset, length)
    }

    override fun close() = synchronized(lock) {
        runCatching { raf.close() }
        Unit
    }
}

/**
 * Chunked HTTP/HTTPS Range byte source with strict total-bytes-transferred limits.
 * Uses the shared [OkHttpClient] connection pool and caches chunks in memory so repeated
 * small seeks do not trigger redundant HTTP round-trips.
 */
class HttpRangeByteSource(
    private val url: String,
    private val client: OkHttpClient,
    knownLength: Long = -1L,
    private val maxTotalBytes: Long = DEFAULT_MAX_TAG_READ_BYTES
) : RangeByteSource {

    @Volatile
    private var totalBytesTransferred: Long = 0L
    private val chunkCache = ConcurrentHashMap<Long, ByteArray>()
    private var detectedLength: Long = knownLength

    override val length: Long
        get() = detectedLength

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (position < 0L) return -1
        if (detectedLength in 0L..position) return -1
        if (length <= 0) return 0
        if (totalBytesTransferred >= maxTotalBytes) return -1

        val chunkIndex = position / CHUNK_SIZE
        val chunkOffset = (position % CHUNK_SIZE).toInt()
        val chunkStart = chunkIndex * CHUNK_SIZE
        val chunk = getOrFetchChunk(chunkStart) ?: return -1

        if (chunkOffset >= chunk.size) return -1
        val availableInChunk = chunk.size - chunkOffset
        val toCopy = min(length, availableInChunk)
        System.arraycopy(chunk, chunkOffset, buffer, offset, toCopy)
        return toCopy
    }

    private fun getOrFetchChunk(chunkStart: Long): ByteArray? {
        chunkCache[chunkStart]?.let { return it }
        if (totalBytesTransferred >= maxTotalBytes) return null

        val chunkEnd = chunkStart + CHUNK_SIZE - 1
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=$chunkStart-$chunkEnd")
            .build()

        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 206 && response.code != 200) {
                    return null
                }
                val contentRange = response.header("Content-Range")
                if (contentRange != null && detectedLength <= 0L) {
                    val totalStr = contentRange.substringAfterLast('/', "")
                    totalStr.toLongOrNull()?.let { detectedLength = it }
                }
                val body = response.body ?: return null
                val bytes = body.bytes()
                totalBytesTransferred += bytes.size.toLong()
                chunkCache[chunkStart] = bytes
                bytes
            }
        }.getOrNull()
    }

    override fun close() {
        chunkCache.clear()
    }

    companion object {
        const val CHUNK_SIZE = 64 * 1024L
        const val DEFAULT_MAX_TAG_READ_BYTES = 8 * 1024 * 1024L
    }
}

/**
 * TDLib seekable byte source wrapping [TdLibVideoDataSource] with range window caching.
 * Allows seeking to trailing metadata (e.g. M4A `moov` at EOF or WAV `LIST` after `data`)
 * without downloading the multi-megabyte audio payload.
 */
@OptIn(UnstableApi::class)
class TdLibRangeByteSource(
    private val tdLibGateway: TdLibGateway,
    private val fileId: Int,
    knownSize: Long,
    private val streamUri: Uri,
    private val refresher: (suspend () -> Int?)? = null,
    private val maxTotalBytes: Long = HttpRangeByteSource.DEFAULT_MAX_TAG_READ_BYTES
) : RangeByteSource {

    override val length: Long = knownSize
    @Volatile
    private var totalBytesRead: Long = 0L
    private val chunkCache = ConcurrentHashMap<Long, ByteArray>()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (position < 0L || (this.length in 0L..position)) return -1
        if (length <= 0) return 0
        if (totalBytesRead >= maxTotalBytes) return -1

        val chunkIndex = position / CHUNK_SIZE
        val chunkOffset = (position % CHUNK_SIZE).toInt()
        val chunkStart = chunkIndex * CHUNK_SIZE
        val chunk = getOrFetchChunk(chunkStart) ?: return -1

        if (chunkOffset >= chunk.size) return -1
        val available = chunk.size - chunkOffset
        val toCopy = min(length, available)
        System.arraycopy(chunk, chunkOffset, buffer, offset, toCopy)
        return toCopy
    }

    private fun getOrFetchChunk(chunkStart: Long): ByteArray? {
        chunkCache[chunkStart]?.let { return it }
        if (totalBytesRead >= maxTotalBytes) return null

        val toFetch = minOf(CHUNK_SIZE, (this.length - chunkStart).coerceAtLeast(0L)).toInt()
        if (toFetch <= 0) return null

        val source = TdLibVideoDataSource(
            tdLibGateway = tdLibGateway,
            fileId = fileId,
            knownSize = length,
            deleteTdLibTempOnClose = false,
            refreshFileId = refresher
        )

        return try {
            val spec = DataSpec.Builder()
                .setUri(streamUri)
                .setPosition(chunkStart)
                .setLength(toFetch.toLong())
                .build()
            source.open(spec)
            val chunk = ByteArray(toFetch)
            var read = 0
            while (read < toFetch) {
                val n = source.read(chunk, read, toFetch - read)
                if (n == C.RESULT_END_OF_INPUT || n <= 0) break
                read += n
            }
            val finalBytes = if (read == toFetch) chunk else chunk.copyOf(read)
            totalBytesRead += finalBytes.size.toLong()
            chunkCache[chunkStart] = finalBytes
            finalBytes
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { source.close() }
        }
    }

    override fun close() {
        chunkCache.clear()
    }

    companion object {
        const val CHUNK_SIZE = 64 * 1024L
    }
}

object RangeByteSourceFactory {

    fun createForFile(file: File): RangeByteSource = FileRangeByteSource(file)

    fun createForBytes(bytes: ByteArray): RangeByteSource = ByteArrayRangeByteSource(bytes)

    fun createForCloud(
        cloudFile: CloudFileEntity,
        streamUri: Uri,
        tdLibGateway: TdLibGateway,
        storageRepository: StorageRepository,
        okHttpClient: OkHttpClient
    ): RangeByteSource? {
        val scheme = streamUri.scheme?.lowercase() ?: return null
        return when (scheme) {
            "televault-stream" -> {
                val fileId = TdLibVideoDataSource.parseFileId(streamUri)
                    ?: cloudFile.telegramFileId
                    ?: return null
                val knownSize = streamUri.getQueryParameter("size")?.toLongOrNull()
                    ?: cloudFile.fileSize.coerceAtLeast(0L)
                val refresher: suspend () -> Int? = {
                    storageRepository.refreshLiveTdLibFileId(cloudFile.internalId)?.first
                }
                TdLibRangeByteSource(
                    tdLibGateway = tdLibGateway,
                    fileId = fileId,
                    knownSize = knownSize,
                    streamUri = streamUri,
                    refresher = refresher
                )
            }
            "http", "https" -> {
                HttpRangeByteSource(
                    url = streamUri.toString(),
                    client = okHttpClient,
                    knownLength = cloudFile.fileSize.coerceAtLeast(0L)
                )
            }
            "file" -> {
                val path = streamUri.path ?: return null
                val f = File(path)
                if (f.exists()) FileRangeByteSource(f) else null
            }
            else -> null
        }
    }
}
