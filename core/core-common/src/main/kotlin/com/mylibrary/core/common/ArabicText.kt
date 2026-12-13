package com.mylibrary.core.common

import java.security.MessageDigest
import java.util.Locale

/**
 * Arabic text normalization and light stemming for search and cross-edition matching.
 *
 * Normalization follows the spirit of Lucene's ArabicNormalizer: it folds away the spelling
 * variation that comes from diacritics, tatweel, hamza/alef forms and numeral systems, so that
 * the same word written differently compares equal. It deliberately does not collapse whitespace;
 * callers that need that (see [paragraphFingerprint]) do it themselves.
 */
object ArabicText {

    /**
     * Normalizes [input] character by character.
     *
     * Removes tatweel (U+0640), Arabic diacritics (U+064B..U+0652), superscript alef (U+0670) and
     * Quranic annotation marks (U+06D6..U+06ED); folds آ/أ/إ/ٱ to ا, ؤ to و, ئ to ي, ة to ه and
     * ى to ي; converts Arabic-Indic (U+0660..U+0669) and Eastern (U+06F0..U+06F9) digits to ASCII;
     * and lowercases with [Locale.ROOT]. Whitespace is left untouched.
     */
    fun normalize(input: String): String {
        val mapped = buildString(input.length) {
            for (char in input) {
                when {
                    char == 'ـ' ||
                        char in 'ً'..'ْ' ||
                        char == 'ٰ' ||
                        char in 'ۖ'..'ۭ' -> Unit

                    char == 'آ' || char == 'أ' || char == 'إ' || char == 'ٱ' -> append('ا')
                    char == 'ؤ' -> append('و')
                    char == 'ئ' -> append('ي')
                    char == 'ة' -> append('ه')
                    char == 'ى' -> append('ي')
                    char in '٠'..'٩' -> append('0' + (char - '٠'))
                    char in '۰'..'۹' -> append('0' + (char - '۰'))
                    else -> append(char)
                }
            }
        }
        return mapped.lowercase(Locale.ROOT)
    }

    /**
     * Lightly stems an already-[normalize]d single token (no spaces).
     *
     * Strips at most one prefix group, then at most one suffix, always keeping at least three
     * characters of stem. This is deliberately conservative: it merges the common clitic and
     * inflection variants (`والكتاب`, `كتابنا`, `المكتبات`) without trying to recover a true root.
     * Words shorter than four characters are returned unchanged.
     */
    fun lightStem(word: String): String {
        if (word.length < 4) return word

        var stem = word
        val conjunctionAndArticle = listOf("فوال", "وبال", "فبال", "وال")
            .firstOrNull { stem.startsWith(it) && stem.length - it.length >= 3 }
        val prepositionAndArticle = listOf("بال", "كال", "لال", "فال")
            .firstOrNull { stem.startsWith(it) && stem.length - it.length >= 3 }

        when {
            conjunctionAndArticle != null -> stem = stem.drop(conjunctionAndArticle.length)
            prepositionAndArticle != null -> stem = stem.drop(prepositionAndArticle.length)
            stem.startsWith("ال") && stem.length - 2 >= 3 -> stem = stem.drop(2)

            (stem.startsWith("و") || stem.startsWith("ف")) && stem.length >= 5 ->
                if (stem.length - 1 >= 3) {
                    stem = stem.drop(1)
                    // A single conjunction may precede the article, so re-check ال once.
                    if (stem.startsWith("ال") && stem.length - 2 >= 3) stem = stem.drop(2)
                }
        }

        // Longest first, so هما wins over ه and ات wins over ت; at most one suffix is stripped.
        // Normalized ة has become ه, so ة-words are caught by the ه suffix.
        for (suffix in SUFFIXES) {
            if (stem.endsWith(suffix) && stem.length - suffix.length >= 3) {
                stem = stem.dropLast(suffix.length)
                break
            }
        }
        return stem
    }

    /** Normalized tokens of [text], split on anything that is not a letter or a digit. */
    fun tokens(text: String): List<String> =
        normalize(text).split(TOKEN_SPLITTER).filter { it.isNotEmpty() }

    private val TOKEN_SPLITTER = Regex("[^\\p{L}\\p{N}]+")

    /** Search-form text: normalized tokens, lightly stemmed and rejoined with single spaces. */
    fun normalizeForSearch(text: String): String =
        tokens(text).map(::lightStem).joinToString(separator = " ")

    /**
     * Aggressive, heuristic root extraction for a single word: [normalize], [lightStem], then one
     * verb-prefix letter (ت/ي/ن/ا) stripped when at least five characters remain overall.
     *
     * This is a light heuristic, not a morphological root: it over-strips some words and misses
     * others. Its accuracy gate is still pending, so callers must not rely on it being a true
     * triliteral root.
     */
    fun extractRoot(word: String): String {
        val stem = lightStem(normalize(word))
        if (stem.length >= 5 && stem.first() in VERB_PREFIXES && stem.length - 1 >= 3) {
            return stem.drop(1)
        }
        return stem
    }

    /**
     * Stable fingerprint of a paragraph across editions: SHA-256 hex (lowercase) of the
     * [normalize]d text with whitespace runs collapsed to one space and trimmed. Used for
     * cross-edition position transfer, where diacritic and whitespace differences between
     * editions must not change the identity of the paragraph.
     */
    fun paragraphFingerprint(text: String): String {
        val collapsed = normalize(text).trim().replace(WHITESPACE_RUNS, " ")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(collapsed.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) append("%02x".format(byte.toInt() and 0xFF))
        }
    }

    /** Whether [text] contains any character in the Arabic block (U+0600..U+06FF). */
    fun containsArabic(text: String): Boolean =
        text.any { it in '؀'..'ۿ' }

    private val SUFFIXES = listOf(
        "هما", "كما",
        "هن", "هم", "كن", "كم", "نا", "ني", "ها", "ات", "ون", "ين", "ان",
        "ه", "ت", "ي", "ك",
    )

    private val VERB_PREFIXES = setOf('ت', 'ي', 'ن', 'ا')
    private val WHITESPACE_RUNS = Regex("\\s+")
}
