package org.doctm.processing

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal enum class AdvancedOperation {
    NOTE, WATERMARK, NUMBER, SIGNATURE, FILL, FLATTEN_FORM, FLATTEN_PAGES,
    CROP, RESIZE, STRIP_METADATA, PROTECT, REMOVE_PASSWORD,
}

internal enum class AdvancedProblem { PASSWORD, OWNER_REQUIRED, SIGNED, FORM, PLACEMENT, TEXT, PAGE_SIZE }
internal class AdvancedPdfException(val problem: AdvancedProblem) : Exception()

internal const val PDF_SIGNATURE_ASPECT = 3f

internal data class PdfPoint(val x: Float, val y: Float) {
    val valid get() = x in 0f..1f && y in 0f..1f
}

internal data class PdfFieldInfo(
    val name: String,
    val value: String,
    val choices: List<String> = emptyList(),
)

internal data class AdvancedPdfInfo(
    val pages: List<PdfPageInfo>,
    val signed: Boolean,
    val metadata: List<Pair<String, String>>,
    val xmp: String?,
    val fields: List<PdfFieldInfo>,
    val locked: Boolean = false,
)

internal data class PdfEditRequest(
    val operation: AdvancedOperation,
    val page: Int = 0,
    val allPages: Boolean = false,
    val position: PdfPoint = PdfPoint(.5f, .5f),
    val text: String = "",
    val strokes: List<List<PdfPoint>> = emptyList(),
    val fields: Map<String, String> = emptyMap(),
    val crop: CropInsets = CropInsets(),
    val size: Pixels? = null,
    val acceptSigned: Boolean = false,
)

