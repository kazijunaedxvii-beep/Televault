package com.example.takeout

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Parsed Google Takeout JSON sidecar metadata for a single photo or video.
 */
data class TakeoutSidecarMetadata(
    val sourceEntryPath: String,
    val title: String?,
    val description: String?,
    val takenTimestampMs: Long?,
    val latitude: Double?,
    val longitude: Double?,
    val altitude: Double?,
    val people: List<String> = emptyList(),
    val favorited: Boolean = false
) {
    val hasGps: Boolean
        get() = latitude != null && longitude != null &&
            !(latitude == 0.0 && longitude == 0.0) &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0

    fun toExifSummary(): String? {
        val parts = ArrayList<String>(5)
        if (takenTimestampMs != null && takenTimestampMs > 0L) {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getDefault()
            }
            parts.add("Taken ${fmt.format(Date(takenTimestampMs))}")
        }
        if (hasGps && latitude != null && longitude != null) {
            parts.add(String.format(Locale.US, "%.4f, %.4f", latitude, longitude))
        }
        val cleanDesc = description?.trim()?.replace('\n', ' ')
        if (!cleanDesc.isNullOrEmpty()) {
            parts.add(cleanDesc.take(120))
        }
        if (people.isNotEmpty()) {
            parts.add("People: ${people.take(5).joinToString(", ")}")
        }
        return if (parts.isEmpty()) null else parts.joinToString(" • ")
    }
}

/**
 * Normalized lookup key for matching a media entry with its Google Takeout JSON sidecar,
 * even when the sidecar lives in a different ZIP archive.
 */
private data class SidecarLookupKey(
    val folderLower: String,
    val baseNameLower: String,
    val dupIndex: String
)

private data class GlobalSidecarKey(
    val baseNameLower: String,
    val dupIndex: String
)

/**
 * In-memory index populated in Pass 1 (scanning only small JSON sidecars across all selected
 * ZIPs/folders) and queried in Pass 2 while streaming media files.
 */
class TakeoutSidecarIndex {
    private val byFolderAndKey = HashMap<SidecarLookupKey, TakeoutSidecarMetadata>()
    private val byFolderAndTitle = HashMap<SidecarLookupKey, TakeoutSidecarMetadata>()
    private val byGlobalKey = HashMap<GlobalSidecarKey, TakeoutSidecarMetadata>()
    private val byGlobalTitle = HashMap<GlobalSidecarKey, TakeoutSidecarMetadata>()
    private val byFolderEntries = HashMap<String, MutableList<Pair<String, TakeoutSidecarMetadata>>>()
    private val allEntriesByName = HashMap<String, MutableList<Pair<String, TakeoutSidecarMetadata>>>()
    private val albumTitlesByFolder = HashMap<String, String>()
    private val albumDescriptionsByFolder = HashMap<String, String>()

    val sidecarCount: Int get() = byGlobalKey.size

    fun registerAlbumMetadata(entryPath: String, jsonText: String) {
        val folder = TakeoutSidecarMatcher.parentFolderNormalized(entryPath)
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return
        val title = obj.optString("title").trim()
        if (title.isNotEmpty()) {
            albumTitlesByFolder[folder] = title
        }
        val desc = obj.optString("description").trim()
        if (desc.isNotEmpty()) {
            albumDescriptionsByFolder[folder] = desc
        }
    }

    fun resolveAlbumDescription(mediaEntryPath: String): String? {
        val folder = TakeoutSidecarMatcher.parentFolderNormalized(mediaEntryPath)
        return albumDescriptionsByFolder[folder]
    }

