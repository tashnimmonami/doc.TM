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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.text.NumberFormat
import kotlinx.coroutines.delay
import org.doctm.R
import org.doctm.data.FormRequirement
import org.doctm.data.PickImage
import org.doctm.data.PickImages
import org.doctm.data.SaveDocument
import org.doctm.data.UserSettings
import org.doctm.processing.CropInsets
import org.doctm.processing.CropRatio
import org.doctm.processing.Failure
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.PaperSize
import org.doctm.processing.MAX_SIDE
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.SizeTarget
import org.doctm.processing.Pixels
import org.doctm.processing.ResizeMode
import org.doctm.processing.SourceImage
import org.doctm.processing.outputDimensions

private enum class Confirm { DISCARD, EXIT, REMOVE }
private val inputTypes = arrayOf("image/jpeg", "image/png", "image/webp")

@Composable
fun ToolScreen(
    tool: Tool, settings: UserSettings, model: ToolViewModel, back: () -> Unit,
    openPdfCompression: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val accent = tool.category.accent
    val source = state.sources.getOrNull(state.previewIndex)
    val outputs = state.outputs
    val result = outputs?.items?.getOrNull(if (tool == Tool.PDF) 0 else state.previewIndex)
    val form = tool == Tool.FORM_READY
    val targeted = form || tool == Tool.COMPRESS
    val supportsBatch = tool == Tool.RESIZE || tool == Tool.COMPRESS
    val isBatch = supportsBatch && state.sources.size > 1
    val busy = state.operation != null
    var reorder by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf<Confirm?>(null) }
    var localMessage by rememberSaveable { mutableStateOf<Int?>(null) }
    val single = rememberLauncherForActivityResult(PickImage()) { uri -> uri?.let { model.select(listOf(it)) } }
    val multiple = rememberLauncherForActivityResult(PickImages(), model::select)

    var format by rememberSaveable(tool) {
        mutableStateOf(
            when (tool) {
                Tool.PDF -> OutputFormat.PDF
                Tool.CLEAN -> OutputFormat.PNG
                else -> settings.format
            }
        )
    }
    var pixelResize by rememberSaveable { mutableStateOf(ResizeMode.WIDTH) }
    var byPercentage by rememberSaveable { mutableStateOf(false) }
    val resize = if (byPercentage) ResizeMode.PERCENT else pixelResize
    var width by rememberSaveable { mutableStateOf("") }
    var height by rememberSaveable { mutableStateOf("") }
    var percent by rememberSaveable { mutableStateOf("100") }
    var rotation by rememberSaveable { mutableIntStateOf(0) }
    var crop by rememberSaveable { mutableStateOf(CropRatio.ORIGINAL) }
    var flip by rememberSaveable { mutableStateOf(false) }
    var flipVertical by rememberSaveable { mutableStateOf(false) }
    var cropLeft by rememberSaveable { mutableIntStateOf(0) }
    var cropTop by rememberSaveable { mutableIntStateOf(0) }
    var cropRight by rememberSaveable { mutableIntStateOf(0) }
    var cropBottom by rememberSaveable { mutableIntStateOf(0) }
    var quality by rememberSaveable { mutableIntStateOf(settings.quality) }
    var target by rememberSaveable { mutableStateOf("") }
    var minimum by rememberSaveable { mutableStateOf("") }
    var sizeUnit by rememberSaveable { mutableStateOf(SizeUnit.KB) }
    var ratioWidth by rememberSaveable { mutableStateOf("") }
    var ratioHeight by rememberSaveable { mutableStateOf("") }
    var notice by rememberSaveable { mutableStateOf<Int?>(null) }
    fun requirement(): FormRequirement {
        fun dimension(value: String, error: Failure): Int? {
            if (value.isBlank()) return null
            return value.toIntOrNull()?.takeIf { it in 1..MAX_SIDE } ?: throw ProcessingFailure(error)
        }
        val bounds = parseSizeTarget(minimum, target, sizeUnit.multiplier).also { it.validate() }
        val w = dimension(width, Failure.DIMENSIONS)
        val h = dimension(height, Failure.DIMENSIONS)
        val ratioW = dimension(ratioWidth, Failure.ASPECT)
        val ratioH = dimension(ratioHeight, Failure.ASPECT)
        if ((ratioW == null) != (ratioH == null)) throw ProcessingFailure(Failure.ASPECT)
        return FormRequirement("", format, bounds, w, h,
            if (ratioW != null && ratioH != null) Pixels(ratioW, ratioH) else null, quality, rotation = rotation)
    }
    fun applyRequirement(value: FormRequirement) {
        format = value.format
        width = value.width?.toString().orEmpty()
        height = value.height?.toString().orEmpty()
        ratioWidth = value.aspect?.width?.toString().orEmpty()
        ratioHeight = value.aspect?.height?.toString().orEmpty()
        minimum = value.size.minimum?.toString().orEmpty()
        target = value.size.maximum?.toString().orEmpty()
        sizeUnit = SizeUnit.BYTE
        quality = value.quality
        rotation = value.rotation
        crop = CropRatio.ORIGINAL
        notice = null
        localMessage = null
    }
    var paper by rememberSaveable { mutableStateOf(PaperSize.A4) }
    var margin by rememberSaveable { mutableIntStateOf(24) }
    var compare by rememberSaveable { mutableStateOf(false) }

    val cropInsets = CropInsets(cropLeft, cropTop, cropRight, cropBottom)
    val options = Options(
        format = format,
        quality = quality,
        resize = resize.takeIf { tool == Tool.RESIZE },
        width = width.toIntOrNull() ?: source?.info?.pixels?.width?.takeIf { !isBatch && width.isBlank() },
        height = height.toIntOrNull() ?: source?.info?.pixels?.height?.takeIf { !isBatch && height.isBlank() },
        percentage = percent.toIntOrNull(),
        rotation = rotation,

        paper = paper,
        margin = margin,
        crop = crop,
        flip = flip,
        flipVertical = flipVertical,
        cropInsets = cropInsets,
    )
    val formOptions = if (targeted) runCatching { requirement().options(options) }.getOrNull() else null
    val editOptions = if (form) formOptions?.copy(resize = null, width = null, height = null, minimumBytes = null, targetBytes = null)
        else Options(format, rotation = rotation, crop = crop, cropInsets = cropInsets, flip = flip, flipVertical = flipVertical)
    val edited by produceState<Bitmap?>(null, source, editOptions, busy, outputs) {
        value = null
        if ((tool == Tool.EDIT || form) && source != null && editOptions != null && !busy && outputs == null) {
            delay(85)
            value = model.editPreview(source, editOptions)
        }
    }

    var pendingName by rememberSaveable { mutableStateOf<String?>(null) }
    val saveMime = result?.format?.mime ?: format.mime
    val onSave: (Uri?) -> Unit = { uri ->
        val name = pendingName
        pendingName = null
        if (uri != null && name != null) model.save(uri, name)
    }
    val save = rememberLauncherForActivityResult(remember(saveMime) { SaveDocument(saveMime) }, onSave)
    val saveArchive = rememberLauncherForActivityResult(SaveDocument("application/zip"), onSave)

    fun share(file: File, mime: String) {
        localMessage = null
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(share, null))
        } catch (_: ActivityNotFoundException) {
            localMessage = R.string.share_error
        } catch (_: IllegalArgumentException) {
            localMessage = R.string.share_error
        }
    }
    fun close() {
        if (busy && state.operation == Operation.SAVE) return
        if (source != null || busy) confirm = Confirm.EXIT else back()
    }
    BackHandler { close() }

    ToolPage(tool.title, ::close, accent) {
        Text(stringResource(tool.description), color = DocColors.Muted)
        if (source == null) {
            Text(stringResource(R.string.supported_images), style = MaterialTheme.typography.bodyMedium)
        }
        if (form && !busy && outputs == null) {
            OutlinedButton(openPdfCompression, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.form_existing_pdf))
            }
        }
        if (!busy && outputs == null) {
            ActionRow {
                Button(
                    onClick = {
                        localMessage = null
                        try {
                            if (tool == Tool.PDF) multiple.launch(inputTypes) else single.launch(inputTypes)
                        } catch (_: ActivityNotFoundException) {
                            localMessage = R.string.picker_error
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = DocColors.Background),
                ) {
                    Text(stringResource(
                        if (source != null) R.string.replace_source else if (tool == Tool.PDF) R.string.select_images else R.string.select_image
                    ))
                }
                if (supportsBatch) {
                    OutlinedButton(onClick = {
                        localMessage = null
                        try { multiple.launch(inputTypes) }
                        catch (_: ActivityNotFoundException) { localMessage = R.string.picker_error }
                    }) { Text(stringResource(R.string.select_batch)) }
                }
            }
        }
        if (source != null && outputs == null) {
            ImagePreview(edited ?: source.preview, if (edited == null) R.string.source_preview else R.string.edit_preview)
            val pixels = source.info.pixels
            ImageDetails(pixels, source.bytes, source.info.format)
            if (tool == Tool.PDF || isBatch) {
                BrowseFiles(state.previewIndex, state.sources.size, tool == Tool.PDF, model::browse)
                if (tool == Tool.PDF && state.sources.size > 1 && !busy) {
                    ActionRow {
                        TextButton({ model.move(-1) }, enabled = state.previewIndex > 0) { Text(stringResource(R.string.move_earlier)) }
                        TextButton({ model.move(1) }, enabled = state.previewIndex < state.sources.lastIndex) { Text(stringResource(R.string.move_later)) }
                        TextButton({ reorder = true }) { Text(stringResource(R.string.pdf_reorder)) }
                        TextButton({ confirm = Confirm.REMOVE }) { Text(stringResource(R.string.remove_page)) }
                    }
                }
            }
            if (!busy) {
                if (tool == Tool.RESIZE) {
                    Text(stringResource(R.string.resize_by), style = MaterialTheme.typography.titleMedium)
                    ActionRow {
                        FilterChip(!byPercentage, { byPercentage = false }, label = { Text(stringResource(R.string.pixels_unit)) })
                        FilterChip(byPercentage, { byPercentage = true }, label = { Text(stringResource(R.string.percentage)) })
                    }
                    if (!byPercentage) {
                        val locked = pixelResize != ResizeMode.EXACT
                        FilterChip(locked, {
                            pixelResize = if (locked) ResizeMode.EXACT else ResizeMode.WIDTH
                        }, label = { Text(stringResource(R.string.lock_aspect_ratio)) })
                        if (locked) {
                            Choices(listOf(ResizeMode.WIDTH, ResizeMode.HEIGHT), pixelResize, ::resizeLabel) { pixelResize = it }
                        }
                    }
                    if (resize == ResizeMode.EXACT || resize == ResizeMode.WIDTH) {
                        NumberField(width, { width = it }, R.string.width, pixels.width.toString().takeUnless { isBatch })
                    }
                    if (resize == ResizeMode.EXACT || resize == ResizeMode.HEIGHT) {
                        NumberField(height, { height = it }, R.string.height, pixels.height.toString().takeUnless { isBatch })
                    }
                    if (resize == ResizeMode.PERCENT) NumberField(percent, { percent = it }, R.string.percentage)
                    val planned = runCatching { outputDimensions(pixels, options) }.getOrNull()
                    if (planned != null) TechnicalText(stringResource(R.string.planned_size, planned.width, planned.height))
                }
                if (tool == Tool.EDIT) {
                    Text(stringResource(R.string.crop), style = MaterialTheme.typography.titleMedium)
                    Choices(CropRatio.entries, crop, ::cropLabel) { crop = it }
                    if (crop == CropRatio.FREEFORM) {
                        Text(stringResource(R.string.crop_insets_help), color = DocColors.Muted)
                        CropEdge(R.string.crop_left, cropLeft, cropRight) { cropLeft = it }
                        CropEdge(R.string.crop_right, cropRight, cropLeft) { cropRight = it }
                        CropEdge(R.string.crop_top, cropTop, cropBottom) { cropTop = it }
                        CropEdge(R.string.crop_bottom, cropBottom, cropTop) { cropBottom = it }
                    }
                    ActionRow {
                        OutlinedButton({ rotation = (rotation + 90) % 360 }) { Text(stringResource(R.string.rotate, rotation)) }
                        FilterChip(flip, { flip = !flip }, label = { Text(stringResource(R.string.flip)) })
                        FilterChip(flipVertical, { flipVertical = !flipVertical }, label = { Text(stringResource(R.string.flip_vertical)) })
                    }
                }
                if (form) {
                    Text(stringResource(R.string.form_presets), style = MaterialTheme.typography.titleMedium)
                    ActionRow {
                        OutlinedButton({
                            applyRequirement(FormRequirement("", OutputFormat.JPEG, SizeTarget(maximum = 100_000),
                                300, 400, Pixels(3, 4)))
                        }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.form_photo)) }
                        OutlinedButton({
                            applyRequirement(FormRequirement("", OutputFormat.PNG, SizeTarget(maximum = 50_000),
                                420, 140, Pixels(3, 1)))
                        }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.form_signature)) }
                        OutlinedButton({
                            applyRequirement(FormRequirement("", OutputFormat.PDF, SizeTarget(maximum = 500_000),
                                width = 1200))
                        }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.form_document)) }
                    }
                }
                if (targeted) {
                    NumberField(width, { width = it }, R.string.optional_width)
                    NumberField(height, { height = it }, R.string.optional_height)
                    NumberField(ratioWidth, { ratioWidth = it }, R.string.aspect_width)
                    NumberField(ratioHeight, { ratioHeight = it }, R.string.aspect_height)
                    Text(stringResource(R.string.target_crop_help), color = DocColors.Muted)
                    formOptions?.let { planned ->
                        runCatching { outputDimensions(pixels, planned) }.getOrNull()?.let {
                            TechnicalText(stringResource(R.string.planned_size, it.width, it.height))
                        }
                    }
                    if (form) {
                        ActionRow {
                            OutlinedButton({ rotation = (rotation + 90) % 360 }, Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.rotate, rotation))
                            }
                            FilterChip(crop == CropRatio.FREEFORM, {
                                crop = if (crop == CropRatio.FREEFORM) CropRatio.ORIGINAL else CropRatio.FREEFORM
                            }, { Text(stringResource(R.string.freeform)) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                        if (crop == CropRatio.FREEFORM) {
                            Text(stringResource(R.string.crop_insets_help), color = DocColors.Muted)
                            CropEdge(R.string.crop_left, cropLeft, cropRight) { cropLeft = it }
                            CropEdge(R.string.crop_top, cropTop, cropBottom) { cropTop = it }
                            CropEdge(R.string.crop_right, cropRight, cropLeft) { cropRight = it }
                            CropEdge(R.string.crop_bottom, cropBottom, cropTop) { cropBottom = it }
                        }
                    }
                }
                if (tool == Tool.PDF) {
                    Text(stringResource(R.string.paper_size), style = MaterialTheme.typography.titleMedium)
                    Choices(PaperSize.entries, paper, ::paperLabel) { paper = it }
                    Text(stringResource(R.string.margin, margin))
                    val marginLabel = stringResource(R.string.margin, margin)
                    Slider(margin.toFloat(), { margin = it.toInt() }, valueRange = 0f..72f,
                        modifier = Modifier.semantics { contentDescription = marginLabel })
                    Text(stringResource(R.string.pdf_resolution), color = DocColors.Muted)
                } else {
                    FormatSelection(format, includePdf = form) { format = it }
                    if (format != OutputFormat.PNG) {
                        val qualityLabel = stringResource(R.string.quality, quality)
                        Text(qualityLabel)
                        Slider(quality.toFloat(), { quality = it.toInt() }, valueRange = 1f..100f,
                            modifier = Modifier.semantics { contentDescription = qualityLabel })
                    } else if (targeted) {
                        Text(stringResource(R.string.png_quality), color = DocColors.Muted)
                    }
                    if (targeted && format != OutputFormat.PNG) Text(stringResource(R.string.lossy_encoding), color = DocColors.Muted)
                    if (format == OutputFormat.JPEG || (form && format == OutputFormat.PDF)) Text(stringResource(R.string.jpeg_alpha), color = DocColors.Muted)
                }
                if (targeted) {
                    SizeFields(minimum, { minimum = it }, target, { target = it }, sizeUnit) { sizeUnit = it }
                    if (isBatch) Text(stringResource(R.string.target_per_image), color = DocColors.Muted)
                    if (form) SavedRequirements(pdf = false, current = {
                        requirement().also { outputDimensions(pixels, it.options(options)) }
                    }, apply = ::applyRequirement, report = {
                        if (it == R.string.requirement_saved) notice = it else localMessage = it
                    })
                }
                Button(
                    onClick = {
                        compare = false
                        localMessage = null
                        notice = null
                        try {
                            model.process(tool, if (targeted) requirement().options(options) else options)
                        } catch (error: ProcessingFailure) {
                            localMessage = failureLabel(error.reason)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = DocColors.Background),
                ) { Text(stringResource(if (state.error == null) R.string.process else R.string.retry)) }
            }
        }
        if (state.operation != null) {
            val status = when (state.operation) {
                Operation.IMPORT -> R.string.loading
                Operation.PROCESS -> R.string.processing
                else -> R.string.saving
            }
            Text(stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            val progress = state.progress
            if (progress != null) {
                LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth(), color = accent)
                val label = when {
                    state.operation == Operation.IMPORT -> R.string.files_loaded
                    tool == Tool.PDF -> R.string.pages_processed
                    progress.done == progress.total && isBatch -> R.string.packaging_zip
                    else -> R.string.files_processed
                }
                TechnicalText(if (label == R.string.packaging_zip) stringResource(label)
                    else stringResource(label, progress.done, progress.total))
            } else {
                CircularProgressIndicator(Modifier.size(30.dp), color = accent)
            }
            if (state.operation != Operation.SAVE) TextButton(model::cancel) { Text(stringResource(R.string.cancel)) }
        }
        if (result != null) {
            Text(stringResource(R.string.result), style = MaterialTheme.typography.titleMedium)
            ImagePreview(if (compare && source != null) source.preview else result.preview,
                if (compare) R.string.source_preview else R.string.result_preview)
            if ((result.pages == null || form) && source != null) {
                OutlinedButton({ compare = !compare }) {
                    Text(stringResource(if (compare) R.string.show_after else R.string.show_before))
                }
            }
            if (isBatch) BrowseFiles(state.previewIndex, state.sources.size, false, model::browse)
            if (compare && source != null) {
                ImageDetails(source.info.pixels, source.bytes, source.info.format)
            } else {
                result.pixels?.let { ImageDetails(it, result.bytes, result.format) }
            }
            result.pages?.let { TechnicalText(stringResource(R.string.pdf_details, it, byteLabel(result.bytes))) }
            if (targeted && source != null) {
                SizeComparison(source.bytes, result.bytes)
                Text(stringResource(if (result.format == OutputFormat.PNG) R.string.png_quality else R.string.lossy_encoding),
                    color = DocColors.Muted)
            }
            ActionRow {
                Button(onClick = {
                    localMessage = null
                    pendingName = result.file.name
                    try { save.launch(result.file.name) }
                    catch (_: ActivityNotFoundException) {
                        pendingName = null
                        localMessage = R.string.picker_error
                    }
                }, enabled = !busy) { Text(stringResource(if (isBatch) R.string.save_image else R.string.save)) }
                OutlinedButton({ share(result.file, result.format.mime) }, enabled = !busy) {
                    Text(stringResource(if (isBatch) R.string.share_image else R.string.share))
                }
                TextButton(model::editAgain, enabled = !busy) { Text(stringResource(R.string.try_again)) }
            }
            outputs?.archive?.let { archive ->
                ActionRow {
                    Button(onClick = {
                        localMessage = null
                        pendingName = archive.name
                        try { saveArchive.launch(archive.name) }
                        catch (_: ActivityNotFoundException) {
                            pendingName = null
                            localMessage = R.string.picker_error
                        }
                    }, enabled = !busy) { Text(stringResource(R.string.save_batch)) }
                    OutlinedButton({ share(archive, "application/zip") }, enabled = !busy) {
                        Text(stringResource(R.string.share_batch))
                    }
                }
            }
        }
        if (source != null && !busy) TextButton({ confirm = Confirm.DISCARD }) { Text(stringResource(R.string.discard)) }
        if (state.cancelled) Text(stringResource(R.string.operation_cancelled), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (state.saved) Text(stringResource(R.string.saved), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        notice?.let { Text(stringResource(it), color = DocColors.Text) }
        val error = localMessage ?: state.error?.let(::failureLabel)
        error?.let {
            Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
    }

    if (reorder) ImagePageOrder(state.sources, { reorder = false }, model::movePage)

    confirm?.let { choice ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(if (choice == Confirm.REMOVE) R.string.remove_page_question else R.string.discard_question)) },
            text = { Text(stringResource(if (choice == Confirm.REMOVE) R.string.remove_page_help else R.string.discard_help)) },
            confirmButton = {
                TextButton({
                    confirm = null
                    when (choice) {
                        Confirm.REMOVE -> model.removePage()
                        Confirm.DISCARD -> { localMessage = null; model.discard() }
                        Confirm.EXIT -> back()
                    }
                }) { Text(stringResource(if (choice == Confirm.REMOVE) R.string.remove_page else R.string.discard)) }
            },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.keep_working)) } },
        )
    }
}

