package com.mylibrary.personal.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Enough metadata about a book for enrichment: filling in a user-imported file's gaps. */
data class OpenLibraryBook(
    val title: String,
    val authors: List<String>,
    val firstPublishYear: Int?,
    val isbn13: String?,
    val isbn10: String?,
    val languages: List<String>,
    val coverUrl: String?,
)

/**
 * The one network operation this module needs from the outside world: fetch a URL's body as
 * text. It is an interface so tests (and any future caller) can substitute a canned transport
 * instead of touching the network, and so the client below stays pure mapping logic.
 * Implementations throw on failure — an HTTP error, a timeout, a refused connection.
 */
interface HttpGetTransport {
    suspend fun get(url: String): String
}

/**
 * [HttpGetTransport] over [HttpURLConnection]: the same code on the JVM and on Android, no
 * third-party HTTP stack to land in a module whose whole job is a couple of GETs. Reads the
 * body as UTF-8 and throws [IOException] on any non-2xx status.
 */
class UrlConnectionGetTransport(
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
) : HttpGetTransport {

    override suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("GET $url failed with HTTP $status")
            connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 15_000
    }
}

/**
 * Minimal [OpenLibrary](https://openlibrary.org) client for metadata enrichment: search by
 * title/author, or look one book up by ISBN. Parsing runs on [JsonMini]; a response missing
 * fields degrades to empties/nulls rather than failing the whole lookup.
 */
class OpenLibraryClient(
    private val transport: HttpGetTransport = UrlConnectionGetTransport(),
    private val baseUrl: String = "https://openlibrary.org",
) {

    /**
     * Searches by [title] and, when given, [author]. Returns at most [limit] books.
     *
     * The query is built as OpenLibrary's fielded syntax (`title … author …`) and URL-encoded;
     * [URLEncoder] renders spaces as `+`, which is acceptable in a query value.
     */
    suspend fun searchByTitle(title: String, author: String? = null, limit: Int = 10): List<OpenLibraryBook> {
        val query = buildString {
            append("title ").append(title)
            if (!author.isNullOrBlank()) append(" author ").append(author)
        }
        val url = "$baseUrl/search.json?q=${encode(query)}" +
            "&fields=title,author_name,first_publish_year,isbn,language&limit=$limit"
        val root = JsonMini.parse(transport.get(url)) as? Map<*, *> ?: return emptyList()
        val docs = root["docs"] as? List<*> ?: return emptyList()
        return docs.mapNotNull { (it as? Map<*, *>)?.toSearchBook() }
    }

    /**
     * Looks up one book by [isbn] (ISBN-10 or ISBN-13, hyphens tolerated).
     *
     * Any failure — unknown ISBN (404), a network error, an unparseable body — returns `null`
     * rather than throwing: for enrichment, "no metadata found" is the ordinary outcome for an
     * obscure book, not an error worth surfacing. Cancellation is never swallowed.
     */
    suspend fun byIsbn(isbn: String): OpenLibraryBook? {
        val cleaned = isbn.replace("-", "").trim()
        if (cleaned.isEmpty()) return null
        val body = try {
            transport.get("$baseUrl/isbn/${encode(cleaned)}.json")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        val root = JsonMini.parse(body) as? Map<*, *> ?: return null
        return root.toIsbnBook()
    }

    private fun Map<*, *>.toSearchBook(): OpenLibraryBook? {
        val title = this["title"] as? String ?: return null
        val (isbn13, isbn10) = splitIsbns(stringList(this["isbn"]))
        return OpenLibraryBook(
            title = title,
            authors = stringList(this["author_name"]),
            firstPublishYear = (this["first_publish_year"] as? Double)?.toInt(),
            isbn13 = isbn13,
            isbn10 = isbn10,
            languages = stringList(this["language"]),
            coverUrl = coverUrlFor(isbn13),
        )
    }

    private fun Map<*, *>.toIsbnBook(): OpenLibraryBook {
        val (isbn13, isbn10) = splitIsbns(stringList(this["isbn_13"]) + stringList(this["isbn_10"]))
        return OpenLibraryBook(
            title = this["title"] as? String ?: "",
            authors = nameList(this["authors"]),
            firstPublishYear = (this["publish_date"] as? String)?.let { YEAR.find(it)?.value?.toIntOrNull() },
            isbn13 = isbn13,
            isbn10 = isbn10,
            languages = languageList(this["languages"]),
            coverUrl = coverUrlFor(isbn13),
        )
    }

    /**
     * Picks the ISBN-13 (preferring a `978`-prefixed one, then any 13-digit value) and the
     * ISBN-10 from a raw list. Hyphens are stripped; check digits are not validated — this is
     * enrichment, not cataloguing, and Open Library is the authority either way.
     */
    private fun splitIsbns(raw: List<String>): Pair<String?, String?> {
        val cleaned = raw.map { it.replace("-", "").replace(" ", "").trim() }.filter { it.isNotEmpty() }
        val isbn13 = cleaned.firstOrNull { it.length == 13 && it.startsWith("978") }
            ?: cleaned.firstOrNull { it.length == 13 }
        val isbn10 = cleaned.firstOrNull { it.length == 10 }
            ?: cleaned.firstOrNull { it.length != 13 }
        return isbn13 to isbn10
    }

    private fun coverUrlFor(isbn13: String?): String? =
        isbn13?.let { "https://covers.openlibrary.org/b/isbn/$it-M.jpg" }

    private fun stringList(value: Any?): List<String> =
        (value as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    /**
     * The ISBN endpoint nests authors as objects (`{"name": "…"}`) where the search endpoint
     * uses plain strings; accept both shapes so neither endpoint can surprise the caller.
     */
    private fun nameList(value: Any?): List<String> =
        (value as? List<*>)?.mapNotNull { entry ->
            when (entry) {
                is String -> entry.takeIf { it.isNotBlank() }
                is Map<*, *> -> (entry["name"] as? String)?.takeIf { it.isNotBlank() }
                else -> null
            }
        } ?: emptyList()

    /** ISBN-endpoint languages arrive as `[{ "key": "/languages/ara" }]`; keep the bare code. */
    private fun languageList(value: Any?): List<String> =
        (value as? List<*>)?.mapNotNull { entry ->
            when (entry) {
                is String -> entry.takeIf { it.isNotBlank() }
                is Map<*, *> -> ((entry["name"] as? String)
                    ?: (entry["key"] as? String)?.substringAfterLast('/'))
                    ?.takeIf { it.isNotBlank() }
                else -> null
            }
        } ?: emptyList()

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private companion object {
        val YEAR = Regex("""\d{4}""")
    }
}
