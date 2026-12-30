package com.klinikkanit.app.domain

/** Ders kitabı bölümünden bir paragraf veya liste maddesi; [lead] kitabın kendi alt başlığıdır ("Symptomatic Treatment"). */
data class ChapterItem(val lead: String?, val text: String, val listed: Boolean = false)
data class ChapterSection(val title: String, val items: List<ChapterItem>)

/** [focus] doluysa bölüm konuyu yalnızca kısmen anlatıyordur ve sadece bu kalıbı içeren cümleler kullanılır. */
data class Chapter(val article: Article, val sections: List<ChapterSection>, val focus: Regex? = null)

/**
 * StatPearls bölümlerinden soruya uyan kısmı seçer. Cümleler birebir alıntıdır; bölüm ikincil kaynaktır,
 * bu yüzden kılavuz ve çalışmalarla karıştırılmaz ve çapraz doğrulamada sayılmaz.
 */
object Textbook {
    const val PUBLICATION_TYPE = "StatPearls"

    private const val PER_SECTION = 16
    private const val PER_LEAD_LIST = 6
    private const val MAX_STATEMENTS = 18

    private class Part(val heading: String, question: String, vararg val sections: String, val doseOnly: Boolean = false) {
        val question = Regex(question)
    }

    private val causes = Part("Nedenler ve risk etkenleri", "\\bneden(?:i|leri?|lerini?)?\\b|\\bsebe[pb]|etiyoloj|risk (?:faktor|etken)", "Etiology")
    private val treatment = Part("Tedavi", "tedavi|yonetim|basamak|verilir|baslan|\\bilac", "Treatment / Management", "Indications", "Administration")
    private val diagnosis = Part("Tanı ve değerlendirme", "(?<!ayirici )\\btani|kriter|evrele|tetkik|laboratuvar", "Evaluation")
    private val parts = listOf(
        causes,
        Part("Patofizyoloji ve etki mekanizması", "patofizyoloj|patogenez|mekanizma", "Pathophysiology", "Mechanism of Action"),
        Part("Epidemiyoloji", "epidemiyoloj|sikli[kg]|prevalans|insidans", "Epidemiology"),
        Part("Belirti ve bulgular", "belirti|semptom|\\bbulgu|klinik tablo|muayene", "History and Physical"),
        Part("Ayırıcı tanı", "ayirici tani", "Differential Diagnosis"),
        diagnosis,
        treatment,
        Part("Doz ve uygulama", "\\bdoz|kac mg|ne kadar|infuzyon", "Administration", "Treatment / Management", doseOnly = true),
        Part("Kontrendikasyonlar", "kontrendik|kacin|sakinca", "Contraindications"),
        Part("Advers etkiler", "yan etki|advers|toksis|guvenli|zarar|etkiles", "Adverse Effects", "Toxicity"),
        Part("Komplikasyonlar", "komplikasyon", "Complications"),
        Part("Prognoz", "prognoz|sagkalim|mortalite", "Prognosis"),
    )
    private val overview = Part("Tanım", "", "Introduction")
    private val pointer = Regex("(?i)\\b(see (?:table|image|figure)|this activity|table \\d|please see|statpearls)\\b")

    fun select(question: String, chapters: List<Chapter>): List<Statement> {
        val folded = QueryBuilder.fold(question)
        // "Doz" sorusu "ilaç/tedavi" sözcüğü taşısa da yalnızca doz cümlelerini ister.
        val asked = parts.filter { it.question.containsMatchIn(folded) }.let { list -> if (list.any { it.doseOnly }) list - treatment else list }
            .ifEmpty { listOf(overview, diagnosis, treatment) }
        // İki bölüm varsa (hastalık + ilaç) ilki yanıtı tek başına doldurmasın.
        val share = MAX_STATEMENTS / chapters.size.coerceAtLeast(1)
        return chapters.flatMap { chapter -> asked.flatMap { part -> pick(part, chapter) }.distinctBy { it.text }.take(share) }
    }

    private fun pick(part: Part, chapter: Chapter): List<Statement> {
        val sections = if (chapter.focus == null) part.sections.toList() else part.sections.toList() + "Differential Diagnosis" + "Pathophysiology"
        val items = sections.distinct().flatMap { name -> chapter.sections.filter { it.title.equals(name, ignoreCase = true) } }.flatMap { it.items }
        val leads = mutableMapOf<String?, Int>()
        val chosen = items.flatMap { item ->
            val sentences = if (item.listed) listOf(item.text) else Sentences.split(item.text)
            val usable = sentences.filter { text ->
                (item.listed && text.length in 12..500 || text.length in 30..600 && text.last() in ".?!):") && !pointer.containsMatchIn(text) &&
                    (chapter.focus?.containsMatchIn(text) ?: true) && (!part.doseOnly || DoseExtractor.containsDose(text))
            }
            // Paragrafın ilk cümlesi konuyu söyler; dozlar çoğunlukla sonda durur.
            val picked = if (item.listed || part.doseOnly || chapter.focus != null) usable else (usable.take(1) + usable.drop(1).sortedByDescending { DoseExtractor.containsDose(it) }.take(1)).sortedBy(usable::indexOf)
            picked.filter { item.lead == null || leads.merge(item.lead, 1, Int::plus)!! <= PER_LEAD_LIST }
                .map { Statement(it, listOf(Quote(it, chapter.article, chapter.article.shortName)), verbatim = true, heading = item.lead ?: part.heading, textbook = true) }
        }
        return chosen.take(PER_SECTION)
    }

    /** Yapay zekâya verilecek cümleler: sorulan başlıkların tamamı. */
    fun evidence(question: String, chapters: List<Chapter>, limit: Int): List<Quote> = select(question, chapters).flatMap { it.sources }.take(limit)
}

/** Arama terimine karşılık gelen bölüm başlığını seçer; yakın ama farklı konu ("Neonatal Sepsis") kabul edilmez. */
object ChapterTitles {
    private val harmless = setOf("adult", "acute", "bacterial", "primary", "overview")

    /** Kendi bölümü olmayan konular: hangi bölümde, hangi sözcüklerle anlatıldığı. */
    private val partOf = mapOf(
        "fallopian tube obstruction" to ("female infertility" to Regex("(?i)\\b(tubal|fallopian)\\b")),
        "fallopian tubes" to ("female infertility" to Regex("(?i)\\b(tubal|fallopian)\\b")),
    )

    data class Target(val title: String, val focus: Regex?)

    fun target(term: String): Target = partOf[term.lowercase()]?.let { Target(it.first, it.second) } ?: Target(term, null)

    fun best(titles: List<String>, wanted: String): Int? {
        val goal = words(wanted)
        return titles.withIndex().mapNotNull { (index, title) ->
            if (Regex("(?i)\\((nursing|archived)\\)").containsMatchIn(title)) return@mapNotNull null
            val have = words(title.replace(Regex("\\([^)]*\\)"), " "))
            val extra = have - goal.toSet()
            if (!have.containsAll(goal) || extra.any { it !in harmless }) null else index to extra.size
        }.minByOrNull { it.second }?.first
    }

    private fun words(text: String) = QueryBuilder.fold(text).replace("ae", "e").replace("oe", "e").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.map { it.removeSuffix("s") }
}
