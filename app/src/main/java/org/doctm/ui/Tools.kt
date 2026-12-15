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
    RESIZE(Category.RESIZE, R.string.resize_image, R.string.resize_image_desc),
    EDIT(Category.RESIZE, R.string.edit_image, R.string.edit_image_desc),
    CONVERT(Category.CONVERT, R.string.convert_image, R.string.convert_image_desc),
    PDF(Category.CONVERT, R.string.image_pdf, R.string.image_pdf_desc),
    COMPRESS(Category.COMPRESS, R.string.compress_image, R.string.compress_image_desc),
    CLEAN(Category.MORE, R.string.clean_image, R.string.clean_image_desc),
}

fun toolsFor(category: Category): List<Tool> = when (category) {
    Category.SCAN -> listOf(Tool.PDF)
    Category.MORE -> Tool.entries.toList()
    else -> Tool.entries.filter { it.category == category }
}
