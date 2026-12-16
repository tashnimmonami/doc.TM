package org.doctm.ui

import androidx.annotation.StringRes
import org.doctm.R

enum class Category(@StringRes val title: Int, @StringRes val description: Int) {
    SCAN(R.string.scan, R.string.scan_desc),
    RESIZE(R.string.resize, R.string.resize_desc),
    CONVERT(R.string.convert, R.string.convert_desc),
    MERGE(R.string.merge, R.string.merge_desc),
    COMPRESS(R.string.compress, R.string.compress_desc),
    MORE(R.string.more, R.string.more_desc),
}

enum class Tool(
    val category: Category,
    @StringRes val title: Int,
    @StringRes val description: Int,
) {
    SCAN(Category.SCAN, R.string.scan_document, R.string.scan_document_desc),
    RESIZE(Category.RESIZE, R.string.resize_image, R.string.resize_image_desc),
    EDIT(Category.RESIZE, R.string.edit_image, R.string.edit_image_desc),
    CONVERT(Category.CONVERT, R.string.convert_image, R.string.convert_image_desc),
    TEXT_PDF(Category.CONVERT, R.string.text_pdf, R.string.text_pdf_desc),
    MARKDOWN_PDF(Category.CONVERT, R.string.markdown_pdf, R.string.markdown_pdf_desc),
    IMAGE_BATCH(Category.CONVERT, R.string.image_batch_convert, R.string.image_batch_convert_desc),
    WORKFLOWS(Category.MORE, R.string.workflows, R.string.workflows_desc),
    SCAN_ASSIGNMENT(Category.SCAN, R.string.workflow_scan, R.string.workflow_scan_help),
    PDF(Category.CONVERT, R.string.image_pdf, R.string.image_pdf_desc),
    PDF_ADVANCED(Category.MORE, R.string.advanced_pdf, R.string.advanced_pdf_desc),
    PDF_VIEW(Category.MORE, R.string.pdf_view, R.string.pdf_view_desc),
    PDF_EDIT(Category.MERGE, R.string.pdf_edit, R.string.pdf_edit_desc),
    PDF_IMAGES(Category.CONVERT, R.string.pdf_images, R.string.pdf_images_desc),
    PDF_COMPRESS(Category.COMPRESS, R.string.pdf_compress, R.string.pdf_compress_desc),
    OCR(Category.MORE, R.string.ocr_title, R.string.ocr_description),
    FORM_READY(Category.MORE, R.string.form_ready, R.string.form_ready_desc),
    COMPRESS(Category.COMPRESS, R.string.compress_image, R.string.compress_image_desc),
    CLEAN(Category.MORE, R.string.clean_image, R.string.clean_image_desc),
}

fun toolsFor(category: Category): List<Tool> = when (category) {
    Category.MORE -> Tool.entries.toList()
    else -> Tool.entries.filter { it.category == category }
}
