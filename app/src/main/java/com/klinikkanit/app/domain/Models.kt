package com.klinikkanit.app.domain

/** Kullanıcının seçtiği kaynak türü. PubMed yayın tipi ([pt]) süzgeçlerine karşılık gelir. */
enum class SourceFilter(val label: String) {
    GUIDELINE("Kılavuz"),
    META_ANALYSIS("Meta-analiz / Derleme"),
    RCT("RCT"),
}

/** Yayının PubMed'de kayıtlı çalışma tipi. Küçük [rank] özetlerde önce gösterilir. */
enum class StudyType(val label: String, val rank: Int) {
    GUIDELINE("Kılavuz", 0),
    GUIDELINE_RELATED("Kılavuzla ilişkili yayın", 1),
    META_ANALYSIS("Meta-analiz", 2),
    SYSTEMATIC_REVIEW("Sistematik derleme", 3),
    RCT("Randomize kontrollü çalışma", 4),
    TEXTBOOK("Ders kitabı bölümü", 5),
    OTHER("Diğer", 5),
}

data class SearchRequest(
    val text: String,
    val sources: Set<SourceFilter> = SourceFilter.entries.toSet(),
    val fromYear: Int,
    val toYear: Int,
    val specialty: Specialty = Specialty.GENERAL,
    val highImpactOnly: Boolean = false,
    val nationalOnly: Boolean = false,
    /** Asistanın belirlediği İngilizce arama terimleri; null ise [text] sözlükle çevrilir. */
    val terms: TranslatedQuery? = null,
)

/** Kaynak metnin bir parçası; [label] özgün bölüm başlığıdır (ör. "RESULTS"). */
data class TextSection(val label: String?, val text: String)

/** PubMed'in bu kayda bağladığı düzeltme / güncelleme / geri çekme bildirimi. */
data class LinkedNotice(val type: Type, val citation: String, val pmid: String?) {
    enum class Type(val label: String) {
        RETRACTED("GERİ ÇEKİLMİŞ YAYIN"),
        CONCERN("Editör kaygı bildirimi var"),
        UPDATED("Daha yeni sürümü var"),
        CORRECTED("Düzeltme (erratum) yayımlanmış"),
    }
}

sealed interface DoiCheck {
    /** Henüz sorgulanmadı veya makalenin DOI'si yok. */
    data object NotChecked : DoiCheck

    /** Crossref'teki başlık PubMed başlığıyla eşleşti. */
    data object Verified : DoiCheck
    data class Mismatch(val crossrefTitle: String) : DoiCheck
    data object NotInCrossref : DoiCheck
    data object Unavailable : DoiCheck
}

data class Article(
    val pmid: String,
    val doi: String? = null,
    val pmcid: String? = null,
    val title: String,
    val journal: String = "",
    val year: Int? = null,
    /** Yayın tarihi, kaynakta yazdığı kadarıyla. */
    val published: String = "",
    /** PubMed kaydının son revizyonu. Kılavuz içeriğinin güncellenme tarihi DEĞİLDİR. */
    val recordRevised: String? = null,
    val publicationTypes: List<String> = emptyList(),
    val abstract: List<TextSection> = emptyList(),
    val fullText: List<TextSection> = emptyList(),
    /** "soyad ad-baş-harfi" biçiminde; bağımsızlık denetiminde kullanılır. */
    val authors: List<String> = emptyList(),
    val collectives: List<String> = emptyList(),
    val substances: List<String> = emptyList(),
    val notices: List<LinkedNotice> = emptyList(),
    val doiCheck: DoiCheck = DoiCheck.NotChecked,
    val citedBy: Int? = null,
) {
    val studyType: StudyType = StudyTypes.classify(publicationTypes, title)
    val organisation: String? = Organisations.detect(title, collectives)
    val isRetracted: Boolean =
        notices.any { it.type == LinkedNotice.Type.RETRACTED } || "Retracted Publication" in publicationTypes
    val pubmedUrl: String get() = "https://pubmed.ncbi.nlm.nih.gov/$pmid/"
    val doiUrl: String? get() = doi?.let { "https://doi.org/$it" }

    /** Kaynak etiketlerinde kullanılan kısa ad: "KDIGO 2024" ya da "Lancet 2023". */
    val shortName: String get() = listOfNotNull(organisation ?: journal.ifBlank { null }, year?.toString()).joinToString(" ")
}

/** Kaynaktan değiştirilmeden alınmış cümle. Uygulamadaki her klinik ifade bu tiple taşınır. */
data class Quote(val text: String, val article: Article, val location: String)

/** Bir makalenin yalnızca metinde açıkça yazan sayısal verileri. */
data class StudyFacts(
    val sampleSize: String?,
    val includedStudies: String?,
    val effects: List<String>,
    val pValues: List<String>,
    val nnt: List<String>,
    val evidenceGrades: List<String>,
    val findings: List<Quote>,
)

enum class ClinicalSection(val title: String) {
    DIAGNOSIS("Tanı Kriterleri / Kırmızı Bayraklar"),
    TREATMENT("Birinci Basamak ve Alternatif Tedaviler"),
    SAFETY("Kontrendikasyonlar ve Etkileşimler"),
    EVIDENCE("Kanıt Düzeyi / Öneri Sınıfı"),
}

data class TaggedQuote(val quote: Quote, val tags: List<String>)

enum class Agreement(val label: String) {
    CONSENSUS("Mutabakat"),
    MAJORITY("Kısmi mutabakat: farklı değer de bildirilmiş"),
    CONFLICT("Çelişki / farklı değer"),
    PARTIAL("Uyumlu, ancak 3 kaynak eşiğinin altında"),
    SINGLE("Tek kaynak: çapraz doğrulanamadı"),
}

data class CrossCheck(
    val topic: String,
    val kind: Kind,
    val agreement: Agreement,
    val independentSources: Int,
    /** Değer başına destekleyen bağımsız kaynak sayısı (ör. "10 mg: 6/7 kaynak"). */
    val breakdown: List<String>,
    val claims: List<Claim>,
) {
    enum class Kind(val label: String) { DOSE("Doz"), OUTCOME("Etki yönü") }
    data class Claim(val value: String, val quote: Quote)
}

data class EvidenceReport(
    val request: SearchRequest,
    val terms: TranslatedQuery,
    val articles: List<Article>,
    val facts: Map<String, StudyFacts>,
    val sections: Map<ClinicalSection, List<TaggedQuote>>,
    val crossChecks: List<CrossCheck>,
    /** Kaynak türü başına PubMed'deki toplam eşleşme sayısı. */
    val totals: Map<SourceFilter, Int>,
    /** Kullanıcının bilmesi gereken eksiklikler (ulaşılamayan servis, eşleşmeyen terim). */
    val warnings: List<String>,
)
