package com.klinikkanit.app.domain

/**
 * Aynı ilaç+birim için dozları, aynı ilaç+sonlanım için etki yönünü kaynaklar arasında karşılaştırır.
 *
 * Bilinçli olarak temkinlidir: "Mutabakat" yalnızca en az [REQUIRED_SOURCES] BAĞIMSIZ kaynak uyuşuyor ve
 * hiçbir kaynak aksini söylemiyorsa verilir. Aynı ekibin/kurumun yayınları tek kaynak sayılır.
 */
object CrossChecker {
    const val REQUIRED_SOURCES = 3

    enum class Direction(val label: String) { LOWER("azalma"), HIGHER("artış"), NONE("anlamlı fark yok") }

    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val outcomes: List<Pair<String, Regex>> = listOf(
        "Mortalite" to rx("\\b(mortality|deaths?|survival)\\b"),
        "Majör kardiyovasküler olay" to rx("\\b(major adverse cardiovascular events?|MACE|cardiovascular events?)\\b"),
        "Kalp yetmezliği yatışı" to rx("\\bhospitali[sz]ations? for heart failure|heart failure hospitali[sz]ations?\\b"),
        "Hastaneye yatış" to rx("\\bhospitali[sz]ations?|hospital admissions?\\b"),
        "Böbrek hastalığı progresyonu" to rx("\\b(kidney failure|end-stage (?:kidney|renal) disease|ESKD|ESRD|(?:kidney|renal) disease progression|progression of (?:chronic )?kidney disease|kidney outcomes?)\\b"),
        "Akut böbrek hasarı" to rx("\\b(acute kidney injury|AKI)\\b"),
        "Renal replasman ihtiyacı" to rx("\\b(renal|kidney)[- ]replacement therapy\\b"),
        "İnme" to rx("\\bstrokes?\\b"),
        "Miyokard enfarktüsü" to rx("\\bmyocardial infarctions?\\b"),
        "Venöz tromboembolizm" to rx("\\b(venous thromboembolism|VTE|pulmonary embolism|deep[- ]vein thrombosis)\\b"),
        "Kanama" to rx("\\b(bleeding|h(?:a)?emorrhage)\\b"),
        "Hiperkalemi" to rx("\\bhyperk(?:a)?l(?:a)?emia\\b"),
        "Hipoglisemi" to rx("\\bhypoglyc(?:a)?emia\\b"),
        "Hipotansiyon" to rx("\\bhypotension\\b"),
        "İdrar yolu enfeksiyonu" to rx("\\burinary tract infections?\\b"),
        "Genital enfeksiyon" to rx("\\bgenital (?:tract |mycotic )?infections?\\b"),
    )

    // Yön sözcüğü sonlanımı doğrudan nitelemelidir; aynı cümlede geçmesi yetmez.
    private const val DOWN = "reduc(?:ed|es|e|ing|tions? in)|lower(?:ed|s|ing)?|decreas(?:ed|es|e|ing)|fewer|prevent(?:ed|s)?"
    private const val UP = "increas(?:ed|es|e|ing)|higher|greater|elevated|raised"
    private const val BRIDGE = "(?:\\s+(?!(?:in|with|among|than|versus|vs|patients?|treatment|therapy|target|resolution|control|and|or|but)\\b)[A-Za-z-]+){0,6}\\s+$"
    private const val VERB = "^\\s*(?:(?:rates?|risks?|events?|incidence)\\s+)?(?:was|were)\\s+(?:also\\s+)?(?:statistically\\s+)?(?:significantly\\s+)?"
    private val lowerBefore = rx("\\b(?:$DOWN)$BRIDGE")
    private val higherBefore = rx("\\b(?:$UP)$BRIDGE")
    private const val END = "(?=\\s*(?:(?:in|with|for|among|by|on|during|after|than)\\b|[.,;()]|$))"
    private val lowerAfter = rx("$VERB(?:lower|reduced|decreased|less (?:frequent|common))$END")
    private val higherAfter = rx("$VERB(?:higher|increased|greater|more (?:frequent|common))$END")
    private val noneBefore = rx(
        "\\b(?:no|not|nor|without)\\b[^.;,]{0,40}\\b(?:differen(?:ce|ces|t)|reduc\\w*|lower\\w*|increas\\w*|decreas\\w*|effect|affect\\w*|associated)\\b[^.;,]{0,40}$|\\bsimilar\\s+(?:\\w+\\s+){0,4}$",
    )
    private val noneAfter = rx("^[^.;,]{0,25}\\b(?:was|were|did)\\s+(?:also\\s+)?(?:similar|comparable|not\\b)")

