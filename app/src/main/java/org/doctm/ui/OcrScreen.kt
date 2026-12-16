package org.doctm.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Build
import android.os.PersistableBundle
import android.text.InputFilter
import android.text.InputType
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.textclassifier.TextClassifier
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.doctm.R
import org.doctm.data.PickImage
import org.doctm.data.SaveDocument
import org.doctm.processing.OCR_MAX_PAGE_TEXT
import org.doctm.processing.OcrLanguage

@Composable
internal fun OcrScreen(model: OcrViewModel, back: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val input = state.input
    val result = state.result
    val busy = state.operation != null
    var exit by rememberSaveable { mutableStateOf(false) }
    var contrast by rememberSaveable { mutableStateOf(false) }
    var language by rememberSaveable { mutableStateOf(OcrLanguage.ENGLISH) }
    var showPreview by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(PickImage()) { uri -> uri?.let(model::pick) }
    val saveText = rememberLauncherForActivityResult(SaveDocument("text/plain")) { uri -> uri?.let { model.save(it, false) } }
    val savePdf = rememberLauncherForActivityResult(SaveDocument("application/pdf")) { uri -> uri?.let { model.save(it, true) } }
    fun launch(action: () -> Unit) {
        try { action() } catch (_: ActivityNotFoundException) { model.message(R.string.picker_error) }
    }
    fun goBack() {
        if (state.operation != Operation.SAVE) {
            if (input == null && !busy) back() else exit = true
        }
    }
    BackHandler(onBack = ::goBack)

    CompositionLocalProvider(LocalContentColor provides DocColors.Text) {
        ToolPage(R.string.ocr_title, ::goBack, Tool.OCR.category.accent) {
            if (input == null) Text(stringResource(R.string.ocr_description), color = DocColors.Muted)
            if (!busy && result == null) {
                Button({
                    launch { pick.launch(arrayOf("image/jpeg", "image/png", "image/webp", "application/pdf")) }
                }, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (input == null) R.string.ocr_pick else R.string.replace_source))
                }
            }
            if (input != null && !busy) {
                if (input.pages > 1) {
                    TechnicalText(stringResource(R.string.page_position, state.page + 1, input.pages))
                    ActionRow {
                        OutlinedButton({ model.select(state.page - 1) },
                            Modifier.heightIn(min = 48.dp), enabled = state.page > 0) {
                            Text(stringResource(R.string.previous))
                        }
                        OutlinedButton({ model.select(state.page + 1) },
                            Modifier.heightIn(min = 48.dp), enabled = state.page < input.pages - 1) {
                            Text(stringResource(R.string.next))
                        }
                    }
                }
                if (result == null || showPreview) {
                    val preview by produceState<Bitmap?>(null, input, state.page) {
                        value = null
                        value = model.preview(input, state.page)
                    }
                    if (preview != null) {
                        val bitmap = requireNotNull(preview)
                        Image(remember(bitmap) { bitmap.asImageBitmap() }, stringResource(R.string.source_preview),
                            Modifier.fillMaxWidth().heightIn(max = 240.dp), contentScale = ContentScale.Fit)
                    }
                }
            }
            if (input != null && result == null && !busy) {
                Text(stringResource(R.string.ocr_language), style = MaterialTheme.typography.titleMedium)
                ActionRow {
                    for (item in OcrLanguage.entries) {
                        FilterChip(language == item, { language = item }, label = {
                            Text(stringResource(when (item) {
                                OcrLanguage.ENGLISH -> R.string.ocr_english
                                OcrLanguage.HINDI -> R.string.ocr_hindi
                                OcrLanguage.ENGLISH_HINDI -> R.string.ocr_bilingual
                            }))
                        }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                ScanSwitch(R.string.ocr_contrast, contrast, true) { contrast = it }
                Text(stringResource(R.string.ocr_limits), color = DocColors.Muted)
                Button({ model.start(language, contrast) }, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.ocr_run))
                }
            }
            if (busy) {
                val progress = state.progress
                if (progress == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(if (state.operation == Operation.SAVE) R.string.saving
                        else if (state.operation == Operation.IMPORT) R.string.loading else R.string.ocr_initializing))
                } else {
                    val value = (progress.completed + (progress.percent ?: 0) / 100f) / progress.total
                    LinearProgressIndicator({ value.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    Text(stringResource(R.string.ocr_page_progress, progress.completed, progress.total))
                }
                if (state.operation != Operation.SAVE) {
                    TextButton(model::cancel, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
                }
            }
            if (result != null) {
                val text = result.pages[state.page]
                Text(stringResource(R.string.ocr_review), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.ocr_edit_help), color = DocColors.Muted)
                key(state.page) {
                    OcrTextEditor(text, editable = !busy) { model.edit(state.page, it) }
                }
                ActionRow {
                    OutlinedButton({ showPreview = !showPreview }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                        Text(stringResource(if (showPreview) R.string.ocr_hide_preview else R.string.show_before))
                    }
                    OutlinedButton({
                        if (copySensitive(context, text)) model.message(R.string.ocr_copied)
                    }, Modifier.heightIn(min = 48.dp), enabled = !busy && text.isNotBlank()) {
                        Text(stringResource(R.string.ocr_copy_page))
                    }
                }
                ActionRow {
                    Button({ launch { saveText.launch("recognized.txt") } },
                        Modifier.heightIn(min = 48.dp), enabled = !busy && result.pages.any { it.isNotBlank() }) {
                        Text(stringResource(R.string.ocr_save_txt))
                    }
                    if (result.searchable != null) {
                        Button({ launch { savePdf.launch("searchable.pdf") } },
                            Modifier.heightIn(min = 48.dp), enabled = !busy) {
                            Text(stringResource(R.string.ocr_save_pdf))
                        }
                    }
                }
                if (result.searchable == null) {
                    Text(stringResource(if (result.signed) R.string.ocr_signed_pdf else R.string.ocr_already_searchable),
                        color = DocColors.Muted)
                }
                ActionRow {
                    TextButton(model::tryAgain, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                        Text(stringResource(R.string.try_again))
                    }
                    TextButton({ exit = true }, Modifier.heightIn(min = 48.dp), enabled = !busy) {
                        Text(stringResource(R.string.discard))
                    }
                }
            }
            state.message?.let {
                Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
    if (exit) {
        AlertDialog(
            onDismissRequest = { exit = false },
            title = { Text(stringResource(R.string.discard_question)) },
            text = { Text(stringResource(R.string.discard_help)) },
            confirmButton = {
                TextButton(back, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = {
                TextButton({ exit = false }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun OcrTextEditor(text: String, editable: Boolean, edit: (String) -> Unit) {
    val editText by rememberUpdatedState(edit)
    val label = stringResource(R.string.ocr_review)
    AndroidView(
        factory = { context ->
            OcrEditText(context).apply {
                contentDescription = label
                isSaveEnabled = false
                setTextClassifier(TextClassifier.NO_OP)
                setCustomSelectionActionModeCallback(localTextActions)
                setCustomInsertionActionModeCallback(localTextActions)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                if (Build.VERSION.SDK_INT >= 29) importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                gravity = Gravity.TOP or Gravity.START
                backgroundTintList = ColorStateList.valueOf(DocColors.Pink.toArgb())
                setTextColor(DocColors.Text.toArgb())
                filters = arrayOf(InputFilter.LengthFilter(OCR_MAX_PAGE_TEXT))
                setText(text)
                doAfterTextChanged { if (!reflectingValue) editText(it.toString()) }
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 260.dp),
        update = { field ->
            field.isEnabled = editable
            if (field.text.toString() != text) {
                field.reflectingValue = true
                field.setText(text)
                field.reflectingValue = false
            }
        },
    )
}

private fun copySensitive(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText(context.getString(R.string.ocr_review), text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    clipboard.setPrimaryClip(clip)
    return true
}

private class OcrEditText(context: Context) : EditText(context) {
    var reflectingValue = false

    val localTextActions = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu) = true
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            var changed = false
            for (index in menu.size() - 1 downTo 0) {
                val item = menu.getItem(index)
                if (item.itemId == android.R.id.shareText || item.intent != null) {
                    menu.removeItem(item.itemId)
                    changed = true
                }
            }
            return changed
        }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem) =
            item.itemId == android.R.id.shareText || item.intent != null
        override fun onDestroyActionMode(mode: ActionMode) = Unit
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id == android.R.id.shareText) return true
        if (id != android.R.id.copy && id != android.R.id.cut) return super.onTextContextMenuItem(id)
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        val parts = text ?: return true
        if (start >= 0 && end > start && copySensitive(context, parts.subSequence(start, end).toString())) {
            if (id == android.R.id.cut) parts.delete(start, end)
            clearFocus()
        }
        return true
    }
}
