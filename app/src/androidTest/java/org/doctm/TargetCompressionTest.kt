package org.doctm

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.doctm.data.FormRequirement
import org.doctm.data.SessionStore
import org.doctm.processing.Failure
import org.doctm.processing.ImageEngine
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.PdfCompression
import org.doctm.processing.PdfCompressionMethod
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.Pixels
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.ResizeMode
import org.doctm.processing.SizeTarget
import org.doctm.processing.SourceImage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TargetCompressionTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DocApplication
    private val pdf = PdfPages(app)
    private val images = ImageEngine()

    @Test fun imageChecksExactSizeAndFindsLossyTarget() = runBlocking {
        session { cache ->
            val source = source(cache)
            val original = source.file.readBytes()
            val png = Options(OutputFormat.PNG, resize = ResizeMode.EXACT, width = 300, height = 200)
            val baseline = images.export(source, cache.output, png, "baseline")
            val exact = images.export(source, cache.output,
                png.copy(minimumBytes = baseline.bytes, targetBytes = baseline.bytes), "exact")
            assertEquals(baseline.bytes, exact.bytes)
            assertEquals(Pixels(300, 200), exact.pixels)
            expect(Failure.TARGET) {
                images.export(source, cache.output, png.copy(targetBytes = baseline.bytes - 1), "impossible")
            }
            expect(Failure.TARGET) {
                images.export(source, cache.output, png.copy(minimumBytes = baseline.bytes + 1), "small")
            }
            assertFalse(File(cache.output, "impossible.png").exists())
            assertFalse(File(cache.output, "small.png").exists())
            for (format in listOf(OutputFormat.JPEG, OutputFormat.WEBP)) {
                val options = png.copy(format = format, quality = 100)
                val full = images.export(source, cache.output, options, "full")
                val maximum = full.bytes / 2
                val compact = images.export(source, cache.output,
                    options.copy(minimumBytes = maximum / 4, targetBytes = maximum), "target")
                assertTrue(compact.bytes in maximum / 4..maximum)
                assertEquals(format, images.inspect(compact.file).format)
                assertEquals(Pixels(300, 200), images.inspect(compact.file).pixels)
            }
            assertArrayEquals(original, source.file.readBytes())
        }
    }

    @Test fun formPdfChecksRasterDimensionsAndSizeTogether() = runBlocking {
        session { cache ->
            val source = source(cache)
            val output = images.export(source, cache.output,
                Options(OutputFormat.PDF, resize = ResizeMode.EXACT, width = 360, height = 120,
                    aspect = Pixels(3, 1), minimumBytes = 2_000, targetBytes = 35_000), allowPdf = true)
            assertTrue(output.bytes in 2_000..35_000)
            assertEquals(1, output.pages)
            PDDocument.load(output.file).use { doc ->
                val page = doc.getPage(0)
                val resource = page.resources.getXObject(page.resources.xObjectNames.first()) as PDImageXObject
                assertEquals(Pixels(360, 120), Pixels(resource.width, resource.height))
                assertEquals(3f, page.cropBox.width / page.cropBox.height, 0f)
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun losslessPdfOptimizationPreservesTextAndPageGeometry() = runBlocking {
        session { cache ->
            val input = File(cache.input, "text.pdf")
            PDDocument().use { document ->
                val page = PDPage(PDRectangle(403.125f, 605.25f)).apply { rotation = 90 }
                document.addPage(page)
                PDPageContentStream(document, page, PDPageContentStream.AppendMode.OVERWRITE, false).use { content ->
                    content.beginText()
                    content.setFont(PDType1Font.HELVETICA, 14f)
                    content.newLineAtOffset(20f, 30f)
                    content.showText("Synthetic document")
                    content.endText()
                    content.appendRawCommands("% ${".".repeat(250)}\n".repeat(500))
                }
                document.save(input)
            }
            val original = input.readBytes()
            val renderer = PdfRenderClient(app)
            try {
                val result = PdfCompression(pdf, renderer).compress(input, cache.output,
                    SizeTarget(minimum = 512, maximum = input.length() / 2), allowLossy = false)
                assertEquals(PdfCompressionMethod.LOSSLESS, result.method)
                assertTrue(result.file.length() in 512..input.length() / 2)
                assertEquals(pdf.inspect(input, cache.input), pdf.inspect(result.file, cache.output))
                PDDocument.load(input).use { before ->
                    PDDocument.load(result.file).use { after ->
                        val originalText = PDFTextStripper().getText(before)
                        assertTrue(originalText.isNotBlank())
                        assertEquals(originalText, PDFTextStripper().getText(after))
                        assertArrayEquals(before.getPage(0).contents.use { it.readBytes() },
                            after.getPage(0).contents.use { it.readBytes() })
                    }
                }
                assertArrayEquals(original, input.readBytes())
                expect(Failure.TARGET) {
                    PdfCompression(pdf, renderer).compress(input, cache.output, SizeTarget(maximum = 64), allowLossy = false)
                }
                assertTrue(cache.output.list().orEmpty().isEmpty())
            } finally {
                renderer.close()
            }
        }
    }

    @Test fun lossyPdfMeetsTargetAndCancellationCleansWork() = runBlocking {
        session { cache ->
            val input = File(cache.input, "picture.pdf")
            val bitmap = noise(900, 650)
            try {
                PDDocument().use { document ->
                    val page = PDPage(PDRectangle(450f, 325f)).apply { rotation = 90 }
                    document.addPage(page)
                    val image = LosslessFactory.createFromImage(document, bitmap)
                    PDPageContentStream(document, page).use { it.drawImage(image, 0f, 0f, 450f, 325f) }
                    document.save(input)
                }
            } finally {
                bitmap.recycle()
            }
            val renderer = PdfRenderClient(app)
            try {
                val engine = PdfCompression(pdf, renderer)
                val bounds = SizeTarget(minimum = 8_000, maximum = 85_000)
                expect(Failure.TARGET) { engine.compress(input, cache.output, bounds, allowLossy = false) }
                try {
                    engine.compress(input, cache.output, bounds, allowLossy = true) { _, _ -> throw CancellationException() }
                    error("Expected cancellation")
                } catch (_: CancellationException) {
                    assertTrue(cache.output.list().orEmpty().isEmpty())
                }
                val output = engine.compress(input, cache.output, bounds, allowLossy = true)
                assertEquals(PdfCompressionMethod.LOSSY, output.method)
                assertTrue(bounds.accepts(output.file.length()))
                val dimensions = pdf.inspect(output.file, cache.output).single()
                assertEquals(325f, dimensions.displayWidth, 0f)
                assertEquals(450f, dimensions.displayHeight, 0f)
                assertTrue(input.length() > output.file.length())
            } finally {
                renderer.close()
            }
        }
    }

    @Test fun savesSeparateRequirementsForImageAndExistingPdfInputs() = runBlocking {
        val name = "Synthetic requirements test"
        val image = FormRequirement(name, OutputFormat.PDF, SizeTarget(2_000, 35_000),
            360, 120, Pixels(3, 1), rotation = 90)
        val pdf = FormRequirement(name, OutputFormat.PDF, SizeTarget(maximum = 80_000), existingPdf = true)
        try {
            app.preferences.saveRequirement(image)
            app.preferences.saveRequirement(pdf)
            val saved = app.preferences.requirements.first()
            assertTrue(image in saved)
            assertTrue(pdf in saved)
        } finally {
            app.preferences.deleteRequirement(image)
            app.preferences.deleteRequirement(pdf)
        }
        assertTrue(app.preferences.requirements.first().none { it.name == name })
    }

    private fun source(cache: SessionStore.Session): SourceImage {
        val file = File(cache.input, "source.png")
        val bitmap = noise(500, 330)
        try {
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val info = images.inspect(file)
        return SourceImage(file, info, images.preview(file, info), file.length())
    }

    private fun noise(width: Int, height: Int): Bitmap {
        val random = Random(22)
        val pixels = IntArray(width * height) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private suspend fun session(test: suspend (SessionStore.Session) -> Unit) {
        val cache = app.sessions.create()
        try {
            test(cache)
        } finally {
            app.sessions.close(cache)
        }
    }

    private suspend fun expect(reason: Failure, action: suspend () -> Unit) {
        try {
            action()
            error("Expected $reason")
        } catch (failure: ProcessingFailure) {
            assertEquals(reason, failure.reason)
        }
    }
}
