package org.doctm.processing

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.DeflaterOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

enum class PdfCompressionMethod { ORIGINAL, LOSSLESS, LOSSY }

data class CompressedPdf(val file: File, val method: PdfCompressionMethod)

class PdfCompression(private val pdf: PdfPages, private val renderer: PdfRenderClient) {
    suspend fun compress(
        source: File,
        directory: File,
        target: SizeTarget,
        allowLossy: Boolean,
        onPage: (Int, Int) -> Unit = { _, _ -> },
    ): CompressedPdf {
        target.validate(PDF_MAX_FILE_BYTES)
        checkWorkingSpace(directory, target.minimum ?: 0)
        val expected = pdf.inspect(source, directory)
        val output = File(directory, "doc-compressed.pdf")
        val scratch = File.createTempFile("stream-", ".tmp", directory)
        var committed = false
        try {
            val limit = target.maximum ?: PDF_MAX_FILE_BYTES
            val optimized = attempt {
                pdf.withDocument(source, directory) { document ->
                    if (document.signatureDictionaries.isNotEmpty()) throw ProcessingFailure(Failure.SIGNED_PDF)
                    try {
                        compressStreams(document, scratch)
                    } catch (_: IOException) {
                        checkWorkingSpace(directory)
                        throw ProcessingFailure(Failure.WRITE)
                    }
                    writeBounded(output, limit, document::save)
                }
            }
            val originalMatches = target.accepts(source.length())
            val method = when {
                optimized && target.accepts(output.length()) &&
                    (!originalMatches || output.length() < source.length()) -> PdfCompressionMethod.LOSSLESS
                originalMatches -> {
                    writeBounded(output, limit) { stream -> source.inputStream().use { it.copyTo(stream) } }
                    PdfCompressionMethod.ORIGINAL
                }
                allowLossy -> {
                    if (expected.size > PDF_MAX_EXPORTS) throw ProcessingFailure(Failure.LIMIT)
                    val raster = File.createTempFile("page-", ".jpg", directory)
                    try {
                        val found = rasterSettings.withIndex().any { (index, settings) ->
                            coroutineContext.ensureActive()
                            output.delete()
                            val complete = attempt {
                                rasterize(source, expected, output, raster, directory, settings, limit) { page ->
                                    onPage(index * expected.size + page, rasterSettings.size * expected.size)
                                }
                            }
                            complete && target.accepts(output.length())
                        }
                        if (!found) throw ProcessingFailure(Failure.TARGET)
                    } finally {
                        raster.delete()
                    }
                    PdfCompressionMethod.LOSSY
                }
                else -> throw ProcessingFailure(Failure.TARGET)
            }
            val actual = pdf.inspect(output, directory)
            if (!target.accepts(output.length()) || actual.size != expected.size ||
                actual.zip(expected).any { (after, before) ->
                    after.displayWidth != before.displayWidth || after.displayHeight != before.displayHeight ||
                        after.userUnit != before.userUnit
                }
            ) throw ProcessingFailure(Failure.PROCESS)
            coroutineContext.ensureActive()
            committed = true
            return CompressedPdf(output, method)
        } finally {
            scratch.delete()
            if (!committed) output.delete()
        }
    }

    private suspend fun compressStreams(document: PDDocument, scratch: File) {
        for (entry in document.document.objects) {
            coroutineContext.ensureActive()
            val stream = entry.getObject() as? COSStream ?: continue
            if (stream.filters != null || stream.containsKey(COSName.F) || stream.length < 256 ||
                stream.getNameAsString(COSName.TYPE) in setOf("Metadata", "XRef", "ObjStm")
            ) continue
            checkWorkingSpace(requireNotNull(scratch.parentFile))
            // Spool before replacing the stream so its reader still sees the original bytes.
            DeflaterOutputStream(scratch.outputStream().buffered()).use { out ->
                stream.createRawInputStream().use { copy(it, out) }
            }
            if (scratch.length() + 32 >= stream.length) continue
            stream.createRawOutputStream().use { out -> scratch.inputStream().use { copy(it, out) } }
            stream.setItem(COSName.FILTER, COSName.FLATE_DECODE)
        }
    }

    private suspend fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
        }
    }

    internal suspend fun rasterize(
        source: File,
        pages: List<PdfPageInfo>,
        output: File,
        raster: File,
        scratch: File,
        settings: RasterSettings,
        limit: Long,
        progress: (Int) -> Unit,
    ) {
        val storage = MemoryUsageSetting.setupMixed(4L * 1024 * 1024, PDF_MAX_FILE_BYTES + 8L * 1024 * 1024)
            .setTempDir(scratch)
        PDDocument(storage).use { target ->
            var totalJpegBytes = 0L
            for ((index, info) in pages.withIndex()) {
                coroutineContext.ensureActive()
                checkWorkingSpace(scratch)
                renderer.render(PdfPageSource(source, index), raster, settings.side, OutputFormat.JPEG,
                    enlarge = true, quality = settings.quality)
                totalJpegBytes += raster.length()
                if (totalJpegBytes > limit) throw ProcessingFailure(Failure.LIMIT)
                val image = raster.inputStream().buffered().use { JPEGFactory.createFromStream(target, it) }
                val page = PDPage(PDRectangle(info.displayWidth, info.displayHeight)).apply { userUnit = info.userUnit }
                if (info.userUnit != 1f) target.version = maxOf(target.version, 1.6f)
                target.addPage(page)
                PDPageContentStream(target, page).use {
                    it.drawImage(image, 0f, 0f, info.displayWidth, info.displayHeight)
                }
                progress(index + 1)
            }
            writeBounded(output, limit, target::save)
        }
    }

    private suspend fun attempt(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (error: ProcessingFailure) {
        if (error.reason != Failure.LIMIT) throw error
        false
    }

    internal data class RasterSettings(val side: Int, val quality: Int)
    private companion object {
        val rasterSettings = listOf(
            RasterSettings(2200, 88), RasterSettings(1800, 78), RasterSettings(1500, 68),
            RasterSettings(1200, 60), RasterSettings(960, 49), RasterSettings(760, 40),
            RasterSettings(560, 30), RasterSettings(400, 20), RasterSettings(280, 12),
        )
    }
}
