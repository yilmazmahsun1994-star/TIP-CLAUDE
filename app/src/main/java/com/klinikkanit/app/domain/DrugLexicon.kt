package com.klinikkanit.app.domain

/**
 * İlaç adı tanıma. Listeye ek olarak, PubMed'in makaleye atadığı madde adları (ChemicalList) da kullanılır.
 * Burada yalnızca AD bulunur; doz veya endikasyon bilgisi bilinçli olarak yer almaz.
 */
object DrugLexicon {
    data class Hit(val name: String, val start: Int, val end: Int)

    private val names: Set<String> = """
        abciximab acetaminophen acetazolamide acetylcysteine acyclovir adalimumab adenosine albumin albuterol alendronate
        allopurinol alteplase amikacin amiloride amiodarone amitriptyline amlodipine amoxicillin amoxicillin-clavulanate
        amphotericin ampicillin ampicillin-sulbactam anakinra anidulafungin apixaban argatroban aripiprazole aspirin
        atenolol atorvastatin atropine avacopan azathioprine azithromycin aztreonam baclofen balcinrenone baricitinib
        belimumab bempedoic benazepril bicalutamide bisoprolol bivalirudin bosentan budesonide bumetanide buprenorphine
        calcitonin calcitriol calcium canagliflozin candesartan captopril carbamazepine carvedilol caspofungin cefazolin
        cefepime cefiderocol cefotaxime ceftaroline ceftazidime ceftazidime-avibactam ceftriaxone cefuroxime chlorthalidone
        cholecalciferol cinacalcet ciprofloxacin clarithromycin clindamycin clonidine clopidogrel colchicine colistin
        cyclophosphamide cyclosporine dabigatran dalbavancin dalteparin dapagliflozin daprodustat daptomycin darbepoetin
        denosumab desmopressin dexamethasone dexmedetomidine dextrose diazepam diclofenac digoxin diltiazem dobutamine
        dopamine doxycycline dulaglutide dupilumab eculizumab edoxaban empagliflozin enalapril enoxaparin epinephrine
        eplerenone epoetin eptifibatide ertapenem erythromycin erythropoietin esmolol esomeprazole ethambutol etelcalcetide
        etomidate evolocumab ezetimibe famotidine febuxostat fenofibrate fentanyl ferric ferumoxytol finerenone flecainide
        fluconazole fludrocortisone fluticasone fomepizole fondaparinux formoterol fosfomycin fosinopril fosphenytoin
        furosemide gabapentin gentamicin glargine glimepiride glipizide glucagon haloperidol heparin hydralazine
        hydrochlorothiazide hydrocortisone hydroxychloroquine hydroxocobalamin ibuprofen idarucizumab imipenem inclisiran
        indapamide infliximab insulin iptacopan irbesartan isoniazid ivabradine ketamine ketorolac labetalol lacosamide
        lactulose lamotrigine lanthanum letermovir levetiracetam levofloxacin levosimendan levothyroxine lidocaine linagliptin
        linezolid liraglutide lisinopril lithium lorazepam losartan magnesium mannitol meropenem metformin methimazole
        methotrexate methylprednisolone metoclopramide metolazone metoprolol metronidazole micafungin midazolam
        midodrine milrinone montelukast morphine moxifloxacin mycophenolate naloxone naproxen nicardipine nifedipine
        nitroglycerin nitroprusside norepinephrine obinutuzumab octreotide olanzapine omeprazole ondansetron oseltamivir
        oxacillin oxycodone pantoprazole paracetamol patiromer penicillin phenobarbital phenylephrine phenytoin pioglitazone
        piperacillin-tazobactam polymyxin prasugrel prednisolone prednisone pregabalin procainamide propofol propranolol
        propylthiouracil protamine pyrazinamide quetiapine quinapril ramipril ranolazine rasburicase regadenoson remdesivir
        rifampicin rifampin rifaximin risankizumab risperidone rituximab rivaroxaban rocuronium romosozumab rosuvastatin
        roxadustat sacubitril-valsartan sacubitril salbutamol salmeterol sarilumab secukinumab semaglutide sertraline
        sevelamer simvastatin sirolimus sitagliptin sotagliflozin sotalol sparsentan spironolactone streptokinase
        succinylcholine sucroferric sugammadex sulfasalazine tacrolimus telmisartan tenecteplase tenofovir terlipressin
        thiamine ticagrelor tigecycline tinzaparin tiotropium tirofiban tirzepatide tobramycin tocilizumab tofacitinib
        tolvaptan topiramate torsemide tramadol trandolapril trimethoprim-sulfamethoxazole ulipristal
        upadacitinib urapidil ustekinumab vadadustat valproate valsartan vancomycin vasopressin verapamil vericiguat
        voclosporin voriconazole warfarin zoledronate
    """.trim().split(Regex("\\s+")).toSet()

