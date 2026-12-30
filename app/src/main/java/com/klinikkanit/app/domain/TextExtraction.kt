package com.klinikkanit.app.domain

/*
 * Bu dosyadaki hiçbir işlev metin ÜRETMEZ: yalnızca kaynak metindeki cümleleri ve sayısal ifadeleri
 * değiştirmeden seçer. Metinde açıkça yazmayan değer için null / boş liste döner.
 */

object Sentences {
    private val abbreviations = setOf(
        "vs", "e.g", "i.e", "al", "fig", "figs", "no", "nos", "approx", "dr", "st", "etc", "cf", "ref", "refs",
        "resp", "vol", "ca", "incl", "max", "min", "tab", "eq", "sect", "chap", "rec",
    )

    fun split(text: String): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        val result = mutableListOf<String>()
        var start = 0
        for (i in clean.indices) {
            if (clean[i] !in ".?!") continue
            // Cümle sonu: noktadan sonra (varsa kapanan parantez/atıf) boşluk ve büyük harf, rakam ya da açılan ayraç.
            var end = i + 1
            while (end < clean.length && clean[end] in ")]\"”’") end++
            if (end < clean.length) {
                if (clean[end] != ' ') continue
                val next = clean.getOrNull(end + 1) ?: continue
                if (!(next.isUpperCase() || next.isDigit() || next in "([\"“≥≤<>")) continue
                if (clean[i] == '.' && endsWithAbbreviation(clean.substring(start, i))) continue
            }
            clean.substring(start, end).trim().takeIf { it.isNotEmpty() }?.let(result::add)
            start = end
        }
        clean.substring(start.coerceAtMost(clean.length)).trim().takeIf { it.isNotEmpty() }?.let(result::add)
        return result
    }

    private fun endsWithAbbreviation(before: String): Boolean {
        val last = before.substringAfterLast(' ').trimStart('(', '[')
        return last.lowercase() in abbreviations || (last.length == 1 && last[0].isUpperCase())
    }
}

object StatsExtractor {
    // Lancet ondalık ayırıcı olarak "·" kullanır; aralıklarda -, –, −, "to" ve virgül görülür.
    private const val NUM = "[-−–]?\\d+(?:[.,·]\\d+)*"
    private const val RANGE = "$NUM\\s*%?\\s*(?:-|–|−|—|to|,|;)\\s*$NUM\\s*%?"

    private val pValue = Regex("(?<![A-Za-z])[Pp](?:[ -]?values?)?(?:\\s+for\\s+[a-z -]{3,30}?)?\\s*(?:[<>=≤≥]|&lt;)\\s*0?[.·]\\d+")

    private const val MEASURE = "(?:adjusted |pooled |summary |weighted |standardi[sz]ed |absolute |risk[- ])*" +
        "(?:hazard ratios?|odds ratios?|risk ratios?|relative risks?|rate ratios?|risk differences?|mean differences?|win ratios?|" +
        "a?HRs?|a?ORs?|a?RRs?|IRRs?|RDs?|S?MDs?|WMDs?)"
    private val effect = Regex(
        "\\b$MEASURE\\b[^.;()]{0,25}?[\\s:=,(\\[]$NUM\\s*%?[^.;]{0,20}?[;,]?\\s*" +
            "\\(?\\[?\\s*9[05](?:[.·]\\d)?\\s*%\\s*(?:CIs?|CrIs?|confidence intervals?|credible intervals?)" +
            "(?:\\s*[(\\[]\\s*CrI?\\s*[)\\]]|\\s*[(\\[]\\s*CI\\s*[)\\]])?\\s*[:,=]?\\s*[(\\[]?\\s*$RANGE",
        RegexOption.IGNORE_CASE,
    )
    private val intervalOnly = Regex(
        "$NUM\\s*%?[^.;()]{0,30}[(\\[]\\s*9[05]\\s*%\\s*(?:CI|CrI|confidence interval)(?:\\s*\\[CI])?\\s*[:,=]?\\s*$RANGE",
        RegexOption.IGNORE_CASE,
    )

    private val nnt = Regex(
        "\\b(?:numbers?[- ]needed[- ]to[- ](?:treat|harm)(?:\\s*\\[?\\(?NN[TH]\\)?]?)?|NN[TH]s?)\\b" +
            "[^.;\\d]{0,60}\\d+(?:[.·]\\d+)?(?:\\s*[(\\[][^)\\]]{0,60}[)\\]])?",
    )

