package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.gallery.TelegramAuthScreen
import com.example.storage.StorageRepository
import com.example.telegram.ChannelPermissionStatus
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibAuthCodeParser
import com.example.telegram.TdLibFileStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthManager
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.telegram.VerificationCodeValidator
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultTheme
import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DynamicAuthCodeVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FutureLengthCodeType(
        @JvmField val length: Int
    ) : TdApi.AuthenticationCodeType() {
        override fun getConstructor(): Int = -1
    }

    private class FutureVariableCodeType : TdApi.AuthenticationCodeType() {
        override fun getConstructor(): Int = -2
    }

    @Test
    fun tdLibAuthCodeParser_readsExactCodeLengthFromAllTdLibTypesAndFutureSubclasses() {
        val fiveDigitApp = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeTelegramMessage(5), null, 60)
            )
        )
        assertEquals(5, fiveDigitApp.codeLength)
        assertEquals("Telegram app message", fiveDigitApp.deliveryType)
        assertTrue(fiveDigitApp.isNumericOnly)

        val sixDigitSms = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeSms(6), null, 60)
            )
        )
        assertEquals(6, sixDigitSms.codeLength)
        assertEquals("SMS", sixDigitSms.deliveryType)

        val sixDigitCall = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeCall(6), null, 60)
            )
        )
        assertEquals(6, sixDigitCall.codeLength)
        assertEquals("Phone call", sixDigitCall.deliveryType)

        val sixDigitFragment = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeFragment("https://fragment.com", 6), null, 60)
            )
        )
        assertEquals(6, sixDigitFragment.codeLength)
        assertEquals("Fragment", sixDigitFragment.deliveryType)

        val sixDigitFirebase = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeFirebaseAndroid(null, 6), null, 60)
            )
        )
        assertEquals(6, sixDigitFirebase.codeLength)

        val sixDigitMissedCall = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeMissedCall("+1555", 6), null, 60)
            )
        )
        assertEquals(6, sixDigitMissedCall.codeLength)

        val flashCall = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeFlashCall("***123"), null, 60)
            )
        )
        assertNull(flashCall.codeLength)
        assertTrue(flashCall.isNumericOnly)

        val smsWord = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", TdApi.AuthenticationCodeTypeSmsWord("T"), null, 60)
            )
        )
        assertNull(smsWord.codeLength)
        assertFalse(smsWord.isNumericOnly)

        val futureFixed = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", FutureLengthCodeType(7), null, 60)
            )
        )
        assertEquals(7, futureFixed.codeLength)

        val futureVariable = TdLibAuthCodeParser.parseWaitCode(
            TdApi.AuthorizationStateWaitCode(
                TdApi.AuthenticationCodeInfo("+15551234567", FutureVariableCodeType(), null, 60)
            )
        )
        assertNull(futureVariable.codeLength)
    }

    @Test
    fun verificationCodeValidator_acceptsExactRequiredLengthOnly() {
        val wait5 = TelegramAuthState.WaitCode(phoneNumber = "+15551234567", codeLength = 5)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("12345", wait5).isSuccess)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("1234", wait5).isFailure)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("123456", wait5).isFailure)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("12a45", wait5).isFailure)
        assertEquals("12345", VerificationCodeValidator.filterForInput("12a3456", wait5))

        val wait6 = TelegramAuthState.WaitCode(phoneNumber = "+15551234567", codeLength = 6)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("123456", wait6).isSuccess)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("12345", wait6).isFailure)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("1234567", wait6).isFailure)
        assertEquals("123456", VerificationCodeValidator.filterForInput("12345678", wait6))

        val waitFlexible = TelegramAuthState.WaitCode(phoneNumber = "+15551234567", codeLength = null)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("12345", waitFlexible).isSuccess)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("123456", waitFlexible).isSuccess)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("12345678", waitFlexible).isSuccess)
        assertTrue(VerificationCodeValidator.normalizeAndValidate("", waitFlexible).isFailure)
    }

    @Test
    fun authManager_submitVerificationCode_adaptsDynamicallyOnAuthStateUpdates() = runBlocking {
        val gateway = FakeDynamicAuthGateway()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val manager = TelegramAuthManager(
            tdLibGateway = gateway,
            cryptoManager = KeystoreCryptoManager(context),
            settingsRepository = AppSettingsRepository(context),
            storageRepositoryLazy = Lazy { throw UnsupportedOperationException("Not used in test") }
        )

        // 5-digit flow
        gateway.emitAuthState(TelegramAuthState.WaitCode("+15551234567", codeLength = 5, deliveryType = "Telegram app message"))
        assertTrue(manager.submitVerificationCode("1234").isFailure)
        assertTrue(manager.submitVerificationCode("123456").isFailure)
        assertTrue(manager.submitVerificationCode("54321").isSuccess)
        assertEquals(listOf("54321"), gateway.submittedCodes)

        // Resend switched to 6-digit SMS
        gateway.emitAuthState(TelegramAuthState.WaitCode("+15551234567", codeLength = 6, deliveryType = "SMS"))
        assertTrue(manager.submitVerificationCode("54321").isFailure)
        assertTrue(manager.submitVerificationCode("6543217").isFailure)
        assertTrue(manager.submitVerificationCode("654321").isSuccess)
        assertEquals(listOf("54321", "654321"), gateway.submittedCodes)
    }

    @Test
    fun telegramAuthScreen_rendersFiveOrSixOtpBoxesAndSwitchesDynamically() {
        var authState by mutableStateOf<TelegramAuthState>(
            TelegramAuthState.WaitCode(
                phoneNumber = "+15551234567",
                codeLength = 5,
                deliveryType = "Telegram app message"
            )
        )
        val submitted = mutableListOf<String>()

        composeRule.setContent {
            TeleVaultTheme {
                CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                    TelegramAuthScreen(
                        authState = authState,
                        isBusy = false,
                        formError = null,
                        onSaveApiCredentials = { _, _ -> },
                        onSubmitPhone = {},
                        onSubmitCode = { submitted.add(it) },
                        onResendCode = {},
                        onSubmitPassword = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 5-digit mode renders exactly 5 boxes (0..4)
        for (i in 0 until 5) {
            composeRule.onNodeWithTag("auth_code_input_box_$i", useUnmergedTree = true).assertIsDisplayed()
        }
        assertEquals(0, composeRule.onAllNodesWithTag("auth_code_input_box_5", useUnmergedTree = true).fetchSemanticsNodes().size)

        // Typing 4 digits does NOT allow submission; typing 6th digit truncates to 5 and submits "12345"
        composeRule.onNodeWithTag("auth_code_input").performTextInput("1234")
        composeRule.onNodeWithTag("submit_code_button").performScrollTo().performClick()
        assertTrue(submitted.isEmpty())

        composeRule.onNodeWithTag("auth_code_input").performTextReplacement("123456")
        composeRule.onNodeWithTag("submit_code_button").performScrollTo().performClick()
        assertEquals(listOf("12345"), submitted)

        // Dynamically switch TDLib WaitCode response to 6-digit SMS
        authState = TelegramAuthState.WaitCode(
            phoneNumber = "+15551234567",
            codeLength = 6,
            deliveryType = "SMS"
        )
        composeRule.waitForIdle()

        for (i in 0 until 6) {
            composeRule.onNodeWithTag("auth_code_input_box_$i", useUnmergedTree = true).assertIsDisplayed()
        }
        assertEquals(0, composeRule.onAllNodesWithTag("auth_code_input_box_6", useUnmergedTree = true).fetchSemanticsNodes().size)

        // 5 digits must NOT submit when 6 are expected
        composeRule.onNodeWithTag("auth_code_input").performTextReplacement("98765")
        composeRule.onNodeWithTag("submit_code_button").performScrollTo().performClick()
        assertEquals(listOf("12345"), submitted)

        // Exactly 6 digits submits cleanly, extra 7th digit is ignored
        composeRule.onNodeWithTag("auth_code_input").performTextReplacement("9876543")
        composeRule.onNodeWithTag("submit_code_button").performScrollTo().performClick()
        assertEquals(listOf("12345", "987654"), submitted)

        // Dynamic fallback when TDLib returns no fixed numeric length (future/FlashCall)
        authState = TelegramAuthState.WaitCode(
            phoneNumber = "+15551234567",
            codeLength = null,
            deliveryType = "Flash call",
            isNumericOnly = true
        )
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("auth_code_input_box_0", useUnmergedTree = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("auth_code_input").performTextReplacement("77889900")
        composeRule.onNodeWithTag("submit_code_button").performScrollTo().performClick()
        assertEquals(listOf("12345", "987654", "77889900"), submitted)
    }

    private class FakeDynamicAuthGateway : TdLibGateway {
        private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Uninitialized)
        override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

        private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
        override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

        private val _updates = MutableSharedFlow<TdLibUpdateEvent>()
        override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

        val submittedCodes = mutableListOf<String>()

        fun emitAuthState(state: TelegramAuthState) {
            _authState.value = state
        }

        override fun initialize(credentials: TelegramApiCredentials) = Unit
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> {
            submittedCodes.add(code)
            return Result.success(Unit)
        }
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun resolveProfilePhotoPath(selectedChannelId: Long?): String? = null
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> = Result.success(Unit)
        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> = Result.success(Unit)
        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> = Result.success(emptyList())
        override suspend fun getMessage(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> = Result.success(null)
        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> = Result.success("")
        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun downloadFileRange(fileId: Int, priority: Int, offset: Long, limit: Long): Result<TdLibFileStatus?> = Result.success(null)
        override suspend fun getFileStatus(fileId: Int): Result<TdLibFileStatus?> = Result.success(null)
        override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> = Result.success(Unit)
        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> = Result.failure(UnsupportedOperationException())
        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }
}