    fun registerSidecar(entryPath: String, jsonText: String): Boolean {
        val meta = TakeoutSidecarMatcher.parseSidecarJson(entryPath, jsonText) ?: return false
        val folder = TakeoutSidecarMatcher.parentFolderNormalized(entryPath)
        val fileName = TakeoutSidecarMatcher.leafName(entryPath)

        // Strip trailing `.json`, optional `(N)`, optional `.supplemental-metadata` (or truncated prefix)
        val candidates = TakeoutSidecarMatcher.deriveMediaKeysFromSidecarFilename(fileName)
        for ((normBase, dupIdx) in candidates) {
            val fk = SidecarLookupKey(folder, normBase, dupIdx)
            val gk = GlobalSidecarKey(normBase, dupIdx)
            byFolderAndKey.putIfAbsent(fk, meta)
            byGlobalKey.putIfAbsent(gk, meta)
            byFolderEntries.getOrPut(folder) { ArrayList() }.add(normBase to meta)
            allEntriesByName.getOrPut(normBase) { ArrayList() }.add(folder to meta)
        }

        // Also index by JSON's own `title` field (essential when Takeout truncated the filename!)
        val title = meta.title?.trim()
        if (!title.isNullOrEmpty()) {
            val (titleBase, titleDup) = TakeoutSidecarMatcher.splitDuplicateSuffix(title)
            val strippedTitle = TakeoutSidecarMatcher.stripEditedSuffix(titleBase).lowercase(Locale.ROOT)
            val fkTitle = SidecarLookupKey(folder, strippedTitle, titleDup)
            val gkTitle = GlobalSidecarKey(strippedTitle, titleDup)
            byFolderAndTitle.putIfAbsent(fkTitle, meta)
            byGlobalTitle.putIfAbsent(gkTitle, meta)
            // Keep extensionless title fallback too
            val extIdx = strippedTitle.lastIndexOf('.')
            if (extIdx > 0) {
                val noExt = strippedTitle.substring(0, extIdx)
                byFolderAndTitle.putIfAbsent(SidecarLookupKey(folder, noExt, titleDup), meta)
                byGlobalTitle.putIfAbsent(GlobalSidecarKey(noExt, titleDup), meta)
            }
        }
        return true
    }

    fun resolveAlbumName(mediaEntryPath: String): String? {
        val folder = TakeoutSidecarMatcher.parentFolderNormalized(mediaEntryPath)
        albumTitlesByFolder[folder]?.let { title ->
            if (!TakeoutSidecarMatcher.isIgnoredAlbumFolder(title)) return title
        }
        return TakeoutSidecarMatcher.extractAlbumName(mediaEntryPath)
    }

