package com.mylibrary.feature.reader

/** One stretch of read-aloud text and who is speaking it (`null` = narration). */
data class AttributedSegment(
    val text: String,
    val speaker: String? = null,
)

/**
 * Cast assignment for TTS (PLAN Phase 4.2): split a chapter into narration and dialogue, and
 * name the speaker where the text names them — `قال أحمدُ: «…»`, `«…» قال سارةُ`.
 *
 * This is a heuristic over Arabic (and English) prose conventions, deliberately conservative:
 *  - a quoted span («…», "…", "…") is dialogue;
 *  - its speaker comes from the nearest speech verb (`قال/قالت/يقول/تقول/…`, `said/says`) in the
 *    same paragraph, before or after the quote, followed by up to three name words;
 *  - a paragraph opening with an em/en dash is dialogue continuing the last named speaker;
 *  - everything else is narration.
 *
 * Unattributed dialogue stays dialogue with an unknown speaker — the TTS layer can still voice it
 * differently from narration, and a user-corrected cast table (one entry per book) overrides
 * these guesses downstream. Nothing here guesses a speaker it did not see named.
 */
object DialogueAttribution {

    // No \b: Java word boundaries are ASCII-centric and Arabic letters are non-word chars to
    // them, so \bقال never matches. A whitespace/start lookbehind + punctuation lookahead does.
    private val SPEECH_VERB = Regex(
        """(?:(?<=\s)|^)(قالوا|قالت|قال|تقول|يقول|أجابت|أجاب|تساءلت|تساءل|هتفت|هتف|صرخت|صرخ|said|says|asked|replied|shouted|whispered)(?=(?:\s|[:：،]|$))"""
    )

    /** Removes Arabic diacritics so `قالتْ` matches the verb and names come out clean. */
    private fun stripDiacritics(text: String): String =
        text.filterNot { it.code in 0x064B..0x0652 || it.code == 0x0670 }

    // Name words stop at punctuation, quotes and common non-name function words.
    private val NAME_STOP_WORDS = setOf(
        "في", "من", "إلى", "على", "عن", "أن", "إن", "وهو", "وهي", "ثم", "حين", "عند",
        "the", "a", "an", "to", "in", "on", "and", "but", "when", "then", "at", "with", "from",
        "by", "as", "into", "while", "looking", "turned", "stood", "sat", "smiled", "laughed",
        "نحو", "إلى", "عندما", "حينئذ",
    )

    fun attributeChapterText(text: String): List<AttributedSegment> =
        attribute(text.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() })

    fun attribute(paragraphs: List<String>): List<AttributedSegment> {
        val segments = ArrayList<AttributedSegment>()
        var lastSpeaker: String? = null
        for (paragraph in paragraphs) {
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) continue
            val quotes = findQuotes(trimmed)
            if (quotes.isEmpty()) {
                val dashDialogue = trimmed.startsWith("—") || trimmed.startsWith("–") || trimmed.startsWith("- ")
                val speaker = if (dashDialogue) lastSpeaker else null
                segments += AttributedSegment(trimmed, speaker)
                continue
            }
            var cursor = 0
            for (quote in quotes) {
                if (quote.first > cursor) {
                    segments += AttributedSegment(trimmed.substring(cursor, quote.first).trim(), null)
                }
                val before = trimmed.substring(0, quote.first)
                val after = trimmed.substring(quote.second)
                val speaker = speakerNear(before, after) ?: lastSpeaker
                if (speaker != null) lastSpeaker = speaker
                segments += AttributedSegment(quote.third, speaker)
                cursor = quote.second
            }
            if (cursor < trimmed.length) {
                segments += AttributedSegment(trimmed.substring(cursor).trim(), null)
            }
        }
        return segments.filter { it.text.isNotBlank() }
    }

    /** (start, endExclusive, innerText) for every quoted span, in order. */
    private fun findQuotes(text: String): List<Triple<Int, Int, String>> {
        val quotes = ArrayList<Triple<Int, Int, String>>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val closer: Char? = when (c) {
                '«' -> '»'
                '"' -> '"'
                '“' -> '”'
                else -> null
            }
            if (closer == null) {
                i++
                continue
            }
            val end = text.indexOf(closer, i + 1)
            if (end < 0) break
            quotes += Triple(i, end + 1, text.substring(i + 1, end).trim())
            i = end + 1
        }
        return quotes
    }

    /**
     * The speaker named beside a quote: the name after the *last* speech verb before the quote,
     * else the name after the *first* speech verb after it (`«…» قال أحمد`).
     */
    private fun speakerNear(before: String, after: String): String? {
        val before = stripDiacritics(before)
        val after = stripDiacritics(after)
        val beforeMatch = SPEECH_VERB.findAll(before).lastOrNull()
        beforeMatch?.let { match ->
            parseName(before.substring(match.range.last + 1))?.let { return it }
        }
        val afterMatch = SPEECH_VERB.find(after)
        afterMatch?.let { match ->
            parseName(after.substring(match.range.last + 1))?.let { return it }
        }
        return null
    }

    /** Up to three name words after a speech verb, stopping at punctuation or function words. */
    private fun parseName(rest: String): String? {
        val words = rest.trimStart(':', '：', '،', ' ', '\t', '—', '-')
            .split(Regex("\\s+"))
            .map { it.trim(':', '،', '.', '!', '?', '«', '»', '"', '”', ';', '؛') }
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val name = ArrayList<String>()
        for (word in words) {
            if (name.isNotEmpty() && (word.lowercase() in NAME_STOP_WORDS || word.length == 1)) break
            if (name.isEmpty() && word.lowercase() in NAME_STOP_WORDS) return null
            name += word
            if (name.size == 3) break
        }
        return name.joinToString(" ").takeIf { it.isNotBlank() }
    }
}