    /** Birleşik sonlanımda ("death or worsening HF") yön tek bileşene atfedilemez. */
    private val composite = rx("\\b(?:composite|primary (?:outcome|end ?point)|differences? in reducing|rank(?:ed|ing|ings)?|probability)\\b")
    private val joined = Regex("(?i)^(?:\\s+\\w+){0,3}\\s*,?\\s+or\\b")

    /** Plasebo/standart bakım dışında bir karşılaştırma kolu: yön hangi ilaca ait, metinden güvenle bilinemez. */
    private val activeComparator = rx(
        "\\b(?:versus|vs\\.?|than|(?:compared|relative) (?:with|to)|comparing|in comparison (?:with|to))\\s+(?!(?:the\\s+)?(?:placebo|controls?\\b|usual care|standard (?:of )?care|no (?:treatment|therapy)))",
    )

    internal fun direction(clause: String, outcome: Regex): Direction? {
        if (Regex("(?i)\\bsurvival\\b").containsMatchIn(clause) || composite.containsMatchIn(clause)) return null
        val match = outcome.find(clause) ?: return null
        val before = clause.substring(0, match.range.first)
        val after = clause.substring(match.range.last + 1)
        if (joined.containsMatchIn(after)) return null
        if (noneBefore.containsMatchIn(before) || noneAfter.containsMatchIn(after)) return Direction.NONE
        val down = lowerBefore.containsMatchIn(before) || lowerAfter.containsMatchIn(after)
        val up = higherBefore.containsMatchIn(before) || higherAfter.containsMatchIn(after)
        return when {
            down && !up -> Direction.LOWER
            up && !down -> Direction.HIGHER
            else -> null
        }
    }

    private data class DoseClaim(val mention: DoseMention, val quote: Quote)
    private data class OutcomeClaim(val direction: Direction, val quote: Quote)

    fun check(articles: List<Article>): List<CrossCheck> {
        val usable = articles.filterNot { it.isRetracted }
        val independence = Independence(usable)
        return (doseChecks(usable, independence) + outcomeChecks(usable, independence)).sortedWith(
            compareByDescending<CrossCheck> { it.independentSources >= 2 }
                .thenBy { it.agreement.ordinal }
                .thenByDescending { it.independentSources }
                .thenBy { it.topic },
        )
    }

    private fun doseChecks(articles: List<Article>, independence: Independence): List<CrossCheck> {
        val groups = linkedMapOf<Pair<String, String>, MutableList<DoseClaim>>()
        for (article in articles) for (located in ClinicalSummary.quotes(article)) {
            for (mention in DoseExtractor.extract(located.quote.text, article.substances)) {
                groups.getOrPut(mention.drug to mention.unit) { mutableListOf() } += DoseClaim(mention, located.quote)
            }
        }
        return groups.map { (key, claims) ->
            val bySource = claims.groupBy { independence.groupOf(it.quote.article) }
            // Her doz değerini kaç bağımsız kaynak destekliyor (aralık veren kaynak, aralıktaki değerleri destekler)?
            val support = claims.flatMap { listOf(it.mention.low, it.mention.high) }.distinct().associateWith { value ->
                bySource.values.count { source -> source.any { value >= it.mention.low - EPS && value <= it.mention.high + EPS } }
            }.entries.sortedWith(compareByDescending<Map.Entry<Double, Int>> { it.value }.thenBy { it.key })
            CrossCheck(
                topic = "${key.first} (${key.second})",
                kind = CrossCheck.Kind.DOSE,
                agreement = agreement(bySource.size, support.first().value),
                breakdown = support.take(4).map { (value, count) -> "${format(value)} ${key.second}: $count/${bySource.size} kaynak" },
                independentSources = bySource.size,
                claims = claims.distinctBy { independence.groupOf(it.quote.article) to it.mention.raw }.map { CrossCheck.Claim(it.mention.raw, it.quote) },
            )
        }
    }

