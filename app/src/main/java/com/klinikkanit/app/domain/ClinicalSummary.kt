package com.klinikkanit.app.domain

/** Kaynak cümlelerini dört klinik başlığa ayırır. Cümleler birebir alıntıdır, sınıflama kural tabanlıdır. */
object ClinicalSummary {
    private const val MAX_PER_ARTICLE = 4
    private const val MAX_PER_SECTION = 24

    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val diagnosis = rx(
        "\\b(diagnos(?:is|tic|ed|e)|criteri(?:a|on) (?:for|of)|defined (?:as|by)|definition|stag(?:e|ing) (?:of|is|by|criteria)|screening|" +
            "red flags?|warning signs?|risk stratification|should be suspected|suspected|differential diagnosis)\\b",
    )
    private val redFlag = rx("\\b(red flags?|warning signs?|life[- ]threatening|emergen(?:cy|t)|immediate(?:ly)?|urgent(?:ly)?|h(?:a)?emodynamic(?:ally)? (?:unstable|instability))\\b")
    private val directive = rx(
        "\\b(we (?:recommend|suggest)|(?:is|are|be|was|were) (?:recommended|suggested|indicated|preferred)|recommend(?:s|ed|ation|ations)?|" +
            "should (?:be|receive|undergo|start|have|not)|first[- ]line|second[- ]line|initial (?:treatment|therapy)|treatment of choice|" +
            "alternative|initiat(?:e|ion|ing)|administer(?:ed)?)\\b",
    )
    private val therapy = rx(
        "\\b(treat(?:ment|ed|ing)?|therap(?:y|ies|eutic)|dos(?:e|es|ing|age)|drugs?|medications?|dialysis|hemodialysis|resuscitation|" +
            "infusion|oral(?:ly)?|intravenous(?:ly)?|administ\\w+|ventilation|surgery|transfusion|fluids?|antibiotics?|supplementation)\\b",
    )
    private val recommendation = rx("\\b(we (?:recommend|suggest)|(?:is|are) (?:not )?(?:recommended|suggested|indicated|contraindicated)|should (?:not )?be|best practice advice)\\b")
    private val firstLine = rx("\\b(first[- ]line|initial (?:treatment|therapy)|treatment of choice)\\b")
    private val alternative = rx("\\b(alternative(?:ly|s)?|second[- ]line|third[- ]line|if (?:not tolerated|contraindicated|unavailable)|refractory|intoleran(?:t|ce))\\b")
    private val organDose = rx(
        "\\b(renal|kidney|eGFR|GFR|CrCl|creatinine clearance|dialysis|hepatic|liver|child[- ]pugh|cirrhosis)\\b.{0,120}\\b(dos(?:e|es|ing|age)|adjust(?:ed|ment)?|reduc(?:e|ed|tion) (?:the )?dos)|" +
            "\\b(dos(?:e|es|ing|age) (?:adjust(?:ment|ed)|reduc(?:tion|ed)|modification))\\b",
    )
    private val route = rx("\\b(intravenous(?:ly)?|IV|oral(?:ly)?|subcutaneous(?:ly)?|intramuscular(?:ly)?|inhaled|nebuli[sz]ed|topical|intraperitoneal)\\b")
    private val safety = rx(
        "\\b(contraindicat(?:ed|ion|ions)|interactions?(?! (?:between|term|test|p\\b|effect))|drug[- ]drug|adverse (?:events?|effects?|reactions?)|side effects?|toxicit(?:y|ies)|" +
            "should (?:not be|be avoided)|avoid(?:ed|ing|ance)?|recommend(?:ed|s)? against|suggest against|not recommended|caution|harms?|discontinu(?:e|ed|ation)|" +
            "bleeding risk|hypersensitivity|nephrotoxic(?:ity)?|hepatotoxic(?:ity)?)\\b",
    )
    private val contraindication = rx("\\b(contraindicat\\w+|should not be|recommend(?:ed|s)? against|suggest against|not recommended|avoid\\w*)\\b")
    private val interaction = rx("\\b(drug[- ](?:drug )?interactions?|interacts? with|concomitant|co-?administ\\w+)\\b")
    /** Öneri veya bulgu içermeyen bölümler; başlık yolunun ("Methods › Outcomes") herhangi bir düzeyinde aranır. */
    private val background = Regex(
        "(?i)(?:^|› ?)[\\d.\\s]*(background|introduction|importance|context|objectives?|aims?|purpose|(?:materials? and )?methods?|methodology|design|" +
            "study (?:selection|design|population)|setting|participants?|exposures?|interventions?|outcomes?|(?:main )?outcomes? (?:and )?measures?|primary outcomes?|" +
            "data (?:sources?|extraction|synthesis|collection|analysis)|statistical|search|literature|eligibility|(?:inclusion|exclusion|selection) criteria|" +
            "quality assessment|risk of bias|sensitivity|publication bias|heterogeneity|limitations?|strengths?|scope|organi[sz]ation of|document review|" +
            "(?:trial )?registration|funding|abbreviations|preamble|knowledge gaps?|(?:key )?(?:future|research)|class of recommendation)\\b",
    )

