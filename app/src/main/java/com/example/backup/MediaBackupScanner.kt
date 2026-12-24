package com.example.backup

import com.example.storage.EnqueueResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Delegates folder scanning to [BackupEngine] while keeping compatibility with existing DI entry points.
 */
@Singleton
class MediaBackupScanner @Inject constructor(
    private val backupEngine: BackupEngine
) {
    suspend fun scanAuthorizedFoldersForNewMedia(forceScanEvenIfDisabled: Boolean = false): EnqueueResult {
        return backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = forceScanEvenIfDisabled)
    }
}
