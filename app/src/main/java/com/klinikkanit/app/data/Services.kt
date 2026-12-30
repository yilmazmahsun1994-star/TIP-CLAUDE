package com.klinikkanit.app.data

import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.Chapter
import com.klinikkanit.app.domain.ChapterTitles
import com.klinikkanit.app.domain.DoiCheck
import com.klinikkanit.app.domain.TextSection
import com.klinikkanit.app.domain.Textbook
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** İsteğe bağlı API anahtarları; boş olabilir. */
interface ApiKeys {
    val ncbi: String
    val openAlex: String
}

data class SearchHits(val total: Int, val pmids: List<String>, val phrasesNotFound: List<String>)

/** NCBI E-utilities (PubMed ve PMC). */
class PubMedService(
    http: OkHttpClient,
    private val apiKeys: ApiKeys,
    private val base: HttpUrl = "https://eutils.ncbi.nlm.nih.gov/entrez/eutils/".toHttpUrl(),
) {
    // NCBI sınırı: anahtarsız saniyede 3, anahtarla 10 istek.
    private val client = ServiceClient(http, "PubMed", minIntervalMs = { if (apiKeys.ncbi.isBlank()) 350 else 110 })

    suspend fun search(query: String, limit: Int): SearchHits {
        val body = client.post(
            url("esearch.fcgi"),
            common("pubmed") + mapOf("term" to query, "retmax" to "$limit", "sort" to "relevance", "retmode" to "json"),
        )
        val result = parseJson(body, "PubMed").obj("esearchresult") ?: throw ServiceException("PubMed arama yanıtı okunamadı.")
        result.string("ERROR")?.let { throw ServiceException("PubMed sorguyu işleyemedi: $it") }
        return SearchHits(
            total = result.string("count")?.toIntOrNull() ?: 0,
            pmids = result.array("idlist").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            phrasesNotFound = result.obj("errorlist")?.array("phrasesnotfound").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        )
    }

    suspend fun fetch(pmids: List<String>): List<Article> {
        if (pmids.isEmpty()) return emptyList()
        val xml = client.post(url("efetch.fcgi"), common("pubmed") + mapOf("id" to pmids.joinToString(","), "retmode" to "xml"))
        val requested = pmids.toSet()
        return PubMedXml.parseArticles(xml).filter { it.pmid in requested }
    }

    /** Yalnızca yayıncının PMC'de paylaşıma izin verdiği makalelerde gövde metni döner. */
    suspend fun fullText(pmcid: String): List<TextSection> =
        PubMedXml.parseFullText(
            client.post(url("efetch.fcgi"), common("pmc") + mapOf("id" to pmcid.removePrefix("PMC"), "retmode" to "xml")),
        )

    private fun url(path: String) = base.resolve(path)!!

    private fun common(db: String) = buildMap {
        put("db", db)
        put("tool", "KlinikKanit")
        if (apiKeys.ncbi.isNotBlank()) put("api_key", apiKeys.ncbi)
    }
}

/** NCBI Bookshelf'teki StatPearls bölümleri (CC BY-NC-ND 4.0), Europe PMC'nin resmî API'si üzerinden. */
class ChapterService(http: OkHttpClient, private val base: HttpUrl = "https://www.ebi.ac.uk/europepmc/webservices/rest/".toHttpUrl()) {
    private val client = ServiceClient(http, "StatPearls (Europe PMC)", minIntervalMs = { 150 })
    private val found = mutableMapOf<String, Chapter?>()

    /** Terimin kendi bölümü yoksa null; benzer başka bir konu yerine konmaz. */
    suspend fun find(term: String): Chapter? {
        if (term in found) return found[term]
        val target = ChapterTitles.target(term)
        val url = base.newBuilder().addPathSegment("search")
            .addQueryParameter("query", "TITLE:\"${target.title.replace("\"", "")}\" AND PUBLISHER:\"StatPearls Publishing\"")
            .addQueryParameter("format", "json").addQueryParameter("resultType", "lite").addQueryParameter("pageSize", "100")
            .build()
        val hits = parseJson(client.get(url), "StatPearls").obj("resultList")?.array("result").orEmpty().filterIsInstance<JsonObject>()
            .filter { it.string("bookid")?.matches(Regex("NBK\\d+")) == true && it.string("id") != null }
        val hit = ChapterTitles.best(hits.map { it.string("title").orEmpty().trimEnd('.') }, target.title)?.let(hits::get)
        return hit?.let { chapter(it, target.focus) }.also { found[term] = it }
    }

    private suspend fun chapter(hit: JsonObject, focus: Regex?): Chapter {
        val body = PubMedXml.parseChapter(client.get(base.newBuilder().addPathSegment(hit.string("bookid")!!).addPathSegment("bookXML").build()))
        val article = Article(
            pmid = hit.string("id")!!, title = hit.string("title")!!.trimEnd('.'), journal = "StatPearls", year = body.year,
            published = body.updated, publicationTypes = listOf(Textbook.PUBLICATION_TYPE),
        )
        return Chapter(article, body.sections, focus)
    }
}

