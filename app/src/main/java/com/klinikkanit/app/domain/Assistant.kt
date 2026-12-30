package com.klinikkanit.app.domain

/** Yanıttaki tek bir ifade. Kaynağı olmayan ifade gösterilmez. */
data class Statement(
    val text: String,
    val sources: List<Quote>,
    /** true: [text] kaynağın birebir cümlesidir; false: yapay zekânın kaynaklardan derlediği Türkçe cümledir. */
    val verbatim: Boolean,
    val warnings: List<String> = emptyList(),
)

/** Raporu numaralı kanıt listesine çevirir, yapay zekâ yanıtını bu listeye karşı denetler. */
object Assistant {
    private const val MAX_EVIDENCE = 70
    private const val EXTRACTIVE_ANSWERS = 5

    private val intents = listOf(
        ClinicalSection.SAFETY to Regex("kontrendik|etkiles|yan etki|advers|toksis|zarar|guvenli|kacin|sakinca"),
        ClinicalSection.EVIDENCE to Regex("kanit duzey|oneri sinif|grade|oneri duzey"),
        ClinicalSection.DIAGNOSIS to Regex("\\btani|kriter|kirmizi bayrak|evrele|tarama|ayirici|suphe"),
        ClinicalSection.TREATMENT to Regex("tedavi|\\bdoz|ilac|basamak|yonetim|verilir|baslan|infuzyon|kac mg"),
    )
    private val doseQuestion = Regex("\\bdoz|kac mg|ne kadar")

    /** Sorunun hangi klinik başlığı ilgilendirdiği; belirsizse tedavi, tanı, güvenlik sırası. */
    fun sectionsFor(question: String): List<ClinicalSection> {
        val folded = QueryBuilder.fold(question)
        return intents.filter { it.second.containsMatchIn(folded) }.map { it.first }
            .ifEmpty { listOf(ClinicalSection.TREATMENT, ClinicalSection.DIAGNOSIS, ClinicalSection.SAFETY) }
    }

    /** Konuyu değil sorunun türünü anlatan terimler; aramayı daraltmaz, yanıtın başlığını seçer. */
    private val intentParts = setOf("dosage", "dose adjustment", "adverse effects", "drug interactions")

    data class Topic(val terms: TranslatedQuery, val ignored: List<String>)

    /** Sorudaki hastalık/ilaç terimleri; sözlükte olmayan sözcükler [Topic.ignored] ile bildirilir. Konu yoksa null. */
    fun topic(question: String): Topic? {
        val all = QueryBuilder.translate(question)
        if (all.raw) return Topic(all, emptyList())
        val unknown = all.untranslated.toSet()
        val known = all.english.filterNot { part -> part in intentParts || part.split(' ').all { it in unknown } }
        if (known.isEmpty() || known == listOf(question.trim())) return null
        return Topic(TranslatedQuery(known), all.untranslated)
    }

    /** Açık rapor sorudaki bütün konuları zaten kapsıyor mu? Konu içermeyen soru ("dozu ne kadar?") açık rapora sorulmuştur. */
    fun covers(report: EvidenceReport, topic: Topic?): Boolean =
        report.articles.isNotEmpty() && (topic == null || report.terms.english.containsAll(topic.terms.english))

    /** Yapay zekâ olmadan yanıt: soruyla ilgili başlıkların en üst sıradaki birebir cümleleri. */
    fun extractive(question: String, report: EvidenceReport): List<Statement> {
        val terms = QueryBuilder.translate(question)
        val wantsDose = doseQuestion.containsMatchIn(QueryBuilder.fold(question))
        val lists = sectionsFor(question).map { report.sections[it].orEmpty() }
        // Başlıklardan sırayla birer cümle alınır; tek başlık yanıtı doldurmasın.
        val mixed = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        return mixed.distinctBy { it.quote.text }
            .sortedByDescending { item ->
                terms.matchedParts(item.quote.text).size * 2 + (if (wantsDose && ("Doz" in item.tags || ClinicalSummary.ORGAN_DOSE_TAG in item.tags)) 3 else 0)
            }
            .take(EXTRACTIVE_ANSWERS)
            .map { Statement(it.quote.text, listOf(it.quote), verbatim = true) }
    }

