package com.klinikkanit.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.klinikkanit.app.domain.Agreement
import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.ClinicalSection
import com.klinikkanit.app.domain.ClinicalSummary
import com.klinikkanit.app.domain.CrossCheck
import com.klinikkanit.app.domain.CrossChecker
import com.klinikkanit.app.domain.DoiCheck
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.LinkedNotice
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.StudyFacts
import com.klinikkanit.app.domain.StudyType
import com.klinikkanit.app.domain.TaggedQuote
import com.klinikkanit.app.domain.TurkishLabels

private const val COLLAPSED = 4

/** Tek kaynakta geçen ifadelerden gösterilen en fazla sayı. */
const val SINGLE_SHOWN = 30
private const val NOT_STATED = "Özette belirtilmemiş"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultsScreen(request: SearchRequest, state: SearchState, onBack: () -> Unit, onRetry: () -> Unit, onToggleLanguage: () -> Unit = {}) {
    val turkish = LocalTranslation.current.turkish
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(request.text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri") }
                },
                actions = {
                    TextButton(onClick = onToggleLanguage) { Text(if (turkish) "İngilizce" else "Türkçe") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val report = state.report
            when {
                state.error != null -> Centered {
                    Text(state.error)
                    Button(onClick = onRetry) { Text("Yeniden dene") }
                }
                report == null -> Centered {
                    CircularProgressIndicator()
                    Text(state.working.orEmpty())
                }
                else -> Report(report, state.complete)
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) { content() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Report(report: EvidenceReport, complete: Boolean) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            listOf("Özet Görünüm", "Kaynak Karşılaştırma Tablosu", "Kaynaklar (${report.articles.size})").forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, maxLines = 1) })
            }
        }
        if (!complete) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                "DOI'ler doğrulanıyor, açık erişimli tam metinler taranıyor…",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, FAB_SPACE.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (report.articles.isNotEmpty()) item { TranslationStatus() }
            when {
                report.articles.isEmpty() -> empty(report)
                tab == 0 -> summary(report)
                tab == 1 -> comparison(report)
                else -> items(report.articles, key = { it.pmid }) { ArticleCard(it, report.facts.getValue(it.pmid)) }
            }
            item { Disclaimer(Modifier.padding(vertical = 16.dp)) }
        }
    }
}

private fun LazyListScope.empty(report: EvidenceReport) {
    items(report.warnings) { Notice(it) }
    item { Notice(NO_DATA, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) }
    item {
        Text("Aranan: ${report.terms.display}\nYayın yılı aralığını genişletin, branşı Genel yapın veya terimi İngilizce yazın.")
    }
    item { PortalLinks(report.request.text) }
}

