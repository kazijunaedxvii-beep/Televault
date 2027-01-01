package com.example.backup

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import androidx.documentfile.provider.DocumentFile
import com.example.core.util.CloudHiddenFilter
import com.example.database.BackupFolderConfigEntity
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import java.io.File
import java.util.Locale

enum class PresetBackupFolderId(
    val key: String,
    val displayName: String,
    val defaultInitialDocId: String
) {
    CAMERA(
        key = "camera",
        displayName = "Camera",
        defaultInitialDocId = "primary:DCIM/Camera"
    ),
    SCREENSHOTS(
        key = "screenshots",
        displayName = "Screenshots",
        defaultInitialDocId = "primary:Pictures/Screenshots"
    ),
    PICTURES(
        key = "pictures",
        displayName = "Pictures",
        defaultInitialDocId = "primary:Pictures"
    ),
    DOCUMENTS(
        key = "documents",
        displayName = "Documents",
        defaultInitialDocId = "primary:Documents"
    ),
    DOWNLOAD(
        key = "download",
        displayName = "Download",
        defaultInitialDocId = "primary:Download"
    ),
    MOVIES(
        key = "movies",
        displayName = "Movies",
        defaultInitialDocId = "primary:Movies"
    ),
    MUSIC(
        key = "music",
        displayName = "Music",
        defaultInitialDocId = "primary:Music"
    ),
    WHATSAPP_IMAGES(
        key = "whatsapp_images",
        displayName = "WhatsApp Images",
        defaultInitialDocId = "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"
    ),
    RECORDINGS(
        key = "recordings",
        displayName = "Recordings",
        defaultInitialDocId = "primary:Recordings"
    );

    val syntheticTreeUri: String
        get() = "$PRESET_TREE_PREFIX$key"

    companion object {
        const val PRESET_TREE_PREFIX = "preset://"

        fun fromKey(key: String?): PresetBackupFolderId? =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }

        fun fromTreeUri(treeUri: String?): PresetBackupFolderId? {
            if (treeUri.isNullOrBlank() || !treeUri.startsWith(PRESET_TREE_PREFIX)) return null
            return fromKey(treeUri.removePrefix(PRESET_TREE_PREFIX))
        }
    }
}

@Immutable
data class AutoBackupFolderItem(
    val id: String,
    val displayName: String,
    val fileCount: Int,
    val isEnabled: Boolean,
    val isPreset: Boolean,
    val presetId: PresetBackupFolderId? = null,
    val treeUri: String? = null,
    val isPermissionRevoked: Boolean = false,
    val needsSafGrantForNonMedia: Boolean = false,
    val helperHint: String? = null
) {
    val countLabel: String
        get() = when {
            isPermissionRevoked -> "Permission needed"
            fileCount <= 0 -> "Empty"
            fileCount == 1 -> "1 file"
            else -> "$fileCount files"
        }
}

object PresetBackupFolderMatcher {

    fun normalizeRelativePath(rawPath: String?): String {
        if (rawPath.isNullOrBlank()) return ""
        var cleaned = rawPath.replace('\\', '/').trim().trimStart('/')
        val lower = cleaned.lowercase(Locale.US)
        when {
            lower.startsWith("storage/emulated/") -> {
                val afterEmulated = cleaned.substringAfter("storage/emulated/", "")
                cleaned = afterEmulated.substringAfter('/', "")
            }
            lower.startsWith("storage/") -> {
                val afterStorage = cleaned.substringAfter("storage/", "")
                // Drop volume name such as "XXXX-XXXX/" or "self/primary/"
                cleaned = if (afterStorage.startsWith("self/primary/", ignoreCase = true)) {
                    afterStorage.substringAfter("self/primary/", "")
                } else {
                    afterStorage.substringAfter('/', "")
                }
            }
            cleaned.contains(':') -> {
                cleaned = cleaned.substringAfter(':', "")
            }
        }
        return cleaned.trim('/').lowercase(Locale.US)
    }

