package org.doctm.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import org.doctm.R
import org.doctm.data.FormRequirement
import org.doctm.data.PickImage
import org.doctm.data.PickImages
import org.doctm.data.SaveDocument
import org.doctm.processing.OutputFormat
import org.doctm.processing.PDF_MAX_EXPORTS
import org.doctm.processing.PDF_MAX_FILES
import org.doctm.processing.PDF_MAX_FILE_BYTES
import org.doctm.processing.PDF_MAX_PAGES
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfCompressionMethod
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.SizeTarget

@Composable
fun PdfScreen(tool: Tool, model: PdfViewModel, back: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val edit = tool == Tool.PDF_EDIT
    val convert = tool == Tool.PDF_IMAGES
    val compress = tool == Tool.PDF_COMPRESS
    val busy = state.job != null
    val accent = tool.category.accent
    val context = LocalContext.current
    val active = state.pages.firstOrNull { it.id == state.active }
    val activeIndex = state.pages.indexOf(active)
    val list = rememberLazyListState()
    var leave by rememberSaveable { mutableStateOf(false) }
    var remove by rememberSaveable { mutableStateOf<Long?>(null) }
    var split by rememberSaveable { mutableStateOf(false) }
    var partSize by rememberSaveable { mutableStateOf("1") }
    var pendingName by rememberSaveable { mutableStateOf<String?>(null) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    var format by rememberSaveable { mutableStateOf(OutputFormat.PNG) }
    var side by rememberSaveable { mutableStateOf(1600) }
    var activeResult by rememberSaveable { mutableStateOf<String?>(null) }
    var openPreview by rememberSaveable { mutableStateOf(false) }
    var before by rememberSaveable { mutableStateOf(false) }
    var minimum by rememberSaveable { mutableStateOf("") }
    var maximum by rememberSaveable { mutableStateOf("") }
    var sizeUnit by rememberSaveable { mutableStateOf(SizeUnit.KB) }
    var allowLossy by rememberSaveable { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf<Int?>(null) }
    fun requirement() = FormRequirement("", OutputFormat.PDF,
        parseSizeTarget(minimum, maximum, sizeUnit.multiplier).also { it.validate(PDF_MAX_FILE_BYTES) },
        allowLossy = allowLossy, existingPdf = true)
    fun applyRequirement(value: FormRequirement) {
        minimum = value.size.minimum?.toString().orEmpty()
        maximum = value.size.maximum?.toString().orEmpty()
        sizeUnit = SizeUnit.BYTE
        allowLossy = value.allowLossy
        message = null
        notice = null
    }

    val pickOne = rememberLauncherForActivityResult(PickImage()) { uri ->
        if (uri != null) model.add(listOf(uri), replace = true)
    }
    val pickMany = rememberLauncherForActivityResult(PickImages()) { model.add(it) }
    val onSave: (Uri?) -> Unit = { uri ->
        val name = pendingName
        pendingName = null
        if (uri != null && name != null) model.save(uri, name)
    }
    val singleMime = if (convert) format.mime else "application/pdf"
    val saveFile = rememberLauncherForActivityResult(remember(singleMime) { SaveDocument(singleMime) }, onSave)
    val saveZip = rememberLauncherForActivityResult(SaveDocument("application/zip"), onSave)

    fun pick() {
        message = null
        try {
            val mime = arrayOf("application/pdf")
            if (edit) pickMany.launch(mime) else pickOne.launch(mime)
        } catch (_: ActivityNotFoundException) {
            message = R.string.picker_error
        }
    }

    fun save(result: PdfResult) {
        message = null
        pendingName = result.file.name
        try {
            if (result.mime == "application/zip") saveZip.launch(result.file.name) else saveFile.launch(result.file.name)
        } catch (_: ActivityNotFoundException) {
            message = R.string.picker_error
            pendingName = null
        }
    }

    fun share(result: PdfResult) {
        message = null
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", result.file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = result.mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, null))
        } catch (_: ActivityNotFoundException) {
            message = R.string.share_error
        } catch (_: IllegalArgumentException) {
            message = R.string.share_error
        }
    }

    fun close() {
        if (state.job == Operation.SAVE) return
        if (active != null || busy) leave = true else back()
    }

    BackHandler { close() }
    ToolFrame(tool.title, ::close, accent) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = DocStyle.gutter, vertical = 16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.results.isEmpty()) {
                        Text(stringResource(tool.description), color = DocColors.Muted)
                        Button(::pick, enabled = !busy && (!edit || state.documents < PDF_MAX_FILES)) {
                            Text(stringResource(when {
                                state.pages.isEmpty() && edit -> R.string.pdf_select_many
                                state.pages.isEmpty() -> R.string.pdf_select
                                edit -> R.string.pdf_add
                                else -> R.string.pdf_replace
                            }))
                        }
                        if (active != null) {
                            val bitmap by produceState<Bitmap?>(null, active.source) {
                                value = null
                                value = model.preview(active.source)
                            }
                            PdfPreview(bitmap, R.string.pdf_page_preview)
                            TechnicalText(stringResource(R.string.page_position, activeIndex + 1, state.pages.size) +
                                " · " + byteLabel(state.bytes))
                            ActionRow {
                                OutlinedButton({ openPreview = true }, enabled = bitmap != null) {
                                    Text(stringResource(R.string.pdf_enlarge))
                                }
                                OutlinedButton({ model.focus(state.pages[activeIndex - 1].id) },
                                    enabled = activeIndex > 0) { Text(stringResource(R.string.previous)) }
                                OutlinedButton({ model.focus(state.pages[activeIndex + 1].id) },
                                    enabled = activeIndex < state.pages.lastIndex) { Text(stringResource(R.string.next)) }
                            }
                            if (compress && !busy) {
                                ActionRow {
                                    OutlinedButton({
                                        applyRequirement(FormRequirement("", OutputFormat.PDF, SizeTarget(maximum = 500_000)))
                                    }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.form_pdf_500)) }
                                    OutlinedButton({
                                        applyRequirement(FormRequirement("", OutputFormat.PDF, SizeTarget(maximum = 2_000_000)))
                                    }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.form_pdf_2mb)) }
                                }
                                SizeFields(minimum, { minimum = it }, maximum, { maximum = it }, sizeUnit) { sizeUnit = it }
                                Text(stringResource(R.string.pdf_lossless_help), color = DocColors.Muted)
                                FilterChip(allowLossy, { allowLossy = !allowLossy },
                                    { Text(stringResource(R.string.pdf_allow_lossy)) }, modifier = Modifier.heightIn(min = 48.dp))
                                if (allowLossy) Text(stringResource(R.string.pdf_lossy_help), color = DocColors.Muted)
                                SavedRequirements(pdf = true, current = ::requirement, apply = ::applyRequirement, report = {
                                    if (it == R.string.requirement_saved) notice = it else message = it
                                })
                                Button({
                                    before = false
                                    message = null
                                    notice = null
                                    try {
                                        val request = requirement()
                                        model.compress(request.size, request.allowLossy)
                                    } catch (problem: ProcessingFailure) {
                                        message = failureLabel(problem.reason)
                                    }
                                }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.pdf_compress)) }
                            }
                            if (edit) {
                                ActionRow {
                                    TextButton({ model.move(active.id, activeIndex - 1) },
                                        enabled = !busy && activeIndex > 0) { Text(stringResource(R.string.move_earlier)) }
                                    TextButton({ model.move(active.id, activeIndex + 1) },
                                        enabled = !busy && activeIndex < state.pages.lastIndex) { Text(stringResource(R.string.move_later)) }
                                    TextButton({ model.rotate(active.id) }, enabled = !busy) { Text(stringResource(R.string.pdf_rotate)) }
                                    TextButton({ model.duplicate(active.id) }, enabled = !busy && state.pages.size < PDF_MAX_PAGES) {
                                        Text(stringResource(R.string.pdf_duplicate))
                                    }
                                    TextButton({ remove = active.id }, enabled = !busy && state.pages.size > 1) {
                                        Text(stringResource(R.string.remove_page))
                                    }
                                }
                                Text(stringResource(R.string.pdf_drag_help), style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(R.string.pdf_edit_limitations), color = DocColors.Muted,
                                    style = MaterialTheme.typography.bodySmall)
                                ActionRow {
                                    Button({ model.exportPdf(extract = false) }, enabled = !busy) {
                                        Text(stringResource(R.string.pdf_export))
                                    }
                                    OutlinedButton({ model.exportPdf(extract = true) }, enabled = !busy && state.selected.isNotEmpty()) {
                                        Text(stringResource(R.string.pdf_extract))
                                    }
                                    OutlinedButton({ split = true }, enabled = !busy && state.pages.size > 1) {
                                        Text(stringResource(R.string.pdf_split))
                                    }
                                }
                            }
                            if (convert) {
                                FormatSelection(format) { if (!busy) format = it }
                                Text(stringResource(R.string.pdf_image_size))
                                ActionRow {
                                    listOf(800, 1600, 2400).forEach { pixels ->
                                        FilterChip(side == pixels, { side = pixels }, enabled = !busy,
                                            label = { Text(stringResource(R.string.pdf_pixels, pixels)) })
                                    }
                                }
                                Button({ model.exportImages(format, side) }, enabled = !busy) {
                                    Text(stringResource(if (state.selected.isEmpty()) R.string.pdf_convert_all else R.string.pdf_convert_selected))
                                }
                            }
                            if ((edit || convert) && state.selected.isNotEmpty()) {
                                ActionRow {
                                    Text(stringResource(R.string.pdf_selected, state.selected.size))
                                    TextButton(model::clearSelection, enabled = !busy) { Text(stringResource(R.string.pdf_clear_selection)) }
                                }
                            }
                        }
                    } else {
                        Text(stringResource(R.string.result), style = MaterialTheme.typography.titleLarge)
                        val shown = state.results.firstOrNull { it.file.name == activeResult } ?: state.results.first()
                        val comparisonPage = if (compress && active != null) {
                            if (before) active.source else PdfPageSource(shown.file, activeIndex)
                        } else null
                        val bitmap by produceState<Bitmap?>(null, shown, comparisonPage) {
                            value = null
                            value = when {
                                comparisonPage != null -> model.preview(comparisonPage)
                                shown.pages != null -> model.preview(PdfPageSource(shown.file, 0))
                                else -> model.imagePreview(shown.file)
                            }
                        }
                        PdfPreview(bitmap, if (compress && before) R.string.source_preview else R.string.result_preview)
                        if (compress && active != null) {
                            TechnicalText(stringResource(R.string.page_position, activeIndex + 1, state.pages.size))
                            TechnicalText(stringResource(R.string.pdf_precise_points, active.info.displayWidth * active.info.userUnit,
                                active.info.displayHeight * active.info.userUnit))
                            ActionRow {
                                OutlinedButton({ before = !before }, Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(if (before) R.string.show_after else R.string.show_before))
                                }
                                OutlinedButton({ model.focus(state.pages[activeIndex - 1].id) },
                                    Modifier.heightIn(min = 48.dp), enabled = activeIndex > 0) { Text(stringResource(R.string.previous)) }
                                OutlinedButton({ model.focus(state.pages[activeIndex + 1].id) },
                                    Modifier.heightIn(min = 48.dp), enabled = activeIndex < state.pages.lastIndex) { Text(stringResource(R.string.next)) }
                            }
                            SizeComparison(state.bytes, shown.bytes)
                            shown.compression?.let { method ->
                                Text(stringResource(when (method) {
                                    PdfCompressionMethod.ORIGINAL -> R.string.pdf_original_result
                                    PdfCompressionMethod.LOSSLESS -> R.string.pdf_lossless_result
                                    PdfCompressionMethod.LOSSY -> R.string.pdf_lossy_result
                                }), color = DocColors.Muted)
                            }
                        }
                        OutlinedButton({ openPreview = true }, enabled = bitmap != null) {
                            Text(stringResource(R.string.pdf_enlarge))
                        }
                        state.archive?.let { archive ->
                            TechnicalText(byteLabel(archive.bytes))
                            ActionRow {
                                Button({ save(archive) }, enabled = !busy) { Text(stringResource(R.string.save_batch)) }
                                OutlinedButton({ share(archive) }, enabled = !busy) { Text(stringResource(R.string.share_batch)) }
                            }
                        }
                        TextButton({
                            activeResult = null
                            model.editAgain()
                        }, enabled = !busy) { Text(stringResource(R.string.try_again)) }
                    }
                    if (busy) {
                        val progress = state.progress
                        Text(stringResource(when (state.job) {
                            Operation.IMPORT -> R.string.loading
                            Operation.PROCESS -> R.string.processing
                            else -> R.string.saving
                        }), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        if (progress == null) {
                            CircularProgressIndicator(Modifier.size(28.dp))
                        } else {
                            LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total },
                                modifier = Modifier.fillMaxWidth(), color = accent)
                            TechnicalText(stringResource(
                                if (state.job == Operation.IMPORT) R.string.files_loaded
                                else if (compress) R.string.pdf_compression_progress else R.string.pages_processed,
                                progress.done, progress.total,
                            ))
                        }
                        if (state.job != Operation.SAVE) TextButton(model::cancel) { Text(stringResource(R.string.cancel)) }
                    }
                    if (state.saved) Text(stringResource(R.string.saved), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (state.cancelled) Text(stringResource(R.string.operation_cancelled))
                    notice?.let { Text(stringResource(it), color = DocColors.Text) }
                    val error = message ?: state.error?.let(::pdfError) ?: state.fileError?.let(::failureLabel)
                    error?.let {
                        Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (state.results.isEmpty()) {
                itemsIndexed(state.pages, key = { _, page -> page.id }) { index, page ->
                    val thumbnail by produceState<Bitmap?>(null, page.source) {
                        value = null
                        value = model.thumbnail(page.source)
                    }
                    val shape = RoundedCornerShape(DocStyle.radius)
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(DocColors.Surface)
                            .border(1.dp, if (page.id == state.active) accent else DocColors.Elevated, shape)
                            .clickable { model.focus(page.id) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(58.dp).background(DocColors.Background), contentAlignment = Alignment.Center) {
                            thumbnail?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.size(58.dp), contentScale = ContentScale.Fit) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.pdf_page_number, index + 1))
                            Text(stringResource(R.string.pdf_page_origin, page.document, page.source.index + 1),
                                style = MaterialTheme.typography.bodySmall, color = DocColors.Muted)
                            val rotated = (page.info.rotation + page.source.turn) % 180 != 0
                            val width = if (rotated) page.info.height else page.info.width
                            val height = if (rotated) page.info.width else page.info.height
                            Text(stringResource(R.string.pdf_points, width.toInt(), height.toInt()),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (edit || convert) {
                            FilterChip(page.id in state.selected, { model.select(page.id) }, enabled = !busy,
                                label = { Text(stringResource(R.string.pdf_select_page)) })
                        }
                        if (edit && !busy && state.pages.size > 1) {
                            PageGrip(page.id, state.pages.map(PdfItem::id), list, model::move)
                        }
                    }
                }
            } else {
                itemsIndexed(state.results, key = { _, it -> it.file.name }) { _, result ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(DocStyle.radius))
                        .background(DocColors.Surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(result.file.name, style = MaterialTheme.typography.titleMedium)
                        result.pages?.let { TechnicalText(stringResource(R.string.pdf_details, it, byteLabel(result.bytes))) }
                        result.pixels?.let { TechnicalText(stringResource(R.string.image_format_details,
                            result.file.extension.uppercase(), it.width, it.height, byteLabel(result.bytes))) }
                        ActionRow {
                            TextButton({ activeResult = result.file.name }) { Text(stringResource(R.string.pdf_show_preview)) }
                            Button({ save(result) }, enabled = !busy) { Text(stringResource(R.string.save)) }
                            OutlinedButton({ share(result) }, enabled = !busy) { Text(stringResource(R.string.share)) }
                        }
                    }
                }
            }
        }
    }

    if (openPreview) {
        val shown = state.results.firstOrNull { it.file.name == activeResult } ?: state.results.firstOrNull()
        val page = when {
            compress && shown != null && before -> active?.source
            shown?.pages != null -> PdfPageSource(shown.file, if (compress) activeIndex.coerceAtLeast(0) else 0)
            else -> active?.source
        }
        val bitmap by produceState<Bitmap?>(null, page, shown) {
            value = if (shown != null && shown.pages == null) model.imagePreview(shown.file)
                else page?.let { model.preview(it, 2000) }
        }
        ZoomedPdfPreview(bitmap) { openPreview = false }
    }

    if (leave) ConfirmPdf(R.string.discard_question, R.string.discard_help, R.string.discard, { leave = false }, back)
    remove?.let { id ->
        ConfirmPdf(R.string.remove_page_question, R.string.remove_page_help, R.string.remove_page,
            { remove = null }, { remove = null; model.remove(id) })
    }
    if (split) {
        val count = partSize.toIntOrNull()
        val parts = count?.takeIf { it > 0 }?.let { (state.pages.size + it - 1) / it }
        AlertDialog(
            onDismissRequest = { split = false },
            title = { Text(stringResource(R.string.pdf_split)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(partSize, { partSize = it.filter(Char::isDigit).take(3) }, singleLine = true,
                        label = { Text(stringResource(R.string.pdf_split_size)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (parts != null) Text(stringResource(R.string.pdf_part_count, parts))
                }
            },
            confirmButton = {
                TextButton({
                    split = false
                    model.exportPdf(extract = false, splitSize = count)
                }, enabled = parts != null && parts in 2..PDF_MAX_EXPORTS) { Text(stringResource(R.string.pdf_split)) }
            },
            dismissButton = { TextButton({ split = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ZoomedPdfPreview(bitmap: Bitmap?, close: () -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var zoom by remember { mutableFloatStateOf(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).background(DocColors.Background).padding(12.dp)) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                val density = LocalDensity.current
                val width = with(density) { maxWidth.toPx() }
                val height = with(density) { maxHeight.toPx() }
                val gestures = rememberTransformableState { factor, offset, _ ->
                    zoom = (zoom * factor).coerceIn(1f, 4f)
                    val x = width * (zoom - 1) / 2
                    val y = height * (zoom - 1) / 2
                    pan = Offset((pan.x + offset.x).coerceIn(-x, x), (pan.y + offset.y).coerceIn(-y, y))
                }
                if (bitmap != null) {
                    Box(Modifier.fillMaxSize().transformable(gestures), contentAlignment = Alignment.Center) {
                        Image(remember(bitmap) { bitmap.asImageBitmap() }, stringResource(R.string.pdf_page_preview),
                            Modifier.fillMaxSize().graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = pan.x
                                translationY = pan.y
                            }, contentScale = ContentScale.Fit)
                    }
                } else Text(stringResource(R.string.pdf_preview_pending))
            }
            ActionRow {
                OutlinedButton({ zoom = (zoom + 0.5f).coerceAtMost(4f); pan = Offset.Zero }, enabled = zoom < 4f) {
                    Text(stringResource(R.string.pdf_zoom_in))
                }
                OutlinedButton({ zoom = (zoom - 0.5f).coerceAtLeast(1f); pan = Offset.Zero }, enabled = zoom > 1f) {
                    Text(stringResource(R.string.pdf_zoom_out))
                }
                TextButton(close) { Text(stringResource(R.string.done)) }
            }
        }
    }
}

@Composable
private fun ConfirmPdf(title: Int, detail: Int, confirm: Int, dismiss: () -> Unit, action: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(title)) },
        text = { Text(stringResource(detail)) },
        confirmButton = { TextButton(action) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.keep_working)) } })
}

