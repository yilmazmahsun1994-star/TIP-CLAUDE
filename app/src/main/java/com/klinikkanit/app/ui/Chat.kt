package com.klinikkanit.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.klinikkanit.app.R
import com.klinikkanit.app.data.AssistantDraft
import com.klinikkanit.app.data.ChapterService
import com.klinikkanit.app.data.ClaudeService
import com.klinikkanit.app.data.EvidenceRepository
import com.klinikkanit.app.data.SearchProgress
import com.klinikkanit.app.data.ServiceException
import com.klinikkanit.app.domain.Assistant
import com.klinikkanit.app.domain.Chapter
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.QueryBuilder
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.Statement
import com.klinikkanit.app.domain.TranslatedQuery
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface ChatMessage {
    data class Question(val text: String) : ChatMessage
    data class Answer(val statements: List<Statement>, val notes: List<String>, val report: EvidenceReport?) : ChatMessage
    data class Info(val text: String) : ChatMessage
    data class Problem(val text: String) : ChatMessage
}

/**
 * Soru → (gerekirse) PubMed araması → kaynaklı yanıt. Claude anahtarı varsa yanıt kaynaklardan derlenir ve
 * [Assistant.verify] ile denetlenir; yoksa ilgili kaynak cümleleri çevrilerek gösterilir.
 */
