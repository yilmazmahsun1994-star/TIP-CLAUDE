package com.klinikkanit.app.domain

/** [warnings] boş değilse çeviri denetimden geçmemiştir; o durumda ve [showSource] true iken özgün metin de açık gösterilir. */
data class Translated(val text: String, val warnings: List<String> = emptyList(), val showSource: Boolean = false)

/**
 * Makine çevirisini özgün cümleyle karşılaştırır. Klinikte en tehlikeli çeviri hatalarını arar:
 * değişen/kaybolan sayı veya birim, kaybolan ya da eklenen olumsuzluk, ters dönen etki yönü; ayrıca değişen terim, ilaç adı ve kısaltma.
 * Geçmesi çevirinin doğru olduğunu kanıtlamaz; kalması özgün metnin okunması gerektiğini gösterir.
 */
object TranslationCheck {
    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val number = Regex("\\d+(?:[.,·]\\d+)*")
    private val thousands = Regex("\\d{1,3}(?:[.,]\\d{3})+")
    private val spacedThousands = Regex("(?<![\\d.,])(\\d{1,3})((?:[ \\u00a0\\u2009\\u202f]\\d{3})+)(?![\\d])")

    /** "twice" → "2 kez" gibi yazıyla verilmiş küçük sayıların rakama dönmesi hata değildir. */
    private const val SMALL = 12

    private val units = mapOf(
        "mg" to Regex("(?<!\\p{L})mg(?!\\p{L})|miligram"),
        "mikrogram" to Regex("(?<!\\p{L})(?:mcg|μg|µg|ug)(?!\\p{L})|mikrogram"),
        "g" to Regex("(?<=\\d)[\\s-]?(?:g|gr)(?![A-Za-zçğıöşüÇĞİÖŞÜ])|(?<=\\d)[\\s-]?gram"),
        "mL" to Regex("(?<!\\p{L})m[lL](?!\\p{L})|mililitre"),
        "mmol" to Regex("(?<!\\p{L})mmol|milimol"),
        "mEq" to Regex("(?i)(?<!\\p{L})meq|miliekivalan"),
        "kg" to Regex("(?<!\\p{L})kg(?!\\p{L})|kilogram"),
        "ünite" to Regex("(?<!\\p{L})(?:IU|IÜ|U|[Uu]nits?|[Üü]nite\\p{L}*|[Bb]irim\\p{L}*)(?!\\p{L})"),
    )

    private val negativeSource = rx("\\b(not|cannot|no|never|without|avoid\\w*|against|contraindicat\\w*|neither|nor|non-?inferior\\w*)\\b")
    private val negativeTurkish = rx(
        "değil|\\byok|bulunma[dy]|olmadan|olmaks[ıi]z|kaç[ıi]n|kontrendike|karşı(?!la)|aleyh|hiçbir|asla|\\bne\\b.+\\bne\\b|" +
            "(?<!olum)(?<!kesinti)s[ıiuü]z(?!l[ıi]k oran)|m[ae]z|(?<!ta)m[ae]m[ae]|m[ae]d[ıi](?:r|lar|ler|ğ\\p{L}*)?(?!\\p{L})|" +
            "m[ae]m[ıi]ş|m[ae]y[ae](?:n|c|r)|m[ıiuü]yor|m[ae]d[ae]n|engel|yasak|inferior",
    )
    /** "no agent reduced mortality": olumsuzluk öznededir, Türkçede yükleme geçmelidir. */
    private val nobody = rx("\\b(?:no|neither|none of the) \\w+ (?:\\w+ly )?(?:reduc|increas|decreas|improv|lower|affect|show|achiev|alter|chang)\\w*ed\\b")
    private val nobodyTurkish = rx("hiçbir|m[ae]d[ıi]|m[ae]m[ıi]ş|m[ae]m[ae]kte|değil")
    private fun balanced(text: String) = text.count { it == '(' } == text.count { it == ')' } && text.count { it == '[' } == text.count { it == ']' }

