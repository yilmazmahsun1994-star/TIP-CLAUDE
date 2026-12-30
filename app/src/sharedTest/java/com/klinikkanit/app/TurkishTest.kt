package com.klinikkanit.app

import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.Assistant
import com.klinikkanit.app.domain.ClinicalSection
import com.klinikkanit.app.domain.QueryBuilder
import com.klinikkanit.app.domain.Quote
import com.klinikkanit.app.domain.TranslationCheck
import com.klinikkanit.app.domain.TurkishLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Çeviri denetimi ve asistan yanıtının doğrulanması. */
class TurkishTest {
    private fun ok(source: String, translated: String) = assertEquals(emptyList<String>(), TranslationCheck.warnings(source, translated))
    private fun bad(part: String, source: String, translated: String) =
        assertTrue(TranslationCheck.warnings(source, translated).toString(), TranslationCheck.warnings(source, translated).any { part in it })

    @Test fun dogru_ceviriler_gecer() {
        ok("Mortality was reduced (HR 0.72; 95% CI, 0.60 to 0.90).", "Mortalite azaldı (HR 0,72; %95 GA, 0,60 ila 0,90).")
        ok("We enrolled 4,304 patients and 71 683 controls.", "4.304 hasta ve 71683 kontrol dahil ettik.")
        ok("Give apixaban 5 mg twice daily.", "Apiksabanı günde 2 kez 5 mg verin.")
        ok("Metformin should not be used in patients with eGFR below 30.", "Metformin, eGFR'si 30'un altında olan hastalarda kullanılmamalıdır.")
        ok("NSAIDs should be avoided.", "NSAID'lerden kaçınılmalıdır.")
        ok("Give 10 mcg of drug.", "10 mikrogram ilaç verin.")
        ok("Administer 500 mL and 2 g of drug without delay.", "Gecikmeden 500 ml ve 2 g ilaç uygulayın.".replace("Gecikmeden", "Gecikme olmadan"))
    }

    @Test fun tehlikeli_hatalar_yakalanir() {
        bad("sayılar", "Give 1.5 mg daily.", "Günde 15 mg verin.")
        bad("sayılar", "Give 50 mg daily.", "Günde mg verin.")
        bad("birimler", "Give 50 mcg daily.", "Günde 50 mg verin.")
        bad("birimler", "Give 2 g daily.", "Günde 2 mg verin.")
        bad("olumsuzluk", "Metformin should not be used.", "Metformin kullanılmalıdır.")
        bad("olumsuzluk", "Metformin should not be used during treatment.", "Metformin tedavi tamamen bitince kullanılması önerilir.")
        bad("yönü", "Dapagliflozin reduced mortality.", "Dapagliflozin mortaliteyi artırdı.")
        bad("yönü", "Bleeding was higher.", "Kanama daha düşüktü.")
    }

    @Test fun istatistik_kaliplari_sabit_cevrilir() {
        assertEquals("tehlike oranı (HR), 0.72; %95 GA, 0.60 – 0.90", TurkishLabels.statistic("hazard ratio, 0.72; 95% CI, 0.60 to 0.90"))
        assertEquals("tehlike oranı [HR], 0.93 [%95 GA, 0.53-1.65]", TurkishLabels.statistic("hazard ratio [HR], 0.93 [95% CI, 0.53-1.65]"))
        assertEquals("ortalama fark, 0.18 gün; %95 GA, −0.45 – 0.81", TurkishLabels.statistic("mean difference, 0.18 days; 95% CI, −0.45 to 0.81"))
        assertEquals("orta kesinlikte kanıt", TurkishLabels.statistic("moderate certainty of evidence"))
        assertEquals("çok düşük kesinlikte kanıt", TurkishLabels.statistic("very low certainty of evidence"))
        assertEquals("güçlü öneri, yüksek kaliteli kanıt", TurkishLabels.statistic("strong recommendation, high-quality evidence"))
        assertEquals("1B", TurkishLabels.statistic("1B"))
        assertEquals("Özet · Sonuç", TurkishLabels.location("Özet · CONCLUSIONS"))
        assertEquals("Tam metin (PMC) · AF AND SPECIFIC", TurkishLabels.location("Tam metin (PMC) · AF AND SPECIFIC"))
    }

