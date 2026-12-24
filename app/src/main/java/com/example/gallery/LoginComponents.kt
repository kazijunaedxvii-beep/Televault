package com.example.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.telegram.TelegramAuthState
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LocalNeumorphColors
import com.example.ui.theme.neumorphInset
import com.example.ui.theme.neumorphRaised

@Composable
fun LoginScaffold(
    currentStep: Int,
    title: String,
    showProgress: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalNeumorphColors.current
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(28.dp),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 28.dp, end = 28.dp, top = 72.dp, bottom = 44.dp)
        ) {
            // Top logo row: 44dp rounded-14dp blue tile (white chevron-down) + "TeleVault" 22sp bold
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .neumorphRaised(
                            cornerRadius = 12.dp,
                            fillColor = colors.button,
                            shadowOffset = 2.dp,
                            blurRadius = 4.dp
                        )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "TeleVault logo",
                        tint = colors.buttonText,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    text = "TeleVault",
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                    letterSpacing = (-0.4).sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (showProgress) {
                StepDots(currentStep = currentStep, totalSteps = 4)
            }

            Text(
                text = title,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                lineHeight = 40.sp,
                letterSpacing = (-0.6).sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            content()
        }
    }
}

@Composable
fun StepDots(
    currentStep: Int,
    totalSteps: Int = 4,
    modifier: Modifier = Modifier
) {
    val colors = LocalNeumorphColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.semantics {
            contentDescription = "Step ${currentStep + 1} of $totalSteps"
        }
    ) {
        repeat(totalSteps) { index ->
            val isActive = index == currentStep
            val dotWidth by animateDpAsState(
                targetValue = if (isActive) 28.dp else 8.dp,
                animationSpec = tween(durationMillis = 200),
                label = "step_dot_width"
            )
            Box(
                modifier = Modifier
                    .height(8.dp)
                    .width(dotWidth)
                    .then(
                        if (isActive) {
                            Modifier
                                .clip(CircleShape)
                                .background(colors.button)
                        } else {
                            Modifier.neumorphInset(
                                cornerRadius = 4.dp,
                                fillColor = colors.bg,
                                shadowOffset = 2.dp,
                                blurRadius = 4.dp,
                                isCircle = true
                            )
                        }
                    )
            )
        }
    }
}

@Composable
fun NeumorphField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    inputTestTag: String? = null,
    errorText: String? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val colors = LocalNeumorphColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .neumorphInset(
                    cornerRadius = 20.dp,
                    fillColor = colors.bg,
                    shadowOffset = 3.dp,
                    blurRadius = 7.dp
                )
                .padding(start = 20.dp, end = if (trailingIcon != null) 8.dp else 20.dp)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(14.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = hint,
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 16.sp,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 16.sp,
                        color = colors.text
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    visualTransformation = visualTransformation,
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (inputTestTag != null) Modifier.testTag(inputTestTag) else Modifier)
                )
            }
            if (trailingIcon != null) {
                trailingIcon()
            }
        }
        FieldErrorLine(errorText = errorText)
    }
}

