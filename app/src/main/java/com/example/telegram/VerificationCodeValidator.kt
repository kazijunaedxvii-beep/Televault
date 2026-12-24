package com.example.telegram

/**
 * Shared dynamic verification-code input sanitizer and validator.
 * Uses the live expected length and format from [TelegramAuthState.WaitCode]
 * rather than any hardcoded digit count.
 */
object VerificationCodeValidator {

    fun filterForInput(
        rawInput: String,
        waitCodeState: TelegramAuthState.WaitCode?
    ): String {
        val isNumericOnly = waitCodeState?.isNumericOnly ?: true
        val maxLen = waitCodeState?.codeLength?.takeIf { it > 0 }
        val filtered = if (isNumericOnly) {
            rawInput.filter { it.isDigit() }
        } else {
            rawInput
        }
        return if (maxLen != null) filtered.take(maxLen) else filtered
    }

    fun isComplete(
        input: String,
        waitCodeState: TelegramAuthState.WaitCode?
    ): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return false
        val isNumericOnly = waitCodeState?.isNumericOnly ?: true
        if (isNumericOnly && !trimmed.all { it.isDigit() }) return false
        val expectedLength = waitCodeState?.codeLength?.takeIf { it > 0 }
        return if (expectedLength != null) {
            trimmed.length == expectedLength
        } else {
            true
        }
    }

    fun normalizeAndValidate(
        rawInput: String,
        waitCodeState: TelegramAuthState.WaitCode?
    ): Result<String> {
        val trimmed = rawInput.trim()
        val expectedLength = waitCodeState?.codeLength?.takeIf { it > 0 }
        val isNumericOnly = waitCodeState?.isNumericOnly ?: true

        if (trimmed.isEmpty()) {
            val msg = if (expectedLength != null) "Enter $expectedLength digits" else "Enter verification code"
            return Result.failure(IllegalArgumentException(msg))
        }
        if (isNumericOnly && !trimmed.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("Digits only"))
        }
        if (expectedLength != null && trimmed.length != expectedLength) {
            return Result.failure(IllegalArgumentException("Enter $expectedLength digits"))
        }
        return Result.success(trimmed)
    }
}
