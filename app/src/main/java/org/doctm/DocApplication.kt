package org.doctm

import android.app.Application
import org.doctm.data.Preferences
import org.doctm.data.SessionStore

class DocApplication : Application() {
    val sessions by lazy { SessionStore(cacheDir) }
    val preferences by lazy { Preferences(this) }
}