    fun matchesRelativePath(
        preset: PresetBackupFolderId,
        rawRelativePath: String?,
        bucketName: String? = null
    ): Boolean {
        val norm = normalizeRelativePath(rawRelativePath)
        val normBucket = bucketName?.trim()?.lowercase(Locale.US).orEmpty()

        fun matchesPrefix(prefix: String): Boolean =
            norm == prefix || norm.startsWith("$prefix/")

        return when (preset) {
            PresetBackupFolderId.CAMERA -> {
                matchesPrefix("dcim/camera") ||
                    matchesPrefix("dcim/100media") ||
                    matchesPrefix("dcim/100andro") ||
                    matchesPrefix("dcim/camera2") ||
                    (norm.isBlank() && normBucket == "camera")
            }
            PresetBackupFolderId.SCREENSHOTS -> {
                matchesPrefix("pictures/screenshots") ||
                    matchesPrefix("dcim/screenshots") ||
                    matchesPrefix("screenshots") ||
                    (norm.isBlank() && normBucket == "screenshots")
            }
            PresetBackupFolderId.PICTURES -> {
                matchesPrefix("pictures") ||
                    (norm.isBlank() && normBucket == "pictures")
            }
            PresetBackupFolderId.DOCUMENTS -> {
                matchesPrefix("documents") ||
                    matchesPrefix("document") ||
                    (norm.isBlank() && (normBucket == "documents" || normBucket == "document"))
            }
            PresetBackupFolderId.DOWNLOAD -> {
                matchesPrefix("download") ||
                    matchesPrefix("downloads") ||
                    (norm.isBlank() && (normBucket == "download" || normBucket == "downloads"))
            }
            PresetBackupFolderId.MOVIES -> {
                matchesPrefix("movies") ||
                    matchesPrefix("videos") ||
                    matchesPrefix("dcim/video") ||
                    (norm.isBlank() && (normBucket == "movies" || normBucket == "videos"))
            }
            PresetBackupFolderId.MUSIC -> {
                (matchesPrefix("music") && !matchesPrefix("music/recordings")) ||
                    (norm.isBlank() && normBucket == "music")
            }
            PresetBackupFolderId.WHATSAPP_IMAGES -> {
                matchesPrefix("android/media/com.whatsapp/whatsapp/media/whatsapp images") ||
                    matchesPrefix("whatsapp/media/whatsapp images") ||
                    matchesPrefix("android/media/com.whatsapp.w4b/whatsapp business/media/whatsapp business images") ||
                    matchesPrefix("whatsapp business/media/whatsapp business images") ||
                    (norm.isBlank() && (normBucket == "whatsapp images" || normBucket == "whatsapp business images"))
            }
            PresetBackupFolderId.RECORDINGS -> {
                matchesPrefix("recordings") ||
                    matchesPrefix("music/recordings") ||
                    matchesPrefix("sounds") ||
                    matchesPrefix("soundrecorder") ||
                    matchesPrefix("recorder") ||
                    matchesPrefix("callrecordings") ||
                    matchesPrefix("call recordings") ||
                    matchesPrefix("miui/sound_recorder") ||
                    matchesPrefix("voice recorder") ||
                    matchesPrefix("voicenotes") ||
                    matchesPrefix("record") ||
                    matchesPrefix("audio") ||
                    (norm.isBlank() && (normBucket == "recordings" || normBucket == "sounds" || normBucket == "recorder"))
            }
        }
    }

