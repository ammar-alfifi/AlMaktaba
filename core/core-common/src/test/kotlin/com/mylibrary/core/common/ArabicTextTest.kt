package com.mylibrary.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for [ArabicText.normalize] and the token helpers built on it. */
class ArabicTextNormalizeTest {

    @Test
    fun `diacritics are removed`() {
        // الكِتَابُ -> الكتاب, written with escapes so the diacritics are unambiguous.
        assertEquals("الكتاب", ArabicText.normalize("الكِتَابُ"))
    }

    @Test
    fun `tatweel is removed`() {
        // ك + two tatweel (U+0640) + تاب
        assertEquals("كتاب", ArabicText.normalize("كــتاب"))
    }

    @Test
    fun `hamza and alef forms fold to plain alef and teh marbuta to heh`() {
        assertEquals("احمد وابراهيم وامنه", ArabicText.normalize("أحمد وإبراهيم وآمنة"))
    }

    @Test
    fun `arabic indic digits become ascii`() {
        assertEquals("123", ArabicText.normalize("١٢٣"))
    }

    @Test
    fun `eastern digits become ascii`() {
        // U+06F1, U+06F2, U+06F3
        assertEquals("123", ArabicText.normalize("۱۲۳"))
    }

    @Test
    fun `alef maksura becomes yeh`() {
        assertEquals("موسي", ArabicText.normalize("موسى"))
    }

    @Test
    fun `latin letters are lowercased`() {
        assertEquals("abc", ArabicText.normalize("ABC"))
    }

    @Test
    fun `whitespace is not collapsed by normalize`() {
        assertEquals("كتاب  كبير", ArabicText.normalize("كتاب  كبير"))
    }

    @Test
    fun `tokens are normalized but not stemmed`() {
        assertEquals(
            listOf("الكتاب", "كبير"),
            ArabicText.tokens("الكتابُ كبيرٌ"),
        )
    }

    @Test
    fun `tokens split on punctuation and drop empties`() {
        assertEquals(listOf("كتاب", "كبير"), ArabicText.tokens("كتاب، كبير!"))
    }
}

/**
 * Tests for [ArabicText.lightStem], [ArabicText.normalizeForSearch] and
 * [ArabicText.extractRoot].
 */
class ArabicTextStemTest {

    @Test
    fun `article is stripped`() {
        assertEquals("كتاب", ArabicText.lightStem("الكتاب"))
    }

    @Test
    fun `conjunction and article are stripped whole`() {
        assertEquals("كتاب", ArabicText.lightStem("والكتاب"))
    }

    @Test
    fun `conjunction preposition and article are stripped whole`() {
        assertEquals("كتاب", ArabicText.lightStem("وبالكتاب"))
    }

    @Test
    fun `preposition and article are stripped`() {
        assertEquals("كتاب", ArabicText.lightStem("فالكتاب"))
        assertEquals("كتاب", ArabicText.lightStem("بالكتاب"))
    }

    @Test
    fun `single conjunction is stripped from a long enough word`() {
        assertEquals("كتاب", ArabicText.lightStem("وكتاب"))
        assertEquals("كتاب", ArabicText.lightStem("فكتاب"))
    }

    @Test
    fun `possessive suffixes are stripped`() {
        assertEquals("كتاب", ArabicText.lightStem("كتابهم"))
        assertEquals("كتاب", ArabicText.lightStem("كتابنا"))
        assertEquals("كتاب", ArabicText.lightStem("كتابها"))
        assertEquals("كتاب", ArabicText.lightStem("كتابي"))
    }

    @Test
    fun `plural suffix is stripped after the article`() {
        // المكتبات -> strip ال -> مكتبات -> strip ات -> مكتب
        assertEquals("مكتب", ArabicText.lightStem("المكتبات"))
    }

    @Test
    fun `verb plural suffix is stripped`() {
        assertEquals("يكتب", ArabicText.lightStem("يكتبون"))
    }

    @Test
    fun `short words are returned unchanged`() {
        assertEquals("في", ArabicText.lightStem("في"))
        assertEquals("باب", ArabicText.lightStem("باب"))
    }

    @Test
    fun `normalizeForSearch stems every token`() {
        val searched = ArabicText.normalizeForSearch("الكتابُ كبيرٌ")
        assertEquals("كتاب كبير", searched)
        assertTrue(searched.contains("كتاب"))
    }

    @Test
    fun `extractRoot normalizes stems and strips one verb prefix`() {
        // أيكتبون -> normalize -> ايكتبون -> lightStem (ون) -> ايكتب -> strip ا -> يكتب
        assertEquals("يكتب", ArabicText.extractRoot("أيكتبون"))
    }

    @Test
    fun `extractRoot leaves short stems alone`() {
        assertEquals("يكتب", ArabicText.extractRoot("يكتبون"))
    }
}

/** Tests for [ArabicText.paragraphFingerprint] and [ArabicText.containsArabic]. */
class ArabicTextFingerprintTest {

    @Test
    fun `diacritics and whitespace do not change the fingerprint`() {
        val plain = ArabicText.paragraphFingerprint("الكتاب كبير")
        val vocalized = ArabicText.paragraphFingerprint("الكِتَابُ   كبيرٌ ")
        assertEquals(plain, vocalized)
    }

    @Test
    fun `different text has a different fingerprint`() {
        assertNotEquals(
            ArabicText.paragraphFingerprint("الكتاب كبير"),
            ArabicText.paragraphFingerprint("الكتاب صغير"),
        )
    }

    @Test
    fun `fingerprint is 64 lowercase hex characters`() {
        val fingerprint = ArabicText.paragraphFingerprint("كتاب")
        assertEquals(64, fingerprint.length)
        assertTrue(Regex("[0-9a-f]{64}").matches(fingerprint))
    }

    @Test
    fun `containsArabic detects the arabic block only`() {
        assertFalse(ArabicText.containsArabic("hello"))
        assertTrue(ArabicText.containsArabic("كتاب"))
    }
}
