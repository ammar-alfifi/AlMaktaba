package com.mylibrary.core.domain

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.domain.model.DailyReadingStats
import com.mylibrary.core.domain.knowledge.DuplicateDetection
import com.mylibrary.core.domain.knowledge.Flashcard
import com.mylibrary.core.domain.knowledge.HlcTimestamp
import com.mylibrary.core.domain.knowledge.HybridLogicalClock
import com.mylibrary.core.domain.knowledge.MetadataClaim
import com.mylibrary.core.domain.knowledge.MetadataMerge
import com.mylibrary.core.domain.knowledge.ProgressResolution
import com.mylibrary.core.domain.knowledge.SyncMerge
import com.mylibrary.core.domain.knowledge.TextCleanRule
import com.mylibrary.core.domain.knowledge.TextCleanRules
import com.mylibrary.core.domain.model.Bookmark
import com.mylibrary.core.domain.model.Creator
import com.mylibrary.core.domain.model.CreatorRole
import com.mylibrary.core.domain.model.GestureBindings
import com.mylibrary.core.domain.model.Identifier
import com.mylibrary.core.domain.model.LocatorKind
import com.mylibrary.core.domain.model.PageTurnEffect
import com.mylibrary.core.domain.model.ReaderGesture
import com.mylibrary.core.domain.model.ReaderProfile
import com.mylibrary.core.domain.model.ReaderSettings
import com.mylibrary.core.domain.model.ReadingLocator
import com.mylibrary.core.domain.model.ReadingPosition
import com.mylibrary.core.domain.model.ReadingSession
import com.mylibrary.core.domain.model.UniversalLocator
import org.junit.Test

class KnowledgeDomainTest {

    // ---------- UniversalLocator ----------

    @Test
    fun universalLocatorRoundTrips() {
        val locator = UniversalLocator(
            workId = 7, editionId = 3, kind = LocatorKind.CHAPTER_CHAR,
            anchor = "chapter=2&offset=450", paragraphFingerprint = "abc123", percent = 0.42f,
        )
        assertThat(UniversalLocator.parse(locator.encoded())).isEqualTo(locator)
    }

    @Test
    fun universalLocatorAnchorMayContainSeparator() {
        val locator = UniversalLocator.percentOnly(workId = 1, percent = 0.5f)
            .copy(anchor = "a|b|c")
        assertThat(UniversalLocator.parse(locator.encoded())?.anchor).isEqualTo("a|b|c")
    }

    @Test
    fun universalLocatorRejectsGarbage() {
        assertThat(UniversalLocator.parse("nonsense")).isNull()
        assertThat(UniversalLocator.parse("1|x|-|CFI|-|-|epubcfi(/6)")).isNull()
        assertThat(UniversalLocator.parse("1|5|-|NOPE|-|-|x")).isNull()
    }

    @Test
    fun universalLocatorFromReadingLocatorFingerprintsParagraph() {
        val a = UniversalLocator.fromReadingLocator(
            bookId = 9,
            locator = ReadingLocator.Reflowable(chapterIndex = 1, charOffset = 40),
            percent = 0.1f,
            paragraphText = "الكِتابُ كبيرٌ",
        )
        val b = UniversalLocator.fromReadingLocator(
            bookId = 10,
            locator = ReadingLocator.Reflowable(chapterIndex = 1, charOffset = 40),
            percent = 0.1f,
            paragraphText = "الكتاب كبير",
        )
        // Same paragraph, different diacritics/surface -> same fingerprint (cross-edition match).
        assertThat(a.kind).isEqualTo(LocatorKind.CHAPTER_CHAR)
        assertThat(a.paragraphFingerprint).isEqualTo(b.paragraphFingerprint)
        assertThat(a.paragraphFingerprint).hasLength(64)
    }

    @Test
    fun pagedLocatorWithBubbleUsesBubbleKind() {
        val locator = UniversalLocator.fromReadingLocator(
            bookId = 3, locator = ReadingLocator.Paged(7), bubbleId = 2,
        )
        assertThat(locator.kind).isEqualTo(LocatorKind.CBZ_PAGE_BUBBLE)
        assertThat(locator.anchor).isEqualTo("page=7&bubble=2")
    }

    // ---------- HLC ----------

