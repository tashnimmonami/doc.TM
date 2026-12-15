package org.doctm.processing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext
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

class ImageEngine {
    fun inspect(file: File): ImageInfo {
        val header = file.inputStream().use { input ->
            val buffer = ByteArray(32)
            val count = input.read(buffer)
            if (count <= 0) throw ProcessingFailure(Failure.UNSUPPORTED)
            buffer.copyOf(count)
        }
        val format = inputSignature(header) ?: throw ProcessingFailure(Failure.UNSUPPORTED)
        if (format == OutputFormat.PNG && animatedPng(file)) throw ProcessingFailure(Failure.UNSUPPORTED)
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

    private fun animatedPng(file: File): Boolean = java.io.RandomAccessFile(file, "r").use { png ->
        png.seek(8)
        // acTL, when present, must precede the first IDAT.
        repeat(4096) {
            if (png.filePointer + 12 > png.length()) throw ProcessingFailure(Failure.UNSUPPORTED)
            val length = png.readInt()
            val type = png.readInt()
            if (length < 0 || png.filePointer + length + 4 > png.length()) {
                throw ProcessingFailure(Failure.UNSUPPORTED)
            }
            if (type == 0x6163544c) return@use true
            if (type == 0x49444154) return@use false
            png.seek(png.filePointer + length + 4)
        }
        throw ProcessingFailure(Failure.LIMIT)
    }

    fun preview(file: File, info: ImageInfo, maxSide: Int = 640): Bitmap {
        val pixels = info.pixels.boundedDimension(maxSide)
        return render(file, info, pixels, Options(info.format))
    }

    fun render(file: File, info: ImageInfo, result: Pixels, options: Options): Bitmap {
        val rotated = if (options.rotation % 180 == 0) info.pixels else Pixels(info.pixels.height, info.pixels.width)
        val cropped = cropDimensions(rotated, options.crop)
        val decodeRatio = minOf(cropped.width / result.width, cropped.height / result.height).coerceAtLeast(1)
        var sample = Integer.highestOneBit(decodeRatio)
        while (info.raw.area / (sample.toLong() * sample) > MAX_OUTPUT_PIXELS) sample *= 2

        val decode = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = file.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, decode) }
            ?: throw ProcessingFailure(Failure.UNSUPPORTED)
        try {
            val matrix = orientationMatrix(info.orientation).apply {
                postRotate(options.rotation.toFloat())
                if (options.flip) postScale(-1f, 1f)
            }
            val bounds = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            matrix.mapRect(bounds)
            val widthFraction = cropped.width.toFloat() / rotated.width
            val heightFraction = cropped.height.toFloat() / rotated.height
            val cropWidth = bounds.width() * widthFraction
            val cropHeight = bounds.height() * heightFraction
            matrix.postTranslate(-bounds.centerX() + cropWidth / 2, -bounds.centerY() + cropHeight / 2)
            matrix.postScale(result.width / cropWidth, result.height / cropHeight)
            val output = Bitmap.createBitmap(result.width, result.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            if (options.format == OutputFormat.JPEG || options.format == OutputFormat.PDF) {
                canvas.drawColor(Color.WHITE)
                output.setHasAlpha(false)
            }
            canvas.drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
            return output
        } finally {
            bitmap.recycle()
        }
    }

    suspend fun export(source: SourceImage, directory: File, options: Options): Export {
        val size = outputDimensions(source.info.pixels, options)
        val file = File(directory, "doc.${options.format.extension}")
        val bitmap = render(source.file, source.info, size, options)
        try {
            coroutineContext.ensureActive()
            encode(bitmap, file, options.format, options.quality)
            val target = options.targetBytes
            if (target != null && file.length() > target) {
                if (options.format == OutputFormat.PNG) throw ProcessingFailure(Failure.TARGET)
                fitTarget(bitmap, file, options, target)
            }
            coroutineContext.ensureActive()
            val info = inspect(file)
            if (info.pixels != size || info.format != options.format) throw ProcessingFailure(Failure.PROCESS)
            return Export(file, options.format, preview(file, info), pixels = size)
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun fitTarget(bitmap: Bitmap, output: File, options: Options, limit: Long) {
        val candidate = File(output.parentFile, "candidate")
        try {
            encode(bitmap, output, options.format, 1)
            if (output.length() > limit) throw ProcessingFailure(Failure.TARGET)
            var low = 2
            var high = options.quality - 1
            while (low <= high) {
                coroutineContext.ensureActive()
                val quality = (low + high) / 2
                encode(bitmap, candidate, options.format, quality)
                if (candidate.length() <= limit) {
                    if (!candidate.renameTo(output)) throw ProcessingFailure(Failure.WRITE)
                    low = quality + 1
                } else {
                    high = quality - 1
                }
            }
        } finally {
            candidate.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun encode(bitmap: Bitmap, file: File, format: OutputFormat, quality: Int) {
        val codec = when (format) {
            OutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
            OutputFormat.PNG -> Bitmap.CompressFormat.PNG
            OutputFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            OutputFormat.PDF -> error("PDF is encoded by PdfEngine")
        }
        file.outputStream().buffered().use { stream ->
            if (!bitmap.compress(codec, quality, stream)) throw ProcessingFailure(Failure.WRITE)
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
