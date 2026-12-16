package org.doctm

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
        compose.onNodeWithText("Scan").performClick()
        compose.onNodeWithText("Scan document").performClick()
        compose.onNodeWithText("Open camera").assertIsDisplayed()
        compose.onNodeWithText("Import from gallery").assertIsDisplayed()
    }

    @Test fun searchesAvailableTools() {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithText("Search tools").performTextInput("metadata")
        compose.onNodeWithText("Remove image metadata").assertIsDisplayed()
        compose.onNodeWithText("Images to PDF").assertDoesNotExist()
    }
}