    @Test
    fun hlcIsMonotonicUnderFrozenClock() {
        val clock = HybridLogicalClock("phone", wallClockMs = { 1000L })
        val a = clock.now(); val b = clock.now(); val c = clock.now()
        assertThat(a).isLessThan(b)
        assertThat(b).isLessThan(c)
        assertThat(a.physicalMs).isEqualTo(1000L)
        assertThat(a.counter).isEqualTo(0)
        assertThat(c.counter).isEqualTo(2)
    }

    @Test
    fun hlcObservePullsClockPastRemote() {
        var wall = 1000L
        val clock = HybridLogicalClock("phone") { wall }
        clock.now()
        val remote = HlcTimestamp(9999L, 5, "eink")
        val observed = clock.observe(remote)
        assertThat(observed).isGreaterThan(remote)
        assertThat(clock.now()).isGreaterThan(observed)
        wall = 2000L // wall clock still behind the remote physical time
        assertThat(clock.now().physicalMs).isEqualTo(9999L)
    }

    @Test
    fun hlcStringRoundTrip() {
        val ts = HlcTimestamp(12345L, 3, "dev-1")
        assertThat(HlcTimestamp.parse(ts.toString())).isEqualTo(ts)
        assertThat(HlcTimestamp.parse("junk")).isNull()
        assertThat(HlcTimestamp.parse("1.2.")).isNull()
    }

    @Test
    fun hlcSanitisesDeviceId() {
        assertThat(HybridLogicalClock("my phone!").deviceId).isEqualTo("my_phone_")
    }

    // ---------- SyncMerge ----------

    private fun position(percent: Float, locator: ReadingLocator = ReadingLocator.Paged(10)) =
        ReadingPosition(bookId = 1, locator = locator, percent = percent, updatedAt = 0L)

    @Test
    fun progressSamePlaceNewerWins() {
        val local = position(0.5f)
        val remote = position(0.5f)
        val resolution = SyncMerge.resolveProgress(
            local, HlcTimestamp(100L, 0, "a"), remote, HlcTimestamp(200L, 0, "b"),
        )
        assertThat(resolution).isInstanceOf(ProgressResolution.TakeRemote::class.java)
    }

    @Test
    fun progressDominantNewerWins() {
        val local = position(0.8f)
        val remote = position(0.4f)
        val resolution = SyncMerge.resolveProgress(
            local, HlcTimestamp(200L, 0, "a"), remote, HlcTimestamp(100L, 0, "b"),
        )
        assertThat(resolution).isInstanceOf(ProgressResolution.TakeLocal::class.java)
    }

    @Test
    fun progressDivergedBranches() {
        // Local read further but earlier; remote is less far but written later -> divergent.
        val local = position(0.8f)
        val remote = position(0.4f)
        val resolution = SyncMerge.resolveProgress(
            local, HlcTimestamp(100L, 0, "a"), remote, HlcTimestamp(200L, 0, "b"),
        )
        assertThat(resolution).isInstanceOf(ProgressResolution.Branched::class.java)
    }

    @Test
    fun bookmarksUnionAndTombstoneWins() {
        val one = Bookmark(id = 1, bookId = 1, locator = ReadingLocator.Paged(1))
        val two = Bookmark(id = 2, bookId = 1, locator = ReadingLocator.Paged(2))
        val merged = SyncMerge.mergeBookmarks(listOf(one), listOf(two), tombstonedIds = setOf(1L))
        assertThat(merged.map { it.id }).containsExactly(2L)
    }

    // ---------- ReaderProfile / gestures ----------

    @Test
    fun profileOverridesOnlySetFields() {
        val profile = ReaderProfile(
            scopeKey = ReaderProfile.bookScope(1),
            fontScale = 1.4f,
            pageTurnEffect = PageTurnEffect.FADE,
        )
        val applied = profile.applyTo(ReaderSettings.Default)
        assertThat(applied.fontScale).isEqualTo(1.4f)
        assertThat(applied.pageTurnEffect).isEqualTo(PageTurnEffect.FADE)
        assertThat(applied.lineHeightScale).isEqualTo(ReaderSettings.Default.lineHeightScale)
    }

    @Test
    fun bubbleZoomDoubleTapIsProtected() {
        val bindings = mapOf(ReaderGesture.DOUBLE_TAP.name to "NONE")
        val resolved = GestureBindings.resolve(ReaderGesture.DOUBLE_TAP, bindings, bubbleZoomEnabled = true)
        assertThat(resolved.name).isEqualTo("BUBBLE_ZOOM")
        val unprotected = GestureBindings.resolve(ReaderGesture.DOUBLE_TAP, bindings, bubbleZoomEnabled = false)
        assertThat(unprotected.name).isEqualTo("NONE")
    }

