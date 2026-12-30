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
import com.klinikkanit.app.data.CrossrefService
import com.klinikkanit.app.data.EvidenceRepository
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
class Settings(context: Context) : ApiKeys {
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
    private val repository: EvidenceRepository = ServiceClient.okHttp().let { http ->
        EvidenceRepository(PubMedService(http, settings), CrossrefService(http), OpenAlexService(http, settings))
    }

    private val currentYear = LocalDate.now().year
    var request by mutableStateOf(SearchRequest(text = "", fromYear = currentYear - 5, toYear = currentYear))
    var state by mutableStateOf(SearchState())
        private set
    var history by mutableStateOf(settings.history)
        private set

    private var job: Job? = null

    fun search() {
        val current = request.copy(text = request.text.replace(Regex("\\s+"), " ").trim())
        if (current.text.isEmpty() || current.sources.isEmpty()) return
        request = current
        remember(current.text)
        job?.cancel()
        state = SearchState(working = "Hazırlanıyor")
        job = viewModelScope.launch {
            try {
                repository.search(current).collect { progress ->
                    state = when (progress) {
                        is SearchProgress.Working -> SearchState(working = progress.message)
                        is SearchProgress.Ready -> SearchState(report = progress.report, complete = progress.complete)
                    }
                }
            } catch (e: ServiceException) {
                state = SearchState(error = e.message)
            }
        }
    }

    fun closeResults() {
        job?.cancel()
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
