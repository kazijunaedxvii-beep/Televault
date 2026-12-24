package com.example.core.util

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan

/**
 * Formats Android notification titles and body copy with bold styling where supported
 * by Android's NotificationCompat spannable text rendering.
 */
object NotificationTextFormatter {
    fun bold(text: CharSequence): CharSequence {
        if (text.isEmpty()) return text
        return SpannableString(text).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
