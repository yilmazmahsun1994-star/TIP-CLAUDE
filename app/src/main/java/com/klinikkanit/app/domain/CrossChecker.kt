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
        "Enfeksiyon" to rx("\\binfections?\\b"),
    )

    private val none = rx(
        "\\b(?:no|not|without|did not|does not|do not|nor)\\b[^.;]{0,40}\\b(?:significant(?:ly)?|differ(?:ence|ences|ent|ed)?|reduc(?:e|ed|tion)|lower|improve[d]?|increase[ds]?|decrease[ds]?|affect(?:ed)?|associated)\\b|\\bsimilar\\b|\\bnon-?significant",
    )
    private val lower = rx("\\b(?:reduc(?:ed|es|e|ing|tions?)|lower(?:ed|s|ing)?|decreas(?:ed|es|e|ing)|fewer|less|prevent(?:ed|s)?)\\b")
    private val higher = rx("\\b(?:increas(?:ed|es|e|ing)|higher|more|greater|elevated|raised)\\b")

    /** Olumsuzlama, karşıt yön veya "survival" gibi ters anlamlı sonlanımda belirsizlik varsa null döner. */
    internal fun direction(clause: String): Direction? {
        if (Regex("(?i)\\bsurvival\\b").containsMatchIn(clause)) return null
        if (none.containsMatchIn(clause)) return Direction.NONE
        val down = lower.containsMatchIn(clause)
        val up = higher.containsMatchIn(clause)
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
            // Her bağımsız kaynağın en az bir ifadesinin kapsadığı ortak bir doz var mı?
            val candidates = claims.flatMap { listOf(it.mention.low, it.mention.high) }
            val shared = candidates.any { value ->
                bySource.values.all { source -> source.any { value >= it.mention.low - EPS && value <= it.mention.high + EPS } }
            }
            CrossCheck(
                topic = "${key.first} (${key.second})",
                kind = CrossCheck.Kind.DOSE,
                agreement = agreement(bySource.size, shared),
                independentSources = bySource.size,
                claims = claims.distinctBy { it.quote.article.pmid to it.mention.raw }.map { CrossCheck.Claim(it.mention.raw, it.quote) },
            )
        }
    }

    private fun outcomeChecks(articles: List<Article>, independence: Independence): List<CrossCheck> {
        val groups = linkedMapOf<Pair<String, String>, MutableList<OutcomeClaim>>()
        for (article in articles) {
            if (article.studyType == StudyType.OTHER) continue
            val titleDrugs = DrugLexicon.find(article.title, article.substances).map { it.name }.distinct()
            for (located in ClinicalSummary.quotes(article)) {
                if (located.fullText || located.background) continue
                for (clause in clauses(located.quote.text)) {
                    val drugs = DrugLexicon.find(clause, article.substances).map { it.name }.distinct().ifEmpty { titleDrugs }
                    // İki ilacı karşılaştıran cümlede yönün hangisine ait olduğu güvenle belirlenemez.
                    val drug = drugs.singleOrNull() ?: continue
                    val outcome = outcomes.filter { it.second.containsMatchIn(clause) }.map { it.first }
                        .let { if ("Kalp yetmezliği yatışı" in it) it - "Hastaneye yatış" else it }
                        .singleOrNull() ?: continue
                    val direction = direction(clause) ?: continue
                    groups.getOrPut(drug to outcome) { mutableListOf() } += OutcomeClaim(direction, located.quote)
                }
            }
        }
        return groups.map { (key, claims) ->
            val bySource = claims.groupBy { independence.groupOf(it.quote.article) }
            CrossCheck(
                topic = "${key.first} → ${key.second}",
                kind = CrossCheck.Kind.OUTCOME,
                agreement = agreement(bySource.size, claims.map { it.direction }.distinct().size == 1),
                independentSources = bySource.size,
                claims = claims.distinctBy { it.quote.article.pmid to it.direction }.map { CrossCheck.Claim(it.direction.label, it.quote) },
            )
        }
    }

    private fun agreement(sources: Int, compatible: Boolean): Agreement = when {
        sources < 2 -> Agreement.SINGLE
        !compatible -> Agreement.CONFLICT
        sources < REQUIRED_SOURCES -> Agreement.PARTIAL
        else -> Agreement.CONSENSUS
    }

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
