package com.klinikkanit.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.klinikkanit.app.domain.Article

/** Sağ alttaki asistan düğmesinin son satırı örtmemesi için liste sonunda bırakılan boşluk (dp). */
const val FAB_SPACE = 96

const val NO_DATA = "Bu konuda doğrulanmış güncel veri bulunamadı."

@Composable
fun rememberLinkOpener(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "Bağlantıyı açacak tarayıcı bulunamadı", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
fun rememberCopier(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { text ->
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("Kaynak", text))
            Toast.makeText(context, "Kopyalandı", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Kopyalanan metin: başlık, dergi, yıl, PMID ve DOI. */
fun Article.reference(): String = buildString {
    append(title.trimEnd('.')).append(". ")
    if (journal.isNotBlank()) append(journal).append(". ")
    if (published.isNotBlank()) append(published).append(". ")
    append("PMID: ").append(pmid)
    doi?.let { append(". DOI: ").append(it) }
}

@Composable
fun Link(text: String, onClick: () -> Unit) = Text(
    text,
    Modifier.clickable(onClick = onClick).padding(vertical = 8.dp),
    color = MaterialTheme.colorScheme.primary,
    textDecoration = TextDecoration.Underline,
    style = MaterialTheme.typography.labelLarge,
)

/** Her klinik ifadenin altında yer alan kaynak satırı: aç / kopyala. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourceLine(article: Article, location: String? = null, copyText: String? = null) {
    val open = rememberLinkOpener()
    val copy = rememberCopier()
    val turkish = copyText?.let { inTurkish(it) }?.takeIf { it != copyText }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Link("${article.shortName} · PMID ${article.pmid}") { open(article.pubmedUrl) }
        article.doiUrl?.let { Link("DOI") { open(it) } }
        Link("Kopyala") { copy(copyText?.let { listOfNotNull(turkish, "\"$it\"", article.reference()).joinToString("\n") } ?: article.reference()) }
    }
    if (location != null) {
        Text(location, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Tag(text: String, color: Color = MaterialTheme.colorScheme.secondaryContainer, content: Color = MaterialTheme.colorScheme.onSecondaryContainer) =
    Surface(color = color, contentColor = content, shape = RoundedCornerShape(6.dp)) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Tags(texts: List<String>) {
    if (texts.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        texts.forEach { Tag(it) }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Card(
    modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content) }

@Composable
fun Notice(text: String, container: Color = MaterialTheme.colorScheme.surfaceContainerHigh, content: Color = MaterialTheme.colorScheme.onSurface) =
    Surface(Modifier.fillMaxWidth(), color = container, contentColor = content, shape = RoundedCornerShape(10.dp)) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }

@Composable
fun Field(label: String, value: String) = Column {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
    Text(value, style = MaterialTheme.typography.bodyMedium)
}
