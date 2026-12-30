package com.klinikkanit.app

import com.klinikkanit.app.domain.DoseExtractor
import com.klinikkanit.app.domain.GradeExtractor
import com.klinikkanit.app.domain.Sentences
import com.klinikkanit.app.domain.StatsExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Örnek cümleler test amaçlı yazılmıştır; klinik kaynak değildir. */
class ExtractionTest {
    @Test fun cumle_bolme_ondalik_ve_kisaltmalarda_bozulmaz() {
        assertEquals(
            listOf("Drug A vs. Placebo gave HR 0.72 (e.g. Table 2).", "Bleeding was similar (P = 0.41).", "Next one"),
            Sentences.split("Drug A vs. Placebo gave HR 0.72 (e.g. Table 2). Bleeding was similar (P = 0.41). Next one"),
        )
    }

    @Test fun p_degerleri() {
        assertEquals(
            listOf("P<0.001", "p = 0·03", "P for interaction = 0.45"),
            StatsExtractor.pValues("x (P<0.001), y (p = 0·03), z (P for interaction = 0.45) and top 5 of 0.3"),
        )
    }

    @Test fun etki_buyuklugu_ve_guven_araligi_bicimleri() {
        val texts = mapOf(
            "occurred (hazard ratio, 0.61; 95% confidence interval [CI], 0.51 to 0.72; P<0.001)" to listOf("0.61", "0.51 to 0.72"),
            "mortality (HR 0·72, 95% CI 0·64–0·82; p<0·0001)" to listOf("0·72", "0·64–0·82"),
            "risk ratio [RR] 0.85, 95% CI 0.75 to 0.97; 12 trials" to listOf("0.85", "0.75 to 0.97"),
            "difference (OR 1.10 [95% CI, 0.90-1.34])" to listOf("1.10", "0.90-1.34"),
            "mean difference -2.1 mmol/L (95% CI -3.0 to -1.2)" to listOf("-2.1", "-3.0 to -1.2"),
        )
        for ((text, parts) in texts) {
            val found = StatsExtractor.effects(text)
            assertEquals("$text → $found", 1, found.size)
            parts.forEach { assertTrue("$found içinde $it", it in found[0]) }
        }
    }

    @Test fun guven_araligi_yoksa_etki_uydurulmaz() {
        assertEquals(emptyList<String>(), StatsExtractor.effects("The hazard ratio was lower in the treatment group."))
        assertEquals(emptyList<String>(), StatsExtractor.nnt("The number needed to treat was not reported."))
        assertNull(StatsExtractor.sampleSize("Patients were enrolled at several sites."))
    }

    @Test fun orneklem_alt_gruptan_degil_butunden_alinir() {
        val text = "We randomly assigned 4304 participants to receive drug or placebo. Of 312 patients with events, 197 patients died."
        assertTrue("4304" in StatsExtractor.sampleSize(text)!!)
        assertTrue("12,345" in StatsExtractor.sampleSize("Eleven trials (12,345 patients) were included.")!!)
        assertTrue("n = 88" in StatsExtractor.sampleSize("Two groups (n = 44) and overall (n = 88).")!!)
        assertEquals("Eleven trials", StatsExtractor.includedStudies("Eleven trials (12,345 patients) were included."))
    }

    @Test fun nnt_yalnizca_acikca_yazildiginda() {
        assertEquals(listOf("number needed to treat was 19 (95% CI, 15 to 27)"), StatsExtractor.nnt("The number needed to treat was 19 (95% CI, 15 to 27) overall."))
        assertEquals(listOf("NNH 45"), StatsExtractor.nnt("harm (NNH 45)"))
    }

    @Test fun kanit_duzeyi() {
        assertEquals(listOf("1B"), GradeExtractor.extract("We recommend treatment in adults (1B)."))
        assertEquals(listOf("strong recommendation, moderate-certainty evidence"), GradeExtractor.extract("Use it (strong recommendation, moderate-certainty evidence)."))
        assertTrue("Class IIa" in GradeExtractor.extract("It is recommended (Class IIa, Level B)."))
    }

