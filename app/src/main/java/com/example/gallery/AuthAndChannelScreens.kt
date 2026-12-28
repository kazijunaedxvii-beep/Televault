package com.example.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.VerificationCodeValidator
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LocalNeumorphColors
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import com.example.ui.theme.ThemePreference
import com.example.ui.theme.neuPressed

@Composable
fun TelegramAuthScreen(
    authState: TelegramAuthState,
    isBusy: Boolean,
    formError: String?,
    onSaveApiCredentials: (String, String) -> Unit,
    onSubmitPhone: (String) -> Unit,
    onSubmitCode: (String) -> Unit,
    onResendCode: () -> Unit,
    onSubmitPassword: (String) -> Unit
) {
    val stepIndex = when (authState) {
        is TelegramAuthState.WaitApiCredentials -> 0
        is TelegramAuthState.WaitPhoneNumber -> 1
        is TelegramAuthState.WaitCode -> 2
        is TelegramAuthState.WaitPassword -> 3
        else -> 0
    }
    val stepTitle = when (authState) {
        is TelegramAuthState.WaitApiCredentials -> "API keys"
        is TelegramAuthState.WaitPhoneNumber -> "Phone"
        is TelegramAuthState.WaitCode -> "Code"
        is TelegramAuthState.WaitPassword -> "Password"
        else -> "TeleVault"
    }
    val rawError = formError ?: when (authState) {
        is TelegramAuthState.WaitPhoneNumber -> authState.errorMessage
        is TelegramAuthState.WaitCode -> authState.errorMessage
        is TelegramAuthState.WaitPassword -> authState.errorMessage
        else -> null
    }
    val displayError = shortenAuthError(rawError, authState)
    val isAuthStep = authState is TelegramAuthState.WaitApiCredentials ||
        authState is TelegramAuthState.WaitPhoneNumber ||
        authState is TelegramAuthState.WaitCode ||
        authState is TelegramAuthState.WaitPassword

    val colors = LocalNeumorphColors.current

    val animationsEnabled = LocalAnimationsEnabled.current
    LoginScaffold(
        currentStep = stepIndex,
        title = stepTitle,
        showProgress = isAuthStep
    ) {
        AnimatedContent(
            targetState = authState::class,
            transitionSpec = {
                if (!animationsEnabled) {
                    (fadeIn(tween(0)) togetherWith fadeOut(tween(0)))
                } else {
                    val enter = fadeIn(tween(TeleVaultMotion.FolderFadeMs, easing = TeleVaultMotion.DefaultEasing)) +
                        slideInHorizontally(tween(TeleVaultMotion.ItemEnterMs, easing = TeleVaultMotion.DefaultEasing)) { it / 5 }
                    val exit = fadeOut(tween(TeleVaultMotion.MenuCloseMs, easing = TeleVaultMotion.DefaultEasing)) +
                        slideOutHorizontally(tween(TeleVaultMotion.MenuCloseMs, easing = TeleVaultMotion.DefaultEasing)) { -it / 5 }
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                }
            },
            label = "auth_step_transition"
        ) { targetClass ->
            Column(
                verticalArrangement = Arrangement.spacedBy(28.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                when (targetClass) {
                    TelegramAuthState.WaitApiCredentials::class -> {
                        var apiIdInput by rememberSaveable { mutableStateOf("") }
                        var apiHashInput by rememberSaveable { mutableStateOf("") }
                        val lowerErr = rawError?.lowercase().orEmpty()
                        val idErr = if ("api id" in lowerErr || "api_id" in lowerErr) displayError else null
                        val hashErr = if (idErr == null) displayError else null

                        NeumorphField(
                            value = apiIdInput,
                            onValueChange = { apiIdInput = it.filter { ch -> ch.isDigit() } },
                            hint = "API ID",
                            leadingIcon = Icons.Default.Key,
                            inputTestTag = "api_id_input",
                            errorText = idErr,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Next
                            )
                        )
                        NeumorphField(
                            value = apiHashInput,
                            onValueChange = { apiHashInput = it },
                            hint = "API Hash",
                            leadingIcon = Icons.Default.Lock,
                            inputTestTag = "api_hash_input",
                            errorText = hashErr,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (apiIdInput.isNotBlank() && apiHashInput.isNotBlank()) {
                                        onSaveApiCredentials(apiIdInput, apiHashInput)
                                    }
                                }
                            )
                        )
                        NeumorphButton(
                            label = "Continue",
                            onClick = { onSaveApiCredentials(apiIdInput, apiHashInput) },
                            enabled = apiIdInput.isNotBlank() && apiHashInput.isNotBlank(),
                            isLoading = isBusy,
                            modifier = Modifier.testTag("save_api_credentials_button")
                        )
                    }

                    TelegramAuthState.WaitPhoneNumber::class -> {
                        var phone by rememberSaveable { mutableStateOf("") }

                        NeumorphField(
                            value = phone,
                            onValueChange = { phone = it },
                            hint = "+1 555 123 4567",
                            leadingIcon = Icons.Default.Phone,
                            inputTestTag = "phone_number_input",
                            errorText = displayError,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Phone,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (!isBusy && phone.isNotBlank()) {
                                        onSubmitPhone(phone)
                                    }
                                }
                            )
                        )
                        NeumorphButton(
                            label = "Send code",
                            onClick = { onSubmitPhone(phone) },
                            enabled = !isBusy && phone.isNotBlank(),
                            isLoading = isBusy,
                            modifier = Modifier.testTag("submit_phone_button")
                        )
                    }

                    TelegramAuthState.WaitCode::class -> {
                        val waitCodeState = authState as? TelegramAuthState.WaitCode
                        val expectedLength = waitCodeState?.codeLength?.takeIf { it > 0 }
                        val isNumericOnly = waitCodeState?.isNumericOnly ?: true
                        val deliveryType = waitCodeState?.deliveryType.orEmpty().ifBlank { "Telegram" }
                        var code by rememberSaveable { mutableStateOf("") }
                        var lastDeliveryType by remember { mutableStateOf(waitCodeState?.deliveryType) }

                        LaunchedEffect(waitCodeState?.deliveryType, expectedLength, isNumericOnly) {
                            if (waitCodeState?.deliveryType != lastDeliveryType) {
                                lastDeliveryType = waitCodeState?.deliveryType
                                code = ""
                            } else {
                                val sanitized = VerificationCodeValidator.filterForInput(code, waitCodeState)
                                if (sanitized != code) {
                                    code = sanitized
                                }
                            }
                        }

                        val canSubmitCode = !isBusy && VerificationCodeValidator.isComplete(code, waitCodeState)
                        val helperSubtitle = if (expectedLength != null) {
                            "Enter the $expectedLength-digit code ($deliveryType)"
                        } else {
                            "Enter the verification code ($deliveryType)"
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = helperSubtitle,
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 14.sp,
                                color = colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .padding(start = 4.dp)
                                    .testTag("auth_code_hint")
                            )
                            if (expectedLength != null && expectedLength in 1..8 && isNumericOnly) {
                                OtpBoxes(
                                    code = code,
                                    onCodeChange = { raw ->
                                        code = VerificationCodeValidator.filterForInput(raw, waitCodeState)
                                    },
                                    length = expectedLength,
                                    errorText = displayError,
                                    inputTestTag = "auth_code_input",
                                    onDone = {
                                        if (canSubmitCode) {
                                            onSubmitCode(code.trim())
                                        }
                                    }
                                )
                            } else {
                                NeumorphField(
                                    value = code,
                                    onValueChange = { raw ->
                                        code = VerificationCodeValidator.filterForInput(raw, waitCodeState)
                                    },
                                    hint = if (expectedLength != null) {
                                        "$expectedLength-digit code"
                                    } else {
                                        "Verification code"
                                    },
                                    leadingIcon = Icons.Default.Key,
                                    inputTestTag = "auth_code_input",
                                    errorText = displayError,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = if (isNumericOnly) KeyboardType.NumberPassword else KeyboardType.Text,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            if (canSubmitCode) {
                                                onSubmitCode(code.trim())
                                            }
                                        }
                                    )
                                )
                            }
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .heightIn(min = 48.dp)
                                .widthIn(min = 88.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    enabled = !isBusy,
                                    role = Role.Button,
                                    onClick = onResendCode
                                )
                                .padding(horizontal = 16.dp)
                                .testTag("resend_code_button")
                        ) {
                            Text(
                                text = "Resend",
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                color = colors.accent
                            )
                        }
                        NeumorphButton(
                            label = "Verify",
                            onClick = { onSubmitCode(code.trim()) },
                            enabled = canSubmitCode,
                            isLoading = isBusy,
                            modifier = Modifier.testTag("submit_code_button")
                        )
                    }

                    TelegramAuthState.WaitPassword::class -> {
                        var password by remember { mutableStateOf("") }
                        var showPassword by remember { mutableStateOf(false) }
                        val hint = (authState as? TelegramAuthState.WaitPassword)?.passwordHint.orEmpty()

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            NeumorphField(
                                value = password,
                                onValueChange = { password = it },
                                hint = "Password",
                                leadingIcon = Icons.Default.Lock,
                                inputTestTag = "two_fa_password_input",
                                errorText = displayError,
                                visualTransformation = if (showPassword) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!isBusy && password.isNotEmpty()) {
                                            onSubmitPassword(password)
                                        }
                                    }
                                ),
                                trailingIcon = {
                                    IconButton(
                                        onClick = { showPassword = !showPassword },
                                        modifier = Modifier.testTag("toggle_password_visibility_button")
                                    ) {
                                        Icon(
                                            imageVector = if (showPassword) {
                                                Icons.Default.VisibilityOff
                                            } else {
                                                Icons.Default.Visibility
                                            },
                                            contentDescription = if (showPassword) {
                                                "Hide password"
                                            } else {
                                                "Show password"
                                            },
                                            tint = colors.muted,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            )
                            if (hint.isNotBlank()) {
                                Text(
                                    text = hint,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 13.sp,
                                    color = colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 16.dp)
                                )
                            }
                        }
                        NeumorphButton(
                            label = "Unlock",
                            onClick = { onSubmitPassword(password) },
                            enabled = !isBusy && password.isNotEmpty(),
                            isLoading = isBusy,
                            modifier = Modifier.testTag("submit_password_button")
                        )
                    }

                    else -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.accent,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChannelSetupScreen(
    channels: List<TelegramChannelInfo>,
    isLoading: Boolean,
    canCancel: Boolean,
    onRefresh: () -> Unit,
    onSelectChannel: (Long) -> Unit,
    onCreateChannel: (String) -> Unit,
    onDisconnect: () -> Unit,
    onCancel: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    var showCreateDialog by remember { mutableStateOf(false) }
    BackHandler(enabled = canCancel) {
        onCancel()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Select Storage Channel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Pick a private channel you own or create a new one for TeleVault.",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.mutedText
                )
            }
            Spacer(Modifier.width(8.dp))
            if (canCancel) {
                NeuCircleButton(
                    onClick = onCancel,
                    contentDescription = "Close",
                    size = 48.dp
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = null,
                        tint = palette.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                NeuPillButton(
                    onClick = onDisconnect,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("channel_setup_disconnect_button")
                ) {
                    Text(
                        text = "Sign Out",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.errorTint
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuPillButton(
                onClick = { showCreateDialog = true },
                isAccent = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("create_private_channel_button")
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "New Private Channel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.onAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            NeuPillButton(
                onClick = onRefresh,
                enabled = !isLoading,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier.testTag("refresh_channels_button")
            ) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "Refresh channels",
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Refresh",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.text
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (isLoading && channels.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = palette.accent)
            }
        } else if (channels.isEmpty()) {
            EmptyCloudState(
                title = "No Channels Found Yet",
                subtitle = "Tap 'New Private Channel' above to create a dedicated private Telegram channel for your personal cloud.",
                actionLabel = "Create TeleVault Channel",
                onAction = { showCreateDialog = true }
            )
        } else {
            val channelSession = rememberEntranceSession("channel_setup_list")
            LazyColumn(
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(channels, key = { _, it -> it.chatId }) { idx, channel ->
                    val authorized = channel.permissions.isFullyAuthorized
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "ch_${channel.chatId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = channelSession
                        )
                    } else Modifier
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        onClick = if (authorized && !isLoading) {
                            { onSelectChannel(channel.chatId) }
                        } else null,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .testTag("channel_card_${channel.chatId}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = Icons.Default.Cloud,
                                    contentDescription = null,
                                    tint = if (authorized) palette.accent else palette.mutedText
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = channel.title,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .neuPressed(
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = if (channel.isPrivate) "Private" else "Public",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = palette.mutedText
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (authorized) Icons.Default.VerifiedUser else Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = if (authorized) palette.accent else palette.errorTint,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = channel.permissions.statusLabel,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (authorized) palette.accent else palette.errorTint
                                    )
                                }
                                Text(
                                    text = "ID: ${channel.chatId}",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = palette.mutedText
                                )
                            }
                            if (authorized) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Select channel",
                                    tint = palette.accent
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var title by remember { mutableStateOf("TeleVault Cloud") }
        NeuDialog(
            onDismissRequest = { showCreateDialog = false },
            title = "Create Private Cloud Channel"
        ) {
            Text(
                text = "This creates a private Telegram channel visible only to your account. All uploads are stored here at original quality.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(12.dp))
            NeuTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = "Channel Name",
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("new_channel_name_input")
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showCreateDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        if (title.isNotBlank()) {
                            onCreateChannel(title.trim())
                            showCreateDialog = false
                        }
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("confirm_create_channel_button")
                ) {
                    Text(
                        text = "Create",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccent
                    )
                }
            }
        }
    }
}

