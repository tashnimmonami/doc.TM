package org.doctm.processing

import android.content.Context
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal class OcrTextLayer(private val context: Context, private val document: PDDocument) {
    private val font by lazy {
        context.assets.open("ocr/NotoSansDevanagari-Regular.ttf").use { PDType0Font.load(document, it) }
    }
    private val latin by lazy {
        context.assets.open("ocr/NotoSans-Regular.ttf").use { PDType0Font.load(document, it) }
    }
    private val glyphs = mutableMapOf<Int, Pair<PDType0Font, String>>()

    suspend fun append(page: PDPage, result: OcrPage): Boolean {
        if (result.words.isEmpty()) return false
        val crop = page.cropBox
        val rotation = page.rotation
        val turned = rotation % 180 != 0
        val scaleX = (if (turned) crop.height else crop.width) / result.pixels.width
        val scaleY = (if (turned) crop.width else crop.height) / result.pixels.height
        val (a, b) = when (rotation) {
            90 -> 0f to 1f
            180 -> -1f to 0f
            270 -> 0f to -1f
            else -> 1f to 0f
        }
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            stream.beginText()
            stream.setRenderingMode(RenderingMode.NEITHER)
            for (word in result.words) {
                coroutineContext.ensureActive()
                val x = word.bounds.left * scaleX
                val y = (word.bounds.bottom - word.bounds.height() * .12f) * scaleY
                val (left, bottom) = when (rotation) {
                    90 -> y to x
                    180 -> (crop.width - x) to y
                    270 -> (crop.width - y) to (crop.height - x)
                    else -> x to (crop.height - y)
                }
                val height = word.bounds.height() * scaleY
                val size = (height * .88f).coerceAtLeast(.1f)
                val runs = runs(word.text)
                val textWidth = runs.sumOf { (face, text) -> face.getStringWidth(text).toDouble() } * size / 1000
                if (textWidth <= 0 || !textWidth.isFinite()) continue
                stream.setTextMatrix(Matrix(a, b, -b, a, crop.lowerLeftX + left, crop.lowerLeftY + bottom))
                stream.setHorizontalScaling((100 * word.bounds.width() * scaleX / textWidth).toFloat().coerceIn(.01f, 10_000f))
                for ((face, text) in runs) {
                    stream.setFont(face, size)
                    stream.showText(text)
                }
                stream.setFont(latin, size)
                stream.showText(" ")
            }
            stream.endText()
        }
        return true
    }

    private fun runs(word: String): List<Pair<PDType0Font, String>> = buildList {
        var previous: PDType0Font? = null
        val text = StringBuilder()
        for (code in word.codePoints().toArray()) {
            if (Character.isISOControl(code)) continue
            val (face, character) = glyphs.getOrPut(code) {
                val literal = String(Character.toChars(code))
                val primary = if (code in 0x0900..0x097F || code in 0xA8E0..0xA8FF) font else latin
                val secondary = if (primary === latin) font else latin
                when {
                    canEncode(primary, literal) -> primary to literal
                    canEncode(secondary, literal) -> secondary to literal
                    else -> latin to "?"
                }
            }
            if (previous != null && face !== previous) {
                add(previous to text.toString())
                text.clear()
            }
            previous = face
            text.append(character)
        }
        if (previous != null) add(previous to text.toString())
    }

    private fun canEncode(face: PDType0Font, literal: String): Boolean =
        try {
            face.encode(literal)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
}
