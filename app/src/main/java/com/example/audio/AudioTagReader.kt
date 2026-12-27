package com.example.audio

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Unified, format-aware audio metadata and embedded artwork reader supporting all major formats:
 * - WAV / RIFF (PCM, IEEE Float, WAVE_FORMAT_EXTENSIBLE, LIST/INFO, embedded id3/ID3 chunks)
 * - M4A / MP4 / AAC / ALAC (ftyp, largesize 64-bit mdat, moov at start OR EOF, udta -> meta -> ilst)
 * - FLAC (optional leading ID3v2, STREAMINFO, VORBIS_COMMENT, PICTURE)
 * - MP3 (ID3v2.2 / v2.3 / v2.4, synchsafe, unsync, and EOF 128-byte ID3v1)
 * - OGG Vorbis & OPUS (OggS container, VorbisComments, METADATA_BLOCK_PICTURE)
 * - AIFF / AIFC (COMM, SSND skip, NAME, AUTH, embedded ID3)
 *
 * Operates on any [RangeByteSource] (local file, in-memory array, HTTP Range, or TDLib stream)
 * and seeks past audio payloads (`data`, `mdat`, `SSND`) to read metadata anywhere in the file.
 */
data class AudioTagResult(
    val title: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long = 0L,
    val format: String? = null,
    val codec: String? = null,
    val bitrateKbps: Int = 0,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val artworkBytes: ByteArray? = null,
    val artworkMimeType: String? = null,
    val embeddedArtworkBytes: Long = 0L
) {
    fun toParsedAudioTags(): ParsedAudioTags = ParsedAudioTags(
        title = title,
        artist = artist,
        albumArtist = albumArtist,
        album = album,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
        genre = genre,
        durationMs = durationMs,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channels = channels,
        bitrateKbps = bitrateKbps,
        artworkBytes = artworkBytes,
        artworkMimeType = artworkMimeType,
        embeddedArtworkBytes = embeddedArtworkBytes
    )
}

object AudioTagReader {

    private const val MAX_ID3_TAG_BYTES = 32 * 1024 * 1024
    private const val MAX_METADATA_BLOCK_BYTES = 16 * 1024 * 1024
    private const val MAX_ARTWORK_BYTES = 12 * 1024 * 1024
    private const val MAX_TEXT_FRAME_BYTES = 64 * 1024
    private const val FRONT_COVER_TYPE = 3
    private const val OTHER_PICTURE_TYPE = 0

    fun parse(source: RangeByteSource): AudioTagResult {
        if (source.length in 1L..11L) return AudioTagResult()

        val header = source.readExactAt(0L, 16) ?: return AudioTagResult()

        // 1. MP4 / M4A / ALAC / AAC (`ftyp` at bytes 4..7)
        if (header.size >= 8 &&
            header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        ) {
            return parseMp4(source)
        }

        // 2. WAV / RIFF (`RIFF` at 0..3, `WAVE` at 8..11)
        if (header.size >= 12 &&
            header[0] == 'R'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() &&
            header[9] == 'A'.code.toByte() &&
            header[10] == 'V'.code.toByte() &&
            header[11] == 'E'.code.toByte()
        ) {
            return parseWav(source)
        }

        // 3. AIFF / AIFC (`FORM` at 0..3, `AIFF` or `AIFC` at 8..11)
        if (header.size >= 12 &&
            header[0] == 'F'.code.toByte() &&
            header[1] == 'O'.code.toByte() &&
            header[2] == 'R'.code.toByte() &&
            header[3] == 'M'.code.toByte()
        ) {
            val formType = String(header, 8, 4, StandardCharsets.ISO_8859_1)
            if (formType == "AIFF" || formType == "AIFC") {
                return parseAiff(source, formType)
            }
        }

        // 4. Native FLAC (`fLaC` at 0..3)
        if (header.size >= 4 &&
            header[0] == 'f'.code.toByte() &&
            header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() &&
            header[3] == 'C'.code.toByte()
        ) {
            return parseFlac(source, startOffset = 4L)
        }

        // 5. ID3-prefixed files (MP3 or ID3v2-prefixed FLAC / WAV)
        if (header.size >= 10 &&
            header[0] == 'I'.code.toByte() &&
            header[1] == 'D'.code.toByte() &&
            header[2] == '3'.code.toByte()
        ) {
            val major = header[3].toInt() and 0xFF
            if (major in 2..4) {
                val tagSize = decodeSynchsafeInt(header, 6)
                val id3Result = parseId3v2FromSource(source, 0L, tagSize)
                val nextOffset = 10L + tagSize.toLong()
                val nextMagic = source.readExactAt(nextOffset, 4)
                if (nextMagic != null &&
                    nextMagic[0] == 'f'.code.toByte() &&
                    nextMagic[1] == 'L'.code.toByte() &&
                    nextMagic[2] == 'a'.code.toByte() &&
                    nextMagic[3] == 'C'.code.toByte()
                ) {
                    val flacResult = parseFlac(source, startOffset = nextOffset + 4L)
                    return mergeTagResults(flacResult, id3Result)
                }
                return id3Result.copy(format = id3Result.format ?: "MP3")
            }
        }

        // 6. Ogg container (Vorbis / Opus)
        if (header.size >= 4 &&
            header[0] == 'O'.code.toByte() &&
            header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() &&
            header[3] == 'S'.code.toByte()
        ) {
            return parseOgg(source)
        }

        // 7. Check for ID3v1 at EOF for raw MP3 files lacking ID3v2
        if (source.length >= 128L) {
            val v1 = parseId3v1FromSource(source)
            if (v1 != null) return v1.copy(format = "MP3")
        }

        return AudioTagResult()
    }

    // ---------------------------------------------------------------------------------------------
    // WAV / RIFF Parser
    // ---------------------------------------------------------------------------------------------

