package org.doctm.processing

import kotlin.math.roundToInt

data class Pixels(val width: Int, val height: Int) {
    val area: Long get() = width.toLong() * height

    fun boundedDimension(maxSide: Int): Pixels {
        if (maxOf(width, height) <= maxSide) return this
        val factor = maxSide.toDouble() / maxOf(width, height)
        return Pixels((width * factor).roundToInt().coerceAtLeast(1), (height * factor).roundToInt().coerceAtLeast(1))
    }
}

enum class ResizeMode { EXACT, WIDTH, HEIGHT, PERCENT }

enum class OutputFormat(val mime: String, val extension: String) {
    JPEG("image/jpeg", "jpg"),
    PNG("image/png", "png"),
    WEBP("image/webp", "webp"),
    PDF("application/pdf", "pdf"),
}

enum class PaperSize(val points: Pixels?) {
    IMAGE(null), A4(Pixels(595, 842)), LETTER(Pixels(612, 792)),
}

data class Options(
    val format: OutputFormat,
    val quality: Int = 85,
    val resize: ResizeMode? = null,
    val width: Int? = null,
    val height: Int? = null,
    val percentage: Int? = null,
    val rotation: Int = 0,
    val targetBytes: Long? = null,
    val paper: PaperSize = PaperSize.A4,
    val margin: Int = 24,
    val crop: CropRatio = CropRatio.ORIGINAL,
    val flip: Boolean = false,
)

enum class CropRatio(val width: Int, val height: Int) {
    ORIGINAL(0, 0), SQUARE(1, 1), PORTRAIT(3, 4), WIDE(16, 9),
}

enum class Failure {
    LIMIT, UNSUPPORTED, READ, WRITE, DIMENSIONS, TARGET, DESTINATION, PROCESS,
}

class ProcessingFailure(val reason: Failure) : Exception()

const val MAX_SIDE = 8192
const val MAX_OUTPUT_PIXELS = 12_000_000L
const val MAX_INPUT_PIXELS = 64_000_000L
const val MAX_SOURCE_BYTES = 48L * 1024 * 1024
const val MAX_BATCH_BYTES = 160L * 1024 * 1024
const val MAX_PAGES = 30

fun cropDimensions(source: Pixels, ratio: CropRatio): Pixels {
    if (ratio == CropRatio.ORIGINAL) return source
    // Integral multiples give an exact preset aspect ratio at any resolution.
    val scale = minOf(source.width / ratio.width, source.height / ratio.height)
    if (scale < 1) throw ProcessingFailure(Failure.DIMENSIONS)
    return Pixels(ratio.width * scale, ratio.height * scale)
}

fun outputDimensions(oriented: Pixels, options: Options): Pixels {
    val rotated = if (options.rotation % 180 == 0) oriented else Pixels(oriented.height, oriented.width)
    val source = cropDimensions(rotated, options.crop)
    fun scaled(size: Int, factor: Double): Int = (size * factor).roundToInt().coerceAtLeast(1)
    val result = when (options.resize) {
        ResizeMode.EXACT -> Pixels(options.width ?: 0, options.height ?: 0)
        ResizeMode.WIDTH -> {
            val width = options.width ?: 0
            Pixels(width, scaled(source.height, width.toDouble() / source.width))
        }
        ResizeMode.HEIGHT -> {
            val height = options.height ?: 0
            Pixels(scaled(source.width, height.toDouble() / source.height), height)
        }
        ResizeMode.PERCENT -> {
            val percent = options.percentage ?: 0
            if (percent !in 1..400) throw ProcessingFailure(Failure.DIMENSIONS)
            val factor = percent / 100.0
            Pixels(scaled(source.width, factor), scaled(source.height, factor))
        }
        null -> source
    }
    if (result.width !in 1..MAX_SIDE || result.height !in 1..MAX_SIDE || result.area > MAX_OUTPUT_PIXELS) {
        throw ProcessingFailure(Failure.DIMENSIONS)
    }
    return result
}

fun inputSignature(header: ByteArray): OutputFormat? {
    fun matches(offset: Int, vararg expected: Int): Boolean =
        expected.indices.all { index -> header.getOrNull(offset + index)?.toInt()?.and(0xff) == expected[index] }
    return when {
        matches(0, 0xff, 0xd8, 0xff) -> OutputFormat.JPEG
        matches(0, 137, 80, 78, 71, 13, 10, 26, 10) -> OutputFormat.PNG
        matches(0, 82, 73, 70, 70) && matches(8, 87, 69, 66, 80) -> {
            // VP8X animation flag. Animated content would otherwise lose frames.
            if (matches(12, 86, 80, 56, 88) && (header.getOrNull(20)?.toInt() ?: 0) and 0x02 != 0) {
                null
            } else OutputFormat.WEBP
        }
        else -> null
    }
}
