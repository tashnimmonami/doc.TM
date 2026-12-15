package org.doctm

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.doctm.processing.Failure
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.ScanCorners
import org.doctm.processing.ScanEngine
import org.doctm.processing.ScanFilter
import org.doctm.processing.ScanFormat
import org.doctm.processing.ScanPoint
import org.doctm.processing.ScanVision
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScannerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "scanner-fixture").apply { mkdirs() }
    private val engine = ScanEngine()

    @After fun cleanup() { directory.deleteRecursively() }

    @Test fun detectsAndCorrectsSyntheticPageAndSupportsManualFallback() {
        assertTrue(ScanVision.available)
        val expected = ScanCorners(ScanPoint(.19f, .14f), ScanPoint(.82f, .24f),
            ScanPoint(.76f, .90f), ScanPoint(.12f, .74f))
        val file = fixture("perspective.png", 600, 450) {
            drawColor(Color.DKGRAY)
            val vertices = expected.points.map { ScanPoint(it.x * width, it.y * height) }
            val shape = Path().apply {
                moveTo(vertices[0].x, vertices[0].y)
                vertices.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
            drawPath(shape, Paint().apply { color = Color.WHITE })
            drawRect(126f, 93f, 151f, 123f, Paint().apply { color = Color.RED })
        }
        val page = engine.open(file)
        page.corners.points.zip(expected.points).forEach { (actual, reference) ->
            assertEquals(reference.x, actual.x, .025f)
            assertEquals(reference.y, actual.y, .025f)
        }
        val decoded = BitmapFactory.decodeFile(file.path)
        val frame = ByteArray(decoded.width * decoded.height) { at ->
            Color.red(decoded.getPixel(at % decoded.width, at / decoded.width)).toByte()
        }
        decoded.recycle()
        val rotatedFrame = requireNotNull(ScanVision.detectLuma(frame, 600, 450, 90))
        val rotatedPoints = expected.points.map { ScanPoint(1f - it.y, it.x) }
        assertTrue(rotatedFrame.points.all { actual ->
            rotatedPoints.any { kotlin.math.abs(it.x - actual.x) < .025f && kotlin.math.abs(it.y - actual.y) < .025f }
        })
        val normal = engine.render(page, 800)
        try {
            assertTrue(normal.width < 600 && normal.height < 450)
            assertEquals(Color.WHITE, normal.getPixel(normal.width / 2, normal.height / 2))
            assertTrue(hasRed(normal, 0, normal.width / 4, 0, normal.height / 4))
            val rotated = engine.render(page.copy(rotation = 90), 800)
            try {
                assertEquals(normal.width, rotated.height)
                assertEquals(normal.height, rotated.width)
                assertTrue(hasRed(rotated, rotated.width * 3 / 4, rotated.width, 0, rotated.height / 4))
            } finally {
                rotated.recycle()
            }
        } finally {
            normal.recycle()
        }

        val flat = fixture("flat.png", 400, 300) { drawColor(Color.YELLOW) }
        val fallback = engine.open(flat)
        assertEquals(ScanCorners.Full, fallback.corners)
        val cropped = engine.render(fallback.copy(corners = fallback.corners.move(0, ScanPoint(.2f, .3f))), 640)
        assertTrue(cropped.width < 400)
        cropped.recycle()
    }

    @Test fun enhancementWorksOnPixelsWithUnevenLighting() {
        val file = fixture("shadow.png", 360, 260) {
            val paint = Paint()
            for (x in 0 until width) {
                paint.color = Color.rgb(100 + x / 3, 110 + x / 3, 90 + x / 3)
                drawRect(x.toFloat(), 0f, x + 1f, height.toFloat(), paint)
            }
            paint.color = Color.BLACK
            drawRect(60f, 92f, 280f, 104f, paint)
        }
        val page = engine.open(file)
        val gray = engine.render(page.copy(filter = ScanFilter.GRAYSCALE), 640)
        val contrast = engine.render(page.copy(filter = ScanFilter.CONTRAST), 640)
        val shadow = engine.render(page.copy(filter = ScanFilter.GRAYSCALE, shadows = true), 640)
        val colorShadow = engine.render(page.copy(shadows = true), 640)
        val binary = engine.render(page.copy(filter = ScanFilter.BLACK_WHITE), 640)
        try {
            val pixel = gray.getPixel(60, 40)
            assertEquals(Color.red(pixel), Color.green(pixel))
            assertEquals(Color.red(pixel), Color.blue(pixel))
            assertNotEquals(pixel, contrast.getPixel(60, 40))
            assertTrue(Color.red(shadow.getPixel(60, 40)) > Color.red(pixel) + 40)
            assertTrue(Color.green(colorShadow.getPixel(60, 40)) > 180)
            assertEquals(Color.WHITE, binary.getPixel(120, 30))
            assertEquals(Color.BLACK, binary.getPixel(120, 98))
        } finally {
            listOf(gray, contrast, shadow, colorShadow, binary).forEach(Bitmap::recycle)
        }
    }

    @Test fun exportsOrderedImageAndPdfPagesWithoutChangingSources() = runBlocking {
        val red = fixture("red.png", 400, 200) { drawColor(Color.RED) }
        val blue = fixture("blue.png", 200, 300) { drawColor(Color.BLUE) }
        val redBytes = red.readBytes()
        val blueBytes = blue.readBytes()
        val pages = listOf(engine.open(blue), engine.open(red))
        val images = engine.export(pages, ScanFormat.PNG, output("png")) {}
        assertEquals(listOf("scan-01.png", "scan-02.png"), images.files.map { it.name })
        ZipFile(requireNotNull(images.archive)).use { zip ->
            assertEquals(images.files.map { it.name }, zip.entries().toList().map { it.name })
        }
        val firstImage = BitmapFactory.decodeFile(images.files.first().path)
        assertEquals(Color.BLUE, firstImage.getPixel(50, 50))
        firstImage.recycle()

        val jpg = engine.export(pages.take(1), ScanFormat.JPEG, output("jpg")) {}
        assertEquals("scan-01.jpg", jpg.files.single().name)
        val pdfDirectory = output("pdf")
        val pdf = engine.export(pages, ScanFormat.PDF, pdfDirectory) {}
        requireNotNull(pdf.pdfPreview).recycle()
        assertEquals(listOf("scans.pdf"), pdfDirectory.list().orEmpty().toList())
        ParcelFileDescriptor.open(pdf.files.single(), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                assertEquals(2, renderer.pageCount)
                renderer.openPage(0).use { page ->
                    assertEquals(200, page.width)
                    assertEquals(300, page.height)
                    val pixel = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                    page.render(pixel, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    assertTrue(Color.blue(pixel.getPixel(50, 50)) > 235)
                    pixel.recycle()
                }
                renderer.openPage(1).use { page ->
                    assertEquals(400, page.width)
                    assertEquals(200, page.height)
                }
            }
        }
        assertTrue(redBytes.contentEquals(red.readBytes()))
        assertTrue(blueBytes.contentEquals(blue.readBytes()))
    }

    @Test fun boundsLargeScansAndCleansCancelledExports() = runBlocking {
        val largeFile = fixture("large.jpg", 4800, 3000) { drawColor(Color.WHITE) }
        val large = engine.open(largeFile)
        val rendered = engine.render(large, 2400)
        assertEquals(2400, rendered.width)
        assertEquals(1500, rendered.height)
        rendered.recycle()
        val smallFile = fixture("small.png", 180, 110) { drawColor(Color.WHITE) }
        val small = engine.open(smallFile)
        val work = output("cancelled")
        try {
            engine.export(List(30) { small }, ScanFormat.PDF, work) {
                if (it == 3) throw CancellationException()
            }
            error("Expected cancellation")
        } catch (_: CancellationException) {
            assertTrue(work.list().orEmpty().isEmpty())
        }
        val many = engine.export(List(30) { small }, ScanFormat.PDF, work) {}
        many.pdfPreview?.recycle()
        ParcelFileDescriptor.open(many.files.single(), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { assertEquals(30, it.pageCount) }
        }
        try {
            engine.export(List(31) { small }, ScanFormat.PDF, output("limit")) {}
            error("Expected a page limit")
        } catch (error: ProcessingFailure) {
            assertEquals(Failure.LIMIT, error.reason)
        }
        assertFalse(File(work, "scratch").exists())
        assertTrue(largeFile.exists())
    }

    private fun output(name: String) = File(directory, name).apply { mkdir() }

    private fun fixture(name: String, width: Int, height: Int, draw: Canvas.() -> Unit): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).draw()
            return File(directory, name).also { file ->
                val codec = if (file.extension == "jpg") Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                file.outputStream().use { assertTrue(bitmap.compress(codec, 95, it)) }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun hasRed(bitmap: Bitmap, left: Int, right: Int, top: Int, bottom: Int): Boolean {
        for (y in top until bottom) for (x in left until right) {
            val pixel = bitmap.getPixel(x, y)
            if (Color.red(pixel) > 220 && Color.green(pixel) < 50 && Color.blue(pixel) < 50) return true
        }
        return false
    }
}
