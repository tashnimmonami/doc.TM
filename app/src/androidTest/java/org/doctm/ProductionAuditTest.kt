package org.doctm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.doctm.data.LocalFiles
import org.doctm.data.exportShareIntent
import org.doctm.processing.Failure
import org.doctm.processing.ProcessingFailure
import org.doctm.ui.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProductionNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun opensEveryAdvertisedToolFromSearch() {
        val activity = compose.activity
        compose.onNodeWithContentDescription(activity.getString(R.string.search)).performClick()
        for (tool in Tool.entries) {
            val title = activity.getString(tool.title)
            compose.onNodeWithText(activity.getString(R.string.search_tools)).performTextReplacement(title.lowercase())
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.onNode(hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
            compose.onNodeWithContentDescription(activity.getString(R.string.back)).performClick()
        }
    }

    @Test fun settingsInformationScreensExposeHeadingsAndFullSizeBackControls() {
        val activity = compose.activity
        val settings = activity.getString(R.string.settings)
        val homeControl = compose.onNodeWithContentDescription(settings)
        assertTrue(homeControl.getUnclippedBoundsInRoot().let { it.bottom - it.top >= 48.dp })
        homeControl.performClick()
        for (screen in listOf(R.string.privacy, R.string.licenses, R.string.about)) {
            val title = activity.getString(screen)
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.onNode(hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
            val back = compose.onNodeWithContentDescription(activity.getString(R.string.back))
            assertTrue(back.getUnclippedBoundsInRoot().let { it.bottom - it.top >= 48.dp })
            back.performClick()
        }
    }
}

class ProductionBoundaryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as DocApplication

    @Suppress("DEPRECATION")
    @Test fun permissionAllowlistAndExportedComponentsMatchOfflineDesign() {
        val name = context.packageName
        val pkg = context.packageManager.getPackageInfo(name, PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
            PackageManager.GET_PROVIDERS or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES)
        assertEquals(setOf(Manifest.permission.CAMERA, "$name.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"),
            pkg.requestedPermissions.orEmpty().toSet())
        assertEquals(listOf("$name.MainActivity"), pkg.activities.orEmpty().filter { it.exported }.map { it.name })
        assertFalse(pkg.providers.orEmpty().any { it.exported })
        assertFalse(pkg.services.orEmpty().any { it.exported })
        assertTrue(pkg.receivers.orEmpty().filter { it.exported }.all { it.permission == "android.permission.DUMP" })
        val provider = pkg.providers.orEmpty().single { it.authority == "$name.exports" }
        assertTrue(provider.grantUriPermissions)
    }

    @Suppress("DEPRECATION")
    @Test fun sharingGrantsOnlyTheOutputAndFailedStagingRemovesPartialCopy() = runBlocking {
        val session = app.sessions.create()
        try {
            val input = File(session.input, "original").apply { writeText("Synthetic original") }
            val output = File(session.output, "sample.txt").apply { writeText("Synthetic result") }
            val send = exportShareIntent(context, output, "text/plain")
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
            assertEquals("text/plain", send.type)
            val uri = requireNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals(uri, send.clipData!!.getItemAt(0).uri)
            assertEquals("content", uri.scheme)
            assertTrue(runCatching { exportShareIntent(context, input, "text/plain") }.exceptionOrNull() is IllegalArgumentException)
            val partial = File(session.input, "partial")
            val local = LocalFiles(context)
            val failure = runCatching { local.stage(uri, partial, 1) }.exceptionOrNull() as ProcessingFailure
            assertEquals(Failure.LIMIT, failure.reason)
            assertFalse(partial.exists())
            val aliased = runCatching { local.save(input, uri, listOf(uri)) }.exceptionOrNull() as ProcessingFailure
            assertEquals(Failure.DESTINATION, aliased.reason)
            assertEquals("Synthetic result", output.readText())
        } finally {
            app.sessions.close(session)
        }
        assertFalse(session.input.exists())
        assertFalse(session.output.exists())
    }
}