    private val noDifference = rx("\\bno (?:\\w+ ){0,2}(?:difference|effect|increase|decrease|reduction|association|benefit|evidence)")
    private val doubleNegative = rx("\\byok\\b(?! ?(?:tu|tur)).*m[ae]d[ıi](?!\\p{L})")

    /** Olumsuz çekim gerektirebilecek her İngilizce ifade; hiçbiri yoksa Türkçedeki olumsuz fiil motorun eklemesidir. */
    private val anyNegativeSource = rx(
        "\\b(not|cannot|no|none|never|without|avoid\\w*|against|contraindicat\\w*|neither|nor|non\\w*|un\\w+|in(?:suffic|adequa|effect|eligib|consist|conclus|capab|toler|complete)\\w*|" +
            "ir\\w+ible|dis\\w+|fail\\w*|lack\\w*|absen\\w*|prevent\\w*|rare\\w*|refractory|only|few|except|unless|however|limited|remain\\w*|before|until|rather|instead|free|similar|although)\\b|n't\\b",
    )
    private val strongNegativeTurkish = rx("m[ae]d[ıi](?:lar|ler|ğ\\p{L}*)?(?!\\p{L})|m[ae]m[ıi]ş|(?<!ta)m[ae]m[ae]l[ıi]|[ae]m[ae]y[ae]|m[ae]z(?!\\p{L})|değil|m[ae]y[ıi]n(?:[ıi]z)?(?!\\p{L})")

    /** Zıddıyla karışan veya cümlenin anlamını taşıyan terimler: İngilizcede varsa Türkçede de, yoksa Türkçede de olmamalıdır. */
    private val paired = listOf(
        "hyperkal" to "hiperkal", "hypokal" to "hipokal", "hypernatr" to "hipernatr", "hyponatr" to "hiponatr", "hyperglyc" to "hiperglis", "hypoglyc" to "hipoglis",
        "hypercalc" to "hiperkals", "hypocalc" to "hipokals", "hyperphosph" to "hiperfosf", "hypophosph" to "hipofosf", "hyperthyroid" to "hipertiroid",
        "hypothyroid" to "hipotiroid", "hypertherm" to "hiperterm", "hypotherm" to "hipoterm", "tachycard" to "taşikard", "bradycard" to "bradikard",
    ).map { (english, turkish) -> rx(english) to rx(turkish) }
    private val required = listOf(
        "hypertens" to "hipertans|yüksek (?:tansiyon|kan basınc)", "hypotens" to "hipotans|düşük (?:tansiyon|kan basınc)",
        "\\bsystolic" to "sistolik", "\\bdiastolic" to "diyastolik|diastolik", "mortality|\\bdeaths?\\b" to "mortalite|ölüm|ölen",
        "bleed|hemorrhag|haemorrhag" to "kanama|hemoraji", "dialysis" to "diyaliz", "\\bintravenous" to "intravenöz|damar|\\biv\\b", "\\boral(?:ly)?\\b" to "oral|ağız",
        "subcutaneous" to "subkutan|deri alt|cilt alt", "intramuscular" to "intramusk|kas iç", "pregnan" to "gebe|hamile", "\\bchildren\\b" to "çocuk|pediatr",
        "contraindicat" to "kontrendik", "sepsis" to "sepsis", "\\bshock\\b" to "şok", "\\bstrokes?\\b" to "inme|felç", "potassium" to "potasyum", "sodium" to "sodyum",
        "\\bcalcium" to "kalsiyum", "magnesium" to "magnezyum",
    ).map { (english, turkish) -> rx(english) to rx(turkish) }

