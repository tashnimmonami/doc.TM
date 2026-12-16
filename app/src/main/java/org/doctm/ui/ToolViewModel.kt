package org.doctm.ui

import android.app.Application
import android.graphics.Bitmap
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
import org.doctm.data.LocalFiles
import org.doctm.data.SessionStore
import org.doctm.processing.Failure
import org.doctm.processing.ImageBatch
import org.doctm.processing.ImageEngine
import org.doctm.processing.MAX_BATCH_BYTES
import org.doctm.processing.MAX_FILES
import org.doctm.processing.MAX_SOURCE_BYTES
import org.doctm.processing.Options
import org.doctm.processing.Outputs
import org.doctm.processing.PdfEngine
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.SourceImage

enum class Operation { IMPORT, PROCESS, SAVE }

data class ToolState(
    val sources: List<SourceImage> = emptyList(),
    val previewIndex: Int = 0,
    val outputs: Outputs? = null,
    val operation: Operation? = null,
    val progress: WorkProgress? = null,
    val cancelled: Boolean = false,
    val error: Failure? = null,
    val saved: Boolean = false,
)

data class WorkProgress(val done: Int, val total: Int)

class ToolViewModel(application: Application) : AndroidViewModel(application) {
    private val sessions = (application as DocApplication).sessions
    private val local = LocalFiles(application)
    private val images = ImageEngine()
    private val pdf = PdfEngine(images)
    private val imageBatch = ImageBatch(images)
    private val mutable = MutableStateFlow(ToolState())
    val state = mutable.asStateFlow()

    private var session: SessionStore.Session? = null
    private var work: Job? = null
    private var originalUris: List<Uri> = emptyList()

    fun select(uris: List<Uri>) {
        if (uris.isEmpty()) return
        run(Operation.IMPORT) {
            if (uris.size > MAX_FILES) throw ProcessingFailure(Failure.LIMIT)
            val active = withContext(Dispatchers.IO) { session ?: sessions.create().also { session = it } }
            val incoming = File(active.input, UUID.randomUUID().toString())
            val previous = mutable.value.sources.firstOrNull()?.file?.parentFile
            val previousExport = mutable.value.outputs?.items?.firstOrNull()?.file?.parentFile
            var committed = false
            try {
                val sources = withContext(Dispatchers.IO) {
                    if (!incoming.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    var remaining = MAX_BATCH_BYTES
                    mutable.update { it.copy(progress = WorkProgress(0, uris.size)) }
                    uris.mapIndexed { index, uri ->
                        val file = File(incoming, "input-$index")
                        val bytes = local.stage(uri, file, minOf(remaining, MAX_SOURCE_BYTES))
                        remaining -= bytes
                        val info = images.inspect(file)
                        val preview = images.preview(file, info, if (uris.size == 1) 640 else 256)
                        mutable.update { it.copy(progress = WorkProgress(index + 1, uris.size)) }
                        SourceImage(file, info, preview, bytes)
                    }
                }
                originalUris = uris.toList()
                mutable.update { it.copy(sources = sources, previewIndex = 0, outputs = null) }
                committed = true
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    if (committed) {
                        previous?.deleteRecursively()
                        previousExport?.deleteRecursively()
                    } else incoming.deleteRecursively()
                }
            }
        }
    }

    fun browse(index: Int) {
        if (index in mutable.value.sources.indices) mutable.update { it.copy(previewIndex = index) }
    }

    fun move(step: Int) {
        val index = mutable.value.previewIndex
        movePage(index, index + step)
    }

    fun movePage(from: Int, to: Int) {
        val current = mutable.value
        if (current.operation != null || current.outputs != null || from == to ||
            from !in current.sources.indices || to !in current.sources.indices
        ) return
        val sources = current.sources.toMutableList()
        val selected = sources[current.previewIndex]
        sources.add(to, sources.removeAt(from))
        mutable.update { it.copy(sources = sources.toList(), previewIndex = sources.indexOf(selected)) }
    }

