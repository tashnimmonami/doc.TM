package org.doctm.processing

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBufferedFileInputStream
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

const val PDF_MAX_FILES = 8
const val PDF_MAX_PAGES = 250
const val PDF_MAX_EXPORTS = 50
const val PDF_MAX_FILE_BYTES = 64L * 1024 * 1024
const val PDF_MAX_TOTAL_BYTES = 128L * 1024 * 1024
const val PDF_MAX_OUTPUT_BYTES = 192L * 1024 * 1024

data class PdfPageInfo(val width: Float, val height: Float, val rotation: Int, val userUnit: Float = 1f) {
    val displayWidth get() = if (rotation % 180 == 0) width else height
    val displayHeight get() = if (rotation % 180 == 0) height else width
}
data class PdfPageSource(val file: File, val index: Int, val turn: Int = 0)

enum class PdfProblem { INVALID, ENCRYPTED, LIMIT, RENDER, WRITE }

class PdfException(val problem: PdfProblem) : Exception()

class PdfPages(context: Context) {
    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun inspect(file: File, scratch: File): List<PdfPageInfo> =
        withDocument(file, scratch) { document ->
            val result = ArrayList<PdfPageInfo>()
            for (page in document.pages) {
                coroutineContext.ensureActive()
                if (result.size == PDF_MAX_PAGES) throw PdfException(PdfProblem.LIMIT)
                val media = page.mediaBox
                val crop = page.cropBox
                checkBox(media)
                checkBox(crop)
                result += PdfPageInfo(crop.width, crop.height, page.rotation, page.userUnit)
            }
            if (result.isEmpty() || result.size != document.numberOfPages) throw PdfException(PdfProblem.INVALID)
            result
        }

    suspend fun write(
        pages: List<PdfPageSource>,
        output: File,
        scratch: File,
        byteLimit: Long,
        onPage: (Int) -> Unit = {},
    ) {
        if (pages.size !in 1..PDF_MAX_PAGES) throw PdfException(PdfProblem.LIMIT)
        val destination = try {
            PDDocument(storage(scratch))
        } catch (_: IOException) {
            throw PdfException(PdfProblem.WRITE)
        }
        destination.use { target ->
            val copied = arrayOfNulls<PDPage>(pages.size)
            val byFile = pages.indices.groupBy { pages[it].file }
            var done = 0
            for ((file, indices) in byFile) {
                coroutineContext.ensureActive()
                withDocument(file, scratch) { source ->
                    // Reuse one clone map per source so duplicates share resources and content.
                    val cloner = PDFCloneUtility(target)
                    target.version = maxOf(target.version, source.version)
                    val sourcePages = source.pages.asSequence().take(PDF_MAX_PAGES + 1).toList()
                    if (sourcePages.size != source.numberOfPages) throw PdfException(PdfProblem.INVALID)
                    for (index in indices) {
                        coroutineContext.ensureActive()
                        val request = pages[index]
                        val page = sourcePages.getOrNull(request.index) ?: throw PdfException(PdfProblem.INVALID)
                        copied[index] = copyPage(page, cloner, request.turn)
                        onPage(++done)
                    }
                }
            }
            copied.forEach { target.addPage(requireNotNull(it)) }
            coroutineContext.ensureActive()
            val job = coroutineContext
            var bytesLeft = byteLimit
            try {
                output.outputStream().buffered().use { stream ->
                    val bounded = object : OutputStream() {
                        private fun reserve(count: Int) {
                            job.ensureActive()
                            bytesLeft -= count
                            if (bytesLeft < 0) throw PdfException(PdfProblem.LIMIT)
                        }
                        override fun write(value: Int) { reserve(1); stream.write(value) }
                        override fun write(buffer: ByteArray, offset: Int, count: Int) {
                            reserve(count)
                            stream.write(buffer, offset, count)
                        }
                    }
                    target.save(bounded)
                }
            } catch (_: IOException) {
                throw PdfException(PdfProblem.WRITE)
            }
        }
        coroutineContext.ensureActive()
    }

