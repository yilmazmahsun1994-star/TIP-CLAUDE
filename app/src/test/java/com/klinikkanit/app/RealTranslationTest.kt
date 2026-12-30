package com.klinikkanit.app

import com.klinikkanit.app.domain.MachineTranslation
import com.klinikkanit.app.domain.TranslationCheck
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Emülatörde ML Kit'in gerçek PubMed cümlelerinde yaptığı hatalar. */
class RealTranslationTest {
    private fun flagged(source: String, translated: String) = assertTrue(translated, TranslationCheck.warnings(source, translated).isNotEmpty())

    @Test fun `gercek ceviri hatalari yakalanir`() {
        flagged("Lower insulin doses may reduce hypoglycemia in patients treated for hyperkalemia.", "Düşük insülin dozları, hipopalemi için tedavi edilen hastalarda hipoglisemiyi azaltabilir.")
        flagged("REALIZE-K is the first trial to evaluate whether SZC can enable rapid MRA optimization.", "Realize-K, SZC'nin hızlı MRA optimizasyonunu sağlayamayacağını değerlendiren ilk denemedir.")
        flagged("MRAs reduce this risk in patients with HFrEF.", "MRA'lar HFFR'li hastalarda bu riski azaltır.")
        flagged("In 2 patients finerenone was stopped.", "2 hastada finernenon durduruldu.")
        flagged("The rate of serious adverse events was not significantly higher with the salt substitute than with regular salt.", "Ciddi olumsuz olayların oranı, tuz ikamesi ile normal tuzdan.")
        flagged("There is insufficient evidence to recommend for or against intravenous bicarbonate.", "İntravenöz bikarbonata karşı tavsiye edilecek kanıtlar yoktur.")
        flagged("No difference in potassium reduction was detected.", "Potasyum azaltma farkı yok olarak tanımlanmadı.")
        flagged("All MRAs increased hyperkalaemia versus placebo.", "Tüm MRA'lar plaseboya karşı hiperkalemi.")
        flagged("Finerenone reduced hospitalization, while no agent significantly reduced mortality and hyperkalaemia risk increased.", "Finerenone hastaneye yatışı azalttı, ajan yoktu, mortalite ve hiperkalemi riski arttı.")
        flagged("Agonists (0.88, 0.82 to 0.93; high certainty) reduce death.", "Agonistler (0.88, 0.82) 0.93; yüksek kesinlik) ölümü azaltır.")
        flagged("(95% CI: 1.88-2.27) was observed.", "(%95 GA: 1.88-277) gözlendi.")
    }

    @Test fun `dogru ceviri bosuna isaretlenmez`() {
        fun clean(source: String, translated: String) = assertEquals(emptyList<String>(), TranslationCheck.warnings(source, translated))
        clean("Patients received standard (10 units) insulin.", "Hastalar standart (10 birim) insülin aldı.")
        clean("The drug lowered albuminuria dose-dependently.", "İlaç albüminüriyi doza bağımlı olarak düşürdü.")
        clean("Inhaled salbutamol reduced potassium.", "Solunan salbutamol potasyumu azalttı.")
        clean("Hypotension did not differ between groups compared with placebo.", "Hipotansiyon plaseboya kıyasla gruplar arasında farklılık göstermedi.")
        clean("Verapamil should not be used along with dantrolene.", "Verapamil dantrolen ile birlikte kullanılmamalıdır.")
    }

    @Test fun `istatistik parantezi motora verilmez ve yerine konur`() = runBlocking {
        val seen = mutableListOf<String>()
        val result = MachineTranslation.translate("MRAs reduced death (hazard ratio 0·77 [95% CI 0·72-0·83]) in adults.") { seen += it; "MRA'lar yetişkinlerde ölümü azalttı (Q1)." }
        assertEquals("MRAs reduced death (Q1) in adults.", seen.single())
        assertEquals("MRA'lar yetişkinlerde ölümü azalttı (tehlike oranı (HR) 0.77 [%95 GA 0.72-0.83]).", result)
    }

    @Test fun `kanit duzeyi parantezi tablodan cevrilir`() = runBlocking {
        val result = MachineTranslation.translate("Insulin is recommended (weak recommendation, very low certainty of evidence).") { "İnsülin önerilir (Q1)." }
        assertEquals("İnsülin önerilir (koşullu/zayıf öneri, çok düşük kesinlikte kanıt).", result)
    }

    @Test fun `terimler ve yuzdeler duzeltilir`() {
        assertEquals("Randomizasyonda, %78'i birinci basamak tedavi aldı (%2.9 vs. %1.4).", MachineTranslation.polish("Randomizasyonda,% 78'i ilk çizgi tedavi aldı (2.9% versus 1.4%).", ""))
        assertEquals("Anlamlı olmayan etkiler ve advers olaylar.", MachineTranslation.polish("Anlamlı olmayan etkiler ve yan etkiler.", ""))
        assertEquals("Tüm nedenlere bağlı mortalite azaldı.", MachineTranslation.polish("Genel mortalite azaldı.", ""))
    }

    @Test fun `gruplarin sayilari karsilastirilan cumlede ozgun metin acik kalir`() {
        assertTrue(TranslationCheck.comparesNumbers("Events were 842 in the finerenone group and 1024 in the placebo group (rate ratio, 0.82)."))
        assertEquals(false, TranslationCheck.comparesNumbers("Finerenone reduced death (hazard ratio 0.87 [95% CI 0.76-0.98])."))
    }

    @Test fun `yer tutucu kaybolursa metin oldugu gibi cevrilir`() = runBlocking {
        val seen = mutableListOf<String>()
        MachineTranslation.translate("Death fell (RR 0.92).") { seen += it; if ("Q1" in it) "Ölüm azaldı." else "Ölüm azaldı (RR 0.92)." }.let { assertEquals("Ölüm azaldı (RR 0.92).", it) }
        assertEquals(2, seen.size)
    }

    @Test fun `noktali virgulle ayrilan bolumler ayri cevrilir`() = runBlocking {
        val seen = mutableListOf<String>()
        MachineTranslation.translate("The first long clause describes the outcome; the second long clause describes the harms.") { seen += it; "Bölüm ${seen.size}." }
            .let { assertEquals("Bölüm 1; bölüm 2.", it) }
    }
}