    /** Araştırma yöntemini anlatan cümleler. */
    internal val methodSentence = rx(
        "\\b(sensitivity analys[ei]s|(?:inclusion|exclusion) criteria|PRISMA|databases? (?:were|was)|PubMed|Embase|heterogeneity|writing committee|" +
            "data (?:were|was) (?:extracted|collected|pooled)|credible intervals \\(CrIs\\)|SUCRA|we (?:performed|conducted|extracted|searched|screened|aimed|included|defined|evaluated)|" +
            "(?:more|further|additional|larger|future) (?:\\w+ ){0,2}(?:RCTs|studies|trials|research)|(?:had|with) an? diagnosis of|clinical trial \\(|controlled trial \\(|" +
            "were randomi[sz]ed to|randomly assigned|(?:primary|secondary) (?:safety |efficacy )?(?:outcome|end ?point)s? (?:was|were|included|of))\\b",
    )
    private val conclusion = rx("conclusion|interpretation|relevance")
    private val funding = rx("^\\(?(?:funded|supported|sponsored) by\\b")

    data class Located(val quote: Quote, val fullText: Boolean, val background: Boolean)

    fun quotes(article: Article): List<Located> {
        fun List<TextSection>.toQuotes(origin: String, full: Boolean) = flatMap { section ->
            val location = if (section.label.isNullOrBlank()) origin else "$origin · ${section.label}"
            Sentences.split(section.text).filterNot(funding::containsMatchIn)
                .filter { it.length in 25..700 && it.last() in ".?!)]”\"" } // noktasız satırlar başlık veya tablo artığıdır
                .map { Located(Quote(it, article, location), full, section.label?.let(background::containsMatchIn) == true) }
        }
        return article.abstract.toQuotes("Özet", false) + article.fullText.toQuotes("Tam metin (PMC)", true)
    }

    fun build(articles: List<Article>, terms: TranslatedQuery, latestYear: Int): Map<ClinicalSection, List<TaggedQuote>> {
        data class Scored(val item: TaggedQuote, val score: Int)

        val buckets = ClinicalSection.entries.associateWith { mutableListOf<Scored>() }
        for (article in articles.filterNot { it.isRetracted }) {
            val inTitle = terms.matchedParts(article.title)
            val guideline = article.studyType == StudyType.GUIDELINE
            for (located in quotes(article)) {
                val text = located.quote.text
                if (located.background || methodSentence.containsMatchIn(text)) continue
                val inSentence = terms.matchedParts(text)
                // Sorgunun her parçası başlıkta ya da cümlede geçmeli; tam metinde cümlenin kendisi de konuyu anmalı.
                if ((inTitle + inSentence).size < terms.partCount) continue
                if (located.fullText && terms.partCount > 0 && inSentence.isEmpty()) continue
                val base = sourceScore(article, latestYear) + 4 * inSentence.size + (if (located.fullText) 0 else 1)
                val direct = if (recommendation.containsMatchIn(text)) 5 else 0
                val isConclusion = !guideline && conclusion.containsMatchIn(located.quote.location)
                for ((section, tags) in classify(text, isConclusion)) {
                    buckets.getValue(section) += Scored(TaggedQuote(located.quote, tags), base + 2 * tags.size + direct)
                }
            }
        }
        return buckets.mapValues { (_, list) ->
            val perArticle = mutableMapOf<String, Int>()
            list.sortedByDescending { it.score }
                .distinctBy { scored -> scored.item.quote.text.filter(Char::isLetterOrDigit) } // aynı kılavuzun iki dergideki kopyası
                .filter { perArticle.merge(it.item.quote.article.pmid, 1, Int::plus)!! <= MAX_PER_ARTICLE }
                .take(MAX_PER_SECTION)
                .map { it.item }
        }
    }

