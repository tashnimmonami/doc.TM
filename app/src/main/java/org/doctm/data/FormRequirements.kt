package org.doctm.data

import org.doctm.processing.OutputFormat
import org.doctm.processing.Pixels
import org.doctm.processing.SizeTarget
import org.json.JSONArray
import org.json.JSONObject

data class FormRequirement(
    val name: String,
    val format: OutputFormat,
    val size: SizeTarget = SizeTarget(),
    val width: Int? = null,
    val height: Int? = null,
    val aspect: Pixels? = null,
    val quality: Int = 85,
    val allowLossy: Boolean = false,
    val existingPdf: Boolean = false,
    val rotation: Int = 0,
) {
    internal fun encode() = JSONObject().apply {
        put("name", name)
        put("format", format.name)
        size.minimum?.let { put("minimum", it) }
        size.maximum?.let { put("maximum", it) }
        width?.let { put("width", it) }
        height?.let { put("height", it) }
        aspect?.let {
            put("ratioWidth", it.width)
            put("ratioHeight", it.height)
        }
        put("quality", quality)
        put("lossy", allowLossy)
        put("existingPdf", existingPdf)
        put("rotation", rotation)
    }

    companion object {
        internal fun read(raw: String?): List<FormRequirement> {
            if (raw == null) return emptyList()
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return (0 until minOf(array.length(), 24)).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name").trim().take(40).takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val format = OutputFormat.entries.firstOrNull { it.name == item.optString("format") } ?: return@mapNotNull null
                FormRequirement(
                    name, format,
                    SizeTarget(item.optLong("minimum").takeIf { it > 0 }, item.optLong("maximum").takeIf { it > 0 }),
                    item.optInt("width").takeIf { it > 0 }, item.optInt("height").takeIf { it > 0 },
                    item.optInt("ratioWidth").takeIf { it > 0 }?.let { width ->
                        item.optInt("ratioHeight").takeIf { it > 0 }?.let { Pixels(width, it) }
                    },
                    item.optInt("quality", 85).coerceIn(1, 100), item.optBoolean("lossy"),
                    item.optBoolean("existingPdf"), item.optInt("rotation").takeIf { it in 0..270 && it % 90 == 0 } ?: 0,
                )
            }
        }
    }
}