    fun removePage() {
        val current = mutable.value
        if (current.operation != null || current.sources.size <= 1 || current.outputs != null) return
        run(Operation.IMPORT) {
            val removed = current.sources[current.previewIndex]
            val sources = current.sources - removed
            val index = current.previewIndex.coerceAtMost(sources.lastIndex)
            mutable.update { it.copy(sources = sources, previewIndex = index) }
            withContext(NonCancellable + Dispatchers.IO) { removed.file.delete() }
        }
    }

    fun process(tool: Tool, options: Options) {
        val current = mutable.value
        if (current.sources.isEmpty() || current.outputs != null) return
        run(Operation.PROCESS) {
            val active = session ?: throw ProcessingFailure(Failure.PROCESS)
            val output = File(active.output, UUID.randomUUID().toString())
            var committed = false
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!output.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    fun progress(done: Int) {
                        mutable.update { it.copy(progress = WorkProgress(done, current.sources.size)) }
                    }
                    if (tool == Tool.PDF) {
                        progress(0)
                        Outputs(listOf(pdf.fromImages(current.sources, output, options, ::progress)))
                    } else if (tool == Tool.FORM_READY) {
                        Outputs(listOf(images.export(current.sources.single(), output, options, allowPdf = true)))
                    } else {
                        if (current.sources.size > 1) progress(0)
                        imageBatch.process(current.sources, output, options) { done ->
                            if (current.sources.size > 1) progress(done)
                        }
                    }
                }
                mutable.update { it.copy(outputs = result, previewIndex = 0) }
                committed = true
            } finally {
                if (!committed) withContext(NonCancellable + Dispatchers.IO) { output.deleteRecursively() }
            }
        }
    }

    suspend fun editPreview(source: SourceImage, options: Options): Bitmap? = withContext(Dispatchers.Default) {
        try {
            images.editPreview(source, options)
        } catch (_: ProcessingFailure) {
            null
        }
    }

    fun save(destination: Uri, name: String) {
        val outputs = mutable.value.outputs ?: return
        val file = outputs.archive?.takeIf { it.name == name }
            ?: outputs.items.firstOrNull { it.file.name == name }?.file ?: return
        run(Operation.SAVE) {
            withContext(Dispatchers.IO) { local.save(file, destination, originalUris) }
            mutable.update { it.copy(saved = true) }
        }
    }

    fun editAgain() {
        val output = mutable.value.outputs?.items?.firstOrNull()?.file?.parentFile ?: return
        run(Operation.IMPORT) {
            mutable.update { it.copy(outputs = null) }
            withContext(NonCancellable + Dispatchers.IO) { output.deleteRecursively() }
        }
    }

    fun discard() {
        run(Operation.IMPORT) {
            val active = session
            mutable.value = ToolState(operation = Operation.IMPORT)
            originalUris = emptyList()
            withContext(NonCancellable + Dispatchers.IO) {
                active?.let(sessions::close)
                session = null
            }
        }
    }

    fun cancel() {
        if (mutable.value.operation != Operation.SAVE) work?.cancel()
    }

    private fun run(operation: Operation, action: suspend () -> Unit) {
        if (mutable.value.operation != null) return
        mutable.update { it.copy(operation = operation, error = null, saved = false, cancelled = false) }
        work = viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                mutable.update { it.copy(cancelled = true) }
                throw error
            } catch (error: ProcessingFailure) {
                mutable.update { it.copy(error = error.reason) }
            } catch (_: IOException) {
                val reason = if (operation == Operation.IMPORT) Failure.READ else Failure.WRITE
                mutable.update { it.copy(error = reason) }
            } catch (_: SecurityException) {
                mutable.update { it.copy(error = Failure.DESTINATION) }
            } catch (_: IllegalArgumentException) {
                mutable.update { it.copy(error = Failure.UNSUPPORTED) }
            } finally {
                mutable.update { it.copy(operation = null, progress = null) }
            }
        }
    }

    override fun onCleared() {
        val pending = work
        CoroutineScope(Dispatchers.IO).launch {
            pending?.join()
            session?.let(sessions::close)
        }
    }
}
