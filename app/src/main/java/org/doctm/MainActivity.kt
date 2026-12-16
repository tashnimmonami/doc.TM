package org.doctm

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.doctm.data.UserSettings
import org.doctm.ui.Catalog
import org.doctm.ui.Category
import org.doctm.ui.DocColors
import org.doctm.ui.DocTheme
import org.doctm.ui.Home
import org.doctm.ui.Information
import org.doctm.ui.OcrScreen
import org.doctm.ui.OcrViewModel
import org.doctm.ui.PdfScreen
import org.doctm.ui.PdfViewModel
import org.doctm.ui.Settings
import org.doctm.ui.ScanScreen
import org.doctm.ui.ScanViewModel
import org.doctm.ui.Tool
import org.doctm.ui.ToolScreen
import org.doctm.ui.ToolViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val app = application as DocApplication
        setContent { DocTheme { DocNavigation(app) } }
    }
}

@Composable
private fun DocNavigation(app: DocApplication) {
    val nav = rememberNavController()
    val settings by app.preferences.values.collectAsStateWithLifecycle(initialValue = UserSettings())
    LaunchedEffect(app) { withContext(Dispatchers.IO) { app.sessions.clearInactive() } }
    val back: () -> Unit = { nav.popBackStack() }
    val openTool: (Tool) -> Unit = { nav.navigate("tool/${it.name}") { launchSingleTop = true } }

    Box(Modifier.fillMaxSize().background(DocColors.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        NavHost(nav, startDestination = "home") {
            composable("home") {
                Home(settings, { nav.navigate("category/${it.name}") }, { nav.navigate("search") }, { nav.navigate("settings") })
            }
            composable("search") { Catalog(null, true, back, openTool) }
            composable("category/{category}", arguments = listOf(navArgument("category") { type = NavType.StringType })) {
                val category = Category.valueOf(requireNotNull(it.arguments?.getString("category")))
                Catalog(category, category == Category.MORE, back, openTool)
            }
            composable("tool/{tool}", arguments = listOf(navArgument("tool") { type = NavType.StringType })) {
                val tool = Tool.valueOf(requireNotNull(it.arguments?.getString("tool")))
                when (tool) {
                    Tool.OCR -> {
                        val model: OcrViewModel = viewModel()
                        OcrScreen(model, back)
                    }
                    Tool.SCAN -> {
                        val model: ScanViewModel = viewModel()
                        ScanScreen(model, back)
                    }
                    Tool.PDF_VIEW, Tool.PDF_EDIT, Tool.PDF_IMAGES, Tool.PDF_COMPRESS -> {
                        val model: PdfViewModel = viewModel()
                        PdfScreen(tool, model, back)
                    }
                    else -> {
                        val model: ToolViewModel = viewModel()
                        ToolScreen(tool, settings, model, back) { openTool(Tool.PDF_COMPRESS) }
                    }
                }
            }
            composable("settings") { Settings(app, settings, back, { nav.navigate(it) }) }
            composable("privacy") { Information(R.string.privacy, R.string.privacy_body, back) }
            composable("about") { Information(R.string.about, R.string.about_body, back) }
            composable("licenses") { Information(R.string.licenses, null, back) }
        }
    }
}