    fun matchSafDocIdToPreset(docId: String?): PresetBackupFolderId? {
        if (docId.isNullOrBlank()) return null
        val subPath = normalizeRelativePath(docId)
        if (subPath.isBlank()) return null
        return when (subPath) {
            "dcim/camera", "dcim/100media", "dcim/100andro", "dcim/camera2" -> PresetBackupFolderId.CAMERA
            "pictures/screenshots", "dcim/screenshots", "screenshots" -> PresetBackupFolderId.SCREENSHOTS
            "pictures" -> PresetBackupFolderId.PICTURES
            "documents", "document" -> PresetBackupFolderId.DOCUMENTS
            "download", "downloads" -> PresetBackupFolderId.DOWNLOAD
            "movies", "videos", "dcim/video" -> PresetBackupFolderId.MOVIES
            "music" -> PresetBackupFolderId.MUSIC
            "android/media/com.whatsapp/whatsapp/media/whatsapp images",
            "whatsapp/media/whatsapp images",
            "android/media/com.whatsapp.w4b/whatsapp business/media/whatsapp business images",
            "whatsapp business/media/whatsapp business images" -> PresetBackupFolderId.WHATSAPP_IMAGES
            "recordings", "music/recordings", "sounds", "soundrecorder", "recorder",
            "callrecordings", "call recordings", "miui/sound_recorder", "voice recorder",
            "voicenotes", "record", "audio" -> PresetBackupFolderId.RECORDINGS
            else -> null
        }
    }

    fun matchLegacyBucketNameToPreset(bucketName: String?): PresetBackupFolderId? {
        val norm = bucketName?.trim()?.lowercase(Locale.US).orEmpty()
        if (norm.isBlank()) return null
        return when (norm) {
            "camera" -> PresetBackupFolderId.CAMERA
            "screenshots", "screenshot" -> PresetBackupFolderId.SCREENSHOTS
            "pictures" -> PresetBackupFolderId.PICTURES
            "documents", "document" -> PresetBackupFolderId.DOCUMENTS
            "download", "downloads" -> PresetBackupFolderId.DOWNLOAD
            "movies", "videos" -> PresetBackupFolderId.MOVIES
            "music" -> PresetBackupFolderId.MUSIC
            "whatsapp images", "whatsapp business images" -> PresetBackupFolderId.WHATSAPP_IMAGES
            "recordings", "sounds", "sound recorder", "voice recorder", "recorder" -> PresetBackupFolderId.RECORDINGS
            else -> null
        }
    }

    fun candidateDiskDirs(
        preset: PresetBackupFolderId,
        storageRoots: List<File>
    ): List<File> {
        val relCandidates = when (preset) {
            PresetBackupFolderId.CAMERA -> listOf("DCIM/Camera", "DCIM/100MEDIA", "DCIM/100ANDRO")
            PresetBackupFolderId.SCREENSHOTS -> listOf("Pictures/Screenshots", "DCIM/Screenshots", "Screenshots")
            PresetBackupFolderId.PICTURES -> listOf("Pictures")
            PresetBackupFolderId.DOCUMENTS -> listOf("Documents", "Document")
            PresetBackupFolderId.DOWNLOAD -> listOf("Download", "Downloads")
            PresetBackupFolderId.MOVIES -> listOf("Movies", "Videos", "DCIM/Video")
            PresetBackupFolderId.MUSIC -> listOf("Music")
            PresetBackupFolderId.WHATSAPP_IMAGES -> listOf(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
                "WhatsApp/Media/WhatsApp Images",
                "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Images",
                "WhatsApp Business/Media/WhatsApp Business Images"
            )
            PresetBackupFolderId.RECORDINGS -> listOf(
                "Recordings",
                "Music/Recordings",
                "Sounds",
                "SoundRecorder",
                "Recorder",
                "CallRecordings",
                "Call Recordings",
                "MIUI/sound_recorder",
                "Voice Recorder",
                "Record",
                "Audio"
            )
        }
        val out = ArrayList<File>()
        for (root in storageRoots) {
            for (rel in relCandidates) {
                out.add(File(root, rel))
            }
        }
        return out
    }

    fun initialTreeUriForPreset(preset: PresetBackupFolderId): Uri? = runCatching {
        DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            preset.defaultInitialDocId
        )
    }.getOrNull()
}

object PresetBackupFolderScanner {

    private data class CandidateEntry(
        val file: ScannedSafFile,
        val dedupeSig: String
    )