    private fun outcomeChecks(articles: List<Article>, independence: Independence): List<CrossCheck> {
        val groups = linkedMapOf<Pair<String, String>, MutableList<OutcomeClaim>>()
        for (article in articles) {
            if (article.studyType == StudyType.OTHER) continue
            if (DrugLexicon.find(article.title, article.substances).distinctBy { it.name }.size > 1 || activeComparator.containsMatchIn(article.title)) continue
            for (located in ClinicalSummary.quotes(article)) {
                if (located.fullText || located.background || activeComparator.containsMatchIn(located.quote.text)) continue
                for (clause in clauses(located.quote.text)) {
                    val drugs = DrugLexicon.find(clause, article.substances).map { it.name }.distinct()
                    // İlacı anmayan veya iki ilacı birden anan cümlede yönün hangisine ait olduğu güvenle belirlenemez.
                    val drug = drugs.singleOrNull() ?: continue
                    val matched = outcomes.filter { it.second.containsMatchIn(clause) }
                        .let { found -> if (found.any { it.first == "Kalp yetmezliği yatışı" }) found.filterNot { it.first == "Hastaneye yatış" } else found }
                    for ((outcome, pattern) in matched) {
                        val direction = direction(clause, pattern) ?: continue
                        groups.getOrPut(drug to outcome) { mutableListOf() } += OutcomeClaim(direction, located.quote)
                    }
                }
            }
        }
        return groups.map { (key, claims) ->
            val bySource = claims.groupBy { independence.groupOf(it.quote.article) }
            val directions = claims.groupBy { it.direction }
                .map { (direction, list) -> direction to list.map { independence.groupOf(it.quote.article) }.distinct().size }
                .sortedByDescending { it.second }
            CrossCheck(
                topic = "${key.first} → ${key.second}",
                kind = CrossCheck.Kind.OUTCOME,
                agreement = directions.first().let { (_, count) -> if (directions.size > 1) Agreement.CONFLICT else agreement(bySource.size, count) },
                breakdown = directions.map { (direction, count) -> "${direction.label}: $count/${bySource.size} kaynak" },
                independentSources = bySource.size,
                claims = claims.distinctBy { independence.groupOf(it.quote.article) to it.direction }.map { CrossCheck.Claim(it.direction.label, it.quote) },
            )
        }
    }

    private fun agreement(sources: Int, support: Int): Agreement = when {
        sources < 2 -> Agreement.SINGLE
        support == sources -> if (sources >= REQUIRED_SOURCES) Agreement.CONSENSUS else Agreement.PARTIAL
        support >= REQUIRED_SOURCES -> Agreement.MAJORITY
        else -> Agreement.CONFLICT
    }

    private fun format(value: Double): String =
        java.math.BigDecimal(value).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** "X mortaliteyi azalttı ancak kanamayı artırdı" gibi cümlelerde her sonlanımı kendi yan cümlesiyle değerlendir. */
    private fun clauses(sentence: String): List<String> =
        sentence.split(Regex(";|,? \\b(?:but|whereas|while|although|however)\\b", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.length > 15 }

    private const val EPS = 1e-9
}

/** Ortak ilk/son yazar, ortak kurum veya aynı başlık → aynı kaynak grubu (union-find). */
class Independence(articles: List<Article>) {
    private val parent = articles.associate { it.pmid to it.pmid }.toMutableMap()

    init {
        val seen = mutableMapOf<String, String>()
        for (article in articles) for (key in keys(article)) {
            val other = seen.putIfAbsent(key, article.pmid) ?: continue
            parent[root(article.pmid)] = root(other)
        }
    }

    private fun keys(article: Article): List<String> = buildList {
        article.authors.firstOrNull()?.let { add("a:$it") }
        article.authors.lastOrNull()?.let { add("a:$it") }
        article.collectives.forEach { add("c:" + it.lowercase()) }
        article.organisation?.let { add("o:$it") }
        add("t:" + article.title.lowercase().filter { it.isLetterOrDigit() })
    }

    private fun root(pmid: String): String {
        var current = pmid
        while (parent.getValue(current) != current) current = parent.getValue(current)
        return current
    }

    fun groupOf(article: Article): String = root(article.pmid)
}