    private fun sourceScore(article: Article, latestYear: Int): Int {
        val age = (latestYear - (article.year ?: (latestYear - 20))).coerceIn(0, 20)
        val superseded = article.notices.any { it.type == LinkedNotice.Type.UPDATED }
        return (5 - article.studyType.rank) * 3 - age / 2 - (if (superseded) 6 else 0)
    }

    internal fun classify(text: String, isConclusion: Boolean = false): Map<ClinicalSection, List<String>> = buildMap {
        val drugs = DrugLexicon.find(text)
        val hasDose = DoseExtractor.extract(text).isNotEmpty()
        val aboutTherapy = drugs.isNotEmpty() || therapy.containsMatchIn(text)
        val grades = GradeExtractor.extract(text)

        if (diagnosis.containsMatchIn(text)) {
            put(ClinicalSection.DIAGNOSIS, listOfNotNull("Kırmızı bayrak / acil".takeIf { redFlag.containsMatchIn(text) }))
        }
        if ((aboutTherapy && (isConclusion || directive.containsMatchIn(text))) || hasDose) {
            put(
                ClinicalSection.TREATMENT,
                listOfNotNull(
                    "Çalışma sonucu".takeIf { isConclusion },
                    "Birinci basamak".takeIf { firstLine.containsMatchIn(text) },
                    "Alternatif".takeIf { alternative.containsMatchIn(text) },
                    "Doz".takeIf { hasDose },
                    "Uygulama yolu".takeIf { route.containsMatchIn(text) },
                    ORGAN_DOSE_TAG.takeIf { organDose.containsMatchIn(text) },
                ),
            )
        }
        if (safety.containsMatchIn(text)) {
            put(
                ClinicalSection.SAFETY,
                listOfNotNull(
                    "Kontrendike / kaçınılmalı".takeIf { contraindication.containsMatchIn(text) },
                    "Etkileşim".takeIf { interaction.containsMatchIn(text) },
                ),
            )
        }
        if (grades.isNotEmpty()) put(ClinicalSection.EVIDENCE, grades)
    }

    const val ORGAN_DOSE_TAG = "Renal / hepatik doz"
}

object FactsExtractor {
    private val result = Regex("(?i)result|finding|outcome|conclusion|interpretation|recommendation|summary")
    private val conclusion = Regex("(?i)conclusion|interpretation|recommendation|relevance|authors' conclusions")
    private val concluding = Regex("(?i)^(in conclusion|overall|these (?:results|findings|data)|our (?:results|findings)|in summary|in (?:adults|patients|people|children|critically)|among)\\b")

    /** Yalnızca özet metni kullanılır; tam metindeki alt analizler makalenin ana bulgusuyla karıştırılmaz. */
    fun extract(article: Article): StudyFacts {
        val text = article.abstract.joinToString("\n") { it.text }
        val quotes = ClinicalSummary.quotes(article).filter { !it.fullText }.map { it.quote }
        val labelled = article.abstract.any { !it.label.isNullOrBlank() }
        val conclusions = if (labelled) {
            quotes.filter { conclusion.containsMatchIn(it.location) }
        } else {
            quotes.filter { concluding.containsMatchIn(it.text) }.ifEmpty { quotes.takeLast(1) }
        }
        val numeric = quotes.filter { quote ->
            (!labelled || result.containsMatchIn(quote.location)) &&
                (StatsExtractor.effects(quote.text).isNotEmpty() || StatsExtractor.pValues(quote.text).isNotEmpty())
        }
        val isPrimary = article.studyType != StudyType.GUIDELINE && article.studyType != StudyType.GUIDELINE_RELATED
        return StudyFacts(
            sampleSize = if (isPrimary) StatsExtractor.sampleSize(text) else null,
            includedStudies = if (article.studyType == StudyType.META_ANALYSIS || article.studyType == StudyType.SYSTEMATIC_REVIEW) {
                StatsExtractor.includedStudies(text)
            } else {
                null
            },
            effects = StatsExtractor.effects(text),
            pValues = StatsExtractor.pValues(text),
            nnt = StatsExtractor.nnt(text),
            evidenceGrades = Sentences.split(text).flatMap(GradeExtractor::extract).distinct(),
            findings = (conclusions.take(3) + numeric.take(3)).distinctBy { it.text },
        )
    }
}
