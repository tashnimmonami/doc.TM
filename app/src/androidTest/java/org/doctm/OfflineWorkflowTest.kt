package org.doctm

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.doctm.data.SessionStore
import org.doctm.processing.Failure
import org.doctm.processing.ImageEngine
import org.doctm.processing.Options
import org.doctm.processing.OutputFormat
import org.doctm.processing.PdfEngine
import org.doctm.processing.Pixels
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.ResizeMode
import org.doctm.processing.SourceImage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val images = ImageEngine()

    @Suppress("DEPRECATION")
    @Test fun installedAppLacksInternetPermissionAndBackup() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(info.requestedPermissions.orEmpty().contains(Manifest.permission.INTERNET))
        assertFalse(info.requestedPermissions.orEmpty().contains(Manifest.permission.ACCESS_NETWORK_STATE))
        val backup = android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP
        assertEquals(0, requireNotNull(info.applicationInfo).flags and backup)
    }

    @Test fun exportsCorrectDimensionsWithoutChangingSourceAndPreservesPngAlpha() = runBlocking {
        val store = (context.applicationContext as DocApplication).sessions
        val session = store.create()
        try {
            val source = fixture(session, "alpha", Color.TRANSPARENT)
            val original = digest(source.file)
            val result = images.export(source, session.output, Options(OutputFormat.PNG, resize = ResizeMode.EXACT, width = 73, height = 41))
            assertEquals(Pixels(73, 41), images.inspect(result.file).pixels)
            assertEquals(OutputFormat.PNG, images.inspect(result.file).format)
            assertEquals(0, Color.alpha(result.preview.getPixel(0, 0)))
            assertEquals(result.file.length(), result.bytes)
            assertArrayEquals(original, digest(source.file))
        } finally {
            store.close(session)
        }
        assertFalse(session.input.exists())
        assertFalse(session.output.exists())
    }

    @Test fun honorsExifOrientationAndOmitsImportedTags() = runBlocking {
        val store = (context.applicationContext as DocApplication).sessions
        val session = store.create()
        try {
            val file = File(session.input, "tagged")
            val bitmap = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bitmap.recycle()
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "6")
                setAttribute(ExifInterface.TAG_ARTIST, "synthetic fixture")
                setLatLong(12.0, 34.0)
                saveAttributes()
            }
            val before = digest(file)
            val info = images.inspect(file)
            assertEquals(Pixels(96, 64), info.pixels)
            val result = images.export(SourceImage(file, info, images.preview(file, info), file.length()),
                session.output, Options(OutputFormat.JPEG))
            assertEquals(Pixels(96, 64), images.inspect(result.file).pixels)
            assertNull(ExifInterface(result.file).getAttribute(ExifInterface.TAG_ARTIST))
            assertNull(ExifInterface(result.file).latLong)
            assertArrayEquals(before, digest(file))
        } finally {
            store.close(session)
        }
    }

    @Test fun createsPdfWithPageOrderVerifiedByRenderedColors() = runBlocking {
        val store = (context.applicationContext as DocApplication).sessions
        val session = store.create()
        try {
            val red = fixture(session, "red", Color.RED)
            val blue = fixture(session, "blue", Color.BLUE)
            val progress = mutableListOf<Int>()
            val result = PdfEngine(images).fromImages(listOf(blue, red), session.output, Options(OutputFormat.PDF), progress::add)
            assertEquals(2, result.pages)
            assertEquals(listOf(1, 2), progress)
            assertEquals("%PDF", result.file.inputStream().use { String(ByteArray(4).also { buffer -> it.read(buffer) }) })
            ParcelFileDescriptor.open(result.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pdf ->
                    val colors = (0 until pdf.pageCount).map { index ->
                        pdf.openPage(index).use { page ->
                            val preview = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
                            try {
                                page.render(preview, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                preview.getPixel(50, 50)
                            } finally {
                                preview.recycle()
                            }
                        }
                    }
                    assertEquals(listOf(Color.BLUE, Color.RED), colors)
                }
            }
        } finally {
            store.close(session)
        }
    }

    @Test fun rejectsMalformedImagesAndImpossibleCompressionTargets() = runBlocking {
        val store = (context.applicationContext as DocApplication).sessions
        val session = store.create()
        try {
            val malformed = File(session.input, "bad").apply { writeBytes(byteArrayOf(-1, -40, -1, 0)) }
            val failure = runCatching { images.inspect(malformed) }.exceptionOrNull() as ProcessingFailure
            assertEquals(Failure.UNSUPPORTED, failure.reason)
            val source = fixture(session, "valid", Color.GREEN)
            val target = runCatching { images.export(source, session.output, Options(OutputFormat.JPEG, targetBytes = 1)) }
                .exceptionOrNull() as ProcessingFailure
            assertEquals(Failure.TARGET, target.reason)
        } finally {
            store.close(session)
        }
    }

    private fun fixture(session: SessionStore.Session, name: String, color: Int): SourceImage {
        val bitmap = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file = File(session.input, name)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        val info = images.inspect(file)
        return SourceImage(file, info, images.preview(file, info), file.length())
    }

    private fun digest(file: File): ByteArray = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
}