    /** "HFrEF", "SGLT-2", "RAASi" gibi adlar; ölçü kısaltmaları tabloyla çevrildiği için dışarıda kalır. */
    private val abbreviation = Regex("(?<![A-Za-z])[A-Za-z]*[A-Z][A-Za-z0-9]*[A-Z][A-Za-z0-9]*")
    private val translatedAbbreviations = setOf("CI", "CRI", "CIS", "CRIS", "OR", "AOR", "HR", "AHR", "RR", "ARR", "IV", "IU", "RCT", "RCTS", "VS", "PH")

    private fun lostTerms(source: String, translated: String): List<String> = buildList {
        for ((english, turkish) in paired) {
            val inSource = english.find(source)
            val inTurkish = turkish.find(translated)
            if (inSource != null && inTurkish == null) add(wordAt(source, inSource)) else if (inSource == null && inTurkish != null) add(wordAt(translated, inTurkish))
        }
        for ((english, turkish) in required) english.find(source)?.let { if (!turkish.containsMatchIn(translated)) add(wordAt(source, it)) }
        if (forOrAgainst.containsMatchIn(source) && !bothSides.containsMatchIn(translated)) add("for or against")
        val sound = DrugLexicon.sound(QueryBuilder.fold(translated))
        DrugLexicon.find(source).filter { hit -> hit.name.length >= 6 && hit.name.all { it in 'a'..'z' } && hit.name !in elements }
            // "salbutamol" sözlükte "albuterol" adıyla durur; çeviride ikisinden biri yeterlidir.
            .filterNot { hit -> listOf(hit.name, source.substring(hit.start, hit.end)).any { DrugLexicon.sound(it).dropLast(1) in sound } }
            .map { it.name }.distinct().forEach(::add)
        val letters = QueryBuilder.fold(translated).filter(Char::isLetterOrDigit)
        abbreviation.findAll(source).map { it.value }.distinct()
            .filter { it.uppercase() !in translatedAbbreviations && it != it.uppercase().takeIf { word -> word.length > 6 } }
            .filterNot { QueryBuilder.fold(it).removeSuffix("s") in letters }.forEach(::add)
    }.distinct()

    private val forOrAgainst = rx("\\bfor or against\\b")
    private val bothSides = rx("lehin|(?:öneri|tavsiye)(?:de)? (?:bulun|yap|ver|oluştur|geliştir)")
    private val elements = setOf("calcium", "magnesium", "lithium", "albumin", "ferric", "dextrose")

    private fun wordAt(text: String, match: MatchResult): String {
        val start = text.substring(0, match.range.first).takeLastWhile { it.isLetter() }
        return start + text.substring(match.range.first).takeWhile { it.isLetter() }
    }

    private val upSource = rx("\\b(increas\\w*|higher|elevat\\w*|raised?|greater|more frequent\\w*)\\b")
    private val downSource = rx("\\b(decreas\\w*|reduc\\w*|lower\\w*|declin\\w*|fewer|less)\\b")
    private val upTurkish = rx("\\bart(?!er)|yüksel|yüksek|fazla|büyük|çoğal|çok(?! (?:düşük|yüksek|merkez))|daha sık")
    private val downTurkish = rx("azal|düş|indir|küçül|\\baz\\b|gerile|eksil")

