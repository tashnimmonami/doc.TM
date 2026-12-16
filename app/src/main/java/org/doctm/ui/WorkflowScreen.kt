package org.doctm.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import java.io.File
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.doctm.R
import org.doctm.data.exportShareIntent
import org.doctm.data.PickImages
import org.doctm.data.SaveDocument
import org.doctm.processing.OcrLanguage
import org.doctm.processing.OutputFormat
import org.doctm.processing.Workflow
import org.doctm.processing.WorkflowKind

@Composable
internal fun WorkflowScreen(tool: Tool, model: WorkflowViewModel, back: () -> Unit, scan: () -> Unit) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val presets by model.presets.collectAsStateWithLifecycle(initialValue = emptyList())
    val configurable = tool == Tool.WORKFLOWS
    val initialKind = when (tool) {
        Tool.TEXT_PDF -> WorkflowKind.TEXT
        Tool.MARKDOWN_PDF -> WorkflowKind.MARKDOWN
        Tool.IMAGE_BATCH -> WorkflowKind.IMAGE
        else -> WorkflowKind.PDF_BATCH
    }
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var searchable by rememberSaveable { mutableStateOf(false) }
    var strip by rememberSaveable { mutableStateOf(false) }
    var compress by rememberSaveable { mutableStateOf(configurable) }
    var lossy by rememberSaveable { mutableStateOf(false) }
    var language by rememberSaveable { mutableStateOf(OcrLanguage.ENGLISH) }
    var format by rememberSaveable { mutableStateOf(OutputFormat.JPEG) }
    var width by rememberSaveable { mutableStateOf("") }
    var height by rememberSaveable { mutableStateOf("") }
    var maximum by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var showPresets by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf<File?>(null) }
    val busy = state.job != null
    val mime = if (kind.imageInput) format.mime else "application/pdf"

    fun select(recipe: Workflow) {
        if (recipe.kind != kind) model.reset(clearInputs = true)
        preview = null
        kind = recipe.kind
        searchable = recipe.searchable
        strip = recipe.strip
        compress = recipe.compress
        lossy = recipe.lossy
        language = recipe.language
        format = recipe.format
        width = recipe.width?.toString().orEmpty()
        height = recipe.height?.toString().orEmpty()
        maximum = recipe.maximum?.toString().orEmpty()
    }

    fun recipe() = Workflow(kind, searchable, strip, compress, lossy, language, format,
        width.toIntOrNull(), height.toIntOrNull(), maximum.toLongOrNull().takeIf { !kind.pdfInput || compress })

    val picker = rememberLauncherForActivityResult(PickImages()) {
        if (it.isNotEmpty()) preview = null
        model.pick(it, kind)
    }
    val saveResult: (Uri?) -> Unit = { uri ->
        val file = model.pendingSave
        model.pendingSave = null
        if (uri != null && file != null) model.save(file, uri)
    }
    val saver = rememberLauncherForActivityResult(remember(mime) { SaveDocument(mime) }, saveResult)
    val zipSaver = rememberLauncherForActivityResult(SaveDocument("application/zip"), saveResult)
    fun share(file: File, contentType: String) {
        try {
            context.startActivity(Intent.createChooser(exportShareIntent(context, file, contentType), null))
        } catch (_: RuntimeException) {
            model.message(R.string.share_error)
        }
    }

    val close = {
        if (state.job != Operation.SAVE) {
            model.cancel()
            back()
        }
    }
    BackHandler(onBack = close)
    ToolPage(tool.title, close, tool.category.accent) {
        Text(stringResource(tool.description), color = DocColors.Muted)
        val output = state.output
        if (output != null) {
            for ((index, file) in output.files.withIndex()) {
                TechnicalText(stringResource(R.string.workflow_result_size, index + 1, byteLabel(file.length())))
                ActionRow {
                    WorkflowButton(R.string.workflow_preview, !busy) { preview = file.takeUnless { it == preview } }
                    WorkflowButton(R.string.save, !busy) {
                        model.pendingSave = file
                        try { saver.launch(file.name) }
                        catch (_: ActivityNotFoundException) { model.message(R.string.picker_error) }
                    }
                    WorkflowButton(R.string.share, !busy) { share(file, mime) }
                }
                if (preview == file && !busy) WorkflowFilePreview(model, file, kind, result = true)
            }
            output.archive?.let { archive ->
                Button(onClick = {
                    model.pendingSave = archive
                    try { zipSaver.launch(archive.name) }
                    catch (_: ActivityNotFoundException) { model.message(R.string.picker_error) }
                }, modifier = Modifier.heightIn(min = 48.dp), enabled = !busy) {
                    Text(stringResource(R.string.save_batch))
                }
                WorkflowButton(R.string.workflow_share_zip, !busy) { share(archive, "application/zip") }
            }
            WorkflowButton(R.string.try_again, !busy) { preview = null; model.reset() }
            WorkflowButton(R.string.discard, !busy) { preview = null; model.reset(clearInputs = true) }
        } else if (!busy) {
            if (configurable) {
                WorkflowButton(R.string.workflow_scan, action = scan)
                ActionRow {
                    for (option in listOf(WorkflowKind.PDF_BATCH, WorkflowKind.COMBINE, WorkflowKind.PHOTO, WorkflowKind.SIGNATURE)) {
                        val action = { select(defaultWorkflow(option)); name = "" }
                        if (option == kind) {
                            Button(action, Modifier.heightIn(min = 48.dp)) { Text(stringResource(option.label)) }
                        } else WorkflowButton(option.label, action = action)
                    }
                }
                WorkflowButton(R.string.workflow_presets) { showPresets = !showPresets }
                if (showPresets) {
                    if (presets.isEmpty()) Text(stringResource(R.string.workflow_no_presets), color = DocColors.Muted)
                    for (preset in presets) {
                        ActionRow {
                            OutlinedButton({ select(preset.recipe); name = preset.name; showPresets = false },
                                Modifier.heightIn(min = 48.dp)) { Text(preset.name) }
                            TextButton({ model.deletePreset(preset.name) }, Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.remove_requirement, preset.name))
                            }
                        }
                    }
                }
            }
            when {
                kind.pdfInput -> {
                    if (kind == WorkflowKind.COMBINE) Text(stringResource(R.string.workflow_combine_help), color = DocColors.Muted)
                    ScanSwitch(R.string.workflow_searchable, searchable, true) {
                        searchable = it
                        if (it) lossy = false
                    }
                    if (searchable) WorkflowLanguages(language) { language = it }
                    ScanSwitch(R.string.advanced_strip, strip, true) { strip = it }
                    ScanSwitch(R.string.workflow_compress, compress, true) {
                        compress = it
                        if (!it) lossy = false
                    }
                    if (compress) {
                        if (!searchable) ScanSwitch(R.string.workflow_allow_lossy, lossy, true) { lossy = it }
                        NumberField(maximum, { maximum = it }, R.string.workflow_maximum)
                    }
                    Text(stringResource(R.string.workflow_pdf_limits), color = DocColors.Muted)
                }
                kind.imageInput -> {
                    if (kind == WorkflowKind.IMAGE) Text(stringResource(R.string.workflow_image_limits), color = DocColors.Muted)
                    else Text(stringResource(R.string.workflow_image_preset_help), color = DocColors.Muted)
                    ActionRow {
                        for ((option, label) in listOf(OutputFormat.JPEG to R.string.jpg, OutputFormat.PNG to R.string.png,
                            OutputFormat.WEBP to R.string.webp)) {
                            if (format == option) Button({ format = option }, Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(label))
                            } else WorkflowButton(label) { format = option }
                        }
                    }
                    if (kind != WorkflowKind.IMAGE) {
                        NumberField(width, { width = it }, R.string.workflow_width)
                        NumberField(height, { height = it }, R.string.workflow_height)
                        NumberField(maximum, { maximum = it }, R.string.workflow_maximum)
                    }
                }
                else -> Text(stringResource(if (kind == WorkflowKind.TEXT) R.string.workflow_text_limits
                    else R.string.workflow_markdown_limits), color = DocColors.Muted)
            }

            if (configurable) {
                OutlinedTextField(name, { name = it.take(48) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.workflow_name)) })
                WorkflowButton(R.string.workflow_save_preset) { model.storePreset(name, recipe()) }
            }
            WorkflowButton(if (state.inputs.isEmpty()) R.string.workflow_select else R.string.workflow_replace) {
                try { picker.launch(kind.mimeTypes) }
                catch (_: ActivityNotFoundException) { model.message(R.string.picker_error) }
            }
            for ((index, input) in state.inputs.withIndex()) {
                val label = input.label.ifBlank { stringResource(R.string.workflow_input_number, index + 1) }
                TechnicalText(label)
                ActionRow {
                    WorkflowButton(R.string.workflow_preview) { preview = input.file.takeUnless { it == preview } }
                    if (kind == WorkflowKind.COMBINE) {
                        WorkflowButton(R.string.workflow_earlier, index > 0) { model.move(index, -1) }
                        WorkflowButton(R.string.workflow_later, index < state.inputs.lastIndex) { model.move(index, 1) }
                    }
                }
                if (preview == input.file) WorkflowFilePreview(model, input.file, kind, result = false)
            }
            Button({ preview = null; model.process(recipe()) }, Modifier.heightIn(min = 48.dp), enabled = state.inputs.isNotEmpty()) {
                Text(stringResource(R.string.workflow_run))
            }
        }

        if (busy) {
            val progress = state.progress
            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                LinearProgressIndicator({ progress.first.toFloat() / progress.second }, Modifier.fillMaxWidth())
                TechnicalText(stringResource(R.string.workflow_progress, progress.first, progress.second))
            }
            if (state.job != Operation.SAVE) WorkflowButton(R.string.cancel, action = model::cancel)
        }
        state.message?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

