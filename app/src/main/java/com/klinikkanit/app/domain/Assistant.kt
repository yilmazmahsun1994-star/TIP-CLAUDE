package com.klinikkanit.app.domain

/** Yanıttaki tek bir ifade. Kaynağı olmayan ifade gösterilmez. */
data class Statement(
    val text: String,
    val sources: List<Quote>,
    /** true: [text] kaynağın birebir cümlesidir; false: yapay zekânın kaynaklardan derlediği Türkçe cümledir. */
    val verbatim: Boolean,
    /** Yanıtın hangi başlığı altında duracağı; aynı başlıktaki ifadeler birlikte gösterilir. */
    val heading: String = "",
    /** true: cümle StatPearls bölümünden; [heading] kitabın İngilizce alt başlığı olabilir. */
    val textbook: Boolean = false,
    val warnings: List<String> = emptyList(),
)

/** Raporu numaralı kanıt listesine çevirir, yapay zekâ yanıtını bu listeye karşı denetler. */
object Assistant {
    private const val MAX_EVIDENCE = 70
    private const val EXTRACTIVE_ANSWERS = 8
    private const val PER_HEADING = 3

    /** Yapay zekâ yanıtının kapanış bölümü; numarasız ve en sonda gösterilir. */
    const val SUMMARY = "Özetle"

    /** Ders kitabı bölümü bulunduğunda birincil kaynakların toplandığı başlık. */
    const val PRIMARY = "Kılavuz, meta-analiz ve RCT'lerden"
    private const val WITH_TEXTBOOK = 4
    private val scopeOnly = Regex("(?i)^(recommendations|topics|this guideline) (cover|include|address)|strategies differed")
    private const val CAUSES = "Nedenler ve risk etkenleri"

    private val intents = listOf(
        ClinicalSection.SAFETY to Regex("kontrendik|etkiles|yan etki|advers|toksis|zarar|guvenli|kacin|sakinca"),
        ClinicalSection.EVIDENCE to Regex("kanit duzey|oneri sinif|grade|oneri duzey"),
        ClinicalSection.DIAGNOSIS to Regex("\\btani|kriter|kirmizi bayrak|evrele|tarama|ayirici|suphe"),
        ClinicalSection.TREATMENT to Regex("tedavi|\\bdoz|ilac|basamak|yonetim|verilir|baslan|infuzyon|kac mg"),
    )
    private val causeQuestion = Regex("\\bneden(?:i|leri?|lerini?)?\\b|\\bsebe[pb]|etiyoloj|risk (?:faktor|etken)")
    /** Konu, nedenin değil sonucun yerinde durmalı: "causes of X", "X is caused by"; "cardiac arrest caused by X" değil. */
    private val causeBefore = Regex("(?i)\\b(?:causes? of|a?etiology of|risk factors? (?:for|of)|predispos\\w+ to|(?:increased|higher|greater) (?:risk|odds) (?:of|for))\\b[^.;,]{0,70}")
    private val causeAfter = Regex("(?i)[^.;,]{0,70}\\b(?:caused by|due to|results? from|attribut\\w+ to)\\b")
    private val doseQuestion = Regex("\\bdoz|kac mg|ne kadar")

    /** Sorunun hangi klinik başlığı ilgilendirdiği; belirsizse tedavi, tanı, güvenlik sırası. */
    fun sectionsFor(question: String): List<ClinicalSection> {
        val folded = QueryBuilder.fold(question)
        return intents.filter { it.second.containsMatchIn(folded) }.map { it.first }
            .ifEmpty { listOf(ClinicalSection.TREATMENT, ClinicalSection.DIAGNOSIS, ClinicalSection.SAFETY) }
    }

    /** Konuyu değil sorunun türünü anlatan terimler; aramayı daraltmaz, yanıtın başlığını seçer. */
    private val intentParts = setOf("dosage", "dose adjustment", "adverse effects", "drug interactions", "risk factors")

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

