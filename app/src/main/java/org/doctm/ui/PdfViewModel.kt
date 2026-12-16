package org.doctm.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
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
import org.doctm.processing.OutputFormat
import org.doctm.processing.PDF_MAX_EXPORTS
import org.doctm.processing.PDF_MAX_FILES
import org.doctm.processing.PDF_MAX_FILE_BYTES
import org.doctm.processing.PDF_MAX_OUTPUT_BYTES
import org.doctm.processing.PDF_MAX_PAGES
import org.doctm.processing.PDF_MAX_TOTAL_BYTES
import org.doctm.processing.PdfCompression
import org.doctm.processing.PdfCompressionMethod
import org.doctm.processing.SizeTarget
import org.doctm.processing.PdfException
import org.doctm.processing.PdfPageInfo
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.Pixels
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.writeExportArchive

data class PdfItem(
    val id: Long,
    val document: Int,
    val source: PdfPageSource,
    val info: PdfPageInfo,
)

data class PdfResult(
    val file: File,
    val mime: String,
    val bytes: Long = file.length(),
    val pages: Int? = null,
    val pixels: Pixels? = null,
    val compression: PdfCompressionMethod? = null,
)

data class PdfState(
    val documents: Int = 0,
    val bytes: Long = 0,
    val pages: List<PdfItem> = emptyList(),
    val active: Long? = null,
    val selected: Set<Long> = emptySet(),
    val job: Operation? = null,
    val progress: WorkProgress? = null,
    val results: List<PdfResult> = emptyList(),
    val archive: PdfResult? = null,
    val error: PdfProblem? = null,
    val fileError: Failure? = null,
    val cancelled: Boolean = false,
    val saved: Boolean = false,
)

class PdfViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as DocApplication).sessions
    private val local = LocalFiles(application)
    private val editor = PdfPages(application)
    private val renderer = PdfRenderClient(application)
    private val thumbnails = object : LruCache<PdfPageSource, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: PdfPageSource, value: Bitmap): Int = value.allocationByteCount
    }
    private val mutable = MutableStateFlow(PdfState())
    val state = mutable.asStateFlow()

    @Volatile private var session: SessionStore.Session? = null
    private var job: Job? = null
    private var originals: List<Uri> = emptyList()
    private var nextId = 0L

    fun add(uris: List<Uri>, replace: Boolean = false) {
        if (uris.isEmpty()) return
        val old = if (replace) PdfState() else state.value
        val inputs = uris.distinct().filterNot { !replace && it in originals }
        if (inputs.isEmpty()) return
        run(Operation.IMPORT) {
            if (old.documents + inputs.size > PDF_MAX_FILES) throw PdfException(PdfProblem.LIMIT)
            val activeSession = withContext(Dispatchers.IO) { session ?: store.create().also { session = it } }
            val inputDir = File(activeSession.input, UUID.randomUUID().toString())
            var committed = false
            var stagedBytes = old.bytes
            try {
                val pages = withContext(Dispatchers.IO) {
                    if (!inputDir.mkdir()) throw ProcessingFailure(Failure.WRITE)
                    buildList {
                        for ((index, uri) in inputs.withIndex()) {
                            val file = File(inputDir, "source-$index.pdf")
                            stagedBytes += local.stage(uri, file, minOf(PDF_MAX_FILE_BYTES, PDF_MAX_TOTAL_BYTES - stagedBytes))
                            val info = editor.inspect(file, inputDir)
                            if (old.pages.size + this.size + info.size > PDF_MAX_PAGES) throw PdfException(PdfProblem.LIMIT)
                            addAll(info.mapIndexed { page, data ->
                                PdfItem(nextId++, old.documents + index + 1, PdfPageSource(file, page), data)
                            })
                            mutable.update { it.copy(progress = WorkProgress(index + 1, inputs.size)) }
                        }
                    }
                }
                originals = if (replace) inputs else originals + inputs
                mutable.update {
                    it.copy(documents = old.documents + inputs.size, bytes = stagedBytes, pages = old.pages + pages,
                        active = old.active ?: pages.first().id, selected = old.selected, results = emptyList(), archive = null)
                }
                committed = true
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    if (committed && replace) {
                        activeSession.input.listFiles().orEmpty().filter { it.isDirectory && it != inputDir }
                            .forEach(File::deleteRecursively)
                        thumbnails.evictAll()
                    }
                    if (!committed) inputDir.deleteRecursively()
                }
            }
        }
    }

    fun focus(id: Long) = mutable.update { it.copy(active = id) }

    fun select(id: Long) = mutable.update {
        it.copy(active = id, selected = if (id in it.selected) it.selected - id else it.selected + id)
    }

    fun clearSelection() = mutable.update { it.copy(selected = emptySet()) }

    fun move(id: Long, to: Int) {
        val old = state.value
        if (old.job != null || old.results.isNotEmpty() || to !in old.pages.indices) return
        val from = old.pages.indexOfFirst { it.id == id }
        if (from < 0 || from == to) return
        val pages = old.pages.toMutableList()
        val page = pages.removeAt(from)
        pages.add(to, page)
        mutable.update { it.copy(pages = pages) }
    }

    fun rotate(id: Long) = edit(id) { pages, index ->
        val page = pages[index]
        pages[index] = page.copy(source = page.source.copy(turn = (page.source.turn + 90) % 360))
    }

    fun duplicate(id: Long) = edit(id) { pages, index ->
        if (pages.size < PDF_MAX_PAGES) pages.add(index + 1, pages[index].copy(id = nextId++))
    }

    fun remove(id: Long) = edit(id) { pages, index ->
        if (pages.size > 1) pages.removeAt(index)
    }

    private fun edit(id: Long, action: (MutableList<PdfItem>, Int) -> Unit) {
        val old = state.value
        if (old.job != null || old.results.isNotEmpty()) return
        val index = old.pages.indexOfFirst { it.id == id }
        if (index < 0) return
        val pages = old.pages.toMutableList()
        action(pages, index)
        val ids = pages.mapTo(mutableSetOf()) { it.id }
        mutable.update {
            it.copy(pages = pages, active = old.active?.takeIf { active -> active in ids }
                ?: pages[index.coerceAtMost(pages.lastIndex)].id, selected = old.selected.intersect(ids))
        }
    }

    suspend fun thumbnail(page: PdfPageSource): Bitmap? {
        thumbnails.get(page)?.let { return it }
        return preview(page, 180)?.also { thumbnails.put(page, it) }
    }

    suspend fun preview(page: PdfPageSource, side: Int = 1100): Bitmap? = withContext(Dispatchers.IO) {
        val active = session ?: return@withContext null
        var file: File? = null
        try {
            file = File.createTempFile("page-", ".png", active.input)
            renderer.render(page, file, side, OutputFormat.PNG, enlarge = true)
            BitmapFactory.decodeFile(file.path)
        } catch (_: PdfException) {
            null
        } catch (_: IOException) {
            null
        } finally {
            file?.delete()
        }
    }

    suspend fun imagePreview(file: File): Bitmap? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val sample = if (maxOf(bounds.outWidth, bounds.outHeight) > 1600) 2 else 1
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun exportPdf(extract: Boolean, splitSize: Int? = null) {
        val old = state.value
        val pages = old.pages.filter { !extract || it.id in old.selected }
        if (pages.isEmpty()) return
        export { destination ->
            if (splitSize != null && splitSize !in 1..PDF_MAX_PAGES) throw PdfException(PdfProblem.LIMIT)
            val groups = if (splitSize == null) listOf(pages) else pages.chunked(splitSize)
            if (groups.size > PDF_MAX_EXPORTS) throw PdfException(PdfProblem.LIMIT)
            var done = 0
            var remaining = PDF_MAX_OUTPUT_BYTES
            buildList {
                for ((index, group) in groups.withIndex()) {
                    val name = when {
                        splitSize != null -> "doc-part-${index + 1}.pdf"
                        extract -> "doc-extracted.pdf"
                        else -> "doc.pdf"
                    }
                    val file = File(destination, name)
                    val active = session ?: throw PdfException(PdfProblem.WRITE)
                    editor.write(group.map(PdfItem::source), file, active.input, remaining) {
                        done++
                        mutable.update { it.copy(progress = WorkProgress(done, pages.size)) }
                    }
                    remaining -= file.length()
                    add(PdfResult(file, "application/pdf", pages = group.size))
                }
            }
        }
    }

    fun compress(target: SizeTarget, allowLossy: Boolean) {
        val current = state.value
        if (current.documents != 1) return
        val source = current.pages.firstOrNull()?.source?.file ?: return
        export { destination ->
            val result = PdfCompression(editor, renderer).compress(source, destination, target, allowLossy) { done, total ->
                mutable.update { it.copy(progress = WorkProgress(done, total)) }
            }
            listOf(PdfResult(result.file, OutputFormat.PDF.mime, pages = current.pages.size, compression = result.method))
        }
    }

    fun exportImages(format: OutputFormat, side: Int) {
        val old = state.value
        val pages = old.pages.filter { old.selected.isEmpty() || it.id in old.selected }
        if (pages.isEmpty()) return
        export { destination ->
            if (pages.size > PDF_MAX_EXPORTS) throw PdfException(PdfProblem.LIMIT)
            var bytes = 0L
            pages.mapIndexed { index, page ->
                val file = File(destination, "doc-page-${index + 1}.${format.extension}")
                val pixels = renderer.render(page.source, file, side, format, enlarge = true)
                bytes += file.length()
                if (bytes > PDF_MAX_OUTPUT_BYTES) throw PdfException(PdfProblem.LIMIT)
                mutable.update { it.copy(progress = WorkProgress(index + 1, pages.size)) }
                PdfResult(file, format.mime, pixels = pixels)
            }
        }
    }

    private fun export(create: suspend (File) -> List<PdfResult>) {
        if (state.value.results.isNotEmpty()) return
        run(Operation.PROCESS) {
            val active = session ?: throw PdfException(PdfProblem.WRITE)
            val directory = File(active.output, UUID.randomUUID().toString())
            var committed = false
            try {
                val (results, archive) = withContext(Dispatchers.IO) {
                    if (!directory.mkdir()) throw PdfException(PdfProblem.WRITE)
                    val files = create(directory)
                    val zip = if (files.size > 1) {
                        val file = File(directory, "doc-exports.zip")
                        writeExportArchive(files.map(PdfResult::file), file)
                        PdfResult(file, "application/zip")
                    } else null
                    files to zip
                }
                mutable.update { it.copy(results = results, archive = archive) }
                committed = true
            } finally {
                if (!committed) withContext(NonCancellable + Dispatchers.IO) { directory.deleteRecursively() }
            }
        }
    }

    fun save(uri: Uri, name: String) {
        val current = state.value
        val result = (current.results + listOfNotNull(current.archive)).firstOrNull { it.file.name == name } ?: return
        run(Operation.SAVE) {
            withContext(Dispatchers.IO) { local.save(result.file, uri, originals) }
            mutable.update { it.copy(saved = true) }
        }
    }

    fun editAgain() {
        val dir = state.value.results.firstOrNull()?.file?.parentFile ?: return
        run(Operation.IMPORT) {
            mutable.update { it.copy(results = emptyList(), archive = null) }
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    fun cancel() {
        if (state.value.job != Operation.SAVE) job?.cancel()
    }

    private fun run(operation: Operation, task: suspend () -> Unit) {
        if (state.value.job != null) return
        mutable.update { it.copy(job = operation, saved = false, error = null, fileError = null, cancelled = false) }
        job = viewModelScope.launch {
            try {
                task()
            } catch (error: CancellationException) {
                mutable.update { it.copy(cancelled = true) }
                throw error
            } catch (error: PdfException) {
                mutable.update { it.copy(error = error.problem) }
            } catch (error: ProcessingFailure) {
                mutable.update { it.copy(fileError = error.reason) }
            } catch (_: IOException) {
                mutable.update { it.copy(fileError = if (operation == Operation.IMPORT) Failure.READ else Failure.WRITE) }
            } finally {
                mutable.update { it.copy(job = null, progress = null) }
            }
        }
    }

    override fun onCleared() {
        val pending = job
        CoroutineScope(Dispatchers.IO).launch {
            pending?.join()
            renderer.close()
            session?.let(store::close)
            thumbnails.evictAll()
        }
    }
}
