package org.doctm.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

enum class OcrLanguage(val code: String, internal val models: List<String>) {
    ENGLISH("eng", listOf("eng")),
    HINDI("hin", listOf("hin")),
    ENGLISH_HINDI("eng+hin", listOf("eng", "hin")),
}

internal data class OcrWord(val text: String, val bounds: Rect)
internal data class OcrPage(val text: String, val words: List<OcrWord>, val pixels: Pixels)
internal const val OCR_SIDE = 2400
internal const val OCR_MAX_PAGES = 100
internal const val OCR_MAX_PAGE_TEXT = 64_000
internal const val OCR_MAX_TEXT = 2_000_000

/** One engine per job. Tesseract receives bounded luminance pixels, never encoded input files. */
internal class OcrRecognizer(job: Job?) : AutoCloseable {
    private var report: (Int) -> Unit = {}
    private val api: TessBaseAPI = TessBaseAPI { progress -> report(progress.percent.coerceIn(0, 100)) }

    init {
        report = { if (job?.isActive == false) api.stop() }
    }

    suspend fun init(context: Context, directory: File, language: OcrLanguage) {
        val data = File(directory, "tessdata")
        if (!data.mkdir()) throw ProcessingFailure(Failure.WRITE)
        for (model in language.models) {
            coroutineContext.ensureActive()
            val name = "$model.traineddata"
            val digest = MessageDigest.getInstance("SHA-256")
            writeBounded(File(data, name), 16L * 1024 * 1024) { stream ->
                DigestInputStream(context.assets.open("ocr/tessdata/$name"), digest).use { it.copyTo(stream) }
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            if (checksum != modelDigests[model]) throw OcrException(OcrProblem.ENGINE)
        }
        if (!api.init(directory.absolutePath, language.code, TessBaseAPI.OEM_LSTM_ONLY,
                mapOf("debug_file" to "/dev/null"))
        ) throw OcrException(OcrProblem.ENGINE)
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        api.setVariable("user_defined_dpi", "250")
    }

    suspend fun recognize(bitmap: Bitmap, contrast: Boolean, onProgress: (Int) -> Unit): OcrPage {
        val context = coroutineContext
        val pixels = Pixels(bitmap.width, bitmap.height)
        if (maxOf(pixels.width, pixels.height) > OCR_SIDE || pixels.area > OCR_SIDE.toLong() * OCR_SIDE) {
            throw ProcessingFailure(Failure.LIMIT)
        }
        var reported = -1
        report = { percent ->
            if (context[Job]?.isActive == false) api.stop()
            else if (percent > reported) {
                reported = percent
                onProgress(percent)
            }
        }
        try {
            val luminance = luminance(bitmap, contrast)
            context.ensureActive()
            api.setImage(luminance, pixels.width, pixels.height, 1, pixels.width)
            // The hOCR entry point exposes native cancellation and progress. Read the text
            // and geometry through the iterator after recognition, without parsing markup.
            if (api.getHOCRText(0) == null) {
                context.ensureActive()
                throw OcrException(OcrProblem.ENGINE)
            }
            context.ensureActive()
            val text = api.getUTF8Text().orEmpty()
            if (text.length > OCR_MAX_PAGE_TEXT) throw ProcessingFailure(Failure.LIMIT)
            val words = buildList {
                val result = api.resultIterator ?: return@buildList
                val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
                try {
                    result.begin()
                    do {
                        context.ensureActive()
                        val word = result.getUTF8Text(level)?.trim().orEmpty()
                        if (word.isEmpty()) continue
                        val box = result.getBoundingBox(level) ?: continue
                        val bounds = Rect(
                            box[0].coerceIn(0, pixels.width), box[1].coerceIn(0, pixels.height),
                            box[2].coerceIn(0, pixels.width), box[3].coerceIn(0, pixels.height),
                        )
                        if (!bounds.isEmpty) {
                            if (size >= 12_000) throw ProcessingFailure(Failure.LIMIT)
                            add(OcrWord(word, bounds))
                        }
                    } while (result.next(level))
                } finally {
                    result.delete()
                }
            }
            return OcrPage(text, words, pixels)
        } finally {
            report = {}
            api.clear()
        }
    }

    override fun close() = api.recycle()

    private companion object {
        val modelDigests = mapOf(
            "eng" to "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2",
            "hin" to "4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825",
        )
    }

    private suspend fun luminance(bitmap: Bitmap, contrast: Boolean): ByteArray {
        val context = coroutineContext
        val width = bitmap.width
        val data = ByteArray(width * bitmap.height)
        val row = IntArray(width)
        val histogram = IntArray(256)
        for (y in 0 until bitmap.height) {
            context.ensureActive()
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for ((x, color) in row.withIndex()) {
                val red = color shr 16 and 255
                val green = color shr 8 and 255
                val blue = color and 255
                val gray = (77 * red + 150 * green + 29 * blue + 128) shr 8
                data[y * width + x] = gray.toByte()
                if (contrast) histogram[gray]++
            }
        }
        if (contrast) {
            val cutoff = data.size / 100
            var total = 0
            val dark = histogram.indices.first { total += histogram[it]; total > cutoff }
            total = 0
            val light = histogram.indices.reversed().first { total += histogram[it]; total > cutoff }
            if (light - dark >= 20) {
                val lookup = ByteArray(256) { ((it - dark) * 255 / (light - dark)).coerceIn(0, 255).toByte() }
                for (index in data.indices) {
                    if (index % width == 0) context.ensureActive()
                    data[index] = lookup[data[index].toInt() and 255]
                }
            }
        }
        return data
    }
}

internal enum class OcrProblem { ENGINE, EMPTY }
internal class OcrException(val problem: OcrProblem) : Exception()
