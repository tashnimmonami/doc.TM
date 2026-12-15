package org.doctm.processing

import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

data class Outputs(val items: List<Export>, val archive: File? = null)

class ImageBatch(private val images: ImageEngine) {
    /** The caller owns this run directory. It is discarded in full on failure or cancellation. */
    suspend fun process(
        sources: List<SourceImage>,
        directory: File,
        options: Options,
        onItem: (Int) -> Unit,
    ): Outputs {
        if (sources.size !in 1..MAX_FILES) throw ProcessingFailure(Failure.LIMIT)
        // Validate every output size before writing the first file.
        sources.forEach { outputDimensions(it.info.pixels, options) }
        var remaining = MAX_EXPORT_BYTES
        val batch = sources.size > 1
        val outputs = buildList {
            for ((index, source) in sources.withIndex()) {
                coroutineContext.ensureActive()
                val basename = if (batch) "doc-${index + 1}" else "doc"
                val output = images.export(source, directory, options, basename, if (batch) 256 else 640, remaining)
                remaining -= output.bytes
                add(output)
                onItem(index + 1)
            }
        }
        val archive = if (batch) File(directory, "doc-images.zip").also { writeExportArchive(outputs.map(Export::file), it) } else null
        return Outputs(outputs, archive)
    }

}
