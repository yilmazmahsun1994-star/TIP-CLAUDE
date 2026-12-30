package com.klinikkanit.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.klinikkanit.app.R
import com.klinikkanit.app.data.AssistantDraft
import com.klinikkanit.app.data.ClaudeService
import com.klinikkanit.app.data.EvidenceRepository
import com.klinikkanit.app.data.SearchProgress
import com.klinikkanit.app.data.ServiceException
import com.klinikkanit.app.domain.Assistant
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.Statement
import com.klinikkanit.app.domain.TranslatedQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate

sealed interface ChatMessage {
    data class Question(val text: String) : ChatMessage
    data class Answer(val statements: List<Statement>, val notes: List<String>, val report: EvidenceReport?) : ChatMessage
    data class Problem(val text: String) : ChatMessage
}

/**
 * Soru → (gerekirse) PubMed araması → kaynaklı yanıt. Claude anahtarı varsa yanıt kaynaklardan derlenir ve
 * [Assistant.verify] ile denetlenir; yoksa ilgili kaynak cümleleri çevrilerek gösterilir.
 */
class ChatController(
    private val scope: CoroutineScope,
    private val repository: EvidenceRepository,
    private val claude: ClaudeService,
    private val translations: TranslationStore,
) {
    val messages = mutableStateListOf<ChatMessage>()
    var working: String? by mutableStateOf(null)
        private set
    val engineLabel: String get() = if (claude.enabled) "${claude.name} · yalnızca bulunan kaynaklardan" else "Yapay zekâsız: kaynak cümlelerini getirir"

    private var context: EvidenceReport? = null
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
        working = "Soru inceleniyor"
        job = scope.launch {
            messages += try {
                if (claude.enabled) generated(text, earlier, open ?: context) else extracted(text, open ?: context)
            } catch (e: ServiceException) {
                ChatMessage.Problem(e.message.orEmpty())
            }
            working = null
        }
    }

    private suspend fun extracted(question: String, current: EvidenceReport?): ChatMessage {
        val topic = Assistant.topic(question)
        val report = when {
            current != null && Assistant.covers(current, topic) -> current
            topic == null -> return ChatMessage.Problem("Hangi hastalık veya ilaçla ilgili olduğunu anlayamadım. Adını yazarak yeniden sorun.")
            else -> search(question, topic.terms)
        }
        val statements = Assistant.extractive(question, report)
        translations.enqueue(statements.map { it.text }, urgent = true)
        val notes = buildList {
            add("Aranan: ${report.terms.display}")
            if (topic != null && topic.ignored.isNotEmpty()) add("Sözlükte olmadığı için aramaya katılmayan: ${topic.ignored.joinToString()}")
        }
        return ChatMessage.Answer(statements, notes, report.takeIf { it.articles.isNotEmpty() })
    }

    private suspend fun generated(question: String, earlier: List<String>, current: EvidenceReport?): ChatMessage {
        val usable = current?.takeIf { it.articles.isNotEmpty() }
        val plan = claude.plan(question, earlier, usable?.terms?.display)
        val report = when {
            plan.useCurrent && usable != null -> usable
            plan.query.isEmpty() -> return ChatMessage.Problem("Soruda aranabilecek bir hastalık veya ilaç bulunamadı. Adını yazarak yeniden sorun.")
            else -> search(question, TranslatedQuery(plan.query))
        }
        val evidence = Assistant.evidence(question, report)
        val searched = "Aranan: ${report.terms.display}"
        if (evidence.isEmpty()) return ChatMessage.Answer(emptyList(), listOf(searched), report.takeIf { it.articles.isNotEmpty() })
        working = "${evidence.size} kaynak cümlesi okunuyor"
        val draft = claude.answer(question, earlier, evidence)
        val verified = Assistant.verify(draft.statements, evidence)
        val notes = buildList {
            add(searched)
            if (draft.coverage == AssistantDraft.Coverage.PARTIAL && verified.statements.isNotEmpty()) add("Bulunan kaynaklar soruyu kısmen yanıtlıyor.")
            if (verified.rejected > 0) add("${verified.rejected} ifade, sayısı veya kaynağı doğrulanamadığı için çıkarıldı.")
        }
        return ChatMessage.Answer(verified.statements, notes, report)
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
    }
}

