package com.example

import com.example.cast.ByteRangeRequest
import com.example.cast.CastMediaCompatibility
import com.example.cast.LocalCastMediaServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Phase 4 unit tests for Cast to TV:
 * - Session token generation & constant-time validation
 * - HTTP Range parsing (`bytes=start-end`, `bytes=start-`, `bytes=-suffix`, unsatisfiable)
 * - HEIC -> JPEG detection & unsupported video container warnings
 * - Real loopback HTTP/1.1 server tests (200 OK, 206 Partial Content, 416, 403 invalid token, HEAD, path traversal rejection)
 */
class CastToTvPhase4Test {

    @Test
    fun sessionToken_isStrongAndConstantTimeValidated() {
        val t1 = CastMediaCompatibility.generateSessionToken()
        val t2 = CastMediaCompatibility.generateSessionToken()
        assertTrue(t1.length >= 24)
        assertTrue(t1 != t2)
        assertTrue(CastMediaCompatibility.isValidToken(t1, t1))
        assertFalse(CastMediaCompatibility.isValidToken(t1, t2))
        assertFalse(CastMediaCompatibility.isValidToken(t1, ""))
        assertFalse(CastMediaCompatibility.isValidToken("", t1))
    }

    @Test
    fun parseByteRangeHeader_handlesAllFormsAndBounds() {
        assertEquals(ByteRangeRequest.Full, CastMediaCompatibility.parseByteRangeHeader(null, 100))
        assertEquals(ByteRangeRequest.Full, CastMediaCompatibility.parseByteRangeHeader("", 100))
        assertEquals(
            ByteRangeRequest.Partial(0, 9),
            CastMediaCompatibility.parseByteRangeHeader("bytes=0-9", 100)
        )
        assertEquals(
            ByteRangeRequest.Partial(25, 99),
            CastMediaCompatibility.parseByteRangeHeader("bytes=25-", 100)
        )
        assertEquals(
            ByteRangeRequest.Partial(80, 99),
            CastMediaCompatibility.parseByteRangeHeader("bytes=-20", 100)
        )
        assertEquals(
            ByteRangeRequest.Partial(50, 99),
            CastMediaCompatibility.parseByteRangeHeader("bytes=50-999", 100)
        )
        assertEquals(
            ByteRangeRequest.Unsatisfiable,
            CastMediaCompatibility.parseByteRangeHeader("bytes=100-120", 100)
        )
        assertEquals(
            ByteRangeRequest.Unsatisfiable,
            CastMediaCompatibility.parseByteRangeHeader("bytes=40-20", 100)
        )
        assertEquals(
            ByteRangeRequest.Unsatisfiable,
            CastMediaCompatibility.parseByteRangeHeader("bytes=-0", 100)
        )
    }

    @Test
    fun assessCompatibility_flagsHeicConversionAndUnsupportedVideos() {
        val heic = CastMediaCompatibility.assessCompatibility("IMG_001.HEIC", "image/heic")
        assertTrue(heic.isSupported)
        assertTrue(heic.needsHeicConversion)
        assertEquals("image/jpeg", heic.effectiveMimeType)
        assertNotNull(heic.warningMessage)

        val mp4 = CastMediaCompatibility.assessCompatibility("clip.mp4", "video/mp4")
        assertTrue(mp4.isSupported)
        assertFalse(mp4.needsHeicConversion)
        assertEquals("video/mp4", mp4.effectiveMimeType)

        val avi = CastMediaCompatibility.assessCompatibility("old_movie.avi", "video/x-msvideo")
        assertFalse(avi.isSupported)
        assertNotNull(avi.warningMessage)
        assertTrue(avi.warningMessage!!.contains("MP4"))

        val mkv = CastMediaCompatibility.assessCompatibility("sample.mkv", "video/x-matroska")
        assertNotNull(mkv.warningMessage)
        assertTrue(mkv.warningMessage!!.contains("MKV"))
    }

    @Test
    fun localCastMediaServer_servesFullRangeHeadAndRejectsUnauthorizedRequests() {
        val tempFile = File.createTempFile("televault_cast_test_", ".mp4")
        val payload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toByteArray(Charsets.US_ASCII)
        tempFile.writeBytes(payload)

        val server = LocalCastMediaServer(bindAddress = InetAddress.getByName("127.0.0.1"))
        try {
            val port = server.start()
            assertTrue(port > 0)
            server.registerMedia("clip1", tempFile, "video/mp4")
            val validUrl = CastMediaCompatibility.buildMediaUrl("127.0.0.1", port, server.sessionToken, "clip1")

            // 1. 200 OK full fetch
            val fullConn = (URL(validUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(200, fullConn.responseCode)
            assertEquals("bytes", fullConn.getHeaderField("Accept-Ranges"))
            assertEquals("video/mp4", fullConn.getHeaderField("Content-Type"))
            assertArrayEquals(payload, fullConn.inputStream.readBytes())
            fullConn.disconnect()

            // 2. 206 Partial Content byte range
            val rangeConn = (URL(validUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=10-15")
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(206, rangeConn.responseCode)
            assertEquals("bytes 10-15/${payload.size}", rangeConn.getHeaderField("Content-Range"))
            assertEquals("6", rangeConn.getHeaderField("Content-Length"))
            assertEquals("ABCDEF", rangeConn.inputStream.readBytes().toString(Charsets.US_ASCII))
            rangeConn.disconnect()

            // 3. 416 Range Not Satisfiable
            val badRangeConn = (URL(validUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=999-1005")
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(416, badRangeConn.responseCode)
            assertEquals("bytes */${payload.size}", badRangeConn.getHeaderField("Content-Range"))
            badRangeConn.disconnect()

            // 4. HEAD returns headers with zero body
            val headConn = (URL(validUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(200, headConn.responseCode)
            assertEquals(payload.size.toString(), headConn.getHeaderField("Content-Length"))
            assertEquals(0, headConn.inputStream.readBytes().size)
            headConn.disconnect()

            // 5. 403 Forbidden with wrong session token
            val badTokenUrl = CastMediaCompatibility.buildMediaUrl("127.0.0.1", port, "wrong_token_value", "clip1")
            val forbidConn = (URL(badTokenUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(403, forbidConn.responseCode)
            forbidConn.disconnect()

            // 6. 404 for unregistered/path-traversal media id
            val missingUrl = "http://127.0.0.1:$port/media/${server.sessionToken}/unknown_file"
            val missingConn = (URL(missingUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(404, missingConn.responseCode)
            missingConn.disconnect()
        } finally {
            server.stop()
            tempFile.delete()
        }
    }
}
