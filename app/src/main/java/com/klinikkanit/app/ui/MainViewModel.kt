package com.klinikkanit.app.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.klinikkanit.app.BuildConfig
import com.klinikkanit.app.data.ApiKeys
import com.klinikkanit.app.data.ClaudeAccess
import com.klinikkanit.app.data.ClaudeModel
import com.klinikkanit.app.data.ChapterService
import com.klinikkanit.app.data.ClaudeService
import com.klinikkanit.app.data.CrossrefService
import com.klinikkanit.app.data.EvidenceRepository
import com.klinikkanit.app.data.OnDeviceTranslation
import com.klinikkanit.app.data.OpenAlexService
import com.klinikkanit.app.data.PubMedService
import com.klinikkanit.app.data.SearchProgress
import com.klinikkanit.app.data.ServiceClient
import com.klinikkanit.app.data.ServiceException
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.SearchRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Uygulamaya özel tercihler. Cihazda girilen anahtar, derlemede gömülenin önüne geçer. */
class Settings(context: Context) : ApiKeys, ClaudeAccess {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var userNcbiKey: String
        get() = prefs.getString("ncbi", "").orEmpty()
        set(value) = prefs.edit { putString("ncbi", value.trim()) }
    var userOpenAlexKey: String
        get() = prefs.getString("openalex", "").orEmpty()
        set(value) = prefs.edit { putString("openalex", value.trim()) }
    var history: List<String>
        get() = prefs.getString("history", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(value) = prefs.edit { putString("history", value.joinToString("\n")) }

    override var claudeKey: String
        get() = prefs.getString("claude", "").orEmpty()
        set(value) = prefs.edit { putString("claude", value.trim()) }
    override var claudeModel: ClaudeModel
        get() = ClaudeModel.entries.firstOrNull { it.name == prefs.getString("claude_model", null) } ?: ClaudeModel.OPUS
        set(value) = prefs.edit { putString("claude_model", value.name) }

    /** Kapalıyken çeviriler ücretsiz ve cihazda yapılır; açıkken Claude hesabından ücretlendirilir. */
    var translateWithClaude: Boolean
        get() = prefs.getBoolean("claude_translate", false)
        set(value) = prefs.edit { putBoolean("claude_translate", value) }
    var showTurkish: Boolean
        get() = prefs.getBoolean("turkish", true)
        set(value) = prefs.edit { putBoolean("turkish", value) }

    override val ncbi: String get() = userNcbiKey.ifBlank { BuildConfig.NCBI_API_KEY }
    override val openAlex: String get() = userOpenAlexKey.ifBlank { BuildConfig.OPENALEX_API_KEY }
}

data class SearchState(
    val working: String? = null,
    val report: EvidenceReport? = null,
    val complete: Boolean = false,
    val error: String? = null,
) {
    val showResults: Boolean get() = working != null || report != null || error != null
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val settings = Settings(application)
    private val http = ServiceClient.okHttp()
    private val repository = EvidenceRepository(PubMedService(http, settings), CrossrefService(http), OpenAlexService(http, settings))
    private val claude = ClaudeService(http, settings)
    private val onDevice = OnDeviceTranslation()

    val translations = TranslationStore(viewModelScope) { if (settings.translateWithClaude && claude.enabled) claude else onDevice }
    val chat = ChatController(viewModelScope, repository, ChapterService(http), claude, translations)

    private val currentYear = LocalDate.now().year
    var request by mutableStateOf(SearchRequest(text = "", fromYear = currentYear - 5, toYear = currentYear))
    var state by mutableStateOf(SearchState())
        private set
    var history by mutableStateOf(settings.history)
        private set

    var turkish by mutableStateOf(settings.showTurkish)
        private set

    private var job: Job? = null

    fun toggleLanguage() {
        turkish = !turkish
        settings.showTurkish = turkish
        if (turkish) state.report?.let { translations.enqueue(it.texts()) }
    }

    /** Asistanın bulduğu kaynakları sonuç ekranında açar. */
    fun show(report: EvidenceReport) {
        job?.cancel()
        request = report.request
        state = SearchState(report = report, complete = true)
        if (turkish) translations.enqueue(report.texts())
    }

    fun search() {
        val current = request.copy(text = request.text.replace(Regex("\\s+"), " ").trim(), terms = null)
        if (current.text.isEmpty() || current.sources.isEmpty()) return
        request = current
        remember(current.text)
        job?.cancel()
        translations.clearQueue()
        state = SearchState(working = "Hazırlanıyor")
        job = viewModelScope.launch {
            try {
                repository.search(current).collect { progress ->
                    state = when (progress) {
                        is SearchProgress.Working -> SearchState(working = progress.message)
                        is SearchProgress.Ready -> {
                            if (turkish) translations.enqueue(progress.report.texts())
                            SearchState(report = progress.report, complete = progress.complete)
                        }
                    }
                }
            } catch (e: ServiceException) {
                state = SearchState(error = e.message)
            }
        }
    }

    fun closeResults() {
        job?.cancel()
        translations.clearQueue()
        state = SearchState()
    }

    fun clearHistory() {
        settings.history = emptyList()
        history = emptyList()
    }

    private fun remember(text: String) {
        history = (listOf(text) + history.filterNot { it.equals(text, ignoreCase = true) }).take(8)
        settings.history = history
    }
}
