package com.example.gallery

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import com.example.ui.theme.FolderColorPalette
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.RobotoLightFontFamily
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface AddToFolderPendingAction {
    data class ExistingFolder(
        val folder: VirtualFolderEntity,
        val overrideIds: List<String>? = null
    ) : AddToFolderPendingAction
    data class CreateFolder(val name: String) : AddToFolderPendingAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToFolderBottomSheet(
    selectedItems: List<UnifiedGalleryItem>,
    folders: List<VirtualFolderEntity>,
    allFiles: List<CloudFileEntity>,
    precomputedFolderCounts: Map<String, Int>? = null,
    onAddToExistingFolder: suspend (cloudIds: List<String>, folderId: String, onProgress: (Int, Int) -> Unit) -> Result<AddToFolderResult>,
    onCreateFolderAndAdd: suspend (name: String, cloudIds: List<String>, onProgress: (Int, Int) -> Unit) -> Result<AddToFolderResult>,
    onBackupUnbackedSelected: () -> Unit,
    onSuccess: (AddToFolderResult, unbackedSkippedCount: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val partition = remember(selectedItems) { AddToFolderHelper.partitionSelectedItems(selectedItems) }
    val sortedFolders = remember(folders) { AddToFolderHelper.sortFoldersForPicker(folders) }
    val foldersById = remember(folders) { folders.associateBy { it.folderId } }
    val folderCounts = remember(precomputedFolderCounts, folders, allFiles) {
        precomputedFolderCounts ?: AddToFolderHelper.computeFolderItemCounts(folders, allFiles)
    }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var statusLabel by remember { mutableStateOf<String?>(null) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var lastFailedAction by remember { mutableStateOf<AddToFolderPendingAction?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }

    val canAddBackedUp = partition.cloudIds.isNotEmpty()
    val isActionable = canAddBackedUp && !isSubmitting

    fun executeAction(action: AddToFolderPendingAction) {
        if (isSubmitting || !canAddBackedUp) return
        val idsForCall = when (action) {
            is AddToFolderPendingAction.ExistingFolder -> action.overrideIds ?: partition.cloudIds
            is AddToFolderPendingAction.CreateFolder -> partition.cloudIds
        }
        isSubmitting = true
        errorMessage = null
        lastFailedAction = action
        progressDone = 0
        progressTotal = idsForCall.size
        statusLabel = when (action) {
            is AddToFolderPendingAction.ExistingFolder -> "Adding to ${action.folder.name}..."
            is AddToFolderPendingAction.CreateFolder -> "Creating ${action.name}..."
        }
        activeJob = scope.launch {
            var finished = false
            val reportProgress: (Int, Int) -> Unit = { done, total ->
                val targetLabel = when (action) {
                    is AddToFolderPendingAction.ExistingFolder ->
                        if (total > 1) "Adding $done of $total..." else "Adding to ${action.folder.name}..."
                    is AddToFolderPendingAction.CreateFolder ->
                        if (total > 1) "Adding $done of $total..." else "Syncing ${action.name}..."
                }
                scope.launch(Dispatchers.Main.immediate) {
                    if (!finished) {
                        progressDone = done
                        progressTotal = total
                        statusLabel = targetLabel
                    }
                }
            }
            val result = try {
                when (action) {
                    is AddToFolderPendingAction.ExistingFolder -> onAddToExistingFolder(
                        idsForCall,
                        action.folder.folderId,
                        reportProgress
                    )
                    is AddToFolderPendingAction.CreateFolder -> onCreateFolderAndAdd(
                        action.name,
                        idsForCall,
                        reportProgress
                    )
                }
            } catch (_: CancellationException) {
                finished = true
                isSubmitting = false
                statusLabel = null
                errorMessage = "Cancelled. Any already-synced items were saved."
                return@launch
            }
            finished = true
            isSubmitting = false
            activeJob = null
            result.onSuccess { addResult ->
                if (addResult.failedIds.isNotEmpty() && !addResult.cancelled) {
                    statusLabel = null
                    lastFailedAction = AddToFolderPendingAction.ExistingFolder(
                        folder = addResult.folder,
                        overrideIds = addResult.failedIds
                    )
                    errorMessage = "Added ${addResult.addedCount}, ${addResult.failedIds.size} failed. Tap Retry to finish remaining items."
                } else {
                    lastFailedAction = null
                    errorMessage = null
                    statusLabel = null
                    onSuccess(addResult, partition.unbackedCount)
                }
            }.onFailure { err ->
                statusLabel = null
                errorMessage = err.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't update folder. Check connection and try again."
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isSubmitting) {
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = colors.cardColor,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 10.dp)
                    .width(44.dp)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(colors.mutedText.copy(alpha = 0.35f))
            )
        },
        modifier = Modifier.testTag("add_to_folder_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .align(Alignment.CenterHorizontally)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text(
                text = "Add ${selectedItems.size} to folder",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 14.dp)
            )

            // Notice for items not yet backed up
            if (partition.unbackedCount > 0) {
                val allUnbacked = partition.cloudIds.isEmpty()
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.IconWell,
                    fillColor = if (allUnbacked) colors.accentFill else colors.surfaceMuted,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .testTag("add_to_folder_unbacked_notice")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (allUnbacked) {
                                "Selected media isn't backed up yet. Back up to Telegram first so folders can sync across devices."
                            } else {
                                "${partition.cloudIds.size} backed up will be added • ${partition.unbackedCount} not backed up skipped"
                            },
                            fontFamily = RobotoLightFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            color = colors.text
                        )
                        if (allUnbacked) {
                            NeuPillButton(
                                onClick = {
                                    if (!isSubmitting) onBackupUnbackedSelected()
                                },
                                isAccent = true,
                                enabled = !isSubmitting,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("add_to_folder_backup_first")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudUpload,
                                    contentDescription = null,
                                    tint = colors.onAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Backup selected",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = colors.onAccent
                                )
                            }
                        }
                    }
                }
            }

            // Progress bar during slow / batch operations
            androidx.compose.animation.AnimatedVisibility(
                visible = isSubmitting,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .testTag("add_to_folder_progress")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusLabel ?: "Updating folder...",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.accent,
                            modifier = Modifier.weight(1f)
                        )
                        NeuPillButton(
                            onClick = {
                                activeJob?.cancel()
                                activeJob = null
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("add_to_folder_cancel_button")
                        ) {
                            Text(
                                text = "Cancel",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.text
                            )
                        }
                    }
                    if (progressTotal > 1 && progressDone > 0) {
                        NeuProgressBar(
                            progress = progressDone.toFloat() / progressTotal.coerceAtLeast(1).toFloat(),
                            height = 6.dp
                        )
                    } else {
                        LinearProgressIndicator(
                            color = colors.accent,
                            trackColor = colors.surfaceMuted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                        )
                    }
                }
            }

            // Inline error with Retry (keeps selection intact)
            if (errorMessage != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .background(colors.errorContainer)
                        .border(
                            width = 1.dp,
                            color = colors.errorTint.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
                        )
                        .padding(12.dp)
                        .testTag("add_to_folder_error_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Error",
                            tint = colors.errorTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = errorMessage.orEmpty(),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.text,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val retryAction = lastFailedAction
                    if (retryAction != null) {
                        NeuPillButton(
                            onClick = { executeAction(retryAction) },
                            isAccent = true,
                            enabled = !isSubmitting && canAddBackedUp,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier
                                .align(Alignment.End)
                                .testTag("add_to_folder_retry_button")
                        ) {
                            Text(
                                text = "Retry",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.onAccent
                            )
                        }
                    }
                }
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
            ) {
                item(key = "new_folder_action_row") {
                    FolderSheetOptionRow(
                        title = "New folder",
                        subtitle = "Create and add",
                        enabled = isActionable,
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        onClick = {
                            if (isActionable) {
                                errorMessage = null
                                showNewFolderDialog = true
                            }
                        },
                        modifier = Modifier.testTag("add_to_folder_new_folder_row")
                    )
                }

                if (sortedFolders.isEmpty()) {
                    item(key = "no_folders_hint") {
                        Text(
                            text = "No folders yet. Tap New folder above to create your first folder.",
                            fontFamily = RobotoLightFontFamily,
                            fontSize = 13.sp,
                            color = colors.mutedText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp)
                        )
                    }
                } else {
                    items(
                        items = sortedFolders,
                        key = { it.folderId }
                    ) { folder ->
                        val itemCount = folderCounts[folder.folderId] ?: 0
                        val parentPath = remember(folder, foldersById) {
                            AddToFolderHelper.formatParentPath(folder, foldersById)
                        }
                        val countLabel = AddToFolderHelper.formatItemCountLabel(itemCount)
                        val subtitle = if (parentPath != null) "$parentPath • $countLabel" else countLabel
                        FolderSheetOptionRow(
                            title = folder.name,
                            subtitle = subtitle,
                            enabled = isActionable,
                            icon = {
                                Icon(
                                    imageVector = FolderColorPalette.resolveFolderIcon(folder.colorId),
                                    contentDescription = null,
                                    tint = FolderColorPalette.resolveIconColor(
                                        colorId = folder.colorId,
                                        defaultColor = colors.accent,
                                        isDarkTheme = colors.isDark
                                    ),
                                    modifier = Modifier.size(21.dp)
                                )
                            },
                            onClick = {
                                executeAction(AddToFolderPendingAction.ExistingFolder(folder))
                            },
                            modifier = Modifier.testTag("add_to_folder_row_${folder.folderId}")
                        )
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        NewFolderAndAddDialog(
            existingFolders = folders,
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { newName ->
                showNewFolderDialog = false
                executeAction(AddToFolderPendingAction.CreateFolder(newName))
            }
        )
    }
}

