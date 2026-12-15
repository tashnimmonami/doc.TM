package org.doctm.data

import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * A single application process owns this directory. All registry and directory changes
 * use the same lock so startup or manual cleanup cannot race a newly opened session.
 */
class SessionStore(cache: File) {
    private val root = File(cache, "sessions")
    private val inputs = File(root, "inputs")
    private val exports = File(root, "exports")
    private val active = mutableSetOf<String>()

    @Synchronized
    fun create(): Session {
        val id = UUID.randomUUID().toString()
        val input = File(inputs, id)
        val output = File(exports, id)
        if (!input.mkdirs() || !output.mkdirs()) {
            input.deleteRecursively()
            output.deleteRecursively()
            throw IOException()
        }
        active += id
        return Session(input, output)
    }

    @Synchronized
    fun close(session: Session) {
        session.input.deleteRecursively()
        session.output.deleteRecursively()
        active.remove(session.input.name)
    }

    @Synchronized
    fun clearInactive(): Boolean {
        var cleared = true
        for (base in listOf(inputs, exports)) {
            for (file in base.listFiles().orEmpty()) {
                if (file.name !in active && !file.deleteRecursively()) cleared = false
            }
        }
        return cleared
    }

    data class Session(val input: File, val output: File)
}