    private fun copyPage(source: PDPage, cloner: PDFCloneUtility, turn: Int): PDPage {
        val media = source.mediaBox
        val crop = source.cropBox
        checkBox(media)
        checkBox(crop)
        val target = PDPage(copyBox(media))
        target.cropBox = copyBox(crop)
        target.rotation = Math.floorMod(source.rotation + turn, 360)
        // Preserve the drawing model and inherited page resources. Interactive objects
        // belong to the source document and are deliberately outside the exported page.
        source.resources?.let { target.cosObject.setItem(COSName.RESOURCES, cloner.cloneForNewDocument(it)) }
        for (key in pageEntries) {
            val value = source.cosObject.getItem(key) ?: continue
            target.cosObject.setItem(key, cloner.cloneForNewDocument(value))
        }
        return target
    }

    private fun copyBox(box: PDRectangle) = PDRectangle(box.lowerLeftX, box.lowerLeftY, box.width, box.height)

    internal fun checkBox(box: PDRectangle) {
        if (!box.lowerLeftX.isFinite() || !box.lowerLeftY.isFinite() ||
            !box.width.isFinite() || !box.height.isFinite() ||
            box.width < 1 || box.height < 1 || box.width > 20_000 || box.height > 20_000
        ) throw PdfException(PdfProblem.INVALID)
    }

    internal suspend fun <T> withDocument(file: File, scratch: File, read: suspend (PDDocument) -> T): T =
        openDocument(file, scratch, null, read)

    internal suspend fun <T> withPassword(file: File, scratch: File, password: String, read: suspend (PDDocument) -> T): T =
        openDocument(file, scratch, password, read)

    private suspend fun <T> openDocument(
        file: File, scratch: File, password: String?, read: suspend (PDDocument) -> T,
    ): T {
        checkHeader(file)
        try {
            val input = RandomAccessBufferedFileInputStream(file)
            val space = try {
                ScratchFile(storage(scratch))
            } catch (error: IOException) {
                input.close()
                throw error
            }
            try {
                val parser = PDFParser(input, password.orEmpty(), space)
                parser.isLenient = false
                parser.parse()
                parser.pdDocument.use {
                    if (it.isEncrypted && password == null) throw PdfException(PdfProblem.ENCRYPTED)
                    if (it.numberOfPages !in 1..PDF_MAX_PAGES) throw PdfException(PdfProblem.LIMIT)
                    return read(it)
                }
            } finally {
                // The parsed document usually owns these. Also close them if parsing failed.
                try { input.close() } finally { space.close() }
            }
        } catch (_: InvalidPasswordException) {
            throw PdfException(PdfProblem.ENCRYPTED)
        } catch (_: IOException) {
            throw PdfException(PdfProblem.INVALID)
        } catch (_: IllegalArgumentException) {
            throw PdfException(PdfProblem.INVALID)
        } catch (_: StackOverflowError) {
            throw PdfException(PdfProblem.INVALID)
        }
    }

    private fun checkHeader(file: File) {
        if (file.length() !in 8..PDF_MAX_FILE_BYTES) {
            throw PdfException(if (file.length() > PDF_MAX_FILE_BYTES) PdfProblem.LIMIT else PdfProblem.INVALID)
        }
        val prefix = ByteArray(1024)
        val count = file.inputStream().use { it.read(prefix) }
        if (count < 8 || !String(prefix, 0, count, Charsets.ISO_8859_1).contains(Regex("%PDF-[0-9]\\.[0-9]"))) {
            throw PdfException(PdfProblem.INVALID)
        }
    }

    private fun storage(scratch: File) = MemoryUsageSetting.setupMixed(4L * 1024 * 1024, 128L * 1024 * 1024)
        .setTempDir(scratch)

    private companion object {
        val pageEntries = listOf("Contents", "Group", "BleedBox", "TrimBox", "ArtBox", "UserUnit").map(COSName::getPDFName)
    }
}
