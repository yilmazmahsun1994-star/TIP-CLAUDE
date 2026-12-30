package com.klinikkanit.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import com.klinikkanit.app.ui.AppTheme
import com.klinikkanit.app.ui.ChatOverlay
import com.klinikkanit.app.ui.HomeScreen
import com.klinikkanit.app.ui.LocalTranslation
import com.klinikkanit.app.ui.MainViewModel
import com.klinikkanit.app.ui.ResultsScreen
import com.klinikkanit.app.ui.TranslationView

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalTranslation provides TranslationView(viewModel.translations, viewModel.turkish)) {
                    if (viewModel.state.showResults) {
                        BackHandler(onBack = viewModel::closeResults)
                        ResultsScreen(viewModel.request, viewModel.state, onBack = viewModel::closeResults, onRetry = viewModel::search, onToggleLanguage = viewModel::toggleLanguage)
                    } else {
                        HomeScreen(
                            request = viewModel.request,
                            history = viewModel.history,
                            settings = viewModel.settings,
                            onChange = { viewModel.request = it },
                            onSearch = viewModel::search,
                            onClearHistory = viewModel::clearHistory,
                        )
                    }
                    ChatOverlay(viewModel.chat, open = viewModel.state.report, onShowSources = viewModel::show)
                }
            }
        }
    }
}
