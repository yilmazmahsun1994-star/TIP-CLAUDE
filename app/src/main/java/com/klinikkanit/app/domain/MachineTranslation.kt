package com.klinikkanit.app.domain

import java.util.Locale

/**
 * Cihazdaki genel amaçlı çeviri motorunu tıbbi metne hazırlar. Kurallar, gerçek PubMed cümlelerinin çevirileri okunarak yazıldı:
 * motor parantez içi istatistiklerde cümleyi bozuyor, "OR 2.08"i "veya 2.08" yapıyor, noktalı virgüllü uzun cümlelerde ögeleri karıştırıyor.
 */
object MachineTranslation {
    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    /** Yalnızca bu sözcüklerden ve sayılardan oluşan parantez motora verilmez; sabit tabloyla çevrilip yerine konur. */
    private val fixedWords = (
        "hazard odds risk rate relative absolute adjusted pooled mean standardized standardised weighted difference ratio ratios confidence credible interval " +
            "intervals to vs versus and or ci cis cri cris hr ahr or aor rr arr rd md smd wmd irr nnt nnh sd se iqr i n p very low moderate high certainty quality of evidence " +
            "strong weak conditional recommendation level class grade cor loe a b c d e r nr ld eo ii iii iib iia mg mcg g kg ml l dl mmol meq mmhg min h day days"
        ).split(' ').toSet()

    private data class Masked(val text: String, val fixed: List<String>)

    suspend fun translate(source: String, engine: suspend (String) -> String): String {
        val prepared = prepare(source)
        val masked = mask(prepared)
        if (masked.fixed.isNotEmpty()) {
            val result = translateParts(masked.text, engine)
            unmask(result, masked.fixed)?.let { return polish(it, source) }
        }
        // Motor yer tutucuyu düşürdüyse sayıların yeri bilinemez; metin olduğu gibi çevrilir.
        return polish(translateParts(prepared, engine), source)
    }

    internal fun prepare(text: String): String = preparations.fold(text) { current, (pattern, value) -> pattern.replace(current, value) }

    private val preparations = listOf(
        Regex("(?<=\\d)·(?=\\d)") to ".",
        Regex("aemia") to "emia", Regex("(?<=[Hh])aem") to "em", Regex("(?<=[Aa]n)aesth") to "esth", Regex("(?<=[Pp])aed") to "ed", Regex("(?<=\\b)oedema") to "edema",
        Regex("\\b[Oo]dds ratios? ?[(\\[]a?OR[)\\]]") to "odds ratio",
        Regex("\\bOR(?=\\s*[:=,]?\\s*\\d)") to "odds ratio",
        Regex("\\bvs\\.?(?=\\s)") to "versus",
        Regex("\\be\\.?g\\.?,? ") to "for example ", Regex("\\bi\\.?e\\.?,? ") to "that is ",
        Regex("(?<=mg|mcg|g)/d\\b") to "/day",
        rx("\\binternists?\\b") to "internal medicine specialist",
        // Motor "for or against"ı yalnızca "karşı" diye çeviriyor; eş anlamlı, tarafsız biçimi verilir.
        rx("\\bto recommend for or against\\b") to "to make a recommendation about",
        rx("\\ball-cause (death|mortality)\\b") to "overall $1",
        rx("\\badverse events?\\b") to "side effects",
    )

