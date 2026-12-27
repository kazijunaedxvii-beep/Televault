package com.example.audio

import com.example.core.util.CloudHiddenFilter
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin, bounded-memory audio tag & embedded artwork parser.
 *
 * Never loads the audio payload into RAM: reads only container metadata blocks
 * (ID3v2.2 / v2.3 / v2.4 headers for MP3/tagged streams, FLAC STREAMINFO /
 * VORBIS_COMMENT / PICTURE metadata blocks, MP4/M4A/AAC ilst/covr/mvhd atoms,
 * and WAV RIFF id3/LIST INFO chunks) with strict byte caps.
 */
data class ParsedAudioTags(
    val title: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long = 0L,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val bitrateKbps: Int = 0,
    val artworkBytes: ByteArray? = null,
    val artworkMimeType: String? = null,
    val embeddedArtworkBytes: Long = 0L
)

object AudioTagParser {

    private const val MAX_ID3_TAG_BYTES = 32 * 1024 * 1024
    private const val MAX_METADATA_BLOCK_BYTES = 24 * 1024 * 1024
    private const val MAX_ARTWORK_BYTES = 12 * 1024 * 1024
    private const val MAX_TEXT_FRAME_BYTES = 64 * 1024
    private const val FRONT_COVER_TYPE = 3
    private const val OTHER_PICTURE_TYPE = 0

    fun parseFromFile(file: File): ParsedAudioTags {
        if (!file.exists() || !file.isFile || file.length() < 10L) return ParsedAudioTags()
        val containerTags = runCatching {
            BufferedInputStream(FileInputStream(file), 16 * 1024).use { input ->
                parseFromStream(input)
            }
        }.getOrDefault(ParsedAudioTags())
        val needsId3v1 = file.length() >= 128L && (
            containerTags.title.isNullOrBlank() ||
                containerTags.artist.isNullOrBlank() ||
                containerTags.album.isNullOrBlank() ||
                containerTags.year == null ||
                containerTags.genre.isNullOrBlank() ||
                containerTags.trackNumber == null
            )
        return if (needsId3v1) {
            val v1 = parseId3v1FromFile(file)
            if (v1 != null) mergeTags(containerTags, v1) else containerTags
        } else {
            containerTags
        }
    }

    fun parseFromBytes(bytes: ByteArray, length: Int = bytes.size): ParsedAudioTags {
        val safeLen = length.coerceIn(0, bytes.size)
        if (safeLen < 4) return ParsedAudioTags()
        return runCatching {
            parseFromStream(java.io.ByteArrayInputStream(bytes, 0, safeLen))
        }.getOrDefault(ParsedAudioTags())
    }

    /**
     * Scans a bounded tail slice of a large WAV file for trailing RIFF metadata chunks
     * (`LIST`/`INFO`, `id3 `/`ID3 `) that sit after a large `data` chunk.
     */
    fun parseWavTrailingChunks(tailBytes: ByteArray): ParsedAudioTags {
        if (tailBytes.size < 16) return ParsedAudioTags()
        var merged = ParsedAudioTags()
        val limit = tailBytes.size - 12
        var i = 0
        while (i <= limit) {
            val isId3Chunk = (tailBytes[i] == 'i'.code.toByte() || tailBytes[i] == 'I'.code.toByte()) &&
                (tailBytes[i + 1] == 'd'.code.toByte() || tailBytes[i + 1] == 'D'.code.toByte()) &&
                tailBytes[i + 2] == '3'.code.toByte() &&
                tailBytes[i + 3] == ' '.code.toByte()
            val isListChunk = tailBytes[i] == 'L'.code.toByte() &&
                tailBytes[i + 1] == 'I'.code.toByte() &&
                tailBytes[i + 2] == 'S'.code.toByte() &&
                tailBytes[i + 3] == 'T'.code.toByte()

            if (isId3Chunk) {
                val chunkSize = decodeLittleEndianInt(tailBytes, i + 4).toLong() and 0xFFFFFFFFL
                val remaining = tailBytes.size - (i + 8)
                val hasValidId3Magic = i + 11 <= tailBytes.size &&
                    tailBytes[i + 8] == 'I'.code.toByte() &&
                    tailBytes[i + 9] == 'D'.code.toByte() &&
                    tailBytes[i + 10] == '3'.code.toByte() &&
                    (tailBytes[i + 11].toInt() and 0xFF) in 2..4
                if (hasValidId3Magic && chunkSize in 10L..remaining.toLong()) {
                    val sub = runCatching {
                        parseWavChunks(java.io.ByteArrayInputStream(tailBytes, i, tailBytes.size - i))
                    }.getOrNull()
                    if (sub != null) {
                        merged = mergeTags(sub, merged)
                        val advance = 8 + chunkSize.toInt() + (if ((chunkSize and 1L) != 0L) 1 else 0)
                        if (advance > 8) {
                            i += advance
                            continue
                        }
                    }
                }
            } else if (isListChunk) {
                val chunkSize = decodeLittleEndianInt(tailBytes, i + 4).toLong() and 0xFFFFFFFFL
                val remaining = tailBytes.size - (i + 8)
                val hasInfoType = i + 12 <= tailBytes.size &&
                    String(tailBytes, i + 8, 4, StandardCharsets.ISO_8859_1).equals("INFO", ignoreCase = true)
                if (hasInfoType && chunkSize in 4L..remaining.toLong()) {
                    val sub = runCatching {
                        parseWavChunks(java.io.ByteArrayInputStream(tailBytes, i, tailBytes.size - i))
                    }.getOrNull()
                    if (sub != null) {
                        merged = mergeTags(sub, merged)
                        val advance = 8 + chunkSize.toInt() + (if ((chunkSize and 1L) != 0L) 1 else 0)
                        if (advance > 8) {
                            i += advance
                            continue
                        }
                    }
                }
            }
            i++
        }
        return merged
    }

