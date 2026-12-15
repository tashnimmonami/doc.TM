package org.doctm.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

enum class ScanFilter { COLOR, GRAYSCALE, BLACK_WHITE, CONTRAST }
enum class ScanFormat(val mime: String, val extension: String) {
    PDF("application/pdf", "pdf"),
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
}

data class ScanPage(
    val file: File,
    val info: ImageInfo,
    val corners: ScanCorners,
    val rotation: Int = 0,
    val filter: ScanFilter = ScanFilter.COLOR,
    val shadows: Boolean = false,
)

data class ScanExport(
    val files: List<File>,
    val format: ScanFormat,
    val archive: File? = null,
    val pdfPreview: Bitmap? = null,
)

class ScanEngine(private val images: ImageEngine = ImageEngine()) {
    fun open(file: File): ScanPage {
        val info = images.inspect(file)
        val preview = images.preview(file, info, 640)
        val corners = try {
            ScanVision.detect(preview) ?: ScanCorners.Full
        } finally {
            preview.recycle()
        }
        return ScanPage(file, info, corners)
    }

    fun original(page: ScanPage): Bitmap = images.preview(page.file, page.info, 1100)

    fun render(page: ScanPage, maxSide: Int): Bitmap {
        if (!page.corners.valid) throw ProcessingFailure(Failure.DIMENSIONS)
        val inputSize = page.info.pixels.boundedDimension(maxSide)
        val corrected = page.corners.dimensions(inputSize).boundedDimension(maxSide)
        val result = rotatedDimensions(corrected, page.rotation)
        val coordinates = page.corners.points.flatMap { listOf(it.x * inputSize.width, it.y * inputSize.height) }.toFloatArray()
        val target = floatArrayOf(0f, 0f, corrected.width.toFloat(), 0f, corrected.width.toFloat(),
            corrected.height.toFloat(), 0f, corrected.height.toFloat())
        val transform = Matrix()
        if (!transform.setPolyToPoly(coordinates, 0, target, 0, 4)) throw ProcessingFailure(Failure.DIMENSIONS)
        val rotation = Matrix().apply { setRotate(page.rotation.toFloat()) }
        val bounds = RectF(0f, 0f, corrected.width.toFloat(), corrected.height.toFloat())
        rotation.mapRect(bounds)
        rotation.postTranslate(-bounds.left, -bounds.top)
        transform.postConcat(rotation)

        val input = images.render(page.file, page.info, inputSize, Options(OutputFormat.JPEG))
        try {
            val output = Bitmap.createBitmap(result.width, result.height, Bitmap.Config.ARGB_8888)
            try {
                Canvas(output).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(input, transform, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                ScanVision.enhance(output, page.filter, page.shadows)
                return output
            } catch (failure: Throwable) {
                output.recycle()
                throw failure
            }
        } finally {
            input.recycle()
        }
    }

    suspend fun export(pages: List<ScanPage>, format: ScanFormat, directory: File, onPage: suspend (Int) -> Unit): ScanExport {
        if (pages.size !in 1..MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
        val imagesDir = if (format == ScanFormat.PDF) File(directory, "scratch") else directory
        if (imagesDir != directory && !imagesDir.mkdir()) throw ProcessingFailure(Failure.WRITE)
        var written = 0L
        try {
            val files = pages.mapIndexed { index, page ->
                coroutineContext.ensureActive()
                val png = format == ScanFormat.PNG
                val file = File(imagesDir, "scan-${(index + 1).toString().padStart(2, '0')}.${if (png) "png" else "jpg"}")
                val bitmap = render(page, 2400)
                try {
                    val encoded = file.outputStream().buffered().use {
                        bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
                    }
                    if (!encoded) throw ProcessingFailure(Failure.WRITE)
                } finally {
                    bitmap.recycle()
                }
                written += file.length()
                if (written > MAX_EXPORT_BYTES) throw ProcessingFailure(Failure.LIMIT)
                onPage(index + 1)
                file
            }
            coroutineContext.ensureActive()
            if (format == ScanFormat.PDF) {
                val pdf = File(directory, "scans.pdf")
                writeScanPdf(files, pdf, imagesDir)
                if (pdf.length() > MAX_EXPORT_BYTES) throw ProcessingFailure(Failure.LIMIT)
                return ScanExport(listOf(pdf), format, pdfPreview = previewScanPdf(pdf, 0, files.size))
            }
            val archive = if (files.size > 1) File(directory, "scans.zip").also { writeExportArchive(files, it) } else null
            return ScanExport(files, format, archive)
        } catch (failure: Throwable) {
            directory.listFiles().orEmpty().forEach { it.deleteRecursively() }
            throw failure
        } finally {
            if (imagesDir != directory) imagesDir.deleteRecursively()
        }
    }
}

private suspend fun writeScanPdf(jpegs: List<File>, file: File, scratch: File) {
    val storage = MemoryUsageSetting.setupMixed(4L * 1024 * 1024, MAX_EXPORT_BYTES + 8L * 1024 * 1024)
        .setTempDir(scratch)
    PDDocument(storage).use { document ->
        for (jpeg in jpegs) {
            coroutineContext.ensureActive()
            val image = jpeg.inputStream().buffered().use { JPEGFactory.createFromStream(document, it) }
            val size = Pixels(image.width, image.height).boundedDimension(842)
            val page = PDPage(PDRectangle(size.width.toFloat(), size.height.toFloat()))
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.drawImage(image, 0f, 0f, size.width.toFloat(), size.height.toFloat())
            }
            jpeg.delete()
        }
        coroutineContext.ensureActive()
        document.save(file)
        coroutineContext.ensureActive()
    }
}

internal fun previewScanPdf(file: File, index: Int, expectedPages: Int): Bitmap =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            if (renderer.pageCount != expectedPages) throw ProcessingFailure(Failure.PROCESS)
            renderer.openPage(index).use { page ->
                val size = Pixels(page.width, page.height).boundedDimension(900)
                val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                } catch (error: RuntimeException) {
                    bitmap.recycle()
                    throw error
                }
            }
        }
    }