class ChatController(
    private val scope: CoroutineScope,
    private val repository: EvidenceRepository,
    private val textbook: ChapterService,
    private val claude: ClaudeService,
    private val translations: TranslationStore,
) {
    val messages = mutableStateListOf<ChatMessage>()
    var working: String? by mutableStateOf(null)
        private set
    val generative: Boolean get() = claude.enabled
    val engineLabel: String get() = if (claude.enabled) "${claude.name} · kaynaklı yanıt" else "Ücretsiz asistan · kaynak cümleleri"

    /** Sohbette son konuşulan konu; "Dozu ne kadar?" gibi konusuz sorular buna sorulmuş sayılır. */
    var context: EvidenceReport? by mutableStateOf(null)
        private set
    private var seenOpen: SearchRequest? = null
    private var job: Job? = null

    fun clear() {
        job?.cancel()
        working = null
        context = null
        messages.clear()
    }

    /** [open] sonuç ekranında açık olan rapordur; soru onu kapsıyorsa yeniden arama yapılmaz. */
    fun ask(question: String, open: EvidenceReport?) {
        val text = question.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty() || working != null) return
        val earlier = messages.filterIsInstance<ChatMessage.Question>().takeLast(4).map { it.text }
        messages += ChatMessage.Question(text)
        if (aboutSources.containsMatchIn(QueryBuilder.fold(text))) {
            messages += ChatMessage.Info(ABOUT_SOURCES)
            return
        }
        // Yeni bir arama açıldıysa sohbetin eski konusu geçersizdir.
        if (open != null && open.request != seenOpen) context = null
        seenOpen = open?.request ?: seenOpen
        working = "Soru inceleniyor"
        job = scope.launch {
            messages += try {
                if (claude.enabled) generated(text, earlier, context ?: open) else extracted(text, listOfNotNull(context, open))
            } catch (e: ServiceException) {
                ChatMessage.Problem(e.message.orEmpty())
            }
            working = null
        }
    }

    private suspend fun extracted(question: String, current: List<EvidenceReport>): ChatMessage {
        val topic = Assistant.topic(question)
        val covering = current.firstOrNull { Assistant.covers(it, topic) }
        val report = when {
            covering != null -> covering.also { context = it }
            topic == null -> return ChatMessage.Problem("Hangi hastalık veya ilaçla ilgili olduğunu anlayamadım. Adını yazarak yeniden sorun.")
            else -> search(question, topic.terms)
        }
        val (chapters, problem) = chapters(report)
        val statements = Assistant.freeAnswer(question, report, chapters)
        // Kitabın kendi alt başlıkları da çevrilir; Türkçe sabit başlıklar motora gönderilmez.
        translations.enqueue(statements.flatMap { statement -> listOfNotNull(statement.heading.takeIf { heading -> chapters.any { it.hasLead(heading) } }, statement.text) }.distinct(), urgent = true)
        val notes = buildList {
            add(scope(report, chapters))
            problem?.let(::add)
            if (topic != null && topic.ignored.isNotEmpty()) add("Sözlükte olmadığı için aramaya katılmayan: ${topic.ignored.joinToString()}")
        }
        return ChatMessage.Answer(statements, notes, report.takeIf { it.articles.isNotEmpty() })
    }

    private suspend fun generated(question: String, earlier: List<String>, current: EvidenceReport?): ChatMessage {
        val usable = current?.takeIf { it.articles.isNotEmpty() }
        val plan = claude.plan(question, earlier, usable?.terms?.display)
        val report = when {
            plan.useCurrent && usable != null -> usable.also { context = it }
            plan.query.isEmpty() -> return ChatMessage.Problem("Soruda aranabilecek bir hastalık veya ilaç bulunamadı. Adını yazarak yeniden sorun.")
            else -> search(question, TranslatedQuery(plan.query))
        }
        val (chapters, problem) = chapters(report)
        val evidence = Assistant.evidence(question, report, chapters)
        val searched = scope(report, chapters)
        if (evidence.isEmpty()) return ChatMessage.Answer(emptyList(), listOf(searched), report.takeIf { it.articles.isNotEmpty() })
        working = "${evidence.size} kaynak cümlesi okunuyor"
        val draft = claude.answer(question, earlier, evidence)
        val verified = Assistant.verify(draft.statements, evidence)
        val notes = buildList {
            add(searched)
            problem?.let(::add)
            if (draft.coverage == AssistantDraft.Coverage.PARTIAL && verified.statements.isNotEmpty()) add("Bulunan kaynaklar soruyu kısmen yanıtlıyor.")
            if (verified.rejected > 0) add("${verified.rejected} ifade, sayısı veya kaynağı doğrulanamadığı için çıkarıldı.")
        }
        return ChatMessage.Answer(verified.statements, notes, report)
    }

    /** Konunun (en çok iki terimin) ders kitabı bölümleri; servis hatası yanıtı düşürmez, notta bildirilir. */
    private suspend fun chapters(report: EvidenceReport): Pair<List<Chapter>, String?> {
        if (report.terms.raw) return emptyList<Chapter>() to null
        working = "Ders kitabı bölümü okunuyor"
        return try {
            report.terms.english.take(2).mapNotNull { textbook.find(it) } to null
        } catch (e: ServiceException) {
            emptyList<Chapter>() to "Ders kitabı bölümü alınamadı: ${e.message}"
        }
    }

    private fun Chapter.hasLead(heading: String) = sections.any { section -> section.items.any { it.lead == heading } }

    private fun scope(report: EvidenceReport, chapters: List<Chapter>) = buildString {
        append("Aranan: ${report.terms.display}. Taranan: ${report.articles.size} PubMed yayını")
        if (chapters.isNotEmpty()) append(" ve StatPearls bölümü (${chapters.joinToString { it.article.title }})")
        append('.')
    }

    private suspend fun search(question: String, terms: TranslatedQuery): EvidenceReport {
        val year = LocalDate.now().year
        var report: EvidenceReport? = null
        repository.search(SearchRequest(question, fromYear = year - YEARS, toYear = year, terms = terms)).collect { progress ->
            when (progress) {
                is SearchProgress.Working -> working = progress.message
                is SearchProgress.Ready -> {
                    working = "Kılavuz tam metinleri taranıyor"
                    report = progress.report
                }
            }
        }
        return report!!.also { context = it }
    }

    private companion object {
        const val YEARS = 10
        val aboutSources = Regex("^(?:bilgi )?kaynak(?:lar)?(?:in|iniz|lariniz)? (?:ne|neler|nedir|nelerdir|hangileri)\\b")
    }
}

private const val ABOUT_SOURCES =
    "Yanıtlar canlı taramadan gelir: PubMed'deki kılavuz, meta-analiz, sistematik derleme ve RCT'ler (son 10 yıl) ile yayıncının izin verdiği kılavuz tam metinleri. DOI'ler Crossref ile doğrulanır.\n\n" +
        "Tanım, neden, tanı ve tedavi düzeni için StatPearls ders kitabı bölümleri okunur (NCBI Bookshelf, CC BY-NC-ND 4.0). Bunlar ikincil kaynaktır; kılavuzla çelişirse kılavuzu esas alın.\n\n" +
        "Harrison, Robbins ve UpToDate taranmaz: ücretsiz resmî erişimleri yoktur. Bu yüzden onlara atıf da verilmez."

private const val PRIVACY = "Hasta kimlik bilgisi yazmayın. Doz ve tedavi kararından önce kaynağı açıp doğrulayın."

private val general = listOf(
    "Hiperkalemide ilk tedavi nedir?", "Myastenia gravis tedavisi nedir?", "Septik şokta noradrenalin ne zaman başlanır?", "Atriyal fibrilasyonda apiksaban dozu",
)
private val aboutTopic = listOf("Tedavisi nedir?", "Doz önerileri neler?", "Kontrendikasyonlar neler?", "Tanı kriterleri neler?", "Nedenleri neler?")

