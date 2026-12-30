package com.example.search.index

import java.util.Locale

data class SearchSnippet(
    val text: String,
    val highlightRanges: List<IntRange>
)

/**
 * Pure Unicode-safe helpers for FTS4 querying, Bangla script detection,
 * snippet generation, and match highlighting (Latin + Bangla).
 */
object SearchTextUtils {

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{M}\\p{N}_]+")

    /**
     * Extracts searchable Unicode words (keeping letters, combining marks for Bangla vowel signs,
     * and digits) from a raw user query.
     */
    fun extractQueryTerms(rawQuery: String): List<String> {
        return rawQuery
            .trim()
            .split(TOKEN_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    /**
     * Builds a syntax-safe SQLite FTS4 MATCH expression with prefix matching (`term*`).
     * Returns empty string when no searchable token exists.
     */
    fun buildFtsMatchQuery(rawQuery: String): String {
        val terms = extractQueryTerms(rawQuery)
        if (terms.isEmpty()) return ""
        return terms.joinToString(" ") { term ->
            // Strip any accidental FTS syntax characters while keeping Unicode letters/marks/digits.
            val clean = term.replace("\"", "").replace("*", "").replace("'", "")
            if (clean.isEmpty()) "" else "\"$clean\"*"
        }.trim().replace(WHITESPACE_REGEX, " ")
    }

    /**
     * Returns true if the text contains at least one Bangla Unicode character (U+0980..U+09FF).
     */
    fun containsBanglaScript(text: String): Boolean {
        for (ch in text) {
            if (ch in '\u0980'..'\u09FF') return true
        }
        return false
    }

    /**
     * Returns true if the text contains at least one ASCII/Latin letter.
     */
    fun containsLatinScript(text: String): Boolean {
        for (ch in text) {
            if ((ch in 'a'..'z') || (ch in 'A'..'Z') || ch in '\u00C0'..'\u024F') {
                return true
            }
        }
        return false
    }

    /**
     * Detects language tags present in extracted text (e.g. "latn", "ben", "latn,ben").
     */
    fun detectLanguageTags(text: String): String {
        val hasLatin = containsLatinScript(text)
        val hasBangla = containsBanglaScript(text)
        return when {
            hasLatin && hasBangla -> "latn,ben"
            hasBangla -> "ben"
            hasLatin -> "latn"
            else -> ""
        }
    }

    /**
     * Decides whether to invoke Bangla Tesseract OCR on a page/image after Latin ML Kit runs.
     * Runs only when the `ben.traineddata` model is installed and either explicitly forced,
     * the query/text already contains Bangla script, or Latin OCR returned very little text.
     */
    fun shouldRunBanglaOcr(
        latinText: String,
        hasBanglaModel: Boolean,
        preferBangla: Boolean = false
    ): Boolean {
        if (!hasBanglaModel) return false
        if (preferBangla) return true
        if (containsBanglaScript(latinText)) return true
        val cleanedLen = latinText.trim().count { it.isLetterOrDigit() }
        return cleanedLen < 16
    }

    /**
     * Collapses repeated whitespace and control noise while preserving Unicode letters & marks.
     */
    fun normalizeExtractedText(raw: String, maxChars: Int = 200_000): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(minOf(raw.length, maxChars))
        var prevSpace = false
        for (ch in raw) {
            if (sb.length >= maxChars) break
            val isWs = ch.isWhitespace() || ch == '\u0000' || ch == '\uFFFD'
            if (isWs) {
                if (!prevSpace && sb.isNotEmpty()) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                sb.append(ch)
                prevSpace = false
            }
        }
        return sb.toString().trim()
    }

    /**
     * Merges Latin ML Kit OCR output and Bangla Tesseract OCR output without blindly duplicating lines.
     */
    fun mergeOcrOutputs(latinText: String, banglaText: String): String {
        val cleanLatin = normalizeExtractedText(latinText)
        val cleanBangla = normalizeExtractedText(banglaText)
        return when {
            cleanLatin.isEmpty() -> cleanBangla
            cleanBangla.isEmpty() -> cleanLatin
            !containsBanglaScript(cleanBangla) -> {
                // Tesseract with `ben` sometimes produces noisy ASCII when the page is purely Latin.
                cleanLatin
            }
            cleanLatin.length < 16 -> cleanBangla
            else -> "$cleanLatin $cleanBangla"
        }
    }

    /**
     * Finds non-overlapping case-insensitive match ranges for all query terms inside [text].
     */
    fun findHighlightRanges(text: String, query: String): List<IntRange> {
        if (text.isEmpty() || query.isBlank()) return emptyList()
        val terms = extractQueryTerms(query)
        if (terms.isEmpty()) return emptyList()

        val loweredText = text.lowercase(Locale.ROOT)
        val rawRanges = ArrayList<IntRange>()
        for (term in terms) {
            val needle = term.lowercase(Locale.ROOT)
            if (needle.isEmpty()) continue
            var start = 0
            while (start <= loweredText.length - needle.length) {
                val found = loweredText.indexOf(needle, startIndex = start)
                if (found < 0) break
                val endExclusive = found + needle.length
                rawRanges.add(found until endExclusive)
                start = endExclusive
            }
        }
        if (rawRanges.isEmpty()) return emptyList()
        rawRanges.sortWith(compareBy<IntRange> { it.first }.thenByDescending { it.last })
        val merged = ArrayList<IntRange>(rawRanges.size)
        for (r in rawRanges) {
            val prev = merged.lastOrNull()
            if (prev == null || r.first > prev.last) {
                merged.add(r)
            } else if (r.last > prev.last) {
                merged[merged.lastIndex] = prev.first..r.last
            }
        }
        return merged
    }

    /**
     * Checks whether all terms in [query] occur inside [text] (case-insensitive Unicode).
     */
    fun matchesAllTerms(text: String, query: String): Boolean {
        val terms = extractQueryTerms(query)
        if (terms.isEmpty()) return true
        val lowered = text.lowercase(Locale.ROOT)
        return terms.all { term -> lowered.contains(term.lowercase(Locale.ROOT)) }
    }

    /**
     * Builds a short snippet centered on the earliest matching term with exact highlight ranges
     * mapped into the returned snippet string.
     */
    fun buildSnippet(
        fullText: String,
        query: String,
        maxChars: Int = 140
    ): SearchSnippet? {
        val normalized = normalizeExtractedText(fullText, maxChars = 64_000)
        if (normalized.isEmpty()) return null
        val terms = extractQueryTerms(query)
        if (terms.isEmpty()) {
            val preview = if (normalized.length > maxChars) normalized.take(maxChars).trimEnd() + "…" else normalized
            return SearchSnippet(text = preview, highlightRanges = emptyList())
        }

        val lowered = normalized.lowercase(Locale.ROOT)
        var firstHit = -1
        for (term in terms) {
            val idx = lowered.indexOf(term.lowercase(Locale.ROOT))
            if (idx >= 0 && (firstHit < 0 || idx < firstHit)) {
                firstHit = idx
            }
        }
        if (firstHit < 0) return null

        val halfWindow = (maxChars / 2).coerceAtLeast(24)
        var start = (firstHit - halfWindow).coerceAtLeast(0)
        var end = (start + maxChars).coerceAtMost(normalized.length)
        if (end == normalized.length) {
            start = (end - maxChars).coerceAtLeast(0)
        }
        // Snap lightly to word boundaries so words aren't sliced harshly.
        if (start > 0) {
            val wsAfter = normalized.indexOf(' ', startIndex = start)
            if (wsAfter in start until (start + 16).coerceAtMost(firstHit)) {
                start = wsAfter + 1
            }
        }
        if (end < normalized.length) {
            val wsBefore = normalized.lastIndexOf(' ', startIndex = end)
            if (wsBefore > (end - 16).coerceAtLeast(firstHit + 1)) {
                end = wsBefore
            }
        }

        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < normalized.length) "…" else ""
        val snippetText = prefix + normalized.substring(start, end).trim() + suffix
        val ranges = findHighlightRanges(snippetText, query)
        return SearchSnippet(text = snippetText, highlightRanges = ranges)
    }

    /**
     * Escapes SQL LIKE wildcards for safe fallback Unicode substring matching.
     */
    fun escapeSqlLikePattern(rawTerm: String): String {
        return rawTerm
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
    }
}