    /** Önce ders kitabı bölümünün düzeni, ardından aynı soruya kılavuz ve çalışmalardan cümleler; bölüm yoksa yalnızca ikincisi. */
    fun freeAnswer(question: String, report: EvidenceReport, chapters: List<Chapter>): List<Statement> {
        val book = Textbook.select(question, chapters)
        val primary = extractive(question, report)
        return if (book.isEmpty()) primary else book + primary.filterNot { scopeOnly.containsMatchIn(it.text) }.take(WITH_TEXTBOOK).map { it.copy(heading = PRIMARY) }
    }

    /** Yapay zekâ olmadan yanıt: soruyla ilgili başlıkların en üst sıradaki birebir cümleleri. */
    fun extractive(question: String, report: EvidenceReport): List<Statement> {
        val terms = QueryBuilder.translate(question)
        val wantsDose = doseQuestion.containsMatchIn(QueryBuilder.fold(question))
        val folded = QueryBuilder.fold(question)
        val asksCause = causeQuestion.containsMatchIn(folded)
        // Yalnızca nedeni soran soruya tedavi cümlesi eklenmez.
        val sections = if (asksCause && intents.none { it.second.containsMatchIn(folded) }) emptyList() else sectionsFor(question)
        val lists = sections.map { section -> report.sections[section].orEmpty().map { heading(section, it.tags) to it } } +
            listOf(if (asksCause) causes(report).map { CAUSES to TaggedQuote(it, emptyList()) } else emptyList())
        // Başlıklardan sırayla birer cümle alınır; tek başlık yanıtı doldurmasın.
        val mixed = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        val perHeading = mutableMapOf<String, Int>()
        return mixed.distinctBy { it.second.quote.text }
            .sortedByDescending { (_, item) ->
                terms.matchedParts(item.quote.text).size * 2 + (if (wantsDose && ("Doz" in item.tags || ClinicalSummary.ORGAN_DOSE_TAG in item.tags)) 3 else 0)
            }
            .filter { (heading, _) -> perHeading.merge(heading, 1, Int::plus)!! <= PER_HEADING }
            .take(EXTRACTIVE_ANSWERS)
            .map { (heading, item) -> Statement(item.quote.text, listOf(item.quote), verbatim = true, heading = heading) }
    }

    /** Etiketler cümlede geçen sözcüklerden gelir; başlık bu yüzden konu adıdır, "birinci basamak budur" gibi bir iddia taşımaz. */
    private fun heading(section: ClinicalSection, tags: List<String>): String = when (section) {
        ClinicalSection.DIAGNOSIS -> "Tanı ve kırmızı bayraklar"
        ClinicalSection.SAFETY -> "Kontrendikasyon, etkileşim ve advers olaylar"
        ClinicalSection.EVIDENCE -> "Kanıt düzeyi"
        ClinicalSection.TREATMENT -> when {
            ClinicalSummary.ORGAN_DOSE_TAG in tags -> "Renal / hepatik doz ayarı"
            "Doz" in tags -> "Doz ve uygulama"
            "Birinci basamak" in tags || "Alternatif" in tags -> "Birinci basamak ve alternatifler"
            else -> "Tedavi önerileri ve sonuçları"
        }
    }

    /** Konunun nedenini veya risk etkenini anan cümleler; dört klinik başlıkta yer almadıkları için metinden ayrıca aranır. */
    private fun causes(report: EvidenceReport): List<Quote> = report.articles.filterNot { it.isRetracted }
        .flatMap { ClinicalSummary.quotes(it) }
        .filter { !ClinicalSummary.methodSentence.containsMatchIn(it.quote.text) }
        .filter { located ->
            (causeBefore.findAll(located.quote.text) + causeAfter.findAll(located.quote.text)).any { report.terms.matchedParts(it.value).size == report.terms.partCount }
        }
        .sortedBy { it.quote.article.studyType.rank + (if (it.fullText) 1 else 0) }
        .map { it.quote }

