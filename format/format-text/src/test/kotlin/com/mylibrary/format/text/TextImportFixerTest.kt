package com.mylibrary.format.text

import com.google.common.truth.Truth.assertThat
import com.mylibrary.format.text.internal.PlainTextDecoder
import com.mylibrary.format.text.internal.TextImportFixer
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import org.junit.Test

class TextImportFixerTest {

    @Test
    fun arabicIndicDigitsFoldToAscii() {
        assertThat(TextImportFixer.foldArabicIndicDigits("صفحة ١٢٣ و ۱۲۳"))
            .isEqualTo("صفحة 123 و 123")
        assertThat(TextImportFixer.foldArabicIndicDigits("no digits"))
            .isEqualTo("no digits")
    }

    @Test
    fun mojibakeRepairsToArabic() {
        val arabic = "الكتاب كبير جدا ومفيد للقراءة كل يوم"
        val mojibake = String(arabic.toByteArray(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)
        assertThat(mojibake).isNotEqualTo(arabic)
        assertThat(TextImportFixer.fixMojibake(mojibake)).isEqualTo(arabic)
    }

    @Test
    fun healthyArabicIsUntouched() {
        val arabic = "الكتاب كبيرٌ جداً، وهو مفيدٌ للقراءة كلَّ يوم."
        assertThat(TextImportFixer.fixMojibake(arabic)).isEqualTo(arabic)
    }

    @Test
    fun healthyLatinIsUntouched() {
        val latin = "Café résumé naïve — plain latin prose with a few accents."
        assertThat(TextImportFixer.fixMojibake(latin)).isEqualTo(latin)
    }

    @Test
    fun shortTextIsUntouched() {
        assertThat(TextImportFixer.fixMojibake("Ø§Ù„")).isEqualTo("Ø§Ù„")
    }

    @Test
    fun charsetOverrideWinsOverDetection() {
        // Windows-1256 bytes that the detector could misread; force windows-1256 explicitly.
        val arabic = "الكتاب الكبير في المكتبة العامة"
        val bytes = arabic.toByteArray(charset("windows-1256"))
        val decoded = PlainTextDecoder.decode(
            ByteArrayInputStream(bytes),
            bytes.size.toLong(),
            charsetOverride = charset("windows-1256"),
        )
        assertThat(decoded.text).isEqualTo(arabic)
        assertThat(decoded.charset.name()).contains("1256")
    }

    @Test
    fun candidatesPutUtf8FirstForUtf8Sample() {
        val bytes = "هذا نص عربي مشفر بترميز utf8 بوضوح تام".toByteArray(StandardCharsets.UTF_8)
        val candidates = TextImportFixer.charsetCandidates(bytes)
        assertThat(candidates.first().name()).contains("UTF-8")
        assertThat(candidates.map { it.name() }).contains("windows-1256")
    }
}
