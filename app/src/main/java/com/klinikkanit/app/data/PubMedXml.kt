package com.klinikkanit.app.data

import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.ChapterItem
import com.klinikkanit.app.domain.ChapterSection
import com.klinikkanit.app.domain.LinkedNotice
import com.klinikkanit.app.domain.TextSection
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** PubMed ve PMC XML'ini modele çevirir. Kaynakta bulunmayan alan boş/null kalır, tahmin edilmez. */
object PubMedXml {
    fun parseArticles(xml: String): List<Article> {
        val root = parse(xml)
        return root.children().mapNotNull {
            when (it.tagName) {
                "PubmedArticle" -> article(it)
                "PubmedBookArticle" -> book(it)
                else -> null
            }
        }
    }

    private fun article(node: Element): Article? {
        val citation = node.child("MedlineCitation") ?: return null
        val pmid = citation.child("PMID")?.text() ?: return null
        val article = citation.child("Article") ?: return null
        val journal = article.child("Journal")
        val pubDate = journal?.child("JournalIssue")?.child("PubDate")
        val electronic = article.child("ArticleDate")
        val ids = node.child("PubmedData")?.child("ArticleIdList")?.children("ArticleId").orEmpty()
        val authors = article.child("AuthorList")?.children("Author").orEmpty()

        return Article(
            pmid = pmid,
            doi = ids.firstOrNull { it.getAttribute("IdType") == "doi" }?.text()
                ?: article.children("ELocationID").firstOrNull { it.getAttribute("EIdType") == "doi" }?.text(),
            pmcid = ids.firstOrNull { it.getAttribute("IdType") == "pmc" }?.text(),
            title = article.child("ArticleTitle")?.text()?.ifBlank { null } ?: "(Başlık PubMed kaydında yok)",
            journal = journal?.child("ISOAbbreviation")?.text()?.ifBlank { null } ?: journal?.child("Title")?.text().orEmpty(),
            year = year(pubDate) ?: year(electronic),
            published = date(pubDate).ifBlank { date(electronic) },
            recordRevised = date(citation.child("DateRevised")).ifBlank { null },
            publicationTypes = article.child("PublicationTypeList")?.children("PublicationType").orEmpty().map { it.text() },
            abstract = abstract(article.child("Abstract")),
            authors = authorKeys(authors),
            collectives = authors.mapNotNull { it.child("CollectiveName")?.text() },
            substances = citation.child("ChemicalList")?.children("Chemical").orEmpty().mapNotNull { it.child("NameOfSubstance")?.text() },
            notices = citation.child("CommentsCorrectionsList")?.children("CommentsCorrections").orEmpty().mapNotNull(::notice),
        )
    }

    /** NICE kılavuzları gibi NCBI Bookshelf kayıtları. */
    private fun book(node: Element): Article? {
        val document = node.child("BookDocument") ?: return null
        val pmid = document.child("PMID")?.text() ?: return null
        val book = document.child("Book")
        val pubDate = book?.child("PubDate")
        val publisher = book?.child("Publisher")?.child("PublisherName")?.text().orEmpty()
        val title = document.child("ArticleTitle")?.text()?.ifBlank { null } ?: book?.child("BookTitle")?.text() ?: return null
        val authors = (document.children("AuthorList") + book?.children("AuthorList").orEmpty()).flatMap { it.children("Author") }
        return Article(
            pmid = pmid,
            doi = document.child("ArticleIdList")?.children("ArticleId")?.firstOrNull { it.getAttribute("IdType") == "doi" }?.text(),
            title = title,
            journal = publisher,
            year = year(pubDate),
            published = date(pubDate),
            recordRevised = date(document.child("DateRevised")).ifBlank { null },
            publicationTypes = document.children("PublicationType").map { it.text() },
            abstract = abstract(document.child("Abstract")),
            authors = authorKeys(authors),
            collectives = authors.mapNotNull { it.child("CollectiveName")?.text() } + publisher,
        )
    }

    private fun authorKeys(authors: List<Element>) = authors.mapNotNull { author ->
        author.child("LastName")?.text()?.let { "$it ${author.child("Initials")?.text().orEmpty().take(1)}".trim().lowercase() }
    }

    private fun abstract(node: Element?): List<TextSection> =
        node?.children("AbstractText").orEmpty()
            .map { TextSection(it.getAttribute("Label").ifBlank { null }, it.text()) }
            .filter { it.text.isNotBlank() }

    private fun notice(node: Element): LinkedNotice? {
        val type = when (node.getAttribute("RefType")) {
            "RetractionIn", "PartialRetractionIn", "RetractedandRepublishedIn" -> LinkedNotice.Type.RETRACTED
            "ExpressionOfConcernIn" -> LinkedNotice.Type.CONCERN
            "UpdateIn" -> LinkedNotice.Type.UPDATED
            "ErratumIn", "CorrectedandRepublishedIn" -> LinkedNotice.Type.CORRECTED
            else -> return null
        }
        return LinkedNotice(type, node.child("RefSource")?.text().orEmpty(), node.child("PMID")?.text())
    }

    private fun year(date: Element?): Int? =
        (date?.child("Year") ?: date?.child("MedlineDate"))?.text()?.let { Regex("(19|20)\\d{2}").find(it)?.value?.toInt() }

    private fun date(date: Element?): String {
        date ?: return ""
        date.child("MedlineDate")?.let { return it.text() }
        return listOfNotNull(date.child("Year")?.text(), date.child("Month")?.text(), date.child("Day")?.text()).joinToString("-")
    }

