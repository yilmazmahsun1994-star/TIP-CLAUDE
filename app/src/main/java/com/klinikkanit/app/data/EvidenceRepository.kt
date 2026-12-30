package com.klinikkanit.app.data

import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.ClinicalSummary
import com.klinikkanit.app.domain.CrossChecker
import com.klinikkanit.app.domain.DoiCheck
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.FactsExtractor
import com.klinikkanit.app.domain.LinkedNotice
import com.klinikkanit.app.domain.QueryBuilder
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.SourceFilter
import com.klinikkanit.app.domain.StudyType
import com.klinikkanit.app.domain.TextSection
import com.klinikkanit.app.domain.TranslatedQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

sealed interface SearchProgress {
    data class Working(val message: String) : SearchProgress

    /** [complete] false iken özetler hazırdır ama DOI doğrulaması ve tam metin taraması sürüyordur. */
    data class Ready(val report: EvidenceReport, val complete: Boolean) : SearchProgress
}

class EvidenceRepository(
    private val pubMed: PubMedService,
    private val crossref: CrossrefService,
    private val openAlex: OpenAlexService,
) {
    fun search(request: SearchRequest): Flow<SearchProgress> = flow {
        val terms = request.terms ?: QueryBuilder.translate(request.text)
        val warnings = mutableListOf<String>()
        if (terms.untranslated.isNotEmpty()) {
            warnings += "Terim sözlüğünde bulunmayan ve olduğu gibi aranan sözcükler: ${terms.untranslated.joinToString()}. " +
                "Sonuç yetersizse İngilizce karşılığını yazın."
        }

        val totals = linkedMapOf<SourceFilter, Int>()
        val pmids = linkedSetOf<String>()
        for (source in SourceFilter.entries.filter { it in request.sources }) {
            emit(SearchProgress.Working("PubMed taranıyor: ${source.label}"))
            val hits = pubMed.search(QueryBuilder.pubmedQuery(request, terms, source), PER_SOURCE)
            totals[source] = hits.total
            pmids += hits.pmids
            if (hits.phrasesNotFound.isNotEmpty()) warnings += "PubMed'de karşılığı olmayan ifade: ${hits.phrasesNotFound.joinToString()}"
        }

        emit(SearchProgress.Working("${pmids.size} kayıt okunuyor"))
        val order = pmids.withIndex().associate { (index, pmid) -> pmid to index }
        val articles = pubMed.fetch(pmids.toList()).sortedWith(compareBy({ it.studyType.rank }, { order[it.pmid] }))
        val missing = pmids.size - articles.size
        if (missing > 0) warnings += "$missing kaydın ayrıntısı PubMed'den alınamadı; listeye eklenmedi."

        emit(SearchProgress.Ready(report(request, terms, articles, totals, warnings), complete = articles.isEmpty()))
        if (articles.isEmpty()) return@flow

        val enriched = enrich(articles, warnings)
        emit(SearchProgress.Ready(report(request, terms, enriched, totals, warnings), complete = true))
    }

    private suspend fun enrich(articles: List<Article>, warnings: MutableList<String>): List<Article> = coroutineScope {
        val crossrefJob = async { attempt { crossref.lookup(articles.mapNotNull { it.doi }) } }
        val openAlexJob = async { if (openAlex.enabled) attempt { openAlex.lookup(articles.map { it.pmid }) } else null }
        // Klinik öneri metni kılavuzlardadır; diğer çalışmaların gövdesi ağırlıkla yöntem ve arka plan içerir.
        val fullTextTargets = articles.filter { it.pmcid != null && !it.isRetracted && it.studyType == StudyType.GUIDELINE }.take(FULL_TEXTS)
        val fullTextJobs = fullTextTargets.map { article -> article.pmid to async { attempt { pubMed.fullText(article.pmcid!!) } } }

        val records = crossrefJob.await()
        val metrics = openAlexJob.await()
        val texts: Map<String, Result<List<TextSection>>> = fullTextJobs.associate { (pmid, job) -> pmid to job.await() }

        records.exceptionOrNull()?.let { warnings += "DOI'ler doğrulanamadı: ${it.message}" }
        metrics?.exceptionOrNull()?.let { warnings += "Atıf sayıları alınamadı: ${it.message}" }
        val failed = texts.values.count { it.isFailure }
        if (failed > 0) warnings += "$failed kılavuzun PMC tam metni alınamadı; bunlarda yalnızca özet kullanıldı."

        articles.map { article ->
            val record = article.doi?.let { records.getOrNull()?.get(it.lowercase()) }
            val metric = metrics?.getOrNull()?.get(article.pmid)
            val retractedElsewhere = !article.isRetracted && (record?.retracted == true || metric?.retracted == true)
            article.copy(
                doiCheck = when {
                    article.doi == null -> DoiCheck.NotChecked
                    records.isFailure -> DoiCheck.Unavailable
                    else -> CrossrefService.compare(article.title, record)
                },
                citedBy = metric?.citedBy,
                fullText = texts[article.pmid]?.getOrNull().orEmpty(),
                notices = if (retractedElsewhere) {
                    val source = if (record?.retracted == true) "Crossref / Retraction Watch" else "OpenAlex"
                    article.notices + LinkedNotice(LinkedNotice.Type.RETRACTED, "$source kaydına göre", null)
                } else {
                    article.notices
                },
            )
        }
    }

    /** Yardımcı servis hatası aramayı düşürmez; uyarı olarak gösterilir. İptal (CancellationException) yutulmaz. */
    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: ServiceException) {
        Result.failure(e)
    }

    private suspend fun report(
        request: SearchRequest,
        terms: TranslatedQuery,
        articles: List<Article>,
        totals: Map<SourceFilter, Int>,
        warnings: List<String>,
    ) = withContext(Dispatchers.Default) {
        EvidenceReport(
            request = request,
            terms = terms,
            articles = articles,
            facts = articles.associate { it.pmid to FactsExtractor.extract(it) },
            sections = ClinicalSummary.build(articles, terms, request.toYear),
            crossChecks = CrossChecker.check(articles),
            totals = totals.toMap(),
            warnings = warnings.toList(),
        )
    }

    private companion object {
        const val PER_SOURCE = 15
        const val FULL_TEXTS = 6
    }
}
