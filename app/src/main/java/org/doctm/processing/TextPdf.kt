package org.doctm.processing

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

internal const val TEXT_MAX_BYTES = 256L * 1024

internal class TextPdf(private val pdf: PdfPages) {
    suspend fun convert(source: File, output: File, scratch: File, markdown: Boolean, byteLimit: Long) {
        if (source.length() !in 1..TEXT_MAX_BYTES) throw ProcessingFailure(Failure.LIMIT)
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(source.readBytes())).toString()
                .removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        } catch (_: CharacterCodingException) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        if (text.isBlank() || text.any { it.isISOControl() && it != '\n' && it != '\t' }) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        checkWorkingSpace(scratch)
        var complete = false
        try {
            val document = PdfDocument()
            val count = try {
                val writer = Pages(document)
                try {
                    if (markdown) {
                        val root = Parser.builder().maxOpenBlockParsers(24).maxInlineNesting(32).build().parse(text)
                        renderBlocks(root, writer, indent = 0)
                    } else {
                        writer.block(text, monospace = true)
                    }
                } finally {
                    writer.finish()
                }
                if (writer.count == 0) throw ProcessingFailure(Failure.UNSUPPORTED)
                writeBounded(output, byteLimit, document::writeTo)
                writer.count
            } finally {
                document.close()
            }
            if (pdf.inspect(output, scratch).size != count) throw ProcessingFailure(Failure.PROCESS)
            complete = true
        } finally {
            if (!complete) output.delete()
        }
    }

    private suspend fun renderBlocks(node: Node, writer: Pages, indent: Int, firstPrefix: String = "") {
        var prefix = firstPrefix
        for (child in children(node)) {
            coroutineContext.ensureActive()
            when (child) {
                is Heading -> writer.block(inline(child, prefix), size = 25f - child.level * 2f, bold = true, indent = indent)
                is Paragraph -> writer.block(inline(child, prefix), indent = indent)
                is FencedCodeBlock -> writer.block(child.literal.trimEnd('\n'), monospace = true, indent = indent + 12)
                is IndentedCodeBlock -> writer.block(child.literal.trimEnd('\n'), monospace = true, indent = indent + 12)
                is ThematicBreak -> writer.rule(indent)
                is HtmlBlock -> writer.block(child.literal.trimEnd('\n'), monospace = true, indent = indent)
                is BlockQuote -> renderBlocks(child, writer, indent + 18, "› ")
                is BulletList -> children(child).forEach { renderBlocks(it, writer, indent + 14, "• ") }
                is OrderedList -> children(child).forEachIndexed { index, item ->
                    renderBlocks(item, writer, indent + 14, "${(child.markerStartNumber ?: 1).toLong() + index}. ")
                }
            }
            prefix = ""
        }
    }

    private fun inline(node: Node, prefix: String): CharSequence = SpannableStringBuilder(prefix).apply {
        appendInline(node, this)
    }

    private fun appendInline(node: Node, out: SpannableStringBuilder) {
        for (child in children(node)) {
            val start = out.length
            when (child) {
                is Text -> out.append(child.literal)
                is Code -> {
                    out.append(child.literal)
                    out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                is SoftLineBreak -> out.append(' ')
                is HardLineBreak -> out.append('\n')
                is HtmlInline -> out.append(child.literal)
                is Image -> appendInline(child, out)
                is Link -> {
                    appendInline(child, out)
                    if (child.destination.isNotEmpty() && out.substring(start) != child.destination) {
                        out.append(" (").append(child.destination).append(')')
                    }
                    if (out.length > start) out.setSpan(ForegroundColorSpan(0xff143b71.toInt()), start, out.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                is Emphasis, is StrongEmphasis -> {
                    appendInline(child, out)
                    if (out.length > start) out.setSpan(
                        StyleSpan(if (child is Emphasis) Typeface.ITALIC else Typeface.BOLD),
                        start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
    }

    private fun children(node: Node): Sequence<Node> = generateSequence(node.firstChild) { it.next }

    private class Pages(private val document: PdfDocument) {
        private var page: PdfDocument.Page? = null
        private var y = MARGIN
        var count = 0
            private set

        suspend fun block(text: CharSequence, size: Float = 11f, indent: Int = 0, monospace: Boolean = false, bold: Boolean = false) {
            val left = MARGIN + indent.coerceAtMost(140)
            val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = size
                typeface = when {
                    monospace -> Typeface.MONOSPACE
                    bold -> Typeface.DEFAULT_BOLD
                    else -> Typeface.DEFAULT
                }
            }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, WIDTH - left - MARGIN)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1f).build()
            var line = 0
            while (line < layout.lineCount) {
                coroutineContext.ensureActive()
                val top = layout.getLineTop(line)
                if (y + layout.getLineBottom(line) - top > HEIGHT - MARGIN) finish()
                val canvas = current().canvas
                var end = line + 1
                while (end < layout.lineCount && y + layout.getLineBottom(end) - top <= HEIGHT - MARGIN) end++
                val height = layout.getLineTop(end) - top
                canvas.save()
                canvas.clipRect(left, y, WIDTH - MARGIN, y + height)
                canvas.translate(left.toFloat(), (y - top).toFloat())
                layout.draw(canvas)
                canvas.restore()
                y += height
                line = end
            }
            y += 7
        }

        fun rule(indent: Int) {
            if (y + 12 > HEIGHT - MARGIN) finish()
            current().canvas.drawLine((MARGIN + indent.coerceAtMost(140)).toFloat(), y + 4f, WIDTH - MARGIN.toFloat(),
                y + 4f, android.graphics.Paint().apply { color = Color.GRAY })
            y += 12
        }

        private fun current(): PdfDocument.Page = page ?: run {
            if (count >= TEXT_MAX_PAGES) throw ProcessingFailure(Failure.LIMIT)
            document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++count).create()).also { page = it }
        }

        fun finish() {
            page?.let(document::finishPage)
            page = null
            y = MARGIN
        }
    }

    private companion object {
        const val WIDTH = 595
        const val HEIGHT = 842
        const val MARGIN = 42
        const val TEXT_MAX_PAGES = 160
    }
}
