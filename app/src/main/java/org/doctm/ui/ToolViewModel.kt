package org.doctm.ui

import android.app.Application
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
import org.doctm.processing.Export
import org.doctm.processing.Failure
import org.doctm.processing.ImageEngine
import org.doctm.processing.MAX_BATCH_BYTES
import org.doctm.processing.MAX_PAGES
import org.doctm.processing.MAX_SOURCE_BYTES
import org.doctm.processing.Options
import org.doctm.processing.PdfEngine
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.SourceImage

enum class Operation { IMPORT, PROCESS, SAVE }

data class ToolState(
    val sources: List<SourceImage> = emptyList(),
    val previewIndex: Int = 0,
    val result: Export? = null,
    val operation: Operation? = null,
    val pagesDone: Int? = null,
    val error: Failure? = null,
    val saved: Boolean = false,
)

class ToolViewModel(application: Application) : AndroidViewModel(application) {
    private val sessions = (application as DocApplication).sessions
    private val local = LocalFiles(application)
    private val images = ImageEngine()
    private val pdf = PdfEngine(images)
    private val mutable = MutableStateFlow(ToolState())
    val state = mutable.asStateFlow()

    private var session: SessionStore.Session? = null
    private var work: Job? = null
    private var originalUris: List<Uri> = emptyList()

    fun select(uris: List<Uri>) {
        if (uris.isEmpty()) return
        run(Operation.IMPORT) {
            if (uris.size > MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
            val active = withContext(Dispatchers.IO) { session ?: sessions.create().also { session = it } }
            val incoming = File(active.input, UUID.randomUUID().toString())
            val previous = mutable.value.sources.firstOrNull()?.file?.parentFile
            val previousExport = mutable.value.result?.file?.parentFile
            var committed = false
            try {
                val sources = withContext(Dispatchers.IO) {
                    if (!incoming.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    var remaining = MAX_BATCH_BYTES
                    uris.mapIndexed { index, uri ->
                        val file = File(incoming, "input-$index")
                        val bytes = local.stage(uri, file, minOf(remaining, MAX_SOURCE_BYTES))
                        remaining -= bytes
                        val info = images.inspect(file)
                        SourceImage(file, info, images.preview(file, info, if (uris.size == 1) 640 else 400), bytes)
                    }
                }
                originalUris = uris.toList()
                mutable.update { it.copy(sources = sources, previewIndex = 0, result = null) }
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
        val current = mutable.value
        val next = current.previewIndex + step
        if (current.operation != null || next !in current.sources.indices || current.result != null) return
        val sources = current.sources.toMutableList()
        val source = sources.removeAt(current.previewIndex)
        sources.add(next, source)
        mutable.update { it.copy(sources = sources.toList(), previewIndex = next) }
    }

    fun removePage() {
        val current = mutable.value
        if (current.operation != null || current.sources.size <= 1 || current.result != null) return
        run(Operation.IMPORT) {
            val removed = current.sources[current.previewIndex]
            val sources = current.sources - removed
            val index = current.previewIndex.coerceAtMost(sources.lastIndex)
            mutable.update { it.copy(sources = sources, previewIndex = index) }
            withContext(Dispatchers.IO) { removed.file.delete() }
        }
    }

    fun process(tool: Tool, options: Options) {
        val current = mutable.value
        if (current.sources.isEmpty() || current.result != null) return
        run(Operation.PROCESS) {
            val active = session ?: throw ProcessingFailure(Failure.PROCESS)
            val output = File(active.output, UUID.randomUUID().toString())
            var committed = false
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!output.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    if (tool == Tool.PDF) {
                        mutable.update { it.copy(pagesDone = 0) }
                        pdf.fromImages(current.sources, output, options) { done ->
                            mutable.update { it.copy(pagesDone = done) }
                        }
                    } else images.export(current.sources.first(), output, options)
                }
                mutable.update { it.copy(result = result) }
                committed = true
            } finally {
                if (!committed) withContext(NonCancellable + Dispatchers.IO) { output.deleteRecursively() }
            }
        }
    }

    fun save(destination: Uri) {
        val export = mutable.value.result ?: return
        run(Operation.SAVE) {
            withContext(Dispatchers.IO) { local.save(export.file, destination, originalUris) }
            mutable.update { it.copy(saved = true) }
        }
    }

    fun editAgain() {
        val output = mutable.value.result?.file?.parentFile ?: return
        run(Operation.IMPORT) {
            mutable.update { it.copy(result = null) }
            withContext(Dispatchers.IO) { output.deleteRecursively() }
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
        mutable.update { it.copy(operation = operation, error = null, saved = false) }
        work = viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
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
                mutable.update { it.copy(operation = null, pagesDone = null) }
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
