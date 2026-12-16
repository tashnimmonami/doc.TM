package org.doctm.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import java.text.NumberFormat
import kotlinx.coroutines.launch
import org.doctm.DocApplication
import org.doctm.R
import org.doctm.data.FormRequirement
import org.doctm.processing.Failure
import org.doctm.processing.ProcessingFailure
import org.doctm.processing.SizeTarget

internal fun parseSizeTarget(minimum: String, maximum: String, multiplier: Long): SizeTarget {
    fun bytes(text: String): Long? {
        if (text.isBlank()) return null
        val value = text.toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / multiplier }
            ?: throw ProcessingFailure(Failure.SIZE_RANGE)
        return value * multiplier
    }
    return SizeTarget(bytes(minimum), bytes(maximum))
}

@Composable
internal fun SizeComparison(original: Long, result: Long) {
    val change = if (original > 0) (original - result).toDouble() / original else 0.0
    val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }.format(kotlin.math.abs(change))
    TechnicalText(stringResource(R.string.input_output, byteLabel(original), byteLabel(result)))
    TechnicalText(stringResource(if (change < 0) R.string.size_increase else R.string.size_reduction, percent))
}

@Composable
internal fun SavedRequirements(
    pdf: Boolean,
    current: () -> FormRequirement,
    apply: (FormRequirement) -> Unit,
    report: (Int?) -> Unit,
) {
    val preferences = (LocalContext.current.applicationContext as DocApplication).preferences
    val requirements by preferences.requirements.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var naming by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    for (requirement in requirements.filter { it.existingPdf == pdf }) {
        ActionRow {
            OutlinedButton({ apply(requirement); report(null) }, Modifier.heightIn(min = 48.dp)) {
                Text(requirement.name)
            }
            TextButton({
                scope.launch {
                    try {
                        preferences.deleteRequirement(requirement)
                        report(null)
                    } catch (_: IOException) {
                        report(R.string.preference_error)
                    }
                }
            }, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.remove_requirement, requirement.name))
            }
        }
    }
    OutlinedButton({ naming = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.save_requirement)) }
    if (naming) {
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.save_requirement)) },
            text = {
                OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.requirement_name)) },
                    supportingText = { Text(stringResource(R.string.requirement_replace)) })
            },
            confirmButton = {
                TextButton({
                    naming = false
                    val requirement = try {
                        current().copy(name = name.trim())
                    } catch (error: ProcessingFailure) {
                        report(failureLabel(error.reason))
                        null
                    }
                    if (requirement != null) scope.launch {
                        try {
                            preferences.saveRequirement(requirement)
                            report(R.string.requirement_saved)
                            name = ""
                        } catch (_: IOException) {
                            report(R.string.preference_error)
                        }
                    }
                }, enabled = name.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton({ naming = false }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

internal enum class SizeUnit(val label: Int, val multiplier: Long) {
    BYTE(R.string.size_unit_bytes, 1),
    KB(R.string.kb, 1_000),
    MB(R.string.mb, 1_000_000),
}

@Composable
internal fun SizeFields(
    minimum: String, setMinimum: (String) -> Unit,
    maximum: String, setMaximum: (String) -> Unit,
    unit: SizeUnit, setUnit: (SizeUnit) -> Unit,
) {
    NumberField(minimum, setMinimum, R.string.optional_minimum)
    NumberField(maximum, setMaximum, R.string.optional_target)
    ActionRow {
        for (amount in SizeUnit.entries) {
            FilterChip(
                unit == amount, { setUnit(amount) }, { Text(stringResource(amount.label)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}
