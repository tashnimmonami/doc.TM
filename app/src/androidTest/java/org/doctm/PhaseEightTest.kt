package org.doctm

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.doctm.data.SessionStore
import org.doctm.data.WorkflowPreset
import org.doctm.processing.ImageEngine
import org.doctm.processing.OcrLanguage
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.PdfEngine
import org.doctm.processing.PdfException
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.Pixels
import org.doctm.processing.ScanEngine
import org.doctm.processing.ScanPage
import org.doctm.processing.ScanCorners
import org.doctm.processing.SourceImage
import org.doctm.processing.Workflow
import org.doctm.processing.WorkflowEngine
import org.doctm.processing.WorkflowKind
import org.doctm.processing.scanAssignment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhaseEightTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DocApplication
    private val pdf = PdfPages(app)
    private val images = ImageEngine()
    private val outputFormats = listOf(OutputFormat.JPEG, OutputFormat.PNG, OutputFormat.WEBP)

    @Test fun convertsUtf8TextAndMarkdownIntoReadablePaginatedPdfs() = runBlocking {
        session { cache, engine, _ ->
            val txt = File(cache.input, "fixture.txt").apply {
                writeText("\uFEFFFirst fixture line\r\n" + (1..115).joinToString("\n") { "Body line $it" } + "\nFinal fixture line")
            }
            val textOutput = engine.run(Workflow(WorkflowKind.TEXT), listOf(txt), folder(cache, "txt")).files.single()
            assertTrue(pdf.inspect(textOutput, cache.input).size > 1)
            val rendered = extracted(textOutput)
            assertTrue(rendered.contains("First fixture line"))
            assertTrue(rendered.contains("Final fixture line"))
            assertEquals(1, "First fixture line".toRegex().findAll(rendered).count())
            assertEquals(1, "Final fixture line".toRegex().findAll(rendered).count())
            val md = File(cache.input, "fixture.md").apply {
                writeText("# Fixture title\n\n**Bold words** and *emphasis*.\n\n3. List item\n\n> Quoted text\n\n" +
                    "~~~\nval example = 7\n~~~\n\n[Example](https://example.invalid) ![Image replacement](https://example.invalid/a)\n\n" +
                    "<script>offline literal</script>")
            }
            val mdResult = engine.run(Workflow(WorkflowKind.MARKDOWN), listOf(md, md), folder(cache, "markdown"))
            val markdown = extracted(mdResult.files.first())
            listOf("Fixture title", "Bold words", "3. List item", "Quoted text", "val example = 7", "Image replacement",
                "https://example.invalid", "<script>offline literal</script>").forEach { assertTrue(it, markdown.contains(it)) }
            assertFalse(markdown.contains("**Bold words**"))
            assertFalse(markdown.contains("https://example.invalid/a"))
            ZipFile(requireNotNull(mdResult.archive)).use { archive ->
                assertEquals(2, archive.size())
                assertArrayEquals(mdResult.files.first().readBytes(), archive.getInputStream(archive.getEntry("doc-1.pdf")).readBytes())
            }
        }
    }

    @Test fun convertsEachEnabledImageInputIntoEachEnabledOutput() = runBlocking {
        session { cache, engine, renderer ->
            val bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 40, 30)) }
            val encoded = try {
                listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP).mapIndexed { i, format ->
                    File(cache.input, "native-$i").apply { outputStream().use { assertTrue(bitmap.compress(format, 95, it)) } }
                }
            } finally { bitmap.recycle() }
            val bmp = File(cache.input, "fixture.bmp").apply {
                val data = ByteBuffer.allocate(54 + 16 * 12 * 3).order(ByteOrder.LITTLE_ENDIAN)
                data.put('B'.code.toByte()).put('M'.code.toByte()).putInt(data.capacity()).putInt(0).putInt(54)
                data.putInt(40).putInt(16).putInt(12).putShort(1).putShort(24).putInt(0)
                data.position(54)
                repeat(16 * 12) { data.put(30).put(40).put(200.toByte()) }
                writeBytes(data.array())
            }
            // Two solid, synthetic frames. The second is blue, so pixel checks verify first-frame conversion.
            val gif = File(cache.input, "fixture.gif").apply {
                writeBytes(Base64.decode("R0lGODlhEAAMAIEAAMgoHgAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAAEAAMAAAIGQABCBxIsKDBgwgTKlzIsKHDhxAjSpwoMCAAIfkEAQoAAQAsAAAAABAADACBAJvIAAAAAAAAAAAACBkAAQgcSLCgwYMIEypcyLChw4cQI0qcKDAgADs=", Base64.DEFAULT))
            }
            val fixtures = encoded + listOf(bmp, gif)
            val originals = fixtures.map(File::readBytes)
            for (format in outputFormats) {
                val output = engine.run(Workflow(WorkflowKind.IMAGE, format = format), fixtures, folder(cache, format.name))
                assertEquals(fixtures.size, output.files.size)
                ZipFile(requireNotNull(output.archive)).use { archive -> assertEquals(fixtures.size, archive.size()) }
                for (file in output.files) {
                    assertEquals(format, images.inspect(file).format)
                    checkRedPixel(file, Pixels(16, 12))
                }
            }
            fixtures.zip(originals).forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }

            val sources = encoded.map { file ->
                val info = images.inspect(file)
                SourceImage(file, info, images.preview(file, info), file.length())
            }
            val imagePdf = PdfEngine(images).fromImages(sources, folder(cache, "image-pdf"), Options(OutputFormat.PDF)) {}
            imagePdf.preview.recycle()
            sources.forEach { it.preview.recycle() }
            assertEquals(3, pdf.inspect(imagePdf.file, cache.input).size)
            for (format in outputFormats) {
                val file = File(cache.output, "page.${format.extension}")
                renderer.render(PdfPageSource(imagePdf.file, 1), file, 192, format, enlarge = true)
                val info = images.inspect(file)
                assertEquals(format, info.format)
                assertEquals(192, maxOf(info.pixels.width, info.pixels.height))
                checkRedPixel(file, info.pixels)
            }
        }
    }

    @Test fun chainsPdfStepsAndPreparesPhotographsAndSignatures() = runBlocking {
        session { cache, engine, _ ->
            val first = samplePdf(cache.input, "First page")
            val second = samplePdf(cache.input, "Second page")
            val original = second.readBytes()
            val combined = engine.run(Workflow(WorkflowKind.COMBINE, searchable = true, strip = true, compress = true),
                listOf(second, first), folder(cache, "combined")).files.single()
            assertEquals(2, pdf.inspect(combined, cache.input).size)
            val content = extracted(combined)
            assertTrue(content.indexOf("Second page") in 0 until content.indexOf("First page"))
            assertEquals(1, "Second page".toRegex().findAll(content).count())
            PDDocument.load(combined).use { assertEquals(null, it.documentInformation.author) }
            assertArrayEquals(original, second.readBytes())
            val batch = engine.run(Workflow(WorkflowKind.PDF_BATCH, strip = true, compress = true, maximum = 12_000),
                listOf(first, second), folder(cache, "pdf-batch"))
            assertEquals(2, batch.files.size)
            assertEquals("Second page", extracted(batch.files.last()).trim())
            assertTrue(batch.files.all { it.length() <= 12_000L })
            ZipFile(requireNotNull(batch.archive)).use { assertEquals(2, it.size()) }

            val png = fixturePhoto(cache.input)
            for ((recipe, size) in listOf(
                Workflow(WorkflowKind.PHOTO, width = 100, height = 130, maximum = 6_000) to Pixels(100, 130),
                Workflow(WorkflowKind.SIGNATURE, format = OutputFormat.PNG, width = 120, height = 40) to Pixels(120, 40),
            )) {
                val result = engine.run(recipe, listOf(png), folder(cache, recipe.kind.name)).files.single()
                assertEquals(size, images.inspect(result).pixels)
                assertEquals(recipe.format, images.inspect(result).format)
                if (recipe.maximum != null) assertTrue(result.length() <= recipe.maximum)
            }
        }
    }

    @Test fun scansAssignmentAndExportsVerifiedSearchableText() = runBlocking {
        session { cache, engine, _ ->
            val image = fixturePhoto(cache.input)
            val info = images.inspect(image)
            val scan = ScanPage(image, info, ScanCorners.Full)
            val progress = mutableListOf<Pair<Int, Int>>()
            val directory = folder(cache, "assignment")
            val result = engine.scanAssignment(ScanEngine(), listOf(scan), directory, OcrLanguage.ENGLISH) { done, total ->
                progress.add(done to total)
            }
            result.pdfPreview?.recycle()
            assertTrue(extracted(result.files.single()).uppercase().contains("LOCAL"))
            assertEquals(5 to 5, progress.last())
            assertFalse(File(directory, "assignment-scan").exists())
            assertFalse(File(directory, "assignment-result/working").exists())
        }
    }

    @Test fun batchFailureAndCancellationLeaveNoPartialResults() = runBlocking {
        session { cache, engine, _ ->
            val good = samplePdf(cache.input, "Readable page")
            val malformed = File(cache.input, "malformed.pdf").apply { writeText("%PDF-1.7\nbad") }
            val failed = folder(cache, "failed")
            val recipe = Workflow(WorkflowKind.PDF_BATCH, strip = true)
            try {
                engine.run(recipe, listOf(good, malformed), failed)
                error("Malformed source was accepted")
            } catch (_: PdfException) {
                assertFalse(failed.exists())
            }
            val cancelled = folder(cache, "cancelled")
            try {
                coroutineScope {
                    engine.run(recipe, listOf(good, good), cancelled) { done, _ -> if (done == 2) cancel() }
                }
                error("Cancelled batch returned outputs")
            } catch (_: kotlinx.coroutines.CancellationException) {
                assertFalse(cancelled.exists())
            }
            assertEquals("Readable page", extracted(good).trim())
        }
    }

    @Test fun persistsWorkflowSettingsAndFavoriteIdentifiers() = runBlocking {
        val name = "Phase 8 synthetic preset"
        val recipe = Workflow(WorkflowKind.COMBINE, searchable = true, strip = true, compress = true,
            language = OcrLanguage.ENGLISH_HINDI, maximum = 50_000)
        val favorite = "MARKDOWN_PDF"
        val previous = app.preferences.values.first().favorites
        try {
            app.preferences.saveWorkflow(WorkflowPreset(name, recipe))
            val reopened = org.doctm.data.Preferences(app)
            assertEquals(recipe, reopened.workflows.first().single { it.name == name }.recipe)
            app.preferences.toggleFavorite(favorite)
            assertEquals(favorite !in previous, favorite in reopened.values.first().favorites)
        } finally {
            app.preferences.deleteWorkflow(name)
            if ((favorite in app.preferences.values.first().favorites) != (favorite in previous)) {
                app.preferences.toggleFavorite(favorite)
            }
        }
    }

    private fun folder(cache: SessionStore.Session, name: String) = File(cache.output, name).apply { check(mkdir()) }

    private fun extracted(file: File): String = PDDocument.load(file).use { PDFTextStripper().getText(it) }

    private fun checkRedPixel(file: File, size: Pixels) {
        val bitmap = BitmapFactory.decodeFile(file.path)
        assertNotNull(bitmap)
        try {
            assertEquals(size, Pixels(bitmap.width, bitmap.height))
            val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertTrue(Color.red(pixel) > 160 && Color.blue(pixel) < 80)
        } finally { bitmap.recycle() }
    }

    private fun samplePdf(folder: File, content: String) = File(folder, "${content.substringBefore(' ')}.pdf").apply {
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(300f, 440f))
            document.addPage(page)
            document.documentInformation.author = "Synthetic metadata"
            PDPageContentStream(document, page, PDPageContentStream.AppendMode.OVERWRITE, false).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 18f)
                stream.newLineAtOffset(24f, 360f)
                stream.showText(content)
                stream.endText()
            }
            document.save(this)
        }
    }

    private fun fixturePhoto(folder: File) = File(folder, "printed.png").apply {
        val bitmap = Bitmap.createBitmap(1100, 790, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 72f; typeface = Typeface.DEFAULT_BOLD }
            listOf("LOCAL ASSIGNMENT", "THIS TEXT STAYS OFFLINE", "SEARCH THIS DOCUMENT").forEachIndexed { index, line ->
                canvas.drawText(line, 48f, 200f + 135 * index, paint)
            }
            outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private suspend fun session(action: suspend (SessionStore.Session, WorkflowEngine, PdfRenderClient) -> Unit) {
        val cache = app.sessions.create()
        val renderer = PdfRenderClient(app)
        try {
            action(cache, WorkflowEngine(app, renderer), renderer)
        } finally {
            renderer.close()
            app.sessions.close(cache)
        }
    }
}
