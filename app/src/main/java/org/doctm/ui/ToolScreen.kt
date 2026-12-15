package org.doctm.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import java.text.NumberFormat
import org.doctm.R
import org.doctm.data.PickImage
import org.doctm.data.PickImages
import org.doctm.data.SaveDocument
import org.doctm.data.UserSettings
import org.doctm.processing.CropRatio
import org.doctm.processing.Failure
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.PaperSize
import org.doctm.processing.ResizeMode

private enum class Confirm { DISCARD, EXIT, REMOVE }
private val inputTypes = arrayOf("image/jpeg", "image/png", "image/webp")

@Composable
fun ToolScreen(tool: Tool, settings: UserSettings, model: ToolViewModel, back: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val accent = tool.category.accent
    val source = state.sources.getOrNull(state.previewIndex)
    val result = state.result
    val busy = state.operation != null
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
    var resize by rememberSaveable { mutableStateOf(ResizeMode.WIDTH) }
    var width by rememberSaveable { mutableStateOf("") }
    var height by rememberSaveable { mutableStateOf("") }
    var percent by rememberSaveable { mutableStateOf("100") }
    var rotation by rememberSaveable { mutableIntStateOf(0) }
    var crop by rememberSaveable { mutableStateOf(CropRatio.ORIGINAL) }
    var flip by rememberSaveable { mutableStateOf(false) }
    var quality by rememberSaveable { mutableIntStateOf(settings.quality) }
    var target by rememberSaveable { mutableStateOf("") }
    var targetMb by rememberSaveable { mutableStateOf(false) }
    var paper by rememberSaveable { mutableStateOf(PaperSize.A4) }
    var margin by rememberSaveable { mutableIntStateOf(24) }
    var compare by rememberSaveable { mutableStateOf(false) }

    val saveMime = result?.format?.mime ?: format.mime
    val save = rememberLauncherForActivityResult(remember(saveMime) { SaveDocument(saveMime) }) { uri ->
        uri?.let(model::save)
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
        if (!busy && result == null) {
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
        }
        if (source != null && result == null) {
            ImagePreview(source.preview, R.string.source_preview)
            val pixels = source.info.pixels
            TechnicalText(stringResource(R.string.image_details, pixels.width, pixels.height, byteLabel(source.bytes)))
            if (tool == Tool.PDF) {
                TechnicalText(stringResource(R.string.page_position, state.previewIndex + 1, state.sources.size))
                ActionRow {
                    OutlinedButton({ model.browse(state.previewIndex - 1) }, enabled = state.previewIndex > 0) { Text(stringResource(R.string.previous)) }
                    OutlinedButton({ model.browse(state.previewIndex + 1) }, enabled = state.previewIndex < state.sources.lastIndex) { Text(stringResource(R.string.next)) }
                }
                if (state.sources.size > 1 && !busy) {
                    ActionRow {
                        TextButton({ model.move(-1) }, enabled = state.previewIndex > 0) { Text(stringResource(R.string.move_earlier)) }
                        TextButton({ model.move(1) }, enabled = state.previewIndex < state.sources.lastIndex) { Text(stringResource(R.string.move_later)) }
                        TextButton({ confirm = Confirm.REMOVE }) { Text(stringResource(R.string.remove_page)) }
                    }
                }
            }
            if (!busy) {
                if (tool == Tool.RESIZE) {
                    Text(stringResource(R.string.resize_by), style = MaterialTheme.typography.titleMedium)
                    Choices(ResizeMode.entries, resize, ::resizeLabel) { resize = it }
                    if (resize == ResizeMode.EXACT || resize == ResizeMode.WIDTH) {
                        NumberField(width, { width = it }, R.string.width, pixels.width.toString())
                    }
                    if (resize == ResizeMode.EXACT || resize == ResizeMode.HEIGHT) {
                        NumberField(height, { height = it }, R.string.height, pixels.height.toString())
                    }
                    if (resize == ResizeMode.PERCENT) NumberField(percent, { percent = it }, R.string.percentage)
                }
                if (tool == Tool.EDIT) {
                    Text(stringResource(R.string.crop), style = MaterialTheme.typography.titleMedium)
                    Choices(CropRatio.entries, crop, ::cropLabel) { crop = it }
                    ActionRow {
                        OutlinedButton({ rotation = (rotation + 90) % 360 }) { Text(stringResource(R.string.rotate, rotation)) }
                        FilterChip(flip, { flip = !flip }, label = { Text(stringResource(R.string.flip)) })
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
                    FormatSelection(format) { format = it }
                    if (format != OutputFormat.PNG) {
                        val qualityLabel = stringResource(R.string.quality, quality)
                        Text(qualityLabel)
                        Slider(quality.toFloat(), { quality = it.toInt() }, valueRange = 1f..100f,
                            modifier = Modifier.semantics { contentDescription = qualityLabel })
                    }
                    if (format == OutputFormat.JPEG) Text(stringResource(R.string.jpeg_alpha), color = DocColors.Muted)
                }
                if (tool == Tool.COMPRESS) {
                    NumberField(target, { target = it }, R.string.optional_target)
                    ActionRow {
                        FilterChip(!targetMb, { targetMb = false }, label = { Text(stringResource(R.string.kb)) })
                        FilterChip(targetMb, { targetMb = true }, label = { Text(stringResource(R.string.mb)) })
                    }
                }
                Button(
                    onClick = {
                        compare = false
                        localMessage = null
                        val amount = target.toLongOrNull()
                        if (tool == Tool.COMPRESS && target.isNotBlank() && (amount == null || amount <= 0)) {
                            localMessage = R.string.error_target_number
                        } else {
                            model.process(tool, Options(
                                format = format,
                                quality = quality,
                                resize = resize.takeIf { tool == Tool.RESIZE },
                                width = if (width.isBlank()) pixels.width else width.toIntOrNull(),
                                height = if (height.isBlank()) pixels.height else height.toIntOrNull(),
                                percentage = percent.toIntOrNull(),
                                rotation = rotation,
                                targetBytes = amount?.times(if (targetMb) 1_000_000L else 1_000L),
                                paper = paper,
                                margin = margin,
                                crop = crop,
                                flip = flip,
                            ))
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
            val done = state.pagesDone
            if (done != null && state.sources.isNotEmpty()) {
                LinearProgressIndicator(progress = { done.toFloat() / state.sources.size }, modifier = Modifier.fillMaxWidth(), color = accent)
                TechnicalText(stringResource(R.string.pages_processed, done, state.sources.size))
            } else {
                CircularProgressIndicator(Modifier.size(30.dp), color = accent)
            }
            if (state.operation != Operation.SAVE) TextButton(model::cancel) { Text(stringResource(R.string.cancel)) }
        }
        if (result != null) {
            Text(stringResource(R.string.result), style = MaterialTheme.typography.titleMedium)
            ImagePreview(if (compare && source != null) source.preview else result.preview,
                if (compare) R.string.source_preview else R.string.result_preview)
            if (result.pages == null && source != null) {
                OutlinedButton({ compare = !compare }) {
                    Text(stringResource(if (compare) R.string.show_after else R.string.show_before))
                }
            }
            result.pixels?.let { TechnicalText(stringResource(R.string.image_details, it.width, it.height, byteLabel(result.bytes))) }
            result.pages?.let { TechnicalText(stringResource(R.string.pdf_details, it, byteLabel(result.bytes))) }
            if (tool == Tool.COMPRESS && source != null) {
                TechnicalText(stringResource(R.string.input_output, byteLabel(source.bytes), byteLabel(result.bytes)))
            }
            ActionRow {
                Button(onClick = {
                    localMessage = null
                    try { save.launch(result.file.name) }
                    catch (_: ActivityNotFoundException) { localMessage = R.string.picker_error }
                }, enabled = !busy) { Text(stringResource(R.string.save)) }
                OutlinedButton(onClick = {
                    localMessage = null
                    try {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", result.file)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = result.format.mime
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
                }, enabled = !busy) { Text(stringResource(R.string.share)) }
                TextButton(model::editAgain, enabled = !busy) { Text(stringResource(R.string.try_again)) }
            }
        }
        if (source != null && !busy) TextButton({ confirm = Confirm.DISCARD }) { Text(stringResource(R.string.discard)) }
        if (state.saved) Text(stringResource(R.string.saved), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        val error = localMessage ?: state.error?.let(::failureLabel)
        error?.let {
            Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
    }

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
fun FormatSelection(format: OutputFormat, select: (OutputFormat) -> Unit) {
    Text(stringResource(R.string.output_format), style = MaterialTheme.typography.titleMedium)
    Choices(listOf(OutputFormat.JPEG, OutputFormat.PNG, OutputFormat.WEBP), format, ::formatLabel, select)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionRow(content: @Composable () -> Unit) {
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
private fun NumberField(value: String, update: (String) -> Unit, label: Int, suggestion: String? = null) {
    OutlinedTextField(
        value, { incoming -> update(incoming.mapNotNull { it.digitToIntOrNull()?.digitToChar() }.joinToString("").take(8)) },
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) }, placeholder = { suggestion?.let { Text(it) } },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun TechnicalText(text: String) = Text(text, fontFamily = CodeFont, color = DocColors.Muted)

@Composable
private fun byteLabel(bytes: Long): String = stringResource(R.string.bytes, NumberFormat.getIntegerInstance().format(bytes))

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
}

private fun paperLabel(size: PaperSize): Int = when (size) {
    PaperSize.IMAGE -> R.string.original
    PaperSize.A4 -> R.string.a4
    PaperSize.LETTER -> R.string.letter
}

private fun formatLabel(format: OutputFormat): Int = when (format) {
    OutputFormat.JPEG -> R.string.jpg
    OutputFormat.PNG -> R.string.png
    OutputFormat.WEBP -> R.string.webp
    OutputFormat.PDF -> R.string.pdf
}

private fun failureLabel(failure: Failure): Int = when (failure) {
    Failure.LIMIT -> R.string.error_limit
    Failure.UNSUPPORTED -> R.string.error_unsupported
    Failure.READ -> R.string.error_read
    Failure.WRITE -> R.string.error_write
    Failure.DIMENSIONS -> R.string.error_dimensions
    Failure.TARGET -> R.string.error_target
    Failure.DESTINATION -> R.string.error_destination
    Failure.PROCESS -> R.string.error_process
}
