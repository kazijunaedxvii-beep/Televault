package com.example.backup

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

data class SplitFilePartDescriptor(
    val logicalKey: String,
    val baseFilename: String,
    val partNumber: Int,
    val scheme: String
)

data class LogicalCloudFileGroup<T>(
    val logicalKey: String,
    val baseFilename: String,
    val isSplit: Boolean,
    val totalSizeBytes: Long,
    val parts: List<Pair<SplitFilePartDescriptor?, T>>
) {
    val primaryItem: T get() = parts.first().second
    val partCount: Int get() = parts.size
}

/**
 * Detects multi-part split file sequences (e.g., archive.zip.001, backup.part1.rar, dump.r00)
 * and computes a single streaming SHA-256 hash across the ordered parts without buffering
 * whole files in memory.
 */
object SplitFileHashHelper {

    private const val STREAM_BUFFER_BYTES = 64 * 1024

    // Matches: movie.mp4.part1, movie.part01.mp4, backup.rar.part2
    private val PART_BEFORE_EXT_REGEX = Regex(
        pattern = """^(.+?)\.part(\d{1,4})(\.[^./\\]+)$""",
        option = RegexOption.IGNORE_CASE
    )
    private val PART_SUFFIX_REGEX = Regex(
        pattern = """^(.+?)\.part(\d{1,4})$""",
        option = RegexOption.IGNORE_CASE
    )
    // Matches: archive.zip.001, video.mkv.002
    private val NUMERIC_EXT_REGEX = Regex(
        pattern = """^(.+?)\.(\d{3,4})$""",
        option = RegexOption.IGNORE_CASE
    )
    // Matches: archive.r00, archive.r01, archive.z01
    private val RAR_ZIP_SPLIT_REGEX = Regex(
        pattern = """^(.+?)\.(r|z)(\d{2})$""",
        option = RegexOption.IGNORE_CASE
    )

    fun parsePartDescriptor(
        filename: String,
        folderOrPathKey: String = ""
    ): SplitFilePartDescriptor? {
        val cleanName = filename.trim()
        if (cleanName.isEmpty()) return null
        val pathPrefix = folderOrPathKey.trim().lowercase(Locale.ROOT)

        PART_BEFORE_EXT_REGEX.matchEntire(cleanName)?.let { m ->
            val base = "${m.groupValues[1]}${m.groupValues[3]}"
            val num = m.groupValues[2].toIntOrNull() ?: return null
            if (num <= 0 && m.groupValues[2].length < 2) return null
            return SplitFilePartDescriptor(
                logicalKey = "$pathPrefix|part_ext|${base.lowercase(Locale.ROOT)}",
                baseFilename = base,
                partNumber = num,
                scheme = "part"
            )
        }

        PART_SUFFIX_REGEX.matchEntire(cleanName)?.let { m ->
            val base = m.groupValues[1]
            val num = m.groupValues[2].toIntOrNull() ?: return null
            return SplitFilePartDescriptor(
                logicalKey = "$pathPrefix|part_suffix|${base.lowercase(Locale.ROOT)}",
                baseFilename = base,
                partNumber = num,
                scheme = "part"
            )
        }

        NUMERIC_EXT_REGEX.matchEntire(cleanName)?.let { m ->
            val base = m.groupValues[1]
            val num = m.groupValues[2].toIntOrNull() ?: return null
            // Avoid mistaking standalone files like "report.2024" — require a dot in base or caller confirms >=2 parts
            return SplitFilePartDescriptor(
                logicalKey = "$pathPrefix|num_ext|${base.lowercase(Locale.ROOT)}",
                baseFilename = base,
                partNumber = num,
                scheme = "numeric"
            )
        }

        RAR_ZIP_SPLIT_REGEX.matchEntire(cleanName)?.let { m ->
            val base = m.groupValues[1]
            val prefix = m.groupValues[2].lowercase(Locale.ROOT)
            val num = m.groupValues[3].toIntOrNull() ?: return null
            return SplitFilePartDescriptor(
                logicalKey = "$pathPrefix|${prefix}_split|${base.lowercase(Locale.ROOT)}",
                baseFilename = base,
                partNumber = num,
                scheme = prefix
            )
        }

        return null
    }