    /** PMC (JATS) gövdesindeki paragraflar; tablo, şekil ve kaynakça atlanır, atıf numaraları çıkarılır. */
    fun parseFullText(xml: String): List<TextSection> {
        val article = parse(xml).children("article").firstOrNull() ?: return emptyList()
        val body = article.child("body") ?: return emptyList()
        val result = mutableListOf<TextSection>()
        fun walk(node: Element, title: String?) {
            for (child in node.children()) when (child.tagName) {
                "sec", "boxed-text" -> walk(child, listOfNotNull(title, child.child("title")?.text()?.ifBlank { null }).joinToString(" › ").ifEmpty { null })
                "p" -> child.text(skip = setOf("table-wrap", "fig", "disp-formula", "ref-list"), skipCitations = true)
                    .takeIf { it.isNotBlank() }?.let { result += TextSection(title, it) }
                "list", "list-item", "disp-quote", "statement" -> walk(child, title)
            }
        }
        walk(body, null)
        return result
    }

    /** StatPearls bölümü (BITS). [year] ve [updated] bölümün kendi "updated" tarihidir. */
    data class ChapterBody(val year: Int?, val updated: String, val sections: List<ChapterSection>)

    fun parseChapter(xml: String): ChapterBody {
        val part = parse(xml).child("book-part") ?: throw ServiceException("StatPearls yanıtı okunamadı (beklenmeyen biçim).")
        val meta = part.child("book-part-meta")
        val dates = (meta?.children("pub-history").orEmpty().flatMap { it.children("date") } + meta?.children("pub-date").orEmpty())
        val updated = dates.firstOrNull { it.getAttribute("date-type") == "updated" } ?: dates.firstOrNull()
        val fields = listOf("year", "month", "day").map { updated?.child(it)?.text() }
        val sections = part.child("body")?.children("sec").orEmpty().map { section ->
            val items = mutableListOf<ChapterItem>()
            var lead: String? = null
            fun add(paragraph: Element, listed: Boolean) {
                val text = paragraph.text(skip = SKIPPED, skipCitations = true)
                val bold = paragraph.children("bold").firstOrNull()?.text(skipCitations = true)?.trimEnd(':', ' ', '.').orEmpty()
                val starts = bold.length in 3..MAX_LEAD && text.startsWith(bold)
                when {
                    text.isBlank() -> Unit
                    !listed && starts && text.length <= bold.length + 2 -> lead = bold // başlık olarak kullanılmış kalın satır
                    !listed && starts && text.drop(bold.length).startsWith(":") -> {
                        lead = bold
                        items += ChapterItem(lead, text.drop(bold.length + 1).trim())
                    }
                    else -> items += ChapterItem(lead, text, listed)
                }
            }
            fun walk(node: Element, listed: Boolean) {
                for (child in node.children()) when (child.tagName) {
                    "p" -> add(child, listed)
                    "list", "list-item" -> walk(child, true)
                    "sec" -> {
                        lead = child.child("title")?.text()?.take(MAX_LEAD)
                        walk(child, listed)
                    }
                    "disp-quote", "boxed-text" -> walk(child, listed)
                }
            }
            walk(section, false)
            ChapterSection(section.child("title")?.text().orEmpty(), items)
        }
        return ChapterBody(fields[0]?.toIntOrNull(), fields.filterNotNull().joinToString("-") { it.padStart(2, '0') }, sections)
    }

    private val SKIPPED = setOf("table-wrap", "fig", "disp-formula", "ref-list")
    private const val MAX_LEAD = 80

    private fun parse(xml: String): Element {
        // DTD hiç okunmaz: hem ağ isteğini hem XXE sınıfı saldırıları önler.
        val clean = xml.replaceFirst(Regex("<!DOCTYPE[^>\\[]*(\\[[^\\]]*\\])?[^>]*>"), "").trimStart('\uFEFF', ' ', '\n', '\r')
        try {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(InputSource(StringReader(clean))).documentElement
        } catch (e: org.xml.sax.SAXException) {
            throw ServiceException("PubMed yanıtı okunamadı (beklenmeyen biçim).", e)
        }
    }

    private fun Element.children(name: String? = null): List<Element> = buildList {
        var node = firstChild
        while (node != null) {
            if (node is Element && (name == null || node.tagName == name)) add(node)
            node = node.nextSibling
        }
    }

    private fun Element.child(name: String): Element? = children(name).firstOrNull()

    private fun Element.text(skip: Set<String> = emptySet(), skipCitations: Boolean = false): String {
        val out = StringBuilder()
        fun visit(node: Node) {
            var child = node.firstChild
            while (child != null) {
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> out.append(child.nodeValue)
                    Node.ELEMENT_NODE -> {
                        val element = child as Element
                        val citation = skipCitations && element.tagName == "xref" && element.getAttribute("ref-type") == "bibr"
                        if (element.tagName !in skip && !citation) visit(element)
                    }
                }
                child = child.nextSibling
            }
        }
        visit(this)
        var text = out.replace(Regex("[\\s\\u00A0\\u2009\\u202F]+"), " ")
        if (skipCitations) {
            // Atıf çıkarıldıktan sonra kalan boş ayraçlar: "[, ]", "( – )"
            text = text.replace(Regex("\\s?[\\[(][\\s,;–-]*[\\])]"), "").replace(Regex("\\s+([.,;])"), "$1")
        }
        return text.trim()
    }
}
