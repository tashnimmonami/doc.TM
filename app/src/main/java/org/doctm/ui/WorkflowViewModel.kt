package org.doctm.ui

import android.app.Application
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.doctm.DocApplication
import org.doctm.R
import org.doctm.data.LocalFiles
import org.doctm.data.SessionStore
import org.doctm.data.WorkflowPreset
import org.doctm.processing.Failure
import org.doctm.processing.MAX_BATCH_BYTES
import org.doctm.processing.OcrException
import org.doctm.processing.OcrProblem
import org.doctm.processing.PDF_MAX_TOTAL_BYTES
import org.doctm.processing.ImageEngine
import org.doctm.processing.OutputFormat
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfException
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.Workflow
import org.doctm.processing.WorkflowEngine
import org.doctm.processing.WorkflowKind
import org.doctm.processing.WorkflowOutput
import org.doctm.processing.checkWorkingSpace

internal data class WorkflowInput(val file: File, val uri: Uri, val label: String)
internal data class WorkflowState(
    val inputs: List<WorkflowInput> = emptyList(),
    val output: WorkflowOutput? = null,
    val job: Operation? = null,
    val progress: Pair<Int, Int>? = null,
    val message: Int? = null,
)

internal class WorkflowViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as DocApplication
    private val local = LocalFiles(app)
    private val renderer = PdfRenderClient(app)
    private val engine = WorkflowEngine(app, renderer)
    private val mutable = MutableStateFlow(WorkflowState())
    val state = mutable.asStateFlow()
    val presets = app.preferences.workflows
    private var session: SessionStore.Session? = null
    private var work: Job? = null
    private var kind: WorkflowKind? = null
    var pendingSave: File? = null

    fun pick(uris: List<Uri>, requested: WorkflowKind) {
        if (uris.isEmpty()) return
        run(Operation.IMPORT) {
            if (uris.size > requested.fileLimit) throw ProcessingFailure(Failure.LIMIT)
            val next = withContext(Dispatchers.IO) { app.sessions.create() }
            var keep = false
            try {
                val staged = withContext(Dispatchers.IO) {
                    var remaining = if (requested.pdfInput) PDF_MAX_TOTAL_BYTES else MAX_BATCH_BYTES
                    checkWorkingSpace(next.input)
                    uris.mapIndexed { index, uri ->
                        if (remaining <= 0) throw ProcessingFailure(Failure.LIMIT)
                        val file = File(next.input, "source-${index + 1}")
                        remaining -= local.stage(uri, file, minOf(remaining, requested.inputLimit))
                        val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty().take(120)
                        progress(index + 1, uris.size)
                        WorkflowInput(file, uri, name)
                    }
                }
                val old = session
                session = next
                keep = true
                kind = requested
                mutable.value = WorkflowState(inputs = staged, job = Operation.IMPORT)
                withContext(NonCancellable + Dispatchers.IO) { old?.let(app.sessions::close) }
            } finally {
                if (!keep) withContext(NonCancellable + Dispatchers.IO) { app.sessions.close(next) }
            }
        }
    }

    fun move(index: Int, delta: Int) {
        if (state.value.job != null || state.value.output != null) return
        mutable.update { value ->
            if (index + delta !in value.inputs.indices) value
            else value.copy(inputs = value.inputs.toMutableList().apply { add(index + delta, removeAt(index)) })
        }
    }

    fun process(recipe: Workflow) {
        val active = session ?: return
        if (state.value.inputs.isEmpty() || state.value.output != null || kind != recipe.kind) return
        run(Operation.PROCESS) {
            val inputs = state.value.inputs.map(WorkflowInput::file)
            val directory = File(active.output, UUID.randomUUID().toString())
            var keep = false
            try {
                val output = withContext(Dispatchers.IO) {
                    if (!directory.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    engine.run(recipe, inputs, directory, ::progress)
                }
                mutable.update { it.copy(output = output) }
                keep = true
            } finally {
                if (!keep) withContext(NonCancellable + Dispatchers.IO) { directory.deleteRecursively() }
            }
        }
    }

    fun reset(clearInputs: Boolean = false) = run(Operation.IMPORT) {
        val active = session
        withContext(NonCancellable + Dispatchers.IO) {
            if (clearInputs) active?.let(app.sessions::close)
            else active?.output?.listFiles().orEmpty().forEach { it.deleteRecursively() }
        }
        if (clearInputs) {
            session = null
            kind = null
        }
        pendingSave = null
        mutable.update { it.copy(output = null, inputs = if (clearInputs) emptyList() else it.inputs) }
    }

    fun save(file: File, uri: Uri) {
        val output = state.value.output ?: return
        if (file !in output.files && file != output.archive) return
        run(Operation.SAVE) {
            withContext(Dispatchers.IO) { local.save(file, uri, state.value.inputs.map(WorkflowInput::uri)) }
            message(R.string.saved)
        }
    }

    suspend fun preview(file: File, kind: WorkflowKind, result: Boolean): WorkflowPreview? = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext null
        try {
            when {
                result && !kind.imageInput || kind.pdfInput -> {
                    val preview = File.createTempFile("workflow-preview-", ".png", active.input)
                    try {
                        renderer.render(PdfPageSource(file, 0), preview, 840, OutputFormat.PNG, enlarge = true)
                        BitmapFactory.decodeFile(preview.path)?.let(WorkflowPreview::Picture)
                    } finally { preview.delete() }
                }
                kind.textInput -> {
                    val prefix = file.reader(Charsets.UTF_8).use { reader ->
                        val chars = CharArray(1_200)
                        val read = reader.read(chars)
                        if (read > 0) String(chars, 0, read).removePrefix("\uFEFF") else ""
                    }
                    WorkflowPreview.Excerpt(prefix)
                }
                else -> {
                    val images = ImageEngine()
                    val image = try {
                        images.preview(file, images.inspect(file), 840)
                    } catch (error: ProcessingFailure) {
                        if (error.reason != Failure.UNSUPPORTED || kind != WorkflowKind.IMAGE) throw error
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(file.path, bounds)
                        if (bounds.outMimeType !in setOf("image/gif", "image/bmp") ||
                            bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192
                        ) throw error
                        val sample = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / 840).coerceAtLeast(1))
                        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                    }
                    image?.let(WorkflowPreview::Picture)
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: PdfException) {
            null
        } catch (_: ProcessingFailure) {
            null
        }
    }

    fun storePreset(name: String, recipe: Workflow) = run(Operation.SAVE) {
        val validName = name.trim().take(48)
        if (validName.isBlank()) {
            message(R.string.workflow_name_required)
            return@run
        }
        app.preferences.saveWorkflow(WorkflowPreset(validName, recipe))
        message(R.string.preference_saved)
    }

    fun deletePreset(name: String) = run(Operation.SAVE) {
        app.preferences.deleteWorkflow(name)
        message(R.string.preference_saved)
    }

    fun cancel() {
        if (state.value.job != Operation.SAVE) work?.cancel()
    }

    fun message(label: Int) { mutable.update { it.copy(message = label) } }
    private fun progress(done: Int, total: Int) { mutable.update { it.copy(progress = done to total) } }

    private fun run(operation: Operation, task: suspend () -> Unit) {
        if (state.value.job != null) return
        mutable.update { it.copy(job = operation, message = null) }
        work = viewModelScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                message(R.string.operation_cancelled)
                throw cancelled
            } catch (error: ProcessingFailure) {
                message(when (error.reason) {
                    Failure.SIGNED_PDF -> R.string.workflow_signed
                    Failure.UNSUPPORTED -> R.string.workflow_invalid
                    else -> failureLabel(error.reason)
                })
            } catch (error: OcrException) {
                message(if (error.problem == OcrProblem.EMPTY) R.string.workflow_ocr_empty else R.string.error_process)
            } catch (error: PdfException) {
                message(if (error.problem == PdfProblem.ENCRYPTED) R.string.workflow_locked else R.string.pdf_invalid)
            } catch (_: IOException) {
                message(if (operation == Operation.IMPORT) R.string.error_read else R.string.error_write)
            } catch (_: RuntimeException) {
                message(R.string.error_process)
            } finally {
                mutable.update { it.copy(job = null, progress = null) }
            }
        }
    }

    override fun onCleared() {
        val pending = work
        CoroutineScope(Dispatchers.IO).launch {
            pending?.join()
            renderer.close()
            session?.let(app.sessions::close)
        }
    }
}

internal sealed interface WorkflowPreview {
    data class Picture(val bitmap: Bitmap) : WorkflowPreview
    data class Excerpt(val text: String) : WorkflowPreview
}