    /**
     * Groups items into logical files. A split group is only formed when at least 2 parts share
     * the same logicalKey and have distinct sequential part numbers; singletons stay standalone
     * so normal files ending in ".2025" or ".001" are never misclassified as split archives.
     */
    fun <T> groupLogicalFiles(
        items: List<T>,
        idProvider: (T) -> String,
        filenameProvider: (T) -> String,
        pathKeyProvider: (T) -> String,
        sizeProvider: (T) -> Long
    ): List<LogicalCloudFileGroup<T>> {
        val candidates = LinkedHashMap<String, MutableList<Pair<SplitFilePartDescriptor, T>>>()
        val standalone = ArrayList<LogicalCloudFileGroup<T>>()

        for (item in items) {
            val filename = filenameProvider(item)
            val desc = parsePartDescriptor(filename, pathKeyProvider(item))
            if (desc != null) {
                candidates.getOrPut(desc.logicalKey) { ArrayList() }.add(desc to item)
            } else {
                standalone.add(
                    LogicalCloudFileGroup(
                        logicalKey = "single:${idProvider(item)}",
                        baseFilename = filename,
                        isSplit = false,
                        totalSizeBytes = sizeProvider(item).coerceAtLeast(0L),
                        parts = listOf(null to item)
                    )
                )
            }
        }

        val out = ArrayList<LogicalCloudFileGroup<T>>(standalone.size + candidates.size)
        out.addAll(standalone)

        for ((logicalKey, partPairs) in candidates) {
            val distinctNumbers = partPairs.map { it.first.partNumber }.toSet()
            // Only rejoin when we have >= 2 distinct part numbers (and starting near 0 or 1)
            val sortedParts = partPairs.sortedBy { it.first.partNumber }
            val hasContiguousSplit = partPairs.size >= 2 &&
                distinctNumbers.size == partPairs.size &&
                sortedParts.first().first.partNumber in 0..1

            if (hasContiguousSplit) {
                val totalSize = sortedParts.sumOf { sizeProvider(it.second).coerceAtLeast(0L) }
                out.add(
                    LogicalCloudFileGroup(
                        logicalKey = logicalKey,
                        baseFilename = sortedParts.first().first.baseFilename,
                        isSplit = true,
                        totalSizeBytes = totalSize,
                        parts = sortedParts
                    )
                )
            } else {
                for ((_, item) in partPairs) {
                    out.add(
                        LogicalCloudFileGroup(
                            logicalKey = "single:${idProvider(item)}",
                            baseFilename = filenameProvider(item),
                            isSplit = false,
                            totalSizeBytes = sizeProvider(item).coerceAtLeast(0L),
                            parts = listOf(null to item)
                        )
                    )
                }
            }
        }

        return out
    }

    /**
     * Streams multiple ordered part files through a single SHA-256 digest without
     * writing a concatenated copy to disk or loading everything into memory.
     */
    fun computeCombinedSha256(
        partFiles: List<File>,
        onBytesRead: ((Long) -> Unit)? = null
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var totalRead = 0L
        for (file in partFiles) {
            if (!file.exists() || !file.isFile) {
                throw IllegalArgumentException("Missing split part file: ${file.name}")
            }
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    totalRead += read
                    onBytesRead?.invoke(totalRead)
                }
            }
        }
        return digest.digest().toHexLower()
    }

    fun computeCombinedSha256FromStreams(
        streamProviders: List<() -> java.io.InputStream>
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        for (open in streamProviders) {
            open().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
        }
        return digest.digest().toHexLower()
    }

    private fun ByteArray.toHexLower(): String {
        val chars = CharArray(size * 2)
        val hex = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
