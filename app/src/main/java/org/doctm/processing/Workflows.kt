package org.doctm.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal enum class WorkflowKind {
    COMBINE, PDF_BATCH, PHOTO, SIGNATURE, IMAGE, TEXT, MARKDOWN;

    val pdfInput get() = this == COMBINE || this == PDF_BATCH
    val imageInput get() = this == PHOTO || this == SIGNATURE || this == IMAGE
    val textInput get() = this == TEXT || this == MARKDOWN
    val inputLimit get() = when {
        pdfInput -> PDF_MAX_FILE_BYTES
        textInput -> TEXT_MAX_BYTES
        else -> MAX_SOURCE_BYTES
    }
    val fileLimit get() = if (pdfInput) PDF_MAX_FILES else MAX_FILES
    val mimeTypes: Array<String> get() = when {
        pdfInput -> arrayOf("application/pdf")
        textInput -> arrayOf("text/plain", "text/markdown", "text/x-markdown", "application/octet-stream")
        this == IMAGE -> arrayOf("image/jpeg", "image/png", "image/webp", "image/bmp", "image/x-ms-bmp", "image/gif")
        else -> arrayOf("image/jpeg", "image/png", "image/webp")
    }
}

internal data class Workflow(
    val kind: WorkflowKind,
    val searchable: Boolean = false,
    val strip: Boolean = false,
    val compress: Boolean = false,
    val lossy: Boolean = false,
    val language: OcrLanguage = OcrLanguage.ENGLISH,
    val format: OutputFormat = OutputFormat.JPEG,
    val width: Int? = null,
    val height: Int? = null,
    val maximum: Long? = null,
) {
    fun validate() {
        if (kind == WorkflowKind.PDF_BATCH && !searchable && !strip && !compress) throw ProcessingFailure(Failure.UNSUPPORTED)
        if (kind.pdfInput && (maximum != null && !compress || lossy && (searchable || !compress))) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        if (kind.imageInput && (format == OutputFormat.PDF || (width == null) != (height == null) ||
                (kind != WorkflowKind.IMAGE && width == null))
        ) throw ProcessingFailure(Failure.DIMENSIONS)
        if (width != null && height != null && (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE ||
                width.toLong() * height > MAX_OUTPUT_PIXELS)
        ) throw ProcessingFailure(Failure.DIMENSIONS)
        SizeTarget(maximum = maximum).validate(if (kind.pdfInput) PDF_MAX_FILE_BYTES else MAX_EXPORT_BYTES)
    }
}

internal data class WorkflowOutput(val files: List<File>, val archive: File? = null)

internal class WorkflowEngine(context: Context, private val renderer: PdfRenderClient) {
    private val images = ImageEngine()
    private val pdf = PdfPages(context)
    private val text = TextPdf(pdf)
    private val ocr = OcrProcessor(context, renderer, pdf, images)
    private val compression = PdfCompression(pdf, renderer)
    private val advanced = AdvancedPdf(pdf, renderer) { context.assets.open("ocr/NotoSans-Regular.ttf") }

    /** The run directory is private and owned exclusively by this invocation. */
    suspend fun run(
        recipe: Workflow,
        sources: List<File>,
        directory: File,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): WorkflowOutput {
        var complete = false
        try {
            recipe.validate()
            if (sources.size !in 1..recipe.kind.fileLimit || sources.any { it.length() !in 1..recipe.kind.inputLimit } ||
                sources.sumOf(File::length) > if (recipe.kind.pdfInput) PDF_MAX_TOTAL_BYTES else MAX_BATCH_BYTES
            ) throw ProcessingFailure(Failure.LIMIT)
            val working = File(directory, "working")
            if (!working.mkdir()) throw ProcessingFailure(Failure.WRITE)
            val pdfRecipe = recipe.kind.pdfInput
            val total = if (recipe.kind == WorkflowKind.COMBINE) 1 else sources.size
            val steps = if (pdfRecipe) listOf(recipe.searchable, recipe.strip, recipe.compress).count { it } + 1 else 1
            val files = mutableListOf<File>()
            var remaining = MAX_EXPORT_BYTES
            for (index in 0 until total) {
                coroutineContext.ensureActive()
                val source = sources[index]
                val basename = if (total == 1) "doc-result" else "doc-${index + 1}"
                val extension = if (recipe.kind.imageInput) recipe.format.extension else "pdf"
                val output = File(directory, "$basename.$extension")
                var done = index * steps
                val advance = { progress(++done, total * steps) }
                when {
                    pdfRecipe -> {
                        val safeSources = if (recipe.kind == WorkflowKind.COMBINE) sources else listOf(source)
                        safeSources.forEach {
                            if (advanced.hasSignatures(it, working)) throw ProcessingFailure(Failure.SIGNED_PDF)
                        }
                        val initial = if (recipe.kind == WorkflowKind.COMBINE) combine(sources, working) else source
                        advance()
                        finishPdf(initial, output, working, recipe, remaining, advance)
                    }
                    recipe.kind.textInput -> text.convert(source, output, working, recipe.kind == WorkflowKind.MARKDOWN, remaining)
                    else -> convertImage(source, directory, working, basename, recipe, remaining)
                }
                if (output.length() !in 1..remaining) throw ProcessingFailure(Failure.LIMIT)
                remaining -= output.length()
                files.add(output)
                working.listFiles().orEmpty().forEach { it.deleteRecursively() }
                if (!pdfRecipe) advance()
            }
            val archive = if (files.size > 1) File(directory, "doc-batch.zip").also {
                checkWorkingSpace(directory, files.sumOf(File::length) + 65_536L)
                writeExportArchive(files, it)
            } else null
            coroutineContext.ensureActive()
            complete = true
            return WorkflowOutput(files, archive)
        } finally {
            File(directory, "working").deleteRecursively()
            if (!complete) directory.deleteRecursively()
        }
    }