@Composable
private fun WorkflowFilePreview(model: WorkflowViewModel, file: File, kind: WorkflowKind, result: Boolean) {
    var preview by remember(file) { mutableStateOf<WorkflowPreview?>(null) }
    var loaded by remember(file) { mutableStateOf(false) }
    LaunchedEffect(file, kind, result) {
        preview = model.preview(file, kind, result)
        loaded = true
    }
    when (val content = preview) {
        is WorkflowPreview.Picture -> Image(remember(content) { content.bitmap.asImageBitmap() },
            stringResource(R.string.workflow_preview), Modifier.fillMaxWidth().heightIn(max = 360.dp),
            contentScale = ContentScale.Fit)
        is WorkflowPreview.Excerpt -> TechnicalText(content.text)
        null -> Text(stringResource(if (loaded) R.string.workflow_preview_unavailable else R.string.scan_preview_pending))
    }
}

@Composable
private fun WorkflowButton(label: Int, enabled: Boolean = true, action: () -> Unit) {
    OutlinedButton(action, Modifier.heightIn(min = 48.dp), enabled = enabled) { Text(stringResource(label)) }
}

@Composable
internal fun WorkflowLanguages(language: OcrLanguage, select: (OcrLanguage) -> Unit) {
    Text(stringResource(R.string.ocr_language))
    ActionRow {
        for ((option, label) in listOf(OcrLanguage.ENGLISH to R.string.ocr_english, OcrLanguage.HINDI to R.string.ocr_hindi,
            OcrLanguage.ENGLISH_HINDI to R.string.ocr_bilingual)) {
            if (option == language) Button({ select(option) }, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(label))
            } else WorkflowButton(label) { select(option) }
        }
    }
}

private val WorkflowKind.label: Int
    get() = when (this) {
        WorkflowKind.COMBINE -> R.string.workflow_combine
        WorkflowKind.PDF_BATCH -> R.string.workflow_pdf_batch
        WorkflowKind.PHOTO -> R.string.workflow_photo
        WorkflowKind.SIGNATURE -> R.string.workflow_signature
        else -> error("Workflow type has a dedicated screen")
    }

private fun defaultWorkflow(kind: WorkflowKind) = when (kind) {
    WorkflowKind.PHOTO -> Workflow(kind, width = 450, height = 600)
    WorkflowKind.SIGNATURE -> Workflow(kind, width = 450, height = 150, format = OutputFormat.PNG)
    WorkflowKind.PDF_BATCH -> Workflow(kind, compress = true)
    else -> Workflow(kind)
}
