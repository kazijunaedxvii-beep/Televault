package com.example.cast

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ServedCastMedia(
    val id: String,
    val file: File,
    val mimeType: String
)

/**
 * Lightweight embedded HTTP/1.1 media server for Google Cast Default Media Receiver.
 *
 * Security & Reliability:
 * - Requires a cryptographically random per-session token in `/media/<token>/<id>` (constant-time check; 403 on mismatch).
 * - Serves ONLY explicitly registered file IDs (zero path traversal).
 * - Full `GET`, `HEAD`, `Accept-Ranges: bytes`, `206 Partial Content`, and `416 Range Not Satisfiable`.
 * - Shuts down cleanly on session end without leaking sockets or threads.
 */
class LocalCastMediaServer(
    val sessionToken: String = CastMediaCompatibility.generateSessionToken(),
    private val bindAddress: InetAddress? = null
) {
    private val registeredMedia = ConcurrentHashMap<String, ServedCastMedia>()
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    @Volatile
    var listeningPort: Int = -1
        private set

    val isRunning: Boolean get() = running.get()

    fun registerMedia(id: String, file: File, mimeType: String): ServedCastMedia {
        val safeId = id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val entry = ServedCastMedia(id = safeId, file = file, mimeType = mimeType)
        registeredMedia[safeId] = entry
        return entry
    }

    fun clearMedia() {
        registeredMedia.clear()
    }

    fun start(): Int {
        if (running.get()) return listeningPort
        val socket = ServerSocket(0, 16, bindAddress)
        socket.reuseAddress = true
        serverSocket = socket
        listeningPort = socket.localPort
        workerPool = Executors.newCachedThreadPool { r ->
            Thread(r, "TeleVaultCastHttp").apply { isDaemon = true }
        }
        running.set(true)
        acceptThread = Thread({
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                } catch (_: Throwable) {
                    if (!running.get()) break else continue
                }
                val pool = workerPool
                if (pool != null && !pool.isShutdown) {
                    pool.execute { handleClient(client) }
                } else {
                    runCatching { client.close() }
                }
            }
        }, "TeleVaultCastAccept").apply {
            isDaemon = true
            start()
        }
        return listeningPort
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        listeningPort = -1
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptThread?.interrupt() }
        acceptThread = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        registeredMedia.clear()
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            socket.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(BufferedInputStream(socket.getInputStream()), Charsets.ISO_8859_1))
            val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeSimpleResponse(out, 400, "Bad Request", "Malformed request line")
                return
            }
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore('?')

            val headers = HashMap<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }

            if (method != "GET" && method != "HEAD") {
                writeSimpleResponse(out, 405, "Method Not Allowed", "Only GET and HEAD supported")
                return
            }

            // Expected route: /media/<token>/<id>
            val segments = rawPath.trim('/').split('/')
            if (segments.size != 3 || segments[0] != "media") {
                writeSimpleResponse(out, 404, "Not Found", "Unknown route")
                return
            }
            val providedToken = segments[1]
            val mediaId = segments[2]

            if (!CastMediaCompatibility.isValidToken(sessionToken, providedToken)) {
                writeSimpleResponse(out, 403, "Forbidden", "Invalid session token")
                return
            }

            val media = registeredMedia[mediaId]
            if (media == null || !media.file.exists() || !media.file.isFile) {
                writeSimpleResponse(out, 404, "Not Found", "Media not available")
                return
            }

            val totalLength = media.file.length()
            val rangeReq = CastMediaCompatibility.parseByteRangeHeader(headers["range"], totalLength)
            when (rangeReq) {
                ByteRangeRequest.Unsatisfiable -> {
                    val hdr = buildString {
                        append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                        append("Content-Range: bytes */$totalLength\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                }
                ByteRangeRequest.Full -> {
                    val hdr = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: ${media.mimeType}\r\n")
                        append("Content-Length: $totalLength\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                    if (method == "GET") {
                        streamRange(media.file, 0L, totalLength, out)
                    }
                }
                is ByteRangeRequest.Partial -> {
                    val length = (rangeReq.endInclusive - rangeReq.start) + 1L
                    val hdr = buildString {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Type: ${media.mimeType}\r\n")
                        append("Content-Range: bytes ${rangeReq.start}-${rangeReq.endInclusive}/$totalLength\r\n")
                        append("Content-Length: $length\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                    if (method == "GET") {
                        streamRange(media.file, rangeReq.start, length, out)
                    }
                }
            }
        } catch (_: SocketException) {
            // Normal when Chromecast cancels a buffered fetch during seek/skip.
        } catch (t: Throwable) {
            Log.d(TAG, "Cast HTTP client error: ${t.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun streamRange(
        file: File,
        startOffset: Long,
        bytesToSend: Long,
        out: BufferedOutputStream
    ) {
        if (bytesToSend <= 0L) return
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(startOffset)
            val buffer = ByteArray(64 * 1024)
            var remaining = bytesToSend
            while (remaining > 0L && running.get()) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read <= 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            out.flush()
        }
    }

    private fun writeSimpleResponse(
        out: BufferedOutputStream,
        code: Int,
        reason: String,
        body: String
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val hdr = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(hdr.toByteArray(Charsets.ISO_8859_1))
        out.write(bytes)
        out.flush()
    }

    companion object {
        private const val TAG = "LocalCastMediaServer"
    }
}
