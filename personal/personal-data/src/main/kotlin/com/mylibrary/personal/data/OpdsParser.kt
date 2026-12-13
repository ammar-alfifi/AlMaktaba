package com.mylibrary.personal.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URI

/** One `<link>` of an OPDS feed or entry. [href] is kept exactly as the catalog wrote it. */
data class OpdsLink(
    val href: String,
    val title: String?,
    val rel: String?,
    val type: String?,
)

/** One `<entry>` of an OPDS feed. */
data class OpdsEntry(
    val id: String?,
    val title: String,
    val authors: List<String>,
    val summary: String?,
    val updated: String?,
    val links: List<OpdsLink>,
) {
    /**
     * Links a reader can actually download a book from: an OPDS acquisition relation
     * (`http://opds-spec.org/acquisition…`, including the `…/open-access` variants) or a known
     * book MIME type, whatever relation the catalog chose to label it with.
     */
    val acquisitionLinks: List<OpdsLink>
        get() = links.filter {
            it.rel?.startsWith("http://opds-spec.org/acquisition") == true ||
                it.type in ACQUISITION_TYPES
        }

    /** The catalog's cover thumbnail for this entry, if it offered one. */
    val thumbnailLink: OpdsLink?
        get() = links.firstOrNull { it.rel == "http://opds-spec.org/image/thumbnail" }

    private companion object {
        val ACQUISITION_TYPES = setOf("application/epub+zip", "application/pdf", "application/x-cbz")
    }
}

/** A parsed OPDS acquisition/navigation feed. */
data class OpdsFeed(
    val title: String?,
    val entries: List<OpdsEntry>,
    val links: List<OpdsLink>,
    val searchLink: OpdsLink?,
)

/**
 * Parses OPDS (Atom-based) catalogs with jsoup's XML parser.
 *
 * The parser is deliberately forgiving about namespaces: catalogs in the wild mix the Atom
 * default namespace with `dc:`/`opds:` prefixes, so elements are matched by local name
 * (the part after any `:`) rather than by their raw qualified tag. Hrefs are returned raw;
 * resolving them against the catalog URL is [resolve]'s job, because only the caller knows
 * the URL the feed was fetched from.
 */
object OpdsParser {

    /** Parses [xml] into an [OpdsFeed]. A document with no `<feed>` yields an empty feed. */
    fun parse(xml: String): OpdsFeed {
        val document = Jsoup.parse(xml, "", Parser.xmlParser())
        val feed = document.getElementsByTag("feed").firstOrNull()
            ?: document.children().firstOrNull { it.localName() == "feed" }
            ?: return OpdsFeed(title = null, entries = emptyList(), links = emptyList(), searchLink = null)

        val links = feed.directChildren("link").map { it.toLink() }
        return OpdsFeed(
            title = feed.directChildren("title").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() },
            entries = feed.directChildren("entry").map { it.toEntry() },
            links = links,
            searchLink = links.firstOrNull { it.rel == "search" },
        )
    }

    /**
     * Resolves a possibly-relative [href] against the catalog's [baseUrl]. Falls back to [href]
     * unchanged when either side is not a usable URI — a slightly wrong link the user can see
     * beats a crash on a catalog written by nobody in particular.
     */
    fun resolve(href: String, baseUrl: String): String = try {
        URI(baseUrl).resolve(href).toString()
    } catch (_: Exception) {
        href
    }

    private fun Element.toEntry(): OpdsEntry {
        val authors = buildList {
            for (author in directChildren("author")) {
                // OPDS: <author><name>…</name></author>. Some catalogs put the name as the
                // author's own text instead; accept either rather than losing the author.
                val name = author.directChildren("name").firstOrNull()?.text()?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: author.text().trim().takeIf { it.isNotEmpty() }
                if (name != null) add(name)
            }
            // Dublin Core feeds name authors with <dc:creator> instead of Atom authors.
            for (creator in directChildren("creator")) {
                creator.text().trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
        return OpdsEntry(
            id = directChildren("id").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() },
            title = directChildren("title").firstOrNull()?.text()?.trim().orEmpty(),
            authors = authors,
            summary = (directChildren("summary").firstOrNull() ?: directChildren("content").firstOrNull())
                ?.text()?.trim()?.takeIf { it.isNotEmpty() },
            updated = directChildren("updated").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() },
            links = directChildren("link").map { it.toLink() },
        )
    }

    private fun Element.toLink(): OpdsLink = OpdsLink(
        href = attr("href"),
        title = attr("title").takeIf { it.isNotBlank() },
        rel = attr("rel").takeIf { it.isNotBlank() },
        type = attr("type").takeIf { it.isNotBlank() },
    )

    /** Direct child elements whose local tag name is [name] (namespace prefix, if any, ignored). */
    private fun Element.directChildren(name: String): List<Element> =
        children().filter { it.localName() == name }

    private fun Element.localName(): String = tagName().substringAfter(':')
}