    fun parseFromStream(rawStream: InputStream): ParsedAudioTags {
        val stream = if (rawStream.markSupported()) rawStream else BufferedInputStream(rawStream, 16 * 1024)
        stream.mark(24)
        val header = ByteArray(12)
        val read = readUpTo(stream, header, 12)
        if (read < 4) return ParsedAudioTags()

        return when {
            read >= 10 &&
                header[0] == 'I'.code.toByte() &&
                header[1] == 'D'.code.toByte() &&
                header[2] == '3'.code.toByte() -> {
                // Rewind past the 10-byte ID3 header if we read 12 bytes
                stream.reset()
                skipExact(stream, 10L)
                val id3Tags = parseId3v2(header, stream)
                // Rare FLAC files carry an ID3v2 prefix before fLaC magic.
                stream.mark(8)
                val nextMagic = ByteArray(4)
                val nextRead = readUpTo(stream, nextMagic, 4)
                if (nextRead == 4 &&
                    nextMagic[0] == 'f'.code.toByte() &&
                    nextMagic[1] == 'L'.code.toByte() &&
                    nextMagic[2] == 'a'.code.toByte() &&
                    nextMagic[3] == 'C'.code.toByte()
                ) {
                    mergeTags(parseFlacBlocks(stream), id3Tags)
                } else {
                    id3Tags
                }
            }
            header[0] == 'f'.code.toByte() &&
                header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() &&
                header[3] == 'C'.code.toByte() -> {
                stream.reset()
                skipExact(stream, 4L)
                parseFlacBlocks(stream)
            }
            read >= 12 &&
                header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte() -> {
                stream.reset()
                parseMp4Stream(stream)
            }
            read >= 12 &&
                header[0] == 'R'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() &&
                header[9] == 'A'.code.toByte() &&
                header[10] == 'V'.code.toByte() &&
                header[11] == 'E'.code.toByte() -> {
                parseWavChunks(stream)
            }
            header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte() -> {
                stream.reset()
                parseOggStream(stream)
            }
            else -> ParsedAudioTags()
        }
    }

    private fun mergeTags(primary: ParsedAudioTags, fallback: ParsedAudioTags): ParsedAudioTags =
        ParsedAudioTags(
            title = primary.title ?: fallback.title,
            artist = primary.artist ?: fallback.artist,
            albumArtist = primary.albumArtist ?: fallback.albumArtist,
            album = primary.album ?: fallback.album,
            trackNumber = primary.trackNumber ?: fallback.trackNumber,
            discNumber = primary.discNumber ?: fallback.discNumber,
            year = primary.year ?: fallback.year,
            genre = primary.genre ?: fallback.genre,
            durationMs = if (primary.durationMs > 0L) primary.durationMs else fallback.durationMs,
            sampleRateHz = if (primary.sampleRateHz > 0) primary.sampleRateHz else fallback.sampleRateHz,
            bitDepth = if (primary.bitDepth > 0) primary.bitDepth else fallback.bitDepth,
            channels = if (primary.channels > 0) primary.channels else fallback.channels,
            bitrateKbps = if (primary.bitrateKbps > 0) primary.bitrateKbps else fallback.bitrateKbps,
            artworkBytes = primary.artworkBytes ?: fallback.artworkBytes,
            artworkMimeType = primary.artworkMimeType ?: fallback.artworkMimeType,
            embeddedArtworkBytes = maxOf(primary.embeddedArtworkBytes, fallback.embeddedArtworkBytes)
        )

    private fun parseId3v2(header: ByteArray, stream: InputStream): ParsedAudioTags {
        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion !in 2..4) return ParsedAudioTags()
        val flags = header[5].toInt() and 0xFF
        val tagUnsync = (flags and 0x80) != 0
        val hasExtendedHeader = (flags and 0x40) != 0
        val tagSize = decodeSynchsafeInt(header, 6)
        if (tagSize <= 0 || tagSize > MAX_ID3_TAG_BYTES) {
            // Avoid reading giant corrupt headers; skip safely if reasonable
            return ParsedAudioTags()
        }

