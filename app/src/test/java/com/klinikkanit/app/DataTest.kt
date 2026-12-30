package com.klinikkanit.app

import com.klinikkanit.app.data.ApiKeys
import com.klinikkanit.app.data.CrossrefService
import com.klinikkanit.app.data.EvidenceRepository
import com.klinikkanit.app.data.OpenAlexService
import com.klinikkanit.app.data.PubMedService
import com.klinikkanit.app.data.PubMedXml
import com.klinikkanit.app.data.SearchProgress
import com.klinikkanit.app.data.ServiceException
import com.klinikkanit.app.domain.DoiCheck
import com.klinikkanit.app.domain.LinkedNotice
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.SourceFilter
import com.klinikkanit.app.domain.StudyType
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DataTest {
    private val server = MockWebServer()
    private val keys = object : ApiKeys {
        override val ncbi = "k"
        override val openAlex = ""
    }

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun repository(): EvidenceRepository {
        val http = OkHttpClient()
        val base = server.url("/")
        return EvidenceRepository(PubMedService(http, keys, base), CrossrefService(http, base), OpenAlexService(http, keys, base))
    }

    private fun respond(crossref: () -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body?.utf8().orEmpty()
                return when {
                    "esearch" in request.url.encodedPath -> json("""{"esearchresult":{"count":"7","idlist":["900001","900002"]}}""")
                    "efetch" in request.url.encodedPath && "db=pmc" in body -> MockResponse(body = PMC)
                    "efetch" in request.url.encodedPath -> MockResponse(body = PUBMED)
                    else -> crossref()
                }
            }
        }
    }

    private fun json(text: String) = MockResponse(body = text)
    private val request = SearchRequest("hiperkalemi", sources = setOf(SourceFilter.GUIDELINE), fromYear = 2020, toYear = 2026)

    @Test fun `pubmed kaydi okunur`() {
        val (guideline, trial) = PubMedXml.parseArticles(PUBMED)
        assertEquals("10.9999/test.1", guideline.doi) // kaynakça içindeki DOI değil
        assertEquals("PMC900001", guideline.pmcid)
        assertEquals(StudyType.GUIDELINE, guideline.studyType)
        assertEquals("KDIGO", guideline.organisation)
        assertEquals("2024-Mar-5", guideline.published)
        assertEquals("2024-05-01", guideline.recordRevised)
        assertEquals(LinkedNotice.Type.UPDATED, guideline.notices.single().type)
        assertEquals("Potassium (K+) control in adults & children.", guideline.abstract.single().text)
        assertNull(trial.doi)
        assertEquals(2022, trial.year)
        assertTrue(trial.isRetracted)
    }

    @Test fun `tam metinde atif ve tablo cikarilir`() {
        val sections = PubMedXml.parseFullText(PMC)
        assertEquals("Treatment", sections.single().label)
        assertEquals("We recommend calcium gluconate 1 g for hyperkalemia.", sections.single().text)
    }

    @Test fun `bozuk yanit anlasilir hata verir`() {
        assertThrows(ServiceException::class.java) { PubMedXml.parseArticles("<html><p>oops</html>") }
    }

    @Test fun `uctan uca arama dogrular ve geri cekmeyi ayiklar`() = runBlocking {
        respond { json("""{"message":{"items":[{"DOI":"10.9999/TEST.1","title":["KDIGO test guideline on potassium"]}]}}""") }
        val results = repository().search(request).toList().filterIsInstance<SearchProgress.Ready>()
        assertEquals(listOf(false, true), results.map { it.complete })
        val report = results.last().report
        assertEquals(7, report.totals[SourceFilter.GUIDELINE])
        assertEquals(DoiCheck.Verified, report.articles.first().doiCheck)
        assertTrue(report.articles.first().fullText.isNotEmpty())
        assertTrue(report.sections.values.flatten().none { it.quote.article.isRetracted })
        assertEquals(emptyList<String>(), report.warnings)
    }

    @Test fun `crossref cokerse sonuc kalir ve uyari verilir`() = runBlocking {
        respond { MockResponse(code = 404) }
        val report = repository().search(request).toList().filterIsInstance<SearchProgress.Ready>().last().report
        assertEquals(DoiCheck.Unavailable, report.articles.first().doiCheck)
        assertTrue(report.warnings.single().startsWith("DOI'ler doğrulanamadı"))
    }

    @Test fun `yanlis basligin DOI'si dogrulanmis sayilmaz`() {
        assertTrue(CrossrefService.compare("Hyperkalemia in dialysis patients", CrossrefService.Record("Knee surgery outcomes in athletes", false)) is DoiCheck.Mismatch)
        assertEquals(DoiCheck.NotInCrossref, CrossrefService.compare("x", null))
    }

    private companion object {
        const val PUBMED = """<?xml version="1.0" ?>
<!DOCTYPE PubmedArticleSet PUBLIC "-//NLM//DTD PubMedArticle, 1st January 2025//EN" "https://dtd.nlm.nih.gov/ncbi/pubmed/out/pubmed_250101.dtd">
<PubmedArticleSet>
<PubmedArticle><MedlineCitation><PMID Version="1">900001</PMID><DateRevised><Year>2024</Year><Month>05</Month><Day>01</Day></DateRevised>
<Article><Journal><JournalIssue><PubDate><Year>2024</Year><Month>Mar</Month><Day>5</Day></PubDate></JournalIssue><Title>Test Journal</Title><ISOAbbreviation>Test J</ISOAbbreviation></Journal>
<ArticleTitle>KDIGO test guideline on <i>potassium</i>.</ArticleTitle><Abstract><AbstractText>Potassium (K<sup>+</sup>) control in adults &amp; children.</AbstractText></Abstract>
<AuthorList><Author><CollectiveName>KDIGO Group</CollectiveName></Author></AuthorList>
<PublicationTypeList><PublicationType>Journal Article</PublicationType><PublicationType>Practice Guideline</PublicationType></PublicationTypeList></Article>
<CommentsCorrectionsList><CommentsCorrections RefType="UpdateIn"><RefSource>Test J 2025</RefSource><PMID>900009</PMID></CommentsCorrections><CommentsCorrections RefType="CommentIn"><RefSource>x</RefSource></CommentsCorrections></CommentsCorrectionsList>
</MedlineCitation><PubmedData><ArticleIdList><ArticleId IdType="pubmed">900001</ArticleId><ArticleId IdType="pmc">PMC900001</ArticleId><ArticleId IdType="doi">10.9999/test.1</ArticleId></ArticleIdList>
<ReferenceList><Reference><ArticleIdList><ArticleId IdType="doi">10.9999/other</ArticleId></ArticleIdList></Reference></ReferenceList></PubmedData></PubmedArticle>
<PubmedArticle><MedlineCitation><PMID>900002</PMID><Article><Journal><JournalIssue><PubDate><MedlineDate>2022 Nov-Dec</MedlineDate></PubDate></JournalIssue><Title>Test Journal</Title></Journal>
<ArticleTitle>Hyperkalemia trial.</ArticleTitle><Abstract><AbstractText Label="RESULTS">We recommend insulin 10 units for hyperkalemia.</AbstractText></Abstract>
<PublicationTypeList><PublicationType>Randomized Controlled Trial</PublicationType></PublicationTypeList></Article>
<CommentsCorrectionsList><CommentsCorrections RefType="RetractionIn"><RefSource>Test J 2023</RefSource></CommentsCorrections></CommentsCorrectionsList></MedlineCitation>
<PubmedData><ArticleIdList><ArticleId IdType="pubmed">900002</ArticleId></ArticleIdList></PubmedData></PubmedArticle>
</PubmedArticleSet>"""
        const val PMC = """<?xml version="1.0"?><!DOCTYPE pmc-articleset PUBLIC "-//NLM//DTD ARTICLE SET 2.0//EN" "https://dtd.nlm.nih.gov/ncbi/pmc/articleset/nlm-articleset-2.0.dtd"><pmc-articleset><article><front/><body>
<sec><title>Treatment</title><p>We recommend calcium gluconate 1 g for hyperkalemia [<xref ref-type="bibr">12</xref>, <xref ref-type="bibr">13</xref>].</p>
<table-wrap><p>table</p></table-wrap></sec></body></article></pmc-articleset>"""
    }
}