    fun warnings(source: String, translated: String): List<String> = buildList {
        val lost = missing(numbers(source), numbers(translated))
        val added = missing(numbers(translated), numbers(source)).filterNot { (it.toDoubleOrNull() ?: 99.0) <= SMALL && '.' !in it }
        if (lost.isNotEmpty() || added.isNotEmpty()) add("sayılar özgün metinle aynı değil")
        if (units.values.any { it.findAll(source).count() != it.findAll(translated).count() }) add("birimler özgün metinle aynı değil")
        if (negativeSource.containsMatchIn(source) && !negativeTurkish.containsMatchIn(translated)) add("olumsuzluk ifadesi kaybolmuş olabilir")
        if (noDifference.containsMatchIn(source) && doubleNegative.containsMatchIn(translated)) add("çift olumsuzluk anlamı tersine çevirmiş olabilir")
        if (none { it.startsWith("olumsuzluk") } && nobody.containsMatchIn(source) && !nobodyTurkish.containsMatchIn(translated)) add("olumsuzluk ifadesi kaybolmuş olabilir")
        if (balanced(source) && !balanced(translated)) add("parantezler bozulmuş")
        if (!anyNegativeSource.containsMatchIn(source) && strongNegativeTurkish.containsMatchIn(translated)) add("özgün metinde olmayan bir olumsuzluk eklenmiş olabilir")
        lostTerms(source, translated).takeIf { it.isNotEmpty() }?.let { add("terim değişmiş olabilir: ${it.joinToString()}") }
        val up = upSource.containsMatchIn(source)
        val down = downSource.containsMatchIn(source)
        val turkishUp = upTurkish.containsMatchIn(translated)
        val turkishDown = downTurkish.containsMatchIn(translated)
        if ((up && !turkishUp) || (down && !turkishDown)) add("artış/azalış yönü değişmiş veya kaybolmuş olabilir")
        if (source.length > 60 && translated.length !in source.length / 3..source.length * 5 / 2) add("çeviri eksik veya fazla olabilir")
    }

    /**
     * Parantez dışında birden çok sayı taşıyan cümle ("842 in the finerenone group and 1024 in the placebo group"):
     * motor sayıları korurken gruplarını karıştırabiliyor ve bu, sayı karşılaştırmasıyla anlaşılamıyor.
     */
    fun comparesNumbers(source: String): Boolean = numbers(source.replace(Regex("[(\\[][^()\\[\\]]*[)\\]]"), " ")).size >= 2

    /** Ondalık ve binlik ayırıcı farkı (0.72 / 0,72 · 4,304 / 4.304 / 4304) sayı değişikliği sayılmaz; 1.5 → 15 sayılır. */
    fun numbers(text: String): List<String> {
        val joined = spacedThousands.replace(text) { m -> m.groupValues[1] + m.groupValues[2].filter(Char::isDigit) }
        return number.findAll(joined).map { match ->
            val value = match.value
            if (thousands.matches(value) && !value.startsWith("0")) value.filter(Char::isDigit) else value.replace(',', '.').replace('·', '.')
        }.toList()
    }

    private fun missing(from: List<String>, inside: List<String>): List<String> {
        val pool = inside.toMutableList()
        return from.filterNot { pool.remove(it) }
    }
}

/** Sabit kalıplı kısa ifadeler makineyle değil, bu tabloyla çevrilir: sonuç her zaman aynıdır ve sayılara dokunmaz. */
object TurkishLabels {
    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val certainty = mapOf("very low" to "çok düşük", "low" to "düşük", "moderate" to "orta", "high" to "yüksek")

