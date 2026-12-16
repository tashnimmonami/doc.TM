package org.doctm.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.doctm.R
import org.doctm.data.PickImage
import org.doctm.data.SaveDocument
import org.doctm.processing.AdvancedOperation
import org.doctm.processing.CropInsets
import org.doctm.processing.PDF_SIGNATURE_ASPECT
import org.doctm.processing.PdfEditRequest
import org.doctm.processing.PdfPoint
import org.doctm.processing.Pixels

@Composable
internal fun AdvancedPdfScreen(model: AdvancedPdfViewModel, back: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val source = state.source
    val output = state.output
    val busy = state.job != null
    var leave by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable(source?.file?.name, source?.file?.parentFile?.name) { mutableStateOf(0) }
    var seeOriginal by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(PickImage()) { it?.let(model::pick) }
    val save = rememberLauncherForActivityResult(SaveDocument("application/pdf")) { it?.let(model::save) }
    fun close() {
        if (state.job == Operation.SAVE) return
        if (source == null && !busy) back() else leave = true
    }
    BackHandler(onBack = ::close)
    CompositionLocalProvider(LocalContentColor provides DocColors.Text) {
        ToolPage(R.string.advanced_pdf, ::close, Tool.PDF_ADVANCED.category.accent) {
            if (source == null) Text(stringResource(R.string.advanced_pdf_desc), color = DocColors.Muted)
            if (!busy && output == null) {
                OutlinedButton({
                    try { pick.launch(arrayOf("application/pdf")) }
                    catch (_: ActivityNotFoundException) { model.message(R.string.picker_error) }
                }, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (source == null) R.string.pdf_select else R.string.pdf_replace))
                }
            }
            if (source != null) {
                if (source.info.signed) Text(stringResource(R.string.advanced_signed_warning), color = DocColors.Pink)
                if (source.info.locked) Text(stringResource(R.string.advanced_locked), color = DocColors.Muted)
                val count = source.info.pages.size
                if (count > 0) {
                    TechnicalText(stringResource(R.string.page_position, page + 1, count))
                    if (output == null) source.info.pages[page].let {
                        TechnicalText(stringResource(R.string.pdf_precise_points,
                            it.displayWidth * it.userUnit, it.displayHeight * it.userUnit))
                    }
                    ActionRow {
                        OutlinedButton({ page-- }, Modifier.heightIn(min = 48.dp), enabled = !busy && page > 0) {
                            Text(stringResource(R.string.previous))
                        }
                        OutlinedButton({ page++ }, Modifier.heightIn(min = 48.dp), enabled = !busy && page + 1 < count) {
                            Text(stringResource(R.string.next))
                        }
                    }
                }
                if (output != null) {
                    if (state.protected) Text(stringResource(R.string.advanced_protected), color = DocColors.Muted)
                    val shown = if (seeOriginal && !source.info.locked) source.file else output
                    if (!busy && (!state.protected || seeOriginal) && !(seeOriginal && source.info.locked)) {
                        AdvancedPreview(model, shown, page, null) {}
                    }
                    TechnicalText(byteLabel(output.length()))
                    ActionRow {
                        Button({
                            try { save.launch(output.name) }
                            catch (_: ActivityNotFoundException) { model.message(R.string.picker_error) }
                        }, Modifier.heightIn(min = 48.dp), enabled = !busy) { Text(stringResource(R.string.save)) }
                        if (!source.info.locked) OutlinedButton({ seeOriginal = !seeOriginal }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                            Text(stringResource(if (seeOriginal) R.string.show_after else R.string.show_before))
                        }
                        TextButton({ seeOriginal = false; model.editAgain() }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                            Text(stringResource(R.string.try_again))
                        }
                    }
                } else {
                    key(source.file) {
                        AdvancedControls(model, source, page, busy) { request, password ->
                            seeOriginal = false
                            model.export(request, password)
                        }
                    }
                }
            }
            if (busy) {
                val progress = state.progress
                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    LinearProgressIndicator({ progress.done.toFloat() / progress.total }, Modifier.fillMaxWidth())
                    TechnicalText(stringResource(R.string.pages_processed, progress.done, progress.total))
                }
                if (state.job != Operation.SAVE) TextButton(model::cancel, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            }
            if (source != null && !busy) TextButton({ leave = true }, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.discard))
            }
            state.message?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
    if (leave) AlertDialog(
        onDismissRequest = { leave = false },
        title = { Text(stringResource(R.string.discard_question)) },
        text = { Text(stringResource(R.string.discard_help)) },
        confirmButton = { TextButton(back, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.discard)) } },
        dismissButton = { TextButton({ leave = false }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun AdvancedControls(
    model: AdvancedPdfViewModel, source: PrivacyPdfSource, page: Int, busy: Boolean,
    export: (PdfEditRequest, String) -> Unit,
) {
    var operation by rememberSaveable { mutableStateOf(if (source.info.locked) AdvancedOperation.REMOVE_PASSWORD else AdvancedOperation.NOTE) }
    var menu by remember { mutableStateOf(false) }
    var metadata by rememberSaveable { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var accept by rememberSaveable { mutableStateOf(false) }
    var allPages by rememberSaveable { mutableStateOf(false) }
    var position by remember(page) { mutableStateOf(PdfPoint(.5f, .5f)) }
    val edits = remember { mutableStateListOf<Pair<String, String>>() }
    val strokes = remember { mutableStateListOf<List<PdfPoint>>() }
    var left by rememberSaveable { mutableStateOf("0") }
    var top by rememberSaveable { mutableStateOf("0") }
    var right by rememberSaveable { mutableStateOf("0") }
    var bottom by rememberSaveable { mutableStateOf("0") }
    var width by rememberSaveable { mutableStateOf("595") }
    var height by rememberSaveable { mutableStateOf("842") }
    val place = operation == AdvancedOperation.NOTE || operation == AdvancedOperation.SIGNATURE
    if (busy) return
    if (!source.info.locked) {
        AdvancedPreview(model, source.file, page, position.takeIf { place }) { position = it }
        if (place) {
            Text(stringResource(R.string.advanced_place), color = DocColors.Muted)
            ActionRow {
                OutlinedButton({ position = PdfPoint(.15f, .15f) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.advanced_top_left)) }
                OutlinedButton({ position = PdfPoint(.5f, .5f) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.advanced_center)) }
                OutlinedButton({ position = PdfPoint(.8f, .8f) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.advanced_bottom_right)) }
            }
        }
        OutlinedButton({ metadata = !metadata }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.advanced_metadata)) }
        if (metadata) {
            if (source.info.metadata.isEmpty() && source.info.xmp == null) Text(stringResource(R.string.advanced_no_metadata))
            for ((name, value) in source.info.metadata) TechnicalText(stringResource(R.string.advanced_metadata_pair, name, value))
            source.info.xmp?.let {
                Text(stringResource(R.string.advanced_xmp))
                TechnicalText(it)
            }
        }
        Box {
            OutlinedButton({ menu = true }, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.advanced_choose, stringResource(operation.label)))
            }
            DropdownMenu(menu, { menu = false }) {
                for (item in AdvancedOperation.entries.filterNot { it == AdvancedOperation.REMOVE_PASSWORD }) {
                    DropdownMenuItem({ Text(stringResource(item.label)) }, {
                        operation = item
                        password = ""
                        confirm = ""
                        menu = false
                    }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
    when (operation) {
        AdvancedOperation.NOTE, AdvancedOperation.WATERMARK ->
            OutlinedTextField(text, { text = it.take(1000) }, label = { Text(stringResource(operation.label)) },
                modifier = Modifier.fillMaxWidth(), maxLines = 4)
        AdvancedOperation.SIGNATURE -> {
            Text(stringResource(R.string.advanced_signature_help), color = DocColors.Muted)
            SignaturePad(strokes, { strokes.add(it) }, { stroke -> strokes[strokes.lastIndex] = stroke })
            TextButton({ strokes.clear() }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.advanced_clear_signature)) }
        }
        AdvancedOperation.FILL -> {
            if (source.info.fields.isEmpty()) Text(stringResource(R.string.advanced_form_error))
            for (field in source.info.fields) key(field.name) {
                val update: (String) -> Unit = { value ->
                    edits.removeAll { it.first == field.name }
                    if (value != field.value) edits.add(field.name to value)
                }
                val current = edits.firstOrNull { it.first == field.name }?.second ?: field.value
                if (field.choices.isEmpty()) {
                    OutlinedTextField(current, { update(it.take(2000)) }, Modifier.fillMaxWidth(), label = { Text(field.name) })
                } else {
                    var choosing by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton({ choosing = true }, Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.advanced_metadata_pair, field.name, current))
                        }
                        DropdownMenu(choosing, { choosing = false }) {
                            field.choices.forEach { choice ->
                                DropdownMenuItem({ Text(choice) }, { update(choice); choosing = false },
                                    modifier = Modifier.heightIn(min = 48.dp))
                            }
                        }
                    }
                }
            }
        }
        AdvancedOperation.CROP -> {
            Text(stringResource(R.string.advanced_crop_help), color = DocColors.Muted)
            NumberField(left, { left = it }, R.string.crop_left)
            NumberField(top, { top = it }, R.string.crop_top)
            NumberField(right, { right = it }, R.string.crop_right)
            NumberField(bottom, { bottom = it }, R.string.crop_bottom)
        }
        AdvancedOperation.RESIZE -> {
            Text(stringResource(R.string.advanced_resize_help), color = DocColors.Muted)
            NumberField(width, { width = it }, R.string.advanced_width)
            NumberField(height, { height = it }, R.string.advanced_height)
        }
        AdvancedOperation.PROTECT, AdvancedOperation.REMOVE_PASSWORD -> {
            Text(stringResource(if (operation == AdvancedOperation.PROTECT) R.string.advanced_protect_help else R.string.advanced_remove_help),
                color = DocColors.Muted)
            AdvancedPassword(password, { password = it }, R.string.advanced_password)
            if (operation == AdvancedOperation.PROTECT) AdvancedPassword(confirm, { confirm = it }, R.string.advanced_confirm_password)
        }
        AdvancedOperation.FLATTEN_FORM -> Text(stringResource(R.string.advanced_flatten_form_help))
        AdvancedOperation.FLATTEN_PAGES -> Text(stringResource(R.string.advanced_flatten_pages_help))
        AdvancedOperation.STRIP_METADATA -> Text(stringResource(R.string.advanced_strip_help))
        AdvancedOperation.NUMBER -> Text(stringResource(R.string.advanced_number_help))
    }
    val supportsAll = operation in setOf(AdvancedOperation.WATERMARK, AdvancedOperation.CROP, AdvancedOperation.RESIZE)
    if (supportsAll) {
        ScanSwitch(R.string.advanced_all_pages, allPages, true) { allPages = it }
    }
    val needsConsent = source.info.signed || source.info.locked
    if (needsConsent) ScanSwitch(R.string.advanced_signed_accept, accept, true) { accept = it }
    Button({
        if (operation == AdvancedOperation.PROTECT && password != confirm) {
            model.message(R.string.advanced_password_mismatch)
        } else {
            val submitted = password
            password = ""
            confirm = ""
            export(PdfEditRequest(operation, page, supportsAll && allPages, position, text, strokes.toList(), edits.toMap(),
                CropInsets(left.toIntOrNull() ?: -1, top.toIntOrNull() ?: -1,
                    right.toIntOrNull() ?: -1, bottom.toIntOrNull() ?: -1),
                Pixels(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0), accept), submitted)
        }
    }, Modifier.heightIn(min = 48.dp), enabled = !needsConsent || accept) { Text(stringResource(R.string.advanced_make_copy)) }
}

