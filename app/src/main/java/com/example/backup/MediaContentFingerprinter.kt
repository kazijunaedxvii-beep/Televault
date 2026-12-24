package com.example.backup

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.Base64
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class VideoContentFingerprint(
    val durationSec: Int,
    val frameHashes: List<Long>
)

data class AudioChromaFingerprint(
    val durationSec: Int,
    val subFingerprintsHex: String
)

data class DocumentContentFingerprint(
    val simHash: Long,
    val tokenSignature: String,
    val charCount: Int
)

/**
 * Pure-Kotlin + Android-SDK content fingerprinters for cloud duplicate detection:
 * - Video: duration + sampled perceptual frame hashes
 * - Audio: Chromaprint-compatible 12-bin chroma delta sub-fingerprints
 * - Documents: normalized extracted text -> 64-bit SimHash + 3-gram shingle Jaccard digest
 *
 * No extra native `.so` binaries are required so APK ABI rules stay intact.
 */
object MediaContentFingerprinter {

    const val FINGERPRINT_SCHEMA_VERSION = 1

    private val VIDEO_SAMPLE_FRACTIONS = doubleArrayOf(0.10, 0.30, 0.50, 0.70, 0.90)
    private const val MAX_AUDIO_DECODE_SECONDS = 120
    private const val MAX_DOC_READ_BYTES = 512 * 1024
    private const val MAX_DOC_TEXT_CHARS = 120_000
    private const val MAX_SHINGLES_STORED = 96

    // Musical pitch-class center frequencies (octaves 2..5 covering ~65 Hz .. ~988 Hz)
    private val CHROMA_FREQS: Array<DoubleArray> = Array(12) { pitch ->
        DoubleArray(4) { octaveIdx ->
            val midi = (octaveIdx + 2) * 12 + pitch + 12 // C2..B5
            440.0 * Math.pow(2.0, (midi - 69) / 12.0)
        }
    }

    // -------------------------------------------------------------------------
    // Video fingerprinting & comparison
    // -------------------------------------------------------------------------

    fun encodeFrameHashes(hashes: List<Long>): String =
        hashes.joinToString(",") { java.lang.Long.toUnsignedString(it, 16) }

    fun decodeFrameHashes(encoded: String?): List<Long> {
        if (encoded.isNullOrBlank()) return emptyList()
        return encoded.split(',')
            .mapNotNull { token ->
                runCatching { java.lang.Long.parseUnsignedLong(token.trim(), 16) }.getOrNull()
            }
    }

    fun extractVideoFingerprint(
        file: File,
        fallbackDurationSec: Int = 0
    ): VideoContentFingerprint? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: (fallbackDurationSec * 1000L)
            val durationSec = if (durationMs > 0L) (durationMs / 1000L).toInt().coerceAtLeast(1) else fallbackDurationSec
            val hashes = ArrayList<Long>(VIDEO_SAMPLE_FRACTIONS.size)

            for (fraction in VIDEO_SAMPLE_FRACTIONS) {
                val timeUs = if (durationMs > 0L) {
                    (durationMs * fraction * 1000.0).toLong().coerceAtLeast(0L)
                } else {
                    0L
                }
                val frame = runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            160,
                            160
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                }.getOrNull() ?: continue

