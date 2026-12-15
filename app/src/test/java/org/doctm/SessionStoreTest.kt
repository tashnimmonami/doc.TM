package org.doctm

import java.io.File
import org.doctm.data.SessionStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionStoreTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun manualCleanupPreservesActiveSessionsAndPrunesAbandonedOnes() {
        val store = SessionStore(root.root)
        val session = store.create()
        val staged = File(session.input, "input").apply { writeText("sample") }
        val stale = File(session.output.parentFile, "abandoned").apply { mkdir() }

        assertTrue(store.clearInactive())
        assertTrue(staged.isFile)
        assertFalse(stale.exists())
        store.close(session)
        assertFalse(session.output.exists())
        assertFalse(staged.exists())
    }
}
