package org.doctm.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.Writer
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

internal data class OcrResult(val pages: List<String>, val searchable: File?, val signed: Boolean = false)
internal data class OcrProgress(val completed: Int, val total: Int, val percent: Int? = null)

internal class OcrProcessor(
    private val context: Context,
    private val renderer: PdfRenderClient,
    private val pdf: PdfPages = PdfPages(context),
    private val images: ImageEngine = ImageEngine(),
) {
    suspend fun process(
        source: File,
        image: ImageInfo?,
        work: File,
        output: File,
        language: OcrLanguage,
        contrast: Boolean,
        progress: (OcrProgress) -> Unit,
    ): OcrResult {
        var committed = false
        try {
            checkWorkingSpace(work)
            val result = OcrRecognizer(coroutineContext[Job]).use { recognizer ->
                recognizer.init(context, work, language)
                if (image == null) recognizePdf(source, work, output, recognizer, contrast, progress)
                else recognizeImage(source, image, work, output, recognizer, contrast, progress)
            }
            coroutineContext.ensureActive()
            if (result.pages.none { it.isNotBlank() }) throw OcrException(OcrProblem.EMPTY)
            committed = true
            return result
        } finally {
            if (!committed) output.delete()
        }
    }

    private suspend fun recognizePdf(
        source: File,
        work: File,
        output: File,
        recognizer: OcrRecognizer,
        contrast: Boolean,
        progress: (OcrProgress) -> Unit,
    ): OcrResult {
        val expected = pdf.inspect(source, work)
        if (expected.size > OCR_MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
        progress(OcrProgress(0, expected.size))
        val appended = mutableListOf<Int>()
        val result = pdf.withDocument(source, work) { document ->
            val signed = document.signatureDictionaries.isNotEmpty()
            val layer = OcrTextLayer(context, document)
            val stripper = PDFTextStripper()
            val pages = ArrayList<String>(expected.size)
            val raster = File.createTempFile("ocr-page-", ".png", work)
            var length = 0
            try {
                for ((index, page) in document.pages.withIndex()) {
                    coroutineContext.ensureActive()
                    progress(OcrProgress(index, expected.size))
                    val existing = extractPage(stripper, document, index)
                    val text = if (existing.isNotBlank()) existing else {
                        checkWorkingSpace(work)
                        renderer.render(PdfPageSource(source, index), raster, OCR_SIDE, OutputFormat.PNG, enlarge = true)
                        val bitmap = BitmapFactory.decodeFile(raster.path) ?: throw PdfException(PdfProblem.RENDER)
                        val ocr = try {
                            recognizer.recognize(bitmap, contrast) { progress(OcrProgress(index, expected.size, it)) }
                        } finally {
                            bitmap.recycle()
                        }
                        if (!signed && layer.append(page, ocr)) appended.add(index)
                        ocr.text
                    }
                    length += text.length
                    if (text.length > OCR_MAX_PAGE_TEXT || length > OCR_MAX_TEXT) throw ProcessingFailure(Failure.LIMIT)
                    pages.add(text)
                    progress(OcrProgress(index + 1, expected.size))
                }
            } finally {
                raster.delete()
            }
            if (appended.isNotEmpty()) writeBounded(output, PDF_MAX_FILE_BYTES, document::save)
            OcrResult(pages, output.takeIf { appended.isNotEmpty() }, signed)
        }
        if (result.searchable != null) {
            if (pdf.inspect(output, work) != expected) throw ProcessingFailure(Failure.PROCESS)
            verifyText(output, work, appended)
        }
        return result
    }

    private suspend fun recognizeImage(
        source: File,
        image: ImageInfo,
        work: File,
        output: File,
        recognizer: OcrRecognizer,
        contrast: Boolean,
        progress: (OcrProgress) -> Unit,
    ): OcrResult {
        val pixels = image.pixels.boundedDimension(OCR_SIDE)
        progress(OcrProgress(0, 1))
        val bitmap = images.render(source, image, pixels, Options(OutputFormat.JPEG))
        try {
            val result = recognizer.recognize(bitmap, contrast) { progress(OcrProgress(0, 1, it)) }
            val size = pixels.boundedDimension(842)
            var added = false
            if (result.words.isNotEmpty()) {
                val storage = MemoryUsageSetting.setupMixed(4L * 1024 * 1024, PDF_MAX_OUTPUT_BYTES).setTempDir(work)
                PDDocument(storage).use { document ->
                    val page = PDPage(PDRectangle(size.width.toFloat(), size.height.toFloat()))
                    document.addPage(page)
                    val visible = LosslessFactory.createFromImage(document, bitmap)
                    PDPageContentStream(document, page).use {
                        it.drawImage(visible, 0f, 0f, size.width.toFloat(), size.height.toFloat())
                    }
                    added = OcrTextLayer(context, document).append(page, result)
                    if (added) writeBounded(output, PDF_MAX_FILE_BYTES, document::save)
                }
                if (added) {
                    val verified = pdf.inspect(output, work).singleOrNull()
                    if (verified == null || verified.width != size.width.toFloat() || verified.height != size.height.toFloat()) {
                        throw ProcessingFailure(Failure.PROCESS)
                    }
                    verifyText(output, work, listOf(0))
                }
            }
            progress(OcrProgress(1, 1))
            return OcrResult(listOf(result.text), output.takeIf { added })
        } finally {
            bitmap.recycle()
        }
    }
    private suspend fun verifyText(file: File, work: File, pages: List<Int>) {
        pdf.withDocument(file, work) { document ->
            val stripper = PDFTextStripper()
            if (pages.any { extractPage(stripper, document, it).isBlank() }) throw ProcessingFailure(Failure.PROCESS)
        }
    }

    private suspend fun extractPage(stripper: PDFTextStripper, document: PDDocument, index: Int): String {
        val job = coroutineContext
        val text = StringBuilder()
        stripper.startPage = index + 1
        stripper.endPage = index + 1
        stripper.writeText(document, object : Writer() {
            override fun write(buffer: CharArray, offset: Int, length: Int) {
                job.ensureActive()
                if (length > OCR_MAX_PAGE_TEXT - text.length) throw ProcessingFailure(Failure.LIMIT)
                text.append(buffer, offset, length)
            }
            override fun flush() = Unit
            override fun close() = Unit
        })
        return text.toString().trim()
    }

}
