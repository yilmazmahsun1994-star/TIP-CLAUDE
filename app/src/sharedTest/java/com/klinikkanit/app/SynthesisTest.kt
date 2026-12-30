package com.klinikkanit.app

import com.klinikkanit.app.domain.Agreement
import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.ClinicalSection
import com.klinikkanit.app.domain.ClinicalSummary
import com.klinikkanit.app.domain.CrossCheck
import com.klinikkanit.app.domain.CrossChecker
import com.klinikkanit.app.domain.LinkedNotice
import com.klinikkanit.app.domain.QueryBuilder
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.SourceFilter
import com.klinikkanit.app.domain.Specialty
import com.klinikkanit.app.domain.TextSection
import com.klinikkanit.app.domain.TranslatedQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Yapay makalelerle çalışır; PMID'ler gerçek değildir. */
class SynthesisTest {
    private var next = 1
    private fun article(text: String, author: String = "author${next} a", title: String = "Study number $next", type: String = "Randomized Controlled Trial") =
        Article(
            pmid = "T${next++}", title = title, year = 2024, publicationTypes = listOf(type), authors = listOf(author),
            abstract = listOf(TextSection("RESULTS", text)),
        )

    private fun dose(vararg articles: Article) = CrossChecker.check(articles.toList()).single { it.kind == CrossCheck.Kind.DOSE }

    @Test fun uc_bagimsiz_uyumlu_kaynak_mutabakattir() {
        val check = dose(
            article("Patients received furosemide 40 mg daily."),
            article("Patients received furosemide 40 mg daily in the trial."),
            article("Patients received furosemide 20 to 80 mg daily."),
        )
        assertEquals(Agreement.CONSENSUS, check.agreement)
        assertEquals(3, check.independentSources)
    }

    @Test fun tek_uyumsuz_kaynak_mutabakati_bozar() = assertEquals(
        Agreement.CONFLICT,
        dose(
            article("Patients received furosemide 40 mg daily."),
            article("Patients received furosemide 40 mg daily in the trial."),
            article("Patients received furosemide 500 mg daily."),
        ).agreement,
    )

    @Test fun ayni_ekibin_yayinlari_tek_kaynak_sayilir() {
        val check = dose(
            article("Patients received furosemide 40 mg daily.", author = "smith j"),
            article("Patients received furosemide 40 mg daily again.", author = "smith j"),
            article("Patients received furosemide 40 mg daily also."),
        )
        assertEquals(2, check.independentSources)
        assertEquals(Agreement.PARTIAL, check.agreement)
    }

    @Test fun geri_cekilmis_yayin_hicbir_yerde_kullanilmaz() {
        val retracted = article("We recommend furosemide 40 mg daily for hyperkalemia.")
            .copy(notices = listOf(LinkedNotice(LinkedNotice.Type.RETRACTED, "x", null)))
        assertEquals(emptyList<CrossCheck>(), CrossChecker.check(listOf(retracted)))
        assertTrue(ClinicalSummary.build(listOf(retracted), TranslatedQuery(listOf("hyperkalemia")), 2026).values.all { it.isEmpty() })
    }

    @Test fun etki_yonu_celiskisi_ve_olumsuzluk() {
        val checks = CrossChecker.check(
            listOf(
                article("Dapagliflozin reduced mortality."),
                article("Dapagliflozin did not significantly reduce mortality compared with placebo."),
            ),
        )
        assertEquals(Agreement.CONFLICT, checks.single().agreement)
        assertEquals(setOf("azalma", "anlamlı fark yok"), checks.single().claims.map { it.value }.toSet())
    }

    @Test fun iki_ilaci_karsilastiran_cumleden_yon_cikarilmaz() =
        assertEquals(emptyList<CrossCheck>(), CrossChecker.check(listOf(article("Apixaban reduced bleeding compared with warfarin."))))

    @Test fun aktif_karsilastirma_ve_birlesik_sonlanimdan_yon_cikarilmaz() {
        for (text in listOf(
            "Asundexian resulted in lower rates of bleeding compared with standard dosing of apixaban.",
            "Dapagliflozin was associated with a reduction in cardiovascular death or worsening heart failure.",
            "Patiromer was more effective in patients with past hyperkalemia.",
            "Patiromer gave a more rapid resolution of hyperkalemia.",
        )) assertEquals(text, emptyList<CrossCheck>(), CrossChecker.check(listOf(article(text))).filter { it.kind == CrossCheck.Kind.OUTCOME })
    }

    @Test fun cogunluk_uyusuyorsa_dagilim_gosterilir() {
        val check = dose(
            article("Patients received furosemide 40 mg daily."), article("Furosemide 40 mg daily was given."),
            article("They took furosemide 40 mg daily."), article("They took furosemide 80 mg daily."),
        )
        assertEquals(Agreement.MAJORITY, check.agreement)
        assertEquals("40 mg/gün: 3/4 kaynak", check.breakdown.first())
    }

