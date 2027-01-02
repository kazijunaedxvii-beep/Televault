package com.example.gallery

import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity

/**
 * Pure result of adding backed-up Gallery items to a TeleVault virtual folder.
 */
data class AddToFolderResult(
    val folder: VirtualFolderEntity,
    val addedCount: Int,
    val skippedAlreadyInFolderCount: Int = 0,
    val failedIds: List<String> = emptyList(),
    val firstError: String? = null,
    val cancelled: Boolean = false
)

/**
 * Partition of selected Gallery items into cloud-backed IDs (supported by virtual_folders)
 * and device-only items that have not been backed up yet.
 */
data class SelectedFolderPartition(
    val cloudIds: List<String>,
    val unbackedCount: Int
)

/**
 * Pure Kotlin helpers for TeleVault's Gallery "Add to folder" flow.
 * Matches FilesScreen's recursive folder item count rules and enforces empty / duplicate name guards.
 */
object AddToFolderHelper {

    /**
     * Validates a new folder name against [existingFolders] at [parentFolderId].
     * Returns a user-facing error message if invalid, or null if the name is valid.
     */
    fun validateNewFolderName(
        rawName: String,
        existingFolders: List<VirtualFolderEntity>,
        parentFolderId: String? = null
    ): String? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) {
            return "Folder name can't be empty"
        }
        val duplicate = existingFolders.any { folder ->
            folder.parentFolderId == parentFolderId &&
                folder.name.trim().equals(trimmed, ignoreCase = true)
        }
        if (duplicate) {
            return "A folder named \"$trimmed\" already exists"
        }
        return null
    }

    /**
     * Computes recursive item counts per folderId using the exact same traversal rules
     * as FilesScreen (direct CloudFileEntity count + all descendant folders, cycle-safe).
     */
    fun computeFolderItemCounts(
        folders: List<VirtualFolderEntity>,
        allFiles: List<CloudFileEntity>
    ): Map<String, Int> {
        if (folders.isEmpty()) return emptyMap()
        val directCounts = HashMap<String, Int>()
        for (file in allFiles) {
            val fid = file.folderId ?: continue
            directCounts[fid] = (directCounts[fid] ?: 0) + 1
        }
        val childrenMap = folders.groupBy { it.parentFolderId }
        val resultCounts = HashMap<String, Int>(folders.size)
        val visited = HashSet<String>()
        fun compute(folderId: String): Int {
            resultCounts[folderId]?.let { return it }
            if (!visited.add(folderId)) return 0
            var total = directCounts[folderId] ?: 0
            val children = childrenMap[folderId].orEmpty()
            for (child in children) {
                total += compute(child.folderId)
            }
            resultCounts[folderId] = total
            return total
        }
        for (folder in folders) {
            compute(folder.folderId)
        }
        return resultCounts
    }

    /**
     * Formats the parent breadcrumb path for nested folders (returns null for root folders).
     */
    fun formatParentPath(
        folder: VirtualFolderEntity,
        foldersById: Map<String, VirtualFolderEntity>
    ): String? {
        val parentId = folder.parentFolderId ?: return null
        val segments = ArrayList<String>()
        val visited = HashSet<String>()
        visited.add(folder.folderId)
        var cursor = foldersById[parentId]
        while (cursor != null && visited.add(cursor.folderId)) {
            segments.add(0, cursor.name)
            cursor = cursor.parentFolderId?.let { foldersById[it] }
        }
        return if (segments.isEmpty()) null else segments.joinToString(" / ")
    }

    /**
     * Orders folders matching FilesScreen: root folders sorted alphabetically first,
     * followed by nested folders sorted by full display path.
     */
    fun sortFoldersForPicker(folders: List<VirtualFolderEntity>): List<VirtualFolderEntity> {
        if (folders.size <= 1) return folders
        val byId = folders.associateBy { it.folderId }
        return folders.sortedWith(
            compareBy<VirtualFolderEntity>(
                { if (it.parentFolderId == null) 0 else 1 },
                {
                    val parent = formatParentPath(it, byId)
                    if (parent != null) "$parent / ${it.name}".lowercase() else it.name.lowercase()
                }
            )
        )
    }

    /**
     * Separates selected Gallery items into cloud-backed IDs eligible for virtual folders
     * and device-only items not yet backed up.
     */
    fun partitionSelectedItems(items: List<UnifiedGalleryItem>): SelectedFolderPartition {
        val cloudIds = LinkedHashSet<String>()
        var unbacked = 0
        for (item in items) {
            val cloud = item.cloudFile
            if (cloud != null) {
                cloudIds.add(cloud.internalId)
            } else {
                unbacked++
            }
        }
        return SelectedFolderPartition(
            cloudIds = cloudIds.toList(),
            unbackedCount = unbacked
        )
    }

    /**
     * Formats a concise pluralized item-count label matching the mockup ("24 items", "1 item").
     */
    fun formatItemCountLabel(count: Int): String =
        if (count == 1) "1 item" else "$count items"

    /**
     * Formats the confirmation message shown on completion.
     */
    fun buildAddedMessage(
        folderName: String,
        addedCount: Int,
        skippedAlreadyInFolder: Int = 0,
        skippedUnbacked: Int = 0,
        failedCount: Int = 0,
        cancelled: Boolean = false
    ): String {
        val extras = ArrayList<String>(3)
        if (skippedAlreadyInFolder > 0) {
            extras.add("$skippedAlreadyInFolder already in folder")
        }
        if (skippedUnbacked > 0) {
            extras.add("$skippedUnbacked not backed up skipped")
        }
        if (failedCount > 0) {
            extras.add("$failedCount failed")
        }
        if (cancelled) {
            return if (addedCount > 0) {
                "Cancelled — $addedCount added to $folderName"
            } else {
                "Cancelled adding to $folderName"
            }
        }
        return when {
            addedCount == 0 && skippedAlreadyInFolder > 0 && failedCount == 0 ->
                "Already in $folderName"
            addedCount == 0 && failedCount > 0 ->
                "Couldn't add $failedCount item(s) to $folderName"
            extras.isEmpty() ->
                "Added to $folderName"
            else ->
                "Added to $folderName (${extras.joinToString(", ")})"
        }
    }
}
