package org.doctm.processing

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File

internal suspend fun writeFormPdf(jpeg: File, output: File, pixels: Pixels, limit: Long) {
    val memory = MemoryUsageSetting.setupMixed(4L * 1024 * 1024, MAX_EXPORT_BYTES)
        .setTempDir(output.parentFile)
    PDDocument(memory).use { document ->
        val image = jpeg.inputStream().buffered().use { JPEGFactory.createFromStream(document, it) }
        if (image.width != pixels.width || image.height != pixels.height) throw ProcessingFailure(Failure.PROCESS)
        val size = pixels.boundedDimension(842)
        val page = PDPage(PDRectangle(size.width.toFloat(), size.height.toFloat()))
        document.addPage(page)
        PDPageContentStream(document, page).use {
            it.drawImage(image, 0f, 0f, size.width.toFloat(), size.height.toFloat())
        }
        writeBounded(output, limit, document::save)
    }
}
