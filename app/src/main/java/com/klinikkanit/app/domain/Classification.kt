package com.klinikkanit.app.domain

object StudyTypes {
    private val guidelineTypes = setOf("Practice Guideline", "Guideline")

    /** MeSH'te RCT'nin alt başlıkları da randomize çalışmadır. */
    private val trialTypes = setOf("Randomized Controlled Trial", "Equivalence Trial", "Pragmatic Clinical Trial")
    private val guidelineTitle = Regex("(?i)\\b(guidelines?|consensus|recommendations?)\\b")

    /** Yalnızca PubMed yayın tipine dayanır; başlık tek başına bir yayını "Kılavuz" yapmaz. */
    fun classify(types: List<String>, title: String): StudyType = when {
        Textbook.PUBLICATION_TYPE in types -> StudyType.TEXTBOOK
        types.any { it in guidelineTypes } -> StudyType.GUIDELINE
        "Meta-Analysis" in types || "Network Meta-Analysis" in types -> StudyType.META_ANALYSIS
        "Systematic Review" in types -> StudyType.SYSTEMATIC_REVIEW
        types.any { it in trialTypes } -> StudyType.RCT
        guidelineTitle.containsMatchIn(title) -> StudyType.GUIDELINE_RELATED
        else -> StudyType.OTHER
    }
}

object Organisations {
    private val known: List<Pair<String, Regex>> = listOf(
        "KDIGO" to "\\bKDIGO\\b|Kidney Disease: Improving Global Outcomes",
        "KDOQI" to "\\bKDOQI\\b",
        "ACC/AHA" to "\\b(ACC/AHA|AHA/ACC)\\b",
        "AHA/ASA" to "\\bAHA/ASA\\b|American Stroke Association",
        "AHA" to "\\bAHA\\b|American Heart Association",
        "ACC" to "\\bACC\\b|American College of Cardiology",
        "ESC" to "\\bESC\\b|European Society of Cardiology",
        "ERC" to "\\bERC\\b|European Resuscitation Council",
        "ERBP" to "European Renal Best Practice",
        "ESICM" to "\\bESICM\\b|European Society of Intensive Care Medicine",
        "Surviving Sepsis" to "Surviving Sepsis Campaign",
        "NICE" to "National Institute for Health and Care Excellence|\\bNICE guideline",
        "IDSA" to "\\bIDSA\\b|Infectious Diseases Society of America",
        "ESCMID" to "\\bESCMID\\b",
        "ADA" to "American Diabetes Association|Standards of Care in Diabetes",
        "GINA" to "Global Initiative for Asthma",
        "GOLD" to "Global Initiative for Chronic Obstructive|\\bGOLD\\b.*\\b(COPD|Report)\\b",
        "ATS/ERS" to "American Thoracic Society|European Respiratory Society",
        "ACP" to "American College of Physicians",
        "ACEP" to "American College of Emergency Physicians",
        "ACG" to "\\bACG\\b|American College of Gastroenterology",
        "AGA" to "American Gastroenterological Association",
        "AASLD" to "\\bAASLD\\b",
        "EASL" to "\\bEASL\\b",
        "ESPEN" to "\\bESPEN\\b",
        "ESH" to "\\bESH\\b|European Society of Hypertension",
        "ESO" to "European Stroke Organi[sz]ation",
        "EULAR" to "\\bEULAR\\b",
        "ACR" to "American College of Rheumatology",
        "ASH" to "American Society of Hematology",
        "USPSTF" to "US Preventive Services Task Force",
        "WHO" to "World Health Organization|\\bWHO guideline",
        "UKKA" to "\\bUKKA\\b|UK Kidney Association|Renal Association",
        "WSES" to "\\bWSES\\b",
        "EAU" to "European Association of Urology",
        "Türkiye" to "\\bTurkish (Society|Association|Ministry|Guidelines?|Consensus)\\b|Türkiye",
    ).map { (name, pattern) -> name to Regex(pattern) }

    fun detect(title: String, collectives: List<String>): String? {
        val text = (listOf(title) + collectives).joinToString(" | ")
        return known.firstOrNull { it.second.containsMatchIn(text) }?.first
    }
}

/** Branş seçimi sorguya eklenen PubMed ifadesidir; Genel seçiminde ek süzgeç uygulanmaz. */
enum class Specialty(val label: String, val pubmed: String?) {
    GENERAL("Genel", null),
    EMERGENCY(
        "Acil Tıp",
        "\"Emergency Medicine\"[mh] OR \"Emergency Treatment\"[mh] OR \"Emergency Service, Hospital\"[mh] OR " +
            "\"Critical Care\"[mh] OR \"Acute Disease\"[mh] OR emergency[tiab] OR acute[tiab]",
    ),
    NEPHROLOGY(
        "Nefroloji / Hemodiyaliz",
        "\"Kidney Diseases\"[mh] OR \"Renal Replacement Therapy\"[mh] OR nephrology[tiab] OR kidney[tiab] OR " +
            "renal[tiab] OR dialysis[tiab] OR hemodialysis[tiab] OR haemodialysis[tiab]",
    ),
    INTERNAL("İç Hastalıkları", "\"Internal Medicine\"[mh] OR internal medicine[tiab] OR adult*[tiab] OR \"Adult\"[mh]"),
    CARDIOLOGY("Kardiyoloji", "\"Cardiovascular Diseases\"[mh] OR cardiology[tiab] OR cardiovascular[tiab] OR cardiac[tiab]"),
    INFECTIOUS("Enfeksiyon", "\"Infections\"[mh] OR \"Anti-Infective Agents\"[mh] OR infect*[tiab] OR antibiotic*[tiab]"),
    ENDOCRINE("Endokrinoloji", "\"Endocrine System Diseases\"[mh] OR \"Metabolic Diseases\"[mh] OR endocrin*[tiab] OR diabet*[tiab]"),
    PULMONOLOGY("Göğüs Hastalıkları", "\"Respiratory Tract Diseases\"[mh] OR pulmonary[tiab] OR respiratory[tiab] OR lung[tiab]"),
    GASTRO("Gastroenteroloji", "\"Digestive System Diseases\"[mh] OR gastro*[tiab] OR hepat*[tiab] OR liver[tiab]"),
    NEUROLOGY("Nöroloji", "\"Nervous System Diseases\"[mh] OR neurolog*[tiab] OR stroke[tiab] OR seizure*[tiab]"),
    PEDIATRICS("Pediatri", "\"Child\"[mh] OR \"Infant\"[mh] OR \"Adolescent\"[mh] OR child*[tiab] OR pediatric*[tiab] OR paediatric*[tiab]"),
}
