package org.doctm.ui

import android.Manifest
import androidx.camera.core.ImageCapture
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.doctm.R
import org.doctm.data.exportShareIntent
import org.doctm.data.PickImages
import org.doctm.data.SaveDocument
import org.doctm.processing.ImageEngine
import org.doctm.processing.MAX_PAGES
import org.doctm.processing.ScanCorners
import org.doctm.processing.ScanExport
import org.doctm.processing.ScanFilter
import org.doctm.processing.OcrLanguage
import org.doctm.processing.ScanFormat
import org.doctm.processing.ScanPage
import org.doctm.processing.ScanPoint
import org.doctm.processing.ScanVision
import org.doctm.processing.previewScanPdf
import kotlin.math.roundToInt

@Composable
fun ScanScreen(model: ScanViewModel, back: () -> Unit, assignment: Boolean = false) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun hasCameraPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    var language by rememberSaveable { mutableStateOf(OcrLanguage.ENGLISH) }
    var granted by remember { mutableStateOf(hasCameraPermission()) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var auto by rememberSaveable { mutableStateOf(false) }
    var flash by rememberSaveable { mutableStateOf(ImageCapture.FLASH_MODE_OFF) }
    var confirmExit by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasCameraPermission() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        denied = !it
        if (it) model.camera(true)
    }
    val picker = rememberLauncherForActivityResult(PickImages(), model::import)
    val saveCallback: (Uri?) -> Unit = { uri ->
        val file = model.pendingSave
        model.pendingSave = null
        if (uri != null && file != null) model.save(file, uri)
    }
    val pdfSaver = rememberLauncherForActivityResult(SaveDocument(ScanFormat.PDF.mime), saveCallback)
    val jpgSaver = rememberLauncherForActivityResult(SaveDocument(ScanFormat.JPEG.mime), saveCallback)
    val pngSaver = rememberLauncherForActivityResult(SaveDocument(ScanFormat.PNG.mime), saveCallback)
    val zipSaver = rememberLauncherForActivityResult(SaveDocument("application/zip"), saveCallback)

    fun startCamera() {
        if (hasCameraPermission()) {
            granted = true
            denied = false
            model.camera(true)
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    fun navigateBack() {
        when {
            state.busy -> model.cancel()
            state.export != null -> model.backToPages()
            state.selected != null -> model.select(null)
            state.camera -> model.camera(false)
            state.pages.isNotEmpty() -> confirmExit = true
            else -> back()
        }
    }

    fun save(file: File, mime: String) {
        model.pendingSave = file
        try {
            when (mime) {
                ScanFormat.PDF.mime -> pdfSaver.launch(file.name)
                ScanFormat.JPEG.mime -> jpgSaver.launch(file.name)
                ScanFormat.PNG.mime -> pngSaver.launch(file.name)
                else -> zipSaver.launch(file.name)
            }
        } catch (_: RuntimeException) {
            model.pendingSave = null
            model.message(R.string.error_destination)
        }
    }

    fun share(file: File, mime: String) {
        try {
            context.startActivity(Intent.createChooser(exportShareIntent(context, file, mime), null))
        } catch (_: RuntimeException) {
            model.message(R.string.share_error)
        }
    }

    BackHandler(onBack = ::navigateBack)
    val activePage = state.selected?.let { state.pages[it] }
    val export = state.export
    key(export != null, activePage?.file, state.camera) {
        CompositionLocalProvider(LocalContentColor provides DocColors.Text) {
            ToolPage(if (assignment) R.string.workflow_scan else R.string.scan_document, ::navigateBack, DocColors.Pink) {
                if (assignment && state.pages.isEmpty() && !state.camera) {
                    Text(stringResource(R.string.workflow_scan_help), color = DocColors.Muted)
                }
                state.message?.let {
                    Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (state.busy) {
                    val progress = state.progress
                    if (progress == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(if (state.completingSave) R.string.scan_saving else R.string.scan_working))
                    } else {
                        LinearProgressIndicator({ progress.first.toFloat() / progress.second }, Modifier.fillMaxWidth())
                        Text(stringResource(R.string.scan_progress, progress.first, progress.second))
                    }
                    if (!state.completingSave) ScanAction(R.string.cancel, model::cancel)
                }
                when {
                    export != null -> key(export) {
                        ScanResult(export, state.pages.size, state.busy, ::save, ::share)
                        ScanAction(R.string.scan_edit_pages, model::backToPages, enabled = !state.busy)
                        ScanAction(R.string.discard, { confirmDiscard = true }, enabled = !state.busy)
                    }
                    activePage != null -> key(activePage.file) {
                        Text(stringResource(R.string.scan_page, requireNotNull(state.selected) + 1),
                            style = MaterialTheme.typography.titleMedium)
                        ScanEditor(activePage, model)
                    }
                    else -> {
                        val canAdd = !state.busy && state.pages.size < MAX_PAGES
                        if (state.camera && granted) {
                            ScanCamera(model, state.busy, auto, { auto = it }, flash, { flash = it })
                        } else {
                            Button(onClick = ::startCamera, enabled = canAdd,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.scan_open_camera))
                            }
                        }
                        ScanAction(R.string.scan_import, {
                            picker.launch(arrayOf("image/jpeg", "image/png", "image/webp"))
                        }, canAdd)
                        if (!granted && (denied || state.camera)) {
                            Text(stringResource(R.string.scan_permission_denied), color = DocColors.Muted)
                            ScanAction(R.string.scan_app_settings, {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)))
                            }, !state.busy)
                        }
                        if (state.pages.size >= MAX_PAGES) Text(stringResource(R.string.scan_page_limit))
                        if (state.pages.isNotEmpty()) {
                            if (state.camera) ScanAction(R.string.scan_edit_pages, { model.camera(false) }, !state.busy)
                            else ScanPages(state, model, assignment, language, { language = it }) { confirmDiscard = true }
                        }
                    }
                }
            }
        }
    }

    if (confirmExit || confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmExit = false; confirmDiscard = false },
            title = { Text(stringResource(R.string.discard_question)) },
            text = { Text(stringResource(R.string.discard_help)) },
            confirmButton = {
                TextButton(onClick = {
                    val exit = confirmExit
                    confirmExit = false
                    confirmDiscard = false
                    model.discard()
                    if (exit) back()
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false; confirmDiscard = false },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun ScanPages(
    state: ScanState, model: ScanViewModel, assignment: Boolean, language: OcrLanguage,
    selectLanguage: (OcrLanguage) -> Unit, discard: () -> Unit,
) {
    Text(stringResource(R.string.scan_pages, state.pages.size), style = MaterialTheme.typography.titleMedium)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(state.pages, key = { _, page -> page.file.name }) { index, page ->
            val thumbnail by loadScanBitmap(page) { model.engine.render(page, 240) }
            Column(Modifier.width(148.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = stringResource(R.string.scan_edit_page, index + 1)
                Box(Modifier.fillMaxWidth().height(104.dp).background(DocColors.Surface)
                    .clickable(enabled = !state.busy, onClickLabel = label, role = Role.Button) { model.select(index) }) {
                    thumbnail.bitmap?.let { bitmap ->
                        Image(remember(bitmap) { bitmap.asImageBitmap() }, label, Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit)
                    } ?: Text(label, Modifier.padding(8.dp))
                }
                ScanAction(R.string.scan_edit_page, { model.select(index) }, !state.busy, index + 1)
                ScanAction(R.string.scan_move_up, { model.movePage(index, -1) }, !state.busy && index > 0, index + 1)
                ScanAction(R.string.scan_move_down, { model.movePage(index, 1) },
                    !state.busy && index < state.pages.lastIndex, index + 1)
            }
        }
    }
    Text(stringResource(R.string.scan_export), style = MaterialTheme.typography.titleMedium)
    if (assignment && !state.busy) {
        WorkflowLanguages(language, selectLanguage)
        ScanAction(R.string.workflow_scan_export, { model.export(ScanFormat.PDF, language) })
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (format in ScanFormat.entries) {
            val label = when (format) {
                ScanFormat.PDF -> R.string.scan_export_pdf
                ScanFormat.JPEG -> R.string.scan_export_jpg
                ScanFormat.PNG -> R.string.scan_export_png
            }
            ScanAction(label, { model.export(format) }, !state.busy)
        }
    }
    ScanAction(R.string.discard, discard, !state.busy)
}

@Composable
private fun ScanEditor(page: ScanPage, model: ScanViewModel) {
    var corrected by rememberSaveable { mutableStateOf(false) }
    var coordinates by rememberSaveable { mutableStateOf(false) }
    var corner by rememberSaveable { mutableStateOf(0) }
    val vision by produceState(false) { value = withContext(Dispatchers.Default) { ScanVision.available } }
    val original by loadScanBitmap(page.file) { model.engine.original(page) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!corrected, { corrected = false }, { Text(stringResource(R.string.scan_corners)) },
            modifier = Modifier.heightIn(min = 48.dp))
        FilterChip(corrected, { corrected = true }, { Text(stringResource(R.string.scan_corrected)) },
            modifier = Modifier.heightIn(min = 48.dp))
    }
    if (corrected) {
        val rendered by loadScanBitmap(page) { model.engine.render(page, 1100) }
        ScanPreview(rendered, R.string.edit_preview)
    } else {
        original.bitmap?.let {
            CornerEditor(it, page.corners) { index, point ->
                model.updatePage { current -> current.copy(corners = current.corners.move(index, point)) }
            }
        } ?: ScanPreview(original, R.string.source_preview)
        Text(stringResource(R.string.scan_drag_corners), color = DocColors.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanAction(R.string.scan_full_image, { model.updatePage { it.copy(corners = ScanCorners.Full) } })
            ScanAction(R.string.scan_adjust_coordinates, { coordinates = !coordinates })
        }
        if (coordinates) {
            val labels = listOf(R.string.scan_top_left, R.string.scan_top_right, R.string.scan_bottom_right, R.string.scan_bottom_left)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { index, label ->
                    FilterChip(corner == index, { corner = index }, { Text(stringResource(label)) },
                        modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            val point = page.corners.points[corner]
            val horizontal = stringResource(R.string.scan_horizontal, (point.x * 100).roundToInt())
            val vertical = stringResource(R.string.scan_vertical, (point.y * 100).roundToInt())
            Text(horizontal)
            Slider(point.x, { x -> model.updatePage { it.copy(corners = it.corners.move(corner, ScanPoint(x, point.y))) } },
                Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = horizontal })
            Text(vertical)
            Slider(point.y, { y -> model.updatePage { it.copy(corners = it.corners.move(corner, ScanPoint(point.x, y))) } },
                Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = vertical })
        }
    }
    ScanAction(R.string.rotate, {
        model.updatePage { it.copy(rotation = (it.rotation + 90) % 360) }
        corrected = true
    }, true, page.rotation)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (filter in ScanFilter.entries) {
            val label = when (filter) {
                ScanFilter.COLOR -> R.string.scan_color
                ScanFilter.GRAYSCALE -> R.string.scan_grayscale
                ScanFilter.BLACK_WHITE -> R.string.scan_bw
                ScanFilter.CONTRAST -> R.string.scan_contrast
            }
            FilterChip(page.filter == filter, {
                model.updatePage { it.copy(filter = filter) }
                corrected = true
            }, { Text(stringResource(label)) }, enabled = filter == ScanFilter.COLOR || vision,
                modifier = Modifier.heightIn(min = 48.dp))
        }
    }
    ScanSwitch(R.string.scan_shadows, page.shadows, vision) {
        model.updatePage { page -> page.copy(shadows = it) }
        corrected = true
    }
    Button(onClick = { model.select(null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(R.string.scan_done))
    }
    var remove by rememberSaveable { mutableStateOf(false) }
    ScanAction(R.string.remove_page, { remove = true })
    if (remove) {
        AlertDialog(
            onDismissRequest = { remove = false },
            title = { Text(stringResource(R.string.remove_page_question)) },
            text = { Text(stringResource(R.string.remove_page_help)) },
            confirmButton = {
                TextButton(onClick = { model.state.value.selected?.let(model::removePage) },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.remove_page)) }
            },
            dismissButton = {
                TextButton(onClick = { remove = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun CornerEditor(bitmap: Bitmap, corners: ScanCorners, move: (Int, ScanPoint) -> Unit) {
    val currentCorners by rememberUpdatedState(corners)
    val moveCorner by rememberUpdatedState(move)
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val handleRadius = 24.dp
    Box(Modifier.fillMaxWidth().height(300.dp).background(DocColors.Surface)) {
        Image(image, stringResource(R.string.source_preview), Modifier.fillMaxSize().padding(handleRadius),
            contentScale = ContentScale.Fit)
        Canvas(Modifier.fillMaxSize().pointerInput(bitmap) {
            var picked: Int? = null
            var location = Offset.Zero
            val radius = handleRadius.toPx()
            val scale = minOf((size.width - 2 * radius) / bitmap.width, (size.height - 2 * radius) / bitmap.height)
            if (scale <= 0f) return@pointerInput
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            val origin = Offset((size.width - width) / 2, (size.height - height) / 2)
            detectDragGestures(
                onDragStart = { start ->
                    val points = currentCorners.points.map { origin + Offset(it.x * width, it.y * height) }
                    picked = points.indices.minBy { (points[it] - start).getDistance() }
                        .takeIf { (points[it] - start).getDistance() <= radius }
                    location = picked?.let { points[it] } ?: start
                },
                onDragEnd = { picked = null },
                onDragCancel = { picked = null },
            ) { change, amount ->
                picked?.let {
                    change.consume()
                    location += amount
                    moveCorner(it, ScanPoint((location.x - origin.x) / width, (location.y - origin.y) / height))
                }
            }
        }) {
            val inset = handleRadius.toPx()
            val scale = minOf((size.width - 2 * inset) / bitmap.width, (size.height - 2 * inset) / bitmap.height)
            if (scale <= 0f) return@Canvas
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            drawBoundary(corners, Offset((size.width - width) / 2, (size.height - height) / 2), width, height, handles = true)
        }
    }
}

@Composable
private fun ScanResult(export: ScanExport, count: Int, busy: Boolean,
    save: (File, String) -> Unit, share: (File, String) -> Unit) {
    var index by rememberSaveable { mutableStateOf(0) }
    val isPdf = export.format == ScanFormat.PDF
    val file = if (isPdf) export.files.first() else export.files[index]
    val preview by loadScanBitmap(file to index) {
        if (isPdf) {
            if (index == 0) requireNotNull(export.pdfPreview) else previewScanPdf(file, index, count)
        } else {
            val engine = ImageEngine()
            engine.preview(file, engine.inspect(file), 1100)
        }
    }
    Text(stringResource(R.string.scan_export_page, index + 1, count), style = MaterialTheme.typography.titleMedium)
    ScanPreview(preview, R.string.result_preview)
    val context = LocalContext.current
    Text(stringResource(R.string.scan_result_size, file.extension.uppercase(java.util.Locale.ROOT),
        Formatter.formatShortFileSize(context, file.length())), color = DocColors.Muted)
    if (count > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanAction(R.string.scan_previous, { index-- }, !busy && index > 0)
            ScanAction(R.string.scan_next, { index++ }, !busy && index + 1 < count)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ScanAction(if (isPdf) R.string.scan_save_pdf else R.string.save_image, { save(file, export.format.mime) }, !busy)
        ScanAction(if (isPdf) R.string.scan_share_pdf else R.string.share_image, { share(file, export.format.mime) }, !busy)
    }
    export.archive?.let { archive ->
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScanAction(R.string.save_batch, { save(archive, "application/zip") }, !busy)
            ScanAction(R.string.share_batch, { share(archive, "application/zip") }, !busy)
        }
    }
}

private data class ScanBitmap(val bitmap: Bitmap? = null, val failed: Boolean = false)

@Composable
private fun loadScanBitmap(request: Any, render: () -> Bitmap) = key(request) {
    produceState(ScanBitmap()) {
        try {
            delay(90)
            value = ScanBitmap(withContext(Dispatchers.IO) { render() })
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            value = ScanBitmap(failed = true)
        }
    }
}

@Composable
private fun ScanPreview(preview: ScanBitmap, label: Int) {
    val bitmap = preview.bitmap
    if (bitmap == null) {
        Text(stringResource(if (preview.failed) R.string.error_process else R.string.scan_preview_pending))
    } else {
        Image(remember(bitmap) { bitmap.asImageBitmap() }, stringResource(label),
            Modifier.fillMaxWidth().height(300.dp).background(DocColors.Surface), contentScale = ContentScale.Fit)
    }
}

@Composable
private fun ScanAction(label: Int, click: () -> Unit, enabled: Boolean = true, vararg args: Any) {
    OutlinedButton(click, modifier = Modifier.heightIn(min = 48.dp), enabled = enabled) {
        Text(if (args.isEmpty()) stringResource(label) else stringResource(label, *args))
    }
}
