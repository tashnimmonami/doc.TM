package org.doctm

import android.app.Application
import org.doctm.data.Preferences
import org.doctm.data.SessionStore

class DocApplication : Application() {
    lateinit var sessions: SessionStore
        private set

    val preferences by lazy { Preferences(this) }

    override fun onCreate() {
        super.onCreate()
        sessions = SessionStore(cacheDir)
    }
}
