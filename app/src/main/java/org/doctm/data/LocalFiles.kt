package org.doctm.data

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.doctm.processing.Failure
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.checkWorkingSpace

class PickImage : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

class PickImages : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

class SaveDocument(mime: String) : ActivityResultContracts.CreateDocument(mime) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

class LocalFiles(private val context: Context) {
    private val resolver = context.contentResolver

    suspend fun stage(uri: Uri, target: File, limit: Long): Long {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw ProcessingFailure(Failure.READ)
        checkWorkingSpace(requireNotNull(target.parentFile))
        if (target.exists()) throw ProcessingFailure(Failure.DESTINATION)
        var committed = false
        try {
            val bytes = resolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { copy(input, it, limit) }
            } ?: throw ProcessingFailure(Failure.READ)
            coroutineContext.ensureActive()
            committed = true
            return bytes
        } catch (_: IOException) {
            checkWorkingSpace(requireNotNull(target.parentFile))
            throw ProcessingFailure(Failure.READ)
        } catch (_: SecurityException) {
            throw ProcessingFailure(Failure.READ)
        } finally {
            if (!committed) target.delete()
        }
    }

    suspend fun save(file: File, destination: Uri, inputs: List<Uri>) {
        if (destination.scheme != ContentResolver.SCHEME_CONTENT || inputs.any { sameDocument(it, destination) }) {
            throw ProcessingFailure(Failure.DESTINATION)
        }
        try {
            // CREATE_DOCUMENT is the normal entry point. Also refuse a nonempty destination
            // before opening it for writing, even if a provider exposes it through another URI.
            val empty = resolver.openInputStream(destination)?.use { it.read() == -1 } ?: false
            if (!empty) throw ProcessingFailure(Failure.DESTINATION)
            coroutineContext.ensureActive()
            resolver.openOutputStream(destination, "wt")?.use { output ->
                file.inputStream().use { copy(it, output, file.length()) }
            } ?: throw ProcessingFailure(Failure.WRITE)
        } catch (error: IOException) {
            throw ProcessingFailure(Failure.WRITE)
        } catch (error: SecurityException) {
            throw ProcessingFailure(Failure.WRITE)
        }
    }

    private fun sameDocument(first: Uri, second: Uri): Boolean =
        first == second || (first.authority == second.authority &&
            DocumentsContract.isDocumentUri(context, first) &&
            DocumentsContract.isDocumentUri(context, second) &&
            DocumentsContract.getDocumentId(first) == DocumentsContract.getDocumentId(second))

    private suspend fun copy(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            if (count < 0) return total
            total += count
            if (total > limit) throw ProcessingFailure(Failure.LIMIT)
            output.write(buffer, 0, count)
        }
    }
}

internal fun exportShareIntent(context: Context, file: File, mime: String): Intent {
    require(file.isFile)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