@Composable
private fun ImagePageOrder(sources: List<SourceImage>, close: () -> Unit, move: (Int, Int) -> Unit) {
    val ids = remember { sources.mapIndexed { index, page -> page.file to index.toLong() }.toMap() }
    val order = sources.map { ids.getValue(it.file) }
    val list = rememberLazyListState()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.pdf_reorder)) },
        text = {
            LazyColumn(state = list, modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(sources, key = { _, page -> ids.getValue(page.file) }) { index, page ->
                    val id = ids.getValue(page.file)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Image(remember(page.preview) { page.preview.asImageBitmap() }, null,
                            Modifier.size(48.dp), contentScale = ContentScale.Fit)
                        Text(stringResource(R.string.pdf_page_number, index + 1), Modifier.weight(1f))
                        PageGrip(id, order, list) { dragged, destination ->
                            move(order.indexOf(dragged), destination)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(close) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun BrowseFiles(index: Int, count: Int, pages: Boolean, browse: (Int) -> Unit) {
    TechnicalText(stringResource(if (pages) R.string.page_position else R.string.image_position, index + 1, count))
    ActionRow {
        OutlinedButton({ browse(index - 1) }, enabled = index > 0) { Text(stringResource(R.string.previous)) }
        OutlinedButton({ browse(index + 1) }, enabled = index < count - 1) { Text(stringResource(R.string.next)) }
    }
}

@Composable
private fun ImageDetails(pixels: Pixels, bytes: Long, format: OutputFormat) {
    TechnicalText(stringResource(R.string.image_format_details, stringResource(formatLabel(format)),
        pixels.width, pixels.height, byteLabel(bytes)))
}

@Composable
private fun CropEdge(label: Int, value: Int, opposite: Int, update: (Int) -> Unit) {
    val name = stringResource(label, value)
    Text(name)
    val max = 99 - opposite
    Slider(value.toFloat(), { update(it.toInt()) }, enabled = max > 0, valueRange = 0f..max.coerceAtLeast(1).toFloat(),
        modifier = Modifier.semantics { contentDescription = name })
}

@Composable
private fun ImagePreview(bitmap: Bitmap, description: Int) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DocStyle.radius)).background(DocColors.Surface).padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Image(remember(bitmap) { bitmap.asImageBitmap() }, stringResource(description),
            Modifier.fillMaxWidth().heightIn(max = 270.dp), contentScale = ContentScale.Fit)
    }
}