    /**
     * Finds the best matching sidecar for a media entry path, handling classic, supplemental,
     * truncated, `(1)` duplicate, `-edited`, and split-across-ZIPs layouts.
     */
    fun findForMedia(mediaEntryPath: String): TakeoutSidecarMetadata? {
        val folder = TakeoutSidecarMatcher.parentFolderNormalized(mediaEntryPath)
        val fileName = TakeoutSidecarMatcher.leafName(mediaEntryPath)
        val lookupVariants = TakeoutSidecarMatcher.deriveLookupKeysFromMediaFilename(fileName)

        // 1. Exact same-folder filename match
        for ((normBase, dupIdx) in lookupVariants) {
            byFolderAndKey[SidecarLookupKey(folder, normBase, dupIdx)]?.let { return it }
            byFolderAndTitle[SidecarLookupKey(folder, normBase, dupIdx)]?.let { return it }
        }

        // 2. Prefix match inside same folder for Takeout's 46/51-char truncated sidecar filenames
        val primaryBase = lookupVariants.firstOrNull()?.first.orEmpty()
        if (primaryBase.length >= 16) {
            val folderList = byFolderEntries[folder]
            if (!folderList.isNullOrEmpty()) {
                var bestPrefix: TakeoutSidecarMetadata? = null
                var bestLen = 0
                for ((sidecarBase, meta) in folderList) {
                    if (sidecarBase.length >= 16 &&
                        (primaryBase.startsWith(sidecarBase) || sidecarBase.startsWith(primaryBase))
                    ) {
                        val matchLen = minOf(primaryBase.length, sidecarBase.length)
                        if (matchLen > bestLen) {
                            bestLen = matchLen
                            bestPrefix = meta
                        }
                    }
                }
                if (bestPrefix != null) return bestPrefix
            }
        }

        // 3. Cross-ZIP fallback: exact match across all scanned ZIPs/folders
        for ((normBase, dupIdx) in lookupVariants) {
            byGlobalKey[GlobalSidecarKey(normBase, dupIdx)]?.let { return it }
            byGlobalTitle[GlobalSidecarKey(normBase, dupIdx)]?.let { return it }
        }

        // 4. Cross-ZIP fallback without dup index only for `-edited` siblings (common Takeout pattern)
        if (TakeoutSidecarMatcher.looksEditedFilename(fileName)) {
            for ((normBase, _) in lookupVariants) {
                byFolderAndKey[SidecarLookupKey(folder, normBase, "")]?.let { return it }
                byFolderAndTitle[SidecarLookupKey(folder, normBase, "")]?.let { return it }
                byGlobalKey[GlobalSidecarKey(normBase, "")]?.let { return it }
                byGlobalTitle[GlobalSidecarKey(normBase, "")]?.let { return it }
            }
        }

        // 5. Live Photo / Motion Photo video fallback: match companion still image sidecar in same folder
        if (TakeoutSidecarMatcher.isVideoEntry(fileName)) {
            val dotIdx = fileName.lastIndexOf('.')
            val rawStem = if (dotIdx > 0) fileName.substring(0, dotIdx) else fileName
            val (stemNoDup, dupIdx) = TakeoutSidecarMatcher.splitDuplicateSuffix(rawStem)
            val stemClean = TakeoutSidecarMatcher.stripEditedSuffix(stemNoDup).lowercase(Locale.ROOT)
            val stillExtensions = listOf(".jpg", ".jpeg", ".heic", ".heif", ".png", ".webp")
            for (ext in stillExtensions) {
                byFolderAndKey[SidecarLookupKey(folder, "$stemClean$ext", dupIdx)]?.let { return it }
                byFolderAndTitle[SidecarLookupKey(folder, "$stemClean$ext", dupIdx)]?.let { return it }
                if (dupIdx.isNotEmpty()) {
                    byFolderAndKey[SidecarLookupKey(folder, "$stemClean$ext", "")]?.let { return it }
                    byFolderAndTitle[SidecarLookupKey(folder, "$stemClean$ext", "")]?.let { return it }
                }
            }
            // Extensionless stem in same folder
            byFolderAndKey[SidecarLookupKey(folder, stemClean, dupIdx)]?.let { return it }
            byFolderAndTitle[SidecarLookupKey(folder, stemClean, dupIdx)]?.let { return it }
        }

        // 6. Cross-ZIP truncated prefix match when filename is long (>= 24 chars)
        if (primaryBase.length >= 24) {
            val prefixKey = primaryBase.take(24)
            for ((sidecarBase, entries) in allEntriesByName) {
                if (sidecarBase.length >= 24 &&
                    sidecarBase.startsWith(prefixKey) &&
                    (primaryBase.startsWith(sidecarBase) || sidecarBase.startsWith(primaryBase))
                ) {
                    entries.firstOrNull()?.second?.let { return it }
                }
            }
        }

        // 7. Orphan JSON `title` fallback inside the same folder (handles renamed/suffixed media)
        if (primaryBase.length >= 6) {
            val folderList = byFolderEntries[folder]
            if (!folderList.isNullOrEmpty()) {
                for ((_, meta) in folderList) {
                    val t = meta.title?.trim()?.lowercase(Locale.ROOT) ?: continue
                    val tStem = t.substringBeforeLast('.', t)
                    if (tStem == primaryBase || t == fileName.lowercase(Locale.ROOT)) {
                        return meta
                    }
                }
            }
        }

        return null
    }
}

/**
 * Pure Kotlin helpers for Google Takeout paths, sidecar normalization, JSON parsing,
 * and MIME/filename safety.
 */
object TakeoutSidecarMatcher {

    private val SUPPORTED_VIDEO_EXTENSIONS = setOf(
        "mp4", "mov", "mkv", "webm", "m4v", "3gp", "avi", "mts", "m2ts"
    )

