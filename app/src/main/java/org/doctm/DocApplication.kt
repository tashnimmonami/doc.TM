package org.doctm

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.doctm.data.Preferences
import org.doctm.data.SessionStore

class DocApplication : Application() {
    val sessions by lazy { SessionStore(cacheDir) }
    val preferences by lazy { Preferences(this) }
    private val startup = Mutex()
    private var cleaned = false

    internal suspend fun cleanStartupCache() = withContext(Dispatchers.IO) {
        startup.withLock {
            if (!cleaned) cleaned = sessions.clearInactive()
        }
    }
}
