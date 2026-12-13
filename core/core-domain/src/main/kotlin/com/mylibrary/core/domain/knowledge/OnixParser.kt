package com.mylibrary.core.domain.knowledge

import com.mylibrary.core.domain.model.Creator
import com.mylibrary.core.domain.model.CreatorRole
import com.mylibrary.core.domain.model.Identifier

/**
 * A tolerant reader for an ONIX sidecar file (PLAN Phase 1.2, optional extractor).
 *
 * ONIX is the book trade's metadata standard; a `.json`/`.xml` sidecar shipped next to a book
 * still carries publisher-grade data. This parser is deliberately heuristic — regex over the
 * well-known ONIX 3.0 element names, no XML library in the pure domain layer — and it is
 * confidence 0.6: better than a filename guess, weaker than metadata embedded in the book
 * itself. Malformed input yields `null`, never an exception: a sidecar must not stop an import.
 *
 * Handles the shapes that actually occur in sidecars: `TitleText`, `Contributor` composites with
 * `PersonName`/`NamesBeforeKey`+`KeyNames` and `ContributorRole` codes (A01 author, B01 editor,
 * B06 translator, B07 illustrator), `PublisherName`/`ImprintName`, and `ProductIdentifier`
 * pairs (type 15 = ISBN-13, 02 = ISBN-10).
 */
object OnixParser {

    fun parse(xml: String): MetadataClaim? {
        if (xml.isBlank()) return null
        val title = firstTagText(xml, "TitleText") ?: return null

        val creators = Regex("<Contributor>(.*?)</Contributor>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .mapNotNull { match ->
                val block = match.groupValues[1]
                val name = firstTagText(block, "PersonName")
                    ?: joinNames(block)
                    ?: return@mapNotNull null
                val roleCode = firstTagText(block, "ContributorRole")
                Creator(name.trim(), roleFor(roleCode))
            }
            .toList()

        val identifiers = ArrayList<Identifier>()
        Regex("<ProductIdentifier>(.*?)</ProductIdentifier>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .forEach { match ->
                val block = match.groupValues[1]
                val type = firstTagText(block, "ProductIDType")
                val value = firstTagText(block, "IDValue")?.trim() ?: return@forEach
                identifiers += Identifier(
                    scheme = when (type) {
                        "15" -> "ISBN13"
                        "02" -> "ISBN10"
                        else -> "ONIX-$type"
                    },
                    value = value,
                )
            }

        val subjects = Regex("<SubjectCode>([^<]+)</SubjectCode>")
            .findAll(xml)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

        return MetadataClaim(
            source = "onix",
            confidence = 0.6f,
            title = title,
            creators = creators,
            subjects = subjects,
            identifiers = identifiers,
            publisher = firstTagText(xml, "PublisherName") ?: firstTagText(xml, "ImprintName"),
            year = firstTagText(xml, "PublishDate")
                ?.substring(0, 4)
                ?.toIntOrNull(),
        )
    }

    /** `NamesBeforeKey` + `KeyNames` ("أبو العلاء" + "المعري") when no single PersonName exists. */
    private fun joinNames(block: String): String? {
        val before = firstTagText(block, "NamesBeforeKey")
        val key = firstTagText(block, "KeyNames")
        return listOfNotNull(before, key).joinToString(" ").trim().takeIf { it.isNotEmpty() }
    }

    private fun roleFor(code: String?): CreatorRole = when (code?.trim()) {
        "A01" -> CreatorRole.AUTHOR
        "B01" -> CreatorRole.EDITOR
        "B06" -> CreatorRole.TRANSLATOR
        "B07" -> CreatorRole.ILLUSTRATOR
        "B08" -> CreatorRole.COLOURIST
        "B10" -> CreatorRole.PENCILLER
        "B11" -> CreatorRole.INKER
        "E01" -> CreatorRole.NARRATOR
        else -> CreatorRole.OTHER
    }

    private fun firstTagText(xml: String, tag: String): String? =
        Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
}
