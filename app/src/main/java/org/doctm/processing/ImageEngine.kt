package org.doctm.processing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.ensureActive

data class ImageInfo(
    val format: OutputFormat,
    val raw: Pixels,
    val orientation: Int,
) {
    val pixels: Pixels get() = if (orientation in 5..8) Pixels(raw.height, raw.width) else raw
}

data class SourceImage(
    val file: File,
    val info: ImageInfo,
    val preview: Bitmap,
    val bytes: Long,
)

data class Export(
    val file: File,
    val format: OutputFormat,
    val preview: Bitmap,
    val pixels: Pixels? = null,
    val pages: Int? = null,
    val bytes: Long = file.length(),
)

private const val MAX_EXIF_BYTES = 4 * 1024 * 1024

class ImageEngine {
    fun inspect(file: File): ImageInfo {
        val header = file.inputStream().use { input ->
            val buffer = ByteArray(32)
            val count = input.read(buffer)
            if (count <= 0) throw ProcessingFailure(Failure.UNSUPPORTED)
            buffer.copyOf(count)
        }
        val format = inputSignature(header) ?: throw ProcessingFailure(Failure.UNSUPPORTED)
        validateContainer(file, format)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, options) }
        val raw = Pixels(options.outWidth, options.outHeight)
        if (options.outMimeType != format.mime || raw.width <= 0 || raw.height <= 0) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        if (raw.area > MAX_INPUT_PIXELS || maxOf(raw.width, raw.height) > 20_000) {
            throw ProcessingFailure(Failure.LIMIT)
        }
        val orientation = try {
            file.inputStream().buffered().use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return ImageInfo(format, raw, orientation)
    }

    private fun validateContainer(file: File, format: OutputFormat) {
        if (format == OutputFormat.JPEG) {
            validateJpeg(file)
            return
        }
        RandomAccessFile(file, "r").use { input ->
            when (format) {
                OutputFormat.PNG -> {
                    input.seek(8)
                    var hasPixels = false
                    repeat(16_384) {
                        if (input.length() - input.filePointer < 12) throw ProcessingFailure(Failure.UNSUPPORTED)
                        val length = input.readInt()
                        val type = input.readInt()
                        val end = input.filePointer + length + 4
                        if (length < 0 || end > input.length()) throw ProcessingFailure(Failure.UNSUPPORTED)
                        when (type) {
                            0x6163544c, 0x6663544c, 0x66644154 -> throw ProcessingFailure(Failure.UNSUPPORTED)
                            0x65584966 -> if (length > MAX_EXIF_BYTES) throw ProcessingFailure(Failure.LIMIT)
                            0x49444154 -> hasPixels = true
                            0x49454e44 -> {
                                if (!hasPixels || length != 0) throw ProcessingFailure(Failure.UNSUPPORTED)
                                return
                            }
                        }
                        input.seek(end)
                    }
                    throw ProcessingFailure(Failure.LIMIT)
                }
                OutputFormat.WEBP -> {
                    input.seek(4)
                    val length = Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
                    if (length + 8 != input.length()) throw ProcessingFailure(Failure.UNSUPPORTED)
                    input.seek(12)
                    var hasPixels = false
                    repeat(16_384) {
                        if (input.filePointer == input.length()) {
                            if (!hasPixels) throw ProcessingFailure(Failure.UNSUPPORTED)
                            return
                        }
                        if (input.length() - input.filePointer < 8) throw ProcessingFailure(Failure.UNSUPPORTED)
                        val type = input.readInt()
                        val size = Integer.reverseBytes(input.readInt()).toLong() and 0xffffffffL
                        val end = input.filePointer + size + (size and 1)
                        if (end > input.length()) throw ProcessingFailure(Failure.UNSUPPORTED)
                        when (type) {
                            0x414e494d, 0x414e4d46 -> throw ProcessingFailure(Failure.UNSUPPORTED)
                            0x45584946 -> if (size > MAX_EXIF_BYTES) throw ProcessingFailure(Failure.LIMIT)
                            0x56503820, 0x5650384c -> hasPixels = true
                            0x56503858 -> {
                                if (size != 10L || input.readUnsignedByte() and 2 != 0) {
                                    throw ProcessingFailure(Failure.UNSUPPORTED)
                                }
                            }
                        }
                        input.seek(end)
                    }
                    throw ProcessingFailure(Failure.LIMIT)
                }
                else -> throw ProcessingFailure(Failure.UNSUPPORTED)
            }
        }
    }

    private fun validateJpeg(file: File) {
        try {
            DataInputStream(file.inputStream().buffered(64 * 1024)).use { input ->
                if (input.readUnsignedShort() != 0xffd8) throw ProcessingFailure(Failure.UNSUPPORTED)
                var scan = false
                var hasScan = false
                repeat(16_384) {
                    val marker = nextJpegMarker(input, scan)
                    if (marker == 0xd9 && hasScan) return
                    if (marker == 0xd8 || marker == 0xd9 || marker == 0) throw ProcessingFailure(Failure.UNSUPPORTED)
                    if (marker == 1 || marker in 0xd0..0xd7) return@repeat
                    val length = input.readUnsignedShort() - 2
                    if (length < 0 || input.skipBytes(length) != length) throw ProcessingFailure(Failure.UNSUPPORTED)
                    scan = marker == 0xda || (scan && marker == 0xdc)
                    hasScan = hasScan || scan
                }
            }
        } catch (_: EOFException) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        throw ProcessingFailure(Failure.UNSUPPORTED)
    }

    private fun nextJpegMarker(input: DataInputStream, scan: Boolean): Int {
        while (true) {
            val byte = input.readUnsignedByte()
            if (byte != 0xff) {
                if (scan) continue
                throw ProcessingFailure(Failure.UNSUPPORTED)
            }
            var marker = input.readUnsignedByte()
            while (marker == 0xff) marker = input.readUnsignedByte()
            if (!scan || (marker != 0 && marker != 1 && marker !in 0xd0..0xd7)) return marker
        }
    }

    fun preview(file: File, info: ImageInfo, maxSide: Int = 640): Bitmap {
        val pixels = info.pixels.boundedDimension(maxSide)
        return render(file, info, pixels, Options(info.format))
    }

    fun render(file: File, info: ImageInfo, result: Pixels, options: Options): Bitmap {
        val rotated = rotatedDimensions(info.pixels, options.rotation)
        val crop = cropBounds(rotated, options)
        val matrix = transform(info.orientation, options)
        normalize(matrix, info.raw)
        val region = Rect(0, 0, info.raw.width, info.raw.height)
        val full = crop.pixels == rotated
        if (!full) {
            val inverse = Matrix()
            check(matrix.invert(inverse))
            val rawCrop = RectF(crop.left.toFloat(), crop.top.toFloat(), crop.right.toFloat(), crop.bottom.toFloat())
            inverse.mapRect(rawCrop)
            region.set(rawCrop.left.roundToInt(), rawCrop.top.roundToInt(), rawCrop.right.roundToInt(), rawCrop.bottom.roundToInt())
        }

        // Budget the output and sampled input together. Use the crop region for sampling so
        // small selections on large images keep their detail without decoding the entire source.
        val workingPixels = Runtime.getRuntime().maxMemory() / 2 / 4
        val decodeBudget = minOf(8_000_000L, workingPixels - result.area)
        if (decodeBudget < 1 || result.area > MAX_OUTPUT_PIXELS) throw ProcessingFailure(Failure.LIMIT)
        val ratio = minOf(crop.pixels.width / result.width, crop.pixels.height / result.height).coerceAtLeast(1)
        var sample = Integer.highestOneBit(ratio)
        while (sampledArea(region, sample) > decodeBudget) sample *= 2
        val decode = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = file.inputStream().buffered().use {
            if (full) BitmapFactory.decodeStream(it, null, decode) else decodeRegion(it, region, decode)
        } ?: throw ProcessingFailure(Failure.UNSUPPORTED)
        try {
            val draw = transform(info.orientation, options)
            val bounds = normalize(draw, Pixels(bitmap.width, bitmap.height))
            draw.postScale(result.width / bounds.width(), result.height / bounds.height())
            return drawImage(bitmap, result, draw, options.format)
        } finally {
            bitmap.recycle()
        }
    }

    fun editPreview(source: SourceImage, options: Options): Bitmap {
        val rotated = rotatedDimensions(source.info.pixels, options.rotation)
        val crop = cropBounds(rotated, options)
        val result = crop.pixels.boundedDimension(560)
        val bitmap = source.preview
        val draw = transform(1, options)
        val bounds = normalize(draw, Pixels(bitmap.width, bitmap.height))
        val xScale = bounds.width() / rotated.width
        val yScale = bounds.height() / rotated.height
        draw.postTranslate(-crop.left * xScale, -crop.top * yScale)
        draw.postScale(result.width / (crop.pixels.width * xScale), result.height / (crop.pixels.height * yScale))
        return drawImage(bitmap, result, draw, options.format)
    }

    private fun transform(orientation: Int, options: Options): Matrix = orientationMatrix(orientation).apply {
        postRotate(options.rotation.toFloat())
        postScale(if (options.flip) -1f else 1f, if (options.flipVertical) -1f else 1f)
    }

    private fun normalize(matrix: Matrix, source: Pixels): RectF {
        val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
        matrix.mapRect(bounds)
        matrix.postTranslate(-bounds.left, -bounds.top)
        return bounds
    }

    private fun sampledArea(region: Rect, sample: Int): Long =
        ((region.width() + sample - 1L) / sample) * ((region.height() + sample - 1L) / sample)

    @Suppress("DEPRECATION")
    private fun decodeRegion(
        input: InputStream, region: Rect, options: BitmapFactory.Options,
    ): Bitmap? {
        val decoder = try {
            BitmapRegionDecoder.newInstance(input, false)
        } catch (_: IOException) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        } ?: return null
        return try {
            decoder.decodeRegion(region, options)
        } finally {
            decoder.recycle()
        }
    }

    private fun drawImage(bitmap: Bitmap, size: Pixels, matrix: Matrix, format: OutputFormat): Bitmap {
        val output = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        if (format == OutputFormat.JPEG || format == OutputFormat.PDF) {
            canvas.drawColor(Color.WHITE)
            output.setHasAlpha(false)
        }
        canvas.drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return output
    }

    suspend fun export(
        source: SourceImage,
        directory: File,
        options: Options,
        basename: String = "doc",
        previewSide: Int = 640,
        byteBudget: Long = MAX_EXPORT_BYTES,
        allowPdf: Boolean = false,
    ): Export = export(source.file, source.info, directory, options, basename, previewSide, byteBudget, allowPdf)

    internal suspend fun export(
        input: File,
        info: ImageInfo,
        directory: File,
        options: Options,
        basename: String,
        previewSide: Int,
        byteBudget: Long,
        allowPdf: Boolean = false,
    ): Export {
        if ((!allowPdf && options.format == OutputFormat.PDF) || options.quality !in 1..100) {
            throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        val target = SizeTarget(options.minimumBytes, options.targetBytes)
        target.validate()
        val size = outputDimensions(info.pixels, options)
        val file = File(directory, "$basename.${options.format.extension}")
        var verified = false
        try {
            checkWorkingSpace(directory, target.minimum ?: 0)
            val bitmap = render(input, info, size, options)
            try {
                val limit = minOf(byteBudget, target.maximum ?: byteBudget)
                val jpeg = if (options.format == OutputFormat.PDF) File.createTempFile("form-", ".jpg", directory) else null
                try {
                    val encodeCandidate: suspend (File, Int) -> Unit = { candidate, quality ->
                        if (jpeg == null) encode(bitmap, candidate, options.format, quality, limit)
                        else {
                            encode(bitmap, jpeg, OutputFormat.JPEG, quality, limit)
                            writeFormPdf(jpeg, candidate, size, limit)
                        }
                    }
                    if (target.constrained) fitTarget(file, options, target, limit, encodeCandidate)
                    else encodeCandidate(file, options.quality)
                } finally {
                    jpeg?.delete()
                }
            } finally {
                bitmap.recycle()
            }
            coroutineContext.ensureActive()
            if (!target.accepts(file.length())) throw ProcessingFailure(Failure.PROCESS)
            val isPdf = options.format == OutputFormat.PDF
            val preview = if (isPdf) previewScanPdf(file, 0, 1) else {
                val info = inspect(file)
                if (info.pixels != size || info.format != options.format) throw ProcessingFailure(Failure.PROCESS)
                preview(file, info, previewSide)
            }
            val result = Export(file, options.format, preview, pixels = size, pages = if (isPdf) 1 else null)
            verified = true
            return result
        } finally {
            if (!verified) file.delete()
        }
    }

    private suspend fun fitTarget(
        output: File,
        options: Options,
        target: SizeTarget,
        limit: Long,
        encodeCandidate: suspend (File, Int) -> Unit,
    ) {
        // Retain the highest-quality measured match. A few evenly spaced probes cover
        // codec size irregularities beyond the binary search path.
        val candidate = File.createTempFile("encode-", ".tmp", output.parentFile)
        val measured = mutableMapOf<Int, Long>()
        var best = 0
        suspend fun probe(quality: Int): Long {
            measured[quality]?.let { return it }
            val bytes = try {
                encodeCandidate(candidate, quality)
                candidate.length()
            } catch (error: ProcessingFailure) {
                if (error.reason != Failure.LIMIT) throw error
                Long.MAX_VALUE
            }
            measured[quality] = bytes
            if (quality > best && bytes <= limit && target.accepts(bytes)) {
                if (!candidate.renameTo(output)) throw ProcessingFailure(Failure.WRITE)
                best = quality
            }
            return bytes
        }
        try {
            val first = probe(options.quality)
            if (best == 0 && options.format != OutputFormat.PNG && first > limit) {
                var low = 1
                var high = options.quality - 1
                while (low <= high) {
                    val quality = (low + high) / 2
                    if (probe(quality) > limit) high = quality - 1 else low = quality + 1
                }
            }
            if (best == 0 && options.format != OutputFormat.PNG) {
                for (fraction in 3 downTo 0) probe(1 + (options.quality - 1) * fraction / 4)
            }
            if (best == 0) throw ProcessingFailure(Failure.TARGET)
        } finally {
            candidate.delete()
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun encode(bitmap: Bitmap, file: File, format: OutputFormat, quality: Int, limit: Long) {
        val codec = when (format) {
            OutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
            OutputFormat.PNG -> Bitmap.CompressFormat.PNG
            OutputFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            OutputFormat.PDF -> throw ProcessingFailure(Failure.UNSUPPORTED)
        }
        writeBounded(file, limit) {
            if (!bitmap.compress(codec, quality, it)) throw ProcessingFailure(Failure.WRITE)
        }
    }

    private fun orientationMatrix(orientation: Int): Matrix = Matrix().apply {
        when (orientation) {
            2 -> setScale(-1f, 1f)
            3 -> setRotate(180f)
            4 -> setScale(1f, -1f)
            5 -> setValues(floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f))
            6 -> setRotate(90f)
            7 -> setValues(floatArrayOf(0f, -1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f))
            8 -> setRotate(-90f)
        }
    }
}