private val HeaderStart = Color(0xFF0F7386)
private val HeaderEnd = Color(0xFF0A4F5C)

/** Sağ alttaki düğme ve açılan sohbet penceresi. */
@Composable
fun ChatOverlay(chat: ChatController, open: EvidenceReport?, onShowSources: (EvidenceReport) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp), contentAlignment = Alignment.BottomEnd) {
        if (!expanded) {
            ExtendedFloatingActionButton(
                onClick = { expanded = true },
                icon = { Icon(painterResource(R.drawable.ic_assistant), contentDescription = "Asistana sor") },
                text = { Text("Asistana sor") },
                containerColor = HeaderStart,
                contentColor = Color.White,
            )
        } else {
            BackHandler { expanded = false }
            Surface(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().fillMaxHeight(0.92f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shadowElevation = 12.dp,
            ) {
                ChatPanel(chat, open, onClose = { expanded = false }, onShowSources = { expanded = false; onShowSources(it) })
            }
        }
    }
}

@Composable
fun ChatPanel(chat: ChatController, open: EvidenceReport?, onClose: () -> Unit, onShowSources: (EvidenceReport) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var help by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    fun send(text: String) {
        chat.ask(text, open)
        input = ""
    }
    // Yanıt gelince uzun yanıtın sonuna değil, sorunun başına gidilir.
    LaunchedEffect(chat.messages.size) {
        val question = chat.messages.indexOfLast { it is ChatMessage.Question }
        if (question >= 0) list.animateScrollToItem(question)
    }
    if (help) HelpDialog(chat.generative) { help = false }
    Column {
        Header(chat, onHelp = { help = true }, onClose)
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (chat.messages.isEmpty()) {
                item {
                    FromAssistant {
                        Text(
                            if (open == null) "Klinik sorunuzu Türkçe yazın. PubMed'deki kılavuz, meta-analiz ve RCT'lerden kaynaklı yanıt getiririm."
                            else "Açık olan arama (${open.request.text}) veya başka bir konu hakkında soru sorabilirsiniz.",
                        )
                        Muted(PRIVACY)
                    }
                }
            }
            itemsIndexed(chat.messages) { _, message ->
                when (message) {
                    is ChatMessage.Question -> FromUser(message.text)
                    is ChatMessage.Answer -> FromAssistant { AnswerContent(message, onShowSources) }
                    is ChatMessage.Info -> FromAssistant { Text(message.text) }
                    is ChatMessage.Problem -> FromAssistant { Text(message.text, color = MaterialTheme.colorScheme.error) }
                }
            }
            chat.working?.let { text ->
                item {
                    FromAssistant {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column {
                HorizontalDivider()
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (if (open == null && chat.context == null) general else aboutTopic).forEach {
                        SuggestionChip(onClick = { send(it) }, enabled = chat.working == null, label = { Text(it, maxLines = 1) }, shape = CircleShape)
                    }
                }
                HorizontalDivider()
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Mesajınızı yazın…") },
                        shape = RoundedCornerShape(14.dp),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send(input) }),
                    )
                    FilledIconButton(onClick = { send(input) }, Modifier.size(48.dp), enabled = input.isNotBlank() && chat.working == null) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder")
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(chat: ChatController, onHelp: () -> Unit, onClose: () -> Unit) = CompositionLocalProvider(LocalContentColor provides Color.White) {
    Row(
        Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(HeaderStart, HeaderEnd))).padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(Color.White.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_assistant), contentDescription = null, Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Klinik Asistan", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(chat.engineLabel, style = MaterialTheme.typography.bodySmall)
        }
        if (chat.messages.isNotEmpty()) {
            IconButton(onClick = chat::clear) { Icon(Icons.Default.Refresh, contentDescription = "Yeni sohbet") }
        }
        IconButton(onClick = onHelp, Modifier.semantics { contentDescription = "Asistan hakkında" }) {
            Box(Modifier.size(24.dp).border(2.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Text("?", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
        }
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Asistanı kapat") }
    }
}

@Composable
private fun HelpDialog(generative: Boolean, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    confirmButton = { TextButton(onClick = onClose) { Text("Tamam") } },
    title = { Text("Klinik Asistan nasıl çalışır?") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (generative) "Claude, sorunuzu yalnızca bulunan kaynak cümlelerinden yanıtlar. Kaynağı olmayan veya sayısı kaynağında bulunmayan ifade gösterilmez."
                else "Ücretsiz modda yapay zekâ metin yazmaz: soruyla ilgili kaynak cümleleri başlıklara ayrılır ve Türkçeye çevrilir. " +
                    "Ayarlar'a Claude API anahtarı girerseniz (ücretli) yanıtlar aynı kaynaklardan akıcı Türkçeyle derlenir.",
            )
            Text(ABOUT_SOURCES)
            Text("Her maddenin altındaki [1] yanıtın sonundaki Kaynaklar listesindeki numaradır; dokununca makalenin PubMed kaydı açılır.")
            Text(PRIVACY, fontWeight = FontWeight.SemiBold)
        }
    },
)