internal class AdvancedPdf(
    private val pdf: PdfPages,
    private val renderer: PdfRenderClient,
    private val font: () -> InputStream,
) {
    suspend fun hasSignatures(file: File, work: File): Boolean =
        pdf.withDocument(file, work, ::signed)

    suspend fun inspect(file: File, work: File): AdvancedPdfInfo = try {
        pdf.withDocument(file, work) { document ->
            val metadata = document.documentInformation.cosObject
            val fields = supportedFields(document).map { (name, field) ->
                PdfFieldInfo(name, value(field), choices(field))
            }
            val xmp = document.documentCatalog.metadata?.exportXMPMetadata()?.use {
                val chars = CharArray(16_384)
                val count = it.reader(Charsets.UTF_8).read(chars)
                if (count > 0) String(chars, 0, count) else null
            }
            AdvancedPdfInfo(pageInfo(document), signed(document), metadata.keySet().take(64).mapNotNull { key ->
                val entry = metadata.getDictionaryObject(key) as? COSString
                entry?.let { key.name.take(100) to it.string.take(2048) }
            }, xmp, fields)
        }
    } catch (error: PdfException) {
        if (error.problem != PdfProblem.ENCRYPTED) throw error
        AdvancedPdfInfo(emptyList(), false, emptyList(), null, emptyList(), locked = true)
    }

    suspend fun export(
        source: File,
        output: File,
        work: File,
        request: PdfEditRequest,
        password: String = "",
        onPage: (Int, Int) -> Unit = { _, _ -> },
    ) {
        var complete = false
        try {
            checkWorkingSpace(work)
            if (request.operation == AdvancedOperation.PROTECT &&
                (password.length < 8 || password.toByteArray(Charsets.UTF_8).size > 127 ||
                    password.any(Char::isISOControl))
            ) throw AdvancedPdfException(AdvancedProblem.PASSWORD)

            val removePassword = request.operation == AdvancedOperation.REMOVE_PASSWORD
            if (removePassword && password.isEmpty()) throw AdvancedPdfException(AdvancedProblem.PASSWORD)

            val expected = when {
                removePassword -> pdf.withPassword(source, work, password) { document ->
                    if (!document.isEncrypted || document.encryption?.filter != "Standard" ||
                        document.currentAccessPermission.isReadOnly || !document.currentAccessPermission.isOwnerPermission
                    ) {
                        throw AdvancedPdfException(AdvancedProblem.OWNER_REQUIRED)
                    }
                    requireSignedConsent(document, request)
                    val geometry = pageInfo(document)
                    document.isAllSecurityToBeRemoved = true
                    writeBounded(output, PDF_MAX_FILE_BYTES, document::save)
                    geometry
                }
                request.operation == AdvancedOperation.FLATTEN_PAGES -> {
                    val pages = pdf.withDocument(source, work) {
                        requireSignedConsent(it, request)
                        pageInfo(it)
                    }
                    if (pages.size > PDF_MAX_EXPORTS) throw ProcessingFailure(Failure.LIMIT)
                    val raster = File.createTempFile("flatten-", ".jpg", work)
                    try {
                        PdfCompression(pdf, renderer).rasterize(source, pages, output, raster, work,
                            PdfCompression.RasterSettings(2200, 94), PDF_MAX_FILE_BYTES) { onPage(it, pages.size) }
                    } finally {
                        raster.delete()
                    }
                    pages.map { PdfPageInfo(it.displayWidth, it.displayHeight, 0, it.userUnit) }
                }
                else -> pdf.withDocument(source, work) { document ->
                    requireSignedConsent(document, request)
                    pageInfo(document)
                    apply(document, request, password, onPage)
                    val geometry = pageInfo(document)
                    writeBounded(output, PDF_MAX_FILE_BYTES, document::save)
                    geometry
                }
            }
            if (request.operation == AdvancedOperation.PROTECT) {
                verifyEncryption(output, work, password, expected)
            } else if (pdf.inspect(output, work) != expected) throw ProcessingFailure(Failure.PROCESS)
            coroutineContext.ensureActive()
            complete = true
        } finally {
            if (!complete) output.delete()
        }
    }

    private suspend fun verifyEncryption(
        file: File, work: File, password: String, expected: List<PdfPageInfo>,
    ) {
        pdf.withPassword(file, work, password) { document ->
            val encryption = document.encryption
            if (!document.isEncrypted || encryption == null || encryption.length != 256 ||
                encryption.revision != 6 || encryption.stdCryptFilterDictionary?.cryptFilterMethod != COSName.AESV3 ||
                encryption.stringFilterName != COSName.STD_CF || encryption.streamFilterName != COSName.STD_CF ||
                pageInfo(document) != expected
            ) throw ProcessingFailure(Failure.PROCESS)
        }
        try {
            pdf.withPassword(file, work, "") { throw ProcessingFailure(Failure.PROCESS) }
        } catch (error: PdfException) {
            if (error.problem != PdfProblem.ENCRYPTED) throw error
        }
    }

    private suspend fun apply(document: PDDocument, request: PdfEditRequest, password: String, progress: (Int, Int) -> Unit) {
        when (request.operation) {
            AdvancedOperation.FILL -> fill(document, request.fields)
            AdvancedOperation.FLATTEN_FORM -> flattenForm(document)
            AdvancedOperation.STRIP_METADATA -> stripMetadata(document)
            AdvancedOperation.PROTECT -> {
                document.version = maxOf(1.7f, document.version)
                document.protect(StandardProtectionPolicy(password, password, AccessPermission()).apply {
                    encryptionKeyLength = 256
                    isPreferAES = true
                })
            }
            else -> {
                val count = document.numberOfPages
                if (request.page !in 0 until count) throw PdfException(PdfProblem.INVALID)
                val pages = if (request.allPages || request.operation == AdvancedOperation.NUMBER) 0 until count
                    else request.page..request.page
                val face by lazy { font().use { PDType0Font.load(document, it) } }
                for ((index, number) in pages.withIndex()) {
                    coroutineContext.ensureActive()
                    val page = document.getPage(number)
                    val space = PageSpace(page)
                    when (request.operation) {
                        AdvancedOperation.NOTE -> note(document, page, space, request)
                        AdvancedOperation.WATERMARK -> stamp(document, page, space, face, request.text, PdfPoint(.5f, .5f), 38f, .26f)
                        AdvancedOperation.NUMBER -> stamp(document, page, space, face, (number + 1).toString(), PdfPoint(.5f, .94f), 15f, 1f)
                        AdvancedOperation.SIGNATURE -> signature(document, page, space, request)
                        AdvancedOperation.CROP -> crop(page, space, request.crop)
                        AdvancedOperation.RESIZE -> resize(page, space, request.size ?: throw ProcessingFailure(Failure.DIMENSIONS))
                        else -> throw ProcessingFailure(Failure.UNSUPPORTED)
                    }
                    progress(index + 1, pages.last - pages.first + 1)
                }
            }
        }
    }

    private fun note(document: PDDocument, page: PDPage, space: PageSpace, request: PdfEditRequest) {
        if (!request.position.valid || request.text.isBlank() || request.text.length > 1000) {
            throw AdvancedPdfException(AdvancedProblem.TEXT)
        }
        val left = request.position.x.coerceAtMost(.92f)
        val top = request.position.y.coerceAtMost(.92f)
        val note = PDAnnotationText().apply {
            contents = request.text.trim()
            rectangle = space.box(PdfPoint(left, top), PdfPoint(left + .075f, top + .075f))
            isPrinted = true
            setPage(page)
            constructAppearances(document)
        }
        page.annotations = page.annotations + note
    }

    private fun stamp(
        document: PDDocument, page: PDPage, space: PageSpace, font: PDType0Font, text: String,
        position: PdfPoint, requestedSize: Float, opacity: Float,
    ) {
        val line = text.trim()
        if (line.isEmpty() || line.length > 160 || line.any(Char::isISOControl)) throw AdvancedPdfException(AdvancedProblem.TEXT)
        val unitWidth = try { font.getStringWidth(line) / 1000f }
        catch (_: IllegalArgumentException) { throw AdvancedPdfException(AdvancedProblem.TEXT) }
        if (unitWidth <= 0) throw AdvancedPdfException(AdvancedProblem.TEXT)
        val size = minOf(requestedSize / page.userUnit, space.width * .85f / unitWidth, space.height * .055f)
        val horizontalOffset = unitWidth * size / (2 * space.width)
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            stream.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = opacity })
            stream.setNonStrokingColor(.15f, .15f, .15f)
            stream.beginText()
            stream.setFont(font, size)
            stream.setTextMatrix(space.matrix(position.copy(x = position.x - horizontalOffset)))
            stream.showText(line)
            stream.endText()
        }
    }

    private fun signature(document: PDDocument, page: PDPage, space: PageSpace, request: PdfEditRequest) {
        val lines = request.strokes
        if (!request.position.valid || lines.none { it.size >= 2 } || lines.sumOf { it.size } > 6000 ||
            lines.any { stroke -> stroke.any { !it.valid } }
        ) throw AdvancedPdfException(AdvancedProblem.PLACEMENT)
        val drawingWidth = minOf(space.width * .32f, space.height * .11f * PDF_SIGNATURE_ASPECT)
        val widthFraction = drawingWidth / space.width
        val heightFraction = drawingWidth / (PDF_SIGNATURE_ASPECT * space.height)
        val left = (request.position.x - widthFraction / 2).coerceIn(0f, 1f - widthFraction)
        val top = (request.position.y - heightFraction / 2).coerceIn(0f, 1f - heightFraction)
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            stream.setStrokingColor(.1f, .15f, .36f)
            stream.setLineWidth(minOf(space.width, space.height).div(320f))
            stream.setLineCapStyle(1)
            stream.setLineJoinStyle(1)
            for (line in lines.filter { it.size >= 2 }) {
                for ((i, point) in line.withIndex()) {
                    val (x, y) = space.coordinates(PdfPoint(left + widthFraction * point.x, top + heightFraction * point.y))
                    if (i == 0) stream.moveTo(x, y) else stream.lineTo(x, y)
                }
                stream.stroke()
            }
        }
    }

    private fun crop(page: PDPage, space: PageSpace, trim: CropInsets) {
        val trims = listOf(trim.left, trim.top, trim.right, trim.bottom)
        if (trims.any { it !in 0..95 } || trim.left + trim.right > 95 || trim.top + trim.bottom > 95 ||
            trims.all { it == 0 }
        ) throw AdvancedPdfException(AdvancedProblem.PLACEMENT)
        page.cropBox = space.box(PdfPoint(trim.left / 100f, trim.top / 100f),
            PdfPoint(1f - trim.right / 100f, 1f - trim.bottom / 100f))
    }

    private fun resize(page: PDPage, space: PageSpace, size: Pixels) {
        if (size.width !in 72..14_400 || size.height !in 72..14_400) throw AdvancedPdfException(AdvancedProblem.PAGE_SIZE)
        val width = (if (space.turned) size.height else size.width) / page.userUnit
        val height = (if (space.turned) size.width else size.height) / page.userUnit
        if (width !in 1f..20_000f || height !in 1f..20_000f) throw AdvancedPdfException(AdvancedProblem.PAGE_SIZE)
        val box = PDRectangle(page.cropBox.lowerLeftX, page.cropBox.lowerLeftY, width, height)
        page.mediaBox = box
        page.cropBox = box
        page.cosObject.removeItem(COSName.BLEED_BOX)
        page.cosObject.removeItem(COSName.TRIM_BOX)
        page.cosObject.removeItem(COSName.ART_BOX)
    }

    private fun supportedFields(document: PDDocument): Map<String, PDField> {
        val form = document.documentCatalog.acroForm ?: return emptyMap()
        if (form.hasXFA()) return emptyMap()
        return form.fieldTree.asSequence().take(201).toList().also {
            if (it.size > 200) throw ProcessingFailure(Failure.LIMIT)
        }.filter { !it.isReadOnly && (it is PDTextField && !it.isPassword || it is PDCheckBox || it is PDChoice && !it.isMultiSelect) }
            .associateBy { it.fullyQualifiedName }
    }

    private fun value(field: PDField) = if (field is PDChoice) field.value.singleOrNull().orEmpty()
        else field.valueAsString.orEmpty().take(2000)

    private fun choices(field: PDField): List<String> = when (field) {
        is PDCheckBox -> listOf("Off", field.onValue)
        is PDChoice -> field.options.take(100)
        else -> emptyList()
    }

    private fun fill(document: PDDocument, values: Map<String, String>) {
        val fields = supportedFields(document)
        if (values.isEmpty() || !fields.keys.containsAll(values.keys)) throw AdvancedPdfException(AdvancedProblem.FORM)
        val form = document.documentCatalog.acroForm
        try {
            form.setNeedAppearances(false)
            for ((name, value) in values) {
                val field = fields.getValue(name)
                val options = choices(field)
                if (value.length > 2000 || options.isNotEmpty() && value !in options ||
                    field is PDTextField && field.maxLen > 0 && value.length > field.maxLen
                ) throw AdvancedPdfException(AdvancedProblem.FORM)
                field.setValue(value)
            }
        } catch (_: IllegalArgumentException) {
            throw AdvancedPdfException(AdvancedProblem.FORM)
        } catch (_: IOException) {
            throw AdvancedPdfException(AdvancedProblem.FORM)
        }
    }

    private fun flattenForm(document: PDDocument) {
        val form = document.documentCatalog.acroForm ?: throw AdvancedPdfException(AdvancedProblem.FORM)
        if (form.hasXFA()) throw AdvancedPdfException(AdvancedProblem.FORM)
        val fields = form.fieldTree.asSequence().filterIsInstance<PDTerminalField>().take(201).toList()
        val supported = fields.filter { it is PDTextField && !it.isPassword || it is PDCheckBox || it is PDChoice && !it.isMultiSelect }
        if (fields.isEmpty() || fields.size > 200 || supported.size != fields.size) {
            throw AdvancedPdfException(AdvancedProblem.FORM)
        }
        try {
            form.refreshAppearances(fields)
            if (fields.any { field -> field.widgets.any { it.normalAppearanceStream == null } }) {
                throw AdvancedPdfException(AdvancedProblem.FORM)
            }
            form.flatten(fields, false)
            if (form.fieldTree.any { it is PDTerminalField }) throw AdvancedPdfException(AdvancedProblem.FORM)
        } catch (_: IOException) {
            throw AdvancedPdfException(AdvancedProblem.FORM)
        }
    }

    private suspend fun stripMetadata(document: PDDocument) {
        // Walk the reachable document graph without extracting attachments or decoding content streams.
        val seen = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        val pending = ArrayDeque<COSBase>()
        val trailer = document.document.trailer
        trailer.removeItem(COSName.INFO)
        pending.add(document.documentCatalog.cosObject)
        while (pending.isNotEmpty()) {
            coroutineContext.ensureActive()
            val value = pending.removeLast()
            if (!seen.add(value)) continue
            if (seen.size > 200_000 || pending.size > 200_000) throw ProcessingFailure(Failure.LIMIT)
            when (value) {
                is COSObject -> value.getObject()?.let(pending::add)
                is COSArray -> value.forEach { it?.let(pending::add) }
                is COSDictionary -> {
                    value.removeItem(COSName.METADATA)
                    value.removeItem(COSName.getPDFName("PieceInfo"))
                    for (key in value.keySet()) value.getItem(key)?.let(pending::add)
                }
            }
        }
    }

    private suspend fun pageInfo(document: PDDocument) = document.pages.map { page ->
        coroutineContext.ensureActive()
        pdf.checkBox(page.mediaBox)
        pdf.checkBox(page.cropBox)
        val unit = page.userUnit
        if (!unit.isFinite() || unit !in .01f..75_000f || page.rotation !in setOf(0, 90, 180, 270)) {
            throw PdfException(PdfProblem.INVALID)
        }
        PdfPageInfo(page.cropBox.width, page.cropBox.height, page.rotation, unit)
    }

    private fun signed(document: PDDocument) = document.signatureDictionaries.isNotEmpty() ||
        document.documentCatalog.cosObject.getCOSDictionary(COSName.getPDFName("Perms"))
            ?.containsKey(COSName.getPDFName("DocMDP")) == true

    private fun requireSignedConsent(document: PDDocument, request: PdfEditRequest) {
        if (signed(document) && !request.acceptSigned) throw AdvancedPdfException(AdvancedProblem.SIGNED)
    }
}