    /** Yapay zekâya verilecek kanıtlar; sıra numarası yanıttaki atıf numarasıdır (1'den başlar). */
    fun evidence(question: String, report: EvidenceReport): List<Quote> {
        val first = sectionsFor(question)
        val sections = first + (ClinicalSection.entries - first.toSet())
        val quotes = sections.flatMap { report.sections[it].orEmpty() }.map { it.quote }
        val findings = report.articles.filterNot { it.isRetracted }.flatMap { report.facts[it.pmid]?.findings.orEmpty() }
        return (quotes + findings).distinctBy { it.text }.take(MAX_EVIDENCE)
    }

    data class Draft(val text: String, val sources: List<Int>)
    data class Verified(val statements: List<Statement>, val rejected: Int)

    /**
     * Kaynak numarası geçersiz olan veya atıf verdiği cümlelerde bulunmayan bir sayı içeren ifade ATILIR.
     * Yazıyla verilmiş küçük sayılar ("twice" → 2) kabul edilir, ama birimli değerler edilmez.
     */
    fun verify(drafts: List<Draft>, evidence: List<Quote>): Verified {
        val statements = drafts.mapNotNull { draft ->
            val quotes = draft.sources.distinct().map { evidence.getOrNull(it - 1) ?: return@mapNotNull null }
            if (draft.text.isBlank() || quotes.isEmpty()) return@mapNotNull null
            // Yayın yılı ve kaynak adı ("KDIGO 2024") cümlede geçebilir.
            val known = quotes.flatMap { TranslationCheck.numbers(it.text + " " + it.article.shortName + " " + it.article.title) }.toSet()
            val unsupported = TranslationCheck.numbers(draft.text).filterNot { it in known }
            val measured = measured(draft.text)
            if (unsupported.any { it !in smallNumbers || it in measured }) return@mapNotNull null
            if (!unitsMatch(draft.text, quotes)) return@mapNotNull null
            Statement(draft.text.trim(), quotes, verbatim = false)
        }
        return Verified(statements, drafts.size - statements.size)
    }

    private val smallNumbers = (1..12).map { "$it" }.toSet()
    private val unit = Regex("(\\d+(?:[.,·]\\d+)*)\\s*-?\\s*(mg|mcg|μg|µg|mikrogram|gram|g|mL|ml|mmol|mEq|kg|IU|ünite|units?|%)(?![A-Za-zçğıöşü])")
    private val percentFirst = Regex("%\\s*(\\d+(?:[.,·]\\d+)*)")

    private fun measured(text: String): Set<String> =
        (unit.findAll(text).map { it.groupValues[1] } + percentFirst.findAll(text).map { it.groupValues[1] })
            .flatMap { TranslationCheck.numbers(it) }.toSet()

    private fun canonical(unit: String) = when (unit.lowercase()) {
        "mcg", "μg", "µg", "mikrogram" -> "mcg"
        "g", "gram" -> "g"
        "iu", "ünite", "unit", "units" -> "ü"
        else -> unit.lowercase()
    }

    /** "5 mg" yazan ifade için kaynakta 5'in mg ile geçmesi gerekir; "5–10 mg" aralığında ilk sayı birimsizdir ve sorgulanmaz. */
    private fun unitsMatch(text: String, quotes: List<Quote>): Boolean {
        fun pairs(value: String) = unit.findAll(value).filter { it.groupValues[2] != "%" }
            .map { TranslationCheck.numbers(it.groupValues[1]).first() to canonical(it.groupValues[2]) }.toSet()
        val known = quotes.flatMap { pairs(it.text) }.groupBy({ it.first }, { it.second })
        return pairs(text).all { (value, u) -> known[value]?.contains(u) ?: false || quotes.any { rangeStart(it.text, value, u) } }
    }

    /** Kaynakta "5 to 10 mg" iken ifadede "5 mg" yazılması. */
    private fun rangeStart(text: String, value: String, u: String): Boolean =
        Regex("(\\d+(?:[.,·]\\d+)*)\\s*(?:-|–|−|/|to|or|and)\\s*\\d+(?:[.,·]\\d+)*\\s*-?\\s*(mg|mcg|μg|µg|g|mL|ml|mmol|mEq|kg|IU|units?)(?![A-Za-z])")
            .findAll(text).any { TranslationCheck.numbers(it.groupValues[1]).first() == value && canonical(it.groupValues[2]) == u }
}