    fun scanAllPresetFiles(
        context: Context,
        linkedSafFoldersByPreset: Map<PresetBackupFolderId, List<BackupFolderConfigEntity>>,
        excludePatternsRaw: String,
        targetPresets: Set<PresetBackupFolderId>? = null
    ): Map<PresetBackupFolderId, List<ScannedSafFile>> {
        val presetsToScan = targetPresets ?: PresetBackupFolderId.entries.toSet()
        val resultMap = presetsToScan.associateWith { mutableListOf<CandidateEntry>() }
        val seenByPreset = presetsToScan.associateWith { HashSet<String>() }

        fun addCandidate(preset: PresetBackupFolderId, entry: ScannedSafFile, rawRelForDedupe: String) {
            if (preset !in presetsToScan) return
            if (BackupDiffEngine.shouldExcludeFromScan(
                    relativePath = entry.relativePath,
                    fileName = entry.fileName,
                    mimeType = entry.mimeType,
                    fileSize = entry.fileSize,
                    excludePatternsRaw = excludePatternsRaw
                )
            ) {
                return
            }
            val sig = "${PresetBackupFolderMatcher.normalizeRelativePath(rawRelForDedupe)}/${entry.fileName.lowercase(Locale.US)}:${entry.fileSize}"
            val seen = seenByPreset.getValue(preset)
            if (seen.add(sig)) {
                resultMap.getValue(preset).add(CandidateEntry(entry, sig))
            }
        }

        // 1. Scan linked SAF trees for any preset first (full access to PDFs, docs, subfolders)
        for (preset in presetsToScan) {
            val safConfigs = linkedSafFoldersByPreset[preset].orEmpty()
            for (cfg in safConfigs) {
                val treeUri = runCatching { Uri.parse(cfg.treeUri) }.getOrNull() ?: continue
                val safOut = mutableListOf<ScannedSafFile>()
                collectSafTreeFiles(
                    context = context,
                    treeUri = treeUri,
                    presetTreeUri = preset.syntheticTreeUri,
                    rootSegments = listOf(preset.displayName),
                    excludePatternsRaw = excludePatternsRaw,
                    out = safOut
                )
                for (sf in safOut) {
                    val docRel = "${preset.displayName}/${sf.relativePath.substringAfter('/', sf.fileName)}"
                    addCandidate(
                        preset = preset,
                        entry = sf.copy(treeUri = preset.syntheticTreeUri),
                        rawRelForDedupe = docRel
                    )
                }
            }
        }

        // 2. Scan MediaStore collections (Images, Video, Audio, Downloads)
        val permState = GalleryPermissionHelper.checkPermissionState(context)
        val canImages = GalleryPermissionHelper.canQueryImages(context)
        val canVideos = GalleryPermissionHelper.canQueryVideos(context)
        val canAudio = GalleryPermissionHelper.hasAudioAccess(context)

        if (GalleryPermissionHelper.hasAnyMediaAccess(permState)) {
            if (canImages) {
                queryMediaStoreCollection(
                    context = context,
                    collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    fallbackPrefix = "image",
                    presetsToScan = presetsToScan,
                    onMatched = ::addCandidate
                )
            }
            if (canVideos) {
                queryMediaStoreCollection(
                    context = context,
                    collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    fallbackPrefix = "video",
                    presetsToScan = presetsToScan,
                    onMatched = ::addCandidate
                )
            }
        }
        if (canAudio) {
            queryMediaStoreCollection(
                context = context,
                collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                fallbackPrefix = "audio",
                presetsToScan = presetsToScan,
                onMatched = ::addCandidate
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreCollection(
                context = context,
                collectionUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                fallbackPrefix = "application/octet-stream",
                presetsToScan = presetsToScan,
                onMatched = ::addCandidate
            )
        }
        // Legacy Android 12 and below with READ_EXTERNAL_STORAGE can query MediaStore.Files for Documents/Download/Recordings
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            permState == GalleryPermissionState.FULL_GRANTED
        ) {
            queryMediaStoreCollection(
                context = context,
                collectionUri = MediaStore.Files.getContentUri("external"),
                fallbackPrefix = "application/octet-stream",
                presetsToScan = presetsToScan,
                onMatched = ::addCandidate
            )
        }

        // 3. Direct filesystem fallback where readable (e.g. Android <= 10 or .nomedia folders like WhatsApp Images)
        val storageRoots = resolveStorageRoots(context)
        for (preset in presetsToScan) {
            val dirs = PresetBackupFolderMatcher.candidateDiskDirs(preset, storageRoots)
            for (dir in dirs) {
                if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
                collectDirectFilesRecursive(
                    dir = dir,
                    preset = preset,
                    relativeSubSegments = emptyList(),
                    onFile = { scanned, rawRel ->
                        addCandidate(preset, scanned, rawRel)
                    }
                )
            }
        }

        return resultMap.mapValues { (_, list) -> list.map { it.file } }
    }