@Composable
private fun Avatar(container: Color, content: @Composable () -> Unit) = Surface(Modifier.size(32.dp), CircleShape, color = container, contentColor = Color.White) {
    Box(contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun FromUser(text: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
    Surface(Modifier.weight(1f, fill = false).padding(start = 40.dp), RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp), color = HeaderStart, contentColor = Color.White, shadowElevation = 1.dp) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
    Avatar(HeaderEnd) { Icon(Icons.Default.Person, contentDescription = null, Modifier.size(20.dp)) }
}

@Composable
private fun FromAssistant(content: @Composable ColumnScope.() -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    Avatar(HeaderStart) { Icon(painterResource(R.drawable.ic_assistant), contentDescription = null, Modifier.size(20.dp)) }
    Panel(Modifier.weight(1f), content)
}

@Composable
private fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Title(text: String) = Text(text, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

/** Numaralı başlıklar altında maddeler, varsa "Özetle", sonda numaralı kaynak listesi. */
@Composable
private fun AnswerContent(answer: ChatMessage.Answer, onShowSources: (EvidenceReport) -> Unit) {
    if (answer.statements.isEmpty()) Text(NO_DATA, fontWeight = FontWeight.SemiBold)
    val references = remember(answer) { Assistant.references(answer.statements, answer.report) }
    val numbers = remember(references) { references.withIndex().associate { (index, article) -> article.pmid to index + 1 } }
    Assistant.groups(answer.statements).forEachIndexed { index, (heading, statements) ->
        Title(if (heading == Assistant.SUMMARY) "$heading:" else "${index + 1}. ${inTurkish(heading).trimEnd('.').ifEmpty { "Bulgular" }}")
        statements.forEach { statement ->
            if (statement.verbatim) Bilingual(statement.text, MaterialTheme.typography.bodyLarge, prefix = "– ")
            else Text("– ${statement.text}", style = MaterialTheme.typography.bodyLarge)
            Citations(statement, numbers)
        }
    }
    if (references.isNotEmpty()) {
        HorizontalDivider(Modifier.padding(top = 8.dp))
        Title("Kaynaklar")
        references.forEachIndexed { index, article ->
            Text("${index + 1}. ${article.title}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Muted((listOf(article.studyType.label, article.journal, article.published) + article.notices.map { it.type.label }).filter { it.isNotBlank() }.distinct().joinToString(" · "))
            SourceLine(article)
        }
    }
    if (answer.statements.any { it.verbatim }) TranslationStatus()
    answer.notes.forEach { Muted(it) }
    if (answer.statements.any { !it.verbatim }) Muted("Yapay zekâ kaynaklardan derledi. Sayılar kaynak cümleyle karşılaştırıldı, anlam denetlenmedi.")
    answer.report?.let { report -> Link("Tüm kaynakları ve karşılaştırma tablosunu aç (${report.articles.size})") { onShowSources(report) } }
}

/** Maddenin kaynakları: "[1] KDIGO 2024" PubMed kaydını açar; yapay zekâ ifadesinde dayandığı özgün cümle de açılabilir. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Citations(statement: Statement, numbers: Map<String, Int>) {
    val openUrl = rememberLinkOpener()
    val copy = rememberCopier()
    var shown by rememberSaveable(statement.text) { mutableStateOf(false) }
    val turkish = if (statement.verbatim) inTurkish(statement.text) else statement.text
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        statement.sources.map { it.article }.distinctBy { it.pmid }.forEach { article ->
            Link("[${numbers[article.pmid]}] ${article.shortName}") { openUrl(article.pubmedUrl) }
        }
        if (!statement.verbatim) Link(if (shown) "Kaynak cümleyi gizle" else "Kaynak cümle") { shown = !shown }
        Link("Kopyala") { copy((listOf(turkish) + statement.sources.flatMap { listOf("\"${it.text}\"", it.article.reference()) }).distinct().joinToString("\n")) }
    }
    if (shown) {
        statement.sources.forEach { quote -> Text("[${numbers[quote.article.pmid]}] “${quote.text}”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