    @Test fun turkce_ilac_adlari_taninir() {
        fun english(text: String) = QueryBuilder.translate(text).english
        assertEquals(listOf("semaglutide"), english("semaglutidin dozu nedir").filter { it != "dosage" })
        assertEquals(listOf("ceftriaxone"), english("seftriakson"))
        assertEquals(listOf("ciprofloxacin"), english("siprofloksasinin"))
        assertEquals(listOf("mycophenolate"), english("mikofenolat"))
        assertEquals(listOf("insulinoma"), english("insulinoma"))
        assertEquals(listOf("calcium channel blocker"), english("calcium channel blocker"))
    }

    @Test fun soru_cumlesinden_konu_cikarilir() {
        assertEquals(listOf("hyperkalemia"), Assistant.topic("Hiperkalemide ilk tedavi nedir?")!!.terms.english)
        assertEquals(listOf("septic shock", "norepinephrine"), Assistant.topic("Septik şokta noradrenalin ne zaman başlanır?")!!.terms.english)
        fun terms(question: String) = Assistant.topic(question)!!.terms.english
        assertEquals(listOf("myasthenia gravis"), terms("Myastenia Gravis tedavisi nedir?"))
        assertEquals(listOf("fallopian tube obstruction"), terms("Fallop tüplerinde sıkışma neden olabilir?"))
        assertEquals(listOf("Kawasaki disease"), terms("Kawasaki hastalığı tedavisi"))
        assertEquals(listOf("Guillain-Barre syndrome"), terms("Guillain-Barre sendromu tedavisi"))
        assertEquals(listOf("Behcet"), terms("Behçet hastalığında tedavi"))
        assertEquals(listOf("adrenal crisis"), terms("Addison krizi tedavisi"))
        assertNull(Assistant.topic("Bu hastalığın nedenleri neler?"))
        assertNull(Assistant.topic("Tedavisi nedir?"))
        assertNull(Assistant.topic("Kontrendikasyonları neler?"))
        assertNull(Assistant.topic("Peki dozu ne kadar?"))
        assertEquals(ClinicalSection.SAFETY, Assistant.sectionsFor("Kontrendikasyonlar neler?").first())
        assertEquals(listOf(ClinicalSection.TREATMENT), Assistant.sectionsFor("Doz önerileri neler?"))
        assertEquals(listOf(ClinicalSection.DIAGNOSIS), Assistant.sectionsFor("Tanı kriterleri neler?"))
    }

    @Test fun kaynakta_olmayan_ifade_atilir() {
        val evidence = listOf(
            Quote("Give apixaban 5 to 10 mg twice daily; mortality fell by 14%.", Article(pmid = "T1", title = "A", journal = "KDIGO J", year = 2024), "Özet"),
            Quote("Avoid use when eGFR is below 15.", Article(pmid = "T2", title = "B", journal = "J", year = 2023), "Özet"),
        )
        fun accepted(text: String, vararg sources: Int) = Assistant.verify(listOf(Assistant.Draft(text, sources.toList())), evidence).statements.size
        assertEquals(1, accepted("Apiksaban günde 2 kez 10 mg verilir.", 1))
        assertEquals(1, accepted("Apiksaban 5 mg ile başlanır.", 1))
        assertEquals(1, accepted("Apiksaban 5–10 mg verilir; mortalite %14 azaldı.", 1))
        assertEquals(0, accepted("Apiksaban günde 2 kez 20 mg verilir.", 1))
        assertEquals(0, accepted("Apiksaban 10 g verilir.", 1))
        assertEquals(0, accepted("Apiksaban 2 mg verilir.", 1))
        assertEquals(0, accepted("eGFR 15'in altında kullanılmaz.", 1)) // sayı 2. kaynakta, atıf 1. kaynağa
        assertEquals(1, accepted("eGFR 15'in altında kullanılmaz.", 2))
        assertEquals(0, accepted("Kaynaksız ifade."))
        assertEquals(0, accepted("Geçersiz atıf.", 9))
        assertEquals(1, Assistant.verify(listOf(Assistant.Draft("x", emptyList())), evidence).rejected)
        fun heading(text: String) = Assistant.verify(listOf(Assistant.Draft("Apiksaban 5 mg verilir.", listOf(1), text)), evidence).statements.single().heading
        assertEquals("Doz", heading("Doz:"))
        assertEquals("", heading("Günde 40 mg apiksaban"))
    }
}
