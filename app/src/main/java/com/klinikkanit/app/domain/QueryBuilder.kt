package com.klinikkanit.app.domain

/**
 * [english] PubMed'e gönderilen konu parçaları, [untranslated] sözlükte bulunmayıp olduğu gibi gönderilen
 * Türkçe sorgu sözcükleridir. Kullanıcı ikisini de ekranda görür; çeviri asla gizli yapılmaz.
 */
data class TranslatedQuery(
    val english: List<String>,
    val untranslated: List<String> = emptyList(),
    /** Kullanıcı PubMed sözdizimi yazdıysa sorgu hiç değiştirilmez. */
    val raw: Boolean = false,
) {
    val display: String get() = english.joinToString(" + ")
    val topic: String get() = if (raw) "(${english.single()})" else english.joinToString(" AND ") { "($it)" }

    /** Her sorgu parçası için: o parçayı metinde tanımaya yarayan kalıp. */
    private val matchers: List<Regex> by lazy {
        if (raw) return@lazy emptyList()
        english.map { part ->
            val words = part.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }
            val stems = words.map { normalise(it) }.filter { it.length >= 4 && it !in generic }
                .map { if (it.startsWith("dosag")) "dos" else it.take(7) }
            // "acute kidney injury" → AKI: kılavuz gövdelerinde çoğunlukla yalnızca kısaltma geçer.
            val initials = if (words.size in 2..4) words.joinToString("") { it.take(1).uppercase() } else null
            val alternatives = stems.map { "(?i:\\b$it)" } + listOfNotNull(initials?.let { "\\b$it\\b" })
            Regex(alternatives.ifEmpty { listOf(Regex.escape(part)) }.joinToString("|"))
        }
    }

    /** Metinde karşılığı bulunan sorgu parçalarının sırası; ham PubMed sorgusunda hepsi var sayılır. */
    fun matchedParts(text: String): Set<Int> {
        val clean = normalise(text, keepCase = true)
        return matchers.indices.filter { matchers[it].containsMatchIn(clean) }.toSet()
    }

    val partCount: Int get() = if (raw) 0 else english.size

    private companion object {
        val generic = setOf("acute", "chronic", "disease", "diseases", "syndrome", "with", "type", "kidney", "renal", "heart", "failure", "injury")

        /** İngiliz ve Amerikan yazımını birleştirir: haemodialysis / hemodialysis. */
        fun normalise(text: String, keepCase: Boolean = false): String {
            val merged = text.replace("ae", "e").replace("oe", "e")
            return if (keepCase) merged else merged.lowercase()
        }
    }
}

object QueryBuilder {
    private val pubmedSyntax = Regex("\\[[A-Za-z :]+]|\\b(AND|OR|NOT)\\b")

    /** Çekim eki için izin verilen en fazla fazladan harf ("yetmezli" + "gindeki"). */
    private const val MAX_SUFFIX = 7

    /** Üç harfli kökler ("şok", "doz") yalnızca bu eklerle eşleşir; serbest ek başka sözcükleri de yakalardı. */
    private val shortSuffixes = setOf("a", "e", "i", "u", "da", "de", "ta", "te", "dan", "den", "tan", "ten", "in", "un", "lu", "li", "lar", "ler", "lari", "leri", "unda", "inda", "unu", "ini")

    private const val EXCLUDED = "Retracted Publication[pt] OR Comment[pt] OR Letter[pt] OR Editorial[pt] OR " +
        "News[pt] OR Clinical Trial Protocol[pt] OR (animals[mh] NOT humans[mh]) OR " +
        // Henüz MeSH ile dizinlenmemiş veteriner yayınları
        "veterinary[ti] OR feline[ti] OR canine[ti] OR cats[ti] OR dogs[ti] OR equine[ti] OR " +
        "J Feline Med Surg[ta] OR J Vet Intern Med[ta] OR \"J Vet Emerg Crit Care (San Antonio)\"[ta]"

    private const val NATIONAL = "Turkey[ti] OR Turkish[ti] OR Turkiye[ti] OR Turkey[pl] OR Turkey[ad] OR Turkiye[ad]"

    private val highImpact = listOf(
        "N Engl J Med", "Lancet", "JAMA", "BMJ", "Cochrane Database Syst Rev", "Ann Intern Med", "Nat Med",
        "JAMA Intern Med", "Circulation", "Eur Heart J", "J Am Coll Cardiol", "Kidney Int", "J Am Soc Nephrol",
        "Am J Kidney Dis", "Lancet Respir Med", "Lancet Infect Dis", "Lancet Diabetes Endocrinol", "Lancet Neurol",
        "Clin Infect Dis", "Intensive Care Med", "Am J Respir Crit Care Med", "Diabetes Care", "Gut", "Blood",
    ).joinToString(" OR ") { "\"$it\"[ta]" }