    fun countFilesQuick(
        context: Context,
        linkedSafFoldersByPreset: Map<PresetBackupFolderId, List<BackupFolderConfigEntity>>,
        customSafFolders: List<BackupFolderConfigEntity>,
        excludePatternsRaw: String
    ): Pair<Map<PresetBackupFolderId, Int>, Map<String, Int>> {
        val presetScanned = scanAllPresetFiles(
            context = context,
            linkedSafFoldersByPreset = linkedSafFoldersByPreset,
            excludePatternsRaw = excludePatternsRaw
        )
        val presetCounts = presetScanned.mapValues { (_, files) -> files.size }

        val customCounts = LinkedHashMap<String, Int>()
        for (cfg in customSafFolders) {
            val treeUri = runCatching { Uri.parse(cfg.treeUri) }.getOrNull()
            if (treeUri == null) {
                customCounts[cfg.treeUri] = cfg.totalFilesDetected
                continue
            }
            val out = mutableListOf<ScannedSafFile>()
            val effectiveExclude = listOf(cfg.excludePatterns, excludePatternsRaw)
                .filter { it.isNotBlank() }
                .joinToString(",")
            val ok = collectSafTreeFiles(
                context = context,
                treeUri = treeUri,
                presetTreeUri = cfg.treeUri,
                rootSegments = listOf(cfg.displayName),
                excludePatternsRaw = effectiveExclude,
                out = out
            )
            customCounts[cfg.treeUri] = if (ok) out.size else cfg.totalFilesDetected
        }
        return presetCounts to customCounts
    }

