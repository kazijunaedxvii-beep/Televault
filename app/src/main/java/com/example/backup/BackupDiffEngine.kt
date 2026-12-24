package com.example.backup

import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity

data class ScannedSafFile(
    val sourceUri: String,
    val treeUri: String,
    val relativePath: String,
    val directorySegments: List<String>,
    val fileName: String,
    val mimeType: String,
    val fileSize: Long,
    val lastModified: Long
)

sealed interface BackupDiffAction {
    data class Unchanged(val existing: BackupTrackedFileEntity) : BackupDiffAction
    data class TimestampOnlyUpdate(val existing: BackupTrackedFileEntity, val lastModified: Long) : BackupDiffAction
    data class NewFile(val scanned: ScannedSafFile, val sha256: String) : BackupDiffAction
    data class ModifiedFile(val existing: BackupTrackedFileEntity, val scanned: ScannedSafFile, val newSha256: String) : BackupDiffAction
    data class RenamedOrMovedFile(val oldTracked: BackupTrackedFileEntity, val scanned: ScannedSafFile, val sha256: String) : BackupDiffAction
    data class AlreadyInCloudLinked(val scanned: ScannedSafFile, val sha256: String) : BackupDiffAction
    data class DeletedLocally(val existing: BackupTrackedFileEntity) : BackupDiffAction
}

/**
 * Pure-Kotlin deterministic diff & exclusion matcher so recursive folder scanning,
 * modification detection, rename/move matching, deletion detection, and hidden-file
 * preservation can be verified with unit tests.
 */
object BackupDiffEngine {

    /**
     * Hidden files/folders whose names start with '.' and zero-byte blank images
     * are ALWAYS excluded automatically across the entire app, in addition to
     * any explicit user-defined exclusion patterns. Original files are never deleted.
     */
    fun shouldExcludeFromScan(
        relativePath: String,
        fileName: String,
        mimeType: String = "",
        fileSize: Long = 1L,
        excludePatternsRaw: String = ""
    ): Boolean {
        if (com.example.core.util.CloudHiddenFilter.isHiddenDotEntry(fileName, relativePath)) {
            return true
        }
        if (com.example.core.util.CloudHiddenFilter.isBlankImageMetadata(mimeType, fileSize, fileName)) {
            return true
        }
        return isExcludedByUser(relativePath, fileName, excludePatternsRaw)
    }

    fun isExcludedByUser(relativePath: String, fileName: String, excludePatternsRaw: String): Boolean {
        if (com.example.core.util.CloudHiddenFilter.isHiddenDotEntry(fileName, relativePath)) {
            return true
        }
        if (excludePatternsRaw.isBlank()) return false
        val patterns = excludePatternsRaw.split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (patterns.isEmpty()) return false

        for (pattern in patterns) {
            val regexStr = buildString {
                append("^")
                pattern.forEach { ch ->
                    when (ch) {
                        '*' -> append(".*")
                        '?' -> append(".")
                        '.', '(', ')', '[', ']', '{', '}', '+', '^', '$', '|', '\\' -> append("\\").append(ch)
                        else -> append(ch)
                    }
                }
                append("$")
            }
            val regex = runCatching { Regex(regexStr, RegexOption.IGNORE_CASE) }.getOrNull() ?: continue
            if (regex.matches(fileName) || regex.matches(relativePath)) {
                return true
            }
        }
        return false
    }

    /**
     * Computes exact diff actions comparing [scannedFiles] against [existingTracked],
     * computing [computeSha256] lazily only for new files or files whose size/lastModified changed.
     */
    suspend fun computeDiff(
        scannedFiles: List<ScannedSafFile>,
        existingTracked: List<BackupTrackedFileEntity>,
        computeSha256: suspend (ScannedSafFile) -> String?
    ): List<BackupDiffAction> {
        val actions = mutableListOf<BackupDiffAction>()
        val activeTracked = existingTracked.filter { it.status != BackupFileStatus.LOCAL_DELETED.name }
        val byUri = activeTracked.associateBy { it.sourceUri }
        val byRelPath = activeTracked.associateBy { it.relativePath }

        val matchedOldUris = mutableSetOf<String>()
        val unmatchedScanned = mutableListOf<ScannedSafFile>()

        for (scanned in scannedFiles) {
            val existing = byUri[scanned.sourceUri] ?: byRelPath[scanned.relativePath]
            if (existing == null) {
                unmatchedScanned.add(scanned)
                continue
            }
            matchedOldUris.add(existing.sourceUri)

            val metadataUnchanged = existing.fileSize == scanned.fileSize &&
                existing.lastModified == scanned.lastModified &&
                existing.relativePath == scanned.relativePath &&
                existing.fileName == scanned.fileName

            if (metadataUnchanged && (
                    existing.status == BackupFileStatus.BACKED_UP.name ||
                        existing.status == BackupFileStatus.QUEUED.name ||
                        existing.status == BackupFileStatus.UPLOADING.name
                    )
            ) {
                actions.add(BackupDiffAction.Unchanged(existing))
                continue
            }

            val sha = computeSha256(scanned) ?: continue
            if (sha == existing.sha256Hash && existing.status == BackupFileStatus.BACKED_UP.name) {
                if (existing.fileName != scanned.fileName || existing.relativePath != scanned.relativePath) {
                    actions.add(BackupDiffAction.RenamedOrMovedFile(existing, scanned, sha))
                } else {
                    actions.add(BackupDiffAction.TimestampOnlyUpdate(existing, scanned.lastModified))
                }
            } else {
                actions.add(BackupDiffAction.ModifiedFile(existing, scanned, sha))
            }
        }

        // Disappeared tracked records are candidates for rename/move or local deletion
        val disappeared = activeTracked
            .filter { it.sourceUri !in matchedOldUris }
            .toMutableList()

        for (scanned in unmatchedScanned) {
            val sha = computeSha256(scanned) ?: continue
            val renameCandidateIdx = disappeared.indexOfFirst { old ->
                old.sha256Hash.isNotBlank() &&
                    old.sha256Hash == sha &&
                    old.fileSize == scanned.fileSize &&
                    old.cloudFileInternalId != null
            }
            if (renameCandidateIdx >= 0) {
                val oldTracked = disappeared.removeAt(renameCandidateIdx)
                actions.add(BackupDiffAction.RenamedOrMovedFile(oldTracked, scanned, sha))
            } else {
                actions.add(BackupDiffAction.NewFile(scanned, sha))
            }
        }

        for (remainingOld in disappeared) {
            actions.add(BackupDiffAction.DeletedLocally(remainingOld))
        }

        return actions
    }
}