@Composable
private fun PdfPreview(bitmap: Bitmap?, caption: Int) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DocStyle.radius))
            .background(DocColors.Surface).heightIn(min = 100.dp, max = 480.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(remember(bitmap) { bitmap.asImageBitmap() }, stringResource(caption),
                Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
        } else Text(stringResource(R.string.pdf_preview_pending), color = DocColors.Muted)
    }
}

@Composable
internal fun PageGrip(id: Long, order: List<Long>, list: LazyListState, move: (Long, Int) -> Unit) {
    val currentOrder by rememberUpdatedState(order)
    val currentMove by rememberUpdatedState(move)
    var dragY by remember { mutableFloatStateOf(Float.NaN) }
    val label = stringResource(R.string.pdf_drag_page)
    Box(
        Modifier.size(48.dp).semantics { contentDescription = label }
            .graphicsLayer { alpha = if (dragY.isNaN()) 0.8f else 1f }
            .pointerInput(id, list) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.let {
                            dragY = it.offset + it.size / 2f
                        }
                    },
                    onDragEnd = { dragY = Float.NaN },
                    onDragCancel = { dragY = Float.NaN },
                ) { change, delta ->
                    change.consume()
                    if (!dragY.isNaN()) {
                        dragY += delta.y
                        val layout = list.layoutInfo
                        val margin = 55.dp.toPx()
                        if (dragY < layout.viewportStartOffset + margin) list.dispatchRawDelta(-margin / 3)
                        if (dragY > layout.viewportEndOffset - margin) list.dispatchRawDelta(margin / 3)
                        val target = layout.visibleItemsInfo.filter { it.key is Long }.minByOrNull {
                            abs(dragY - (it.offset + it.size / 2f))
                        }
                        val index = (target?.key as? Long)?.let(currentOrder::indexOf) ?: -1
                        if (index >= 0) currentMove(id, index)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(R.string.pdf_grip_icon), style = MaterialTheme.typography.titleLarge) }
}

private fun pdfError(problem: PdfProblem): Int = when (problem) {
    PdfProblem.INVALID -> R.string.pdf_invalid
    PdfProblem.ENCRYPTED -> R.string.pdf_encrypted
    PdfProblem.LIMIT -> R.string.pdf_limit
    PdfProblem.RENDER -> R.string.pdf_render_error
    PdfProblem.WRITE -> R.string.error_write
}