    /** Türkçe yazılışı İngilizceye bağlayan ortak ses biçimi: "seftriakson" ve "ceftriaxone" → "seftriakson". */
    internal fun sound(word: String): String = word.lowercase()
        .replace("ph", "f").replace("th", "t").replace("x", "ks").replace("ck", "k").replace(Regex("c(?=[eiy])"), "s")
        .replace('c', 'k').replace('y', 'i').replace('w', 'v').replace(Regex("(.)\\1"), "$1").removeSuffix("e")

    private val bySound: Map<String, String> by lazy { names.filter { it.length >= 6 }.associateBy(::sound) }
    private val caseSuffix = Regex("[nys]?[aeiu]?[nmlrdt]?[aeiu]?[nr]?")

    /** Türkçe yazılmış (gerekirse çekimli) ilaç adının İngilizcesi: "semaglutidin" → semaglutide. [folded] sade harflidir. */
    fun fromTurkish(folded: String): String? {
        if (folded in names) return null
        val word = sound(folded)
        bySound[word]?.let { return it }
        return bySound.entries.filter { (sound, _) -> word.startsWith(sound) && caseSuffix.matches(word.substring(sound.length)) }
            .maxByOrNull { it.key.length }?.value
    }

    private val classes: Map<String, Regex> = mapOf(
        "SGLT2 inhibitors" to "SGLT-?2 inhibitors?|sodium[- ]glucose co-?transporter[- ]2 inhibitors?",
        "GLP-1 receptor agonists" to "GLP-?1 (?:receptor agonists?|RAs?)|glucagon-like peptide-1 receptor agonists?",
        "ACE inhibitors" to "ACE inhibitors?|ACEIs?|angiotensin[- ]converting[- ]enzyme inhibitors?",
        "ARBs" to "ARBs?|angiotensin (?:II )?receptor blockers?",
        "beta-blockers" to "beta[- ]?blockers?|β[- ]?blockers?",
        "statins" to "statins?",
        "loop diuretics" to "loop diuretics?",
        "thiazides" to "thiazides?(?:-like)?(?: diuretics?)?",
        "DOACs" to "DOACs?|NOACs?|direct(?:-acting)? oral anticoagulants?",
        "NSAIDs" to "NSAIDs?|non-?steroidal anti-?inflammatory drugs?",
        "corticosteroids" to "corticosteroids?|glucocorticoids?",
        "potassium binders" to "potassium binders?",
        "sodium zirconium cyclosilicate" to "sodium zirconium cyclosilicate",
        "sodium bicarbonate" to "sodium bicarbonate",
        "methylene blue" to "methylene blue",
        "tranexamic acid" to "tranexamic acid",
        "aspirin" to "acetylsalicylic acid",
        "calcium gluconate" to "calcium gluconate",
        "calcium chloride" to "calcium chloride",
        "balanced crystalloids" to "balanced crystalloids?|balanced (?:solutions?|fluids?)",
    ).mapValues { Regex("\\b(?:${it.value})\\b", RegexOption.IGNORE_CASE) }

    private val synonyms = mapOf(
        "paracetamol" to "acetaminophen", "salbutamol" to "albuterol", "rifampicin" to "rifampin",
        "adrenaline" to "epinephrine", "noradrenaline" to "norepinephrine", "ciclosporin" to "cyclosporine",
        "aciclovir" to "acyclovir", "torasemide" to "torsemide", "frusemide" to "furosemide",
    )

    /** PubMed madde listesinde geçen ama tedavi olmayan ölçüm/biyobelirteçler. */
    private val notDrugs = Regex(
        "(?i)creatinine|hemoglobin|haemoglobin|biomarker|protein|glucose|cholesterol|triglyceride|urea|troponin|peptide|" +
            "receptor|cytokine|interleukin|antibod|antigen|inhibitor|agent|lactic|sodium|potassium|phosph|oxygen|uric|water|" +
            "RNA|DNA|enzyme|hormone|lipid|factor|fluid|solution|vitamin|steroid|ferritin|\\biron\\b|diuretic|vaccine|anticoagul|antibiotic",
    )

    private val word = Regex("[A-Za-z][A-Za-z-]{3,}")

    fun find(text: String, extra: Collection<String> = emptyList()): List<Hit> {
        val hits = mutableListOf<Hit>()
        for ((name, regex) in classes) regex.findAll(text).forEach { hits += Hit(name, it.range.first, it.range.last + 1) }
        val additional = extra.asSequence().map { it.lowercase() }
            .filter { !notDrugs.containsMatchIn(it) && Regex("[a-z][a-z-]{4,}").matches(it) }.toSet()
        for (m in word.findAll(text)) {
            val lower = m.value.lowercase()
            val canonical = synonyms[lower] ?: lower
            if (canonical !in names && canonical !in additional) continue
            if (hits.any { m.range.first < it.end && m.range.last >= it.start }) continue
            hits += Hit(synonyms[canonical] ?: canonical, m.range.first, m.range.last + 1)
        }
        return hits.sortedBy { it.start }
    }
}