    @Test fun kisaltma_ve_ingiliz_yazimi_konuyu_tanir() {
        val terms = TranslatedQuery(listOf("acute kidney injury", "hemodialysis"))
        assertEquals(setOf(0, 1), terms.matchedParts("Haemodialysis in AKI"))
        assertEquals(setOf(1), terms.matchedParts("hemodialysis for kidney stones"))
    }

    @Test fun farkli_ilaclar_ayni_sonlanimda_birlestirilmez() {
        val checks = CrossChecker.check(listOf(article("Dapagliflozin reduced mortality."), article("Digoxin increased mortality.")))
        assertEquals(2, checks.size)
        assertTrue(checks.all { it.agreement == Agreement.SINGLE })
    }

    @Test fun ozet_cumleleri_kaynakla_birebir_aynidir_ve_basliklara_ayrilir() {
        val source = "We recommend intravenous calcium gluconate 1 g for severe hyperkalemia (1B). " +
            "Sodium polystyrene is contraindicated in hyperkalemia with bowel obstruction. " +
            "Hyperkalemia is defined as potassium above 5.0 mmol/L."
        val sections = ClinicalSummary.build(listOf(article(source, type = "Practice Guideline")), TranslatedQuery(listOf("hyperkalemia")), 2026)
        sections.values.flatten().forEach { assertTrue(it.quote.text in source) }
        assertTrue(sections.getValue(ClinicalSection.TREATMENT).any { "Doz" in it.tags })
        assertEquals(listOf("1B"), sections.getValue(ClinicalSection.EVIDENCE).single().tags)
        assertTrue("contraindicated" in sections.getValue(ClinicalSection.SAFETY).single().quote.text)
        assertTrue("defined" in sections.getValue(ClinicalSection.DIAGNOSIS).single().quote.text)
    }

    @Test fun konu_disi_cumle_alinmaz() {
        val sections = ClinicalSummary.build(
            listOf(article("We recommend aspirin 100 mg daily after stenting.", type = "Practice Guideline")),
            TranslatedQuery(listOf("hyperkalemia")), 2026,
        )
        assertTrue(sections.values.all { it.isEmpty() })
    }

    @Test fun turkce_sorgu_cevrilir() {
        fun english(text: String) = QueryBuilder.translate(text).english
        assertEquals(listOf("hemodialysis", "hyperkalemia"), english("Hemodiyaliz hastasında hiperkalemi tedavisi"))
        assertEquals(listOf("acute kidney injury"), english("Akut böbrek yetmezliğinde yaklaşım"))
        assertEquals(listOf("chronic kidney disease", "iron deficiency anemia"), english("kronik böbrek hastalığı demir eksikliği anemisi"))
        assertEquals(listOf("septic shock"), english("SEPTİK ŞOK"))
        assertEquals(listOf("type 2 diabetes"), english("tip 2 diyabet"))
        assertEquals(listOf("vancomycin", "dosage", "hemodialysis"), english("vankomisin dozu hemodiyaliz"))
    }

    @Test fun ingilizce_sorguya_dokunulmaz() {
        val query = QueryBuilder.translate("acute kidney injury biomarkers")
        assertEquals(listOf("acute kidney injury biomarkers"), query.english)
        assertEquals(emptyList<String>(), query.untranslated)
        assertEquals(listOf("gut microbiota"), QueryBuilder.translate("gut microbiota").english)
        assertTrue(QueryBuilder.translate("sepsis[ti] AND adult").raw)
    }

    @Test fun cevrilemeyen_sozcuk_bildirilir() =
        assertEquals(listOf("zırvaterim"), QueryBuilder.translate("hiperkalemi zırvaterim").untranslated)

    @Test fun pubmed_suzgecleri() {
        val request = SearchRequest("sepsis", fromYear = 2021, toYear = 2026, specialty = Specialty.NEPHROLOGY, highImpactOnly = true)
        val terms = QueryBuilder.translate(request.text)
        val guideline = QueryBuilder.pubmedQuery(request, terms, SourceFilter.GUIDELINE)
        assertTrue("Practice Guideline[pt]" in guideline && "2021:2026[dp]" in guideline && "dialysis[tiab]" in guideline)
        assertFalse("N Engl J Med" in guideline)
        val rct = QueryBuilder.pubmedQuery(request, terms, SourceFilter.RCT)
        assertTrue("Randomized Controlled Trial[pt]" in rct && "\"N Engl J Med\"[ta]" in rct && "NOT (Retracted Publication[pt]" in rct)
    }
}
