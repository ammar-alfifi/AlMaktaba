package com.mylibrary.format.archive

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ComicInfoParserTest {

    private val sample = """
        <?xml version="1.0" encoding="utf-8"?>
        <ComicInfo xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <Title>ليالي الحكايات</Title>
          <Series>ألف ليلة</Series>
          <Volume>2</Volume>
          <Writer>حكواتي بغداد, مؤلف ثانٍ</Writer>
          <Penciller>رسام واحد</Penciller>
          <Publisher>دار الحكمة</Publisher>
          <Genre>مغامرات, دراما</Genre>
          <LanguageISO>ar</LanguageISO>
          <PageCount>48</PageCount>
          <Year>2024</Year>
          <GTIN>9781234567890</GTIN>
        </ComicInfo>
    """.trimIndent()

    @Test
    fun parsesDeclaredComicInfo() {
        val info = ComicInfoParser.parse(sample.toByteArray(Charsets.UTF_8))!!
        assertThat(info.title).isEqualTo("ليالي الحكايات")
        assertThat(info.series).isEqualTo("ألف ليلة")
        assertThat(info.volume).isEqualTo(2f)
        assertThat(info.writers).containsExactly("حكواتي بغداد", "مؤلف ثانٍ").inOrder()
        assertThat(info.pencillers).containsExactly("رسام واحد")
        assertThat(info.publisher).isEqualTo("دار الحكمة")
        assertThat(info.genre).containsExactly("مغامرات", "دراما").inOrder()
        assertThat(info.languageIso).isEqualTo("ar")
        assertThat(info.pageCount).isEqualTo(48)
        assertThat(info.year).isEqualTo(2024)
        assertThat(info.gtin).isEqualTo("9781234567890")
        assertThat(info.displayTitle).isEqualTo("ليالي الحكايات")
    }

    @Test
    fun metadataClaimCarriesSeriesAndDeclaredConfidence() {
        val claim = ComicInfoParser.parse(sample.toByteArray(Charsets.UTF_8))!!.toMetadataClaim()
        assertThat(claim.source).isEqualTo("comicinfo")
        assertThat(claim.confidence).isEqualTo(1f)
        assertThat(claim.series).isEqualTo("ألف ليلة")
        assertThat(claim.seriesIndex).isEqualTo(2f)
        assertThat(claim.creators.map { it.name })
            .contains("حكواتي بغداد")
    }

    @Test
    fun malformedOrOversizedYieldsNullNotCrash() {
        assertThat(ComicInfoParser.parse("not xml at all <<<".toByteArray(Charsets.UTF_8))).isNull()
        assertThat(ComicInfoParser.parse(ByteArray(0))).isNull()
    }

    @Test
    fun entryNameMatchingIsLastSegmentCaseInsensitive() {
        assertThat(ComicInfoParser.isComicInfoEntry("ComicInfo.xml")).isTrue()
        assertThat(ComicInfoParser.isComicInfoEntry("folder/comicinfo.XML")).isTrue()
        assertThat(ComicInfoParser.isComicInfoEntry("folder/page01.jpg")).isFalse()
        assertThat(ComicInfoParser.isComicInfoEntry("NotComicInfo.xml")).isFalse()
    }
}