    private const val COUNT = "\\d{1,3}(?:[,  ]\\d{3})+|\\d+"
    private const val PEOPLE = "(?:patients?|participants?|adults?|children|infants?|subjects?|individuals?|women|men|persons?|people)"
    private val sampleStrong = Regex(
        "(?i)\\b(?:$COUNT)\\s+(?:[a-z-]+\\s+){0,4}?$PEOPLE\\b[^.;]{0,40}\\b(?:were|underwent|was)\\s+(?:randomly|randomi[sz]ed|enrolled|included|recruited|assigned|analy[sz]ed)" +
            "|\\b(?:randomi[sz]ed|enrolled|included|recruited|randomly assigned|assigned|involving|comprising|with|totaling|totalling|total of|data from|we analy[sz]ed)\\s+(?:a total of\\s+)?(?:$COUNT)\\s+(?:[a-z-]+\\s+){0,4}?$PEOPLE\\b" +
            "|\\b(?:trials?|studies|RCTs)\\s*[(\\[,:]?\\s*(?:and|with|involving|including|enrolling|comprising)?\\s*\\(?(?:$COUNT)\\s+(?:[a-z-]+\\s+){0,3}?$PEOPLE\\b",
    )
    private val sampleN = Regex("\\b[nN]\\s*=\\s*(?:$COUNT)")
    private val sampleWeak = Regex("(?i)(?<![.\\d])\\b(?:$COUNT)\\s+(?:[a-z-]+\\s+){0,3}?$PEOPLE\\b")

    private val studies = Regex(
        "(?i)\\b(?:$COUNT|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty)\\s+" +
            "(?:[a-z-]+\\s+){0,4}?(?:trials|studies|RCTs|articles|reports)\\b",
    )

    fun pValues(text: String): List<String> = pValue.values(text)

    fun effects(text: String): List<String> = effect.values(text).ifEmpty { intervalOnly.values(text) }

    fun nnt(text: String): List<String> = nnt.values(text)

    /** Metinde geçtiği biçimiyle örneklem ifadesi (ör. "enrolled 4304 participants"). */
    fun sampleSize(text: String): String? {
        val candidates = sampleStrong.values(text)
        // Alt grup sayıları yerine çalışmanın bütününü seçmek için en büyük sayı alınır.
        return candidates.maxByOrNull(::largestNumber)
            ?: sampleN.values(text).maxByOrNull(::largestNumber)
            ?: sampleWeak.values(text).maxByOrNull(::largestNumber)
    }

    fun includedStudies(text: String): String? = studies.values(text).firstOrNull()

    private fun largestNumber(text: String): Long =
        Regex(COUNT).findAll(text).mapNotNull { m -> m.value.filter(Char::isDigit).toLongOrNull() }.maxOrNull() ?: 0

    private fun Regex.values(text: String): List<String> =
        findAll(text).map { it.value.trim().trim(',', ';', '(', '[').trim() }.map(::closeBrackets).distinct().toList()

    /** Eşleşme parantez içinde bittiyse yalnızca eksik kapanışı ekler; sayılara dokunmaz. */
    private fun closeBrackets(text: String): String {
        val round = text.count { it == '(' } - text.count { it == ')' }
        val square = text.count { it == '[' } - text.count { it == ']' }
        return text + "]".repeat(square.coerceAtLeast(0)) + ")".repeat(round.coerceAtLeast(0))
    }
}