/** DOI'nin gerçekten o makaleye ait olduğunu bağımsız kayıt kurumundan doğrular ve geri çekmeleri bildirir. */
class CrossrefService(http: OkHttpClient, private val base: HttpUrl = "https://api.crossref.org/".toHttpUrl()) {
    data class Record(val title: String, val retracted: Boolean)

    private val client = ServiceClient(http, "Crossref", minIntervalMs = { 1_000 })

    /** Anahtar: küçük harfli DOI. Crossref'te bulunmayan DOI'ler sonuçta yer almaz. */
    suspend fun lookup(dois: List<String>): Map<String, Record> = dois.map { it.lowercase() }.distinct().chunked(BATCH).flatMap { batch ->
        val url = base.newBuilder().addPathSegment("works")
            .addQueryParameter("filter", batch.joinToString(",") { "doi:$it" })
            .addQueryParameter("rows", "${batch.size}")
            .addQueryParameter("select", "DOI,title,updated-by")
            .build()
        parseJson(client.get(url), "Crossref").obj("message")?.array("items").orEmpty().filterIsInstance<JsonObject>().mapNotNull { item ->
            val doi = item.string("DOI")?.lowercase() ?: return@mapNotNull null
            val title = (item.array("title").firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()
            val retracted = item.array("updated-by").filterIsInstance<JsonObject>().any { it.string("type") in RETRACTIONS }
            doi to Record(title, retracted)
        }
    }.toMap()

    companion object {
        private const val BATCH = 20
        private val RETRACTIONS = setOf("retraction", "withdrawal", "removal")

        fun compare(pubmedTitle: String, record: Record?): DoiCheck {
            record ?: return DoiCheck.NotInCrossref
            val a = words(pubmedTitle)
            val b = words(record.title)
            if (a.isEmpty() || b.isEmpty()) return DoiCheck.Mismatch(record.title.ifBlank { "(başlık yok)" })
            // Crossref alt başlığı ayrı tuttuğu için kısa başlığın kapsanma oranına bakılır.
            val overlap = a.intersect(b).size.toDouble() / minOf(a.size, b.size)
            return if (overlap >= 0.7) DoiCheck.Verified else DoiCheck.Mismatch(record.title)
        }

        private fun words(title: String) =
            title.replace(Regex("<[^>]+>|&\\w+;"), " ").lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
    }
}

/** Atıf sayısı ve ikinci bir geri çekme denetimi. OpenAlex Şubat 2026'dan beri (ücretsiz) anahtar ister. */
class OpenAlexService(
    http: OkHttpClient,
    private val keys: ApiKeys,
    private val base: HttpUrl = "https://api.openalex.org/".toHttpUrl(),
) {
    data class Record(val citedBy: Int?, val retracted: Boolean)

    private val client = ServiceClient(http, "OpenAlex", minIntervalMs = { 150 })
    val enabled: Boolean get() = keys.openAlex.isNotBlank()

    /** Anahtar: PMID. */
    suspend fun lookup(pmids: List<String>): Map<String, Record> = pmids.chunked(50).flatMap { batch ->
        val url = base.newBuilder().addPathSegment("works")
            .addQueryParameter("filter", "pmid:" + batch.joinToString("|"))
            .addQueryParameter("select", "ids,cited_by_count,is_retracted")
            .addQueryParameter("per-page", "50")
            .addQueryParameter("api_key", keys.openAlex)
            .build()
        parseJson(client.get(url), "OpenAlex").array("results").filterIsInstance<JsonObject>().mapNotNull { item ->
            val pmid = item.obj("ids")?.string("pmid")?.substringAfterLast('/') ?: return@mapNotNull null
            pmid to Record((item["cited_by_count"] as? JsonPrimitive)?.intOrNull, (item["is_retracted"] as? JsonPrimitive)?.booleanOrNull == true)
        }
    }.toMap()
}

private fun parseJson(body: String, service: String): JsonObject = try {
    Json.parseToJsonElement(body) as? JsonObject
} catch (e: SerializationException) {
    null
} ?: throw ServiceException("$service yanıtı okunamadı (beklenmeyen biçim).")

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
