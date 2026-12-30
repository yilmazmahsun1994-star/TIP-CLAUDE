package com.klinikkanit.app

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.klinikkanit.app.domain.Article
import com.klinikkanit.app.domain.ClinicalSummary
import com.klinikkanit.app.domain.CrossChecker
import com.klinikkanit.app.domain.DoiCheck
import com.klinikkanit.app.domain.EvidenceReport
import com.klinikkanit.app.domain.FactsExtractor
import com.klinikkanit.app.domain.QueryBuilder
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.SourceFilter
import com.klinikkanit.app.domain.TextSection
import com.klinikkanit.app.ui.AppTheme
import com.klinikkanit.app.ui.HomeScreen
import com.klinikkanit.app.ui.NO_DATA
import com.klinikkanit.app.ui.ResultsScreen
import com.klinikkanit.app.ui.SearchState
import com.klinikkanit.app.ui.Settings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Ekranları yapay veriyle çizer; görüntüler build/screenshots altına yazılır. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h860dp-xhdpi")
class ScreenTest {
    @get:Rule val compose = createComposeRule()

    private val request = SearchRequest("hiperkalemi", fromYear = 2021, toYear = 2026)

    private fun report(articles: List<Article>): EvidenceReport {
        val terms = QueryBuilder.translate(request.text)
        return EvidenceReport(
            request, terms, articles, articles.associate { it.pmid to FactsExtractor.extract(it) },
            ClinicalSummary.build(articles, terms, 2026), CrossChecker.check(articles),
            mapOf(SourceFilter.GUIDELINE to 1, SourceFilter.RCT to 3), emptyList(),
        )
    }

    private val sample = report(
        listOf(
            Article(
                pmid = "T1", doi = "10.9999/t1", title = "KDIGO sample guideline (yapay test verisi)", journal = "Test J", year = 2024,
                published = "2024-Mar", recordRevised = "2024-05-01", publicationTypes = listOf("Practice Guideline"), doiCheck = DoiCheck.Verified,
                abstract = listOf(TextSection(null, "We recommend intravenous calcium gluconate 1 g for severe hyperkalemia (1B). Hyperkalemia is diagnosed by laboratory testing.")),
            ),
        ) + (2..4).map {
            Article(
                pmid = "T$it", title = "Sample trial $it of dapagliflozin (yapay test verisi)", journal = "Test J", year = 2023, published = "2023",
                publicationTypes = listOf("Randomized Controlled Trial"), authors = listOf("author$it x"),
                abstract = listOf(TextSection("RESULTS", "We randomly assigned 4${it}00 participants. Dapagliflozin reduced mortality (hazard ratio, 0.7$it; 95% CI, 0.60 to 0.90; P=0.00$it).")),
            )
        },
    )

    private fun show(dark: Boolean = false, content: @Composable () -> Unit) = compose.setContent { AppTheme(dark) { content() } }

    private fun capture(name: String) {
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `ana ekran`() {
        show { HomeScreen(request, listOf("septik şok", "akut böbrek hasarı"), Settings(ApplicationProvider.getApplicationContext()), {}, {}, {}) }
        compose.onNodeWithText("Tara ve özetle").assertIsDisplayed()
        compose.onNodeWithText("PubMed'de aranacak: hyperkalemia").assertIsDisplayed()
        capture("home")
    }

    @Test fun `ozet ve karsilastirma karanlik mod`() {
        show(dark = true) { ResultsScreen(request, SearchState(report = sample, complete = true), {}, {}) }
        compose.onNodeWithText("KDIGO sample guideline (yapay test verisi)").assertIsDisplayed()
        capture("summary_dark")
        compose.onNodeWithText("Kaynak Karşılaştırma Tablosu").performClick()
        compose.onNodeWithText("Mutabakat · 3 bağımsız kaynak").assertIsDisplayed()
        capture("comparison_dark")
    }

    @Test fun `kaynaklar sekmesi`() {
        show { ResultsScreen(request, SearchState(report = sample, complete = true), {}, {}) }
        compose.onNodeWithText("Kaynaklar (4)").performClick()
        compose.onNodeWithText("✓ Crossref ile doğrulandı", substring = true).assertIsDisplayed()
        capture("sources")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("P=0.004"))
    }

    @Test fun `sonuc yoksa acik uyari`() {
        show { ResultsScreen(request, SearchState(report = report(emptyList()), complete = true), {}, {}) }
        compose.onNodeWithText(NO_DATA).assertIsDisplayed()
        capture("empty")
    }
}