@Composable
fun FormatSelection(format: OutputFormat, includePdf: Boolean = false, select: (OutputFormat) -> Unit) {
    Text(stringResource(R.string.output_format), style = MaterialTheme.typography.titleMedium)
    val formats = if (includePdf) OutputFormat.entries else OutputFormat.entries.filterNot { it == OutputFormat.PDF }
    Choices(formats, format, ::formatLabel, select)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

@Composable
private fun <T> Choices(options: List<T>, current: T, label: (T) -> Int, select: (T) -> Unit) {
    ActionRow {
        options.forEach { option ->
            FilterChip(selected = option == current, onClick = { select(option) }, label = { Text(stringResource(label(option))) })
        }
    }
}

@Composable
internal fun NumberField(value: String, update: (String) -> Unit, label: Int, suggestion: String? = null) {
    OutlinedTextField(
        value, { incoming -> update(incoming.mapNotNull { it.digitToIntOrNull()?.digitToChar() }.joinToString("").take(12)) },
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) }, placeholder = { suggestion?.let { Text(it) } },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
internal fun TechnicalText(text: String) = Text(text, fontFamily = CodeFont, color = DocColors.Muted)

@Composable
internal fun byteLabel(bytes: Long): String = stringResource(R.string.bytes, NumberFormat.getIntegerInstance().format(bytes))

private fun resizeLabel(mode: ResizeMode): Int = when (mode) {
    ResizeMode.WIDTH -> R.string.width
    ResizeMode.HEIGHT -> R.string.height
    ResizeMode.EXACT -> R.string.exact
    ResizeMode.PERCENT -> R.string.percentage
}

private fun cropLabel(ratio: CropRatio): Int = when (ratio) {
    CropRatio.ORIGINAL -> R.string.original
    CropRatio.SQUARE -> R.string.square
    CropRatio.PORTRAIT -> R.string.portrait
    CropRatio.WIDE -> R.string.wide
    CropRatio.FREEFORM -> R.string.freeform
}

private fun paperLabel(size: PaperSize): Int = when (size) {
    PaperSize.IMAGE -> R.string.original
    PaperSize.A4 -> R.string.a4
    PaperSize.A5 -> R.string.a5
    PaperSize.LEGAL -> R.string.legal
    PaperSize.LETTER -> R.string.letter
}

private fun formatLabel(format: OutputFormat): Int = when (format) {
    OutputFormat.JPEG -> R.string.jpg
    OutputFormat.PNG -> R.string.png
    OutputFormat.WEBP -> R.string.webp
    OutputFormat.PDF -> R.string.pdf
}

internal fun failureLabel(failure: Failure): Int = when (failure) {
    Failure.LIMIT -> R.string.error_limit
    Failure.UNSUPPORTED -> R.string.error_unsupported
    Failure.READ -> R.string.error_read
    Failure.WRITE -> R.string.error_write
    Failure.DIMENSIONS -> R.string.error_dimensions
    Failure.TARGET -> R.string.error_target
    Failure.DESTINATION -> R.string.error_destination
    Failure.PROCESS -> R.string.error_process
    Failure.SIZE_RANGE -> R.string.error_size_range
    Failure.ASPECT -> R.string.error_aspect
    Failure.STORAGE -> R.string.error_storage
    Failure.SIGNED_PDF -> R.string.error_signed_pdf
}

private fun FormRequirement.options(base: Options): Options = base.copy(
    width = width,
    height = height,
    resize = when {
        width != null && height != null -> ResizeMode.EXACT
        width != null -> ResizeMode.WIDTH
        height != null -> ResizeMode.HEIGHT
        else -> null
    },
    aspect = aspect ?: if (width != null && height != null) Pixels(width, height) else null,
    minimumBytes = size.minimum,
    targetBytes = size.maximum,
)