    private fun mask(text: String): Masked {
        val fixed = mutableListOf<String>()
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val end = if (text[i] in "([") closing(text, i) else -1
            val inner = if (end > 0) text.substring(i, end + 1) else ""
            if (end > 0 && isFixed(inner)) {
                fixed += TurkishLabels.statistic(inner)
                out.append("(Q${fixed.size})")
                i = end + 1
            } else {
                out.append(text[i])
                i++
            }
        }
        return Masked(out.toString(), fixed)
    }

    private fun closing(text: String, start: Int): Int {
        var depth = 0
        for (i in start until text.length) {
            if (text[i] in "([") depth++
            if (text[i] in ")]" && --depth == 0) return i
        }
        return -1
    }

    private fun isFixed(text: String): Boolean {
        val words = Regex("[A-Za-z]+").findAll(text).map { it.value.lowercase() }.toList()
        return words.all { it in fixedWords } && (text.any(Char::isDigit) || words.size > 1)
    }

    private fun unmask(text: String, fixed: List<String>): String? {
        var result = text
        fixed.forEachIndexed { index, value ->
            val token = Regex("[(\\[]?\\s*Q\\s?${index + 1}(?!\\d)\\s*[)\\]]?")
            if (token.findAll(result).count() != 1) return null
            result = token.replace(result, Regex.escapeReplacement(value))
        }
        return result
    }

    /** Parantez dışındaki noktalı virgüllerden bölünen parçalar ayrı çevrilir. */
    private suspend fun translateParts(text: String, engine: suspend (String) -> String): String {
        val parts = mutableListOf(StringBuilder())
        var depth = 0
        text.forEachIndexed { index, c ->
            if (c in "([") depth++
            if (c in ")]") depth--
            if (c == ';' && depth == 0 && text.getOrNull(index + 1) == ' ') parts += StringBuilder() else parts.last().append(c)
        }
        if (parts.any { it.trim().length < MIN_PART }) return engine(text)
        val translated = parts.map { engine(it.trim().toString()).trim() }
        return translated.mapIndexed { index, part ->
            if (index == 0 || part.length < 2 || part[1].isUpperCase()) part else part.substring(0, 1).lowercase(turkish) + part.substring(1)
        }.mapIndexed { index, part -> if (index < translated.lastIndex) part.trimEnd('.') else part }.joinToString("; ")
    }

    private val turkish = Locale.forLanguageTag("tr")
    private const val MIN_PART = 25

    private val polishing = listOf(
        Regex("%\\s+(?=\\d)") to "%",
        Regex("(?<=%9[05]) ?(?:CI|ci|Cı|GA)\\b(?:'[a-zçğıöşü]+)?") to " GA",
        Regex("(?<=%9[05]) ?(?:CRI|CrI|Crı)\\b") to " inanılırlık aralığı",
        Regex("(?<=güven aralığı) [(\\[]CI[)\\]]") to "",
        rx("böbrek yaralanması") to "böbrek hasarı",
        rx("(?<!\\p{L})yan etkileri") to "advers olayları", rx("(?<!\\p{L})yan etkiler") to "advers olaylar", rx("(?<!\\p{L})yan etki") to "advers olay",
        rx("olumsuz (olay|etki)") to "advers $1",
        rx("\\buyuşturucu") to "ilaç",
        rx("(?:ilk|birinci) (?:çizgi|hat)(?!\\p{L})") to "birinci basamak", rx("ikinci (?:çizgi|hat)(?!\\p{L})") to "ikinci basamak",
        rx("kalp tutuklu") to "kardiyak arrest olan", rx("kalp tutuksuz") to "kardiyak arrest olmayan",
        rx("\\bversus\\b") to "vs.",
        Regex("(?<![%\\d.,])(\\d+(?:[.,]\\d+)?) ?%(?! ?\\d)") to "%$1",
        Regex("(?<=[\\p{L},;:])%(?=\\d)") to " %",
        rx("kalp (?:durması|tutuklaması|tutuklanması|krizi durması)") to "kardiyak arrest",
        rx("(?:genel|toplam) (ölüm|mortalite)") to "tüm nedenlere bağlı $1",
        rx("deri altı") to "subkutan",
        Regex("(?<=\\d) mmol / l\\b") to " mmol/L", Regex("(?<=[a-zA-Z]) / (?=[a-zA-Z])") to "/",
        Regex("\\s+([.,;)])") to "$1", Regex("\\.{2,}$") to ".",
    )

    internal fun polish(text: String, source: String): String {
        val ratio = if (rx("odds ratio|\\bOR\\b").containsMatchIn(source) && !rx("rate ratio").containsMatchIn(source)) "odds oranı" else "hız oranı"
        val fixed = rx("oran(?:ı)? oranı|oranlar oranı").replace(text, ratio)
        val result = polishing.fold(fixed) { current, (pattern, value) -> pattern.replace(current, value) }.trim()
        // Tablodan gelen küçük harfli karşılık cümle başına düşmüş olabilir.
        return if (text.trim().firstOrNull()?.isUpperCase() == true) result.replaceFirstChar { it.titlecase(turkish) } else result
    }
}
