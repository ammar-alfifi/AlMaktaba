package com.mylibrary.personal.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.IOException

/** JsonMini: the shapes OpenLibrary and source definitions actually contain. */
class JsonMiniTest {

    @Test
    fun `parses a nested document with every value kind`() {
        val parsed = JsonMini.parse("""{"a":[1,2.5,true,null,"x\nSA"], "b":{"c":"كتاب"}}""")
        assertThat(parsed).isEqualTo(
            mapOf<String, Any?>(
                "a" to listOf(1.0, 2.5, true, null, "x\nSA"),
                "b" to mapOf("c" to "كتاب"),
            ),
        )
    }

    @Test
    fun `parses scalars, empty containers and surrounding whitespace`() {
        assertThat(JsonMini.parse("  42  ")).isEqualTo(42.0)
        assertThat(JsonMini.parse("-1.5e3")).isEqualTo(-1500.0)
        assertThat(JsonMini.parse(""" "hi" """)).isEqualTo("hi")
        assertThat(JsonMini.parse("true")).isEqualTo(true)
        assertThat(JsonMini.parse("null")).isEqualTo(null)
        assertThat(JsonMini.parse("{}")).isEqualTo(emptyMap<String, Any?>())
        assertThat(JsonMini.parse("[]")).isEqualTo(emptyList<Any?>())
    }

    @Test
    fun `decodes unicode escapes including surrogate pairs`() {
        // ك = U+0643; the pair D83D DE00 is the single code point U+1F600.
        assertThat(JsonMini.parse("\"\\u0643تاب\"")).isEqualTo("كتاب")
        assertThat(JsonMini.parse("\"\\uD83D\\uDE00\"")).isEqualTo("😀")
        assertThat(JsonMini.parse(""" "a\"b\\c\/d\te" """)).isEqualTo("a\"b\\c/d\te")
    }

    @Test
    fun `escapes strings for writing`() {
        assertThat(JsonMini.escapeJsonString("a\"b\nكتاب")).isEqualTo("\"a\\\"b\\nكتاب\"")
        assertThat(JsonMini.escapeJsonString("")).isEqualTo("\"\"")
        // Round-trip: what we write, we can read back.
        val original = "line\n\"quoted\" \\ tab\t"
        assertThat(JsonMini.parse(JsonMini.escapeJsonString(original))).isEqualTo(original)
    }

    @Test
    fun `malformed input throws`() {
        val malformed = listOf(
            "",
            "{",
            """{"a":}""",
            """{"a" 1}""",
            "[1,]",
            """{"a":1,}""",
            "\"unterminated",
            """{"a":1} trailing""",
            "tru",
            "01",
            "-",
            "1.",
            "\"bad \\x escape\"",
            "\"\\u12zz\"",
            "\"\\uD83D lone high surrogate\"",
        )
        for (input in malformed) {
            var threw = false
            try {
                JsonMini.parse(input)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            com.google.common.truth.Truth.assertWithMessage("input %s should not parse", input).that(threw).isTrue()
        }
    }
}

/** OpdsParser against a hand-written OPDS 1.1 acquisition catalog. */
class OpdsParserTest {

    private val catalogXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom" xmlns:dc="http://purl.org/dc/terms/">
          <title>مكتبة مفتوحة</title>
          <id>urn:opds:catalog</id>
          <updated>2024-05-01T00:00:00Z</updated>
          <link rel="search" type="application/opensearchdescription+xml"
                href="/opds/search?q={searchTerms}" title="Search"/>
          <link rel="self" type="application/atom+xml;profile=opds-catalog" href="/opds/main"/>
          <entry>
            <title>The Left Hand of Darkness</title>
            <id>urn:isbn:9780441478125</id>
            <updated>2024-04-01T12:00:00Z</updated>
            <summary>A classic of science fiction.</summary>
            <author><name>Ursula K. Le Guin</name></author>
            <dc:creator>U. K. Le Guin</dc:creator>
            <link rel="http://opds-spec.org/acquisition" type="application/epub+zip"
                  href="books/left-hand.epub" title="EPUB"/>
            <link rel="http://opds-spec.org/image/thumbnail" type="image/jpeg"
                  href="/covers/left-hand.jpg"/>
          </entry>
          <entry>
            <title>Fiction</title>
            <id>urn:opds:genre:fiction</id>
            <link rel="subsection" type="application/atom+xml;profile=opds-catalog"
                  href="/opds/fiction"/>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun `parses feed title, links and the search link`() {
        val feed = OpdsParser.parse(catalogXml)
        assertThat(feed.title).isEqualTo("مكتبة مفتوحة")
        assertThat(feed.links).hasSize(2)
        assertThat(feed.searchLink?.href).isEqualTo("/opds/search?q={searchTerms}")
        assertThat(feed.entries).hasSize(2)
    }