        var remaining = tagSize
        // Handle extended header (v2.3 / v2.4)
        if (hasExtendedHeader && majorVersion >= 3 && remaining >= 4) {
            val extHeaderSizeBuf = readExact(stream, 4) ?: return ParsedAudioTags()
            remaining -= 4
            val extSize = if (majorVersion == 4) {
                (decodeSynchsafeInt(extHeaderSizeBuf, 0) - 4).coerceAtLeast(0)
            } else {
                decodeBigEndianInt(extHeaderSizeBuf, 0).coerceAtLeast(0)
            }
            if (extSize > remaining) return ParsedAudioTags()
            if (!skipFully(stream, extSize.toLong())) return ParsedAudioTags()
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
            val frameHeader = readExact(stream, minFrameHeaderSize) ?: break
            remaining -= minFrameHeaderSize

            // Padding reached
            if (frameHeader[0].toInt() == 0 && frameHeader[1].toInt() == 0 && frameHeader[2].toInt() == 0) {
                if (remaining > 0) skipFully(stream, remaining.toLong())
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
                var raw = readExact(stream, frameSize) ?: break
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
                var raw = readExact(stream, frameSize) ?: break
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
                        "TDRC" -> if (year == null) year = parseYear(text)
                        "TYER", "TYE" -> if (year == null) year = parseYear(text)
                        "TCON", "TCO" -> if (genre == null) genre = cleanId3Genre(text)
                        "TLEN", "TLE" -> if (durationMs <= 0L) {
                            durationMs = text.filter { it.isDigit() }.toLongOrNull() ?: 0L
                        }
                    }
                }
            } else {
                if (!skipFully(stream, frameSize.toLong())) break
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

    private data class ParsedPicture(
        val pictureType: Int,
        val mimeType: String?,
        val bytes: ByteArray
    )

    private fun parseId3v2Apic(data: ByteArray): ParsedPicture? {
        if (data.size < 4) return null
        val encoding = data[0].toInt() and 0xFF
        var pos = 1
        // MIME type is always ISO-8859-1 null-terminated
        val mimeEnd = findSingleNull(data, pos)
        if (mimeEnd < 0 || mimeEnd + 1 >= data.size) return null
        val mime = String(data, pos, mimeEnd - pos, StandardCharsets.ISO_8859_1).trim().ifBlank { null }
        pos = mimeEnd + 1
        if (pos >= data.size) return null
        val pictureType = data[pos].toInt() and 0xFF
        pos += 1
        // Description is null-terminated in the frame's encoding
        val descEnd = findTextTerminator(data, pos, encoding)
        val imgStart = if (descEnd >= 0) {
            descEnd + if (encoding == 1 || encoding == 2) 2 else 1
        } else {
            return null
        }
        if (imgStart >= data.size) return null
        val imgBytes = data.copyOfRange(imgStart, data.size)
        return if (imgBytes.isNotEmpty()) ParsedPicture(pictureType, mime, imgBytes) else null
    }

    private fun parseId3v22Pic(data: ByteArray): ParsedPicture? {
        if (data.size < 6) return null
        val encoding = data[0].toInt() and 0xFF
        val fmt = String(data, 1, 3, StandardCharsets.US_ASCII).uppercase()
        val mime = when (fmt) {
            "JPG", "JPE" -> "image/jpeg"
            "PNG" -> "image/png"
            "GIF" -> "image/gif"
            else -> null
        }
        val pictureType = data[4].toInt() and 0xFF
        val descEnd = findTextTerminator(data, 5, encoding)
        val imgStart = if (descEnd >= 0) {
            descEnd + if (encoding == 1 || encoding == 2) 2 else 1
        } else {
            return null
        }
        if (imgStart >= data.size) return null
        val imgBytes = data.copyOfRange(imgStart, data.size)
        return if (imgBytes.isNotEmpty()) ParsedPicture(pictureType, mime, imgBytes) else null
    }

    private fun parseFlacBlocks(stream: InputStream): ParsedAudioTags {
        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var sampleRateHz = 0
        var bitDepth = 0
        var channels = 0
        var durationMs = 0L
        var bestArtBytes: ByteArray? = null
        var bestArtMime: String? = null
        var bestArtRank = -1
        var totalArtBytes = 0L

        var isLast = false
        var blockCount = 0
        while (!isLast && blockCount < 128) {
            blockCount++
            val blockHeader = readExact(stream, 4) ?: break
            val headerByte = blockHeader[0].toInt() and 0xFF
            isLast = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val blockLength = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                ((blockHeader[2].toInt() and 0xFF) shl 8) or
                (blockHeader[3].toInt() and 0xFF)

            if (blockLength < 0 || blockLength > MAX_METADATA_BLOCK_BYTES) break

            when (blockType) {
                0 -> { // STREAMINFO
                    if (blockLength >= 18) {
                        val info = readExact(stream, blockLength) ?: break
                        // Bytes 10..17 contain sample rate (20b), channels-1 (3b), bps-1 (5b), total samples (36b)
                        val b10 = info[10].toInt() and 0xFF
                        val b11 = info[11].toInt() and 0xFF
                        val b12 = info[12].toInt() and 0xFF
                        val b13 = info[13].toInt() and 0xFF
                        val b14 = info[14].toInt() and 0xFF
                        val b15 = info[15].toInt() and 0xFF
                        val b16 = info[16].toInt() and 0xFF
                        val b17 = info[17].toInt() and 0xFF

                        sampleRateHz = (b10 shl 12) or (b11 shl 4) or ((b12 ushr 4) and 0x0F)
                        channels = ((b12 ushr 1) and 0x07) + 1
                        bitDepth = (((b12 and 0x01) shl 4) or ((b13 ushr 4) and 0x0F)) + 1
                        val totalSamples = ((b13.toLong() and 0x0F) shl 32) or
                            (b14.toLong() shl 24) or
                            (b15.toLong() shl 16) or
                            (b16.toLong() shl 8) or
                            b17.toLong()
                        if (sampleRateHz > 0 && totalSamples > 0L) {
                            durationMs = (totalSamples * 1000L) / sampleRateHz.toLong()
                        }
                    } else {
                        if (!skipFully(stream, blockLength.toLong())) break
                    }
                }
                4 -> { // VORBIS_COMMENT
                    if (blockLength <= MAX_TEXT_FRAME_BYTES * 8) {
                        val raw = readExact(stream, blockLength) ?: break
                        var performer: String? = null
                        parseVorbisComments(raw) { key, value ->
                            when (key) {
                                "TITLE" -> if (title == null) title = value
                                "ARTIST" -> if (artist == null) artist = value
                                "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist == null) albumArtist = value
                                "PERFORMER" -> if (performer == null) performer = value
                                "ALBUM" -> if (album == null) album = value
                                "TRACKNUMBER", "TRACK" -> if (trackNumber == null) trackNumber = parseLeadingPositiveInt(value)
                                "DISCNUMBER", "DISC" -> if (discNumber == null) discNumber = parseLeadingPositiveInt(value)
                                "DATE", "YEAR", "ORIGINALDATE" -> if (year == null) year = parseYear(value)
                                "GENRE" -> if (genre == null) genre = value
                            }
                        }
                        if (artist == null && performer != null) artist = performer
                    } else {
                        if (!skipFully(stream, blockLength.toLong())) break
                    }
                }
                6 -> { // PICTURE
                    if (blockLength <= MAX_ARTWORK_BYTES && bestArtRank < 2) {
                        val raw = readExact(stream, blockLength) ?: break
                        val pic = parseFlacPicture(raw)
                        if (pic != null && AudioMetadataNormalizer.isValidImageBytes(pic.bytes)) {
                            totalArtBytes += blockLength.toLong()
                            val rank = pictureTypePriority(pic.pictureType)
                            if (bestArtBytes == null || rank > bestArtRank) {
                                bestArtBytes = pic.bytes
                                bestArtMime = pic.mimeType
                                bestArtRank = rank
                            }
                        }
                    } else {
                        totalArtBytes += blockLength.toLong()
                        if (!skipFully(stream, blockLength.toLong())) break
                    }
                }
                else -> {
                    if (!skipFully(stream, blockLength.toLong())) break
                }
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
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            channels = channels,
            artworkBytes = bestArtBytes,
            artworkMimeType = bestArtMime,
            embeddedArtworkBytes = totalArtBytes.coerceAtLeast(bestArtBytes?.size?.toLong() ?: 0L)
        )
    }

    private fun parseVorbisComments(data: ByteArray, onEntry: (String, String) -> Unit) {
        var pos = 0
        if (pos + 4 > data.size) return
        val vendorLen = decodeLittleEndianInt(data, pos)
        pos += 4
        if (vendorLen < 0 || pos + vendorLen > data.size) return
        pos += vendorLen
        if (pos + 4 > data.size) return
        val count = decodeLittleEndianInt(data, pos)
        pos += 4
        if (count <= 0) return

        for (i in 0 until count.coerceAtMost(512)) {
            if (pos + 4 > data.size) break
            val entryLen = decodeLittleEndianInt(data, pos)
            pos += 4
            if (entryLen < 0 || pos + entryLen > data.size) break
            val entry = String(data, pos, entryLen, StandardCharsets.UTF_8)
            pos += entryLen
            val eqIdx = entry.indexOf('=')
            if (eqIdx > 0) {
                val key = entry.substring(0, eqIdx).replace("\uFEFF", "").trim().uppercase()
                val value = entry.substring(eqIdx + 1).replace("\uFEFF", "").trim()
                if (value.isNotBlank()) onEntry(key, value)
            }
        }
    }

    /**
     * Bounded-memory Ogg Vorbis / Ogg Opus parser extracting identification stream parameters
     * and Vorbis comments (including Base64 `METADATA_BLOCK_PICTURE` cover art).
     */
    private fun parseOggStream(stream: InputStream): ParsedAudioTags {
        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var performer: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var sampleRateHz = 0
        var channels = 0
        var bestArtBytes: ByteArray? = null
        var bestArtMime: String? = null
        var bestArtRank = -1

        val currentPacket = java.io.ByteArrayOutputStream(8 * 1024)
        var packetsProcessed = 0
        var pagesRead = 0

        while (pagesRead < 64 && packetsProcessed < 4) {
            pagesRead++
            val pageHeader = readExact(stream, 27) ?: break
            if (pageHeader[0] != 'O'.code.toByte() ||
                pageHeader[1] != 'g'.code.toByte() ||
                pageHeader[2] != 'g'.code.toByte() ||
                pageHeader[3] != 'S'.code.toByte()
            ) {
                break
            }
            val segmentCount = pageHeader[26].toInt() and 0xFF
            val segmentTable = if (segmentCount > 0) (readExact(stream, segmentCount) ?: break) else ByteArray(0)

            var breakEarly = false
            for (i in 0 until segmentCount) {
                val segLen = segmentTable[i].toInt() and 0xFF
                if (segLen > 0) {
                    if (currentPacket.size() + segLen > MAX_METADATA_BLOCK_BYTES) {
                        breakEarly = true
                        break
                    }
                    val segBytes = readExact(stream, segLen)
                    if (segBytes == null) {
                        breakEarly = true
                        break
                    }
                    currentPacket.write(segBytes)
                }
                if (segLen < 255) {
                    // End of packet
                    val packet = currentPacket.toByteArray()
                    currentPacket.reset()
                    packetsProcessed++

                    if (packet.size >= 7 &&
                        packet[0] == 0x01.toByte() &&
                        String(packet, 1, 6, StandardCharsets.US_ASCII) == "vorbis"
                    ) {
                        if (packet.size >= 16) {
                            channels = packet[11].toInt() and 0xFF
                            sampleRateHz = decodeLittleEndianInt(packet, 12).coerceAtLeast(0)
                        }
                    } else if (packet.size >= 16 &&
                        String(packet, 0, 8, StandardCharsets.US_ASCII) == "OpusHead"
                    ) {
                        channels = packet[9].toInt() and 0xFF
                        val origRate = decodeLittleEndianInt(packet, 12).coerceAtLeast(0)
                        sampleRateHz = if (origRate > 0) origRate else 48_000
                    } else {
                        val commentPayloadOffset = when {
                            packet.size >= 7 &&
                                packet[0] == 0x03.toByte() &&
                                String(packet, 1, 6, StandardCharsets.US_ASCII) == "vorbis" -> 7
                            packet.size >= 8 &&
                                String(packet, 0, 8, StandardCharsets.US_ASCII) == "OpusTags" -> 8
                            else -> -1
                        }
                        if (commentPayloadOffset >= 0) {
                            val commentSlice = packet.copyOfRange(commentPayloadOffset, packet.size)
                            parseVorbisComments(commentSlice) { key, value ->
                                when (key) {
                                    "TITLE" -> if (title == null) title = value
                                    "ARTIST" -> if (artist == null) artist = value
                                    "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist == null) albumArtist = value
                                    "PERFORMER" -> if (performer == null) performer = value
                                    "ALBUM" -> if (album == null) album = value
                                    "TRACKNUMBER", "TRACK" -> if (trackNumber == null) trackNumber = parseLeadingPositiveInt(value)
                                    "DISCNUMBER", "DISC" -> if (discNumber == null) discNumber = parseLeadingPositiveInt(value)
                                    "DATE", "YEAR", "ORIGINALDATE" -> if (year == null) year = parseYear(value)
                                    "GENRE" -> if (genre == null) genre = value
                                    "METADATA_BLOCK_PICTURE" -> if (bestArtRank < 2) {
                                        val decoded = runCatching {
                                            java.util.Base64.getMimeDecoder().decode(value)
                                        }.getOrNull()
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
                            breakEarly = true
                            break
                        }
                    }
                }
            }
            if (breakEarly) break
        }

        return ParsedAudioTags(
            title = title,
            artist = artist ?: performer,
            albumArtist = albumArtist,
            album = album,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            sampleRateHz = sampleRateHz,
            channels = channels,
            artworkBytes = bestArtBytes,
            artworkMimeType = bestArtMime,
            embeddedArtworkBytes = bestArtBytes?.size?.toLong() ?: 0L
        )
    }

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
        // width(4), height(4), colorDepth(4), indexedColors(4)
        if (pos + 20 > data.size) return null
        pos += 16
        val dataLen = decodeBigEndianInt(data, pos)
        pos += 4
        if (dataLen <= 0 || dataLen > MAX_ARTWORK_BYTES || pos + dataLen > data.size) return null
        return ParsedPicture(pictureType, mime, data.copyOfRange(pos, pos + dataLen))
    }

    private fun pictureTypePriority(pictureType: Int): Int = when (pictureType) {
        FRONT_COVER_TYPE -> 2
        OTHER_PICTURE_TYPE -> 1
        else -> 0
    }

    /**
     * Bounded-memory ISO BMFF (M4A / MP4 / ALAC / AAC) atom parser.
     * Skips `mdat` audio payloads and extracts `mvhd` duration plus `moov/udta/meta/ilst`
     * tags (`©nam`, `©ART`, `aART`, `©alb`, `covr`).
     */
    private fun parseMp4Stream(stream: InputStream): ParsedAudioTags {
        var boxCount = 0
        while (boxCount < 64) {
            boxCount++
            val boxHeader = readExact(stream, 8) ?: break
            val size32 = decodeBigEndianInt(boxHeader, 0).toLong() and 0xFFFFFFFFL
            val boxType = String(boxHeader, 4, 4, StandardCharsets.ISO_8859_1)
            val headerLen: Long
            val totalSize: Long
            when (size32) {
                0L -> break // extends to EOF (avoid reading media payload)
                1L -> {
                    val ext = readExact(stream, 8) ?: break
                    totalSize = decodeBigEndianLong(ext, 0)
                    headerLen = 16L
                }
                else -> {
                    totalSize = size32
                    headerLen = 8L
                }
            }
            val payloadSize = totalSize - headerLen
            if (payloadSize < 0L) break

            if (boxType == "moov") {
                if (payloadSize > MAX_METADATA_BLOCK_BYTES.toLong()) break
                val moovBytes = readExact(stream, payloadSize.toInt()) ?: break
                return parseMp4Moov(moovBytes)
            } else {
                if (!skipFully(stream, payloadSize)) break
            }
        }
        return ParsedAudioTags()
    }

    private fun parseMp4Moov(moov: ByteArray): ParsedAudioTags {
        var title: String? = null
        var artist: String? = null
        var albumArtist: String? = null
        var album: String? = null
        var trackNumber: Int? = null
        var discNumber: Int? = null
        var year: Int? = null
        var genre: String? = null
        var durationMs = 0L
        var artBytes: ByteArray? = null
        var artMime: String? = null

        forEachMp4Child(moov, 0, moov.size) { type, start, end ->
            when (type) {
                "mvhd" -> {
                    val dur = parseMp4MvhdDurationMs(moov, start, end)
                    if (dur > 0L && durationMs <= 0L) durationMs = dur
                }
                "udta" -> {
                    forEachMp4Child(moov, start, end) { udtaChild, uStart, uEnd ->
                        if (udtaChild == "meta") {
                            // `meta` is a FullBox (4 bytes version + flags before child atoms)
                            val metaChildrenStart = uStart + 4
                            if (metaChildrenStart < uEnd) {
                                forEachMp4Child(moov, metaChildrenStart, uEnd) { metaChild, mStart, mEnd ->
                                    if (metaChild == "ilst") {
                                        forEachMp4Child(moov, mStart, mEnd) { itemType, iStart, iEnd ->
                                            parseMp4IlstItem(moov, itemType, iStart, iEnd)?.let { item ->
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
            artworkBytes = artBytes,
            artworkMimeType = artMime,
            embeddedArtworkBytes = artBytes?.size?.toLong() ?: 0L
        )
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
            // Bytes cStart+4..cStart+7 are locale; payload starts at cStart+8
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

    /**
     * Bounded-memory WAV (RIFF....WAVE) parser supporting embedded `id3 `/`ID3 ` chunks
     * (including ID3v2 APIC front-cover artwork verbatim) and `LIST`/`INFO` text tags.
     */
    private fun parseWavChunks(stream: InputStream): ParsedAudioTags {
        var id3Tags = ParsedAudioTags()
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

        var chunkCount = 0
        while (chunkCount < 128) {
            chunkCount++
            val chunkHeader = readExact(stream, 8) ?: break
            val chunkId = String(chunkHeader, 0, 4, StandardCharsets.ISO_8859_1)
            val chunkSize = decodeLittleEndianInt(chunkHeader, 4).toLong() and 0xFFFFFFFFL
            if (chunkSize > Int.MAX_VALUE.toLong()) break
            val padByte = if ((chunkSize and 1L) != 0L) 1L else 0L

            when {
                chunkId.equals("fmt ", ignoreCase = true) && chunkSize in 16L..1024L -> {
                    val fmt = readExact(stream, chunkSize.toInt()) ?: break
                    channels = (fmt[2].toInt() and 0xFF) or ((fmt[3].toInt() and 0xFF) shl 8)
                    sampleRateHz = decodeLittleEndianInt(fmt, 4)
                    byteRate = decodeLittleEndianInt(fmt, 8).toLong() and 0xFFFFFFFFL
                    bitDepth = (fmt[14].toInt() and 0xFF) or ((fmt[15].toInt() and 0xFF) shl 8)
                    // WAVE_FORMAT_EXTENSIBLE carries validBitsPerSample at bytes 18..19
                    if (fmt.size >= 20 && bitDepth == 0) {
                        val validBits = (fmt[18].toInt() and 0xFF) or ((fmt[19].toInt() and 0xFF) shl 8)
                        if (validBits in 8..64) bitDepth = validBits
                    }
                    if (padByte > 0L && !skipFully(stream, padByte)) break
                }
                chunkId.equals("data", ignoreCase = true) -> {
                    dataSize = chunkSize
                    if (chunkSize + padByte > 0L && !skipFully(stream, chunkSize + padByte)) break
                }
                chunkId.equals("id3 ", ignoreCase = true) || chunkId.equals("ID3 ", ignoreCase = true) -> {
                    if (chunkSize in 10L..MAX_ID3_TAG_BYTES.toLong()) {
                        val id3Header = readExact(stream, 10) ?: break
                        val remainingChunk = (chunkSize - 10L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        if (id3Header[0] == 'I'.code.toByte() &&
                            id3Header[1] == 'D'.code.toByte() &&
                            id3Header[2] == '3'.code.toByte()
                        ) {
                            val id3Body = readExact(stream, remainingChunk) ?: break
                            id3Tags = mergeTags(parseId3v2(id3Header, id3Body.inputStream()), id3Tags)
                        } else if (remainingChunk > 0) {
                            if (!skipFully(stream, remainingChunk.toLong())) break
                        }
                        if (padByte > 0L && !skipFully(stream, padByte)) break
                    } else {
                        if (!skipFully(stream, chunkSize + padByte)) break
                    }
                }
                chunkId.equals("LIST", ignoreCase = true) && chunkSize in 4L..(MAX_TEXT_FRAME_BYTES * 8L) -> {
                    val listBytes = readExact(stream, chunkSize.toInt()) ?: break
                    val listType = String(listBytes, 0, 4, StandardCharsets.ISO_8859_1)
                    if (listType.equals("INFO", ignoreCase = true)) {
                        var pos = 4
                        var subChunks = 0
                        while (pos + 8 <= listBytes.size && subChunks < 128) {
                            subChunks++
                            val subId = String(listBytes, pos, 4, StandardCharsets.ISO_8859_1)
                            val subSizeLong = decodeLittleEndianInt(listBytes, pos + 4).toLong() and 0xFFFFFFFFL
                            pos += 8
                            val remainingList = (listBytes.size - pos).toLong()
                            if (subSizeLong < 0L || subSizeLong > remainingList) break
                            val subSize = subSizeLong.toInt()
                            if (subSize > 0) {
                                val value = decodeInfoText(listBytes, pos, subSize)
                                if (value != null) {
                                    when (subId.uppercase()) {
                                        "INAM" -> if (infoTitle == null) infoTitle = value
                                        "IART" -> if (infoArtist == null) infoArtist = value
                                        "IPRD" -> if (infoAlbum == null) infoAlbum = value
                                        "ITRK" -> if (infoTrack == null) infoTrack = parseLeadingPositiveInt(value)
                                        "ICRD" -> if (infoYear == null) infoYear = parseYear(value)
                                        "IGNR" -> if (infoGenre == null) infoGenre = value
                                    }
                                }
                            }
                            val step = subSize + (if ((subSize and 1) != 0) 1 else 0)
                            if (step <= 0 && subSize == 0) {
                                // Advance safely when an empty zero-length INFO subchunk appears
                                continue
                            }
                            pos += step
                        }
                    }
                    if (padByte > 0L && !skipFully(stream, padByte)) break
                }
                else -> {
                    if (chunkSize + padByte > 0L && !skipFully(stream, chunkSize + padByte)) break
                }
            }
        }

        val computedDurationMs = if (byteRate > 0L && dataSize > 0L) {
            (dataSize * 1000L) / byteRate
        } else 0L

        return ParsedAudioTags(
            title = id3Tags.title ?: infoTitle,
            artist = id3Tags.artist ?: infoArtist,
            albumArtist = id3Tags.albumArtist,
            album = id3Tags.album ?: infoAlbum,
            trackNumber = id3Tags.trackNumber ?: infoTrack,
            discNumber = id3Tags.discNumber,
            year = id3Tags.year ?: infoYear,
            genre = id3Tags.genre ?: infoGenre,
            durationMs = if (id3Tags.durationMs > 0L) id3Tags.durationMs else computedDurationMs,
            sampleRateHz = if (id3Tags.sampleRateHz > 0) id3Tags.sampleRateHz else sampleRateHz,
            bitDepth = if (id3Tags.bitDepth > 0) id3Tags.bitDepth else bitDepth,
            channels = if (id3Tags.channels > 0) id3Tags.channels else channels,
            bitrateKbps = id3Tags.bitrateKbps,
            artworkBytes = id3Tags.artworkBytes,
            artworkMimeType = id3Tags.artworkMimeType,
            embeddedArtworkBytes = id3Tags.embeddedArtworkBytes
        )
    }

    private fun decodeInfoText(bytes: ByteArray, offset: Int, length: Int): String? {
        if (length <= 0 || offset < 0 || offset + length > bytes.size) return null
        val utf8 = String(bytes, offset, length, StandardCharsets.UTF_8)
        val raw = if (utf8.contains('\uFFFD')) {
            String(bytes, offset, length, StandardCharsets.ISO_8859_1)
        } else {
            utf8
        }
        return raw.substringBefore('\u0000')
            .replace("\uFEFF", "")
            .trim()
            .ifBlank { null }
    }

    private fun parseId3v1FromFile(file: File): ParsedAudioTags? {
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 128L) return@use null
                raf.seek(raf.length() - 128L)
                val buf = ByteArray(128)
                raf.readFully(buf)
                if (buf[0] != 'T'.code.toByte() || buf[1] != 'A'.code.toByte() || buf[2] != 'G'.code.toByte()) {
                    return@use null
                }
                fun readField(offset: Int, len: Int): String? =
                    String(buf, offset, len, StandardCharsets.ISO_8859_1)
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
                ParsedAudioTags(
                    title = title,
                    artist = artist,
                    album = album,
                    trackNumber = trackNumber,
                    year = year,
                    genre = genre
                )
            }
        }.getOrNull()
    }

    private fun parseLeadingPositiveInt(raw: String?): Int? {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        val part = cleaned.substringBefore('/').trim()
        return part.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun parseYear(raw: String?): Int? {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.length < 4) return null
        val match = YEAR_REGEX.find(cleaned) ?: return null
        return match.value.toIntOrNull()?.takeIf { it in 1900..2100 }
    }

    private fun cleanId3Genre(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val numericMatch = ID3_GENRE_INDEX_REGEX.matchEntire(trimmed)
        if (numericMatch != null) {
            val idx = numericMatch.groupValues[1].toIntOrNull()
            val trailing = numericMatch.groupValues[2].trim()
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

    private fun decodeBigEndianLong(buf: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (buf[offset + i].toLong() and 0xFFL)
        }
        return value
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
        val decoded = String(payload, charset)
            .substringBefore('\u0000')
            .replace("\uFEFF", "")
            .trim()
            .ifBlank { null }
        return decoded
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

    private fun decodeSynchsafeInt(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0x7F) shl 21) or
            ((buf[offset + 1].toInt() and 0x7F) shl 14) or
            ((buf[offset + 2].toInt() and 0x7F) shl 7) or
            (buf[offset + 3].toInt() and 0x7F)
    }

    private fun decodeBigEndianInt(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)
    }

    private fun decodeLittleEndianInt(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun readUpTo(stream: InputStream, dest: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = stream.read(dest, total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readExact(stream: InputStream, length: Int): ByteArray? {
        if (length <= 0) return ByteArray(0)
        val buf = ByteArray(length)
        var total = 0
        while (total < length) {
            val n = stream.read(buf, total, length - total)
            if (n < 0) return null
            total += n
        }
        return buf
    }

    private fun skipExact(stream: InputStream, count: Long) {
        if (!skipFully(stream, count)) throw EOFException("Unexpected EOF skipping $count bytes")
    }

    private fun skipFully(stream: InputStream, count: Long): Boolean {
        var remaining = count
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (stream.read() < 0) return false
                remaining -= 1L
            }
        }
        return true
    }
}

/**
 * Single canonical normalizer ensuring track titles, artist names, artwork validation,
 * and technical audio quality badges stay clean and consistent across Library, Now Playing,
 * Mini Player, Notification, Lock-Screen controls, Queue, and Track Details.
 */
object AudioMetadataNormalizer {

    const val UNKNOWN_ARTIST = "Unknown Artist"
    const val DEFAULT_TRACK_TITLE = "Audio Track"

    private val AUDIO_EXT_REGEX = Regex(
        """\.(mp3|flac|m4a|wav|aac|ogg|opus|wma|alac|ape|aiff|m4b|amr|mid|midi)$""",
        RegexOption.IGNORE_CASE
    )
    private val UUID_REGEX = Regex(
        """^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$""",
        RegexOption.IGNORE_CASE
    )
    private val INTERNAL_PREFIX_REGEX = Regex(
        """^(local_|cloud_|tg_msg_|tg_file_|item_|media_|doc_|audio_|file_|temp_|tmp_|cache_|upload_)[0-9a-zA-Z_-]{6,}$""",
        RegexOption.IGNORE_CASE
    )
    private val PURE_HEX_REGEX = Regex("""^[0-9a-f]{12,}$""", RegexOption.IGNORE_CASE)
    private val PURE_NUMERIC_ID_REGEX = Regex("""^\d{6,}$""")
    private val LEADING_TRACK_NUMBER_REGEX = Regex("""^\d{1,3}[\s._-]+\s*""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    private val RAW_AUD_CODE_REGEX = Regex(
        """^(AUD|PTT|VN)[-_]\d{6,}[-_](?:WA)?\d+$""",
        RegexOption.IGNORE_CASE
    )
    private val SAF_DOC_PREFIX_REGEX = Regex(
        """^(msf|document|raw|primary|home|tree):.+$""",
        RegexOption.IGNORE_CASE
    )

    fun isInternalOrTechnicalCode(raw: String?): Boolean {
        val text = raw?.replace("\uFEFF", "")?.trim().orEmpty()
        if (text.isBlank()) return true
        val lower = text.lowercase()
        if (lower.startsWith("content://") ||
            lower.startsWith("file://") ||
            lower.startsWith("televault-stream://") ||
            lower.startsWith("/storage/") ||
            lower.startsWith("/data/") ||
            lower.startsWith("/sdcard/")
        ) {
            return true
        }
        if (SAF_DOC_PREFIX_REGEX.matches(text)) return true
        val stripped = stripAudioExtension(text).trim()
        if (stripped.isBlank()) return true
        if (SAF_DOC_PREFIX_REGEX.matches(stripped)) return true
        if (UUID_REGEX.matches(stripped)) return true
        if (INTERNAL_PREFIX_REGEX.matches(stripped)) return true
        if (PURE_HEX_REGEX.matches(stripped)) return true
        if (PURE_NUMERIC_ID_REGEX.matches(stripped)) return true
        if (RAW_AUD_CODE_REGEX.matches(stripped)) return true
        if (stripped.equals("unknown", ignoreCase = true) ||
            stripped.equals("<unknown>", ignoreCase = true) ||
            stripped.equals("null", ignoreCase = true) ||
            stripped.equals("televault music", ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    fun stripAudioExtension(raw: String): String {
        return raw.trim().replace(AUDIO_EXT_REGEX, "")
    }

    fun cleanFilenameBase(filename: String): String {
        val withoutPath = filename.replace("\uFEFF", "").substringAfterLast('/').substringAfterLast('\\')
        val withoutExt = stripAudioExtension(withoutPath)
        val withoutTrackNum = withoutExt.replace(LEADING_TRACK_NUMBER_REGEX, "")
        val normalized = if (withoutTrackNum.contains('_') && !withoutTrackNum.contains(' ')) {
            // Preserve short numbered names like "Recording_001" while turning "Song_Name_01" or "My_Favorite_Song" into spaces.
            val lettersOnly = withoutTrackNum.count { it.isLetter() }
            val parts = withoutTrackNum.split('_').filter { it.isNotBlank() }
            if (parts.size >= 2 && lettersOnly > 4 && parts.count { p -> p.any { it.isLetter() } } >= 2) {
                parts.joinToString(" ")
            } else {
                withoutTrackNum
            }
        } else {
            withoutTrackNum
        }
        return normalized.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    fun cleanDisplayTitle(rawTagTitle: String?, fallbackFilename: String?): String {
        val rawCandidate = rawTagTitle?.replace("\uFEFF", "")?.trim()
        if (!rawCandidate.isNullOrBlank() && !rawCandidate.equals(DEFAULT_TRACK_TITLE, ignoreCase = true)) {
            val hadAudioExt = AUDIO_EXT_REGEX.containsMatchIn(rawCandidate)
            val stripped = stripAudioExtension(rawCandidate).trim()
            if (!isInternalOrTechnicalCode(stripped)) {
                val cleaned = if (hadAudioExt || (fallbackFilename != null && rawCandidate.equals(fallbackFilename.trim(), ignoreCase = true))) {
                    cleanFilenameBase(rawCandidate)
                } else {
                    stripped.replace(MULTI_SPACE_REGEX, " ").trim()
                }
                if (!isInternalOrTechnicalCode(cleaned) && !cleaned.equals(DEFAULT_TRACK_TITLE, ignoreCase = true)) {
                    return cleaned
                }
            }
        }
        val rawFile = fallbackFilename?.replace("\uFEFF", "")?.trim().orEmpty()
        if (rawFile.isNotBlank()) {
            val rawBaseName = rawFile.substringAfterLast('/').substringAfterLast('\\')
            if (isInternalOrTechnicalCode(rawBaseName)) {
                return DEFAULT_TRACK_TITLE
            }
            val cleaned = cleanFilenameBase(rawBaseName)
            val (_, parsedTitle) = splitArtistAndTitle(cleaned)
            val candidateTitle = parsedTitle.replace(MULTI_SPACE_REGEX, " ").trim()
            if (!isInternalOrTechnicalCode(candidateTitle)) {
                return candidateTitle
            }
            if (!isInternalOrTechnicalCode(cleaned)) {
                return cleaned
            }
        }
        return DEFAULT_TRACK_TITLE
    }

    fun cleanDisplayArtist(rawTagArtist: String?, fallbackFilename: String? = null): String? {
        val candidateTag = rawTagArtist?.replace("\uFEFF", "")?.trim()
        if (!candidateTag.isNullOrBlank() && !isInternalOrTechnicalCode(candidateTag)) {
            return candidateTag.replace(MULTI_SPACE_REGEX, " ").trim()
        }
        val rawFile = fallbackFilename?.trim().orEmpty()
        if (rawFile.isNotBlank()) {
            val rawBaseName = rawFile.substringAfterLast('/').substringAfterLast('\\')
            if (isInternalOrTechnicalCode(rawBaseName)) return null
            val cleaned = cleanFilenameBase(rawBaseName)
            val (parsedArtist, _) = splitArtistAndTitle(cleaned)
            if (!parsedArtist.isNullOrBlank() && !isInternalOrTechnicalCode(parsedArtist)) {
                return parsedArtist.replace(MULTI_SPACE_REGEX, " ").trim()
            }
        }
        return null
    }

    fun displayArtistOrDefault(rawArtist: String?): String {
        return displayArtistOrNull(rawArtist) ?: UNKNOWN_ARTIST
    }

    fun displayArtistOrNull(rawArtist: String?): String? {
        val cleaned = rawArtist?.trim()
        return if (!cleaned.isNullOrBlank() && !isInternalOrTechnicalCode(cleaned)) {
            cleaned
        } else {
            null
        }
    }

    private fun splitArtistAndTitle(base: String): Pair<String?, String> {
        val (artist, title) = AudioMetadataPriorityResolver.parseUnambiguousFilename(base)
        return if (artist != null && title != null) artist to title else null to (title ?: base)
    }

    fun isValidImageBytes(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size < 12) return false
        return CloudHiddenFilter.isValidImageContentHeader(bytes)
    }

    fun isValidImageFile(file: File?): Boolean {
        if (file == null || !file.exists() || !file.isFile || file.length() < 12L) return false
        return runCatching {
            val header = ByteArray(16)
            val read = FileInputStream(file).use { it.read(header) }
            read >= 4 && CloudHiddenFilter.isValidImageContentHeader(header.copyOf(read))
        }.getOrDefault(false)
    }

    fun extensionForImage(mimeType: String?, bytes: ByteArray): String {
        if (bytes.size >= 12) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return "png"
            if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return "jpg"
            if (b0 == 'G'.code && b1 == 'I'.code && b2 == 'F'.code) return "gif"
            if (b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == 'F'.code &&
                String(bytes, 8, 4, StandardCharsets.US_ASCII) == "WEBP"
            ) {
                return "webp"
            }
        }
        return when (mimeType?.lowercase()?.trim()) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "jpg"
        }
    }

    fun formatAudioQualityLine(
        formatLabel: String,
        sampleRateHz: Int = 0,
        bitDepth: Int = 0,
        bitrateKbps: Int = 0,
        isEstimatedBitrate: Boolean = false
    ): String {
        return formatQualityLineWithBitrate(
            formatLabel = formatLabel,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            bitrateKbps = bitrateKbps,
            isEstimatedBitrate = isEstimatedBitrate
        )
    }
}
