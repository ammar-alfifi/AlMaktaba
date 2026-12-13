package com.mylibrary.core.domain.knowledge

/**
 * One regex rewrite rule of a text-cleaning chain (Legado-style, PLAN Phase 1.4).
 *
 * Rules run in list order over a chapter's plain text — at import time, or retroactively over the
 * extracted text. [pattern] is a Java regex; an invalid pattern compiles to `null` and the rule
 * is skipped (a bad rule someone imported must not break their book).
 */
data class TextCleanRule(
    val id: String,
    val name: String,
    val pattern: String,
    val replacement: String,
    val enabled: Boolean = true,
) {
    fun compileOrNull(): Regex? = if (!enabled) null else runCatching { Regex(pattern) }.getOrNull()

    fun apply(text: String): String {
        val regex = compileOrNull() ?: return text
        // String-form replacement honours $1 group references; a replacement like "\n\n" is
        // not a valid group reference, so fall back to the literal lambda form rather than throw.
        return runCatching { regex.replace(text, replacement) }.getOrElse { regex.replace(text) { replacement } }
    }
}

/**
 * An ordered, importable/shareable chain of [TextCleanRule]s.
 *
 * The share format is a line-oriented text file (PLAN Phase 1.4: rules must be shareable):
 *
 * ```
 * # a comment line
 * name<TAB>pattern<TAB>replacement
 * ```
 *
 * Tabs/newlines inside fields are escaped as `\t`/`\n` (and backslash first as `\\`), so a rule
 * file is one rule per line with no quoting surprises. [fromJsonArray] additionally accepts the
 * JSON shape other readers export: `[{"name":…,"pattern":…,"replacement":…,"enabled":…}]`.
 */
data class TextCleanRules(val rules: List<TextCleanRule> = emptyList()) {

    fun apply(text: String): String = rules.fold(text) { acc, rule -> rule.apply(acc) }

    /** Before/after pair for the import preview: original in, cleaned out. */
    fun preview(text: String): Pair<String, String> = text to apply(text)

    fun serialize(): String = rules.joinToString("\n") { rule ->
        listOf(rule.name, rule.pattern, rule.replacement)
            .joinToString("\t") { field ->
                field.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
            }
    }

    companion object {
        /** Built-in starter chain: the junk Arabic ebooks actually contain. */
        val builtIns: TextCleanRules = TextCleanRules(
            listOf(
                TextCleanRule("strip-tatweel", "Remove tatweel (ـ)", "ـ+", ""),
                TextCleanRule("collapse-blanks", "Collapse 3+ blank lines", "\\n{3,}", "\\n\\n"),
                TextCleanRule("strip-site-lines", "Remove trailing site/ad lines", "(?m)^.*(www\\.|https?://|جميع الحقوق محفوظة).*$\n?", ""),
            ),
        )

        fun parse(serialized: String): TextCleanRules {
            val rules = serialized.lineSequence()
                .map { it.trimEnd('\r') }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .mapIndexedNotNull { index, line ->
                    val fields = line.split("\t")
                    if (fields.size < 3) return@mapIndexedNotNull null
                    TextCleanRule(
                        id = "imported-$index",
                        name = fields[0].unescapeField().ifBlank { "rule ${index + 1}" },
                        pattern = fields[1].unescapeField(),
                        replacement = fields.drop(2).joinToString("\t").unescapeField(),
                    )
                }
                .toList()
            return TextCleanRules(rules)
        }

        /**
         * Parses a JSON array of `{name, pattern|regex|find, replacement|replace|with, enabled}`
         * objects (the field spellings Legado and friends use). Minimal hand parser: strings only,
         * escapes decoded; numbers/booleans/null tolerated for `enabled`.
         */
        fun fromJsonArray(json: String): TextCleanRules {
            val objects = extractJsonObjects(json)
            val rules = objects.mapIndexedNotNull { index, obj ->
                val pattern = obj["pattern"] ?: obj["regex"] ?: obj["find"] ?: return@mapIndexedNotNull null
                TextCleanRule(
                    id = "json-$index",
                    name = obj["name"] ?: obj["title"] ?: "rule ${index + 1}",
                    pattern = pattern,
                    replacement = obj["replacement"] ?: obj["replace"] ?: obj["with"] ?: "",
                    enabled = obj["enabled"]?.toBooleanStrictOrNull() ?: true,
                )
            }
            return TextCleanRules(rules)
        }

        private fun String.unescapeField(): String {
            val source = this
            return buildString(source.length) {
                var i = 0
                while (i < source.length) {
                    val c = source[i]
                    if (c == '\\' && i + 1 < source.length) {
                        when (source[i + 1]) {
                        't' -> { append('\t'); i += 2 }
                        'n' -> { append('\n'); i += 2 }
                        '\\' -> { append('\\'); i += 2 }
                            else -> { append(c); i += 1 }
                        }
                    } else {
                        append(c); i += 1
                    }
                }
            }
        }

        /** Extracts flat JSON objects as string maps; sufficient for rule arrays. */
        private fun extractJsonObjects(json: String): List<Map<String, String>> {
            val objects = mutableListOf<Map<String, String>>()
            var i = 0
            while (i < json.length) {
                if (json[i] != '{') { i++; continue }
                val obj = LinkedHashMap<String, String>()
                i++
                var closed = false
                while (i < json.length && !closed) {
                    while (i < json.length && (json[i].isWhitespace() || json[i] == ',')) i++
                    if (i >= json.length) break
                    if (json[i] == '}') { closed = true; i++; break }
                    val key = readJsonString(json, i) ?: break
                    i = key.second
                    while (i < json.length && (json[i].isWhitespace() || json[i] == ':')) i++
                    if (i < json.length && json[i] == '"') {
                        val value = readJsonString(json, i) ?: break
                        obj[key.first] = value.first
                        i = value.second
                    } else {
                        val start = i
                        while (i < json.length && json[i] !in ",}") i++
                        obj[key.first] = json.substring(start, i).trim()
                    }
                }
                if (obj.isNotEmpty()) objects += obj
            }
            return objects
        }

        private fun readJsonString(json: String, start: Int): Pair<String, Int>? {
            if (start >= json.length || json[start] != '"') return null
            val sb = StringBuilder()
            var i = start + 1
            while (i < json.length) {
                when (val c = json[i]) {
                    '"' -> return sb.toString() to (i + 1)
                    '\\' -> {
                        if (i + 1 >= json.length) return null
                        when (val esc = json[i + 1]) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'u' -> {
                                val hex = json.substring(i + 2, minOf(i + 6, json.length))
                                val code = hex.toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                        i += 2
                    }
                    else -> { sb.append(c); i += 1 }
                }
            }
            return null
        }
    }
}
