package com.example.telegram

import org.drinkless.tdlib.TdApi

/**
 * Dynamically extracts verification code length, delivery label, and input rules
 * from TDLib's [TdApi.AuthorizationStateWaitCode] without hardcoding any fixed length.
 */
object TdLibAuthCodeParser {

    fun parseWaitCode(
        state: TdApi.AuthorizationStateWaitCode,
        fallbackPhoneNumber: String = ""
    ): TelegramAuthState.WaitCode {
        val codeInfo = state.codeInfo
        val primary = inspectCodeType(codeInfo?.type)
        val next = codeInfo?.nextType?.let { inspectCodeType(it).deliveryType }
        val resolvedPhone = fallbackPhoneNumber.ifBlank { codeInfo?.phoneNumber.orEmpty() }
        val timeout = codeInfo?.timeout?.takeIf { it > 0 }
        return TelegramAuthState.WaitCode(
            phoneNumber = resolvedPhone,
            codeLength = primary.codeLength,
            deliveryType = primary.deliveryType,
            nextDeliveryType = next,
            timeoutSeconds = timeout,
            isNumericOnly = primary.isNumericOnly
        )
    }

    internal data class ParsedCodeType(
        val codeLength: Int?,
        val deliveryType: String,
        val isNumericOnly: Boolean
    )

    internal fun inspectCodeType(type: TdApi.AuthenticationCodeType?): ParsedCodeType {
        if (type == null) {
            return ParsedCodeType(
                codeLength = null,
                deliveryType = "Telegram",
                isNumericOnly = true
            )
        }
        return when (type) {
            is TdApi.AuthenticationCodeTypeTelegramMessage -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "Telegram app message",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeSms -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "SMS",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeCall -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "Phone call",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeMissedCall -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "Missed call",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeFragment -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "Fragment",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeFirebaseAndroid -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "SMS",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeFirebaseIos -> ParsedCodeType(
                codeLength = type.length.takeIf { it > 0 },
                deliveryType = "SMS",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeFlashCall -> ParsedCodeType(
                codeLength = null,
                deliveryType = "Flash call",
                isNumericOnly = true
            )
            is TdApi.AuthenticationCodeTypeSmsWord -> ParsedCodeType(
                codeLength = null,
                deliveryType = "SMS word",
                isNumericOnly = false
            )
            is TdApi.AuthenticationCodeTypeSmsPhrase -> ParsedCodeType(
                codeLength = null,
                deliveryType = "SMS phrase",
                isNumericOnly = false
            )
            else -> {
                // Support future TDLib AuthenticationCodeType subclasses that expose an Int `length` field
                val reflectiveLength = readPositiveLengthField(type)
                ParsedCodeType(
                    codeLength = reflectiveLength,
                    deliveryType = "Telegram",
                    isNumericOnly = true
                )
            }
        }
    }

    private fun readPositiveLengthField(type: TdApi.AuthenticationCodeType): Int? {
        val fromPublicField = runCatching {
            type.javaClass.getField("length").getInt(type)
        }.getOrNull()
        if (fromPublicField != null && fromPublicField > 0) return fromPublicField

        val fromDeclaredField = runCatching {
            val field = type.javaClass.getDeclaredField("length")
            field.isAccessible = true
            field.getInt(type)
        }.getOrNull()
        return fromDeclaredField?.takeIf { it > 0 }
    }
}