    @Test
    fun unknownGestureBindingFallsBackToDefault() {
        val resolved = GestureBindings.resolve(
            ReaderGesture.TAP_CENTER, mapOf("TAP_CENTER" to "BOGUS"), bubbleZoomEnabled = false,
        )
        assertThat(resolved.name).isEqualTo("TOGGLE_TOOLBAR")
    }

    // ---------- Sessions ----------

    @Test
    fun sessionStatsSumPerDay() {
        val day = DailyReadingStats.DAY_MS
        val sessions = listOf(
            ReadingSession(bookId = 1, startedAtEpochMs = day + 1000, endedAtEpochMs = day + 61_000, unitsRead = 5),
            ReadingSession(bookId = 2, startedAtEpochMs = day + 2000, endedAtEpochMs = day + 32_000, unitsRead = 3),
            ReadingSession(bookId = 1, startedAtEpochMs = 2 * day, endedAtEpochMs = 2 * day + 10_000, unitsRead = 1),
        )
        val stats = DailyReadingStats.summarize(sessions, nowEpochMs = 3 * day)
        assertThat(stats).hasSize(2)
        assertThat(stats[0].totalMs).isEqualTo(90_000L)
        assertThat(stats[0].unitsRead).isEqualTo(8)
        assertThat(stats[0].sessions).isEqualTo(2)
        assertThat(stats[1].epochDay).isEqualTo(2L)
    }

    // ---------- DuplicateDetection ----------

