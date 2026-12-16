package org.doctm.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.doctm.processing.OutputFormat
import org.doctm.processing.Failure
import org.doctm.processing.ProcessingFailure

private val Context.settings by preferencesDataStore("settings")

data class UserSettings(
    val displayName: String = "",
    val format: OutputFormat = OutputFormat.JPEG,
    val quality: Int = 85,
    val haptics: Boolean = false,
    val favorites: Set<String> = emptySet(),
)

class Preferences(context: Context) {
    private val store = context.settings

    private val localValues = store.data.catch {
        if (it is IOException) emit(emptyPreferences()) else throw it
    }

    internal val workflows = localValues.map { WorkflowPreset.read(it[WORKFLOWS]) }

    val requirements = localValues.map { FormRequirement.read(it[REQUIREMENTS]) }

    val values = localValues.map {
        UserSettings(
            displayName = it[NAME].orEmpty(),
            format = OutputFormat.entries.firstOrNull { format ->
                format != OutputFormat.PDF && format.name == it[FORMAT]
            } ?: OutputFormat.JPEG,
            quality = (it[QUALITY] ?: 85).coerceIn(1, 100),
            haptics = it[HAPTICS] ?: false,
            favorites = it[FAVORITES].orEmpty(),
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

    suspend fun saveRequirement(value: FormRequirement) {
        store.edit { settings ->
            val previous = FormRequirement.read(settings[REQUIREMENTS])
            val remaining = previous.filterNot { it.name == value.name && it.existingPdf == value.existingPdf }
            if (remaining.size >= 24) throw ProcessingFailure(Failure.LIMIT)
            settings[REQUIREMENTS] = org.json.JSONArray((listOf(value) + remaining).map(FormRequirement::encode)).toString()
        }
    }

    suspend fun deleteRequirement(value: FormRequirement) {
        store.edit { settings ->
            val remaining = FormRequirement.read(settings[REQUIREMENTS]).filterNot { it == value }
            settings[REQUIREMENTS] = org.json.JSONArray(remaining.map(FormRequirement::encode)).toString()
        }
    }

    suspend fun toggleFavorite(identifier: String) {
        store.edit {
            val previous = it[FAVORITES].orEmpty()
            it[FAVORITES] = if (identifier in previous) previous - identifier else previous + identifier
        }
    }

    internal suspend fun saveWorkflow(value: WorkflowPreset) {
        value.recipe.validate()
        store.edit {
            val remaining = WorkflowPreset.read(it[WORKFLOWS]).filterNot { old -> old.name == value.name }
            if (remaining.size >= WorkflowPreset.LIMIT) throw ProcessingFailure(Failure.LIMIT)
            it[WORKFLOWS] = org.json.JSONArray((listOf(value) + remaining).map(WorkflowPreset::encode)).toString()
        }
    }

    internal suspend fun deleteWorkflow(name: String) {
        store.edit {
            val remaining = WorkflowPreset.read(it[WORKFLOWS]).filterNot { old -> old.name == name }
            it[WORKFLOWS] = org.json.JSONArray(remaining.map(WorkflowPreset::encode)).toString()
        }
    }

    private companion object {
        val FAVORITES = stringSetPreferencesKey("favorite_tools")
        val WORKFLOWS = stringPreferencesKey("workflows")
        val REQUIREMENTS = stringPreferencesKey("form_requirements")
        val NAME = stringPreferencesKey("display_name")
        val FORMAT = stringPreferencesKey("image_format")
        val QUALITY = intPreferencesKey("image_quality")
        val HAPTICS = booleanPreferencesKey("haptics")
    }
}
