package com.mylibrary.format.text.internal

import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Import-time text repairs for plain-text books (PLAN Phase 1.5), applied once at decode so every
 * offset downstream (chapters, search, saved positions) refers to the repaired string.
 *
 * Two repairs, both conservative — a repair that fires on healthy text is worse than the disease:
 *
 *  1. **Mojibake (double-encoded UTF-8).** A common Arabic-book accident: UTF-8 bytes were read as
 *     Latin-1/Windows-1252 somewhere upstream and saved again as UTF-8, so the Arabic arrives as
 *     `Ø§Ù„ÙƒØªØ§Ø¨`. Detection is quantitative: the text must be made almost entirely of chars
 *     ≤ U+00FF with a high share in the UTF-8 lead/continuation ranges, the bytes must re-decode
 *     as *strict* UTF-8, and the repair must not lose characters. Healthy Arabic or Latin text
 *     fails at least one of those gates.
 *  2. **Arabic-Indic digits.** `١٢٣` (U+0660..0669) and Extended Arabic-Indic `۱۲۳` (U+06F0..06F9)
 *     runs are folded to ASCII digits. This is length-preserving (one char → one char), so offsets
 *     are unaffected, and it makes mixed Arabic/Latin numbering searchable and correctly ordered
 *     by the bidi algorithm instead of alternating direction mid-number.
 */
internal object TextImportFixer {

    fun fix(text: String): String = fixMojibake(text).let(::foldArabicIndicDigits)

    /** Folds Arabic-Indic and Eastern Arabic-Indic digits to ASCII, 1:1. */
    fun foldArabicIndicDigits(text: String): String {
        var changed = false
        val out = CharArray(text.length)
        for (i in text.indices) {
            val c = text[i]
            val folded = when (c) {
                in '٠'..'٩' -> '0' + (c - '٠')
                in '۰'..'۹' -> '0' + (c - '۰')
                else -> c
            }
            if (folded != c) changed = true
            out[i] = folded
        }
        return if (changed) String(out) else text
    }

    /**
     * Repairs double-encoded UTF-8 mistaken for single-byte text, or returns [text] unchanged.
     *
     * The gates, all required: at least [MIN_HIGH_CHARS] chars above U+007F; every char ≤ U+00FF
     * (a lowered Arabic char anywhere means the text is already properly decoded); the high chars
     * are concentrated in the ranges UTF-8 lead bytes produce when misread (U+00C0..U+00FF leads
     * and U+0080..U+00BF continuations); strict UTF-8 decoding of the Latin-1 bytes succeeds; and
     * the result is shorter than the input (each Arabic char was two mojibake chars).
     */
    fun fixMojibake(text: String): String {
        if (text.length < MIN_HIGH_CHARS) return text
        var highChars = 0
        var suspiciousHigh = 0
        for (c in text) {
            if (c.code > 0xFF) return text // already decoded properly somewhere
            if (c.code > 0x7F) {
                highChars++
                if (c.code in 0x80..0xFF) suspiciousHigh++
            }
        }
        if (highChars < MIN_HIGH_CHARS) return text
        if (suspiciousHigh * 100 < highChars * HIGH_RATIO_PERCENT) return text

        val bytes = ByteArray(text.length) { text[it].code.toByte() }
        val decoded = runCatching {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return text

        // A genuine repair shrinks the text (2 mojibake chars -> 1 Arabic char) and introduces
        // replacement characters never; anything else means the gates matched by accident.
        if (decoded.length >= text.length) return text
        if ('�' in decoded) return text
        return decoded
    }

    /**
     * Ranked charset candidates for a byte sample, best first — the shortlist a manual override
     * picker would offer (PLAN 1.5 "تسجيل مرشّحين"). Scoring is deliberately simple and honest:
     * decode leniently with each candidate, count replacement characters (penalty) and Arabic
     * letters (reward, since this module exists for Arabic books). BOM evidence and valid UTF-8
     * short-circuit to the front, mirroring the detector's own ladder.
     */
    fun charsetCandidates(sample: ByteArray, length: Int = sample.size): List<Charset> {
        val bom = TextCharsetDetector.detect(sample, length)
        val candidates = listOf(
            StandardCharsets.UTF_8,
            charsetOrNull("windows-1256"),
            charsetOrNull("ISO-8859-6"),
            charsetOrNull("ISO-8859-1"),
            StandardCharsets.UTF_16LE,
            StandardCharsets.UTF_16BE,
        ).filterNotNull().distinct()
        return candidates.sortedByDescending { charset ->
            if (charset == bom.charset) return@sortedByDescending Int.MAX_VALUE
            score(sample.copyOf(length), charset)
        }
    }

    private fun score(sample: ByteArray, charset: Charset): Int {
        val text = runCatching { String(sample, charset) }.getOrNull() ?: return Int.MIN_VALUE
        val replacements = text.count { it == '�' }
        val arabicLetters = text.count { it in '؀'..'ۿ' }
        return arabicLetters * 2 - replacements * 10
    }

    private fun charsetOrNull(name: String): Charset? =
        runCatching { Charset.forName(name) }.getOrNull()

    private const val MIN_HIGH_CHARS = 20
    private const val HIGH_RATIO_PERCENT = 80
}