    private fun queryMediaStoreCollection(
        context: Context,
        collectionUri: Uri,
        fallbackPrefix: String,
        presetsToScan: Set<PresetBackupFolderId>,
        onMatched: (PresetBackupFolderId, ScannedSafFile, String) -> Unit
    ) {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.MediaColumns.DATA)
            }
        }.toTypedArray()

        val selection = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
            else -> "${MediaStore.MediaColumns.SIZE} > 0"
        }

        runCatching {
            context.contentResolver.query(
                collectionUri,
                projection,
                selection,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val bucketCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                } else -1
                val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1
                @Suppress("DEPRECATION")
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                } else -1

                while (cursor.moveToNext()) {
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    val displayName = (if (nameCol >= 0) cursor.getString(nameCol) else null) ?: continue
                    val rawMime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                    val mimeType = CloudHiddenFilter.inferMimeType(rawMime, displayName).ifBlank {
                        "$fallbackPrefix/*"
                    }
                    val sizeBytes = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
                    if (sizeBytes <= 0L) continue
                    val dateModSec = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) else 0L
                    val bucketName = if (bucketCol >= 0) cursor.getString(bucketCol) else null

                    val rawPath = when {
                        relCol >= 0 -> cursor.getString(relCol)
                        dataCol >= 0 -> {
                            val fullData = cursor.getString(dataCol)
                            fullData?.substringBeforeLast('/', "")
                        }
                        else -> null
                    }
                    val normPath = PresetBackupFolderMatcher.normalizeRelativePath(rawPath)
                    if (CloudHiddenFilter.isHiddenDotEntry(displayName, normPath)) continue

                    val itemUri = ContentUris.withAppendedId(collectionUri, id).toString()

                    for (preset in presetsToScan) {
                        if (PresetBackupFolderMatcher.matchesRelativePath(preset, normPath, bucketName)) {
                            val dirSegments = buildPresetDirectorySegments(preset, normPath)
                            val relPath = (dirSegments + displayName).joinToString("/")
                            onMatched(
                                preset,
                                ScannedSafFile(
                                    sourceUri = itemUri,
                                    treeUri = preset.syntheticTreeUri,
                                    relativePath = relPath,
                                    directorySegments = dirSegments,
                                    fileName = displayName,
                                    mimeType = mimeType,
                                    fileSize = sizeBytes,
                                    lastModified = dateModSec * 1000L
                                ),
                                normPath
                            )
                        }
                    }
                }
            }
        }
    }

    private fun collectDirectFilesRecursive(
        dir: File,
        preset: PresetBackupFolderId,
        relativeSubSegments: List<String>,
        onFile: (ScannedSafFile, String) -> Unit
    ) {
        val children = runCatching { dir.listFiles() }.getOrElse { null } ?: return
        for (child in children) {
            val name = child.name
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                collectDirectFilesRecursive(
                    dir = child,
                    preset = preset,
                    relativeSubSegments = relativeSubSegments + name,
                    onFile = onFile
                )
            } else if (child.isFile) {
                val len = child.length()
                if (len <= 0L) continue
                val mime = CloudHiddenFilter.inferMimeType(null, name)
                val segments = listOf(preset.displayName) + relativeSubSegments
                val relPath = (segments + name).joinToString("/")
                val rawNorm = PresetBackupFolderMatcher.normalizeRelativePath(child.parentFile?.absolutePath)
                onFile(
                    ScannedSafFile(
                        sourceUri = Uri.fromFile(child).toString(),
                        treeUri = preset.syntheticTreeUri,
                        relativePath = relPath,
                        directorySegments = segments,
                        fileName = name,
                        mimeType = mime,
                        fileSize = len,
                        lastModified = child.lastModified()
                    ),
                    rawNorm
                )
            }
        }
    }

    fun collectSafTreeFiles(
        context: Context,
        treeUri: Uri,
        presetTreeUri: String,
        rootSegments: List<String>,
        excludePatternsRaw: String,
        out: MutableList<ScannedSafFile>
    ): Boolean {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
        if (rootDoc == null || !rootDoc.exists() || !rootDoc.canRead()) return false
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId == null) {
            collectSafWithDocumentFile(rootDoc, presetTreeUri, rootSegments, excludePatternsRaw, out)
            return true
        }
        val queue = ArrayDeque<Pair<String, List<String>>>()
        queue.add(rootDocId to rootSegments)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        var anyQuerySuccess = false
        while (queue.isNotEmpty()) {
            val (docId, currentSegments) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val queryOk = runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    anyQuerySuccess = true
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    while (cursor.moveToNext()) {
                        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val childName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: continue
                        val rawMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        val fileSize = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                        val isDir = rawMime == DocumentsContract.Document.MIME_TYPE_DIR
                        val childPath = (currentSegments + childName).joinToString("/")
                        val detectedMime = if (isDir) "" else CloudHiddenFilter.inferMimeType(rawMime, childName)
                        if (BackupDiffEngine.shouldExcludeFromScan(
                                relativePath = childPath,
                                fileName = childName,
                                mimeType = detectedMime,
                                fileSize = if (isDir) 1L else fileSize,
                                excludePatternsRaw = excludePatternsRaw
                            )
                        ) {
                            continue
                        }
                        if (isDir) {
                            queue.add(childId to (currentSegments + childName))
                        } else {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            out.add(
                                ScannedSafFile(
                                    sourceUri = fileUri.toString(),
                                    treeUri = presetTreeUri,
                                    relativePath = childPath,
                                    directorySegments = currentSegments,
                                    fileName = childName,
                                    mimeType = detectedMime,
                                    fileSize = fileSize,
                                    lastModified = lastMod
                                )
                            )
                        }
                    }
                }
            }.isSuccess
            if (!queryOk && !anyQuerySuccess) {
                out.clear()
                collectSafWithDocumentFile(rootDoc, presetTreeUri, rootSegments, excludePatternsRaw, out)
                return true
            }
        }
        return true
    }

    private fun collectSafWithDocumentFile(
        dir: DocumentFile,
        treeUri: String,
        currentSegments: List<String>,
        excludePatternsRaw: String,
        out: MutableList<ScannedSafFile>
    ) {
        if (!dir.canRead()) return
        val children = runCatching { dir.listFiles() }.getOrElse { emptyArray() }
        for (child in children) {
            val childName = child.name ?: continue
            val childPath = (currentSegments + childName).joinToString("/")
            val isDir = child.isDirectory
            val detectedMime = if (isDir) "" else CloudHiddenFilter.inferMimeType(child.type, childName)
            val fileSize = if (isDir) 1L else child.length()
            if (BackupDiffEngine.shouldExcludeFromScan(
                    relativePath = childPath,
                    fileName = childName,
                    mimeType = detectedMime,
                    fileSize = fileSize,
                    excludePatternsRaw = excludePatternsRaw
                )
            ) {
                continue
            }
            if (isDir) {
                collectSafWithDocumentFile(
                    dir = child,
                    treeUri = treeUri,
                    currentSegments = currentSegments + childName,
                    excludePatternsRaw = excludePatternsRaw,
                    out = out
                )
            } else if (child.isFile) {
                out.add(
                    ScannedSafFile(
                        sourceUri = child.uri.toString(),
                        treeUri = treeUri,
                        relativePath = childPath,
                        directorySegments = currentSegments,
                        fileName = childName,
                        mimeType = detectedMime,
                        fileSize = fileSize,
                        lastModified = child.lastModified()
                    )
                )
            }
        }
    }

    private fun buildPresetDirectorySegments(
        preset: PresetBackupFolderId,
        normalizedPath: String
    ): List<String> {
        if (normalizedPath.isBlank()) return listOf(preset.displayName)
        val rawSegments = normalizedPath.split('/').filter { it.isNotBlank() }
        val baseLen = when (preset) {
            PresetBackupFolderId.CAMERA -> if (rawSegments.size >= 2) 2 else 1
            PresetBackupFolderId.SCREENSHOTS -> if (rawSegments.size >= 2 && (rawSegments[0] == "pictures" || rawSegments[0] == "dcim")) 2 else 1
            PresetBackupFolderId.WHATSAPP_IMAGES -> {
                val idx = rawSegments.indexOfFirst { it.contains("whatsapp", ignoreCase = true) && it.contains("images", ignoreCase = true) }
                if (idx >= 0) idx + 1 else rawSegments.size
            }
            PresetBackupFolderId.RECORDINGS -> if (rawSegments.size >= 2 && rawSegments[0] == "music") 2 else 1
            else -> 1
        }
        val tail = if (rawSegments.size > baseLen) rawSegments.drop(baseLen) else emptyList()
        return listOf(preset.displayName) + tail
    }

    private fun resolveStorageRoots(context: Context): List<File> {
        val roots = LinkedHashSet<File>()
        @Suppress("DEPRECATION")
        runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { roots.add(it) }
        runCatching { context.getExternalFilesDirs(null) }.getOrNull()?.forEach { appDir ->
            val path = appDir?.absolutePath ?: return@forEach
            val androidIdx = path.indexOf("/Android/")
            if (androidIdx > 0) {
                roots.add(File(path.substring(0, androidIdx)))
            }
        }
        return roots.filter { it.exists() }
    }
}
