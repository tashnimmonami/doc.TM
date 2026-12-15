package org.doctm.processing

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

suspend fun writeExportArchive(files: List<File>, file: File) {
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
        // The entries are already compressed.
        zip.setLevel(0)
        val buffer = ByteArray(64 * 1024)
        for (output in files) {
            coroutineContext.ensureActive()
            zip.putNextEntry(ZipEntry(output.name))
            output.inputStream().use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    zip.write(buffer, 0, count)
                }
            }
            zip.closeEntry()
        }
    }
    coroutineContext.ensureActive()
}