@Composable
fun BeginnerSetupGuideDialog(onDismiss: () -> Unit) {
    val palette = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Beginner Setup Guide"
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.verticalScroll(rememberScrollState())
        ) {
            Text(
                text = "1. Get free Telegram API Keys",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = palette.text
            )
            Text(
                text = "Open my.telegram.org in a browser, log in with your phone number, choose 'API development tools', create an app, and copy the numeric 'App api_id' and 'App api_hash'.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )
            Text(
                text = "2. Log in with your Telegram Account",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = palette.text
            )
            Text(
                text = "Enter your phone number (with + country code), the verification code Telegram sends you, and your 2FA password if enabled. Your session is encrypted locally with Android Keystore.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )
            Text(
                text = "3. Pick or Create a Private Channel",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = palette.text
            )
            Text(
                text = "TeleVault uploads original files (no compression) into one private channel. Each file carries a compact metadata tag so if you ever reinstall the app, 'Restore Index' rebuilds your folders and albums automatically.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(6.dp))
            NeuPillButton(
                onClick = onDismiss,
                isAccent = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Got It",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.onAccent
                )
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFE6EBF2)
@Composable
fun TelegramAuthScreenLightPreview() {
    TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
        TelegramAuthScreen(
            authState = TelegramAuthState.WaitPhoneNumber(),
            isBusy = false,
            formError = null,
            onSaveApiCredentials = { _, _ -> },
            onSubmitPhone = {},
            onSubmitCode = {},
            onResendCode = {},
            onSubmitPassword = {}
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF1C1F26)
@Composable
fun TelegramAuthScreenDarkPreview() {
    TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
        TelegramAuthScreen(
            authState = TelegramAuthState.WaitCode(phoneNumber = "+15551234567", codeLength = 5),
            isBusy = false,
            formError = "Wrong code",
            onSaveApiCredentials = { _, _ -> },
            onSubmitPhone = {},
            onSubmitCode = {},
            onResendCode = {},
            onSubmitPassword = {}
        )
    }
}