    @Test
    fun `parses an acquisition entry with author, creator, thumbnail and epub link`() {
        val entry = OpdsParser.parse(catalogXml).entries[0]
        assertThat(entry.title).isEqualTo("The Left Hand of Darkness")
        assertThat(entry.id).isEqualTo("urn:isbn:9780441478125")
        assertThat(entry.summary).isEqualTo("A classic of science fiction.")
        assertThat(entry.updated).isEqualTo("2024-04-01T12:00:00Z")
        assertThat(entry.authors).containsExactly("Ursula K. Le Guin", "U. K. Le Guin").inOrder()
        assertThat(entry.acquisitionLinks).hasSize(1)
        assertThat(entry.acquisitionLinks[0].href).isEqualTo("books/left-hand.epub")
        assertThat(entry.thumbnailLink?.href).isEqualTo("/covers/left-hand.jpg")
    }

    @Test
    fun `a navigation entry has no acquisition links`() {
        val entry = OpdsParser.parse(catalogXml).entries[1]
        assertThat(entry.title).isEqualTo("Fiction")
        assertThat(entry.acquisitionLinks).isEmpty()
        assertThat(entry.thumbnailLink).isNull()
    }

    @Test
    fun `resolves relative hrefs against the catalog url and falls back on garbage`() {
        assertThat(OpdsParser.resolve("books/left-hand.epub", "https://example.org/opds/main"))
            .isEqualTo("https://example.org/opds/books/left-hand.epub")
        assertThat(OpdsParser.resolve("/covers/x.jpg", "https://example.org/opds/main"))
            .isEqualTo("https://example.org/covers/x.jpg")
        assertThat(OpdsParser.resolve("https://other.example/abs.epub", "https://example.org/opds/"))
            .isEqualTo("https://other.example/abs.epub")
        assertThat(OpdsParser.resolve("books/x.epub", "not a url")).isEqualTo("books/x.epub")
    }

    @Test
    fun `a document with no feed parses as an empty feed`() {
        val feed = OpdsParser.parse("<html><body>nope</body></html>")
        assertThat(feed.title).isNull()
        assertThat(feed.entries).isEmpty()
        assertThat(feed.searchLink).isNull()
    }
}

/** A transport that records the requested URL and returns canned bodies by URL match. */
private class FakeGetTransport(
    private val responder: (String) -> String,
) : HttpGetTransport {
    val requestedUrls = mutableListOf<String>()

    override suspend fun get(url: String): String {
        requestedUrls += url
        return responder(url)
    }
}

/** OpenLibraryClient mapping, both endpoints, with canned responses. */
class OpenLibraryClientTest {