@Composable
fun OtpBoxes(
    code: String,
    onCodeChange: (String) -> Unit,
    length: Int,
    modifier: Modifier = Modifier,
    errorText: String? = null,
    inputTestTag: String = "auth_code_input",
    onDone: () -> Unit = {}
) {
    val safeLength = length.coerceAtLeast(1)
    val colors = LocalNeumorphColors.current
    var isFocused by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Hidden input spanning the entire OTP box row for seamless typing, backspace, auto-advance, and paste
            BasicTextField(
                value = code,
                onValueChange = { raw ->
                    val digitsOnly = raw.filter { it.isDigit() }.take(safeLength)
                    onCodeChange(digitsOnly)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .onFocusChanged { isFocused = it.isFocused }
                    .semantics {
                        contentDescription = "Verification code, ${code.length} of $safeLength digits entered"
                    }
                    .testTag(inputTestTag),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(if (safeLength >= 6) 8.dp else 12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            repeat(safeLength) { index ->
                                val char = code.getOrNull(index)
                                val isCurrentSlot = isFocused && (
                                    index == code.length || (code.length == safeLength && index == safeLength - 1)
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(64.dp)
                                        .neumorphInset(
                                            cornerRadius = 12.dp,
                                            fillColor = colors.bg,
                                            shadowOffset = 3.dp,
                                            blurRadius = 7.dp
                                        )
                                        .testTag("${inputTestTag}_box_$index")
                                ) {
                                    if (char != null) {
                                        Text(
                                            text = char.toString(),
                                            fontFamily = InterFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = if (safeLength > 6) 20.sp else 24.sp,
                                            color = colors.text,
                                            maxLines = 1
                                        )
                                    } else if (isCurrentSlot) {
                                        Box(
                                            modifier = Modifier
                                                .width(2.dp)
                                                .height(22.dp)
                                                .clip(CircleShape)
                                                .background(colors.accent)
                                        )
                                    }
                                }
                            }
                        }
                        Box(modifier = Modifier.alpha(0f)) {
                            innerTextField()
                        }
                    }
                }
            )
        }
        FieldErrorLine(errorText = errorText)
    }
}

@Composable
fun NeumorphButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false
) {
    val colors = LocalNeumorphColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && !isLoading && isPressed) 0.98f else 1f,
        animationSpec = tween(durationMillis = 100),
        label = "neumorph_button_scale"
    )
    val visualAlpha = if (enabled || isLoading) 1f else 0.55f

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .defaultMinSize(minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = visualAlpha
            }
            .neumorphRaised(
                cornerRadius = 30.dp,
                fillColor = colors.button,
                shadowOffset = 3.dp,
                blurRadius = 7.dp,
                isCircle = true
            )
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled && !isLoading,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = colors.buttonText,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(22.dp)
            )
        } else {
            Text(
                text = label,
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
                color = colors.buttonText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FieldErrorLine(errorText: String?) {
    val colors = LocalNeumorphColors.current
    AnimatedVisibility(
        visible = !errorText.isNullOrBlank(),
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(150))
    ) {
        Text(
            text = errorText.orEmpty(),
            fontFamily = InterFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = colors.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = 16.dp, top = 8.dp)
                .testTag("auth_error_text")
        )
    }
}

/**
 * Condenses TDLib / validation messages into short, one-line error labels strictly for display.
 * Does not alter underlying auth validation or TDLib state logic.
 */
fun shortenAuthError(raw: String?, authState: TelegramAuthState): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val lower = trimmed.lowercase()
    return when {
        "expired" in lower -> "Code expired"
        "phone_code_invalid" in lower || ("code" in lower && ("invalid" in lower || "wrong" in lower || "incorrect" in lower)) ->
            "Wrong code"
        "password" in lower && ("invalid" in lower || "wrong" in lower || "incorrect" in lower || "hash" in lower) ->
            "Wrong password"
        "phone_number_invalid" in lower || ("phone" in lower && ("invalid" in lower || "wrong" in lower)) ->
            "Invalid phone"
        "api hash" in lower || "api_hash" in lower -> "Invalid API Hash"
        "api id" in lower || "api_id" in lower -> "Invalid API ID"
        "flood" in lower || "too many" in lower -> "Too many attempts"
        "network" in lower || "timeout" in lower || "connection" in lower -> "Connection error"
        trimmed.length <= 28 -> trimmed
        authState is TelegramAuthState.WaitApiCredentials -> "Invalid API keys"
        authState is TelegramAuthState.WaitPhoneNumber -> "Invalid phone"
        authState is TelegramAuthState.WaitCode -> "Wrong code"
        authState is TelegramAuthState.WaitPassword -> "Wrong password"
        else -> trimmed.substringBefore('.').substringBefore(',').take(28).trim()
    }
}