@Composable
private fun FolderSheetOptionRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 6.dp, vertical = 10.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                .background(colors.accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
        ) {
            icon()
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontFamily = RobotoLightFontFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                color = colors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun NewFolderAndAddDialog(
    existingFolders: List<VirtualFolderEntity>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val colors = TeleVaultTheme.colors
    var folderName by remember { mutableStateOf("") }
    var submittedError by remember { mutableStateOf<String?>(null) }

    val trimmed = folderName.trim()
    val liveValidationError = remember(folderName, existingFolders) {
        if (folderName.isEmpty()) null
        else AddToFolderHelper.validateNewFolderName(folderName, existingFolders, parentFolderId = null)
    }
    val shownError = submittedError ?: liveValidationError
    val canCreate = trimmed.isNotEmpty() && liveValidationError == null

    fun submit() {
        val err = AddToFolderHelper.validateNewFolderName(folderName, existingFolders, parentFolderId = null)
        if (err != null) {
            submittedError = err
            return
        }
        onConfirm(trimmed)
    }

    NeuDialog(
        onDismissRequest = onDismiss,
        title = "New folder",
        modifier = Modifier.testTag("new_folder_dialog")
    ) {
        Text(
            text = "Folder name",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = colors.accent,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        NeuTextField(
            value = folderName,
            onValueChange = {
                folderName = it
                submittedError = null
            },
            placeholder = "Enter folder name",
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { submit() }
            ),
            modifier = Modifier
                .border(
                    width = 1.5.dp,
                    color = if (shownError != null) colors.errorTint else colors.accent.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
                )
                .testTag("new_folder_name_input")
        )
        if (shownError != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = shownError,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = colors.errorTint,
                modifier = Modifier.testTag("new_folder_error_text")
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .testTag("new_folder_cancel_button")
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
            }
            NeuPillButton(
                onClick = { submit() },
                isAccent = true,
                enabled = canCreate,
                modifier = Modifier
                    .weight(1f)
                    .testTag("new_folder_confirm_button")
            ) {
                Text(
                    text = "Create & add",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.onAccent
                )
            }
        }
    }
}
