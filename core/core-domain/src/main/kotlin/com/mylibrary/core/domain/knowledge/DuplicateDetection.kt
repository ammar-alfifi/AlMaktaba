package com.mylibrary.core.domain.knowledge

import com.mylibrary.core.common.ArabicText
import java.io.InputStream
import java.security.MessageDigest

/**
 * Duplicate detection (PLAN Phase 1.2): three stages, increasingly forgiving, with a hard
 * requirement that false merges are ~zero — merging two different books hides one of them, which
 * is far worse than showing a duplicate twice.
 *
 *  1. **Exact**: identical streaming SHA-256 → same file bytes, definitely duplicates.
 *  2. **Fuzzy bibliographic**: normalised title + author equal, year compatible, and page/chapter
 *     counts within 2% (or both unknown). This catches the same edition converted PDF→EPUB.
 *  3. **CBZ samples**: the first/middle/last page-entry hashes match → same scan set.
 *
 * A pair is a duplicate only when a stage *affirmatively* matches; missing data never matches.
 */
object DuplicateDetection {

    /** Everything a duplicate decision is allowed to look at. All fields optional except title. */
    data class Fingerprint(
        val sha256: String? = null,
        val title: String,
        val author: String? = null,
        val year: Int? = null,
        val contentCount: Int? = null,
        val sampleFingerprint: String? = null,
    )

    /** Streaming SHA-256 (lowercase hex). Reads in 8 KiB chunks; never loads the file. */
    fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return digest.digest().toHex()
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    /**
     * Sample fingerprint of a comic archive from its page-entry hashes: first, middle and last
     * (deduplicated). Two archives of the same scans agree even after re-zipping/re-compressing.
     */
    fun cbzSampleFingerprint(pageEntryHashes: List<String>): String? {
        if (pageEntryHashes.isEmpty()) return null
        val samples = linkedSetOf(
            pageEntryHashes.first(),
            pageEntryHashes[pageEntryHashes.size / 2],
            pageEntryHashes.last(),
        )
        return sha256Hex(samples.joinToString("|").toByteArray(Charsets.UTF_8))
    }

    /** True when [a] and [b] should be offered as duplicates of each other. */
    fun areDuplicates(a: Fingerprint, b: Fingerprint): Boolean {
        if (a.sha256 != null && b.sha256 != null && a.sha256 == b.sha256) return true
        if (a.sampleFingerprint != null && b.sampleFingerprint != null &&
            a.sampleFingerprint == b.sampleFingerprint
        ) {
            return true
        }
        return fuzzyMatch(a, b)
    }

    private fun fuzzyMatch(a: Fingerprint, b: Fingerprint): Boolean {
        val titleA = normalised(a.title)
        val titleB = normalised(b.title)
        if (titleA.isEmpty() || titleA != titleB) return false

        val authorA = a.author?.let(::normalised).orEmpty()
        val authorB = b.author?.let(::normalised).orEmpty()
        // Unknown author on either side is not evidence: require both known and equal, or one
        // side known and the other a substring of it (initials vs full name is common).
        if (authorA.isEmpty() != authorB.isEmpty()) return false
        if (authorA.isNotEmpty() && authorA != authorB &&
            authorA !in authorB && authorB !in authorA
        ) {
            return false
        }

        if (a.year != null && b.year != null && a.year != b.year) return false

        val countA = a.contentCount
        val countB = b.contentCount
        if (countA != null && countB != null && countA > 0 && countB > 0) {
            val ratio = maxOf(countA, countB).toDouble() / minOf(countA, countB).toDouble()
            if (ratio > MAX_COUNT_RATIO || kotlin.math.abs(countA - countB) > 2) return false
        }
        return true
    }

    /**
     * Groups [items] into duplicate clusters (union-find over pairwise matches). Input order is
     * preserved within groups; singleton groups are dropped — callers want pairs to merge, not
     * the whole library re-listed.
     */
    fun <T> duplicateGroups(items: List<T>, fingerprint: (T) -> Fingerprint): List<List<T>> {
        val parent = IntArray(items.size) { it }
        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) root = parent[root]
            var cur = x
            while (parent[cur] != root) {
                val next = parent[cur]; parent[cur] = root; cur = next
            }
            return root
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[maxOf(ra, rb)] = minOf(ra, rb)
        }
        val prints = items.map(fingerprint)
        for (i in prints.indices) {
            for (j in i + 1 until prints.size) {
                if (areDuplicates(prints[i], prints[j])) union(i, j)
            }
        }
        return items.indices.groupBy(::find).values
            .filter { it.size > 1 }
            .map { group -> group.sorted().map { items[it] } }
    }

    private fun normalised(value: String): String =
        ArabicText.normalizeForSearch(value).trim()

    private fun ByteArray.toHex(): String =
        joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private const val BUFFER_BYTES = 8192

    /** Page counts may differ by a front-matter page or two after conversion, never by 2%+. */
    private const val MAX_COUNT_RATIO = 1.02
}