private val general = listOf("Hiperkalemide ilk tedavi nedir?", "Septik şokta noradrenalin ne zaman başlanır?", "Atriyal fibrilasyonda apiksaban dozu")
private val aboutReport = listOf("Doz önerileri neler?", "Kontrendikasyonlar neler?", "Tanı kriterleri neler?")

/** Sağ alttaki düğme ve açılan sohbet penceresi. */
@Composable
fun ChatOverlay(chat: ChatController, open: EvidenceReport?, onShowSources: (EvidenceReport) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp), contentAlignment = Alignment.BottomEnd) {
        if (!expanded) {
            ExtendedFloatingActionButton(
                onClick = { expanded = true },
                icon = { Icon(painterResource(R.drawable.ic_chat), contentDescription = "Asistana sor") },
                text = { Text("Asistana sor") },
            )
        } else {
            BackHandler { expanded = false }
            Surface(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().fillMaxHeight(0.86f),
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 3.dp,
                shadowElevation = 12.dp,
            ) {
                ChatPanel(chat, open, onClose = { expanded = false }, onShowSources = { expanded = false; onShowSources(it) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatPanel(chat: ChatController, open: EvidenceReport?, onClose: () -> Unit, onShowSources: (EvidenceReport) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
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
    Column {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text("Klinik Asistan", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(chat.engineLabel, style = MaterialTheme.typography.bodySmall)
            }
            if (chat.messages.isNotEmpty()) {
                IconButton(onClick = chat::clear) { Icon(Icons.Default.Refresh, contentDescription = "Yeni sohbet") }
            }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Asistanı kapat") }
        }
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (chat.messages.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (open == null) "Klinik sorunuzu Türkçe yazın. PubMed'deki kılavuz, meta-analiz ve RCT'lerden kaynaklı yanıt getiririm."
                            else "Açık olan arama (${open.request.text}) veya başka bir konu hakkında soru sorabilirsiniz.",
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (if (open == null) general else aboutReport).forEach { SuggestionChip(onClick = { send(it) }, label = { Text(it) }) }
                        }
                        Text(
                            "Hasta kimlik bilgisi yazmayın. Yanıtlar doz ve tedavi kararından önce kaynaktan doğrulanmalıdır.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            itemsIndexed(chat.messages) { _, message ->
                when (message) {
                    is ChatMessage.Question -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)) {
                            Text(message.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                    }
                    is ChatMessage.Answer -> AnswerCard(message, onShowSources)
                    is ChatMessage.Problem -> Notice(message.text, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                }
            }
            chat.working?.let { text ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        HorizontalDivider()
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Sorunuzu yazın") },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send(input) }),
            )
            IconButton(onClick = { send(input) }, enabled = input.isNotBlank() && chat.working == null) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder")
            }
        }
    }
}

@Composable
private fun AnswerCard(answer: ChatMessage.Answer, onShowSources: (EvidenceReport) -> Unit) = Panel {
    if (answer.statements.isEmpty()) Text(NO_DATA, fontWeight = FontWeight.SemiBold)
    answer.statements.forEachIndexed { index, statement ->
        if (index > 0) HorizontalDivider()
        if (statement.verbatim) {
            Bilingual(statement.text, MaterialTheme.typography.bodyLarge)
        } else {
            Text(statement.text, style = MaterialTheme.typography.bodyLarge)
        }
        statement.sources.forEach { quote ->
            SourceLine(quote.article, copyText = quote.text)
            if (!statement.verbatim) SourceSentence(quote.text)
        }
    }
    if (answer.statements.any { it.verbatim }) TranslationStatus()
    answer.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (answer.statements.any { !it.verbatim }) {
        Text(
            "Yapay zekâ kaynaklardan derledi. Sayılar kaynak cümleyle karşılaştırıldı, anlam denetlenmedi.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    answer.report?.let { report -> Link("Tüm kaynakları ve karşılaştırma tablosunu aç (${report.articles.size})") { onShowSources(report) } }
}

/** Yapay zekâ ifadesinin dayandığı özgün cümle, tek dokunuşla. */
@Composable
private fun SourceSentence(text: String) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    Link(if (open) "Kaynak cümleyi gizle" else "Kaynak cümleyi göster") { open = !open }
    if (open) Text("“$text”", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
