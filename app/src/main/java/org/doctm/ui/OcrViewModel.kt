package org.doctm.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import org.doctm.processing.Failure
import org.doctm.processing.ImageEngine
import org.doctm.processing.ImageInfo
import org.doctm.processing.MAX_SOURCE_BYTES
import org.doctm.processing.OCR_MAX_PAGES
import org.doctm.processing.OCR_MAX_PAGE_TEXT
import org.doctm.processing.OCR_MAX_TEXT
import org.doctm.processing.OcrException
import org.doctm.processing.OcrLanguage
import org.doctm.processing.OcrProblem
import org.doctm.processing.OcrProcessor
import org.doctm.processing.OcrProgress
import org.doctm.processing.OcrResult
import org.doctm.processing.OutputFormat
import org.doctm.processing.PDF_MAX_FILE_BYTES
import org.doctm.processing.PdfException
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.writeBounded

internal data class OcrInput(val file: File, val uri: Uri, val image: ImageInfo?, val pages: Int)

internal data class OcrState(
    val input: OcrInput? = null,
    val result: OcrResult? = null,
    val page: Int = 0,
    val operation: Operation? = null,
    val progress: OcrProgress? = null,
    val message: Int? = null,
)

internal class OcrViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as DocApplication).sessions
    private val local = LocalFiles(application)
    private val images = ImageEngine()
    private val pdf = PdfPages(application)
    private val renderer = PdfRenderClient(application)
    private val processor = OcrProcessor(application, renderer, pdf, images)
    private val mutable = MutableStateFlow(OcrState())
    val state = mutable.asStateFlow()
    private var session: SessionStore.Session? = null
    private var work: Job? = null

    fun pick(uri: Uri) = run(Operation.IMPORT) {
        val next = withContext(Dispatchers.IO) { store.create() }
        var kept = false
        try {
            val input = withContext(Dispatchers.IO) {
                val file = File(next.input, "source")
                val bytes = local.stage(uri, file, PDF_MAX_FILE_BYTES)
                val header = file.inputStream().use { it.readNBytesCompat(1024) }
                if (String(header, Charsets.ISO_8859_1).contains(Regex("%PDF-[0-9]\\.[0-9]"))) {
                    val pages = pdf.inspect(file, next.input)
                    if (pages.size > OCR_MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
                    OcrInput(file, uri, null, pages.size)
                } else {
                    if (bytes > MAX_SOURCE_BYTES) throw ProcessingFailure(Failure.LIMIT)
                    OcrInput(file, uri, images.inspect(file), 1)
                }
            }
            val old = session
            session = next
            kept = true
            mutable.value = OcrState(input = input, operation = Operation.IMPORT)
            withContext(NonCancellable + Dispatchers.IO) { old?.let(store::close) }
        } finally {
            if (!kept) withContext(NonCancellable + Dispatchers.IO) { store.close(next) }
        }
    }

    fun start(language: OcrLanguage, contrast: Boolean) {
        val input = state.value.input ?: return
        if (state.value.result != null) return
        run(Operation.PROCESS) {
            val active = session ?: throw ProcessingFailure(Failure.WRITE)
            val working = File(active.input, "ocr-${UUID.randomUUID()}")
            val output = File(active.output, "searchable.pdf")
            var kept = false
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!working.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    processor.process(input.file, input.image, working, output, language, contrast) { progress ->
                        mutable.update { it.copy(progress = progress) }
                    }
                }
                mutable.update { it.copy(result = result, page = 0) }
                kept = true
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    working.deleteRecursively()
                    if (!kept) output.delete()
                }
            }
        }
    }

    fun select(index: Int) {
        val current = state.value
        if (current.operation != null || index !in 0 until (current.input?.pages ?: 0)) return
        mutable.update { it.copy(page = index) }
    }

    fun edit(index: Int, text: String) {
        val result = state.value.result ?: return
        if (state.value.operation != null || index !in result.pages.indices || text.length > OCR_MAX_PAGE_TEXT) return
        val pages = result.pages.toMutableList().apply { this[index] = text }
        if (pages.sumOf(String::length) > OCR_MAX_TEXT) {
            message(R.string.error_limit)
            return
        }
        mutable.update { it.copy(result = result.copy(pages = pages), message = null) }
    }

    fun tryAgain() = run(Operation.IMPORT) {
        val file = state.value.result?.searchable
        mutable.update { it.copy(result = null, page = 0) }
        withContext(NonCancellable + Dispatchers.IO) { file?.delete() }
    }

    fun save(uri: Uri, searchable: Boolean) {
        val current = state.value
        val input = current.input ?: return
        val result = current.result ?: return
        run(Operation.SAVE) {
            withContext(Dispatchers.IO) {
                if (searchable) {
                    val file = result.searchable ?: throw ProcessingFailure(Failure.WRITE)
                    local.save(file, uri, listOf(input.uri))
                } else {
                    val active = session ?: throw ProcessingFailure(Failure.WRITE)
                    val text = File.createTempFile("ocr-", ".txt", active.output)
                    try {
                        writeBounded(text, OCR_MAX_TEXT.toLong() * 4 + OCR_MAX_PAGES * 2) { output ->
                            val writer = output.writer(Charsets.UTF_8)
                            result.pages.forEachIndexed { index, page ->
                                if (index > 0) writer.write("\n\n")
                                writer.write(page)
                            }
                            writer.flush()
                        }
                        local.save(text, uri, listOf(input.uri))
                    } finally {
                        text.delete()
                    }
                }
            }
            message(R.string.saved)
        }
    }

    suspend fun preview(input: OcrInput, index: Int): Bitmap? = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext null
        var temporary: File? = null
        try {
            val info = input.image
            if (info != null) return@withContext images.preview(input.file, info, 1050)
            temporary = File.createTempFile("preview-", ".png", active.input)
            renderer.render(PdfPageSource(input.file, index), temporary, 1050, OutputFormat.PNG, enlarge = false)
            BitmapFactory.decodeFile(temporary.path)
        } catch (_: PdfException) {
            null
        } catch (_: ProcessingFailure) {
            null
        } catch (_: IOException) {
            null
        } finally {
            temporary?.delete()
        }
    }

    fun cancel() {
        if (state.value.operation != Operation.SAVE) work?.cancel()
    }

    fun message(label: Int) { mutable.update { it.copy(message = label) } }

    private fun run(operation: Operation, action: suspend () -> Unit) {
        if (state.value.operation != null) return
        mutable.update { it.copy(operation = operation, message = null) }
        work = viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                message(R.string.operation_cancelled)
                throw error
            } catch (error: ProcessingFailure) {
                message(failureLabel(error.reason))
            } catch (error: PdfException) {
                message(when (error.problem) {
                    PdfProblem.INVALID -> R.string.pdf_invalid
                    PdfProblem.ENCRYPTED -> R.string.pdf_encrypted
                    PdfProblem.LIMIT -> R.string.pdf_limit
                    PdfProblem.RENDER -> R.string.pdf_render_error
                    PdfProblem.WRITE -> R.string.error_write
                })
            } catch (error: OcrException) {
                message(when (error.problem) {
                    OcrProblem.ENGINE -> R.string.ocr_engine_error
                    OcrProblem.EMPTY -> R.string.ocr_no_text
                })
            } catch (_: IOException) {
                message(if (operation == Operation.IMPORT) R.string.error_read else R.string.error_write)
            } catch (_: LinkageError) {
                message(R.string.ocr_engine_error)
            } catch (_: RuntimeException) {
                message(R.string.error_process)
            } finally {
                mutable.update { it.copy(operation = null, progress = null) }
            }
        }
    }

    override fun onCleared() {
        val pending = work
        CoroutineScope(Dispatchers.IO).launch {
            pending?.join()
            renderer.close()
            session?.let(store::close)
        }
    }

    private fun java.io.InputStream.readNBytesCompat(size: Int): ByteArray {
        val buffer = ByteArray(size)
        var count = 0
        while (count < size) {
            val read = read(buffer, count, size - count)
            if (read <= 0) break
            count += read
        }
        return buffer.copyOf(count)
    }
}
