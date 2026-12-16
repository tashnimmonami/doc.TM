package org.doctm.processing

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class PdfRenderClient(context: Context) {
    private val app = context.applicationContext
    private val access = Mutex()
    private var connection: Connection? = null
    private var closed = false

    suspend fun render(page: PdfPageSource, output: File, side: Int, format: OutputFormat, enlarge: Boolean, quality: Int = 90): Pixels =
        withContext(Dispatchers.IO) {
            access.withLock {
                if (closed) throw PdfException(PdfProblem.RENDER)
                try {
                    withTimeoutOrNull(30_000) { request(page, output, side, format, enlarge, quality) }
                        ?: throw PdfException(PdfProblem.RENDER)
                } catch (cancelled: CancellationException) {
                    disconnect()
                    throw cancelled
                } catch (error: PdfException) {
                    if (error.problem == PdfProblem.RENDER) disconnect()
                    throw error
                } catch (_: RemoteException) {
                    disconnect()
                    throw PdfException(PdfProblem.RENDER)
                } catch (_: IOException) {
                    throw PdfException(PdfProblem.WRITE)
                }
            }
        }

    private suspend fun request(page: PdfPageSource, output: File, side: Int, format: OutputFormat, enlarge: Boolean, quality: Int): Pixels {
        val binding = connection ?: Connection().also {
            val intent = Intent(app, PdfRenderService::class.java)
            if (!app.bindService(intent, it, Context.BIND_AUTO_CREATE)) throw PdfException(PdfProblem.RENDER)
            connection = it
        }
        val service = binding.messenger.await()
        val response = CompletableDeferred<RenderReply>()
        val callback = Messenger(Handler(Looper.getMainLooper()) {
            response.complete(RenderReply(it.arg1, it.data.getInt("width"), it.data.getInt("height")))
            true
        })
        binding.pending = response
        try {
            ParcelFileDescriptor.open(page.file, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
                val mode = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
                ParcelFileDescriptor.open(output, mode).use { destination ->
                    service.send(Message.obtain().apply {
                        replyTo = callback
                        data = Bundle().apply {
                            putParcelable("input", input)
                            putParcelable("output", destination)
                            putInt("page", page.index)
                            putInt("turn", page.turn)
                            putInt("side", side)
                            putString("format", format.name)
                            putBoolean("enlarge", enlarge)
                            putInt("quality", quality)
                        }
                    })
                }
            }
            val reply = response.await()
            if (reply.problem != 0) throw PdfException(PdfProblem.entries.getOrElse(reply.problem - 1) { PdfProblem.RENDER })
            if (reply.width !in 1..2400 || reply.height !in 1..2400) throw PdfException(PdfProblem.RENDER)
            return Pixels(reply.width, reply.height)
        } finally {
            binding.pending = null
        }
    }

    suspend fun close() = access.withLock {
        closed = true
        disconnect()
    }

    private fun disconnect() {
        val old = connection ?: return
        connection = null
        app.unbindService(old)
    }

    private data class RenderReply(val problem: Int, val width: Int, val height: Int)

    private class Connection : ServiceConnection {
        val messenger = CompletableDeferred<Messenger>()
        @Volatile var pending: CompletableDeferred<RenderReply>? = null

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            messenger.complete(Messenger(service))
        }

        override fun onServiceDisconnected(name: ComponentName) = failed()
        override fun onBindingDied(name: ComponentName) = failed()
        override fun onNullBinding(name: ComponentName) = failed()

        private fun failed() {
            val error = PdfException(PdfProblem.RENDER)
            messenger.completeExceptionally(error)
            pending?.completeExceptionally(error)
        }
    }
}
