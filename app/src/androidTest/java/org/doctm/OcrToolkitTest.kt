package org.doctm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.doctm.data.SessionStore
import org.doctm.processing.ImageEngine
import org.doctm.processing.OcrLanguage
import org.doctm.processing.OcrProcessor
import org.doctm.processing.OcrProgress
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfRenderClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.doctm.ui.OcrViewModel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OcrToolkitTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DocApplication
    private val pdf = PdfPages(app)
    private val images = ImageEngine()

    @Test fun recognizesEnglishAndHindiAndEmbedsSearchableUnicode() = runBlocking {
        session { cache, renderer ->
            val image = File(cache.input, "language.png")
            val bitmap = printImage(listOf("LOCAL SEARCH", "भारत मेरा देश है", "स्वच्छ भारत अभियान"), bilingual = true)
            try {
                image.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            val digest = checksum(image)
            val work = File(cache.input, "language").apply { mkdir() }
            val output = File(cache.output, "language.pdf")
            val result = OcrProcessor(app, renderer).process(
                image, images.inspect(image), work, output, OcrLanguage.ENGLISH_HINDI, true,
            ) {}
            val recognized = result.pages.single()
            assertTrue(recognized.uppercase().contains("LOCAL"))
            assertTrue(recognized.contains("भारत"))
            assertEquals(output, result.searchable)
            PDDocument.load(output).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val stored = PDFTextStripper().getText(doc)
                assertTrue(stored.uppercase().contains("LOCAL"))
                assertTrue(stored.filterNot(Char::isWhitespace).contains("भारत"))
            }

            val hindiWork = File(cache.input, "hindi").apply { mkdir() }
            val hindi = OcrProcessor(app, renderer).process(image, images.inspect(image), hindiWork,
                File(cache.output, "hindi.pdf"), OcrLanguage.HINDI, false) {}
            assertTrue(hindi.pages.single().contains("भारत"))
            assertArrayEquals(digest, checksum(image))
        }
    }

    @Test fun keepsRotatedCroppedPagesVisibleAndExistingTextSingle() = runBlocking {
        session { cache, renderer ->
            val source = scannedPdf(cache.input)
            val before = checksum(source)
            val work = File(cache.input, "work").apply { mkdir() }
            val output = File(cache.output, "searchable.pdf")
            val progress = mutableListOf<OcrProgress>()
            val result = OcrProcessor(app, renderer).process(source, null, work, output, OcrLanguage.ENGLISH, false, progress::add)
            assertEquals(2, result.pages.size)
            assertTrue(result.pages.first().uppercase().contains("LOCAL"))
            assertTrue(result.pages.last().contains("Existing PDF text"))
            assertEquals(2, progress.last().completed)
            assertEquals(2, progress.last().total)
            assertEquals(output, result.searchable)
            assertEquals(pdf.inspect(source, work), pdf.inspect(output, work))
            PDDocument.load(output).use { doc ->
                val text = PDFTextStripper().getText(doc)
                assertTrue(text.uppercase().contains("LOCAL"))
                assertEquals(1, Regex("Existing PDF text").findAll(text).count())
                val a = rendered(source, 0)
                val b = rendered(output, 0)
                try {
                    assertTrue("The hidden OCR layer changed visible pixels", a.sameAs(b))
                } finally {
                    a.recycle()
                    b.recycle()
                }
            }
            assertArrayEquals(before, checksum(source))
            assertFalse(work.list().orEmpty().any { it.endsWith(".png") })
        }
    }

    @Test fun cancelledJobDiscardsOutputAndPageRaster() = runBlocking {
        session { cache, renderer ->
            val source = scannedPdf(cache.input)
            val work = File(cache.input, "cancel-work").apply { mkdir() }
            val output = File(cache.output, "cancelled.pdf")
            coroutineScope {
                val job = async {
                    val ownJob = requireNotNull(coroutineContext[Job])
                    OcrProcessor(app, renderer).process(source, null, work, output, OcrLanguage.ENGLISH, false) {
                        if (it.completed == 1) ownJob.cancel()
                    }
                }
                try {
                    job.await()
                    error("Expected OCR cancellation")
                } catch (_: CancellationException) {
                    assertFalse(output.exists())
                    assertFalse(work.list().orEmpty().any { it.endsWith(".png") })
                    assertTrue(source.isFile)
                }
            }
        }
    }

    @Test fun existingTextIsReturnedWithoutADuplicateLayer() = runBlocking {
        session { cache, renderer ->
            val source = File(cache.input, "existing.pdf")
            PDDocument().use { document ->
                addTextPage(document)
                document.save(source)
            }
            val result = OcrProcessor(app, renderer).process(source, null, File(cache.input, "native").apply { mkdir() },
                File(cache.output, "not-needed.pdf"), OcrLanguage.ENGLISH, false) {}
            assertNotNull(result.pages.single())
            assertEquals("Existing PDF text", result.pages.single())
            assertNull(result.searchable)
        }
    }

    @Test fun exportsEditedTextAsUtf8ThroughSaveWorkflow() = runBlocking {
        session { cache, _ ->
            val source = File(cache.output, "editable.png")
            val bitmap = printImage(listOf("LOCAL SEARCH", "PRINTED SAMPLE"))
            try {
                source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            val authority = "${app.packageName}.exports"
            val destination = File(cache.output, "edited.txt").apply { createNewFile() }
            val owner = ViewModelStore()
            val model = withContext(Dispatchers.Main) {
                val provider = ViewModelProvider(owner, ViewModelProvider.AndroidViewModelFactory.getInstance(app))
                provider[OcrViewModel::class.java]
            }
            try {
                withContext(Dispatchers.Main) { model.pick(FileProvider.getUriForFile(app, authority, source)) }
                withTimeout(20_000) { model.state.first { it.input != null && it.operation == null } }
                withContext(Dispatchers.Main) { model.start(OcrLanguage.ENGLISH, false) }
                val finished = withTimeout(30_000) { model.state.first { it.operation == null } }
                assertNotNull(finished.result)
                val corrected = "Edited sample · संपादित पाठ"
                withContext(Dispatchers.Main) {
                    model.edit(0, corrected)
                    model.save(FileProvider.getUriForFile(app, authority, destination), false)
                }
                withTimeout(20_000) { model.state.first { it.operation == null } }
                assertEquals(corrected, destination.readText(Charsets.UTF_8))
            } finally {
                withContext(Dispatchers.Main) { owner.clear() }
            }
        }
    }

    private fun scannedPdf(directory: File): File {
        val source = File(directory, "synthetic.pdf")
        val bitmap = printImage(listOf("LOCAL SEARCH", "PRINTED SAMPLE"))
        try {
            PDDocument().use { document ->
                val page = PDPage(PDRectangle(410f, 610f)).apply {
                    cropBox = PDRectangle(17f, 29f, 360f, 550f)
                    rotation = 90
                }
                document.addPage(page)
                val picture = LosslessFactory.createFromImage(document, bitmap)
                PDPageContentStream(document, page).use { stream ->
                    stream.transform(Matrix(0f, 1f, -1f, 0f, 377f, 29f))
                    stream.drawImage(picture, 0f, 0f, 550f, 360f)
                }
                addTextPage(document)
                document.save(source)
            }
        } finally {
            bitmap.recycle()
        }
        return source
    }

    @Suppress("DEPRECATION")
    private fun addTextPage(document: PDDocument) {
        val page = PDPage(PDRectangle(380f, 510f))
        document.addPage(page)
        PDPageContentStream(document, page).use { stream ->
            stream.beginText()
            stream.setFont(PDType1Font.HELVETICA, 25f)
            stream.newLineAtOffset(35f, 405f)
            stream.showText("Existing PDF text")
            stream.endText()
        }
    }

    private fun printImage(lines: List<String>, bilingual: Boolean = false): Bitmap {
        val bitmap = Bitmap.createBitmap(1500, 980, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 105f }
        lines.forEachIndexed { index, text ->
            paint.typeface = if (bilingual && index > 0)
                Typeface.createFromAsset(app.assets, "ocr/NotoSansDevanagari-Regular.ttf") else Typeface.DEFAULT
            canvas.drawText(text, 115f, 235f + index * 185f, paint)
        }
        return bitmap
    }

    private fun rendered(file: File, index: Int): Bitmap =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                renderer.openPage(index).use { page ->
                    Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(Color.WHITE)
                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }

    private fun checksum(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private suspend fun session(test: suspend (SessionStore.Session, PdfRenderClient) -> Unit) {
        val cache = app.sessions.create()
        val renderer = PdfRenderClient(app)
        try {
            test(cache, renderer)
        } finally {
            renderer.close()
            app.sessions.close(cache)
        }
    }
}
