package org.doctm

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class HomeNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun opensResizeAndReturnsHome() {
        compose.onNodeWithText("Resize").performClick()
        compose.onNodeWithText("Resize image").performClick()
        compose.onNodeWithText("Select image").assertIsDisplayed()
        compose.onNodeWithText("Select image batch").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Scan. Resize. Convert.").assertIsDisplayed()
    }

    @Test fun opensScannerWithGalleryFallback() {
        compose.onNodeWithText("Scan").performScrollTo().performClick()
        compose.onNodeWithText("Scan document").performScrollTo().performClick()
        compose.onNodeWithText("Open camera").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Import from gallery").performScrollTo().assertIsDisplayed()
    }

    @Test fun opensFormReadyAndItsExistingPdfWorkflow() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search tools").performTextInput("form ready")
        compose.onNodeWithText("Form Ready").performClick()
        compose.onNodeWithText("Select image").assertIsDisplayed()
        compose.onNodeWithText("Prepare an existing PDF").performClick()
        compose.onNodeWithText("Compress PDF").assertIsDisplayed()
    }

    @Test fun opensOfflineOcrFromSearch() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search tools").performTextInput("ocr")
        compose.onNodeWithText("OCR and searchable PDF").performClick()
        compose.onNodeWithText("Select image or PDF").assertIsDisplayed()
    }

    @Test fun opensAdvancedPdfFromSearch() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search tools").performTextInput("advanced pdf")
        compose.onNodeWithText("Advanced PDF and privacy").performClick()
        compose.onNodeWithText("Select PDF").assertIsDisplayed()
    }

    @Test fun favoritesFilterAndMarkdownRouteWorkTogether() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search tools").performTextInput("markdown")
        val title = "Markdown to PDF"
        val add = "Favorite $title"
        val remove = "Unfavorite $title"
        val app = compose.activity.application as DocApplication
        val identifier = "MARKDOWN_PDF"
        val wasFavorite = runBlocking { identifier in app.preferences.values.first().favorites }
        try {
            if (wasFavorite) runBlocking { app.preferences.toggleFavorite(identifier) }
            compose.onNodeWithContentDescription(add).performClick()
            compose.onNodeWithText("Show only favorites").performClick()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText(title).performClick()
            compose.onNodeWithText("Select local files").assertIsDisplayed()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithContentDescription(remove).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
        } finally {
            runBlocking {
                if ((identifier in app.preferences.values.first().favorites) != wasFavorite) {
                    app.preferences.toggleFavorite(identifier)
                }
            }
        }
    }

    @Test fun searchesAvailableTools() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search tools").performTextInput("metadata")
        compose.onNodeWithText("Remove image metadata").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Images to PDF").assertDoesNotExist()
    }
}
