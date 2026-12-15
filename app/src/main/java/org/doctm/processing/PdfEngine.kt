package org.doctm.processing

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.ensureActive

class PdfEngine(private val images: ImageEngine) {
    suspend fun fromImages(
        sources: List<SourceImage>,
        directory: File,
        options: Options,
        onPage: (Int) -> Unit,
    ): Export {
        if (sources.size !in 1..MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
        val file = File(directory, "doc.pdf")
        val maxImageSide = minOf(1500, sqrt(16_000_000.0 / sources.size).toInt())
        val document = PdfDocument()
        try {
            for ((index, source) in sources.withIndex()) {
                coroutineContext.ensureActive()
                val size = source.info.pixels.boundedDimension(maxImageSide)
                val pageSize = options.paper.points ?: size.boundedDimension(842)
                val margin = min(options.margin, (minOf(pageSize.width, pageSize.height) - 1) / 2)
                val bitmap = images.render(source.file, source.info, size, options)
                try {
                    val page = document.startPage(
                        PdfDocument.PageInfo.Builder(pageSize.width, pageSize.height, index + 1).create()
                    )
                    try {
                        val scale = min(
                            (pageSize.width - 2 * margin).toFloat() / size.width,
                            (pageSize.height - 2 * margin).toFloat() / size.height,
                        )
                        val width = size.width * scale
                        val height = size.height * scale
                        val left = (pageSize.width - width) / 2
                        val top = (pageSize.height - height) / 2
                        page.canvas.drawColor(Color.WHITE)
                        page.canvas.drawBitmap(
                            bitmap, null, RectF(left, top, left + width, top + height),
                            Paint(Paint.FILTER_BITMAP_FLAG),
                        )
                    } finally {
                        document.finishPage(page)
                    }
                } finally {
                    bitmap.recycle()
                }
                onPage(index + 1)
            }
            coroutineContext.ensureActive()
            file.outputStream().buffered().use { document.writeTo(it) }
        } finally {
            document.close()
        }
        coroutineContext.ensureActive()
        // Reopen the document we just generated to verify its page count and show its actual first page.
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount != sources.size) throw ProcessingFailure(Failure.PROCESS)
                renderer.openPage(0).use { page ->
                    val size = Pixels(page.width, page.height).boundedDimension(640)
                    val preview = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                    preview.eraseColor(Color.WHITE)
                    page.render(preview, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return Export(file, OutputFormat.PDF, preview, pages = renderer.pageCount)
                }
            }
        }
    }
}
