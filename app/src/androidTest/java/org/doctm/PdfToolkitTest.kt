package org.doctm

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.doctm.data.SessionStore
import org.doctm.processing.OutputFormat
import org.doctm.processing.PDF_MAX_OUTPUT_BYTES
import org.doctm.processing.PdfException
import org.doctm.processing.PdfPageSource
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.Pixels
import org.doctm.processing.inputSignature
import org.doctm.ui.PdfViewModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfToolkitTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DocApplication
    private val engine = PdfPages(app)

    @Test fun mergesReordersDuplicatesAndRotatesWithoutRasterizing() = runBlocking {
        withSession { session ->
            val a = pdf(session.input, "a.pdf", listOf(PDRectangle(300f, 400f), PDRectangle(360f, 210f)))
            val b = pdf(session.input, "b.pdf", listOf(PDRectangle(100f, 250f)))
            val aBefore = checksum(a)
            val bBefore = checksum(b)
            val output = File(session.output, "composed.pdf")
            val plan = listOf(PdfPageSource(b, 0), PdfPageSource(a, 1, 90), PdfPageSource(a, 1, 180))
            val counts = mutableListOf<Int>()
            engine.write(plan, output, session.input, PDF_MAX_OUTPUT_BYTES, counts::add)
            assertEquals(listOf(1, 2, 3), counts)
            val info = engine.inspect(output, session.input)
            assertEquals(listOf(100f, 360f, 360f), info.map { it.width })
            assertEquals(listOf(250f, 210f, 210f), info.map { it.height })
            assertEquals(listOf(0, 90, 180), info.map { it.rotation })
            PDDocument.load(output).use { doc ->
                val text = PDFTextStripper().getText(doc)
                assertTrue(text.indexOf("b.pdf page 1") in 0 until text.indexOf("a.pdf page 2"))
                assertEquals(2, Regex("a\\.pdf page 2").findAll(text).count())
                assertFalse(text.contains("a.pdf page 1"))
                assertTrue(doc.pages.all { it.annotations.isEmpty() })
                assertNull(doc.documentCatalog.cosObject.getDictionaryObject(COSName.OPEN_ACTION))
            }
            assertArrayEquals(aBefore, checksum(a))
            assertArrayEquals(bBefore, checksum(b))
        }
    }

    @Test fun rejectsMalformedAndEncryptedDocuments() = runBlocking {
        withSession { session ->
            val malformed = File(session.input, "broken.pdf").apply { writeText("%PDF-1.7\n1 0 obj\n<<") }
            assertProblem(PdfProblem.INVALID) { engine.inspect(malformed, session.input) }
            for (password in listOf("synthetic-password", "")) {
                val file = File(session.input, "encrypted.pdf")
                PDDocument().use { doc ->
                    doc.addPage(PDPage())
                    val policy = StandardProtectionPolicy("synthetic-owner", password, AccessPermission()).apply {
                        encryptionKeyLength = 128
                    }
                    doc.protect(policy)
                    doc.save(file)
                }
                assertProblem(PdfProblem.ENCRYPTED) { engine.inspect(file, session.input) }
                assertProblem(PdfProblem.ENCRYPTED) {
                    engine.write(listOf(PdfPageSource(file, 0)), File(session.output, "locked.pdf"), session.input, 100_000)
                }
                assertFalse(File(session.output, "locked.pdf").exists())
            }
        }
    }

    @Test fun opensAndExportsAPartOfALargeDocument() = runBlocking {
        withSession { session ->
            val source = pdf(session.input, "large.pdf", List(180) { PDRectangle(230f, 420f) })
            val original = checksum(source)
            assertEquals(180, engine.inspect(source, session.input).size)
            val part = File(session.output, "last.pdf")
            engine.write(listOf(PdfPageSource(source, 179)), part, session.input, PDF_MAX_OUTPUT_BYTES)
            PDDocument.load(part).use {
                assertEquals(1, it.numberOfPages)
                assertTrue(PDFTextStripper().getText(it).contains("large.pdf page 180"))
            }
            assertArrayEquals(original, checksum(source))
            val excessive = pdf(session.input, "too-many.pdf", List(251) { PDRectangle(230f, 420f) })
            assertProblem(PdfProblem.LIMIT) { engine.inspect(excessive, session.input) }
        }
    }

    @Test fun isolatedRendererConvertsRotatedPdfToAllSupportedImageFormats() = runBlocking {
        withSession { session ->
            val source = pdf(session.input, "color.pdf", listOf(PDRectangle(200f, 100f)))
            val renderer = PdfRenderClient(app)
            try {
                for (format in listOf(OutputFormat.JPEG, OutputFormat.PNG, OutputFormat.WEBP)) {
                    val file = File(session.output, "render.${format.extension}")
                    val pixels = renderer.render(PdfPageSource(source, 0, 90), file, 400, format, enlarge = true)
                    assertEquals(Pixels(200, 400), pixels)
                    assertEquals(format, inputSignature(ByteArray(32).also { header -> file.inputStream().use { it.read(header) } }))
                    val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path))
                    try {
                        assertEquals(pixels, Pixels(bitmap.width, bitmap.height))
                        val color = bitmap.getPixel(100, 250)
                        assertTrue(Color.red(color) > 220 && Color.green(color) < 50)
                    } finally { bitmap.recycle() }
                }
            } finally {
                renderer.close()
            }
        }
    }

    @Test fun splitsAndSavesAnArchiveThroughThePdfWorkflow() = runBlocking {
        withSession { fixture ->
            val first = pdf(fixture.output, "part-source.pdf", List(3) { PDRectangle(250f, 360f) })
            val before = checksum(first)
            val store = ViewModelStore()
            val model = withContext(Dispatchers.Main) {
                ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[PdfViewModel::class.java]
            }
            try {
                withContext(Dispatchers.Main) { model.add(listOf(uri(first))) }
                val ready = withTimeout(30_000) { model.state.first { it.job == null && it.pages.isNotEmpty() } }
                val firstId = ready.pages.first().id
                withContext(Dispatchers.Main) {
                    model.duplicate(firstId)
                    model.move(firstId, 3)
                    model.rotate(firstId)
                    model.remove(ready.pages[1].id)
                    model.duplicate(ready.pages[2].id)
                    model.exportPdf(extract = false, splitSize = 2)
                }
                val result = withTimeout(30_000) { model.state.first { it.job == null && it.results.isNotEmpty() } }
                assertEquals(listOf(2, 2), result.results.map { it.pages })
                val archive = requireNotNull(result.archive)
                val saved = File(fixture.output, "saved.zip").apply { createNewFile() }
                withContext(Dispatchers.Main) { model.save(uri(saved), archive.file.name) }
                withTimeout(30_000) { model.state.first { it.job == null && it.saved } }
                ZipFile(saved).use {
                    assertEquals(listOf("doc-part-1.pdf", "doc-part-2.pdf"), it.entries().toList().map { entry -> entry.name })
                }
                assertEquals(90, engine.inspect(result.results.last().file, fixture.input).last().rotation)
                for (part in result.results) {
                    PDDocument.load(part.file).use { assertFalse(PDFTextStripper().getText(it).contains("page 2")) }
                }
                assertArrayEquals(before, checksum(first))
            } finally {
                withContext(Dispatchers.Main) { store.clear() }
            }
        }
    }

    private fun pdf(dir: File, name: String, sizes: List<PDRectangle>): File {
        val file = File(dir, name)
        PDDocument().use { document ->
            sizes.forEachIndexed { index, size ->
                val page = PDPage(size)
                document.addPage(page)
                PDPageContentStream(document, page).use { content ->
                    content.setNonStrokingColor(1f, 0f, 0f)
                    content.addRect(0f, 0f, size.width, size.height)
                    content.fill()
                    content.beginText()
                    content.setFont(PDType1Font.HELVETICA, 11f)
                    content.setNonStrokingColor(0f, 0f, 0f)
                    content.newLineAtOffset(12f, 20f)
                    content.showText("$name page ${index + 1}")
                    content.endText()
                }
                if (index == 0) {
                    val note = PDAnnotationText().apply { rectangle = PDRectangle(10f, 35f, 15f, 15f) }
                    page.annotations.add(note)
                }
            }
            document.save(file)
        }
        return file
    }

    private suspend fun assertProblem(problem: PdfProblem, action: suspend () -> Unit) {
        val thrown = runCatching { action() }.exceptionOrNull()
        assertEquals(problem, (thrown as? PdfException)?.problem)
    }

    private fun uri(file: File) = FileProvider.getUriForFile(app, "${app.packageName}.exports", file)

    private fun checksum(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private suspend fun withSession(action: suspend (SessionStore.Session) -> Unit) {
        val session = app.sessions.create()
        try { action(session) } finally { app.sessions.close(session) }
    }
}
