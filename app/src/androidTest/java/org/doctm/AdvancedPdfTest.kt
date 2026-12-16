package org.doctm

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.doctm.data.SessionStore
import org.doctm.processing.AdvancedOperation
import org.doctm.processing.AdvancedPdf
import org.doctm.processing.AdvancedPdfException
import org.doctm.processing.AdvancedProblem
import org.doctm.processing.CropInsets
import org.doctm.processing.PdfEditRequest
import org.doctm.processing.PdfException
import org.doctm.processing.PdfPages
import org.doctm.processing.PdfPoint
import org.doctm.processing.PdfProblem
import org.doctm.processing.PdfRenderClient
import org.doctm.processing.Pixels
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdvancedPdfTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DocApplication
    private val pdf = PdfPages(app)

    @Test fun verifiesAes256AndRejectsWrongAndFullPermissionUserPasswords() = runBlocking {
        session { cache, engine ->
            val source = sample(cache.input)
            val original = source.readBytes()
            val protected = File(cache.output, "protected.pdf")
            val password = "synthetic-owner-123"
            engine.export(source, protected, cache.input, PdfEditRequest(AdvancedOperation.PROTECT), password)
            assertThrows(InvalidPasswordException::class.java) { PDDocument.load(protected).close() }
            PDDocument.load(protected, password).use {
                assertEquals(256, it.encryption.length)
                assertEquals(6, it.encryption.revision)
                assertEquals(COSName.AESV3, it.encryption.stdCryptFilterDictionary.cryptFilterMethod)
                assertTrue(PDFTextStripper().getText(it).contains("Synthetic visible text"))
            }
            assertTrue(engine.inspect(protected, cache.input).locked)
            val cleared = File(cache.output, "cleared.pdf")
            engine.export(protected, cleared, cache.input, PdfEditRequest(AdvancedOperation.REMOVE_PASSWORD), password)
            PDDocument.load(cleared).use { assertFalse(it.isEncrypted) }
            val distinct = File(cache.output, "distinct-passwords.pdf")
            PDDocument.load(source).use {
                it.protect(StandardProtectionPolicy(password, "synthetic-reader", AccessPermission()).apply {
                    encryptionKeyLength = 256
                    isPreferAES = true
                })
                it.save(distinct)
            }
            val denied = File(cache.output, "denied.pdf")
            try {
                engine.export(distinct, denied, cache.input, PdfEditRequest(AdvancedOperation.REMOVE_PASSWORD), "synthetic-reader")
                error("Reader password must not authorize removal")
            } catch (error: AdvancedPdfException) {
                assertEquals(AdvancedProblem.OWNER_REQUIRED, error.problem)
            }
            try {
                engine.export(distinct, denied, cache.input, PdfEditRequest(AdvancedOperation.REMOVE_PASSWORD), "incorrect")
                error("Expected bad password")
            } catch (error: PdfException) {
                assertEquals(PdfProblem.ENCRYPTED, error.problem)
            }
            assertFalse(denied.exists())
            assertArrayEquals(original, source.readBytes())
        }
    }

    @Test fun marksNotesAndDrawingsAndPreservesExistingText() = runBlocking {
        session { cache, engine ->
            val source = sample(cache.input)
            val original = source.readBytes()
            val note = File(cache.output, "note.pdf")
            val marked = File(cache.output, "marked.pdf")
            val numbered = File(cache.output, "numbered.pdf")
            val signedDrawing = File(cache.output, "drawing.pdf")
            engine.export(source, note, cache.input, PdfEditRequest(AdvancedOperation.NOTE, text = "Synthetic note"))
            PDDocument.load(note).use { assertEquals("Synthetic note", it.getPage(0).annotations.single().contents) }
            engine.export(note, marked, cache.input, PdfEditRequest(AdvancedOperation.WATERMARK, text = "SAMPLE"))
            engine.export(marked, numbered, cache.input, PdfEditRequest(AdvancedOperation.NUMBER))
            engine.export(numbered, signedDrawing, cache.input, PdfEditRequest(AdvancedOperation.SIGNATURE,
                strokes = listOf(listOf(PdfPoint(.04f, .7f), PdfPoint(.4f, .25f), PdfPoint(.85f, .52f)))))
            PDDocument.load(signedDrawing).use {
                assertTrue(it.signatureDictionaries.isEmpty())
                val text = PDFTextStripper().getText(it)
                assertTrue(text.contains("Synthetic visible text"))
                assertTrue(text.contains("SAMPLE"))
                assertTrue(text.lineSequence().any { line -> line.trim() == "1" })
                assertEquals(90, it.getPage(0).rotation)
                assertEquals("Synthetic note", it.getPage(0).annotations.single().contents)
            }
            val before = render(numbered)
            val after = render(signedDrawing)
            try { assertFalse(before.sameAs(after)) } finally { before.recycle(); after.recycle() }
            assertArrayEquals(original, source.readBytes())
        }
    }

    @Suppress("DEPRECATION")
    @Test fun fillsAndFlattensFormsWithVisibleAppearance() = runBlocking {
        session { cache, engine ->
            val source = File(cache.input, "form.pdf")
            PDDocument().use { document ->
                val page = PDPage(PDRectangle(300f, 420f))
                document.addPage(page)
                val form = PDAcroForm(document)
                document.documentCatalog.acroForm = form
                form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
                form.defaultAppearance = "/Helv 14 Tf 0 g"
                val field = PDTextField(form).apply { partialName = "name" }
                form.fields.add(field)
                val widget = field.widgets.single()
                widget.rectangle = PDRectangle(35f, 200f, 220f, 35f)
                widget.page = page
                page.annotations.add(widget)
                field.setValue("Original")
                document.save(source)
            }
            val filled = File(cache.output, "filled.pdf")
            val flattened = File(cache.output, "form-flat.pdf")
            assertEquals("name", engine.inspect(source, cache.input).fields.single().name)
            engine.export(source, filled, cache.input, PdfEditRequest(AdvancedOperation.FILL,
                fields = mapOf("name" to "Synthetic filled field")))
            PDDocument.load(filled).use {
                assertEquals("Synthetic filled field", it.documentCatalog.acroForm.getField("name").valueAsString)
            }
            engine.export(filled, flattened, cache.input, PdfEditRequest(AdvancedOperation.FLATTEN_FORM))
            PDDocument.load(flattened).use {
                assertTrue(it.documentCatalog.acroForm?.fieldTree?.none() ?: true)
                assertTrue(it.getPage(0).annotations.isEmpty())
                assertTrue(PDFTextStripper().getText(it).contains("Synthetic filled field"))
            }
        }
    }

    @Test fun testsMetadataCropResizeFlattenAndSignedConsent() = runBlocking {
        session { cache, engine ->
            val input = sample(cache.input, signed = true)
            val info = engine.inspect(input, cache.input)
            assertTrue(info.signed)
            assertTrue(info.metadata.any { it.second == "Synthetic author" })
            assertTrue(info.xmp.orEmpty().contains("Synthetic XMP"))
            val stripped = File(cache.output, "stripped.pdf")
            try {
                engine.export(input, stripped, cache.input, PdfEditRequest(AdvancedOperation.STRIP_METADATA))
                error("Expected signed-document consent")
            } catch (error: AdvancedPdfException) {
                assertEquals(AdvancedProblem.SIGNED, error.problem)
            }
            assertFalse(stripped.exists())
            engine.export(input, stripped, cache.input, PdfEditRequest(AdvancedOperation.STRIP_METADATA, acceptSigned = true))
            PDDocument.load(stripped).use {
                assertNull(it.documentInformation.author)
                assertNull(it.documentCatalog.metadata)
                assertNull(it.getPage(0).metadata)
            }
            val cropped = File(cache.output, "crop.pdf")
            val resized = File(cache.output, "size.pdf")
            val flattened = File(cache.output, "raster.pdf")
            engine.export(stripped, cropped, cache.input, PdfEditRequest(AdvancedOperation.CROP,
                crop = CropInsets(left = 10, top = 20), acceptSigned = true))
            val crop = pdf.inspect(cropped, cache.input).first()
            assertEquals(360f, crop.displayWidth, 0.01f)
            assertEquals(240f, crop.displayHeight, 0.01f)
            engine.export(cropped, resized, cache.input, PdfEditRequest(AdvancedOperation.RESIZE,
                size = Pixels(550, 700), acceptSigned = true))
            val resizedInfo = pdf.inspect(resized, cache.input).first()
            assertEquals(550f, resizedInfo.displayWidth, 0f)
            assertEquals(700f, resizedInfo.displayHeight, 0f)
            engine.export(resized, flattened, cache.input, PdfEditRequest(AdvancedOperation.FLATTEN_PAGES, acceptSigned = true))
            PDDocument.load(flattened).use {
                assertTrue(PDFTextStripper().getText(it).isBlank())
                assertEquals(2, it.numberOfPages)
                assertEquals(550f, it.getPage(0).cropBox.width, 0f)
            }
        }
    }

    @Test fun rejectsMalformedInputAndDeletesCancelledCopy() = runBlocking {
        session { cache, engine ->
            val broken = File(cache.input, "broken.pdf").apply { writeText("%PDF-1.7\n1 0 obj\n<<") }
            val output = File(cache.output, "aborted.pdf")
            try {
                engine.export(broken, output, cache.input, PdfEditRequest(AdvancedOperation.NUMBER))
                error("Expected malformed PDF rejection")
            } catch (error: PdfException) {
                assertEquals(PdfProblem.INVALID, error.problem)
            }
            assertFalse(output.exists())
            val source = sample(cache.input)
            try {
                engine.export(source, output, cache.input, PdfEditRequest(AdvancedOperation.NUMBER)) { _, _ ->
                    throw CancellationException()
                }
                error("Expected cancellation")
            } catch (_: CancellationException) {
                assertFalse(output.exists())
            }
            assertTrue(source.isFile)
        }
    }

    @Suppress("DEPRECATION")
    private fun sample(directory: File, signed: Boolean = false): File {
        val output = File(directory, "sample.pdf")
        PDDocument().use { document ->
            for (index in 0..1) {
                val page = PDPage(PDRectangle(340f, 450f)).apply {
                    cropBox = PDRectangle(10f, 15f, 300f, 400f)
                    if (index == 0) rotation = 90
                }
                document.addPage(page)
                PDPageContentStream(document, page).use {
                    it.beginText()
                    it.setFont(PDType1Font.HELVETICA, 14f)
                    it.newLineAtOffset(85f, 160f)
                    it.showText("Synthetic visible text")
                    it.endText()
                }
            }
            document.documentInformation.author = "Synthetic author"
            val xml = "<synthetic>Synthetic XMP</synthetic>".toByteArray(Charsets.UTF_8)
            document.documentCatalog.metadata = PDMetadata(document).apply { importXMPMetadata(xml) }
            document.getPage(0).metadata = PDMetadata(document).apply { importXMPMetadata(xml) }
            if (signed) document.documentCatalog.cosObject.setItem(COSName.getPDFName("Perms"), COSDictionary().apply {
                setItem(COSName.getPDFName("DocMDP"), COSDictionary().apply {
                    setName(COSName.TYPE, "Sig")
                })
            })
            document.save(output)
        }
        return output
    }

    private fun render(file: File): Bitmap =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                renderer.openPage(0).use { page ->
                    Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also {
                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }

    private suspend fun session(block: suspend (SessionStore.Session, AdvancedPdf) -> Unit) {
        val cache = app.sessions.create()
        val renderer = PdfRenderClient(app)
        try {
            block(cache, AdvancedPdf(pdf, renderer) { app.assets.open("ocr/NotoSans-Regular.ttf") })
        } finally {
            renderer.close()
            app.sessions.close(cache)
        }
    }
}