    private val SUPPORTED_MEDIA_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "avif", "dng", "raw", "tif", "tiff"
    ) + SUPPORTED_VIDEO_EXTENSIONS

    private val EDITED_SUFFIXES = listOf(
        "-edited", "-editado", "-modifié", "-modifie", "-bearbeitet", "-modificato",
        "-bewerkt", "-muokattu", "-redigeret", "-redigerad", "-已编辑", "-編集済み"
    )

    private val FILENAME_TIMESTAMP_REGEX = Regex(
        """(?<!\d)(20\d{2}|19\d{2})[-_]?([01]\d)[-_]?([0-3]\d)[-_T ]?([0-2]\d)?[-_]?([0-5]\d)?[-_]?([0-5]\d)?(?!\d)"""
    )

    private val SUPPLEMENTAL_MARKER = "supplemental-metadata"
    private val DUP_SUFFIX_REGEX = Regex("\\((\\d+)\\)$")
    private val YEAR_FOLDER_REGEX = Regex("^photos\\s+from\\s+\\d{4}$", RegexOption.IGNORE_CASE)
    private val IGNORED_FOLDERS = setOf(
        "google photos", "takeout", "trash", "bin", "archive", "failed videos",
        "locked folder", "print subscriptions", "untitled"
    )

    fun isJsonSidecar(entryPath: String): Boolean {
        val name = leafName(entryPath).lowercase(Locale.ROOT)
        return name.endsWith(".json") && !isAlbumMetadataFile(entryPath) && !isGlobalMetaFile(name)
    }

    fun isAlbumMetadataFile(entryPath: String): Boolean {
        val name = leafName(entryPath).lowercase(Locale.ROOT)
        return name == "metadata.json"
    }

    private fun isGlobalMetaFile(fileNameLower: String): Boolean {
        return fileNameLower == "shared_album_comments.json" ||
            fileNameLower == "user-generated-memory-titles.json" ||
            fileNameLower == "archive_browser.html" ||
            fileNameLower.startsWith("print-subscriptions")
    }

    fun isSupportedMediaEntry(entryPath: String): Boolean {
        val name = leafName(entryPath)
        if (name.isBlank() || name.startsWith(".") || name.startsWith("__MACOSX")) return false
        val lowerPath = entryPath.lowercase(Locale.ROOT)
        if (lowerPath.contains("__macosx/")) return false
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_MEDIA_EXTENSIONS
    }

    fun isVideoEntry(entryPath: String): Boolean {
        val ext = leafName(entryPath).substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_VIDEO_EXTENSIONS
    }

    fun isZipFileName(name: String): Boolean {
        return name.trim().lowercase(Locale.ROOT).endsWith(".zip")
    }

    /**
     * Zip Slip canonical path traversal guard. Rejects any entry path that attempts to escape
     * [targetDir] via `../`, leading slashes, Windows drive letters, or null bytes.
     */
    fun resolveSafeZipDestination(targetDir: File, entryName: String): File {
        if (entryName.isBlank() || entryName.contains('\u0000')) {
            throw SecurityException("Invalid ZIP entry name")
        }
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/") || Regex("^[a-zA-Z]:").containsMatchIn(normalized)) {
            throw SecurityException("Blocked absolute ZIP entry path: $entryName")
        }
        val canonicalBase = targetDir.canonicalFile
        val candidate = File(canonicalBase, normalized).canonicalFile
        val basePrefix = canonicalBase.path.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
        if (candidate.path != canonicalBase.path && !candidate.path.startsWith(basePrefix)) {
            throw SecurityException("Blocked Zip Slip path traversal: $entryName")
        }
        return candidate
    }

    /**
     * Fallback timestamp parser for common camera/Google Photos filenames (e.g., `IMG_20240315_143022.jpg`).
     */
    fun parseFilenameTimestampMs(fileName: String): Long? {
        val match = FILENAME_TIMESTAMP_REGEX.find(leafName(fileName)) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31) return null
        val hour = match.groupValues[4].toIntOrNull()?.takeIf { it in 0..23 } ?: 12
        val minute = match.groupValues[5].toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        val second = match.groupValues[6].toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        return runCatching {
            Calendar.getInstance(TimeZone.getDefault()).apply {
                isLenient = false
                set(year, month - 1, day, hour, minute, second)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis.takeIf { it > 0L }
        }.getOrNull()
    }

    fun leafName(entryPath: String): String {
        val normalized = entryPath.replace('\\', '/').trimEnd('/')
        val idx = normalized.lastIndexOf('/')
        return if (idx >= 0) normalized.substring(idx + 1) else normalized
    }

    fun parentFolderNormalized(entryPath: String): String {
        val normalized = entryPath.replace('\\', '/').trim('/')
        val idx = normalized.lastIndexOf('/')
        return if (idx >= 0) normalized.substring(0, idx).lowercase(Locale.ROOT) else ""
    }

    fun isIgnoredAlbumFolder(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return true
        val lower = trimmed.lowercase(Locale.ROOT)
        return lower in IGNORED_FOLDERS || YEAR_FOLDER_REGEX.matches(trimmed)
    }

    fun extractAlbumName(entryPath: String): String? {
        val normalized = entryPath.replace('\\', '/').trim('/')
        val segments = normalized.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val parent = segments[segments.size - 2].trim()
        return if (isIgnoredAlbumFolder(parent)) null else parent
    }

    /**
     * Parses a Google Takeout JSON sidecar string safely without throwing on missing fields.
     */
    fun parseSidecarJson(entryPath: String, jsonText: String): TakeoutSidecarMetadata? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val title = obj.optString("title").takeIf { it.isNotBlank() }
        val description = obj.optString("description").takeIf { it.isNotBlank() }

        // Prefer photoTakenTime.timestamp (Unix seconds UTC) > creationTime.timestamp ONLY when missing or 0.
        // Never parse human-formatted `formatted` strings.
        val photoTakenSec = obj.optJSONObject("photoTakenTime")
            ?.optString("timestamp")
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
        val creationSec = obj.optJSONObject("creationTime")
            ?.optString("timestamp")
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
        val takenSec = photoTakenSec ?: creationSec
        val takenMs = takenSec?.let { it * 1000L }

        // Prefer geoDataExif FIRST, fall back to geoData; ignore (0.0, 0.0).
        val primaryGeo = parseValidGeo(obj.optJSONObject("geoDataExif"))
        val fallbackGeo = parseValidGeo(obj.optJSONObject("geoData"))
        val geo = primaryGeo ?: fallbackGeo

        val peopleList = ArrayList<String>()
        val peopleArr = obj.optJSONArray("people")
        if (peopleArr != null) {
            for (i in 0 until peopleArr.length()) {
                val pObj = peopleArr.optJSONObject(i) ?: continue
                val name = pObj.optString("name").trim()
                if (name.isNotEmpty() && name !in peopleList) {
                    peopleList.add(name)
                }
            }
        }
        val favorited = obj.optBoolean("favorited", false)

        return TakeoutSidecarMetadata(
            sourceEntryPath = entryPath,
            title = title,
            description = description,
            takenTimestampMs = takenMs,
            latitude = geo?.first,
            longitude = geo?.second,
            altitude = geo?.third,
            people = peopleList,
            favorited = favorited
        )
    }

    private fun parseValidGeo(geoObj: JSONObject?): Triple<Double, Double, Double?>? {
        if (geoObj == null) return null
        val lat = geoObj.optDouble("latitude", Double.NaN)
        val lon = geoObj.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        if (lat == 0.0 && lon == 0.0) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val altRaw = geoObj.optDouble("altitude", Double.NaN)
        val alt = if (altRaw.isNaN()) null else altRaw
        return Triple(lat, lon, alt)
    }

    fun looksEditedFilename(fileName: String): Boolean {
        val stem = fileName.substringBeforeLast('.', fileName).lowercase(Locale.ROOT)
        return EDITED_SUFFIXES.any { stem.endsWith(it) }
    }

    /**
     * Extracts candidate `(normalizedBaseNameLower, duplicateIndex)` keys from a sidecar JSON filename.
     * Covers:
     * - `IMG_1234.JPG.json`
     * - `IMG_1234.JPG.supplemental-metadata.json`
     * - `IMG_1234.JPG.supplemen.json` / `.supp.json` / `.s.json` (truncated supplemental markers)
     * - `IMG_1234.JPG.json(1).json` / `IMG_1234.JPG(1).json` / `IMG_1234.JPG.supplemental-metadata(1).json`
     * - Truncated base filenames ending before extension
     */
    fun deriveMediaKeysFromSidecarFilename(sidecarFileName: String): List<Pair<String, String>> {
        val keys = LinkedHashSet<Pair<String, String>>()
        var working = sidecarFileName.trim()
        if (working.lowercase(Locale.ROOT).endsWith(".json")) {
            working = working.dropLast(5)
        }

        var dupIndex = ""
        // Handle trailing `(1)` right before `.json`, e.g. `IMG.JPG.supplemental-metadata(1).json`
        val trailingDup = splitDuplicateSuffix(working)
        if (trailingDup.second.isNotEmpty()) {
            dupIndex = trailingDup.second
            working = trailingDup.first
        }

        // Strip trailing `.json` again in odd legacy names like `IMG.JPG.json(1).json`
        if (working.lowercase(Locale.ROOT).endsWith(".json")) {
            working = working.dropLast(5)
        }

        // Strip full or truncated `.supplemental-metadata` suffix (Google caps filenames at 46/51 chars)
        val withoutSupplemental = stripSupplementalSuffix(working)
        val (baseAfterSup, innerDup) = splitDuplicateSuffix(withoutSupplemental)
        if (dupIndex.isEmpty() && innerDup.isNotEmpty()) {
            dupIndex = innerDup
        }

        val cleanBase = stripEditedSuffix(baseAfterSup).lowercase(Locale.ROOT).trimEnd('.')
        if (cleanBase.isNotEmpty()) {
            keys.add(cleanBase to dupIndex)
            // Also register without extension for truncated/extensionless sidecar matching
            val dotIdx = cleanBase.lastIndexOf('.')
            if (dotIdx > 0) {
                val ext = cleanBase.substring(dotIdx + 1)
                if (ext in SUPPORTED_MEDIA_EXTENSIONS) {
                    keys.add(cleanBase.substring(0, dotIdx) to dupIndex)
                }
            }
        }

        // Also register unstripped name (with dup removed) in case a real filename ends in `.s`
        val rawLower = stripEditedSuffix(working).lowercase(Locale.ROOT).trimEnd('.')
        if (rawLower.isNotEmpty() && rawLower != cleanBase) {
            keys.add(rawLower to dupIndex)
        }
        return keys.toList()
    }

    /**
     * Generates ordered `(normalizedBaseNameLower, duplicateIndex)` lookup keys for a media file.
     */
    fun deriveLookupKeysFromMediaFilename(mediaFileName: String): List<Pair<String, String>> {
        val keys = LinkedHashSet<Pair<String, String>>()
        val trimmed = mediaFileName.trim()
        val extIdx = trimmed.lastIndexOf('.')
        val stem = if (extIdx > 0) trimmed.substring(0, extIdx) else trimmed
        val ext = if (extIdx > 0) trimmed.substring(extIdx).lowercase(Locale.ROOT) else ""

        val (stemNoDup, dupIdx) = splitDuplicateSuffix(stem)
        val stemNoEdit = stripEditedSuffix(stemNoDup)
        val (stemNoEditNoDup, dupIdx2) = splitDuplicateSuffix(stemNoEdit)
        val finalDup = dupIdx.ifEmpty { dupIdx2 }

        // Exact with extension, dup removed (e.g. `IMG_1234(1).JPG` -> `img_1234.jpg`, dup="1")
        keys.add("${stemNoEditNoDup.lowercase(Locale.ROOT)}$ext" to finalDup)
        // Raw with extension (e.g. `IMG_1234-edited.JPG` -> `img_1234-edited.jpg`, dup="")
        keys.add("${stemNoDup.lowercase(Locale.ROOT)}$ext" to dupIdx)
        // Stem without extension (for truncated sidecars or cross-extension matching)
        keys.add(stemNoEditNoDup.lowercase(Locale.ROOT) to finalDup)
        // Also try matching without dup index in case sidecar wasn't numbered
        if (finalDup.isNotEmpty()) {
            keys.add("${stemNoEditNoDup.lowercase(Locale.ROOT)}$ext" to "")
            keys.add(stemNoEditNoDup.lowercase(Locale.ROOT) to "")
        }
        return keys.toList()
    }

    internal fun stripSupplementalSuffix(name: String): String {
        val dotIdx = name.lastIndexOf('.')
        if (dotIdx <= 0 || dotIdx >= name.length - 1) return name
        val suffix = name.substring(dotIdx + 1).lowercase(Locale.ROOT)
        val isFullOrTruncatedSupplemental = suffix == SUPPLEMENTAL_MARKER ||
            (suffix.length >= 1 && SUPPLEMENTAL_MARKER.startsWith(suffix))
        // Guard against stripping real image/video extensions like `.jpg` or `.mp4` or `.png`
        return if (isFullOrTruncatedSupplemental && suffix !in SUPPORTED_MEDIA_EXTENSIONS) {
            name.substring(0, dotIdx)
        } else {
            name
        }
    }

    internal fun stripEditedSuffix(stem: String): String {
        val lower = stem.lowercase(Locale.ROOT)
        for (suffix in EDITED_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                return stem.dropLast(suffix.length)
            }
        }
        return stem
    }

    internal fun splitDuplicateSuffix(name: String): Pair<String, String> {
        val match = DUP_SUFFIX_REGEX.find(name) ?: return name to ""
        val num = match.groupValues[1]
        val stripped = name.removeRange(match.range)
        return stripped to num
    }

    fun inferMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            "dng", "raw" -> "image/x-adobe-dng"
            "tif", "tiff" -> "image/tiff"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "avi" -> "video/x-msvideo"
            "mts", "m2ts" -> "video/mp2t"
            else -> "application/octet-stream"
        }
    }

    fun sanitizeFileName(raw: String): String {
        val leaf = leafName(raw)
        val cleaned = leaf.replace(Regex("[^a-zA-Z0-9._()\\- ]"), "_").trim()
        return cleaned.ifEmpty { "takeout_media" }.take(120)
    }
}