object GradeExtractor {
    private val explicit = listOf(
        // "(1B)", "Grade 2C": çıplak "1A" fenotip, faz veya şekil numarası olabileceği için kabul edilmez.
        Regex("(?<=[(\\[])(?:Grade\\s*)?[12][A-D](?=[)\\]])"),
        Regex("\\b(?:GRADE|Grade|grade)\\s*:?\\s*[12][A-D]\\b"),
        Regex("(?i)\\b(?:strong|weak|conditional)(?:ly)?\\s+recommendations?\\s*[,;(:-]*\\s*(?:based on\\s+|with\\s+)?(?:very low|low|moderate|high)[- ]?(?:to[- ](?:low|moderate|high)[- ])?(?:quality|certainty|level)?(?:\\s+(?:of\\s+)?evidence)?"),
        Regex("(?i)\\b(?:very low|low|moderate|high)(?:[- ]to[- ](?:very low|low|moderate|high))?[- ](?:quality|certainty)(?:\\s+(?:of\\s+)?(?:the\\s+)?evidence)"),
        Regex("(?i)\\bcertainty of (?:the )?evidence (?:was|is|were) (?:rated (?:as )?|judged (?:as |to be )?)?(?:very low|low|moderate|high)"),
        Regex("\\b(?:LOE|[Ll]evels? of [Ee]vidence|[Ee]vidence [Ll]evel)\\s*:?,?\\s*(?:[ABC](?:-(?:R|NR|LD|EO))?|[1-5][a-c]?|I{1,3}|IV)\\b"),
        Regex("(?i)\\b(?:good practice (?:statement|point)|practice point|ungraded (?:statement|recommendation)|not graded)\\b"),
    )
    private val recommendationClass =
        Regex("\\b(?:COR|[Cc]lass(?: of [Rr]ecommendation)?)\\s*:?\\s*(?:I{1,3}[ab]?|1|2a|2b|2|3)\\b(?![ -]?(?:antiarrhythmic|obesity|heart))")
    private val classContext = Regex("(?i)\\brecommend|level of evidence|\\bLOE\\b|\\bCOR\\b|\\blevel [ABC]\\b")
    private val otherClass = Regex("(?i)NYHA|functional class|New York Heart|WHO class|Killip|Child|obesity|antiarrhythmic|lupus nephritis|biopsy")

    fun extract(sentence: String): List<String> {
        val found = explicit.flatMap { regex -> regex.findAll(sentence).map { it.value.trim(' ', ',', ';', '(', ':') } }.toMutableList()
        if (classContext.containsMatchIn(sentence) && !otherClass.containsMatchIn(sentence)) {
            found += recommendationClass.findAll(sentence).map { it.value }
        }
        // Daha uzun bir ifadenin içinde zaten geçenleri tekrar gösterme.
        return found.distinct().filter { a -> found.none { b -> b != a && b.contains(a) } }
    }
}

data class DoseMention(
    val drug: String,
    val low: Double,
    val high: Double,
    /** Karşılaştırılabilirlik anahtarı: birim + kg başına + zaman + yükleme/idame bağlamı. */
    val unit: String,
    val raw: String,
)

object DoseExtractor {
    private const val VALUE = "\\d+(?:,\\d{3})*(?:[.·]\\d+)?"
    private val dose = Regex(
        "(?<![\\d.·A-Za-z])($VALUE)(?:\\s*(?:-|–|−|to)\\s*($VALUE))?\\s*[- ]?\\s*" +
            "(mcg|μg|µg|ug|mg|g|IU|units?|U|mEq|mmol|mL|ml)\\b" +
            "(?!\\s*(?:/|per )\\s*(?:dL|dl|L|l|mL|ml|mmol|mol|g|mg|24|1\\.73)\\b)" +
            "((?:\\s*(?:/|per )\\s*(?:kg|m2|m²))?)(?:\\s*(?:body weight|bodyweight))?" +
            "((?:\\s*(?:/|per )\\s*(?:day|d|h|hr|hour|min|minute|week|dose)\\b|\\s+(?:once |twice |three times |four times |thrice )?(?:daily|weekly|a day|a week)\\b" +
            "|\\s+every \\d+(?:\\s*(?:-|–|to)\\s*\\d+)? ?(?:h|hours?|weeks?|days?)\\b|\\s+(?:bid|tid|qid|qd|b\\.i\\.d|t\\.i\\.d)\\b)?)",
        RegexOption.IGNORE_CASE,
    )
    private val loading = Regex("(?i)\\b(loading|bolus|initial|starting|single)\\b")
    private val maximum = Regex("(?i)\\b(max(?:imum|imal)?|up to|not (?:to )?exceed(?:ing)?)\\b")
    private val concentrationContext = Regex("(?i)\\b(serum|plasma|level|concentration|trough|excretion|clearance|urine output|protein intake|sodium intake)s?\\b[^.;,]{0,40}$")

    fun containsDose(sentence: String): Boolean = dose.findAll(sentence).any { !isFlowRate(it) }