private class PageSpace(page: PDPage) {
    private val crop = page.cropBox
    private val rotation = page.rotation
    val turned = rotation % 180 != 0
    val width = if (turned) crop.height else crop.width
    val height = if (turned) crop.width else crop.height

    fun coordinates(point: PdfPoint): Pair<Float, Float> {
        val x = point.x * width
        val y = point.y * height
        val (u, v) = when (rotation) {
            90 -> y to x
            180 -> (crop.width - x) to y
            270 -> (crop.width - y) to (crop.height - x)
            else -> x to (crop.height - y)
        }
        return (crop.lowerLeftX + u) to (crop.lowerLeftY + v)
    }

    fun box(start: PdfPoint, end: PdfPoint): PDRectangle {
        val (x, y) = coordinates(start)
        val (right, bottom) = coordinates(end)
        return PDRectangle(minOf(x, right), minOf(y, bottom), kotlin.math.abs(right - x), kotlin.math.abs(bottom - y))
    }

    fun matrix(point: PdfPoint): Matrix {
        val (x, y) = coordinates(point)
        val (a, b) = when (rotation) {
            90 -> 0f to 1f
            180 -> -1f to 0f
            270 -> 0f to -1f
            else -> 1f to 0f
        }
        return Matrix(a, b, -b, a, x, y)
    }
}
