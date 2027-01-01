package com.example.ui.theme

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Google Drive-inspired semantic folder colors tuned for contrast on every TeleVault theme
 * (Pure Black OLED, Midnight Dim, and Soft Light).
 */
enum class FolderColorOption(
    val id: String,
    val displayName: String,
    val darkThemeColor: Color,
    val lightThemeColor: Color
) {
    BLUE("blue", "Blue", Color(0xFF5B9DF9), Color(0xFF2979FF)),
    RED("red", "Red", Color(0xFFEA675E), Color(0xFFD93025)),
    ORANGE("orange", "Orange", Color(0xFFFA9D39), Color(0xFFE8710A)),
    YELLOW("yellow", "Yellow", Color(0xFFF6D245), Color(0xFFE5A500)),
    GREEN("green", "Green", Color(0xFF58C478), Color(0xFF1E8E3E)),
    TEAL("teal", "Teal", Color(0xFF40BFA8), Color(0xFF00897B)),
    CYAN("cyan", "Cyan", Color(0xFF56D5F4), Color(0xFF0097A7)),
    INDIGO("indigo", "Indigo", Color(0xFF8B95FC), Color(0xFF3949AB)),
    PURPLE("purple", "Purple", Color(0xFFC28BF9), Color(0xFF8E24AA)),
    PINK("pink", "Pink", Color(0xFFEF77AE), Color(0xFFD81B60)),
    BROWN("brown", "Brown", Color(0xFFBD9572), Color(0xFF795548)),
    GREY("grey", "Grey", Color(0xFFB4BCC6), Color(0xFF5F6368));

    fun resolve(isDarkTheme: Boolean): Color =
        if (isDarkTheme) darkThemeColor else lightThemeColor
}

object FolderColorPalette {
    val allOptions: List<FolderColorOption> = FolderColorOption.entries

    fun fromId(colorId: String?): FolderColorOption? {
        if (colorId.isNullOrBlank()) return null
        val normalized = colorId.trim().lowercase()
        return FolderColorOption.entries.firstOrNull { it.id == normalized }
    }

    fun normalizeId(colorId: String?): String? = fromId(colorId)?.id

    fun resolveIconColor(
        colorId: String?,
        defaultColor: Color,
        isDarkTheme: Boolean
    ): Color {
        val option = fromId(colorId) ?: return defaultColor
        return option.resolve(isDarkTheme)
    }

    fun resolveFolderIcon(
        colorId: String?,
        isSelected: Boolean = false,
        defaultVector: ImageVector = Icons.Outlined.Folder
    ): ImageVector = when {
        isSelected -> Icons.Default.CheckCircle
        fromId(colorId) != null -> Icons.Default.Folder
        else -> defaultVector
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderColorPickerSheet(
    folderName: String,
    currentColorId: String?,
    onSelectColor: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeColorId = remember(currentColorId) { FolderColorPalette.normalizeId(currentColorId) }
    val rows = remember { FolderColorPalette.allOptions.chunked(4) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
        modifier = Modifier.testTag("folder_color_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .align(Alignment.CenterHorizontally)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 22.dp)
        ) {
            Text(
                text = folderName,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(bottom = 18.dp)
                    .testTag("folder_color_sheet_title")
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                rows.forEach { rowOptions ->
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowOptions.forEach { option ->
                            val isSelected = activeColorId == option.id
                            val swatchColor = option.resolve(colors.isDark)
                            val checkTint = if (swatchColor.luminance() > 0.48f) {
                                Color(0xFF111214)
                            } else {
                                Color(0xFFFFFFFF)
                            }

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 2.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(54.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.RadioButton) {
                                            onSelectColor(option.id)
                                            onDismiss()
                                        }
                                        .semantics {
                                            contentDescription = if (isSelected) {
                                                "${option.displayName}, selected"
                                            } else {
                                                option.displayName
                                            }
                                        }
                                        .testTag("folder_color_option_${option.id}")
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(
                                                    width = 2.5.dp,
                                                    color = colors.text,
                                                    shape = CircleShape
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .padding(5.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = checkTint,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            NeuPillButton(
                onClick = {
                    onSelectColor(null)
                    onDismiss()
                },
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("folder_color_reset_button")
            ) {
                Text(
                    text = "Reset to default",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.text
                )
            }
        }
    }
}