    private fun parseWav(source: RangeByteSource): AudioTagResult {
        var id3Tags = AudioTagResult()
        var infoTitle: String? = null
        var infoArtist: String? = null
        var infoAlbum: String? = null
        var infoTrack: Int? = null
        var infoYear: Int? = null
        var infoGenre: String? = null

        var sampleRateHz = 0
        var channels = 0
        var bitDepth = 0
        var byteRate = 0L
        var dataSize = 0L
        var formatTag = 1
        var codecName = "PCM"

        var pos = 12L
        var chunksCount = 0
        val fileLimit = if (source.length > 0L) source.length else Long.MAX_VALUE

        while (pos + 8L <= fileLimit && chunksCount < 256) {
            chunksCount++
            val chunkId = source.readAsciiStringAt(pos, 4) ?: break
            val chunkSizeRaw = source.readLittleEndianIntAt(pos + 4L).toLong() and 0xFFFFFFFFL
            if (chunkSizeRaw > Int.MAX_VALUE.toLong()) break
            val pad = if ((chunkSizeRaw and 1L) != 0L) 1L else 0L
            val payloadPos = pos + 8L
            val nextChunkPos = payloadPos + chunkSizeRaw + pad
            if (nextChunkPos <= pos) break

            when {
                chunkId.equals("fmt ", ignoreCase = true) && chunkSizeRaw in 16L..1024L -> {
                    val fmt = source.readExactAt(payloadPos, chunkSizeRaw.toInt())
                    if (fmt != null && fmt.size >= 16) {
                        formatTag = (fmt[0].toInt() and 0xFF) or ((fmt[1].toInt() and 0xFF) shl 8)
                        channels = (fmt[2].toInt() and 0xFF) or ((fmt[3].toInt() and 0xFF) shl 8)
                        sampleRateHz = decodeLittleEndianInt(fmt, 4)
                        byteRate = decodeLittleEndianInt(fmt, 8).toLong() and 0xFFFFFFFFL
                        bitDepth = (fmt[14].toInt() and 0xFF) or ((fmt[15].toInt() and 0xFF) shl 8)
                        if (fmt.size >= 20 && bitDepth == 0) {
                            val validBits = (fmt[18].toInt() and 0xFF) or ((fmt[19].toInt() and 0xFF) shl 8)
                            if (validBits in 8..64) bitDepth = validBits
                        }
                        codecName = when (formatTag) {
                            1 -> "PCM"
                            3 -> "IEEE_FLOAT"
                            6 -> "ALAW"
                            7 -> "MULAW"
                            0xFFFE -> "EXTENSIBLE"
                            else -> "WAV"
                        }
                    }
                }
                chunkId.equals("data", ignoreCase = true) -> {
                    dataSize = chunkSizeRaw
                    // SEEK directly past audio payload! Never download or buffer PCM data.
                }
                chunkId.equals("id3 ", ignoreCase = true) || chunkId.equals("ID3 ", ignoreCase = true) -> {
                    if (chunkSizeRaw in 10L..MAX_ID3_TAG_BYTES.toLong()) {
                        val header = source.readExactAt(payloadPos, 10)
                        if (header != null &&
                            header[0] == 'I'.code.toByte() &&
                            header[1] == 'D'.code.toByte() &&
                            header[2] == '3'.code.toByte()
                        ) {
                            val id3BodyLen = (chunkSizeRaw - 10L).toInt()
                            val parsed = parseId3v2FromSource(source, payloadPos, id3BodyLen)
                            id3Tags = mergeTagResults(parsed, id3Tags)
                        }
                    }
                }
                chunkId.equals("LIST", ignoreCase = true) && chunkSizeRaw in 4L..(MAX_TEXT_FRAME_BYTES * 8L) -> {
                    val listType = source.readAsciiStringAt(payloadPos, 4)
                    if (listType != null && listType.equals("INFO", ignoreCase = true)) {
                        val listBytes = source.readExactAt(payloadPos, chunkSizeRaw.toInt())
                        if (listBytes != null) {
                            var p = 4
                            var subCount = 0
                            while (p + 8 <= listBytes.size && subCount < 128) {
                                subCount++
                                val subId = String(listBytes, p, 4, StandardCharsets.ISO_8859_1)
                                val subSizeLong = decodeLittleEndianInt(listBytes, p + 4).toLong() and 0xFFFFFFFFL
                                p += 8
                                val remaining = (listBytes.size - p).toLong()
                                if (subSizeLong < 0L || subSizeLong > remaining) break
                                val subSize = subSizeLong.toInt()
                                if (subSize > 0) {
                                    val text = decodeInfoText(listBytes, p, subSize)
                                    if (text != null) {
                                        when (subId.uppercase(Locale.US)) {
                                            "INAM" -> if (infoTitle == null) infoTitle = text
                                            "IART" -> if (infoArtist == null) infoArtist = text
                                            "IPRD" -> if (infoAlbum == null) infoAlbum = text
                                            "ITRK" -> if (infoTrack == null) infoTrack = parseLeadingPositiveInt(text)
                                            "ICRD" -> if (infoYear == null) infoYear = parseYear(text)
                                            "IGNR" -> if (infoGenre == null) infoGenre = text
                                        }
                                    }
                                }
                                val step = subSize + (if ((subSize and 1) != 0) 1 else 0)
                                if (step <= 0 && subSize == 0) continue
                                p += step
                            }
                        }
                    }
                }
            }
            pos = nextChunkPos
        }

        val durationMs = if (byteRate > 0L && dataSize > 0L) {
            (dataSize * 1000L) / byteRate
        } else if (sampleRateHz > 0 && channels > 0 && bitDepth > 0 && dataSize > 0L) {
            val bytesPerSample = (channels * bitDepth) / 8
            if (bytesPerSample > 0) (dataSize * 1000L) / (sampleRateHz * bytesPerSample) else 0L
        } else 0L

        val bitrateKbps = if (byteRate > 0L) {
            (byteRate * 8L / 1000L).toInt()
        } else if (sampleRateHz > 0 && channels > 0 && bitDepth > 0) {
            ((sampleRateHz.toLong() * channels.toLong() * bitDepth.toLong()) / 1000L).toInt()
        } else 0

        return AudioTagResult(
            title = id3Tags.title ?: infoTitle,
            artist = id3Tags.artist ?: infoArtist,
            albumArtist = id3Tags.albumArtist,
            album = id3Tags.album ?: infoAlbum,
            trackNumber = id3Tags.trackNumber ?: infoTrack,
            discNumber = id3Tags.discNumber,
            year = id3Tags.year ?: infoYear,
            genre = id3Tags.genre ?: infoGenre,
            durationMs = if (id3Tags.durationMs > 0L) id3Tags.durationMs else durationMs,
            format = "WAV",
            codec = codecName,
            bitrateKbps = if (id3Tags.bitrateKbps > 0) id3Tags.bitrateKbps else bitrateKbps,
            sampleRateHz = if (id3Tags.sampleRateHz > 0) id3Tags.sampleRateHz else sampleRateHz,
            bitDepth = if (id3Tags.bitDepth > 0) id3Tags.bitDepth else bitDepth,
            channels = if (id3Tags.channels > 0) id3Tags.channels else channels,
            artworkBytes = id3Tags.artworkBytes,
            artworkMimeType = id3Tags.artworkMimeType,
            embeddedArtworkBytes = id3Tags.embeddedArtworkBytes
        )
    }

    // ---------------------------------------------------------------------------------------------
    // M4A / MP4 / ALAC / AAC Parser (Seek past mdat, support moov at start or EOF)
    // ---------------------------------------------------------------------------------------------

