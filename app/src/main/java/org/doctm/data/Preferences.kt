package org.doctm.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.doctm.processing.OutputFormat

private val Context.settings by preferencesDataStore("settings")

data class UserSettings(
    val displayName: String = "",
    val format: OutputFormat = OutputFormat.JPEG,
    val quality: Int = 85,
    val haptics: Boolean = false,
)

class Preferences(context: Context) {
    private val store = context.settings

    val values = store.data.catch {
        if (it is IOException) emit(emptyPreferences()) else throw it
    }.map {
        UserSettings(
            displayName = it[NAME].orEmpty(),
            format = OutputFormat.entries.firstOrNull { format ->
                format != OutputFormat.PDF && format.name == it[FORMAT]
            } ?: OutputFormat.JPEG,
            quality = (it[QUALITY] ?: 85).coerceIn(1, 100),
            haptics = it[HAPTICS] ?: false,
        )
    }

    suspend fun setName(value: String) {
        store.edit { it[NAME] = value.trim().take(40) }
    }

    suspend fun setFormat(value: OutputFormat) {
        require(value != OutputFormat.PDF)
        store.edit { it[FORMAT] = value.name }
    }

    suspend fun setQuality(value: Int) {
        store.edit { it[QUALITY] = value.coerceIn(1, 100) }
    }

    suspend fun setHaptics(value: Boolean) {
        store.edit { it[HAPTICS] = value }
    }

    private companion object {
        val NAME = stringPreferencesKey("display_name")
        val FORMAT = stringPreferencesKey("image_format")
        val QUALITY = intPreferencesKey("image_quality")
        val HAPTICS = booleanPreferencesKey("haptics")
    }
}
