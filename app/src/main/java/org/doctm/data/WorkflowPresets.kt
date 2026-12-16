package org.doctm.data

import org.doctm.processing.OcrLanguage
import org.doctm.processing.OutputFormat
import org.doctm.processing.Workflow
import org.doctm.processing.WorkflowKind
import org.json.JSONArray
import org.json.JSONObject

internal data class WorkflowPreset(val name: String, val recipe: Workflow) {
    fun encode() = JSONObject().apply {
        put("name", name)
        put("kind", recipe.kind.name)
        put("searchable", recipe.searchable)
        put("strip", recipe.strip)
        put("compress", recipe.compress)
        put("lossy", recipe.lossy)
        put("language", recipe.language.name)
        put("format", recipe.format.name)
        put("width", recipe.width)
        put("height", recipe.height)
        put("maximum", recipe.maximum)
    }

    companion object {
        const val LIMIT = 24

        fun read(value: String?): List<WorkflowPreset> {
            val array = runCatching { JSONArray(value ?: "[]") }.getOrNull() ?: return emptyList()
            return (0 until minOf(array.length(), LIMIT)).mapNotNull { index ->
                runCatching {
                    val item = array.getJSONObject(index)
                    val name = item.getString("name").trim().take(48)
                    require(name.isNotBlank())
                    val recipe = Workflow(
                        kind = WorkflowKind.valueOf(item.getString("kind")),
                        searchable = item.optBoolean("searchable"),
                        strip = item.optBoolean("strip"),
                        compress = item.optBoolean("compress"),
                        lossy = item.optBoolean("lossy"),
                        language = OcrLanguage.valueOf(item.getString("language")),
                        format = OutputFormat.valueOf(item.getString("format")),
                        width = if (item.has("width")) item.getInt("width") else null,
                        height = if (item.has("height")) item.getInt("height") else null,
                        maximum = if (item.has("maximum")) item.getLong("maximum") else null,
                    ).also(Workflow::validate)
                    WorkflowPreset(name, recipe)
                }.getOrNull()
            }
        }
    }
}