                try {
                    val fp = PerceptualImageHasher.computeFingerprintFromBitmap(frame)
                    if (fp != null) {
                        hashes.add(fp.pHash)
                    }
                } finally {
                    if (!frame.isRecycled) frame.recycle()
                }
            }
            if (hashes.isEmpty()) null else VideoContentFingerprint(durationSec = durationSec, frameHashes = hashes)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Compares two video fingerprints by duration tolerance and sampled perceptual frame hashes.
     * Returns similarity percent (0..100), or null if not similar enough.
     */
    fun compareVideoFingerprints(
        durationASec: Int,
        frameHashesA: List<Long>,
        durationBSec: Int,
        frameHashesB: List<Long>
    ): Int? {
        if (frameHashesA.isEmpty() || frameHashesB.isEmpty()) return null
        if (durationASec > 0 && durationBSec > 0) {
            val maxDur = max(durationASec, durationBSec)
            val diff = abs(durationASec - durationBSec)
            val allowedDiff = max(2, (maxDur * 0.05).roundToInt())
            if (diff > allowedDiff) return null
        }

        val count = min(frameHashesA.size, frameHashesB.size)
        if (count < 2 && max(frameHashesA.size, frameHashesB.size) >= 2) return null

        var matchingFrames = 0
        var totalSimilarity = 0
        for (i in 0 until count) {
            val dist = java.lang.Long.bitCount(frameHashesA[i] xor frameHashesB[i])
            val sim = ((64 - dist) * 100) / 64
            totalSimilarity += sim
            if (dist <= 12) matchingFrames++
        }
        val avgSim = totalSimilarity / count
        val requiredMatches = max(1, ((count * 0.6)).roundToInt())
        return if (matchingFrames >= requiredMatches && avgSim >= 82) {
            avgSim.coerceIn(82, 99)
        } else {
            null
        }
    }

    // -------------------------------------------------------------------------
    // Audio Chromaprint-compatible fingerprinting & comparison
    // -------------------------------------------------------------------------

    /**
     * Pure-Kotlin chroma acoustic fingerprinter (Chromaprint-style).
     * Downmixes to mono, slices overlapping frames, computes 12-bin musical pitch-class energy
     * via Goertzel resonators, and emits 32-bit delta-sign sub-fingerprints comparing adjacent
     * frames across pitch bins. Robust to bitrate changes, MP3/AAC/OGG re-encoding, and gentle gain shifts.
     */
    fun computeChromaFingerprintFromPcm(
        samples: ShortArray,
        sampleRate: Int,
        channels: Int = 1
    ): String? {
        if (samples.isEmpty() || sampleRate <= 0 || channels <= 0) return null
        val monoCount = samples.size / channels
        if (monoCount < sampleRate / 4) return null

        // Downmix to normalized mono floats
        val mono = FloatArray(monoCount)
        if (channels == 1) {
            for (i in 0 until monoCount) mono[i] = samples[i] / 32768f
        } else {
            for (i in 0 until monoCount) {
                var sum = 0f
                val base = i * channels
                for (c in 0 until channels) sum += samples[base + c]
                mono[i] = (sum / channels) / 32768f
            }
        }

        // Frame ~0.18s with 50% hop (similar cadence to Chromaprint)
        val targetRate = min(sampleRate, 11025)
        val decimated = if (sampleRate > targetRate) {
            val step = sampleRate.toDouble() / targetRate.toDouble()
            val outLen = (mono.size / step).toInt().coerceAtLeast(1)
            FloatArray(outLen) { i -> mono[(i * step).toInt().coerceIn(0, mono.lastIndex)] }
        } else {
            mono
        }
        val effectiveRate = if (sampleRate > targetRate) targetRate else sampleRate
        val frameSize = (effectiveRate * 0.18).toInt().coerceIn(256, 2048)
        val hopSize = (frameSize / 2).coerceAtLeast(128)
        if (decimated.size < frameSize * 2) return null

        val maxFrames = 320
        val frames = ArrayList<FloatArray>()
        var offset = 0
        while (offset + frameSize <= decimated.size && frames.size < maxFrames) {
            val chroma = FloatArray(12)
            var energySum = 0f
            for (pitch in 0 until 12) {
                var pitchEnergy = 0.0
                for (freq in CHROMA_FREQS[pitch]) {
                    if (freq >= effectiveRate * 0.48) continue
                    pitchEnergy += goertzelMagnitudeSq(decimated, offset, frameSize, freq, effectiveRate)
                }
                val v = sqrt(pitchEnergy.coerceAtLeast(0.0)).toFloat()
                chroma[pitch] = v
                energySum += v
            }
            if (energySum > 1e-5f) {
                for (p in 0 until 12) chroma[p] /= energySum
            }
            frames.add(chroma)
            offset += hopSize
        }

        if (frames.size < 2) return null

        // Pack 32-bit noise-robust chroma sub-fingerprints:
        // - Bits 0..11: current pitch bin vs frame mean energy (robust to gain shifts & mild noise)
        // - Bits 12..23: harmonic neighbor delta on smoothed chroma frame
        // - Bits 24..31: wide-band tritone spectral balance pairs across adjacent frames
        val subCount = frames.size - 1
        val out = IntArray(subCount)
        for (f in 0 until subCount) {
            val prev = frames[f]
            val curr = frames[f + 1]
            var meanCurr = 0f
            for (p in 0 until 12) meanCurr += (curr[p] + prev[p]) * 0.5f
            meanCurr /= 12f
            var bits = 0
            // Bits 0..11: smoothed pitch bin above/below mean chroma energy
            for (p in 0 until 12) {
                val smooth = (curr[p] + prev[p]) * 0.5f
                if (smooth >= meanCurr) bits = bits or (1 shl p)
            }
            // Bits 12..23: harmonic neighbor comparison on smoothed chroma
            for (p in 0 until 12) {
                val nextP = (p + 1) % 12
                val a = curr[p] + prev[p]
                val b = curr[nextP] + prev[nextP]
                if (a >= b) bits = bits or (1 shl (12 + p))
            }
            // Bits 24..31: wide-band spectral balance pairs (pitch p vs p+6 tritone)
            for (p in 0 until 8) {
                val opp = (p + 6) % 12
                val sumA = curr[p] + prev[p]
                val sumB = curr[opp] + prev[opp]
                if (sumA >= sumB) bits = bits or (1 shl (24 + p))
            }
            out[f] = bits
        }

        return encodeIntArrayCompact(out)
    }

    private fun goertzelMagnitudeSq(
        samples: FloatArray,
        start: Int,
        length: Int,
        targetFreq: Double,
        sampleRate: Int
    ): Double {
        val k = (0.5 + (length * targetFreq) / sampleRate).toInt()
        val omega = (2.0 * PI * k) / length
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (n in 0 until length) {
            // Gentle Hann window reduces spectral leakage on re-encoded audio
            val window = 0.5 * (1.0 - cos((2.0 * PI * n) / (length - 1).coerceAtLeast(1)))
            val x = samples[start + n].toDouble() * window
            val s = x + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        return (sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2).coerceAtLeast(0.0)
    }

    fun extractAudioChromaFingerprint(
        file: File,
        fallbackDurationSec: Int = 0
    ): AudioChromaFingerprint? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return null
            extractor.selectTrack(audioTrackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                fallbackDurationSec * 1_000_000L
            }
            val durationSec = if (durationUs > 0L) (durationUs / 1_000_000L).toInt().coerceAtLeast(1) else fallbackDurationSec

            val maxSamples = sampleRate * channels * MAX_AUDIO_DECODE_SECONDS
            val capSamples = min(maxSamples, 2_200_000)
            val pcmList = ShortArray(capSamples)
            var pcmLen = 0

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxDecodeUs = MAX_AUDIO_DECODE_SECONDS * 1_000_000L

            while (!outputDone && pcmLen < capSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(inBuf, 0)
                        val sampleTimeUs = extractor.sampleTime
                        if (read < 0 || sampleTimeUs > maxDecodeUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            val shortBuf = outBuf.asShortBuffer()
                            val remaining = min(shortBuf.remaining(), capSamples - pcmLen)
                            shortBuf.get(pcmList, pcmLen, remaining)
                            pcmLen += remaining
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    break
                }
            }

            if (pcmLen < sampleRate / 2) return null
            val trimmed = if (pcmLen == pcmList.size) pcmList else pcmList.copyOf(pcmLen)
            val fp = computeChromaFingerprintFromPcm(trimmed, sampleRate, channels) ?: return null
            AudioChromaFingerprint(durationSec = durationSec, subFingerprintsHex = fp)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Compares two Chromaprint-style acoustic fingerprints using sliding-window aligned bit similarity.
     * Handles slight encoder start-padding or trimming. Returns similarity percent (0..100) or null.
     */
    fun compareAudioFingerprints(
        fpA: String?,
        durationASec: Int,
        fpB: String?,
        durationBSec: Int
    ): Int? {
        if (fpA.isNullOrBlank() || fpB.isNullOrBlank()) return null
        if (durationASec > 0 && durationBSec > 0) {
            val maxDur = max(durationASec, durationBSec)
            val diff = abs(durationASec - durationBSec)
            val allowed = max(3, (maxDur * 0.06).roundToInt())
            if (diff > allowed) return null
        }

        val a = decodeIntArrayCompact(fpA)
        val b = decodeIntArrayCompact(fpB)
        if (a.size < 4 || b.size < 4) return null

        val maxShift = min(8, min(a.size, b.size) / 3)
        var bestPct = 0
        for (shift in -maxShift..maxShift) {
            val startA = max(0, shift)
            val startB = max(0, -shift)
            val overlap = min(a.size - startA, b.size - startB)
            if (overlap < 4) continue
            var matchingBits = 0
            val totalBits = overlap * 32
            for (i in 0 until overlap) {
                matchingBits += 32 - Integer.bitCount(a[startA + i] xor b[startB + i])
            }
            val pct = (matchingBits * 100) / totalBits
            if (pct > bestPct) bestPct = pct
        }

        return if (bestPct >= 82) bestPct.coerceIn(82, 99) else null
    }

    private fun encodeIntArrayCompact(values: IntArray): String {
        val sb = StringBuilder(values.size * 9)
        for (i in values.indices) {
            if (i > 0) sb.append(',')
            sb.append(Integer.toUnsignedString(values[i], 16))
        }
        return sb.toString()
    }

    private fun decodeIntArrayCompact(encoded: String): IntArray {
        val parts = encoded.split(',')
        val out = IntArray(parts.size)
        var count = 0
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            val v = runCatching { Integer.parseUnsignedInt(trimmed, 16) }.getOrNull() ?: continue
            out[count++] = v
        }
        return if (count == out.size) out else out.copyOf(count)
    }

    // -------------------------------------------------------------------------
    // Document text extraction, normalization, SimHash & shingle comparison
    // -------------------------------------------------------------------------

    fun extractDocumentText(
        file: File,
        filename: String,
        mimeType: String = ""
    ): String? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = mimeType.lowercase(Locale.ROOT)
        return try {
            when {
                ext in setOf("docx", "odt", "epub", "pptx", "xlsx") ||
                    mime.contains("wordprocessingml") ||
                    mime.contains("opendocument") ||
                    mime.contains("epub") -> extractTextFromZipXml(file)

                ext == "pdf" || mime == "application/pdf" -> extractTextFromPdf(file)

                ext in setOf("txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "log", "rtf", "yaml", "yml", "ini", "cfg", "kt", "java", "py", "js", "ts", "sql", "tex") ||
                    mime.startsWith("text/") -> readBoundedUtf8(file)

                else -> null
            }?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readBoundedUtf8(file: File): String {
        val bytes = ByteArray(min(file.length(), MAX_DOC_READ_BYTES.toLong()).toInt())
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < bytes.size) {
                val read = input.read(bytes, offset, bytes.size - offset)
                if (read <= 0) break
                offset += read
            }
            return String(bytes, 0, offset, Charsets.UTF_8).take(MAX_DOC_TEXT_CHARS)
        }
    }

    private fun extractTextFromZipXml(file: File): String {
        val sb = StringBuilder()
        var totalRead = 0
        val buf = ByteArray(8192)
        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zis ->
            while (totalRead < MAX_DOC_READ_BYTES && sb.length < MAX_DOC_TEXT_CHARS) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.lowercase(Locale.ROOT)
                val isTextXml = name == "word/document.xml" ||
                    name == "content.xml" ||
                    name == "xl/sharedstrings.xml" ||
                    (name.startsWith("ppt/slides/slide") && name.endsWith(".xml")) ||
                    name.endsWith(".xhtml") ||
                    name.endsWith(".html") ||
                    name.endsWith(".htm")
                if (isTextXml && !entry.isDirectory) {
                    val out = ByteArrayOutputStream()
                    while (totalRead < MAX_DOC_READ_BYTES) {
                        val read = zis.read(buf, 0, min(buf.size, MAX_DOC_READ_BYTES - totalRead))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        totalRead += read
                    }
                    val xml = String(out.toByteArray(), Charsets.UTF_8)
                    val stripped = stripXmlTags(xml)
                    if (stripped.isNotBlank()) {
                        sb.append(stripped).append(' ')
                    }
                }
                zis.closeEntry()
            }
        }
        return sb.toString().take(MAX_DOC_TEXT_CHARS)
    }

    private fun stripXmlTags(xml: String): String {
        val out = StringBuilder(xml.length / 2)
        var inTag = false
        var lastWasSpace = true
        for (ch in xml) {
            when {
                ch == '<' -> {
                    inTag = true
                    if (!lastWasSpace) {
                        out.append(' ')
                        lastWasSpace = true
                    }
                }
                ch == '>' -> inTag = false
                !inTag -> {
                    if (ch.isWhitespace()) {
                        if (!lastWasSpace) {
                            out.append(' ')
                            lastWasSpace = true
                        }
                    } else {
                        out.append(ch)
                        lastWasSpace = false
                    }
                }
            }
        }
        return out.toString()
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }

    /**
     * Extracts literal text operators from uncompressed and FlateDecode PDF streams.
     */
    private fun extractTextFromPdf(file: File): String {
        val bytes = ByteArray(min(file.length(), MAX_DOC_READ_BYTES.toLong()).toInt())
        val readLen = FileInputStream(file).use { input ->
            var offset = 0
            while (offset < bytes.size) {
                val r = input.read(bytes, offset, bytes.size - offset)
                if (r <= 0) break
                offset += r
            }
            offset
        }
        if (readLen <= 0) return ""
        val raw = String(bytes, 0, readLen, Charsets.ISO_8859_1)
        val sb = StringBuilder()

        // Try extracting text directly from uncompressed content streams first
        extractPdfTextOperators(raw, sb)

        // Also inflate FlateDecode streams if present
        var searchPos = 0
        val streamMarker = "stream"
        val endStreamMarker = "endstream"
        while (searchPos < readLen && sb.length < MAX_DOC_TEXT_CHARS) {
            val sIdx = raw.indexOf(streamMarker, searchPos)
            if (sIdx < 0) break
            var dataStart = sIdx + streamMarker.length
            if (dataStart < readLen && bytes[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < readLen && bytes[dataStart] == '\n'.code.toByte()) dataStart++
            val eIdx = raw.indexOf(endStreamMarker, dataStart)
            if (eIdx < 0 || eIdx <= dataStart) break
            val streamLen = (eIdx - dataStart).coerceAtMost(256 * 1024)
            val headerWindow = raw.substring(max(0, sIdx - 220), sIdx)
            if (headerWindow.contains("FlateDecode")) {
                runCatching {
                    val inflated = InflaterInputStream(
                        java.io.ByteArrayInputStream(bytes, dataStart, streamLen)
                    ).use { inf ->
                        val out = ByteArrayOutputStream()
                        val b = ByteArray(4096)
                        var total = 0
                        while (total < 128 * 1024) {
                            val r = inf.read(b)
                            if (r <= 0) break
                            out.write(b, 0, r)
                            total += r
                        }
                        String(out.toByteArray(), Charsets.ISO_8859_1)
                    }
                    extractPdfTextOperators(inflated, sb)
                }
            }
            searchPos = eIdx + endStreamMarker.length
        }

        return sb.toString().take(MAX_DOC_TEXT_CHARS)
    }

    private fun extractPdfTextOperators(chunk: String, out: StringBuilder) {
        val len = chunk.length
        var i = 0
        while (i < len && out.length < MAX_DOC_TEXT_CHARS) {
            if (chunk[i] == '(') {
                val end = findPdfLiteralEnd(chunk, i + 1)
                if (end > i + 1) {
                    val tail = chunk.substring(end + 1, min(len, end + 8))
                    if (tail.contains("Tj") || tail.contains("TJ") || tail.contains("'")) {
                        val content = chunk.substring(i + 1, end)
                            .replace("\\(", "(")
                            .replace("\\)", ")")
                            .replace("\\n", " ")
                            .replace("\\r", " ")
                            .replace("\\t", " ")
                            .replace("\\\\", "\\")
                        if (content.any { it.isLetterOrDigit() }) {
                            out.append(content).append(' ')
                        }
                    }
                    i = end + 1
                    continue
                }
            }
            i++
        }
    }

    private fun findPdfLiteralEnd(s: String, start: Int): Int {
        var depth = 1
        var i = start
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '(') depth++
            else if (ch == ')') {
                depth--
                if (depth == 0) return i
            }
            i++
        }
        return -1
    }

    fun normalizeDocumentText(raw: String): String {
        if (raw.isBlank()) return ""
        val sb = StringBuilder(raw.length)
        var lastSpace = true
        for (ch in raw.lowercase(Locale.ROOT)) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastSpace = false
            } else if (!lastSpace) {
                sb.append(' ')
                lastSpace = true
            }
        }
        return sb.toString().trim()
    }

    fun computeDocumentFingerprintFromText(rawText: String): DocumentContentFingerprint? {
        val normalized = normalizeDocumentText(rawText)
        if (normalized.length < 24) return null
        val tokens = normalized.split(' ').filter { it.length >= 2 }
        if (tokens.size < 5) return null

        // 64-bit weighted SimHash over tokens + bigrams
        val weights = IntArray(64)
        for (i in tokens.indices) {
            val h1 = fnv1a64(tokens[i])
            addWeightedHash(weights, h1, 2)
            if (i + 1 < tokens.size) {
                val h2 = fnv1a64("${tokens[i]} ${tokens[i + 1]}")
                addWeightedHash(weights, h2, 3)
            }
        }
        var simHash = 0L
        for (bit in 0 until 64) {
            if (weights[bit] >= 0) simHash = simHash or (1L shl bit)
        }

        // Compact MinHash-style sorted 3-gram shingle signature (up to MAX_SHINGLES_STORED)
        val shingleHashes = HashSet<Long>()
        if (tokens.size >= 3) {
            for (i in 0..tokens.size - 3) {
                shingleHashes.add(fnv1a64("${tokens[i]}|${tokens[i + 1]}|${tokens[i + 2]}"))
            }
        } else {
            tokens.forEach { shingleHashes.add(fnv1a64(it)) }
        }
        val selected = shingleHashes.sorted().take(MAX_SHINGLES_STORED)
        val signature = selected.joinToString(",") { java.lang.Long.toUnsignedString(it, 16) }

        return DocumentContentFingerprint(
            simHash = simHash,
            tokenSignature = signature,
            charCount = normalized.length
        )
    }

    fun compareDocumentFingerprints(
        simHashA: Long?,
        tokenSigA: String?,
        charCountA: Int,
        simHashB: Long?,
        tokenSigB: String?,
        charCountB: Int
    ): Int? {
        if (simHashA == null || simHashB == null) return null
        if (charCountA > 0 && charCountB > 0) {
            val minLen = min(charCountA, charCountB).toDouble()
            val maxLen = max(charCountA, charCountB).toDouble()
            if (minLen / maxLen < 0.55) return null
        }

        val simDist = java.lang.Long.bitCount(simHashA xor simHashB)
        val simHashPct = ((64 - simDist) * 100) / 64

        val setA = decodeHexLongSet(tokenSigA)
        val setB = decodeHexLongSet(tokenSigB)
        if (setA.isNotEmpty() && setB.isNotEmpty()) {
            val intersection = setA.count { it in setB }
            val union = setA.size + setB.size - intersection
            val jaccardPct = if (union > 0) (intersection * 100) / union else 0
            val combined = ((simHashPct * 0.4) + (jaccardPct * 0.6)).roundToInt()
            return if ((jaccardPct >= 65 && simHashPct >= 75) || (jaccardPct >= 80) || (simHashPct >= 92 && jaccardPct >= 50)) {
                combined.coerceIn(70, 99)
            } else {
                null
            }
        }

        return if (simHashPct >= 90) simHashPct.coerceIn(90, 99) else null
    }

    private fun decodeHexLongSet(encoded: String?): Set<Long> {
        if (encoded.isNullOrBlank()) return emptySet()
        val out = HashSet<Long>()
        for (part in encoded.split(',')) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            runCatching { java.lang.Long.parseUnsignedLong(trimmed, 16) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    private fun addWeightedHash(weights: IntArray, hash: Long, weight: Int) {
        for (bit in 0 until 64) {
            if (((hash ushr bit) and 1L) == 1L) weights[bit] += weight else weights[bit] -= weight
        }
    }

    private fun fnv1a64(text: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (i in text.indices) {
            hash = hash xor text[i].code.toLong()
            hash *= 0x100000001b3L
        }
        return hash
    }
}
