package org.doctm.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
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
import org.doctm.processing.AdvancedOperation
import org.doctm.processing.AdvancedPdf
import org.doctm.processing.AdvancedPdfException
import org.doctm.processing.AdvancedPdfInfo
import org.doctm.processing.AdvancedProblem
import org.doctm.processing.OutputFormat
import org.doctm.processing.PDF_MAX_FILE_BYTES
import org.doctm.processing.PdfEditRequest
import org.doctm.processing.PdfException
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.ProcessingFailure

internal data class PrivacyPdfSource(val file: File, val uri: Uri, val info: AdvancedPdfInfo)
internal data class PrivacyPdfState(
    val source: PrivacyPdfSource? = null,
    val output: File? = null,
    val protected: Boolean = false,
    val job: Operation? = null,
    val progress: WorkProgress? = null,
    val message: Int? = null,
)

internal class AdvancedPdfViewModel(app: Application) : AndroidViewModel(app) {
    private val sessions = (app as DocApplication).sessions
    private val local = LocalFiles(app)
    private val renderer = PdfRenderClient(app)
    private val engine = AdvancedPdf(PdfPages(app), renderer) { app.assets.open("ocr/NotoSans-Regular.ttf") }
    private val mutable = MutableStateFlow(PrivacyPdfState())
    val state = mutable.asStateFlow()
    private var session: SessionStore.Session? = null
    private var work: Job? = null

    fun pick(uri: Uri) = run(Operation.IMPORT) {
        val next = withContext(Dispatchers.IO) { sessions.create() }
        var keep = false
        try {
            val source = withContext(Dispatchers.IO) {
                val input = File(next.input, "source.pdf")
                local.stage(uri, input, PDF_MAX_FILE_BYTES)
                PrivacyPdfSource(input, uri, engine.inspect(input, next.input))
            }
            val old = session
            session = next
            keep = true
            mutable.value = PrivacyPdfState(source = source, job = Operation.IMPORT)
            withContext(NonCancellable + Dispatchers.IO) { old?.let(sessions::close) }
        } finally {
            if (!keep) withContext(NonCancellable + Dispatchers.IO) { sessions.close(next) }
        }
    }

    fun export(request: PdfEditRequest, password: String) {
        val current = state.value
        val source = current.source ?: return
        val active = session ?: return
        if (current.output != null) return
        run(Operation.PROCESS) {
            val output = File(active.output, "doc-edited.pdf")
            var keep = false
            try {
                withContext(Dispatchers.IO) {
                    engine.export(source.file, output, active.input, request, password) { done, total ->
                        mutable.update { it.copy(progress = WorkProgress(done, total)) }
                    }
                }
                mutable.update { it.copy(output = output, protected = request.operation == AdvancedOperation.PROTECT) }
                keep = true
            } finally {
                if (!keep) withContext(NonCancellable + Dispatchers.IO) { output.delete() }
            }
        }
    }

    fun save(uri: Uri) {
        val current = state.value
        val output = current.output ?: return
        val source = current.source ?: return
        run(Operation.SAVE) {
            withContext(Dispatchers.IO) { local.save(output, uri, listOf(source.uri)) }
            message(R.string.saved)
        }
    }

    fun editAgain() = run(Operation.IMPORT) {
        val output = state.value.output
        mutable.update { it.copy(output = null, protected = false) }
        withContext(NonCancellable + Dispatchers.IO) { output?.delete() }
    }

    suspend fun preview(file: File, page: Int): Bitmap? = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext null
        var temporary: File? = null
        try {
            temporary = File.createTempFile("advanced-preview-", ".png", active.input)
            renderer.render(PdfPageSource(file, page), temporary, 1080, OutputFormat.PNG, enlarge = true)
            BitmapFactory.decodeFile(temporary.path)
        } catch (_: IOException) {
            null
        } catch (_: PdfException) {
            null
        } finally {
            temporary?.delete()
        }
    }

    fun cancel() {
        if (state.value.job != Operation.SAVE) work?.cancel()
    }

    fun message(label: Int) { mutable.update { it.copy(message = label) } }

    private fun run(operation: Operation, action: suspend () -> Unit) {
        if (state.value.job != null) return
        mutable.update { it.copy(job = operation, message = null) }
        work = viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                message(R.string.operation_cancelled)
                throw error
            } catch (error: AdvancedPdfException) {
                message(when (error.problem) {
                    AdvancedProblem.PASSWORD -> R.string.advanced_password_error
                    AdvancedProblem.OWNER_REQUIRED -> R.string.advanced_owner_error
                    AdvancedProblem.SIGNED -> R.string.advanced_signed_warning
                    AdvancedProblem.FORM -> R.string.advanced_form_error
                    AdvancedProblem.PLACEMENT -> R.string.advanced_placement_error
                    AdvancedProblem.TEXT -> R.string.advanced_text_error
                    AdvancedProblem.PAGE_SIZE -> R.string.advanced_page_size_error
                })
            } catch (error: ProcessingFailure) {
                message(failureLabel(error.reason))
            } catch (error: PdfException) {
                message(when (error.problem) {
                    PdfProblem.INVALID -> R.string.pdf_invalid
                    PdfProblem.ENCRYPTED -> R.string.advanced_wrong_password
                    PdfProblem.LIMIT -> R.string.pdf_limit
                    PdfProblem.RENDER -> R.string.pdf_render_error
                    PdfProblem.WRITE -> R.string.error_write
                })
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
            session?.let(sessions::close)
        }
    }
}