    /** Yanıtın kaynak listesi; ifadelerin yanındaki [n] bu listedeki sıradır. Rapordaki kayıt DOI denetimi gibi güncel bilgileri taşır. */
    fun references(statements: List<Statement>, report: EvidenceReport?): List<Article> {
        val current = report?.articles.orEmpty().associateBy { it.pmid }
        return ordered(statements).flatMap { it.sources }.map { it.article.pmid to it.article }.distinctBy { it.first }.map { (pmid, article) -> current[pmid] ?: article }
    }

    /** Başlıklar ilk geçtikleri sırayla, özet en sonda. */
    fun groups(statements: List<Statement>): List<Pair<String, List<Statement>>> =
        statements.groupBy { it.heading }.toList().sortedBy { it.first == SUMMARY }

    private fun ordered(statements: List<Statement>) = groups(statements).flatMap { it.second }

    /** Yapay zekâya verilecek kanıtlar; sıra numarası yanıttaki atıf numarasıdır (1'den başlar). */
    fun evidence(question: String, report: EvidenceReport, chapters: List<Chapter> = emptyList()): List<Quote> {
        val first = sectionsFor(question)
        val sections = first + (ClinicalSection.entries - first.toSet())
        val quotes = sections.flatMap { report.sections[it].orEmpty() }.map { it.quote }
        val findings = report.articles.filterNot { it.isRetracted }.flatMap { report.facts[it.pmid]?.findings.orEmpty() }
        val causes = if (causeQuestion.containsMatchIn(QueryBuilder.fold(question))) causes(report).take(MAX_EVIDENCE / 2) else emptyList()
        return (Textbook.evidence(question, chapters, MAX_EVIDENCE / 3) + causes + quotes + findings).distinctBy { it.text }.take(MAX_EVIDENCE)
    }

    data class Draft(val text: String, val sources: List<Int>, val heading: String = "")
    data class Verified(val statements: List<Statement>, val rejected: Int)

    /**
     * Kaynak numarası geçersiz olan veya atıf verdiği cümlelerde bulunmayan bir sayı içeren ifade ATILIR.
     * Yazıyla verilmiş küçük sayılar ("twice" → 2) kabul edilir, ama birimli değerler edilmez.
     */
    fun verify(drafts: List<Draft>, evidence: List<Quote>): Verified {
        val allNumbers = evidence.flatMap { TranslationCheck.numbers(it.text + " " + it.article.shortName + " " + it.article.title) }.toSet()
        val statements = drafts.mapNotNull { draft ->
            val quotes = draft.sources.distinct().map { evidence.getOrNull(it - 1) ?: return@mapNotNull null }
            if (draft.text.isBlank() || quotes.isEmpty()) return@mapNotNull null
            // Yayın yılı ve kaynak adı ("KDIGO 2024") cümlede geçebilir.
            val known = quotes.flatMap { TranslationCheck.numbers(it.text + " " + it.article.shortName + " " + it.article.title) }.toSet()
            val unsupported = TranslationCheck.numbers(draft.text).filterNot { it in known }
            val measured = measured(draft.text)
            if (unsupported.any { it !in smallNumbers || it in measured }) return@mapNotNull null
            if (!unitsMatch(draft.text, quotes)) return@mapNotNull null
            // Başlık kaynak göstermez; kanıtlarda olmayan sayı taşıyan veya cümle uzunluğundaki başlık kullanılmaz.
            val heading = draft.heading.trim().trimEnd(':', '.').takeIf { it.length <= MAX_HEADING && TranslationCheck.numbers(it).all(allNumbers::contains) }.orEmpty()
            Statement(draft.text.trim(), quotes, verbatim = false, heading = heading)
        }
        return Verified(statements, drafts.size - statements.size)
    }

    private const val MAX_HEADING = 60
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