    @Test fun kanit_duzeyine_benzeyen_ifadeler_alinmaz() {
        for (text in listOf(
            "Patients with NYHA class III heart failure are recommended to exercise.",
            "CYP1A2 and Figure 2B show phase 2B data.",
            "Obesity class II was common.",
            "Type 1A diabetes was excluded.",
        )) assertEquals(text, emptyList<String>(), GradeExtractor.extract(text))
    }

    @Test fun doz_dogru_ilaca_baglanir_ve_birim_esitlenir() {
        val dose = DoseExtractor.extract("Give calcium gluconate 1 g intravenously, then furosemide 40 mg daily.")
        assertEquals(listOf("calcium gluconate" to 1000.0, "furosemide" to 40.0), dose.map { it.drug to it.low })
        assertEquals("mg/gün", dose[1].unit)
        assertEquals("aspirin", DoseExtractor.extract("Clopidogrel or 300 mg of aspirin was given.").single().drug)
        val range = DoseExtractor.extract("Vancomycin 15-20 mg/kg every 12 hours").single()
        assertEquals(15.0 to 20.0, range.low to range.high)
        assertEquals("mg/kg her 12 saat", range.unit)
    }

    @Test fun yukleme_ve_idame_dozu_ayni_gruba_girmez() {
        val units = DoseExtractor.extract("Vancomycin loading dose of 25 mg/kg. Vancomycin 15 mg/kg after dialysis.").map { it.unit }
        assertEquals(2, units.distinct().size)
    }

    @Test fun laboratuvar_degerleri_ve_eGFR_doz_sayilmaz() {
        for (text in listOf(
            "Metformin is contraindicated if eGFR is <30 mL/min/1.73 m2.",
            "Avoid metformin when creatinine clearance is below 30 mL/min.",
            "Vancomycin trough concentration of 15 mg/L was targeted.",
            "Hemoglobin was 10 g/dL with epoetin.",
            "Potassium above 6.5 mmol/L requires insulin.",
            "Allopurinol for albuminuria above 300 mg/g.",
            "Vancomycin AUC/MIC below 400 mg·h/L or above 600 mg·h/ L was non-therapeutic.",
            "Dapagliflozin (mean ± SD 6.9 ± 5.2 mg) was tolerated.",
        )) {
            assertEquals(text, emptyList<Any>(), DoseExtractor.extract(text))
            assertFalse(text, DoseExtractor.containsDose(text))
        }
    }

    @Test fun coklu_ve_yanyana_dozlar() {
        fun doses(text: String) = DoseExtractor.extract(text).map { it.drug to it.low }
        assertEquals(listOf("canagliflozin" to 100.0, "canagliflozin" to 300.0), doses("Received canagliflozin 100 or 300 mg."))
        assertEquals(listOf("apixaban" to 2.5, "apixaban" to 5.0), doses("DOACs (apixaban 2.5/5 mg twice daily)"))
        assertEquals(listOf("apixaban" to 5.0, "apixaban" to 2.5), doses("assigned 1:1 to 5 mg of apixaban twice daily; apixaban 5mg (or 2.5mg if criteria met)").distinct())
        // Doz başka ilaca aitse önceki ilaca yazılmaz.
        assertEquals(emptyList<Any>(), doses("Dosage was 15 to 20 mg daily for dapagliflozin and between 5 and 25 mg (mean 15.4) once daily for empagliflozin").filter { it.second == 25.0 })
    }

    @Test fun kisaltma_ve_bag_sozcukleri_karismaz() {
        assertEquals(emptyList<String>(), StatsExtractor.effects("GLP-1 RA was lower"))
        assertTrue(StatsExtractor.effects("stroke or systemic embolism was 1·20% (n=7; 95% CI 0·48 to 2·48)").none { it.startsWith("or") })
        assertNull(StatsExtractor.sampleSize("GLP-1 RA in nondiabetic patients with stage 5 or dialysis patients (n = 3)"))
        assertNull(StatsExtractor.includedStudies("We searched to May 2020 to identify relevant observational studies; 1367 potential studies."))
        assertEquals(emptyList<String>(), GradeExtractor.extract("Additional high-quality evidence is needed."))
    }

    @Test fun ilac_belirsizse_doz_eslestirilmez() {
        assertEquals(emptyList<Any>(), DoseExtractor.extract("Apixaban was better than placebo at 5 mg"))
        assertEquals(emptyList<Any>(), DoseExtractor.extract("A dose of 5 mg was used."))
    }
}