    /** "30 mL/min" klirens/eGFR eşiğidir, doz değildir. */
    private fun isFlowRate(match: MatchResult): Boolean =
        match.groupValues[3].equals("ml", ignoreCase = true) && frequency(match.groupValues[5]) == "/dk"

    fun extract(sentence: String, extraDrugs: Collection<String> = emptyList()): List<DoseMention> {
        val drugs = DrugLexicon.find(sentence, extraDrugs)
        if (drugs.isEmpty()) return emptyList()
        return dose.findAll(sentence).mapNotNull { m ->
            if (isFlowRate(m)) return@mapNotNull null
            val before = sentence.substring(0, m.range.first)
            if (concentrationContext.containsMatchIn(before)) return@mapNotNull null
            val drug = drugFor(sentence, m.range, drugs) ?: return@mapNotNull null
            val low = number(m.groupValues[1]) ?: return@mapNotNull null
            val high = m.groupValues[2].takeIf { it.isNotEmpty() }?.let { number(it) ?: return@mapNotNull null } ?: low
            if (high < low) return@mapNotNull null
            val (unit, factor) = normaliseUnit(m.groupValues[3])
            val key = buildString {
                append(unit)
                val per = m.groupValues[4]
                if ("kg" in per) append("/kg") else if (per.isNotBlank()) append("/m²")
                append(frequency(m.groupValues[5]))
                val near = before.takeLast(35)
                if (loading.containsMatchIn(near) || Regex("(?i)^\\s*(loading|bolus)").containsMatchIn(sentence.substring(m.range.last + 1))) {
                    append(" · yükleme/başlangıç")
                } else if (maximum.containsMatchIn(near)) append(" · üst sınır")
            }
            DoseMention(drug, low * factor, high * factor, key, m.value.trim())
        }.toList()
    }

    /** "5 mg of X" kalıbı önceliklidir; yoksa dozdan hemen önce (en çok 60 karakter) geçen ilaç alınır. */
    private fun drugFor(sentence: String, range: IntRange, drugs: List<DrugLexicon.Hit>): String? {
        val after = Regex("(?i)^\\s*(?:of\\s+)?(?:(?:oral|intravenous|iv|subcutaneous)\\s+)?").find(sentence.substring(range.last + 1))?.value.orEmpty()
        drugs.firstOrNull { it.start == range.last + 1 + after.length && after.isNotEmpty() }?.let { return it.name }
        val previous = drugs.filter { it.end <= range.first }.maxByOrNull { it.end } ?: return null
        val gap = sentence.substring(previous.end, range.first)
        // Araya başka cümlecik girdiyse eşleştirme güvenilir değildir.
        return previous.name.takeIf { gap.length <= 60 && ';' !in gap && !Regex("(?i)\\b(versus|vs|than|placebo|whereas)\\b").containsMatchIn(gap) }
    }

    private fun number(text: String): Double? = text.replace(",", "").replace('·', '.').toDoubleOrNull()

    private fun normaliseUnit(unit: String): Pair<String, Double> = when (unit.lowercase()) {
        "mcg", "μg", "µg", "ug" -> "mg" to 0.001
        "mg" -> "mg" to 1.0
        "g" -> "mg" to 1000.0
        "iu", "unit", "units", "u" -> "ünite" to 1.0
        "meq" -> "mEq" to 1.0
        "mmol" -> "mmol" to 1.0
        else -> "mL" to 1.0
    }

    private fun frequency(text: String): String {
        val t = text.lowercase().trim()
        return when {
            t.isEmpty() -> ""
            "twice" in t || t.startsWith("bid") || t.startsWith("b.i.d") -> " günde 2"
            "three" in t || "thrice" in t || t.startsWith("tid") || t.startsWith("t.i.d") -> " günde 3"
            "four" in t || t.startsWith("qid") -> " günde 4"
            t.startsWith("every") -> " " + t.replace("every", "her").replace(Regex("hours?|\\bh\\b"), "saat").replace(Regex("days?"), "gün").replace(Regex("weeks?"), "hafta")
            "week" in t -> "/hafta"
            "dose" in t -> "/doz"
            "min" in t -> "/dk"
            Regex("(/|per )\\s*(h|hr|hour)").containsMatchIn(t) -> "/saat"
            else -> "/gün"
        }
    }
}
