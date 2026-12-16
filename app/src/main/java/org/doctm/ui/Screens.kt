package org.doctm.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.doctm.BuildConfig
import org.doctm.DocApplication
import org.doctm.R
import org.doctm.data.UserSettings
import org.doctm.processing.OutputFormat

@Composable
fun ToolPage(
    title: Int,
    back: () -> Unit,
    accent: androidx.compose.ui.graphics.Color = DocColors.Lime,
    content: @Composable ColumnScope.() -> Unit,
) {
    ToolFrame(title, back, accent) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = DocStyle.gutter, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
fun ToolFrame(
    title: Int,
    back: () -> Unit,
    accent: androidx.compose.ui.graphics.Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 690.dp).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 7.dp, end = DocStyle.gutter).heightIn(min = 60.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                LabeledIcon(R.string.back, Glyph.BACK, back)
                Text(stringResource(title), Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, color = DocColors.Text)
            }
            HorizontalDivider(Modifier.padding(horizontal = DocStyle.gutter), color = accent.copy(alpha = .28f))
            content()
        }
    }
}

@Composable
fun Catalog(
    category: Category?, searchable: Boolean, favorites: Set<String>, favorite: (Tool) -> Unit,
    back: () -> Unit, open: (Tool) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFavorites by rememberSaveable { mutableStateOf(false) }
    val available = category?.let(::toolsFor) ?: Tool.entries
    val shown = available.filter {
        val prefix = stringResource(it.title)
        val detail = stringResource(it.description)
        val grouping = stringResource(it.category.title)
        (!onlyFavorites || it.name in favorites) && query.trim().split(Regex("\\s+")).all { term ->
            "$prefix $detail $grouping".contains(term, ignoreCase = true)
        }
    }
    ToolPage(if (searchable) R.string.all_tools else requireNotNull(category).title, back, category?.accent ?: DocColors.Lime) {
        if (searchable) {
            OutlinedTextField(query, { query = it.take(80) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search_tools)) }, singleLine = true)
            ScanSwitch(R.string.favorites_only, onlyFavorites, true) { onlyFavorites = it }
        }
        if (shown.isEmpty() && searchable) Text(stringResource(R.string.no_tools))
        for (tool in shown) {
            val title = stringResource(tool.title)
            val selected = tool.name in favorites
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(DocStyle.radius)).background(DocColors.Surface)) {
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open(tool) }.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(title, color = category?.accent ?: tool.category.accent,
                        style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(tool.description), color = DocColors.Muted)
                }
                val label = stringResource(if (selected) R.string.favorite_remove_tool else R.string.favorite_add_tool, title)
                TextButton({ favorite(tool) }, Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp)
                    .semantics { contentDescription = label }) {
                    Text(stringResource(if (selected) R.string.favorite_remove else R.string.favorite_add))
                }
            }
        }
    }
}

@Composable
fun Settings(app: DocApplication, settings: UserSettings, back: () -> Unit, navigate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf<String?>(null) }
    var quality by rememberSaveable { mutableStateOf<Float?>(null) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    fun change(action: suspend () -> Unit) {
        scope.launch {
            message = try {
                action()
                R.string.preference_saved
            } catch (_: IOException) {
                R.string.preference_error
            }
        }
    }

    ToolPage(R.string.settings, back) {
        OutlinedTextField(name ?: settings.displayName, { name = it.take(40) }, Modifier.fillMaxWidth(),
            singleLine = true, label = { Text(stringResource(R.string.display_name)) })
        OutlinedButton(onClick = { change { app.preferences.setName(name ?: settings.displayName) } },
            modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.save_name))
        }
        FormatSelection(settings.format) { choice -> change { app.preferences.setFormat(choice) } }
        val displayedQuality = quality ?: settings.quality.toFloat()
        val qualityLabel = stringResource(R.string.default_quality, displayedQuality.toInt())
        Text(qualityLabel)
        Slider(
            value = displayedQuality, onValueChange = { quality = it }, valueRange = 1f..100f,
            onValueChangeFinished = { change { app.preferences.setQuality(displayedQuality.toInt()) } },
            modifier = Modifier.semantics { contentDescription = qualityLabel },
        )
        ScanSwitch(R.string.haptics, settings.haptics, true) { enabled ->
            change { app.preferences.setHaptics(enabled) }
        }
        OutlinedButton(onClick = {
            scope.launch {
                val cleaned = withContext(Dispatchers.IO) { app.sessions.clearInactive() }
                message = if (cleaned) R.string.cache_cleared else R.string.cache_error
            }
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.clear_cache)) }
        message?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        HorizontalDivider(color = DocColors.Elevated)
        for ((label, route) in listOf(R.string.privacy to "privacy", R.string.licenses to "licenses", R.string.about to "about")) {
            TextButton(onClick = { navigate(route) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(label)) }
        }
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), color = DocColors.Muted, fontFamily = CodeFont)
    }
}

@Composable
fun Information(title: Int, body: Int?, back: () -> Unit) {
    ToolPage(title, back) {
        if (body != null) {
            Text(stringResource(body), style = MaterialTheme.typography.bodyLarge)
        } else {
            val context = LocalContext.current
            var selected by rememberSaveable { mutableStateOf<String?>(null) }
            var page by rememberSaveable(selected) { mutableStateOf(0) }
            val licenses = listOf(
                "Tesseract4Android · Tesseract · tessdata_fast" to "tesseract_android",
                "OCR native dependency notices" to "ocr_native_notices",
                "Noto Sans · Noto Sans Devanagari" to "noto_ocr",
                "OpenCV" to "opencv",
                context.getString(R.string.opencv_native_licenses) to "opencv_android_notices",
                "PDFBox-Android" to "pdfbox_android_license",
                "commonmark-java" to "commonmark",
                "PDFBox notices" to "pdfbox_android_notice",
                "Bouncy Castle" to "bouncy_castle",
                "Space Grotesk" to "space_grotesk",
                "Manrope" to "manrope",
                "JetBrains Mono" to "jetbrains_mono",
                "AndroidX · Kotlin · kotlinx.coroutines · Gradle" to "apache_2",
            )
            licenses.forEach { (name, asset) ->
                val expansion = stringResource(if (selected == asset) R.string.section_expanded else R.string.section_collapsed)
                OutlinedButton(onClick = { selected = if (selected == asset) null else asset },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = expansion }) { Text(name) }
                if (selected == asset) {
                    val license by produceState<List<String>?>(null, asset) {
                        value = withContext(Dispatchers.IO) {
                            try {
                                context.assets.open("licenses/$asset.txt").bufferedReader().use { reader ->
                                    reader.lineSequence().chunked(100).map { it.joinToString("\n") }.toList()
                                }
                            } catch (_: IOException) {
                                listOf(context.getString(R.string.license_error))
                            }
                        }
                    }
                    val pages = license
                    if (pages == null) {
                        Text(stringResource(R.string.loading_license))
                    } else if (pages.isNotEmpty()) {
                        val active = page.coerceIn(pages.indices)
                        if (pages.size > 1) {
                            TechnicalText(stringResource(R.string.page_position, active + 1, pages.size))
                            ActionRow {
                                OutlinedButton({ page = active - 1 }, Modifier.heightIn(min = 48.dp), enabled = active > 0) {
                                    Text(stringResource(R.string.previous))
                                }
                                OutlinedButton({ page = active + 1 }, Modifier.heightIn(min = 48.dp), enabled = active < pages.lastIndex) {
                                    Text(stringResource(R.string.next))
                                }
                            }
                        }
                        Text(pages[active], style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
