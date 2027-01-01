package com.example.gallery

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuInteractive
import com.example.ui.theme.neuPressed
import com.example.ui.theme.rememberTeleVaultRipple

@Composable
fun VaultScreenTopBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "",
    subtitle: String? = null,
    trailingContent: @Composable RowScope.() -> Unit = {}
) {
    val palette = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(palette.background)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        NeuCircleButton(
            onClick = onBack,
            contentDescription = "Back",
            size = 48.dp,
            modifier = Modifier.testTag("vault_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = null,
                tint = palette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailingContent()
    }
}

@Composable
fun VaultPinDots(
    filledCount: Int,
    modifier: Modifier = Modifier,
    totalDots: Int = 6,
    isError: Boolean = false
) {
    val palette = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .semantics {
                contentDescription = "$filledCount of $totalDots digits entered"
            }
            .testTag("vault_pin_dots")
    ) {
        for (idx in 0 until totalDots) {
            val isFilled = idx < filledCount
            val targetColor = when {
                isError -> palette.errorTint
                isFilled -> palette.accent
                else -> palette.surfaceMuted
            }
            val dotColor by animateColorAsState(
                targetValue = targetColor,
                animationSpec = tween(if (animationsEnabled) 120 else 0),
                label = "vault_dot_$idx"
            )
            val borderMod = if (!isFilled && palette.borderSubtle.alpha > 0f) {
                Modifier.border(width = 1.dp, color = palette.borderSubtle, shape = CircleShape)
            } else {
                Modifier
            }
            val surfaceMod = if (isFilled || isError) {
                Modifier
                    .clip(CircleShape)
                    .background(dotColor)
            } else {
                Modifier
                    .neuPressed(
                        shape = CircleShape,
                        fillColor = dotColor,
                        shadowOffset = TeleVaultTheme.Shadows.TilePressedOffset,
                        blurRadius = TeleVaultTheme.Shadows.TilePressedBlur
                    )
                    .then(borderMod)
            }
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .then(surfaceMod)
            )
        }
    }
}

@Composable
fun NeumorphicVaultKeypad(
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier,
    showFingerprintButton: Boolean = false,
    onFingerprintClick: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 360.dp)
    ) {
        val rowSpacing = if (maxWidth < 320.dp) 10.dp else 14.dp
        val keyHeight = if (maxWidth < 320.dp) 52.dp else 60.dp

        Column(
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
            modifier = Modifier.fillMaxWidth()
        ) {
            val digitRows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9")
            )
            digitRows.forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    row.forEach { digit ->
                        VaultKeypadButton(
                            onClick = { onDigit(digit) },
                            enabled = enabled,
                            keyHeight = keyHeight,
                            contentDescription = "Digit $digit",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("vault_key_$digit")
                        ) { tint ->
                            Text(
                                text = digit,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 24.sp,
                                color = tint
                            )
                        }
                    }
                }
            }

            // Bottom row: Fingerprint (or blank spacer), 0, Backspace
            Row(
                horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (showFingerprintButton && onFingerprintClick != null) {
                    val palette = TeleVaultTheme.colors
                    VaultKeypadButton(
                        onClick = onFingerprintClick,
                        enabled = enabled,
                        keyHeight = keyHeight,
                        contentDescription = "Unlock with fingerprint",
                        modifier = Modifier
                            .weight(1f)
                            .testTag("vault_fingerprint_key")
                    ) { _ ->
                        Icon(
                            imageVector = Icons.Default.Fingerprint,
                            contentDescription = null,
                            tint = if (enabled) palette.accent else palette.mutedText.copy(alpha = 0.45f),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                } else {
                    Spacer(
                        modifier = Modifier
                            .weight(1f)
                            .height(keyHeight)
                    )
                }

                VaultKeypadButton(
                    onClick = { onDigit("0") },
                    enabled = enabled,
                    keyHeight = keyHeight,
                    contentDescription = "Digit 0",
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_key_0")
                ) { tint ->
                    Text(
                        text = "0",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                        color = tint
                    )
                }

                VaultKeypadButton(
                    onClick = onBackspace,
                    enabled = enabled,
                    keyHeight = keyHeight,
                    contentDescription = "Delete last digit",
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_backspace_key")
                ) { tint ->
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Backspace,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultKeypadButton(
    onClick: () -> Unit,
    enabled: Boolean,
    keyHeight: Dp,
    contentDescription: String,
    modifier: Modifier = Modifier,
    content: @Composable (tint: androidx.compose.ui.graphics.Color) -> Unit
) {
    val palette = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val shape = remember { RoundedCornerShape(22.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val ripple = rememberTeleVaultRipple(bounded = true)
    val scale by animateFloatAsState(
        targetValue = if (enabled && isPressed && animationsEnabled) 0.96f else 1f,
        animationSpec = tween(if (animationsEnabled) 90 else 0, easing = TeleVaultMotion.DefaultEasing),
        label = "vault_keypad_scale"
    )
    val tint = if (enabled) palette.text else palette.mutedText.copy(alpha = 0.45f)
    val borderMod = if (palette.borderSubtle.alpha > 0f) {
        Modifier.border(width = 1.dp, color = palette.borderSubtle, shape = shape)
    } else {
        Modifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .height(keyHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .neuInteractive(
                shape = shape,
                isPressed = enabled && isPressed,
                fillColor = palette.cardColor,
                pressedFillColor = palette.surfaceMuted,
                raisedOffset = TeleVaultTheme.Shadows.RaisedOffset,
                raisedBlur = TeleVaultTheme.Shadows.RaisedBlur,
                pressedOffset = TeleVaultTheme.Shadows.PressedOffset,
                pressedBlur = TeleVaultTheme.Shadows.PressedBlur
            )
            .then(borderMod)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .semantics {
                this.contentDescription = contentDescription
            }
    ) {
        content(tint)
    }
}