    private suspend fun combine(sources: List<File>, scratch: File): File {
        val pages = buildList {
            for (file in sources) {
                for (index in pdf.inspect(file, scratch).indices) {
                    if (size == PDF_MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
                    add(PdfPageSource(file, index))
                }
            }
        }
        val result = File(scratch, "combined.pdf")
        pdf.write(pages, result, scratch, PDF_MAX_FILE_BYTES)
        if (pdf.inspect(result, scratch).size != pages.size) throw ProcessingFailure(Failure.PROCESS)
        return result
    }

    private suspend fun finishPdf(
        initial: File, output: File, scratch: File, recipe: Workflow, remaining: Long, advance: () -> Unit,
    ) {
        var current = initial
        fun replace(file: File) {
            if (current != initial) current.delete()
            current = file
            advance()
        }
        if (recipe.searchable) {
            val next = File(scratch, "searchable.pdf")
            val result = ocr.process(current, null, scratch, next, recipe.language, false) {}
            if (result.searchable != null) replace(next) else advance()
        }
        if (recipe.strip) {
            val next = File(scratch, "metadata.pdf")
            advanced.export(current, next, scratch, PdfEditRequest(AdvancedOperation.STRIP_METADATA))
            replace(next)
        }
        if (recipe.compress) {
            val target = SizeTarget(maximum = minOf(recipe.maximum ?: PDF_MAX_FILE_BYTES, remaining))
            replace(compression.compress(current, scratch, target, recipe.lossy).file)
        }
        if (current.parentFile == scratch) {
            if (!current.renameTo(output)) throw ProcessingFailure(Failure.WRITE)
        } else {
            writeBounded(output, remaining) { stream -> current.inputStream().use { it.copyTo(stream) } }
        }
        if (recipe.maximum != null && output.length() > recipe.maximum) throw ProcessingFailure(Failure.TARGET)
    }

    private suspend fun convertImage(
        source: File, directory: File, scratch: File, basename: String, recipe: Workflow, remaining: Long,
    ) {
        val compatible = if (recipe.kind == WorkflowKind.IMAGE) decodeAdditionalImage(source, scratch) ?: source else source
        val info = images.inspect(compatible)
        val resize = recipe.width?.let { ResizeMode.EXACT }
        val aspect = if (resize != null) Pixels(requireNotNull(recipe.width), requireNotNull(recipe.height)) else null
        val options = Options(recipe.format, resize = resize, width = recipe.width, height = recipe.height,
            aspect = aspect, targetBytes = recipe.maximum)
        images.export(compatible, info, directory, options, basename, previewSide = 96, byteBudget = remaining)
            .preview.recycle()
    }

    private suspend fun decodeAdditionalImage(source: File, scratch: File): File? {
        val header = ByteArray(6)
        if (source.inputStream().use { it.read(header) } != header.size) return null
        val signature = header.toString(Charsets.US_ASCII)
        val mime = when {
            signature.startsWith("BM") -> "image/bmp"
            signature == "GIF87a" || signature == "GIF89a" -> "image/gif"
            else -> return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        val pixels = Pixels(bounds.outWidth, bounds.outHeight)
        if (bounds.outMimeType != mime || pixels.width < 1 || pixels.height < 1) throw ProcessingFailure(Failure.UNSUPPORTED)
        if (pixels.area > MAX_OUTPUT_PIXELS || maxOf(pixels.width, pixels.height) > MAX_SIDE) throw ProcessingFailure(Failure.LIMIT)
        val bitmap = BitmapFactory.decodeFile(source.path)
            ?: throw ProcessingFailure(Failure.UNSUPPORTED)
        try {
            val png = File(scratch, "decoded.png")
            writeBounded(png, MAX_SOURCE_BYTES) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw ProcessingFailure(Failure.WRITE)
            }
            return png
        } finally {
            bitmap.recycle()
        }
    }
}

internal suspend fun WorkflowEngine.scanAssignment(
    scanner: ScanEngine, pages: List<ScanPage>, directory: File, language: OcrLanguage,
    onProgress: (Int, Int) -> Unit,
): ScanExport {
    val temporary = File(directory, "assignment-scan")
    val output = File(directory, "assignment-result")
    var original: ScanExport? = null
    var completed = false
    try {
        if (!temporary.mkdir() || !output.mkdir()) throw ProcessingFailure(Failure.WRITE)
        val total = pages.size + 4
        original = scanner.export(pages, ScanFormat.PDF, temporary) { onProgress(it, total) }
        val recipe = Workflow(WorkflowKind.PDF_BATCH, searchable = true, strip = true, compress = true, language = language)
        val result = run(recipe, original.files, output) { done, _ -> onProgress(pages.size + done, total) }
        completed = true
        return original.copy(files = result.files)
    } finally {
        temporary.deleteRecursively()
        if (!completed) {
            original?.pdfPreview?.recycle()
            output.deleteRecursively()
        }
    }
}