@Composable
private fun Heading(text: String) = Text(
    text,
    Modifier.padding(top = 12.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
    fontWeight = FontWeight.Bold,
    color = MaterialTheme.colorScheme.primary,
)

// ---------- Özet ----------

private fun LazyListScope.summary(report: EvidenceReport) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Aranan: ${report.terms.display}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "${report.request.fromYear}–${report.request.toYear} · ${report.request.specialty.label} · PubMed eşleşmesi: " +
                    report.totals.entries.joinToString { "${it.key.label} ${it.value}" } + " · İncelenen: ${report.articles.size}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    items(report.warnings) { Notice(it) }

    val retracted = report.articles.count { it.isRetracted }
    if (retracted > 0) {
        item {
            Notice(
                "$retracted yayın geri çekilmiş; özet ve karşılaştırmaya alınmadı.",
                MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }

    item { Heading("Bulunan kılavuzlar") }
    val guidelines = report.articles.filter { it.studyType == StudyType.GUIDELINE && !it.isRetracted }
        .sortedByDescending { it.year ?: 0 }
    if (guidelines.isEmpty()) item { Notice(NO_DATA) } else expandable("guidelines", guidelines, { it.pmid }) { GuidelineCard(it) }

    item {
        Text(
            if (LocalTranslation.current.turkish) {
                "Aşağıdaki cümleler kaynaklardan seçilip otomatik çevrilir. Özgün cümle her kartta tek dokunuşla açılır."
            } else {
                "Aşağıdaki cümleler kaynaklardan değiştirilmeden alınmıştır (yalnızca tam metindeki atıf numaraları çıkarılır)."
            },
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    ClinicalSection.entries.forEachIndexed { index, section ->
        val quotes = report.sections[section].orEmpty()
        item(key = section.name) { Heading("${index + 1}. ${section.title}") }
        if (quotes.isEmpty()) {
            item { Notice(NO_DATA) }
        } else {
            expandable(section.name, quotes, { it.quote.article.pmid + it.quote.text.hashCode() }) { QuoteCard(it) }
            if (section == ClinicalSection.TREATMENT && quotes.none { ClinicalSummary.ORGAN_DOSE_TAG in it.tags }) {
                item { Notice("Renal / hepatik doz ayarlaması: $NO_DATA") }
            }
        }
    }
}

/** İlk birkaç ögeyi gösterir, gerisini tek dokunuşla açar. */
private fun <T> LazyListScope.expandable(key: String, all: List<T>, id: (T) -> String, content: @Composable (T) -> Unit) {
    items(all.take(COLLAPSED), key = { "$key-${id(it)}" }) { content(it) }
    val rest = all.drop(COLLAPSED)
    if (rest.isEmpty()) return
    item(key = "$key-more") {
        var open by rememberSaveable(key) { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (open) rest.forEach { content(it) }
            TextButton(onClick = { open = !open }) { Text(if (open) "Daha az göster" else "${rest.size} tane daha göster") }
        }
    }
}

@Composable
private fun GuidelineCard(article: Article) = Panel {
    Bilingual(article.title, MaterialTheme.typography.titleSmall)
    Text(
        listOfNotNull(article.organisation?.let { "Kurum: $it" }, article.journal.ifBlank { null }).joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text("Yayın: ${article.published.ifBlank { "belirtilmemiş" }}", style = MaterialTheme.typography.bodyMedium)
    UpdateStatus(article)
    SourceLine(article)
}

@Composable
private fun UpdateStatus(article: Article) {
    val open = rememberLinkOpener()
    val guideline = article.studyType == StudyType.GUIDELINE
    if (guideline && article.notices.none { it.type == LinkedNotice.Type.UPDATED }) {
        Text("Son güncelleme: PubMed'de daha yeni sürüm bildirimi yok", style = MaterialTheme.typography.bodyMedium)
    }
    article.notices.forEach { notice ->
        val text = "${notice.type.label}: ${notice.citation}"
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
        notice.pmid?.let { Link("PMID $it") { open("https://pubmed.ncbi.nlm.nih.gov/$it/") } }
    }
    if (guideline) article.recordRevised?.let {
        Text(
            "PubMed kaydının revizyonu: $it (kılavuz içeriğinin güncellenme tarihi değildir)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun QuoteCard(item: TaggedQuote) = Panel {
    Tags(item.tags.map { statistic(it) })
    Bilingual(item.quote.text, MaterialTheme.typography.bodyLarge)
    SourceLine(item.quote.article, "${item.quote.article.studyType.label} · ${TurkishLabels.location(item.quote.location)}", item.quote.text)
}

// ---------- Kaynaklar ----------

@Composable
private fun ArticleCard(article: Article, facts: StudyFacts) = Panel {
    Tags(listOfNotNull(article.studyType.label, article.organisation, "Tam metin tarandı".takeIf { article.fullText.isNotEmpty() }))
    Bilingual(article.title, MaterialTheme.typography.titleSmall)
    Text("${article.journal} · ${article.published}", style = MaterialTheme.typography.bodyMedium)
    UpdateStatus(article)
    DoiStatus(article)
    article.citedBy?.let { Field("Atıf (OpenAlex)", "$it") }
    if (article.abstract.isEmpty()) Notice("PubMed kaydında özet yok; sayısal veri çıkarılamadı.")
    if (article.studyType != StudyType.GUIDELINE && article.abstract.isNotEmpty()) {
        facts.includedStudies?.let { Field("Dahil edilen çalışma", inTurkish(it)) }
        Field("Örneklem büyüklüğü (n)", facts.sampleSize?.let { inTurkish(it) } ?: NOT_STATED)
        Field("Etki büyüklüğü ve güven aralığı", facts.effects.map { statistic(it) }.joinToString("\n").ifEmpty { NOT_STATED })
        Field("p değeri", facts.pValues.joinToString(" · ").ifEmpty { NOT_STATED })
        Field("NNT / NNH", facts.nnt.map { statistic(it) }.joinToString("\n").ifEmpty { NOT_STATED })
    }
    if (facts.evidenceGrades.isNotEmpty()) Field("Kanıt düzeyi", facts.evidenceGrades.map { statistic(it) }.joinToString("\n"))
    if (facts.findings.isNotEmpty()) {
        HorizontalDivider()
        Text("Temel bulgular", style = MaterialTheme.typography.labelLarge)
        facts.findings.forEach { Bilingual(it.text, MaterialTheme.typography.bodyMedium, prefix = "• ") }
    }
    SourceLine(article)
}

@Composable
private fun DoiStatus(article: Article) {
    val doi = article.doi ?: return Text("DOI: PubMed kaydında yok", style = MaterialTheme.typography.bodyMedium)
    val problem = article.doiCheck is DoiCheck.Mismatch || article.doiCheck is DoiCheck.NotInCrossref
    Text(
        "DOI: $doi\n${article.doiCheck.describe()}",
        style = MaterialTheme.typography.bodyMedium,
        color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun statistic(text: String): String = if (LocalTranslation.current.turkish) TurkishLabels.statistic(text) else text

private fun DoiCheck.describe(): String = when (this) {
    DoiCheck.Verified -> "✓ Crossref ile doğrulandı"
    is DoiCheck.Mismatch -> "⚠ Crossref'te farklı başlık: $crossrefTitle"
    DoiCheck.NotInCrossref -> "⚠ Crossref'te bulunamadı (başka kurumda kayıtlı olabilir)"
    DoiCheck.Unavailable -> "Crossref'e ulaşılamadı, doğrulanmadı"
    DoiCheck.NotChecked -> "Henüz doğrulanmadı"
}

// ---------- Karşılaştırma ----------

private fun LazyListScope.comparison(report: EvidenceReport) {
    item { Heading("Çapraz doğrulama") }
    item {
        Text(
            "Mutabakat için en az ${CrossChecker.REQUIRED_SOURCES} bağımsız kaynak gerekir; ortak yazar veya kurumlu yayınlar tek kaynak sayılır. " +
                "Karşılaştırma metin tabanlıdır: endikasyon, popülasyon ve karşılaştırma kolu farkını değerlendirmez. Cümleleri okuyarak doğrulayın.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val compared = report.crossChecks.filter { it.agreement != Agreement.SINGLE }
    val single = report.crossChecks.filter { it.agreement == Agreement.SINGLE }
    if (compared.isEmpty()) {
        item { Notice("Karşılaştırılabilir doz veya sonuç en az iki bağımsız kaynakta bulunamadı. Çapraz doğrulama yapılamadı.") }
    }
    expandable("compared", compared, { it.kind.name + it.topic }) { CrossCheckCard(it) }
    if (single.isNotEmpty()) {
        item { Heading("Tek kaynakta geçenler (doğrulanmadı)") }
        item(key = "single") {
            var open by rememberSaveable { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = { open = !open }) { Text(if (open) "Gizle" else "${single.size} ifadeyi göster") }
                if (open) single.take(SINGLE_SHOWN).forEach { CrossCheckCard(it) }
            }
        }
    }
    item { Heading("Kaynak tablosu") }
    item { SourceTable(report) }
}

@Composable
private fun CrossCheckCard(check: CrossCheck) = Panel {
    Text("${check.kind.label}: ${check.topic}", style = MaterialTheme.typography.titleSmall)
    Text(
        "${check.agreement.label} · ${check.independentSources} bağımsız kaynak",
        style = MaterialTheme.typography.labelLarge,
        color = check.agreement.color(),
        fontWeight = FontWeight.Bold,
    )
    Text(check.breakdown.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
    check.claims.take(8).forEach { claim ->
        HorizontalDivider()
        Text(claim.value, style = MaterialTheme.typography.titleSmall)
        Bilingual(claim.quote.text, MaterialTheme.typography.bodyMedium)
        SourceLine(claim.quote.article, TurkishLabels.location(claim.quote.location), claim.quote.text)
    }
    if (check.claims.size > 8) Text("+${check.claims.size - 8} ifade daha", style = MaterialTheme.typography.bodySmall)
}

private data class TableColumn(val title: String, val width: Int, val value: @Composable (Article, StudyFacts) -> String)

private val columns = listOf(
    TableColumn("Kaynak", 150) { a, _ -> "${a.shortName}\nPMID ${a.pmid}" },
    TableColumn("Çalışma tipi", 120) { a, _ -> a.studyType.label },
    TableColumn("n", 150) { _, f -> f.sampleSize?.let { inTurkish(it) } ?: "–" },
    TableColumn("Etki (güven aralığı)", 240) { _, f -> f.effects.take(3).map { statistic(it) }.joinToString("\n").ifEmpty { "–" } },
    TableColumn("p", 100) { _, f -> f.pValues.take(3).joinToString("\n").ifEmpty { "–" } },
    TableColumn("NNT / NNH", 130) { _, f -> f.nnt.map { statistic(it) }.joinToString("\n").ifEmpty { "–" } },
    TableColumn("Kanıt düzeyi", 170) { _, f -> f.evidenceGrades.take(4).map { statistic(it) }.joinToString("\n").ifEmpty { "–" } },
    TableColumn("DOI", 150) { a, _ -> if (a.doi == null) "Yok" else a.doiCheck.describe() },
    TableColumn("Durum", 150) { a, _ -> a.notices.joinToString("\n") { it.type.label }.ifEmpty { "Bildirim yok" } },
)

@Composable
private fun SourceTable(report: EvidenceReport) {
    val open = rememberLinkOpener()
    Column {
        Text("– : özette belirtilmemiş. Sütunlar için yana kaydırın.", style = MaterialTheme.typography.bodySmall)
        Column(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState())) {
            Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                columns.forEach {
                    Text(it.title, Modifier.width(it.width.dp).padding(8.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
            report.articles.forEachIndexed { index, article ->
                val facts = report.facts.getValue(article.pmid)
                val background = if (index % 2 == 0) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer
                Row(Modifier.height(IntrinsicSize.Min).background(background)) {
                    columns.forEachIndexed { i, column ->
                        Box(Modifier.width(column.width.dp).fillMaxHeight().padding(horizontal = 8.dp)) {
                            val value = column.value(article, facts)
                            if (i == 0) {
                                Link(value) { open(article.pubmedUrl) }
                            } else {
                                Text(value, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
