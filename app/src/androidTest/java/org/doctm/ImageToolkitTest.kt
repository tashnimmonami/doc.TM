package org.doctm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.doctm.data.LocalFiles
import org.doctm.data.SessionStore
import org.doctm.processing.CropInsets
import org.doctm.processing.CropRatio
import org.doctm.processing.Failure
import org.doctm.processing.ImageBatch
import org.doctm.processing.ImageEngine
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.Pixels
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.ResizeMode
import org.doctm.processing.SourceImage
import org.doctm.ui.Operation
import org.doctm.ui.Tool
import org.doctm.ui.ToolViewModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageToolkitTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DocApplication
    private val images = ImageEngine()

    @Test fun batchResizeKeepsOrderAndCreatesAUsableArchive() = runBlocking {
        withSession { session ->
            val first = fixture(session.input, "first.png", Pixels(80, 60), Color.RED)
            val second = fixture(session.input, "second.png", Pixels(60, 100), Color.BLUE)
            val sourceChecksums = listOf(first, second).map { digest(it.file) }
            val progress = mutableListOf<Int>()
            val result = ImageBatch(images).process(
                listOf(first, second), session.output,
                Options(OutputFormat.PNG, resize = ResizeMode.WIDTH, width = 40),
                progress::add,
            )
            assertEquals(listOf(1, 2), progress)
            assertEquals(listOf(Pixels(40, 30), Pixels(40, 67)), result.items.map { it.pixels })
            assertEquals(listOf(Color.RED, Color.BLUE), result.items.map { it.preview.getPixel(0, 0) })
            ZipFile(requireNotNull(result.archive)).use { zip ->
                assertEquals(listOf("doc-1.png", "doc-2.png"), zip.entries().toList().map { it.name })
                result.items.forEach { image ->
                    assertArrayEquals(image.file.readBytes(), zip.getInputStream(zip.getEntry(image.file.name)).use { it.readBytes() })
                }
            }
            listOf(first, second).forEachIndexed { index, image -> assertArrayEquals(sourceChecksums[index], digest(image.file)) }
        }
    }

    @Test fun batchCompressionUsesQualityAndRetainsDimensions() = runBlocking {
        withSession { session ->
            val sources = (0..1).map { index ->
                val file = File(session.input, "pattern-$index.png")
                val pixels = IntArray(200 * 150) { i ->
                    val x = i * 89 + (i / 200) * 11 + index
                    Color.rgb(x and 255, (x * 37) and 255, (x * 13) and 255)
                }
                val bitmap = Bitmap.createBitmap(pixels, 200, 150, Bitmap.Config.ARGB_8888)
                try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
                finally { bitmap.recycle() }
                source(file)
            }
            val low = File(session.output, "low").apply { mkdir() }
            val high = File(session.output, "high").apply { mkdir() }
            val batch = ImageBatch(images)
            val small = batch.process(sources, low, Options(OutputFormat.JPEG, quality = 20)) {}
            val detailed = batch.process(sources, high, Options(OutputFormat.JPEG, quality = 95)) {}
            for ((compact, full) in small.items.zip(detailed.items)) {
                assertEquals(Pixels(200, 150), images.inspect(compact.file).pixels)
                assertEquals(OutputFormat.JPEG, images.inspect(compact.file).format)
                assertTrue(compact.bytes < full.bytes)
                assertEquals(compact.file.length(), compact.bytes)
            }
        }
    }

    @Test fun conversionsPreserveAlphaInWebpAndFillItInJpeg() = runBlocking {
        withSession { session ->
            val transparent = fixture(session.input, "alpha.png", Pixels(80, 60), Color.TRANSPARENT)
            val webp = images.export(transparent, session.output, Options(OutputFormat.WEBP))
            assertEquals(OutputFormat.WEBP, images.inspect(webp.file).format)
            assertEquals(0, Color.alpha(webp.preview.getPixel(0, 0)))
            val webpSource = source(webp.file)
            val jpg = images.export(webpSource, session.output, Options(OutputFormat.JPEG))
            assertEquals(OutputFormat.JPEG, images.inspect(jpg.file).format)
            assertEquals(Color.WHITE, jpg.preview.getPixel(0, 0))
            val png = images.export(source(jpg.file), session.output, Options(OutputFormat.PNG))
            assertEquals(OutputFormat.PNG, images.inspect(png.file).format)
            assertEquals(Pixels(80, 60), png.pixels)
        }
    }

    @Test fun cropTracksRotationAndBothFlipsInOutputAndPreview() = runBlocking {
        withSession { session ->
            val file = File(session.input, "quadrants.png")
            val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                val paint = Paint()
                listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).forEachIndexed { i, color ->
                    paint.color = color
                    val x = (i % 2) * 60f
                    val y = (i / 2) * 40f
                    canvas.drawRect(x, y, x + 60, y + 40, paint)
                }
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            val source = source(file)
            val options = Options(OutputFormat.PNG, rotation = 90, flip = true, flipVertical = true,
                crop = CropRatio.FREEFORM, cropInsets = CropInsets(left = 50))
            val result = images.export(source, session.output, options)
            val editPreview = images.editPreview(source, options)
            assertEquals(Pixels(40, 120), result.pixels)
            for (preview in listOf(result.preview, editPreview)) {
                assertEquals(Color.YELLOW, preview.getPixel(15, 20))
                assertEquals(Color.BLUE, preview.getPixel(15, 100))
            }
        }
    }

    @Test fun downsamplesLargeImagesAndCanDecodeOnlyASmallCrop() = runBlocking {
        withSession { session ->
            val file = largePng(session.input)
            val original = digest(file)
            val source = source(file)
            assertEquals(Pixels(5600, 3600), source.info.pixels)
            assertTrue(maxOf(source.preview.width, source.preview.height) <= 640)
            val small = images.export(source, session.output, Options(OutputFormat.PNG,
                resize = ResizeMode.PERCENT, percentage = 10), basename = "small")
            assertEquals(Pixels(560, 360), small.pixels)
            assertEquals(Color.RED, small.preview.getPixel(10, 10))
            val crop = images.export(source, session.output, Options(OutputFormat.PNG,
                crop = CropRatio.FREEFORM, cropInsets = CropInsets(left = 90, top = 40, bottom = 40)))
            assertEquals(Pixels(560, 720), crop.pixels)
            assertEquals(Color.BLUE, crop.preview.getPixel(10, 10))
            assertArrayEquals(original, digest(file))
        }
    }

    @Test fun rejectsTruncatedPngAndWebpAndRefusesNonemptyDestination() = runBlocking {
        withSession { session ->
            val original = fixture(session.output, "original.png", Pixels(80, 60), Color.RED)
            val checksum = digest(original.file)
            val webp = images.export(original, session.output, Options(OutputFormat.WEBP))
            val jpeg = images.export(original, session.output, Options(OutputFormat.JPEG))
            val padded = File(session.input, "padded.jpg").apply { writeBytes(jpeg.file.readBytes() + byteArrayOf(1, 2)) }
            assertEquals(OutputFormat.JPEG, images.inspect(padded).format)
            for (image in listOf(original.file, webp.file, jpeg.file)) {
                val truncated = File(session.input, image.name).apply { writeBytes(image.readBytes().dropLast(5).toByteArray()) }
                assertEquals(Failure.UNSUPPORTED, (runCatching { images.inspect(truncated) }.exceptionOrNull() as ProcessingFailure).reason)
            }
            val originalUri = uri(original.file)
            val local = LocalFiles(app)
            val rejected = runCatching { local.save(webp.file, originalUri, emptyList()) }.exceptionOrNull() as ProcessingFailure
            assertEquals(Failure.DESTINATION, rejected.reason)
            assertArrayEquals(checksum, digest(original.file))
            val empty = File(session.output, "new.webp").apply { createNewFile() }
            local.save(webp.file, uri(empty), listOf(originalUri))
            assertArrayEquals(digest(webp.file), digest(empty))
        }
    }

    @Test fun cancellingABatchDiscardsPartialResultsAndKeepsInputsForRetry() = runBlocking {
        withSession { session ->
            val large = largePng(session.output)
            val checksum = digest(large)
            val store = ViewModelStore()
            val model = withContext(Dispatchers.Main) {
                ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[ToolViewModel::class.java]
            }
            try {
                withContext(Dispatchers.Main) { model.select(List(8) { uri(large) }) }
                val ready = withTimeout(60_000) { model.state.first { it.operation == null && it.sources.size == 8 } }
                withContext(Dispatchers.Main) {
                    model.process(Tool.RESIZE, Options(OutputFormat.PNG, resize = ResizeMode.PERCENT, percentage = 45))
                }
                withTimeout(60_000) { model.state.first { it.operation == Operation.PROCESS && it.progress?.done == 0 } }
                withContext(Dispatchers.Main) { model.cancel() }
                val cancelled = withTimeout(60_000) { model.state.first { it.operation == null } }
                assertTrue(cancelled.cancelled)
                assertNull(cancelled.outputs)
                assertEquals(8, cancelled.sources.size)
                assertArrayEquals(checksum, digest(large))
                val sessionId = requireNotNull(ready.sources.first().file.parentFile?.parentFile).name
                val outputCache = File(app.cacheDir, "sessions/exports/$sessionId")
                assertEquals(emptyList<String>(), outputCache.list().orEmpty().toList())
                withContext(Dispatchers.Main) { model.discard() }
                withTimeout(60_000) { model.state.first { it.operation == null && it.sources.isEmpty() } }
                assertFalse(ready.sources.first().file.exists())
            } finally {
                withContext(Dispatchers.Main) { store.clear() }
            }
        }
    }

    private suspend fun withSession(action: suspend (SessionStore.Session) -> Unit) {
        val session = app.sessions.create()
        try { action(session) } finally { app.sessions.close(session) }
    }

    private fun uri(file: File) = FileProvider.getUriForFile(app, "${app.packageName}.exports", file)

    private fun source(file: File): SourceImage {
        val info = images.inspect(file)
        return SourceImage(file, info, images.preview(file, info), file.length())
    }

    private fun fixture(directory: File, name: String, size: Pixels, color: Int): SourceImage {
        val file = File(directory, name)
        val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { bitmap.recycle() }
        return source(file)
    }

    private fun largePng(directory: File): File {
        val file = File(directory, "large.png")
        val width = 5600
        val height = 3600
        // Build a valid flat two-color PNG a row at a time to avoid allocating a large bitmap in the test.
        val payload = ByteArrayOutputStream()
        val row = ByteArray(width * 3 + 1)
        for (x in 0 until width) row[1 + x * 3 + if (x < width / 2) 0 else 2] = 255.toByte()
        DeflaterOutputStream(payload).use { stream -> repeat(height) { stream.write(row) } }
        val header = ByteArrayOutputStream()
        DataOutputStream(header).use {
            it.writeInt(width)
            it.writeInt(height)
            it.write(byteArrayOf(8, 2, 0, 0, 0))
        }
        DataOutputStream(file.outputStream().buffered()).use { output ->
            output.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
            for ((kind, bytes) in listOf("IHDR" to header.toByteArray(), "IDAT" to payload.toByteArray(), "IEND" to byteArrayOf())) {
                val type = kind.toByteArray(Charsets.US_ASCII)
                output.writeInt(bytes.size)
                output.write(type)
                output.write(bytes)
                output.writeInt(CRC32().apply { update(type); update(bytes) }.value.toInt())
            }
        }
        return file
    }

    private fun digest(file: File): ByteArray = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
}