    fun fold(text: String): String = buildString {
        for (c in text) append(
            when (c) {
                'İ', 'I', 'ı', 'î', 'Î' -> 'i'
                'ş', 'Ş' -> 's'
                'ğ', 'Ğ' -> 'g'
                'ü', 'Ü', 'û' -> 'u'
                'ö', 'Ö' -> 'o'
                'ç', 'Ç' -> 'c'
                'â', 'Â' -> 'a'
                else -> c.lowercaseChar()
            },
        )
    }

    fun translate(input: String): TranslatedQuery {
        val text = input.trim()
        if (pubmedSyntax.containsMatchIn(text)) return TranslatedQuery(listOf(text), raw = true)

        val words = text.split(Regex("[\\s,;:?!()\"/]+")).filter { it.isNotBlank() }
        if (words.size == 1 && fold(words[0]) == "gut") return TranslatedQuery(listOf("gout"))

        val folded = words.map { fold(it.substringBefore('\'').substringBefore('’')) }
        val parts = mutableListOf<String>()
        val unknown = mutableListOf<String>()
        val pending = mutableListOf<String>()
        var translatedAny = false
        fun flush() {
            if (pending.isNotEmpty()) parts += pending.joinToString(" ")
            pending.clear()
        }

        var i = 0
        while (i < words.size) {
            val match = longestMatch(folded, i) ?: DrugLexicon.fromTurkish(folded[i])?.let { 1 to it }
            when {
                match != null && match.second in classNouns -> {
                    // "Kawasaki hastalığı" → "Kawasaki disease"; önünde özel ad yoksa ("bu hastalığın") arama terimi değildir.
                    if (pending.isNotEmpty()) {
                        parts += pending.joinToString(" ", postfix = " ${match.second}") { plain(it) }
                        repeat(pending.size) { unknown.removeAt(unknown.lastIndex) }
                        pending.clear()
                        if (!match.second.startsWith(folded[i])) translatedAny = true
                    }
                    i += match.first
                }
                match != null -> {
                    flush()
                    parts += match.second
                    // "sepsis" gibi iki dilde aynı yazılan sözcükler sorgunun Türkçe olduğunu göstermez.
                    val source = folded.subList(i, i + match.first).joinToString(" ")
                    if (!match.second.lowercase().startsWith(source)) translatedAny = true
                    i += match.first
                }
                folded[i] in ClinicalDictionary.ignored -> {
                    flush()
                    i++
                }
                else -> {
                    pending += words[i]
                    unknown += words[i]
                    i++
                }
            }
        }
        flush()
        val turkish = translatedAny || text.any { it in "ışğİŞĞ" }
        return TranslatedQuery(
            english = parts.distinct().ifEmpty { listOf(text) },
            untranslated = if (turkish) unknown.filterNot { it.all(Char::isDigit) } else emptyList(),
        )
    }

    private val classNouns = setOf("syndrome", "disease", "crisis")

    /** "Behçet" → "Behcet": özel adın Türkçe harfleri sadeleşir, büyük harfi kalır. */
    private fun plain(word: String): String = word.map { c -> if (c.code < 128) c else fold(c.toString()).single().let { if (c.isUpperCase()) it.uppercaseChar() else it } }.joinToString("")

    private fun longestMatch(words: List<String>, start: Int): Pair<Int, String>? {
        for (length in minOf(ClinicalDictionary.longestPhrase, words.size - start) downTo 1) {
            val slice = words.subList(start, start + length)
            // Aynı uzunlukta birden çok kök uyarsa en uzun (en özgül) kök seçilir.
            ClinicalDictionary.phrases.entries
                .filter { (stems, _) -> stems.size == length && stems.indices.all { matches(slice[it], stems[it]) } }
                .maxByOrNull { (stems, _) -> stems.sumOf { it.length } }
                ?.let { return length to it.value }
        }
        return null
    }

    private fun matches(word: String, stem: String): Boolean =
        word == stem || (stem.length == 3 && word.startsWith(stem) && word.substring(3) in shortSuffixes) || (stem.length >= 4 && word.startsWith(stem) && word.length - stem.length <= MAX_SUFFIX)

    fun pubmedQuery(request: SearchRequest, terms: TranslatedQuery, source: SourceFilter): String {
        val type = when (source) {
            SourceFilter.GUIDELINE -> "Practice Guideline[pt] OR Guideline[pt]"
            SourceFilter.META_ANALYSIS -> "Meta-Analysis[pt] OR Systematic Review[pt] OR \"Cochrane Database Syst Rev\"[ta]"
            SourceFilter.RCT -> "Randomized Controlled Trial[pt]"
        }
        return buildList {
            add(terms.topic)
            add("($type)")
            request.specialty.pubmed?.let { add("($it)") }
            // Kılavuzlar çoğunlukla dernek dergilerinde çıkar; dergi süzgeci onlara uygulanmaz.
            if (request.highImpactOnly && source != SourceFilter.GUIDELINE) add("($highImpact)")
            if (request.nationalOnly) add("($NATIONAL)")
            add("${request.fromYear}:${request.toYear}[dp]")
        }.joinToString(" AND ") + " NOT ($EXCLUDED)"
    }
}
