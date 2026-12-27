package com.example.people.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.people.data.PeoplePersonUi
import com.example.people.data.PeopleUiState
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import java.io.File

/**
 * Horizontal scrollable People face row rendered as the first full-width item inside the
 * Gallery > Photos LazyVerticalGrid so it scrolls away naturally with the photos.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryPeopleRow(
    state: PeopleUiState,
    onPersonClick: (PeoplePersonUi) -> Unit,
    onPersonLongClick: (PeoplePersonUi) -> Unit,
    modifier: Modifier = Modifier,
    onScanClick: () -> Unit = {}
) {
    val colors = TeleVaultTheme.colors
    if (!state.shouldShowRow) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 6.dp)
            .testTag("gallery_people_row")
    ) {
        if (state.isScanning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .testTag("gallery_people_scan_progress")
            ) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = colors.accent,
                    trackColor = colors.surfaceMuted,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (state.totalPhotos > 0) {
                        "Scanning photos for faces (${state.scannedPhotos}/${state.totalPhotos})"
                    } else {
                        "Scanning photos for faces..."
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (state.totalPhotos > 0) {
                LinearProgressIndicator(
                    progress = { state.scanProgress },
                    color = colors.accent,
                    trackColor = colors.surfaceMuted,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
                Spacer(Modifier.height(6.dp))
            }
        }

        if (state.people.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gallery_people_list")
            ) {
                items(
                    items = state.people,
                    key = { it.id }
                ) { person ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(76.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .combinedClickable(
                                onClick = { onPersonClick(person) },
                                onLongClick = { onPersonLongClick(person) }
                            )
                            .padding(vertical = 4.dp)
                            .testTag("person_face_chip_${person.id}")
                    ) {
                        PersonAvatarCircle(
                            cropPath = person.coverThumbPath,
                            contentDescription = person.displayName,
                            size = 68.dp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = person.displayName,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (person.hasCustomName) colors.text else colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = person.photoCount.toString(),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gallery_people_empty_list")
            ) {
                item(key = "people_placeholder_avatar") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(76.dp)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !state.isScanning, onClick = onScanClick)
                            .padding(vertical = 4.dp)
                            .testTag("gallery_people_placeholder_chip")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceMuted)
                                .border(
                                    width = 1.dp,
                                    color = colors.borderSubtle,
                                    shape = CircleShape
                                )
                        ) {
                            if (state.isScanning) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.5.dp,
                                    color = colors.accent,
                                    trackColor = colors.background,
                                    modifier = Modifier.size(26.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = "People",
                                    tint = colors.mutedText,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (state.isScanning) "Scanning" else "People",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = when {
                                state.isScanning && state.totalPhotos > 0 -> "${state.scannedPhotos}/${state.totalPhotos}"
                                state.isScanning -> "On-device"
                                else -> "0 found"
                            },
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                item(key = "people_status_card") {
                    val statusTitle = when {
                        state.isScanning -> "Scanning photos for faces..."
                        else -> "No faces found yet"
                    }
                    val statusSubtitle = when {
                        state.isScanning && state.totalPhotos > 0 ->
                            "${state.scannedPhotos} of ${state.totalPhotos} checked on-device"
                        state.isScanning ->
                            "Checking device photos privately"
                        state.hasCompletedScan && state.totalPhotos > 0 ->
                            "Checked ${state.totalPhotos} photos • Tap to rescan"
                        else ->
                            "Faces stay on-device • Tap to scan"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .widthIn(min = 248.dp, max = 320.dp)
                            .heightIn(min = 68.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.surfaceMuted.copy(alpha = 0.85f))
                            .border(
                                width = 1.dp,
                                color = colors.borderSubtle,
                                shape = RoundedCornerShape(18.dp)
                            )
                            .clickable(enabled = !state.isScanning, onClick = onScanClick)
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("gallery_people_status_message")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = statusTitle,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = statusSubtitle,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = colors.mutedText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!state.isScanning) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.accent.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("gallery_people_scan_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Scan for faces",
                                    tint = colors.accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Scan",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = colors.accent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PersonAvatarCircle(
    cropPath: String?,
    contentDescription: String,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val cropFile = remember(cropPath) {
        cropPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf {
            it.exists() && it.isFile && it.length() > 0L
        }
    }
    var loadFailed by remember(cropFile?.absolutePath, cropFile?.lastModified()) {
        mutableStateOf(false)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.surfaceMuted)
            .border(
                width = 1.dp,
                color = colors.borderSubtle,
                shape = CircleShape
            )
    ) {
        if (cropFile != null && !loadFailed) {
            AsyncImage(
                model = remember(context, cropFile.absolutePath, cropFile.lastModified()) {
                    ImageRequest.Builder(context)
                        .data(cropFile)
                        .crossfade(false)
                        .build()
                },
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { loadFailed = true },
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = contentDescription,
                tint = colors.mutedText,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

/**
 * Compact header bar shown when viewing all photos for a selected person.
 */
