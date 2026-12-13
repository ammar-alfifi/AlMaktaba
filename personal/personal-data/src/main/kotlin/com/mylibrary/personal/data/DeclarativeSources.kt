package com.mylibrary.personal.data

import org.jsoup.Jsoup
import java.net.URI
import java.net.URLEncoder

/**
 * A declarative web source: a JSON description of where a site keeps its books/chapters and
 * how to pick them out of the HTML, written as data.
 *
 * ## No remote code, ever
 *
 * This is a deliberate, explicit rejection of the Mihon/Legado model, where a "source" is
 * executable code (an APK extension, or JavaScript fetched from the network) that runs with
 * the app's privileges. Here a source definition can contain *only* URLs and CSS selectors.
 * Nothing in the JSON is executed, compiled, or reflected over, so importing a source shared
 * by a stranger cannot run their code on the user's device — at worst it scrapes the wrong
 * elements, which the user can see and delete. Any future field that smells like code
 * (`script`, `eval`, a class name) must not be added to this type.
 */
data class WebSourceDefinition(
    val name: String,
    val baseUrl: String,
    /** Search URL containing the literal `{query}` placeholder, replaced (encoded) per search. */
    val searchUrlTemplate: String,
    /** CSS selector for the chapter links on a book/series page. */
    val chapterLinkCss: String,
    /** Optional selector, inside a chapter link, for its title text; defaults to the link text. */
    val chapterTitleCss: String? = null,
    /** CSS selector for the element holding a chapter's body content. */
    val contentCss: String,
    /** Optional selector for the "next page" link of a multi-page chapter. */
    val nextPageCss: String? = null,
    /** BCP-47-ish language hint for the source's content, when known. */
    val language: String? = null,
)

/** One chapter found on a book/series page: its display title and absolute URL. */
data class SourceChapterRef(
    val title: String,
    val url: String,
)

/**
 * Reads and writes [WebSourceDefinition] JSON. Writing is stable — fixed key order, 2-space
 * indent, nulls omitted — so a definition round-trips byte-for-byte and diffs cleanly when a
 * user shares or edits one by hand.
 */
object DeclarativeSourceParser {

    /**
     * Parses a source definition. The five core fields (`name`, `baseUrl`,
     * `searchUrlTemplate`, `chapterLinkCss`, `contentCss`) are required and must be non-blank
     * strings; a missing or mistyped one throws [IllegalArgumentException] naming the field,
     * so the person who wrote the JSON can find the problem without a debugger.
     */
    fun parse(json: String): WebSourceDefinition {
        val root = JsonMini.parse(json) as? Map<*, *>
            ?: throw IllegalArgumentException("Web source definition must be a JSON object")
        return WebSourceDefinition(
            name = root.requiredString("name"),
            baseUrl = root.requiredString("baseUrl"),
            searchUrlTemplate = root.requiredString("searchUrlTemplate"),
            chapterLinkCss = root.requiredString("chapterLinkCss"),
            chapterTitleCss = root.optionalString("chapterTitleCss"),
            contentCss = root.requiredString("contentCss"),
            nextPageCss = root.optionalString("nextPageCss"),
            language = root.optionalString("language"),
        )
    }

    /** Serializes [def] with keys in declaration order, omitting null optionals. */
    fun toJson(def: WebSourceDefinition): String {
        val fields = listOf(
            "name" to def.name,
            "baseUrl" to def.baseUrl,
            "searchUrlTemplate" to def.searchUrlTemplate,
            "chapterLinkCss" to def.chapterLinkCss,
            "chapterTitleCss" to def.chapterTitleCss,
            "contentCss" to def.contentCss,
            "nextPageCss" to def.nextPageCss,
            "language" to def.language,
        )
        val body = fields.filter { it.second != null }
            .joinToString(separator = ",\n") { (key, value) ->
                "  ${JsonMini.escapeJsonString(key)}: ${JsonMini.escapeJsonString(value!!)}"
            }
        return "{\n$body\n}\n"
    }

    private fun Map<*, *>.requiredString(field: String): String {
        val value = this[field] as? String
            ?: throw IllegalArgumentException("Web source definition is missing required field '$field'")
        if (value.isBlank()) {
            throw IllegalArgumentException("Web source definition field '$field' must not be blank")
        }
        return value
    }

    private fun Map<*, *>.optionalString(field: String): String? {
        val value = this[field] ?: return null
        return value as? String
            ?: throw IllegalArgumentException("Web source definition field '$field' must be a string")
    }
}

/**
 * Applies one [WebSourceDefinition] to fetched pages. HTML parsing only — fetch is delegated
 * to [HttpGetTransport] (unused by the pure extractors, which take already-fetched HTML so
 * they can be tested, and cached by callers, without any network).
 */
class DeclarativeSourceClient(
    val definition: WebSourceDefinition,
    @Suppress("unused") private val transport: HttpGetTransport = UrlConnectionGetTransport(),
) {

    /** The search URL for [query], with the template's `{query}` placeholder URL-encoded. */
    fun searchUrl(query: String): String =
        definition.searchUrlTemplate.replace(
            "{query}",
            URLEncoder.encode(query, Charsets.UTF_8.name()),
        )

    /**
     * Finds the chapters on a book/series page: elements matching `chapterLinkCss`, titled by
     * `chapterTitleCss` within the link when given (else the link's own text), with hrefs made
     * absolute against [pageUrl]. Links with no href are skipped — a chapter without a URL
     * cannot be opened, and showing a dead row would be worse than omitting it.
     */
    fun extractChapters(html: String, pageUrl: String): List<SourceChapterRef> {
        val document = Jsoup.parse(html, pageUrl)
        return document.select(definition.chapterLinkCss).mapNotNull { element ->
            val href = element.attr("href").trim()
            if (href.isEmpty()) return@mapNotNull null
            val title = definition.chapterTitleCss
                ?.let { element.select(it).firstOrNull()?.text() }
                ?.trim()?.takeIf { it.isNotEmpty() }
                ?: element.text().trim()
            val url = element.absUrl("href").takeIf { it.isNotEmpty() } ?: resolve(href, pageUrl)
            SourceChapterRef(title = title, url = url)
        }
    }

    /**
     * Returns the inner HTML of the first element matching `contentCss`, or `""` when the page
     * has none. The caller is responsible for sanitising this before handing it to a reader
     * view: it is publisher HTML, not trusted markup, and this module never executes any of it
     * (see [WebSourceDefinition] — no scripts run here by construction).
     */
    fun extractContent(html: String): String {
        val document = Jsoup.parse(html)
        return document.select(definition.contentCss).firstOrNull()?.html() ?: ""
    }

    private fun resolve(href: String, baseUrl: String): String = try {
        URI(baseUrl).resolve(href).toString()
    } catch (_: Exception) {
        href
    }
}
