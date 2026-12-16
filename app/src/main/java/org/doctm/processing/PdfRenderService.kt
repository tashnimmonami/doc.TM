package org.doctm.processing

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.Os
import android.system.StructStat
import java.io.IOException

class PdfRenderService : Service() {
    private val thread = HandlerThread("PdfRenderer")
    private var document: PdfRenderer? = null
    private var identity: StructStat? = null
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        thread.start()
        messenger = Messenger(Handler(thread.looper) { render(it); true })
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onDestroy() {
        Handler(thread.looper).post {
            try {
                document?.close()
            } finally {
                document = null
                identity = null
                thread.quitSafely()
            }
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun render(message: Message) {
        val data = message.data
        val input = data.getParcelable<ParcelFileDescriptor>("input")
        val output = data.getParcelable<ParcelFileDescriptor>("output")
        var owned = false
        val reply = Message.obtain()
        try {
            if (input == null || output == null) throw IOException()
            val stat = Os.fstat(input.fileDescriptor)
            val previous = identity
            if (previous == null || previous.st_dev != stat.st_dev || previous.st_ino != stat.st_ino) {
                document?.close()
                document = null
                identity = null
                document = PdfRenderer(input)
                owned = true
                identity = stat
            }
            val renderer = requireNotNull(document)
            if (renderer.pageCount !in 1..PDF_MAX_PAGES) throw PdfException(PdfProblem.LIMIT)
            renderer.openPage(data.getInt("page")).use { page ->
                val turn = data.getInt("turn")
                if (turn !in 0..270 || turn % 90 != 0 || page.width <= 0 || page.height <= 0) {
                    throw PdfException(PdfProblem.INVALID)
                }
                val size = rotatedDimensions(Pixels(page.width, page.height), turn)
                val maxSide = data.getInt("side").coerceIn(32, 2400)
                val ratio = maxSide.toFloat() / maxOf(size.width, size.height)
                val dimensions = if (data.getBoolean("enlarge")) {
                    Pixels((size.width * ratio).toInt().coerceAtLeast(1), (size.height * ratio).toInt().coerceAtLeast(1))
                } else size.boundedDimension(maxSide)
                val transform = Matrix().apply {
                    setRotate(turn.toFloat())
                    val bounds = RectF(0f, 0f, page.width.toFloat(), page.height.toFloat())
                    mapRect(bounds)
                    postTranslate(-bounds.left, -bounds.top)
                    postScale(dimensions.width.toFloat() / size.width, dimensions.height.toFloat() / size.height)
                }
                val bitmap = Bitmap.createBitmap(dimensions.width, dimensions.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val codec = when (data.getString("format")) {
                        OutputFormat.JPEG.name -> Bitmap.CompressFormat.JPEG
                        OutputFormat.WEBP.name -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                        else -> Bitmap.CompressFormat.PNG
                    }
                    ParcelFileDescriptor.AutoCloseOutputStream(output).use {
                        if (!bitmap.compress(codec, data.getInt("quality", 90).coerceIn(1, 100), it)) throw PdfException(PdfProblem.WRITE)
                    }
                    reply.data = Bundle().apply {
                        putInt("width", dimensions.width)
                        putInt("height", dimensions.height)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } catch (_: SecurityException) {
            reply.arg1 = PdfProblem.ENCRYPTED.ordinal + 1
        } catch (problem: PdfException) {
            reply.arg1 = problem.problem.ordinal + 1
        } catch (_: Exception) {
            reply.arg1 = PdfProblem.RENDER.ordinal + 1
        } finally {
            if (!owned) runCatching { input?.close() }
            runCatching { output?.close() }
            try { message.replyTo?.send(reply) } catch (_: RemoteException) { } finally { reply.recycle() }
        }
    }
}