@Composable
private fun AdvancedPassword(value: String, update: (String) -> Unit, label: Int) {
    OutlinedTextField(value, { update(it.take(128)) }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text(stringResource(label)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
}

@Composable
private fun AdvancedPreview(model: AdvancedPdfViewModel, file: java.io.File, index: Int, marker: PdfPoint?, select: (PdfPoint) -> Unit) {
    val preview by produceState<Bitmap?>(null, file, index) {
        value = null
        value = model.preview(file, index)
    }
    val bitmap = preview
    val selected by rememberUpdatedState(select)
    if (bitmap == null) {
        Text(stringResource(R.string.pdf_preview_pending), color = DocColors.Muted)
    } else {
        Box(Modifier.fillMaxWidth().height(225.dp)) {
            Image(remember(bitmap) { bitmap.asImageBitmap() }, stringResource(R.string.pdf_page_preview),
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (marker != null) Canvas(Modifier.fillMaxSize().pointerInput(bitmap) {
                detectTapGestures { tap ->
                    val scale = minOf(size.width.toFloat() / bitmap.width, size.height.toFloat() / bitmap.height)
                    val w = bitmap.width * scale
                    val h = bitmap.height * scale
                    val x = (tap.x - (size.width - w) / 2) / w
                    val y = (tap.y - (size.height - h) / 2) / h
                    val point = PdfPoint(x, y)
                    if (point.valid) selected(point)
                }
            }) {
                val scale = minOf(size.width / bitmap.width, size.height / bitmap.height)
                val w = bitmap.width * scale
                val h = bitmap.height * scale
                val point = Offset((size.width - w) / 2 + w * marker.x, (size.height - h) / 2 + h * marker.y)
                drawCircle(DocColors.Pink, 8.dp.toPx(), point, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

@Composable
private fun SignaturePad(strokes: List<List<PdfPoint>>, add: (List<PdfPoint>) -> Unit, replace: (List<PdfPoint>) -> Unit) {
    val label = stringResource(R.string.advanced_signature_pad)
    val currentAdd by rememberUpdatedState(add)
    val currentReplace by rememberUpdatedState(replace)
    Canvas(Modifier.fillMaxWidth().aspectRatio(PDF_SIGNATURE_ASPECT).background(DocColors.Surface)
        .semantics { contentDescription = label }.pointerInput(Unit) {
            var active = emptyList<PdfPoint>()
            fun point(offset: Offset) = PdfPoint((offset.x / size.width).coerceIn(0f, 1f), (offset.y / size.height).coerceIn(0f, 1f))
            detectDragGestures(onDragStart = { active = listOf(point(it)); currentAdd(active) }) { change, _ ->
                change.consume()
                if (active.size < 1500) {
                    active = active + point(change.position)
                    currentReplace(active)
                }
            }
        }) {
        for (stroke in strokes) {
            for ((a, b) in stroke.zipWithNext()) drawLine(DocColors.Text,
                Offset(a.x * size.width, a.y * size.height), Offset(b.x * size.width, b.y * size.height), 2.dp.toPx())
        }
    }
}

private val AdvancedOperation.label: Int get() = when (this) {
    AdvancedOperation.NOTE -> R.string.advanced_note
    AdvancedOperation.WATERMARK -> R.string.advanced_watermark
    AdvancedOperation.NUMBER -> R.string.advanced_number
    AdvancedOperation.SIGNATURE -> R.string.advanced_signature
    AdvancedOperation.FILL -> R.string.advanced_fill
    AdvancedOperation.FLATTEN_FORM -> R.string.advanced_flatten_form
    AdvancedOperation.FLATTEN_PAGES -> R.string.advanced_flatten_pages
    AdvancedOperation.CROP -> R.string.crop
    AdvancedOperation.RESIZE -> R.string.advanced_resize
    AdvancedOperation.STRIP_METADATA -> R.string.advanced_strip
    AdvancedOperation.PROTECT -> R.string.advanced_protect
    AdvancedOperation.REMOVE_PASSWORD -> R.string.advanced_remove
}
