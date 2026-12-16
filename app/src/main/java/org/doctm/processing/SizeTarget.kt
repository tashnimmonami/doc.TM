package org.doctm.processing

import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

data class SizeTarget(val minimum: Long? = null, val maximum: Long? = null) {
    fun validate(limit: Long = MAX_EXPORT_BYTES) {
        if ((minimum != null && minimum !in 1..limit) ||
            (maximum != null && maximum !in 1..limit) ||
            (minimum != null && maximum != null && minimum > maximum)
        ) throw ProcessingFailure(Failure.SIZE_RANGE)
    }

    fun accepts(bytes: Long) = bytes >= (minimum ?: 1) && bytes <= (maximum ?: Long.MAX_VALUE)
    val constrained get() = minimum != null || maximum != null
}

internal const val STORAGE_RESERVE = 1024L * 1024

internal fun checkWorkingSpace(directory: File, minimum: Long = 0, available: Long = directory.usableSpace) {
    if (available < STORAGE_RESERVE + minimum) throw ProcessingFailure(Failure.STORAGE)
}

internal suspend fun writeBounded(file: File, limit: Long, write: (OutputStream) -> Unit) {
    val context = coroutineContext
    context.ensureActive()
    val directory = requireNotNull(file.parentFile)
    checkWorkingSpace(directory)
    var exceeded = false
    try {
        file.outputStream().buffered().use { stream ->
            var remaining = limit
            val bounded = object : OutputStream() {
                private fun reserve(count: Int) {
                    context.ensureActive()
                    if (count > remaining) {
                        exceeded = true
                        throw ProcessingFailure(Failure.LIMIT)
                    }
                    remaining -= count
                }
                override fun write(value: Int) { reserve(1); stream.write(value) }
                override fun write(bytes: ByteArray, offset: Int, count: Int) {
                    reserve(count)
                    stream.write(bytes, offset, count)
                }
            }
            write(bounded)
            context.ensureActive()
            if (exceeded) throw ProcessingFailure(Failure.LIMIT)
        }
    } catch (error: ProcessingFailure) {
        if (exceeded) throw ProcessingFailure(Failure.LIMIT)
        throw error
    } catch (_: IOException) {
        checkWorkingSpace(directory)
        throw ProcessingFailure(Failure.WRITE)
    }
}