    @Test
    fun sha256KnownVector() {
        assertThat(DuplicateDetection.sha256Hex("abc".toByteArray()))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun exactHashDuplicates() {
        val a = DuplicateDetection.Fingerprint(sha256 = "x", title = "A")
        val b = DuplicateDetection.Fingerprint(sha256 = "x", title = "B (renamed)")
        assertThat(DuplicateDetection.areDuplicates(a, b)).isTrue()
    }

    @Test
    fun fuzzyRequiresSameAuthorAndCompatibleCounts() {
        val a = DuplicateDetection.Fingerprint(title = "الكتاب الكبير", author = "أحمد", year = 2020, contentCount = 300)
        val same = DuplicateDetection.Fingerprint(title = "الكتاب الكبير", author = "احمد", year = 2020, contentCount = 301)
        val otherAuthor = DuplicateDetection.Fingerprint(title = "الكتاب الكبير", author = "محمود", year = 2020, contentCount = 300)
        val otherYear = DuplicateDetection.Fingerprint(title = "الكتاب الكبير", author = "أحمد", year = 1999, contentCount = 300)
        val otherCount = DuplicateDetection.Fingerprint(title = "الكتاب الكبير", author = "أحمد", year = 2020, contentCount = 900)
        assertThat(DuplicateDetection.areDuplicates(a, same)).isTrue()
        assertThat(DuplicateDetection.areDuplicates(a, otherAuthor)).isFalse()
        assertThat(DuplicateDetection.areDuplicates(a, otherYear)).isFalse()
        assertThat(DuplicateDetection.areDuplicates(a, otherCount)).isFalse()
    }

    @Test
    fun cbzSampleFingerprintMatches() {
        val a = DuplicateDetection.Fingerprint(
            title = "X", sampleFingerprint = DuplicateDetection.cbzSampleFingerprint(listOf("h1", "h2", "h3", "h4")),
        )
        val b = DuplicateDetection.Fingerprint(
            title = "Y", sampleFingerprint = DuplicateDetection.cbzSampleFingerprint(listOf("h1", "zz", "h3", "h4")),
        )
        assertThat(DuplicateDetection.areDuplicates(a, b)).isTrue()
    }

    @Test
    fun duplicateGroupsClusterTransitively() {
        val items = listOf("a", "b", "c", "d")
        val prints = mapOf(
            "a" to DuplicateDetection.Fingerprint(sha256 = "1", title = "t1"),
            "b" to DuplicateDetection.Fingerprint(sha256 = "1", title = "t2"),
            "c" to DuplicateDetection.Fingerprint(sha256 = "2", title = "t3"),
            "d" to DuplicateDetection.Fingerprint(sha256 = "2", title = "t4"),
        )
        val groups = DuplicateDetection.duplicateGroups(items) { prints.getValue(it) }
        assertThat(groups).containsExactly(listOf("a", "b"), listOf("c", "d")).inOrder()
    }

    // ---------- MetadataMerge ----------

    @Test
    fun declaredMetadataOutranksFilenameGuess() {
        val merged = MetadataMerge.merge(
            listOf(
                MetadataMerge.fromFileName("junk name - some author.epub"),
                MetadataClaim(
                    source = "opf", confidence = 1f, title = "العنوان الحقيقي",
                    creators = listOf(Creator("المؤلف الحقيقي")),
                    identifiers = listOf(Identifier("ISBN13", "9781234567890")),
                ),
            ),
        )
        assertThat(merged.work.title).isEqualTo("العنوان الحقيقي")
        assertThat(merged.work.titleProvenance.source).isEqualTo("opf")
        assertThat(merged.work.creators).hasSize(1)
        assertThat(merged.work.isbn13).isEqualTo("9781234567890")
    }

    @Test
    fun filenamePatterns() {
        val dashed = MetadataMerge.fromFileName("ألف ليلة - الحكواتي.epub")
        assertThat(dashed.title).isEqualTo("ألف ليلة")
        assertThat(dashed.creators.single().name).isEqualTo("الحكواتي")

        val bracketed = MetadataMerge.fromFileName("[نجيب محفوظ] أولاد حارتنا.pdf")
        assertThat(bracketed.title).isEqualTo("أولاد حارتنا")
        assertThat(bracketed.creators.single().name).isEqualTo("نجيب محفوظ")

        val plain = MetadataMerge.fromFileName("some_book.epub")
        assertThat(plain.title).isEqualTo("some book")
        assertThat(plain.creators).isEmpty()
    }

    @Test
    fun txtHeaderAuthor() {
        val claim = MetadataMerge.fromTextHeader("المؤلف: جبران خليل جبران\n\nالنبي…")
        assertThat(claim?.creators?.single()?.name).isEqualTo("جبران خليل جبران")
        assertThat(MetadataMerge.fromTextHeader("no header here")).isNull()
    }

    // ---------- TextCleaning ----------

    @Test
    fun cleanRulesApplyInOrder() {
        val rules = TextCleanRules(
            listOf(
                TextCleanRule("1", "a", "foo", "bar"),
                TextCleanRule("2", "b", "bar", "baz"),
            ),
        )
        assertThat(rules.apply("foo foo")).isEqualTo("baz baz")
    }

    @Test
    fun invalidRegexRuleIsSkippedNotFatal() {
        val rules = TextCleanRules(listOf(TextCleanRule("bad", "bad", "[unclosed", "x")))
        assertThat(rules.apply("keep me")).isEqualTo("keep me")
    }

    @Test
    fun cleanRulesSerializeRoundTrip() {
        val original = TextCleanRules(
            listOf(TextCleanRule("id1", "tab\tname", "a\tb", "x\\ny")),
        )
        val parsed = TextCleanRules.parse(original.serialize())
        assertThat(parsed.rules.single().name).isEqualTo("tab\tname")
        assertThat(parsed.rules.single().pattern).isEqualTo("a\tb")
        assertThat(parsed.rules.single().replacement).isEqualTo("x\\ny")
    }

    @Test
    fun cleanRulesParseJsonArray() {
        val json = """[{"name":"r1","pattern":"\\s+","replacement":" "},{"regex":"x","replace":"y","enabled":"false"}]"""
        val rules = TextCleanRules.fromJsonArray(json)
        assertThat(rules.rules).hasSize(2)
        assertThat(rules.rules[0].apply("a   b")).isEqualTo("a b")
        assertThat(rules.rules[1].enabled).isFalse()
        assertThat(rules.rules[1].apply("x")).isEqualTo("x") // disabled: no-op
    }

    @Test
    fun builtInsDoNotThrow() {
        val cleaned = TextCleanRules.builtIns.apply("كــتاب\n\n\n\nنص")
        assertThat(cleaned).doesNotContain("ـ")
        assertThat(cleaned).doesNotContain("\n\n\n")
    }

    // ---------- Flashcards ----------

    @Test
    fun clozeCardBlanksSelection() {
        val locator = UniversalLocator.percentOnly(1, 0.3f)
        val card = Flashcard.fromSelection(
            bookId = 1, locator = locator, selectedText = "الكتاب",
            paragraphText = "اشتريت الكتاب أمس من المكتبة.",
        )
        assertThat(card.front).isEqualTo("اشتريت ………… أمس من المكتبة.")
        assertThat(card.back).isEqualTo("اشتريت الكتاب أمس من المكتبة.")
        assertThat(card.locator).isEqualTo(locator)
    }
}
