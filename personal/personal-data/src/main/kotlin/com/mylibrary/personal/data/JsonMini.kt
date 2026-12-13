package com.mylibrary.personal.data

/**
 * A tiny, dependency-free JSON reader — just enough for the shapes this module consumes
 * (OpenLibrary responses and declarative web-source definitions).
 *
 * Values come back as `Map<String, Any?>` / `List<Any?>` / [String] / [Double] / [Boolean] /
 * `null`: numbers are always [Double] because nothing here needs integral precision beyond what
 * a [Double] holds exactly for the ranges involved (counts, years, limits). Malformed input
 * throws [IllegalArgumentException]; there is no lenient/partial mode, because silently
 * guessing at a broken document would turn a parse error into wrong metadata downstream.
 */
internal object JsonMini {

    /** Parses [text] as a single JSON value, rejecting any trailing non-whitespace content. */
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        parser.requireEnd()
        return value
    }

    /**
     * Renders [s] as a quoted JSON string literal, escapes included. Used to *write* the stable
     * JSON of a web-source definition; the caller never hand-escapes.
     */
    fun escapeJsonString(s: String): String {
        val out = StringBuilder(s.length + 2)
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c.code < 0x20) {
                    out.append("\\u")
                    out.append(c.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
        return out.toString()
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun requireEnd() {
            if (pos != text.length) fail("unexpected trailing content")
        }

        private fun fail(reason: String): Nothing =
            throw IllegalArgumentException("Malformed JSON at index $pos: $reason")

        fun skipWhitespace() {
            while (pos < text.length && text[pos] in " \t\n\r") pos++
        }

        private fun peek(): Char = if (pos < text.length) text[pos] else fail("unexpected end of input")

        private fun expect(c: Char) {
            if (peek() != c) fail("expected '$c'")
            pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            return when (val c = peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> fail("unexpected character '$c'")
            }
        }

        private fun parseLiteral(word: String, value: Any?): Any? {
            if (!text.startsWith(word, pos)) fail("invalid literal, expected '$word'")
            pos += word.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') fail("expected string key")
                val key = parseString()
                skipWhitespace()
                expect(':')
                map[key] = parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> fail("expected ',' or '}' in object")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> fail("expected ',' or ']' in array")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                if (pos >= text.length) fail("unterminated string")
                val c = text[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> out.append(parseEscape())
                    else -> {
                        if (c.code < 0x20) fail("unescaped control character in string")
                        out.append(c)
                    }
                }
            }
        }

        private fun parseEscape(): String {
            if (pos >= text.length) fail("unterminated escape")
            return when (val e = text[pos++]) {
                '"' -> "\""
                '\\' -> "\\"
                '/' -> "/"
                'b' -> "\b"
                'f' -> "\u000C"
                'n' -> "\n"
                'r' -> "\r"
                't' -> "\t"
                'u' -> parseUnicodeEscape()
                else -> fail("invalid escape '\\$e'")
            }
        }

        /**
         * Reads one `\uXXXX` escape. A high surrogate followed by a `\uDC00`–`\uDFFF` escape is
         * combined into the single code point it encodes; a lone surrogate is rejected rather
         * than passed through, since it can never be a valid scalar value.
         */
        private fun parseUnicodeEscape(): String {
            val first = readHex4()
            if (first in 0xDC00..0xDFFF) fail("lone low surrogate in \\u escape")
            if (first !in 0xD800..0xDBFF) return first.toChar().toString()
            // High surrogate: a low-surrogate escape must follow immediately.
            if (pos + 1 >= text.length || text[pos] != '\\' || text[pos + 1] != 'u') {
                fail("lone high surrogate in \\u escape")
            }
            pos += 2
            val second = readHex4()
            if (second !in 0xDC00..0xDFFF) fail("high surrogate not followed by a low surrogate")
            val codePoint = 0x10000 + ((first - 0xD800) shl 10) + (second - 0xDC00)
            return String(Character.toChars(codePoint))
        }

        private fun readHex4(): Int {
            if (pos + 4 > text.length) fail("truncated \\u escape")
            var value = 0
            repeat(4) {
                val digit = text[pos++].digitToIntOrNull(16) ?: fail("invalid hex digit in \\u escape")
                value = value * 16 + digit
            }
            return value
        }

        private fun parseNumber(): Double {
            val start = pos
            if (peek() == '-') pos++
            // Integer part: a single zero, or a non-zero digit followed by any digits.
            when {
                pos >= text.length -> fail("truncated number")
                text[pos] == '0' -> pos++
                text[pos] in '1'..'9' -> while (pos < text.length && text[pos].isDigit()) pos++
                else -> fail("invalid number")
            }
            if (pos < text.length && text[pos] == '.') {
                pos++
                if (pos >= text.length || !text[pos].isDigit()) fail("invalid fraction in number")
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                if (pos >= text.length || !text[pos].isDigit()) fail("invalid exponent in number")
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            return text.substring(start, pos).toDoubleOrNull() ?: fail("invalid number")
        }
    }
}
