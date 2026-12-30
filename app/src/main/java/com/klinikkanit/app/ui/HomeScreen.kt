package com.klinikkanit.app.ui

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.klinikkanit.app.data.ClaudeModel
import com.klinikkanit.app.domain.QueryBuilder
import com.klinikkanit.app.domain.SearchRequest
import com.klinikkanit.app.domain.SourceFilter
import com.klinikkanit.app.domain.Specialty

private val yearSpans = listOf(1 to "Son 1 yıl", 3 to "3 yıl", 5 to "5 yıl", 10 to "10 yıl", 20 to "20 yıl")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    request: SearchRequest,
    history: List<String>,
    settings: Settings,
    onChange: (SearchRequest) -> Unit,
    onSearch: () -> Unit,
    onClearHistory: () -> Unit,
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    if (showSettings) SettingsDialog(settings, onClose = { showSettings = false })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Klinik Kanıt") },
                actions = {
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, contentDescription = "Ayarlar") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = request.text,
                onValueChange = { onChange(request.copy(text = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Hastalık, semptom veya klinik soru") },
                placeholder = { Text("ör. hemodiyaliz hastasında hiperkalemi") },
                supportingText = {
                    val english = remember(request.text) { if (request.text.isBlank()) null else QueryBuilder.translate(request.text) }
                    Text(english?.let { "PubMed'de aranacak: ${it.display}" } ?: "Hasta kimlik bilgisi yazmayın; sorgu PubMed'e gönderilir.")
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (request.text.isNotEmpty()) {
                        IconButton(onClick = { onChange(request.copy(text = "")) }) { Icon(Icons.Default.Clear, contentDescription = "Temizle") }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                maxLines = 3,
            )

            Label("Kaynak")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SourceFilter.entries.forEach { source ->
                    val selected = source in request.sources
                    FilterChip(
                        selected = selected,
                        onClick = { onChange(request.copy(sources = if (selected) request.sources - source else request.sources + source)) },
                        label = { Text(source.label) },
                    )
                }
            }

            Label("Yayın yılı")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                yearSpans.forEach { (years, label) ->
                    FilterChip(
                        selected = request.toYear - request.fromYear == years,
                        onClick = { onChange(request.copy(fromYear = request.toYear - years)) },
                        label = { Text(label) },
                    )
                }
            }

            Label("Branş")
            SpecialtyPicker(request.specialty) { onChange(request.copy(specialty = it)) }

            Toggle("Yalnızca yüksek etkili dergiler", "NEJM, Lancet, JAMA, BMJ, Cochrane vb. (kılavuzlara uygulanmaz)", request.highImpactOnly) {
                onChange(request.copy(highImpactOnly = it))
            }
            Toggle("Yalnızca Türkiye kaynaklı", "PubMed'de dizinlenen ulusal yayınlar", request.nationalOnly) {
                onChange(request.copy(nationalOnly = it))
            }

            Button(
                onClick = onSearch,
                enabled = request.text.isNotBlank() && request.sources.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(if (request.sources.isEmpty()) "En az bir kaynak seçin" else "Tara ve özetle") }

            if (history.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label("Son aramalar", Modifier.weight(1f))
                    TextButton(onClick = onClearHistory) { Text("Sil") }
                }
                Column {
                    history.forEach { text ->
                        Text(
                            text,
                            Modifier.fillMaxWidth().clickable { onChange(request.copy(text = text)) }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }

            Label("Otomatik taranamayan kaynaklar")
            Text(
                "Bu kurumların ücretsiz resmî API'si yok. Uygulama içeriklerini okumaz ve özetlemez, yalnızca sitelerini açar.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PortalLinks(request.text)
            Disclaimer(Modifier.padding(bottom = FAB_SPACE.dp))
        }
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

@Composable
private fun SpecialtyPicker(selected: Specialty, onSelect: (Specialty) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected.label, Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Branş seç")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Specialty.entries.forEach {
                DropdownMenuItem(text = { Text(it.label) }, onClick = { onSelect(it); open = false })
            }
        }
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortalLinks(query: String) {
    val open = rememberLinkOpener()
    val english = remember(query) { if (query.isBlank()) "" else Uri.encode(QueryBuilder.translate(query).english.joinToString(" ")) }
    val portals = listOf(
        "UpToDate" to if (english.isEmpty()) "https://www.uptodate.com/" else "https://www.uptodate.com/contents/search?search=$english",
        "NICE" to if (english.isEmpty()) "https://www.nice.org.uk/guidance" else "https://www.nice.org.uk/search?q=$english",
        "KDIGO" to "https://kdigo.org/guidelines/",
        "ESC" to "https://www.escardio.org/",
        "AHA" to "https://professional.heart.org/",
        "ERC" to "https://cprguidelines.eu/",
        "IDSA" to "https://www.idsociety.org/practice-guideline/",
        "Sağlık Bakanlığı HSGM" to "https://hsgm.saglik.gov.tr/",
        "TİTCK (KÜB/KT)" to "https://www.titck.gov.tr/",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        portals.forEach { (name, url) -> OutlinedButton(onClick = { open(url) }) { Text(name) } }
    }
}

@Composable
fun Disclaimer(modifier: Modifier = Modifier) = Text(
    "Hekimler için literatür tarama aracıdır; tıbbi cihaz değildir. Cümleler kaynaktan otomatik seçilir ve makineyle çevrilir; bağlamı eksik, çevirisi hatalı olabilir. " +
        "Doz ve tedavi kararından önce özgün kaynağı ve güncel KÜB'ü açıp doğrulayın.",
    modifier,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun SettingsDialog(settings: Settings, onClose: () -> Unit) {
    var ncbi by rememberSaveable { mutableStateOf(settings.userNcbiKey) }
    var openAlex by rememberSaveable { mutableStateOf(settings.userOpenAlexKey) }
    var claude by rememberSaveable { mutableStateOf(settings.claudeKey) }
    var model by rememberSaveable { mutableStateOf(settings.claudeModel) }
    var translate by rememberSaveable { mutableStateOf(settings.translateWithClaude) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Ayarlar") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Uygulama anahtarsız çalışır: çeviri ücretsizdir ve cihazda yapılır. Girilen anahtarlar yalnızca bu cihazda saklanır.")
                KeyField(claude, { claude = it }, "Claude API anahtarı", "Asistan kaynaklardan derli toplu Türkçe yanıt yazar. Ücretlidir; soru ve kaynak cümleleri Anthropic'e gönderilir", secret = true)
                if (claude.isNotBlank()) {
                    Text("Model (1 milyon token için girdi / çıktı ücreti)", style = MaterialTheme.typography.labelLarge)
                    ClaudeModel.entries.forEach { option ->
                        FilterChip(selected = model == option, onClick = { model = option }, label = { Text("${option.label} · ${option.price}") })
                    }
                    Toggle("Çevirileri de Claude yapsın", "Daha doğru, ancak her arama ücretlendirilir", translate) { translate = it }
                }
                KeyField(ncbi, { ncbi = it }, "NCBI", "PubMed istek sınırını 3'ten 10/sn'ye çıkarır")
                KeyField(openAlex, { openAlex = it }, "OpenAlex", "Atıf sayısı ve ek geri çekme denetimi sağlar")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                settings.userNcbiKey = ncbi
                settings.userOpenAlexKey = openAlex
                settings.claudeKey = claude
                settings.claudeModel = model
                settings.translateWithClaude = translate
                onClose()
            }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

@Composable
private fun KeyField(value: String, onChange: (String) -> Unit, label: String, help: String, secret: Boolean = false) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    supportingText = { Text(help) },
    singleLine = true,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
)
