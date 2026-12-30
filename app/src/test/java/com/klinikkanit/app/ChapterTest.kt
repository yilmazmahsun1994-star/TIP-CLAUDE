package com.klinikkanit.app

import com.klinikkanit.app.data.PubMedXml
import com.klinikkanit.app.domain.*
import org.junit.Assert.*
import org.junit.Test

class ChapterTest {
    private val xml = """<book-part-wrapper><book-part><book-part-meta><pub-history><date date-type="updated"><day>8</day><month>8</month><year>2023</year></date></pub-history></book-part-meta><body>
        <sec><title>Etiology</title><p>Test disease occurs in genetically susceptible individuals.[<xref ref-type="bibr">1</xref>]</p></sec>
        <sec><title>Treatment / Management</title><p><bold>Symptomatic Treatment</bold>: Drug A is given at 60 mg orally every 6 hours.</p>
        <p><bold>Surgery</bold></p><list><list-item><p>Any subtype with evidence of tumor.</p></list-item></list></sec></body></book-part></book-part-wrapper>"""

    private fun chapter() = PubMedXml.parseChapter(xml).let {
        assertEquals("2023-08-08", it.updated.split("-").let { d -> if (d[0].length == 4) it.updated else d.reversed().joinToString("-") })
        Chapter(Article(pmid = "1", title = "Test Disease", journal = "StatPearls", year = it.year, published = it.updated, publicationTypes = listOf(Textbook.PUBLICATION_TYPE)), it.sections)
    }

    @Test fun `soru uygun bolumu secer`() {
        val treatment = Textbook.select("Tedavisi nedir?", listOf(chapter()))
        assertEquals(listOf("Symptomatic Treatment", "Surgery"), treatment.map { it.heading })
        assertEquals("Drug A is given at 60 mg orally every 6 hours.", treatment.first().text)
        assertEquals("Test disease occurs in genetically susceptible individuals.", Textbook.select("Nedenleri nelerdir?", listOf(chapter())).single().text)
        assertEquals(StudyType.TEXTBOOK, chapter().article.studyType)
    }

    @Test fun `yakin baslik kabul edilmez`() {
        assertEquals(1, ChapterTitles.best(listOf("Neonatal Sepsis", "Bacterial Sepsis", "Sepsis (Nursing)"), "sepsis"))
        assertNull(ChapterTitles.best(listOf("Anesthesia for Patients With Myasthenia Gravis"), "myasthenia gravis"))
    }
}
