package com.mylibrary.core.domain.knowledge

import com.google.common.truth.Truth.assertThat
import com.mylibrary.core.domain.model.CreatorRole
import org.junit.Test

class OnixParserTest {

    private val onix = """
        <ONIXMessage><Product>
          <RecordReference>9781234567890</RecordReference>
          <DescriptiveDetail>
            <TitleDetail><TitleElement><TitleText>رسالة الغفران</TitleText></TitleElement></TitleDetail>
            <Contributor>
              <ContributorRole>A01</ContributorRole>
              <PersonName>أبو العلاء المعري</PersonName>
            </Contributor>
            <Contributor>
              <ContributorRole>B06</ContributorRole>
              <NamesBeforeKey>محقق</NamesBeforeKey><KeyNames>الكتاب</KeyNames>
            </Contributor>
            <Publisher><PublisherName>دار المعرفة</PublisherName></Publisher>
            <Subject><MainSubject><SubjectCode>813.54</SubjectCode></MainSubject></Subject>
          </DescriptiveDetail>
          <ProductIdentifier><ProductIDType>15</ProductIDType><IDValue>9781234567890</IDValue></ProductIdentifier>
          <PublishingDetail><PublishDate>20240115</PublishDate></PublishingDetail>
        </Product></ONIXMessage>
    """.trimIndent()

    @Test
    fun parsesTitleCreatorsIdentifiersPublisher() {
        val claim = OnixParser.parse(onix)!!
        assertThat(claim.source).isEqualTo("onix")
        assertThat(claim.confidence).isEqualTo(0.6f)
        assertThat(claim.title).isEqualTo("رسالة الغفران")
        assertThat(claim.creators).hasSize(2)
        assertThat(claim.creators[0].name).isEqualTo("أبو العلاء المعري")
        assertThat(claim.creators[0].role).isEqualTo(CreatorRole.AUTHOR)
        assertThat(claim.creators[1].name).isEqualTo("محقق الكتاب")
        assertThat(claim.creators[1].role).isEqualTo(CreatorRole.TRANSLATOR)
        assertThat(claim.publisher).isEqualTo("دار المعرفة")
        assertThat(claim.subjects).containsExactly("813.54")
        assertThat(claim.year).isEqualTo(2024)
        assertThat(claim.identifiers.single().scheme).isEqualTo("ISBN13")
        assertThat(claim.identifiers.single().value).isEqualTo("9781234567890")
    }

    @Test
    fun garbageYieldsNullNotCrash() {
        assertThat(OnixParser.parse("")).isNull()
        assertThat(OnixParser.parse("<ONIXMessage/>")).isNull()
        assertThat(OnixParser.parse("not xml at all")).isNull()
    }
}