@Composable
fun SelectedPersonHeaderBar(
    person: PeoplePersonUi,
    onBack: () -> Unit,
    onRenameClick: () -> Unit,
    onManageClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("selected_person_header")
    ) {
        NeuCircleButton(
            onClick = onBack,
            contentDescription = "Back to Photos",
            size = 48.dp,
            modifier = Modifier.testTag("selected_person_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = null,
                tint = colors.text,
                modifier = Modifier.size(22.dp)
            )
        }
        PersonAvatarCircle(
            cropPath = person.coverThumbPath,
            contentDescription = person.displayName,
            size = 42.dp
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onRenameClick)
                .padding(vertical = 4.dp)
        ) {
            Text(
                text = person.displayName,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = if (person.hasCustomName) colors.text else colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (person.photoCount == 1) "1 photo" else "${person.photoCount} photos",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = colors.mutedText,
                maxLines = 1
            )
        }
        NeuPillButton(
            onClick = onManageClick,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("selected_person_manage_button")
        ) {
            Text(
                text = "Edit",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.text
            )
        }
    }
}

/**
 * Dialog shown when long-pressing a face avatar (or tapping Edit in Person view):
 * Rename, Merge with another person, Hide.
 */
@Composable
fun PersonActionsDialog(
    person: PeoplePersonUi,
    canMerge: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMerge: () -> Unit,
    onHide: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = person.displayName
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PersonActionRow(
                icon = Icons.Outlined.Edit,
                label = if (person.hasCustomName) "Rename" else "Add name",
                tint = colors.text,
                testTag = "person_action_rename",
                onClick = onRename
            )
            if (canMerge) {
                PersonActionRow(
                    icon = Icons.Outlined.MergeType,
                    label = "Merge with another person",
                    tint = colors.text,
                    testTag = "person_action_merge",
                    onClick = onMerge
                )
            }
            PersonActionRow(
                icon = Icons.Outlined.VisibilityOff,
                label = "Hide",
                tint = colors.errorTint,
                testTag = "person_action_hide",
                onClick = onHide
            )
            Spacer(Modifier.height(4.dp))
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text
                )
            }
        }
    }
}

@Composable
private fun PersonActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceMuted.copy(alpha = 0.65f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = tint,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun RenamePersonDialog(
    person: PeoplePersonUi,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    val colors = TeleVaultTheme.colors
    var draft by remember(person.id) { mutableStateOf(person.name.orEmpty()) }
    NeuDialog(
        onDismissRequest = onDismiss,
        title = if (person.hasCustomName) "Rename person" else "Add name"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            NeuTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = "Enter name",
                modifier = Modifier.testTag("rename_person_input")
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = { onSave(draft) },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("rename_person_save_button")
                ) {
                    Text(
                        text = "Save",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = colors.onAccent
                    )
                }
            }
        }
    }
}

@Composable
fun MergePersonPickerDialog(
    sourcePerson: PeoplePersonUi,
    candidates: List<PeoplePersonUi>,
    onDismiss: () -> Unit,
    onSelectTarget: (PeoplePersonUi) -> Unit
) {
    val colors = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Merge ${sourcePerson.displayName} into..."
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
            ) {
                items(
                    items = candidates,
                    key = { it.id }
                ) { target ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceMuted.copy(alpha = 0.65f))
                            .clickable { onSelectTarget(target) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("merge_target_${target.id}")
                    ) {
                        PersonAvatarCircle(
                            cropPath = target.coverThumbPath,
                            contentDescription = target.displayName,
                            size = 40.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = target.displayName,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${target.photoCount} photos",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.mutedText
                            )
                        }
                    }
                }
            }
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text
                )
            }
        }
    }
}

/**
 * Confirmation / quick action dialog shown inside a person's photos view for removing a wrong match.
 */
@Composable
fun NotThisPersonDialog(
    personName: String,
    onDismiss: () -> Unit,
    onConfirmNotThisPerson: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Not this person?"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Remove this photo from $personName. Future scans will not group this face with them again.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            PersonActionRow(
                icon = Icons.Outlined.PersonOff,
                label = "Not this person",
                tint = colors.errorTint,
                testTag = "confirm_not_this_person_button",
                onClick = onConfirmNotThisPerson
            )
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text
                )
            }
        }
    }
}
