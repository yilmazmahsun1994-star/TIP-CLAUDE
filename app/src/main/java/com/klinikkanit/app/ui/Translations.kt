package com.klinikkanit.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.klinikkanit.app.data.ServiceException
import com.klinikkanit.app.data.TranslationEngine
import com.klinikkanit.app.domain.Agreement
import com.klinikkanit.app.domain.DoseExtractor
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.StudyType
import com.klinikkanit.app.domain.Translated
import com.klinikkanit.app.domain.TranslationCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Raporda ekrana gelen İngilizce metinler, görünme sırasıyla. */
fun EvidenceReport.texts(): List<String> = buildList {
    articles.filter { it.studyType == StudyType.GUIDELINE && !it.isRetracted }.sortedByDescending { it.year ?: 0 }.mapTo(this) { it.title }
    sections.values.flatten().mapTo(this) { it.quote.text }
    crossChecks.filter { it.agreement != Agreement.SINGLE }.forEach { check -> check.claims.mapTo(this) { it.quote.text } }
    articles.forEach { article ->
        add(article.title)
        val facts = facts.getValue(article.pmid)
        facts.findings.mapTo(this) { it.text }
        addAll(listOfNotNull(facts.sampleSize, facts.includedStudies))
    }
    crossChecks.filter { it.agreement == Agreement.SINGLE }.take(SINGLE_SHOWN).forEach { check -> check.claims.mapTo(this) { it.quote.text } }
}.distinct()

/** Çevirileri sırayla yapar ve hazır oldukça ekrana verir. Yalnızca ana iş parçacığından kullanılır. */
class TranslationStore(private val scope: CoroutineScope, private val engine: () -> TranslationEngine) {
    sealed interface Status {
        data object Idle : Status
        data object Preparing : Status
        data class Working(val left: Int) : Status
        data class Failed(val message: String) : Status
    }

    val results = mutableStateMapOf<String, Translated>()
    var status: Status by mutableStateOf(Status.Idle)
        private set
    var engineName by mutableStateOf("")
        private set

    private val queue = LinkedHashSet<String>()
    private var batch = emptyList<String>()
    private var job: Job? = null

    fun enqueue(texts: List<String>, urgent: Boolean = false) {
        val new = texts.filter { it !in results && it !in batch }
        if (new.isEmpty()) return
        val rest = if (urgent) queue.toList().also { queue.clear() } else emptyList()
        queue += new
        queue += rest
        start()
    }

    fun clearQueue() = queue.clear()

    fun start() {
        if (job?.isActive == true || queue.isEmpty()) return
        job = scope.launch {
            try {
                status = Status.Preparing
                val engine = engine()
                engineName = engine.name
                engine.prepare()
                while (queue.isNotEmpty()) {
                    status = Status.Working(queue.size)
                    batch = queue.take(engine.batchSize)
                    queue -= batch.toSet()
                    val translated = engine.translate(batch)
                    results += withContext(Dispatchers.Default) { batch.zip(translated) { source, text -> source to check(source, text, engine.rough) } }
                    batch = emptyList()
                }
                status = Status.Idle
            } catch (e: ServiceException) {
                queue += batch
                batch = emptyList()
                status = Status.Failed(e.message.orEmpty())
            }
        }
    }

    private fun check(source: String, translated: String?, rough: Boolean): Translated =
        if (translated == null) {
            Translated(source, listOf("bu cümle çevrilemedi"))
        } else {
            Translated(translated, TranslationCheck.warnings(source, translated), showSource = rough && (DoseExtractor.containsDose(source) || TranslationCheck.comparesNumbers(source)))
        }
}

data class TranslationView(val store: TranslationStore?, val turkish: Boolean)

/** Çeviri verilmemişse (önizleme) metinler özgün dilinde çizilir. */
val LocalTranslation = staticCompositionLocalOf { TranslationView(null, false) }

/** Tek satırlık yerler (tablo, örneklem) için: çeviri hazırsa ve denetimden geçtiyse Türkçe, değilse özgün metin. */
@Composable
fun inTurkish(text: String): String {
    val view = LocalTranslation.current
    if (!view.turkish) return text
    return view.store?.results?.get(text)?.takeIf { it.warnings.isEmpty() }?.text ?: text
}

/** Türkçe çeviri ve tek dokunuşla özgün cümle. Çeviri denetimden kalırsa özgün cümle kendiliğinden açılır. */
@Composable
fun Bilingual(text: String, style: TextStyle, prefix: String = "") {
    val view = LocalTranslation.current
    val result = view.store?.results?.get(text)
    if (!view.turkish || view.store == null) return Text(prefix + text, style = style)
    if (result == null) {
        Text(prefix + text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (view.store.status !is TranslationStore.Status.Failed) {
            LaunchedEffect(text) { view.store.enqueue(listOf(text), urgent = true) } // ekranda görünen öne geçer
            Small("Çevriliyor…")
        }
        return
    }
    val suspicious = result.warnings.isNotEmpty()
    var open by rememberSaveable(text) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (result.text != text) Text(prefix + result.text, style = style)
        if (suspicious) {
            Text(
                "⚠ Çeviri denetimi: ${result.warnings.joinToString("; ")}. Özgün metni esas alın.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (open || suspicious || result.showSource) {
            Text(text, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!suspicious && !result.showSource && result.text != text) Link(if (open) "Özgün metni gizle" else "Özgün metin") { open = !open }
    }
}

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Çevirinin durumu, motoru ve hata halinde yeniden deneme. */
@Composable
fun TranslationStatus(modifier: Modifier = Modifier) {
    val view = LocalTranslation.current
    val store = view.store ?: return
    if (!view.turkish) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (val status = store.status) {
            TranslationStore.Status.Idle -> if (store.engineName.isNotEmpty()) {
                Small("${store.engineName} ile otomatik çevrildi. Karardan önce özgün metne bakın.")
            }
            TranslationStore.Status.Preparing -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Small("Türkçe çeviri hazırlanıyor. İlk kullanımda dil modeli (yaklaşık 30 MB) iner.")
            }
            is TranslationStore.Status.Working -> Small("${store.engineName} ile çevriliyor: ${status.left} metin kaldı")
            is TranslationStore.Status.Failed -> {
                Notice("${status.message} Metinler özgün dilinde gösteriliyor.", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = store::start) { Text("Çeviriyi yeniden dene") }
            }
        }
    }
}