    private fun parseMp4(source: RangeByteSource): AudioTagResult {
        var pos = 0L
        var boxCount = 0
        val fileLimit = if (source.length > 0L) source.length else Long.MAX_VALUE

        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var durationMs = 0L
        var sampleRateHz = 0
        var channels = 0
        var bitDepth = 0
        var bitrateKbps = 0
        var codecName = "AAC"
        var artBytes: ByteArray? = null
        var artMime: String? = null

        while (pos + 8L <= fileLimit && boxCount < 64) {
            boxCount++
            val size32 = source.readBigEndianIntAt(pos).toLong() and 0xFFFFFFFFL
            val boxType = source.readAsciiStringAt(pos + 4L, 4) ?: break
            val headerLen: Long
            val boxSize: Long
            when (size32) {
                0L -> {
                    boxSize = fileLimit - pos
                    headerLen = 8L
                }
                1L -> {
                    boxSize = source.readBigEndianLongAt(pos + 8L)
                    headerLen = 16L
                }
                else -> {
                    boxSize = size32
                    headerLen = 8L
                }
            }
            if (boxSize < headerLen || boxSize > fileLimit - pos) break
            val payloadStart = pos + headerLen
            val payloadSize = boxSize - headerLen

            if (boxType == "mdat") {
                // SEEK directly past media payload! Never download or buffer mdat bytes.
                pos += boxSize
                continue
            }

            if (boxType == "moov") {
                if (payloadSize in 8L..MAX_METADATA_BLOCK_BYTES.toLong()) {
                    val moovBytes = source.readExactAt(payloadStart, payloadSize.toInt())
                    if (moovBytes != null) {
                        forEachMp4Child(moovBytes, 0, moovBytes.size) { type, start, end ->
                            when (type) {
                                "mvhd" -> {
                                    val dur = parseMp4MvhdDurationMs(moovBytes, start, end)
                                    if (dur > 0L && durationMs <= 0L) durationMs = dur
                                }
                                "trak" -> {
                                    // Parse stsd inside trak to inspect audio sample entry (alac, mp4a)
                                    parseMp4AudioSampleEntry(moovBytes, start, end)?.let { audioInfo ->
                                        if (audioInfo.codec != null) codecName = audioInfo.codec
                                        if (audioInfo.sampleRateHz > 0) sampleRateHz = audioInfo.sampleRateHz
                                        if (audioInfo.bitDepth > 0) bitDepth = audioInfo.bitDepth
                                        if (audioInfo.channels > 0) channels = audioInfo.channels
                                        if (audioInfo.bitrateKbps > 0) bitrateKbps = audioInfo.bitrateKbps
                                    }
                                }
                                "udta" -> {
                                    forEachMp4Child(moovBytes, start, end) { udtaChild, uStart, uEnd ->
                                        if (udtaChild == "meta") {
                                            // CRITICAL: `meta` is a FullBox (4 bytes version + flags header before children)
                                            val metaChildrenStart = uStart + 4
                                            if (metaChildrenStart < uEnd) {
                                                forEachMp4Child(moovBytes, metaChildrenStart, uEnd) { metaChild, mStart, mEnd ->
                                                    if (metaChild == "ilst") {
                                                        forEachMp4Child(moovBytes, mStart, mEnd) { itemType, iStart, iEnd ->
                                                            parseMp4IlstItem(moovBytes, itemType, iStart, iEnd)?.let { item ->
                                                                when (itemType) {
                                                                    "\u00A9nam" -> if (title == null) title = item.text
                                                                    "\u00A9ART" -> if (artist == null) artist = item.text
                                                                    "aART" -> if (albumArtist == null) albumArtist = item.text
                                                                    "\u00A9alb" -> if (album == null) album = item.text
                                                                    "trkn" -> if (trackNumber == null) trackNumber = item.intValue
                                                                    "disk" -> if (discNumber == null) discNumber = item.intValue
                                                                    "\u00A9day" -> if (year == null) year = parseYear(item.text)
                                                                    "\u00A9gen" -> if (genre == null) genre = item.text
                                                                    "gnre" -> if (genre == null) genre = item.text ?: item.intValue?.let { id3v1GenreName(it - 1) }
                                                                    "covr" -> if (artBytes == null && item.bytes != null) {
                                                                        artBytes = item.bytes
                                                                        artMime = item.mimeType
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            pos += boxSize
        }

        val formatLabel = if (codecName == "ALAC") "ALAC" else "M4A"
        if (bitrateKbps <= 0 && durationMs > 0L && source.length > 0L) {
            bitrateKbps = ((source.length * 8L) / durationMs).toInt()
        }

        return AudioTagResult(
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            album = album,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            durationMs = durationMs,
            format = formatLabel,
            codec = codecName,
            bitrateKbps = bitrateKbps,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            channels = channels,
            artworkBytes = artBytes,
            artworkMimeType = artMime,
            embeddedArtworkBytes = artBytes?.size?.toLong() ?: 0L
        )
    }

    private data class Mp4AudioInfo(
        val codec: String? = null,
        val sampleRateHz: Int = 0,
        val bitDepth: Int = 0,
        val channels: Int = 0,
        val bitrateKbps: Int = 0
    )

    private fun parseMp4AudioSampleEntry(moov: ByteArray, trakStart: Int, trakEnd: Int): Mp4AudioInfo? {
        var result: Mp4AudioInfo? = null
        forEachMp4Child(moov, trakStart, trakEnd) { mdiaType, mdiaStart, mdiaEnd ->
            if (mdiaType != "mdia") return@forEachMp4Child
            forEachMp4Child(moov, mdiaStart, mdiaEnd) { minfType, minfStart, minfEnd ->
                if (minfType != "minf") return@forEachMp4Child
                forEachMp4Child(moov, minfStart, minfEnd) { stblType, stblStart, stblEnd ->
                    if (stblType != "stbl") return@forEachMp4Child
                    forEachMp4Child(moov, stblStart, stblEnd) { stsdType, stsdStart, stsdEnd ->
                        if (stsdType != "stsd" || stsdEnd - stsdStart < 8) return@forEachMp4Child
                        // stsd is FullBox (4 bytes) + entry_count (4 bytes)
                        val entriesStart = stsdStart + 8
                        forEachMp4Child(moov, entriesStart, stsdEnd) { entryType, eStart, eEnd ->
                            val entryLen = eEnd - eStart
                            if (entryLen >= 28) {
                                val channels = ((moov[eStart + 16].toInt() and 0xFF) shl 8) or
                                    (moov[eStart + 17].toInt() and 0xFF)
                                var sampleSize = ((moov[eStart + 18].toInt() and 0xFF) shl 8) or
                                    (moov[eStart + 19].toInt() and 0xFF)
                                val sampleRate = decodeBigEndianInt(moov, eStart + 22) ushr 16

                                var isAlac = entryType.equals("alac", ignoreCase = true)
                                if (isAlac) {
                                    // Parse child `alac` atom inside audio sample entry for bit depth
                                    forEachMp4Child(moov, eStart + 28, eEnd) { childType, cStart, cEnd ->
                                        if (childType == "alac" && cEnd - cStart >= 24) {
                                            // alac atom payload: bitDepth at cStart + 17
                                            val bd = moov[cStart + 17].toInt() and 0xFF
                                            if (bd in 8..32) sampleSize = bd
                                        }
                                    }
                                }
                                val codec = if (isAlac) "ALAC" else if (entryType.equals("mp4a", ignoreCase = true)) "AAC" else entryType.uppercase(Locale.US)
                                result = Mp4AudioInfo(
                                    codec = codec,
                                    sampleRateHz = sampleRate,
                                    bitDepth = sampleSize,
                                    channels = channels
                                )
                            }
                        }
                    }
                }
            }
        }
        return result
    }

    private fun parseMp4MvhdDurationMs(data: ByteArray, start: Int, end: Int): Long {
        if (end - start < 20) return 0L
        val version = data[start].toInt() and 0xFF
        return if (version == 1) {
            if (end - start < 32) return 0L
            val timescale = decodeBigEndianInt(data, start + 20).toLong() and 0xFFFFFFFFL
            val duration = decodeBigEndianLong(data, start + 24)
            if (timescale > 0L && duration > 0L) (duration * 1000L) / timescale else 0L
        } else {
            val timescale = decodeBigEndianInt(data, start + 12).toLong() and 0xFFFFFFFFL
            val duration = decodeBigEndianInt(data, start + 16).toLong() and 0xFFFFFFFFL
            if (timescale > 0L && duration > 0L) (duration * 1000L) / timescale else 0L
        }
    }

    private data class Mp4IlstValue(
        val text: String? = null,
        val intValue: Int? = null,
        val bytes: ByteArray? = null,
        val mimeType: String? = null
    )

    private fun parseMp4IlstItem(data: ByteArray, itemType: String, start: Int, end: Int): Mp4IlstValue? {
        var result: Mp4IlstValue? = null
        forEachMp4Child(data, start, end) { childType, cStart, cEnd ->
            if (childType != "data" || cEnd - cStart < 8) return@forEachMp4Child
            val typeIndicator = decodeBigEndianInt(data, cStart)
            val payloadStart = cStart + 8
            val payloadLen = cEnd - payloadStart
            if (payloadLen <= 0) return@forEachMp4Child

            if (itemType == "covr") {
                if (result == null && payloadLen <= MAX_ARTWORK_BYTES) {
                    val imgBytes = data.copyOfRange(payloadStart, cEnd)
                    if (AudioMetadataNormalizer.isValidImageBytes(imgBytes)) {
                        val mime = when (typeIndicator) {
                            13 -> "image/jpeg"
                            14 -> "image/png"
                            else -> when (AudioMetadataNormalizer.extensionForImage(null, imgBytes)) {
                                "png" -> "image/png"
                                "webp" -> "image/webp"
                                "gif" -> "image/gif"
                                else -> "image/jpeg"
                            }
                        }
                        result = Mp4IlstValue(bytes = imgBytes, mimeType = mime)
                    }
                }
            } else if ((itemType == "trkn" || itemType == "disk") && payloadLen >= 4) {
                if (result == null) {
                    val num = ((data[payloadStart + 2].toInt() and 0xFF) shl 8) or
                        (data[payloadStart + 3].toInt() and 0xFF)
                    if (num > 0) result = Mp4IlstValue(intValue = num)
                }
            } else if (itemType == "gnre" && payloadLen >= 2 && typeIndicator == 0) {
                if (result == null) {
                    val num = ((data[payloadStart].toInt() and 0xFF) shl 8) or
                        (data[payloadStart + 1].toInt() and 0xFF)
                    if (num > 0) result = Mp4IlstValue(intValue = num)
                }
            } else if (typeIndicator == 1 || typeIndicator == 2 || typeIndicator == 0) {
                if (result == null && payloadLen <= MAX_TEXT_FRAME_BYTES) {
                    val charset = if (typeIndicator == 2) StandardCharsets.UTF_16BE else StandardCharsets.UTF_8
                    val text = String(data, payloadStart, payloadLen, charset)
                        .replace("\uFEFF", "")
                        .trim()
                        .ifBlank { null }
                    if (text != null) {
                        result = Mp4IlstValue(text = text)
                    }
                }
            }
        }
        return result
    }

    private fun forEachMp4Child(
        data: ByteArray,
        start: Int,
        end: Int,
        onBox: (type: String, payloadStart: Int, payloadEnd: Int) -> Unit
    ) {
        var pos = start
        var safety = 0
        while (pos + 8 <= end && safety < 256) {
            safety++
            val size32 = decodeBigEndianInt(data, pos).toLong() and 0xFFFFFFFFL
            val type = String(data, pos + 4, 4, StandardCharsets.ISO_8859_1)
            val headerLen: Long
            val boxSize: Long
            when (size32) {
                0L -> {
                    boxSize = (end - pos).toLong()
                    headerLen = 8L
                }
                1L -> {
                    if (pos + 16 > end) break
                    boxSize = decodeBigEndianLong(data, pos + 8)
                    headerLen = 16L
                }
                else -> {
                    boxSize = size32
                    headerLen = 8L
                }
            }
            if (boxSize < headerLen) break
            val payloadStart = (pos + headerLen).toInt()
            val boxEnd = (pos + boxSize).coerceAtMost(end.toLong()).toInt()
            if (payloadStart > boxEnd) break
            onBox(type, payloadStart, boxEnd)
            pos = boxEnd
        }
    }

    // ---------------------------------------------------------------------------------------------
    // FLAC Parser
    // ---------------------------------------------------------------------------------------------

    private fun parseFlac(source: RangeByteSource, startOffset: Long): AudioTagResult {
        var pos = startOffset
        var isLast = false
        var blocks = 0

        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null

        var sampleRateHz = 0
        var channels = 0
        var bitDepth = 0
        var durationMs = 0L

        var bestArtBytes: ByteArray? = null
        var bestArtMime: String? = null
        var bestArtRank = -1
        var totalArtBytes = 0L

        while (!isLast && blocks < 128 && pos + 4L <= source.length) {
            blocks++
            val blockHeader = source.readExactAt(pos, 4) ?: break
            val headerByte = blockHeader[0].toInt() and 0xFF
            isLast = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val blockLength = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                ((blockHeader[2].toInt() and 0xFF) shl 8) or
                (blockHeader[3].toInt() and 0xFF)
            pos += 4L

            if (blockLength < 0 || blockLength > MAX_METADATA_BLOCK_BYTES) break

            when (blockType) {
                0 -> { // STREAMINFO (34 bytes)
                    val data = source.readExactAt(pos, blockLength)
                    if (data != null && data.size >= 18) {
                        sampleRateHz = ((data[10].toInt() and 0xFF) shl 12) or
                            ((data[11].toInt() and 0xFF) shl 4) or
                            ((data[12].toInt() and 0xF0) ushr 4)
                        channels = (((data[12].toInt() and 0x0E) ushr 1) + 1)
                        bitDepth = (((data[12].toInt() and 0x01) shl 4) or
                            ((data[13].toInt() and 0xF0) ushr 4)) + 1
                        val totalSamples = ((data[13].toLong() and 0x0FL) shl 32) or
                            ((data[14].toLong() and 0xFFL) shl 24) or
                            ((data[15].toLong() and 0xFFL) shl 16) or
                            ((data[16].toLong() and 0xFFL) shl 8) or
                            (data[17].toLong() and 0xFFL)
                        if (sampleRateHz > 0 && totalSamples > 0L) {
                            durationMs = (totalSamples * 1000L) / sampleRateHz
                        }
                    }
                }
                4 -> { // VORBIS_COMMENT
                    val data = source.readExactAt(pos, blockLength)
                    if (data != null) {
                        parseVorbisComments(data) { key, value ->
                            when (key) {
                                "TITLE" -> if (title == null) title = value
                                "ARTIST" -> if (artist == null) artist = value
                                "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist == null) albumArtist = value
                                "ALBUM" -> if (album == null) album = value
                                "TRACKNUMBER", "TRACK" -> if (trackNumber == null) trackNumber = parseLeadingPositiveInt(value)
                                "DISCNUMBER", "DISC" -> if (discNumber == null) discNumber = parseLeadingPositiveInt(value)
                                "DATE", "YEAR", "ORIGINALDATE" -> if (year == null) year = parseYear(value)
                                "GENRE" -> if (genre == null) genre = value
                                "METADATA_BLOCK_PICTURE" -> if (bestArtRank < 2) {
                                    val decoded = runCatching { java.util.Base64.getMimeDecoder().decode(value) }.getOrNull()
                                    val pic = decoded?.let { parseFlacPicture(it) }
                                    if (pic != null && AudioMetadataNormalizer.isValidImageBytes(pic.bytes)) {
                                        val rank = pictureTypePriority(pic.pictureType)
                                        if (bestArtBytes == null || rank > bestArtRank) {
                                            bestArtBytes = pic.bytes
                                            bestArtMime = pic.mimeType
                                            bestArtRank = rank
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                6 -> { // PICTURE
                    if (blockLength <= MAX_ARTWORK_BYTES && bestArtRank < 2) {
                        val data = source.readExactAt(pos, blockLength)
                        if (data != null) {
                            val pic = parseFlacPicture(data)
                            if (pic != null && AudioMetadataNormalizer.isValidImageBytes(pic.bytes)) {
                                totalArtBytes += blockLength.toLong()
                                val rank = pictureTypePriority(pic.pictureType)
                                if (bestArtBytes == null || rank > bestArtRank) {
                                    bestArtBytes = pic.bytes
                                    bestArtMime = pic.mimeType
                                    bestArtRank = rank
                                }
                            }
                        }
                    }
                }
            }
            pos += blockLength.toLong()
        }

        val bitrateKbps = if (durationMs > 0L && source.length > 0L) {
            ((source.length * 8L) / durationMs).toInt()
        } else 0

        return AudioTagResult(
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            album = album,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            durationMs = durationMs,
            format = "FLAC",
            codec = "FLAC",
            bitrateKbps = bitrateKbps,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            channels = channels,
            artworkBytes = bestArtBytes,
            artworkMimeType = bestArtMime,
            embeddedArtworkBytes = totalArtBytes.coerceAtLeast(bestArtBytes?.size?.toLong() ?: 0L)
        )
    }

    // ---------------------------------------------------------------------------------------------
    // AIFF / AIFC Parser
    // ---------------------------------------------------------------------------------------------

    private fun parseAiff(source: RangeByteSource, formType: String): AudioTagResult {
        var pos = 12L
        var chunksCount = 0
        val fileLimit = if (source.length > 0L) source.length else Long.MAX_VALUE

        var title: String? = null
        var artist: String? = null
        var channels = 0
        var sampleRateHz = 0
        var bitDepth = 0
        var durationMs = 0L
        var id3Tags = AudioTagResult()

        while (pos + 8L <= fileLimit && chunksCount < 128) {
            chunksCount++
            val chunkId = source.readAsciiStringAt(pos, 4) ?: break
            val chunkSize = source.readBigEndianIntAt(pos + 4L).toLong() and 0xFFFFFFFFL
            if (chunkSize > Int.MAX_VALUE.toLong()) break
            val pad = if ((chunkSize and 1L) != 0L) 1L else 0L
            val payloadPos = pos + 8L
            val nextPos = payloadPos + chunkSize + pad

            when (chunkId) {
                "COMM" -> {
                    val comm = source.readExactAt(payloadPos, minOf(chunkSize, 64L).toInt())
                    if (comm != null && comm.size >= 18) {
                        channels = ((comm[0].toInt() and 0xFF) shl 8) or (comm[1].toInt() and 0xFF)
                        val numSampleFrames = decodeBigEndianInt(comm, 2).toLong() and 0xFFFFFFFFL
                        bitDepth = ((comm[6].toInt() and 0xFF) shl 8) or (comm[7].toInt() and 0xFF)
                        sampleRateHz = decodeExtended80Float(comm, 8)
                        if (sampleRateHz > 0 && numSampleFrames > 0L) {
                            durationMs = (numSampleFrames * 1000L) / sampleRateHz
                        }
                    }
                }
                "SSND" -> {
                    // SEEK directly past audio samples!
                }
                "NAME" -> {
                    if (chunkSize in 1L..MAX_TEXT_FRAME_BYTES.toLong()) {
                        source.readExactAt(payloadPos, chunkSize.toInt())?.let {
                            title = String(it, StandardCharsets.ISO_8859_1).trim().ifBlank { null }
                        }
                    }
                }
                "AUTH" -> {
                    if (chunkSize in 1L..MAX_TEXT_FRAME_BYTES.toLong()) {
                        source.readExactAt(payloadPos, chunkSize.toInt())?.let {
                            artist = String(it, StandardCharsets.ISO_8859_1).trim().ifBlank { null }
                        }
                    }
                }
                "ID3 ", "id3 " -> {
                    if (chunkSize in 10L..MAX_ID3_TAG_BYTES.toLong()) {
                        val parsed = parseId3v2FromSource(source, payloadPos, chunkSize.toInt())
                        id3Tags = mergeTagResults(parsed, id3Tags)
                    }
                }
            }
            pos = nextPos
        }

        val bitrateKbps = if (sampleRateHz > 0 && channels > 0 && bitDepth > 0) {
            ((sampleRateHz.toLong() * channels.toLong() * bitDepth.toLong()) / 1000L).toInt()
        } else 0

        return AudioTagResult(
            title = id3Tags.title ?: title,
            artist = id3Tags.artist ?: artist,
            albumArtist = id3Tags.albumArtist,
            album = id3Tags.album,
            trackNumber = id3Tags.trackNumber,
            discNumber = id3Tags.discNumber,
            year = id3Tags.year,
            genre = id3Tags.genre,
            durationMs = if (id3Tags.durationMs > 0L) id3Tags.durationMs else durationMs,
            format = formType,
            codec = formType,
            bitrateKbps = if (id3Tags.bitrateKbps > 0) id3Tags.bitrateKbps else bitrateKbps,
            sampleRateHz = if (id3Tags.sampleRateHz > 0) id3Tags.sampleRateHz else sampleRateHz,
            bitDepth = if (id3Tags.bitDepth > 0) id3Tags.bitDepth else bitDepth,
            channels = if (id3Tags.channels > 0) id3Tags.channels else channels,
            artworkBytes = id3Tags.artworkBytes,
            artworkMimeType = id3Tags.artworkMimeType,
            embeddedArtworkBytes = id3Tags.embeddedArtworkBytes
        )
    }

    // ---------------------------------------------------------------------------------------------
    // ID3v2 Parser
    // ---------------------------------------------------------------------------------------------

    private fun parseId3v2FromSource(source: RangeByteSource, tagStart: Long, maxBodySize: Int): AudioTagResult {
        val header = source.readExactAt(tagStart, 10) ?: return AudioTagResult()
        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion !in 2..4) return AudioTagResult()
        val flags = header[5].toInt() and 0xFF
        val tagUnsync = (flags and 0x80) != 0
        val hasExtendedHeader = (flags and 0x40) != 0
        val tagSize = decodeSynchsafeInt(header, 6)
        if (tagSize <= 0 || tagSize > MAX_ID3_TAG_BYTES) return AudioTagResult()

        val safeReadLen = minOf(tagSize, maxBodySize)
        val bodyBytes = source.readExactAt(tagStart + 10L, safeReadLen) ?: return AudioTagResult()

        val stream = ByteArrayInputStream(bodyBytes)
        val parsed = parseId3v2Stream(header, stream, safeReadLen, majorVersion, tagUnsync, hasExtendedHeader)
        return AudioTagResult(
            title = parsed.title,
            artist = parsed.artist,
            albumArtist = parsed.albumArtist,
            album = parsed.album,
            trackNumber = parsed.trackNumber,
            discNumber = parsed.discNumber,
            year = parsed.year,
            genre = parsed.genre,
            durationMs = parsed.durationMs,
            artworkBytes = parsed.artworkBytes,
            artworkMimeType = parsed.artworkMimeType,
            embeddedArtworkBytes = parsed.embeddedArtworkBytes
        )
    }

    private fun parseId3v2Stream(
        header: ByteArray,
        stream: InputStream,
        bodyLen: Int,
        majorVersion: Int,
        tagUnsync: Boolean,
        hasExtendedHeader: Boolean
    ): ParsedAudioTags {
        var remaining = bodyLen
        if (hasExtendedHeader && majorVersion >= 3 && remaining >= 4) {
            val extHeaderSizeBuf = ByteArray(4).also { stream.read(it) }
            remaining -= 4
            val extSize = if (majorVersion == 4) {
                (decodeSynchsafeInt(extHeaderSizeBuf, 0) - 4).coerceAtLeast(0)
            } else {
                decodeBigEndianInt(extHeaderSizeBuf, 0).coerceAtLeast(0)
            }
            if (extSize > remaining) return ParsedAudioTags()
            stream.skip(extSize.toLong())
            remaining -= extSize
        }

        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var durationMs = 0L
        var bestArtBytes: ByteArray? = null
        var bestArtMime: String? = null
        var bestArtRank = -1
        var totalArtBytes = 0L

        val minFrameHeaderSize = if (majorVersion == 2) 6 else 10
        while (remaining >= minFrameHeaderSize) {
            val frameHeader = ByteArray(minFrameHeaderSize)
            val readH = stream.read(frameHeader)
            if (readH < minFrameHeaderSize) break
            remaining -= minFrameHeaderSize

            if (frameHeader[0].toInt() == 0 && frameHeader[1].toInt() == 0 && frameHeader[2].toInt() == 0) {
                break
            }

            val frameId: String
            val frameSize: Int
            var frameUnsync = false
            var frameHasDataLengthIndicator = false

            if (majorVersion == 2) {
                frameId = String(frameHeader, 0, 3, StandardCharsets.US_ASCII)
                frameSize = ((frameHeader[3].toInt() and 0xFF) shl 16) or
                    ((frameHeader[4].toInt() and 0xFF) shl 8) or
                    (frameHeader[5].toInt() and 0xFF)
            } else {
                frameId = String(frameHeader, 0, 4, StandardCharsets.US_ASCII)
                frameSize = if (majorVersion == 4) {
                    decodeSynchsafeInt(frameHeader, 4)
                } else {
                    decodeBigEndianInt(frameHeader, 4)
                }
                val formatFlags = frameHeader[9].toInt() and 0xFF
                if (majorVersion == 4) {
                    frameUnsync = (formatFlags and 0x02) != 0
                    frameHasDataLengthIndicator = (formatFlags and 0x01) != 0
                }
            }

            if (frameSize <= 0 || frameSize > remaining) break

            val isTextInterest = frameId == "TIT2" || frameId == "TT2" ||
                frameId == "TPE1" || frameId == "TP1" ||
                frameId == "TPE2" || frameId == "TP2" ||
                frameId == "TALB" || frameId == "TAL" ||
                frameId == "TRCK" || frameId == "TRK" ||
                frameId == "TPOS" || frameId == "TPA" ||
                frameId == "TYER" || frameId == "TDRC" || frameId == "TYE" ||
                frameId == "TCON" || frameId == "TCO" ||
                frameId == "TLEN" || frameId == "TLE"
            val isArtInterest = frameId == "APIC" || frameId == "PIC"

            if (isArtInterest && frameSize <= MAX_ARTWORK_BYTES && bestArtRank < 2) {
                var raw = ByteArray(frameSize).also { stream.read(it) }
                remaining -= frameSize
                if (frameHasDataLengthIndicator && raw.size > 4) {
                    raw = raw.copyOfRange(4, raw.size)
                }
                if (tagUnsync || frameUnsync) {
                    raw = removeUnsynchronization(raw)
                }
                val parsedArt = if (frameId == "PIC") parseId3v22Pic(raw) else parseId3v2Apic(raw)
                if (parsedArt != null && AudioMetadataNormalizer.isValidImageBytes(parsedArt.bytes)) {
                    totalArtBytes += frameSize.toLong()
                    val rank = pictureTypePriority(parsedArt.pictureType)
                    if (bestArtBytes == null || rank > bestArtRank) {
                        bestArtBytes = parsedArt.bytes
                        bestArtMime = parsedArt.mimeType
                        bestArtRank = rank
                    }
                }
            } else if (isTextInterest && frameSize <= MAX_TEXT_FRAME_BYTES) {
                var raw = ByteArray(frameSize).also { stream.read(it) }
                remaining -= frameSize
                if (frameHasDataLengthIndicator && raw.size > 4) {
                    raw = raw.copyOfRange(4, raw.size)
                }
                if (tagUnsync || frameUnsync) {
                    raw = removeUnsynchronization(raw)
                }
                val text = decodeId3TextFrame(raw)
                if (!text.isNullOrBlank()) {
                    when (frameId) {
                        "TIT2", "TT2" -> if (title == null) title = text
                        "TPE1", "TP1" -> if (artist == null) artist = text
                        "TPE2", "TP2" -> if (albumArtist == null) albumArtist = text
                        "TALB", "TAL" -> if (album == null) album = text
                        "TRCK", "TRK" -> if (trackNumber == null) trackNumber = parseLeadingPositiveInt(text)
                        "TPOS", "TPA" -> if (discNumber == null) discNumber = parseLeadingPositiveInt(text)
                        "TDRC", "TYER", "TYE" -> if (year == null) year = parseYear(text)
                        "TCON", "TCO" -> if (genre == null) genre = cleanId3Genre(text)
                        "TLEN", "TLE" -> if (durationMs <= 0L) {
                            durationMs = text.filter { it.isDigit() }.toLongOrNull() ?: 0L
                        }
                    }
                }
            } else {
                stream.skip(frameSize.toLong())
                remaining -= frameSize
            }
        }

        return ParsedAudioTags(
            title = title,
            artist = artist,
            albumArtist = albumArtist,
            album = album,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            durationMs = durationMs,
            artworkBytes = bestArtBytes,
            artworkMimeType = bestArtMime,
            embeddedArtworkBytes = totalArtBytes.coerceAtLeast(bestArtBytes?.size?.toLong() ?: 0L)
        )
    }

    private fun parseId3v1FromSource(source: RangeByteSource): AudioTagResult? {
        val len = source.length
        if (len < 128L) return null
        val buf = source.readExactAt(len - 128L, 128) ?: return null
        if (buf[0] != 'T'.code.toByte() || buf[1] != 'A'.code.toByte() || buf[2] != 'G'.code.toByte()) {
            return null
        }
        fun readField(offset: Int, l: Int): String? =
            String(buf, offset, l, StandardCharsets.ISO_8859_1)
                .substringBefore('\u0000')
                .trim()
                .ifBlank { null }

        val title = readField(3, 30)
        val artist = readField(33, 30)
        val album = readField(63, 30)
        val year = parseYear(readField(93, 4))
        val trackNumber = if (buf[125] == 0.toByte() && buf[126] != 0.toByte()) {
            (buf[126].toInt() and 0xFF).takeIf { it > 0 }
        } else null
        val genreIdx = buf[127].toInt() and 0xFF
        val genre = id3v1GenreName(genreIdx)

        return AudioTagResult(
            title = title,
            artist = artist,
            album = album,
            trackNumber = trackNumber,
            year = year,
            genre = genre,
            format = "MP3"
        )
    }

    // ---------------------------------------------------------------------------------------------
    // OGG Container Parser (Vorbis / Opus)
    // ---------------------------------------------------------------------------------------------

    private fun parseOgg(source: RangeByteSource): AudioTagResult {
        // Read prefix pages of Ogg stream
        val prefix = source.readExactAt(0L, minOf(source.length, 512 * 1024L).toInt()) ?: return AudioTagResult()
        val parsed = AudioTagParser.parseFromBytes(prefix)
        return AudioTagResult(
            title = parsed.title,
            artist = parsed.artist,
            albumArtist = parsed.albumArtist,
            album = parsed.album,
            trackNumber = parsed.trackNumber,
            discNumber = parsed.discNumber,
            year = parsed.year,
            genre = parsed.genre,
            durationMs = parsed.durationMs,
            format = "OGG",
            sampleRateHz = parsed.sampleRateHz,
            channels = parsed.channels,
            artworkBytes = parsed.artworkBytes,
            artworkMimeType = parsed.artworkMimeType,
            embeddedArtworkBytes = parsed.embeddedArtworkBytes
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Shared Utilities
    // ---------------------------------------------------------------------------------------------

    private fun mergeTagResults(primary: AudioTagResult, secondary: AudioTagResult): AudioTagResult = AudioTagResult(
        title = primary.title ?: secondary.title,
        artist = primary.artist ?: secondary.artist,
        albumArtist = primary.albumArtist ?: secondary.albumArtist,
        album = primary.album ?: secondary.album,
        trackNumber = primary.trackNumber ?: secondary.trackNumber,
        discNumber = primary.discNumber ?: secondary.discNumber,
        year = primary.year ?: secondary.year,
        genre = primary.genre ?: secondary.genre,
        durationMs = if (primary.durationMs > 0L) primary.durationMs else secondary.durationMs,
        format = primary.format ?: secondary.format,
        codec = primary.codec ?: secondary.codec,
        bitrateKbps = if (primary.bitrateKbps > 0) primary.bitrateKbps else secondary.bitrateKbps,
        sampleRateHz = if (primary.sampleRateHz > 0) primary.sampleRateHz else secondary.sampleRateHz,
        bitDepth = if (primary.bitDepth > 0) primary.bitDepth else secondary.bitDepth,
        channels = if (primary.channels > 0) primary.channels else secondary.channels,
        artworkBytes = primary.artworkBytes ?: secondary.artworkBytes,
        artworkMimeType = primary.artworkMimeType ?: secondary.artworkMimeType,
        embeddedArtworkBytes = maxOf(primary.embeddedArtworkBytes, secondary.embeddedArtworkBytes)
    )

    private fun parseVorbisComments(data: ByteArray, onComment: (key: String, value: String) -> Unit) {
        if (data.size < 8) return
        val vendorLen = decodeLittleEndianInt(data, 0)
        var pos = 4 + vendorLen
        if (pos + 4 > data.size || pos < 4) return
        val count = decodeLittleEndianInt(data, pos)
        pos += 4
        var parsedCount = 0
        while (pos + 4 <= data.size && parsedCount < count && parsedCount < 1000) {
            parsedCount++
            val len = decodeLittleEndianInt(data, pos)
            pos += 4
            if (len < 0 || pos + len > data.size) break
            val commentStr = String(data, pos, len, StandardCharsets.UTF_8)
            pos += len
            val eqIdx = commentStr.indexOf('=')
            if (eqIdx > 0) {
                val k = commentStr.substring(0, eqIdx).trim().uppercase(Locale.US)
                val v = commentStr.substring(eqIdx + 1).replace("\uFEFF", "").trim()
                if (v.isNotBlank()) onComment(k, v)
            }
        }
    }

    private data class ParsedPicture(val pictureType: Int, val mimeType: String?, val bytes: ByteArray)

    private fun parseFlacPicture(data: ByteArray): ParsedPicture? {
        var pos = 0
        if (pos + 8 > data.size) return null
        val pictureType = decodeBigEndianInt(data, pos)
        pos += 4
        val mimeLen = decodeBigEndianInt(data, pos)
        pos += 4
        if (mimeLen < 0 || pos + mimeLen > data.size) return null
        val mime = String(data, pos, mimeLen, StandardCharsets.US_ASCII).trim().ifBlank { null }
        pos += mimeLen
        if (pos + 4 > data.size) return null
        val descLen = decodeBigEndianInt(data, pos)
        pos += 4
        if (descLen < 0 || pos + descLen > data.size) return null
        pos += descLen
        if (pos + 20 > data.size) return null
        pos += 16
        val dataLen = decodeBigEndianInt(data, pos)
        pos += 4
        if (dataLen <= 0 || dataLen > MAX_ARTWORK_BYTES || pos + dataLen > data.size) return null
        return ParsedPicture(pictureType, mime, data.copyOfRange(pos, pos + dataLen))
    }

    private fun pictureTypePriority(type: Int): Int = when (type) {
        FRONT_COVER_TYPE -> 2
        OTHER_PICTURE_TYPE -> 1
        else -> 0
    }

    private fun parseId3v2Apic(data: ByteArray): ParsedPicture? {
        if (data.size < 4) return null
        val encoding = data[0].toInt() and 0xFF
        var pos = 1
        val mimeEnd = findSingleNull(data, pos)
        if (mimeEnd < 0 || mimeEnd + 1 >= data.size) return null
        val mime = String(data, pos, mimeEnd - pos, StandardCharsets.ISO_8859_1).trim().ifBlank { null }
        pos = mimeEnd + 1
        if (pos >= data.size) return null
        val pictureType = data[pos].toInt() and 0xFF
        pos += 1
        val descEnd = findTextTerminator(data, pos, encoding)
        val imgStart = if (descEnd >= 0) {
            descEnd + if (encoding == 1 || encoding == 2) 2 else 1
        } else return null
        if (imgStart >= data.size) return null
        val imgBytes = data.copyOfRange(imgStart, data.size)
        return if (imgBytes.isNotEmpty()) ParsedPicture(pictureType, mime, imgBytes) else null
    }

    private fun parseId3v22Pic(data: ByteArray): ParsedPicture? {
        if (data.size < 6) return null
        val encoding = data[0].toInt() and 0xFF
        val format = String(data, 1, 3, StandardCharsets.ISO_8859_1).lowercase(Locale.US)
        val mime = when (format) {
            "png" -> "image/png"
            "jpg" -> "image/jpeg"
            else -> "image/jpeg"
        }
        val pictureType = data[4].toInt() and 0xFF
        val descEnd = findTextTerminator(data, 5, encoding)
        val imgStart = if (descEnd >= 0) {
            descEnd + if (encoding == 1 || encoding == 2) 2 else 1
        } else return null
        if (imgStart >= data.size) return null
        val imgBytes = data.copyOfRange(imgStart, data.size)
        return if (imgBytes.isNotEmpty()) ParsedPicture(pictureType, mime, imgBytes) else null
    }

    private fun decodeId3TextFrame(raw: ByteArray): String? {
        if (raw.isEmpty()) return null
        val encoding = raw[0].toInt() and 0xFF
        val payload = raw.copyOfRange(1, raw.size)
        if (payload.isEmpty()) return null
        val charset: Charset = when (encoding) {
            0 -> StandardCharsets.ISO_8859_1
            1 -> StandardCharsets.UTF_16
            2 -> StandardCharsets.UTF_16BE
            3 -> StandardCharsets.UTF_8
            else -> StandardCharsets.ISO_8859_1
        }
        return String(payload, charset)
            .substringBefore('\u0000')
            .replace("\uFEFF", "")
            .trim()
            .ifBlank { null }
    }

    private fun decodeInfoText(bytes: ByteArray, offset: Int, length: Int): String? {
        if (length <= 0 || offset < 0 || offset + length > bytes.size) return null
        val utf8 = String(bytes, offset, length, StandardCharsets.UTF_8)
        val raw = if (utf8.contains('\uFFFD')) {
            String(bytes, offset, length, StandardCharsets.ISO_8859_1)
        } else utf8
        return raw.substringBefore('\u0000')
            .replace("\uFEFF", "")
            .trim()
            .ifBlank { null }
    }

    private fun decodeSynchsafeInt(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0x7F) shl 21) or
            ((buf[offset + 1].toInt() and 0x7F) shl 14) or
            ((buf[offset + 2].toInt() and 0x7F) shl 7) or
            (buf[offset + 3].toInt() and 0x7F)

    private fun decodeBigEndianInt(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)

    private fun decodeLittleEndianInt(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)

    private fun decodeBigEndianLong(buf: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (buf[offset + i].toLong() and 0xFFL)
        }
        return v
    }

    private fun decodeExtended80Float(data: ByteArray, offset: Int): Int {
        if (offset + 10 > data.size) return 0
        val exp = (((data[offset].toInt() and 0x7F) shl 8) or (data[offset + 1].toInt() and 0xFF)) - 16383
        var mantissa = 0L
        for (i in 0 until 8) {
            mantissa = (mantissa shl 8) or (data[offset + 2 + i].toLong() and 0xFFL)
        }
        if (exp == 0 && mantissa == 0L) return 0
        val shift = 63 - exp
        return if (shift in 0..63) (mantissa ushr shift).toInt() else 0
    }

    private fun removeUnsynchronization(src: ByteArray): ByteArray {
        val out = ByteArray(src.size)
        var outLen = 0
        var i = 0
        while (i < src.size) {
            val b = src[i]
            out[outLen++] = b
            if (b == 0xFF.toByte() && i + 1 < src.size && src[i + 1] == 0x00.toByte()) {
                i += 2
            } else {
                i += 1
            }
        }
        return out.copyOf(outLen)
    }

    private fun findSingleNull(data: ByteArray, start: Int): Int {
        for (i in start until data.size) {
            if (data[i].toInt() == 0) return i
        }
        return -1
    }

    private fun findTextTerminator(data: ByteArray, start: Int, encoding: Int): Int {
        return if (encoding == 1 || encoding == 2) {
            var i = start
            while (i + 1 < data.size) {
                if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) return i
                i += 2
            }
            -1
        } else {
            findSingleNull(data, start)
        }
    }

    private fun parseLeadingPositiveInt(raw: String?): Int? =
        raw?.trim()?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    private fun parseYear(raw: String?): Int? {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.length < 4) return null
        return YEAR_REGEX.find(cleaned)?.value?.toIntOrNull()?.takeIf { it in 1900..2100 }
    }

    private fun cleanId3Genre(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val match = ID3_GENRE_INDEX_REGEX.matchEntire(trimmed)
        if (match != null) {
            val idx = match.groupValues[1].toIntOrNull()
            val trailing = match.groupValues[2].trim()
            return trailing.ifBlank { idx?.let(::id3v1GenreName) }
        }
        return trimmed
    }

    private fun id3v1GenreName(index: Int): String? = ID3V1_GENRES.getOrNull(index)

    private val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
    private val ID3_GENRE_INDEX_REGEX = Regex("""^\((\d{1,3})\)(.*)$""")
    private val ID3V1_GENRES = arrayOf(
        "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop",
        "Jazz", "Metal", "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock",
        "Techno", "Industrial", "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack",
        "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance",
        "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
        "Alt. Rock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop",
        "Instrumental Rock", "Ethnic", "Gothic", "Darkwave", "Techno-Industrial", "Electronic",
        "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta",
        "Top 40", "Christian Rap", "Pop/Funk", "Jungle", "Native American", "Cabaret", "New Wave",
        "Psychedelic", "Rave", "Showtunes", "Trailer", "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz",
        "Polka", "Retro", "Musical", "Rock & Roll", "Hard Rock"
    )
}
