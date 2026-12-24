package com.example.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.util.HashUtils
import com.example.ui.theme.NeuCard
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme

enum class DeleteCopyScope {
    LOCAL_DEVICE,
    VAULT_CLOUD,
    MIXED
}

@Immutable
data class MultiSelectSummary(
    val count: Int,
    val totalBytes: Long,
    val allSelected: Boolean
)

@Immutable
data class DeleteConfirmationCopy(
    val title: String,
    val message: String,
    val confirmLabel: String
)

object MultiSelectLogic {
    fun <T> computeSummary(
        visibleItems: List<T>,
        selectedIds: Set<String>,
        idOf: (T) -> String,
        sizeOf: (T) -> Long
    ): MultiSelectSummary {
        if (selectedIds.isEmpty()) {
            return MultiSelectSummary(count = 0, totalBytes = 0L, allSelected = false)
        }
        var totalBytes = 0L
        val seenIds = HashSet<String>(selectedIds.size)
        for (item in visibleItems) {
            val id = idOf(item)
            if (id in selectedIds && seenIds.add(id)) {
                totalBytes += sizeOf(item).coerceAtLeast(0L)
            }
        }
        val allVisibleSelected = visibleItems.isNotEmpty() && visibleItems.all { idOf(it) in selectedIds }
        return MultiSelectSummary(
            count = selectedIds.size,
            totalBytes = totalBytes,
            allSelected = allVisibleSelected
        )
    }

    fun toggleItem(selectedIds: Set<String>, id: String): Set<String> =
        if (id in selectedIds) selectedIds - id else selectedIds + id

    fun toggleSelectAll(visibleIds: List<String>, selectedIds: Set<String>): Set<String> {
        if (visibleIds.isEmpty()) return emptySet()
        val allSelected = visibleIds.all { it in selectedIds }
        return if (allSelected) emptySet() else visibleIds.toSet()
    }

    fun buildDeleteConfirmation(
        count: Int,
        totalBytes: Long,
        scope: DeleteCopyScope,
        localCount: Int = 0,
        vaultCount: Int = 0,
        isTrash: Boolean = true
    ): DeleteConfirmationCopy {
        val sizeLabel = HashUtils.formatBytes(totalBytes.coerceAtLeast(0L))
        val plural = if (count == 1) "file" else "files"
        return when (scope) {
            DeleteCopyScope.LOCAL_DEVICE -> DeleteConfirmationCopy(
                title = "Delete $count local $plural?",
                message = "$count selected $plural ($sizeLabel) will be removed from local device storage. Any vault/cloud backups will stay intact.",
                confirmLabel = "Delete local ($count)"
            )
            DeleteCopyScope.VAULT_CLOUD -> if (isTrash) {
                DeleteConfirmationCopy(
                    title = "Move $count vault $plural to Trash?",
                    message = "$count selected vault/cloud $plural ($sizeLabel) will be moved to Trash. Local device copies are not deleted.",
                    confirmLabel = "Move to Trash ($count)"
                )
            } else {
                DeleteConfirmationCopy(
                    title = "Delete $count vault $plural?",
                    message = "$count selected vault/cloud $plural ($sizeLabel) will be permanently removed from your vault. Local device copies are not deleted.",
                    confirmLabel = "Delete vault ($count)"
                )
            }
            DeleteCopyScope.MIXED -> DeleteConfirmationCopy(
                title = "Delete $count selected $plural?",
                message = "$localCount local device $plural will be removed from this phone and $vaultCount vault/cloud $plural will be moved to Trash ($sizeLabel total).",
                confirmLabel = "Delete ($count)"
            )
        }
    }
}

@Composable
fun SharedMultiSelectBar(
    summary: MultiSelectSummary,
    tagPrefix: String,
    onClear: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onDownloadSelected: (() -> Unit)? = null,
    onShareSelected: (() -> Unit)? = null,
    onDeleteSelected: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_selection_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.testTag("${tagPrefix}_select_clear")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Clear selection",
                    tint = colors.text
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${summary.count} selected",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (summary.totalBytes > 0L) {
                    Text(
                        text = HashUtils.formatBytes(summary.totalBytes),
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onToggleSelectAll,
                modifier = Modifier.testTag("${tagPrefix}_select_all")
            ) {
                Icon(
                    imageVector = if (summary.allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                    contentDescription = if (summary.allSelected) "Deselect all" else "Select all",
                    tint = colors.accent
                )
            }
            if (onShareSelected != null) {
                IconButton(
                    onClick = onShareSelected,
                    modifier = Modifier.testTag("${tagPrefix}_select_share")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = "Share selected",
                        tint = colors.text
                    )
                }
            }
            if (onDownloadSelected != null) {
                IconButton(
                    onClick = onDownloadSelected,
                    modifier = Modifier.testTag("${tagPrefix}_select_download")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudDownload,
                        contentDescription = "Download selected",
                        tint = colors.accent
                    )
                }
            }
            if (onDeleteSelected != null) {
                IconButton(
                    onClick = onDeleteSelected,
                    modifier = Modifier.testTag("${tagPrefix}_select_delete")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete selected",
                        tint = colors.errorTint
                    )
                }
            }
        }
    }
}