    private val searchJson = """
        {
          "numFound": 2,
          "docs": [
            {
              "title": "The Left Hand of Darkness",
              "author_name": ["Ursula K. Le Guin"],
              "first_publish_year": 1969,
              "isbn": ["0441478123", "9780441478125"],
              "language": ["eng"]
            },
            {
              "title": "كتاب مجهول",
              "isbn": ["123456789X"],
              "language": ["ara"]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `search maps docs and derives the cover url from the isbn 13`() = runBlocking {
        val transport = FakeGetTransport { searchJson }
        val client = OpenLibraryClient(transport = transport, baseUrl = "https://openlibrary.org")

        val books = client.searchByTitle("left hand", author = "Le Guin", limit = 5)

        assertThat(books).hasSize(2)
        val first = books[0]
        assertThat(first.title).isEqualTo("The Left Hand of Darkness")
        assertThat(first.authors).containsExactly("Ursula K. Le Guin")
        assertThat(first.firstPublishYear).isEqualTo(1969)
        assertThat(first.isbn13).isEqualTo("9780441478125")
        assertThat(first.isbn10).isEqualTo("0441478123")
        assertThat(first.languages).containsExactly("eng")
        assertThat(first.coverUrl)
            .isEqualTo("https://covers.openlibrary.org/b/isbn/9780441478125-M.jpg")

        // Missing fields degrade instead of failing the whole search.
        val second = books[1]
        assertThat(second.authors).isEmpty()
        assertThat(second.firstPublishYear).isNull()
        assertThat(second.isbn13).isNull()
        assertThat(second.isbn10).isEqualTo("123456789X")
        assertThat(second.coverUrl).isNull()
        assertThat(second.languages).containsExactly("ara")

        val url = transport.requestedUrls.single()
        assertThat(url).startsWith("https://openlibrary.org/search.json?q=")
        assertThat(url).contains("title+left+hand+author+Le+Guin")
        assertThat(url).contains("fields=title,author_name,first_publish_year,isbn,language")
        assertThat(url).contains("limit=5")
    }

    @Test
    fun `search without an author omits the author field`() = runBlocking {
        val transport = FakeGetTransport { searchJson }
        OpenLibraryClient(transport = transport).searchByTitle("dune")
        assertThat(transport.requestedUrls.single()).contains("q=title+dune&")
    }

    private val isbnJson = """
        {
          "title": "The Left Hand of Darkness",
          "authors": [{"name": "Ursula K. Le Guin", "key": "/authors/OL123A"}],
          "publish_date": "October 1969",
          "isbn_13": ["9780441478125"],
          "isbn_10": ["0441478123"],
          "languages": [{"key": "/languages/eng"}]
        }
    """.trimIndent()

    @Test
    fun `byIsbn reads object authors, isbn arrays and the publish year`() = runBlocking {
        val transport = FakeGetTransport { isbnJson }
        val book = OpenLibraryClient(transport = transport).byIsbn("978-0-441-47812-5")

        assertThat(transport.requestedUrls.single())
            .isEqualTo("https://openlibrary.org/isbn/9780441478125.json")
        assertThat(book).isNotNull()
        assertThat(book!!.title).isEqualTo("The Left Hand of Darkness")
        assertThat(book.authors).containsExactly("Ursula K. Le Guin")
        assertThat(book.firstPublishYear).isEqualTo(1969)
        assertThat(book.isbn13).isEqualTo("9780441478125")
        assertThat(book.isbn10).isEqualTo("0441478123")
        assertThat(book.languages).containsExactly("eng")
        assertThat(book.coverUrl)
            .isEqualTo("https://covers.openlibrary.org/b/isbn/9780441478125-M.jpg")
    }

    @Test
    fun `byIsbn also accepts plain-string authors`() = runBlocking {
        val json = """{"title":"T","authors":["A One","A Two"],"publish_date":"2001"}"""
        val book = OpenLibraryClient(transport = FakeGetTransport { json }).byIsbn("123456789X")
        assertThat(book!!.authors).containsExactly("A One", "A Two").inOrder()
        assertThat(book.firstPublishYear).isEqualTo(2001)
        assertThat(book.isbn13).isNull()
        assertThat(book.coverUrl).isNull()
    }

    @Test
    fun `byIsbn returns null when the transport fails`() = runBlocking {
        val failing = OpenLibraryClient(transport = FakeGetTransport { throw IOException("404") })
        assertThat(failing.byIsbn("0000000000")).isNull()
        assertThat(failing.byIsbn("")).isNull()
    }
}

/** Declarative sources: JSON round-trip, validation, and HTML extraction. */
class DeclarativeSourceTest {

    private val sampleJson = """
        {
          "name": "Example Books",
          "baseUrl": "https://example.org",
          "searchUrlTemplate": "https://example.org/search?q={query}",
          "chapterLinkCss": "a.chapter",
          "chapterTitleCss": "span.t",
          "contentCss": "div.content",
          "nextPageCss": "a.next",
          "language": "ar"
        }
    """.trimIndent()

    private val definition = DeclarativeSourceParser.parse(sampleJson)

    @Test
    fun `parses a full definition`() {
        assertThat(definition.name).isEqualTo("Example Books")
        assertThat(definition.chapterTitleCss).isEqualTo("span.t")
        assertThat(definition.nextPageCss).isEqualTo("a.next")
        assertThat(definition.language).isEqualTo("ar")
    }

    @Test
    fun `toJson round-trips through parse and omits nulls`() {
        val reparsed = DeclarativeSourceParser.parse(DeclarativeSourceParser.toJson(definition))
        assertThat(reparsed).isEqualTo(definition)

        val minimal = definition.copy(chapterTitleCss = null, nextPageCss = null, language = null)
        val json = DeclarativeSourceParser.toJson(minimal)
        assertThat(json).doesNotContain("chapterTitleCss")
        assertThat(json).doesNotContain("nextPageCss")
        assertThat(json).doesNotContain("language")
        assertThat(DeclarativeSourceParser.parse(json)).isEqualTo(minimal)
        // Keys come out in declaration order: name first, contentCss after chapterLinkCss.
        assertThat(json.indexOf("\"name\"")).isLessThan(json.indexOf("\"baseUrl\""))
        assertThat(json.indexOf("\"chapterLinkCss\"")).isLessThan(json.indexOf("\"contentCss\""))
    }

    @Test
    fun `a missing required field throws naming the field`() {
        for (missing in listOf("name", "baseUrl", "searchUrlTemplate", "chapterLinkCss", "contentCss")) {
            val broken = sampleJson.replace("\"$missing\":", "\"renamed_$missing\":")
            var message: String? = null
            try {
                DeclarativeSourceParser.parse(broken)
            } catch (expected: IllegalArgumentException) {
                message = expected.message
            }
            com.google.common.truth.Truth.assertWithMessage("removing %s", missing).that(message).contains(missing)
        }
    }

    private val bookPageHtml = """
        <html><body>
          <div class="chapters">
            <a class="chapter" href="/book/1/chapter-1"><span class="t">الفصل الأول</span></a>
            <a class="chapter" href="chapter-2"><span class="t">الفصل الثاني</span></a>
            <a class="chapter"><span class="t">فصل بلا رابط</span></a>
          </div>
          <div class="content"><p>نص الفصل هنا.</p></div>
        </body></html>
    """.trimIndent()

    @Test
    fun `extractChapters uses the title selector and absolutizes urls`() {
        val client = DeclarativeSourceClient(definition)
        val chapters = client.extractChapters(bookPageHtml, "https://example.org/book/1")

        assertThat(chapters).hasSize(2) // the href-less link is skipped
        assertThat(chapters[0].title).isEqualTo("الفصل الأول")
        assertThat(chapters[0].url).isEqualTo("https://example.org/book/1/chapter-1")
        assertThat(chapters[1].title).isEqualTo("الفصل الثاني")
        assertThat(chapters[1].url).isEqualTo("https://example.org/book/chapter-2")
    }

    @Test
    fun `extractChapters falls back to link text without a title selector`() {
        val client = DeclarativeSourceClient(definition.copy(chapterTitleCss = null))
        val chapters = client.extractChapters(bookPageHtml, "https://example.org/book/1")
        assertThat(chapters.map { it.title }).containsExactly("الفصل الأول", "الفصل الثاني").inOrder()
    }

    @Test
    fun `extractContent returns the inner html of the content element`() {
        val client = DeclarativeSourceClient(definition)
        assertThat(client.extractContent(bookPageHtml)).contains("نص الفصل هنا.")
        assertThat(client.extractContent("<p>nothing here</p>")).isEmpty()
    }

    @Test
    fun `searchUrl encodes the query into the template`() {
        val client = DeclarativeSourceClient(definition)
        assertThat(client.searchUrl("left hand")).isEqualTo("https://example.org/search?q=left+hand")
        assertThat(client.searchUrl("كتاب")).doesNotContain("كتاب") // encoded, not raw Arabic
    }
}

/** WebDavHeaders: pure wire-format helpers, no server needed. */
class WebDavHeadersTest {

    @Test
    fun `basic auth header is base64 of user colon pass`() {
        assertThat(WebDavHeaders.basicAuthHeader("u", "p")).isEqualTo("Basic dTpw")
        assertThat(WebDavHeaders.basicAuthHeader("", "")).isEqualTo("Basic Og==")
    }

    @Test
    fun `etag headers pass through quoted values and omit empties`() {
        assertThat(WebDavHeaders.ifNoneMatch("\"abc\"")).isEqualTo("\"abc\"")
        assertThat(WebDavHeaders.ifMatch("W/\"abc\"")).isEqualTo("W/\"abc\"")
        assertThat(WebDavHeaders.ifNoneMatch(null)).isNull()
        assertThat(WebDavHeaders.ifMatch("  ")).isNull()
    }
}