    private val phrases: List<Pair<Regex, String>> = buildList {
        fun measure(english: String, turkish: String, short: String) {
            add(rx("\\b$english\\b(?=\\s*[\\[(,;:]*\\s*[as]?$short)") to turkish)
            add(rx("\\b$english\\b") to "$turkish ($short)")
        }
        add(rx("numbers?[- ]needed[- ]to[- ]treat(?: for (?:an additional )?benefi\\w+(?: outcome)?)?") to "tedavi edilmesi gereken hasta sayısı")
        add(rx("numbers?[- ]needed[- ]to[- ](?:treat for (?:an additional )?harm\\w*|harm)") to "zarar için gereken hasta sayısı")
        measure("hazard ratios?", "tehlike oranı", "HR")
        measure("odds ratios?", "odds oranı", "OR")
        measure("(?:risk ratios?|relative risks?)", "göreli risk", "RR")
        add(rx("\\brate ratios?\\b") to "hız oranı")
        add(rx("\\brisk differences?\\b") to "risk farkı")
        add(rx("\\bmean differences?\\b") to "ortalama fark")
        add(rx("\\bwin ratios?\\b") to "kazanma oranı")
        add(rx("\\badjusted\\b") to "düzeltilmiş")
        add(rx("\\bpooled\\b") to "havuzlanmış")
        add(rx("\\bsummary\\b") to "özet")
        add(rx("\\bweighted\\b") to "ağırlıklı")
        add(rx("\\bstandardi[sz]ed\\b") to "standartlaştırılmış")
        add(rx("\\babsolute\\b") to "mutlak")
        add(rx("(9[05](?:[.·]\\d)?)\\s*%\\s*(?:confidence intervals?|CIs?)\\b") to "%$1 GA")
        add(rx("(9[05](?:[.·]\\d)?)\\s*%\\s*(?:credible intervals?|CrIs?)\\b") to "%$1 inanılırlık aralığı")
        add(rx("(?<=\\d%?) to (?=[-−–]?\\d)") to " – ")
        add(rx("\\b(\\d+(?:[.·]\\d+)?) days\\b") to "$1 gün")
        add(rx("\\bstrong(?:ly)? recommendations?\\b") to "güçlü öneri")
        add(rx("\\b(?:weak|conditional)(?:ly)? recommendations?\\b") to "koşullu/zayıf öneri")
        add(rx("\\bgood practice (?:statement|point)\\b") to "iyi uygulama bildirimi")
        add(rx("\\bpractice point\\b") to "uygulama noktası")
        add(rx("\\b(?:ungraded (?:statement|recommendation)|not graded)\\b") to "derecelendirilmemiş")
        add(rx("\\bcertainty of (?:the )?evidence (?:was|is|were) (?:rated (?:as )?|judged (?:as |to be )?)?") to "kanıt kesinliği: ")
        add(rx("\\b(?:levels? of evidence|evidence level)\\b") to "kanıt düzeyi")
        add(rx("\\bclass of recommendation\\b") to "öneri sınıfı")
        add(rx("\\bclass(?= [I1-3])") to "sınıf")
        add(rx("(?<=öneri)[,;:]?\\s*(?:based on|with)\\s+") to ", ")
        add(rx("[- ]certainty(?: of)?(?: the)?(?: evidence)?\\b") to " kesinlikte kanıt")
        add(rx("[- ]quality(?: of)?(?: the)?(?: evidence)?\\b") to " kaliteli kanıt")
        add(rx("\\b(very low|low|moderate|high)[- ]to[- ](very low|low|moderate|high)\\b") to "$1–$2")
    }
    private val level = rx("\\b(very low|low|moderate|high)\\b")

    /** Etki büyüklüğü, güven aralığı, NNT ve kanıt düzeyi ifadeleri. Tabloda olmayan sözcük olduğu gibi kalır. */
    fun statistic(text: String): String {
        val replaced = phrases.fold(text) { current, (pattern, turkish) -> pattern.replace(current, turkish) }
        return level.replace(replaced) { certainty.getValue(it.value.lowercase()) }
    }

    private val headings = listOf(
        rx("^conclusions? and relevance$") to "Sonuç ve klinik önem",
        rx("^(?:authors'? )?conclusions?$") to "Sonuç",
        rx("^(?:main |key )?results?(?: and (?:conclusions?|discussion))?$") to "Bulgular",
        rx("^(?:main |key )?findings$") to "Bulgular",
        rx("^interpretation$") to "Yorum",
        rx("^discussion$") to "Tartışma",
        rx("^recommendations?$") to "Öneriler",
        rx("^(?:clinical )?(?:relevance|significance)$") to "Klinik önem",
        rx("^summary$") to "Özet",
        rx("^treatments?$") to "Tedavi",
        rx("^diagnosis$") to "Tanı",
    )

    /** "Özet · RESULTS" → "Özet · Bulgular"; tanınmayan başlık, makalede bulunabilsin diye özgün kalır. */
    fun location(text: String): String = text.split(" · ").joinToString(" · ") { part ->
        headings.firstOrNull { (pattern, _) -> pattern.matches(part.trim()) }?.second ?: part
    }
}
