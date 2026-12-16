package org.doctm.ui

import android.app.Application
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.doctm.DocApplication
import org.doctm.R
import org.doctm.data.LocalFiles
import org.doctm.data.SessionStore
import org.doctm.processing.Failure
import org.doctm.processing.MAX_BATCH_BYTES
import org.doctm.processing.MAX_PAGES
import org.doctm.processing.MAX_SOURCE_BYTES
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.OcrException
import org.doctm.processing.OcrLanguage
import org.doctm.processing.OcrProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.WorkflowEngine
import org.doctm.processing.scanAssignment
import org.doctm.processing.ScanEngine
import org.doctm.processing.ScanExport
import org.doctm.processing.ScanFormat
import org.doctm.processing.ScanPage

data class ScanState(
    val pages: List<ScanPage> = emptyList(),
    val selected: Int? = null,
    val camera: Boolean = false,
    val busy: Boolean = false,
    val completingSave: Boolean = false,
    val progress: Pair<Int, Int>? = null,
    val export: ScanExport? = null,
    @StringRes val message: Int? = null,
)

class ScanViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as DocApplication
    private val local = LocalFiles(application)
    val engine = ScanEngine()
    private val renderer = PdfRenderClient(app)
    private val workflows by lazy { WorkflowEngine(app, renderer) }
    private val mutable = MutableStateFlow(ScanState())
    val state = mutable.asStateFlow()
    private var session: SessionStore.Session? = null
    private var operation: Job? = null
    private var capture: File? = null
    private var ignoreCapture = false
    private var cleared = false
    private val inputUris = mutableListOf<Uri>()
    var pendingSave: File? = null

    private var current: ScanState
        get() = mutable.value
        set(value) { mutable.value = value }

    private fun workspace() = session ?: app.sessions.create().also { session = it }
    fun message(@StringRes label: Int?) { current = current.copy(message = label) }
    fun camera(open: Boolean) {
        if (!current.busy) current = current.copy(camera = open, message = null)
    }

    fun select(index: Int?) {
        if (!current.busy) current = current.copy(selected = index, message = null)
    }

    fun updatePage(update: (ScanPage) -> ScanPage) {
        val index = current.selected ?: return
        if (current.busy) return
        current = current.copy(pages = current.pages.toMutableList().apply { this[index] = update(this[index]) })
    }

    fun movePage(index: Int, delta: Int) {
        if (current.busy || index + delta !in current.pages.indices) return
        current = current.copy(pages = current.pages.toMutableList().apply { add(index + delta, removeAt(index)) })
    }

    fun removePage(index: Int) {
        if (current.busy) return
        val pages = current.pages.toMutableList()
        pages.removeAt(index).file.delete()
        current = current.copy(pages = pages, selected = null)
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || current.busy) return
        val pages = current.pages
        if (pages.size + uris.size > MAX_PAGES) {
            message(R.string.scan_page_limit)
            return
        }
        run {
            val folder = workspace().input
            val staged = mutableListOf<File>()
            try {
                val imported = withContext(Dispatchers.IO) {
                    var remaining = MAX_BATCH_BYTES - pages.sumOf { it.file.length() }
                    uris.mapIndexed { index, uri ->
                        if (remaining <= 0) throw ProcessingFailure(Failure.LIMIT)
                        val file = File(folder, UUID.randomUUID().toString())
                        staged.add(file)
                        remaining -= local.stage(uri, file, minOf(MAX_SOURCE_BYTES, remaining))
                        engine.open(file).also { progress(index + 1, uris.size) }
                    }
                }
                inputUris += uris
                current = current.copy(pages = pages + imported, camera = false, selected = pages.size)
            } finally {
                val kept = current.pages.map { it.file }.toSet()
                staged.filterNot { it in kept }.forEach { it.delete() }
            }
        }
    }

    fun beginCapture(): File? {
        if (current.busy || !current.camera) return null
        if (current.pages.size >= MAX_PAGES) {
            message(R.string.scan_page_limit)
            return null
        }
        return try {
            File(workspace().input, "${UUID.randomUUID()}.jpg").also {
                capture = it
                ignoreCapture = false
                current = current.copy(busy = true, message = null)
            }
        } catch (_: IOException) {
            message(R.string.error_write)
            null
        }
    }

    fun finishCapture(file: File, success: Boolean) {
        if (capture != file) {
            file.delete()
            return
        }
        capture = null
        if (cleared) {
            file.delete()
            closeWorkspace()
            return
        }
        val ignored = ignoreCapture
        current = current.copy(busy = false)
        if (!success || ignored) {
            file.delete()
            message(if (ignored) R.string.operation_cancelled else R.string.scan_capture_error)
            return
        }
        val pages = current.pages
        run {
            try {
                val page = withContext(Dispatchers.IO) {
                    if (file.length() > MAX_SOURCE_BYTES ||
                        file.length() + pages.sumOf { it.file.length() } > MAX_BATCH_BYTES
                    ) throw ProcessingFailure(Failure.LIMIT)
                    engine.open(file)
                }
                current = current.copy(pages = pages + page, camera = false, selected = pages.size)
            } finally {
                if (current.pages.none { it.file == file }) file.delete()
            }
        }
    }

    fun export(format: ScanFormat, assignmentLanguage: OcrLanguage? = null) {
        val pages = current.pages
        if (current.busy || pages.isEmpty()) return
        run {
            val directory = workspace().output
            try {
                val export = withContext(Dispatchers.IO) {
                    if (assignmentLanguage == null) engine.export(pages, format, directory) { progress(it, pages.size) }
                    else workflows.scanAssignment(engine, pages, directory, assignmentLanguage) { done, total ->
                        mutable.update { it.copy(progress = done to total) }
                    }
                }
                current = current.copy(export = export)
            } finally {
                if (current.export == null) directory.listFiles().orEmpty().forEach { it.deleteRecursively() }
            }
        }
    }

    fun backToPages() {
        if (current.busy) return
        session?.output?.listFiles().orEmpty().forEach { it.deleteRecursively() }
        current = current.copy(export = null, message = null)
    }

    fun save(file: File, uri: Uri) {
        if (current.busy || current.export == null || !file.isFile) return
        // Once the user chooses a destination, let its stream finish before leaving.
        run(saving = true) {
            withContext(Dispatchers.IO) { local.save(file, uri, inputUris) }
            message(R.string.saved)
        }
    }

    fun cancel() {
        if (current.completingSave) return
        if (capture != null) {
            ignoreCapture = true
            current = current.copy(camera = false)
        }
        operation?.cancel()
    }

    fun discard() {
        if (current.busy) return
        closeWorkspace()
        inputUris.clear()
        pendingSave = null
        current = ScanState()
    }

    private suspend fun progress(done: Int, total: Int) = withContext(Dispatchers.Main) {
        current = current.copy(progress = done to total)
    }

    private fun run(saving: Boolean = false, block: suspend () -> Unit) {
        if (current.busy) return
        current = current.copy(busy = true, completingSave = saving, message = null)
        operation = viewModelScope.launch {
            try {
                coroutineContext.ensureActive()
                block()
            } catch (error: CancellationException) {
                if (!cleared) message(R.string.operation_cancelled)
                throw error
            } catch (error: OcrException) {
                message(if (error.problem == OcrProblem.EMPTY) R.string.workflow_ocr_empty else R.string.ocr_engine_error)
            } catch (error: ProcessingFailure) {
                message(failureLabel(error.reason))
            } catch (_: IOException) {
                message(R.string.error_write)
            } catch (_: RuntimeException) {
                message(R.string.error_process)
            } finally {
                current = current.copy(busy = false, completingSave = false, progress = null)
                if (cleared && capture == null) closeWorkspace()
            }
        }
    }

    private fun closeWorkspace() {
        session?.let(app.sessions::close)
        session = null
    }

    override fun onCleared() {
        cleared = true
        val pending = operation
        CoroutineScope(Dispatchers.IO).launch {
            pending?.join()
            renderer.close()
        }
        if (capture == null && operation?.isCompleted != false) closeWorkspace()
    }
}
