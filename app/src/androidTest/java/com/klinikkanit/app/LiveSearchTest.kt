package com.klinikkanit.app

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.klinikkanit.app.domain.DoiCheck
import com.klinikkanit.app.ui.ChatMessage
import com.klinikkanit.app.ui.MainViewModel
import com.klinikkanit.app.ui.TranslationStore
import com.klinikkanit.app.ui.texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Gerçek cihazda, gerçek PubMed/Crossref ile uçtan uca arama. İnternet gerektirir. */
@RunWith(AndroidJUnit4::class)
class LiveSearchTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun turkce_sorgu_gercek_kaynak_getirir() {
        compose.onNode(hasSetTextAction()).performTextInput("hiperkalemi")
        compose.onNodeWithText("Tara ve özetle").performScrollTo().performClick()
        val viewModel = ViewModelProvider(compose.activity)[MainViewModel::class.java]
        compose.waitUntil(timeoutMillis = 120_000) { viewModel.state.complete || viewModel.state.error != null }
        assertEquals(null, viewModel.state.error)

        val report = viewModel.state.report!!
        assertEquals(emptyList<String>(), report.warnings)
        assertTrue("makale sayısı ${report.articles.size}", report.articles.size >= 10)
        assertTrue(report.articles.count { it.doiCheck == DoiCheck.Verified } >= report.articles.size / 2)
        assertTrue(report.articles.any { it.fullText.isNotEmpty() })

        screenshot("summary")
        compose.onNodeWithText("Kaynak Karşılaştırma Tablosu").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Çapraz doğrulama").fetchSemanticsNodes().isNotEmpty() }
        screenshot("comparison")

        // Gerçek cümlelerin gerçek çevirileri günlüğe yazılır; CI bunu gösterir ve kalite okunarak denetlenir.
        val store = viewModel.translations
        compose.waitUntil(timeoutMillis = 600_000) { store.status is TranslationStore.Status.Idle || store.status is TranslationStore.Status.Failed }
        assertEquals(TranslationStore.Status.Idle, store.status)
        val texts = report.texts()
        assertEquals(emptyList<String>(), texts.filter { it !in store.results })
        texts.forEach { text ->
            val result = store.results.getValue(text)
            Log.i("CEVIRI", "EN $text\nTR ${result.text}\n!! ${result.warnings}")
        }
        val suspicious = texts.count { store.results.getValue(it).warnings.isNotEmpty() }
        Log.i("CEVIRI", "TOPLAM ${texts.size} metin, $suspicious uyarı")
        assertTrue("uyarı oranı $suspicious/${texts.size}", suspicious < texts.size / 2)
    }

    @Test fun asistan_soruyu_kaynakli_yanitlar() {
        val viewModel = ViewModelProvider(compose.activity)[MainViewModel::class.java]
        compose.onNodeWithContentDescription("Asistana sor").performClick()
        compose.onNodeWithText("Septik şokta noradrenalin ne zaman başlanır?").performScrollTo().performClick()
        compose.waitUntil(timeoutMillis = 180_000) { viewModel.chat.messages.size == 2 }
        val answer = viewModel.chat.messages.last()
        assertTrue("$answer", answer is ChatMessage.Answer)
        answer as ChatMessage.Answer
        assertTrue(answer.statements.isNotEmpty())
        assertTrue(answer.statements.all { it.sources.isNotEmpty() })
        val store = viewModel.translations
        compose.waitUntil(timeoutMillis = 300_000) { answer.statements.all { it.text in store.results } || store.status is TranslationStore.Status.Failed }
        answer.statements.forEach { Log.i("CEVIRI", "ASISTAN ${it.sources.first().article.shortName}: ${store.results[it.text]}") }
        Log.i("CEVIRI", "ASISTAN ${answer.notes}")
        screenshot("chat")
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        // AGP bu klasörü test bitince build/outputs altına çeker.
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        File(dir, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
