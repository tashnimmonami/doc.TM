package org.doctm.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.doctm.R
import org.doctm.data.UserSettings

@Composable
fun Home(
    settings: UserSettings,
    openCategory: (Category) -> Unit,
    openSearch: () -> Unit,
    openSettings: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().drawWithCache {
        val glow = Brush.radialGradient(
            listOf(Color(0xFF26172A), DocColors.Background),
            center = Offset(size.width * .88f, 0f), radius = (size.width * 1.03f).coerceAtLeast(1f),
        )
        val stride = 24.dp.toPx()
        val radius = .65.dp.toPx()
        val dots = mutableListOf<Offset>()
        var x = stride / 2
        while (x < size.width) {
            var y = stride / 2
            while (y < size.height) {
                dots.add(Offset(x, y))
                y += stride
            }
            x += stride
        }
        onDrawBehind {
            drawRect(glow)
            drawPoints(dots, PointMode.Points, Color.White.copy(alpha = .07f), strokeWidth = radius * 2, cap = StrokeCap.Round)
        }
    }, contentAlignment = Alignment.TopCenter) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val usableWidth = (maxWidth - DocStyle.gutter * 2) / fontScale
        val columns = when {
            usableWidth >= 610.dp -> 3
            usableWidth >= 286.dp -> 2
            else -> 1
        }
        Column(
            Modifier.widthIn(max = 880.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = DocStyle.gutter),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                Wordmark()
                Spacer(Modifier.weight(1f))
                LabeledIcon(R.string.search, Glyph.SEARCH, openSearch)
                LabeledIcon(R.string.settings, Glyph.SETTINGS, openSettings)
            }
            Spacer(Modifier.height(19.dp))
            Hero(settings.displayName)
            PrivacyStrip()
            Spacer(Modifier.height(23.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Category.entries.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DocStyle.gap)) {
                        row.forEach { category ->
                            GlassToolFolder(category, settings.haptics, { openCategory(category) }, Modifier.weight(1f))
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Spacer(Modifier.height(26.dp))
        }
    }
}

@Composable
fun Wordmark() {
    val name = stringResource(R.string.app_name)
    Row(Modifier.clearAndSetSemantics { contentDescription = name }) {
        Text(stringResource(R.string.wordmark_doc), fontFamily = HeadlineFont, fontWeight = FontWeight.Bold, fontSize = 32.sp,
            letterSpacing = (-1.8).sp, color = DocColors.Pink)
        Text(stringResource(R.string.wordmark_tm), Modifier.padding(start = 2.dp, top = 3.dp), fontFamily = CodeFont,
            fontWeight = FontWeight.Bold, fontSize = 10.sp, color = DocColors.Lime)
    }
}

@Composable
fun LabeledIcon(label: Int, glyph: Glyph, action: () -> Unit) {
    val description = stringResource(label)
    IconButton(onClick = action, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        Mark(glyph, DocColors.Text)
    }
}

@Composable
private fun Hero(displayName: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (displayName.isBlank()) stringResource(R.string.greeting) else stringResource(R.string.name_greeting, displayName),
            Modifier.tornPaper(DocColors.Pink, jagged = true).padding(horizontal = 10.dp, vertical = 4.dp),
            fontFamily = HeadlineFont, fontWeight = FontWeight.Bold, color = DocColors.Background,
        )
        Text(stringResource(R.string.hero_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall, color = DocColors.Text)
        Text(stringResource(R.string.hero_offline),
            Modifier.tornPaper(DocColors.Lime, jagged = false).padding(horizontal = 10.dp, vertical = 4.dp),
            fontFamily = HeadlineFont, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = DocColors.Background)
    }
    Box(Modifier.fillMaxWidth().height(27.dp)) {
        Canvas(Modifier.align(Alignment.CenterEnd).size(64.dp, 27.dp)) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * .95f, h * .18f)
                cubicTo(w * .77f, h * .82f, w * .48f, h * .87f, w * .13f, h * .68f)
                moveTo(w * .30f, h * .45f)
                quadraticTo(w * .19f, h * .55f, w * .13f, h * .68f)
                lineTo(w * .28f, h * .95f)
            }
            drawPath(path, DocColors.Lime.copy(alpha = .78f), style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

private fun Modifier.tornPaper(color: Color, jagged: Boolean) = drawBehind {
    val w = size.width
    val h = size.height
    val unit = minOf(3.dp.toPx(), w / 12, h / 8)
    val paper = Path().apply {
        moveTo(unit, unit)
        lineTo(w * .32f, unit * .35f)
        lineTo(w - unit, 0f)
        lineTo(w - unit * .4f, h * .37f)
        lineTo(w - unit * 1.1f, h * .53f)
        lineTo(w, h - unit)
        lineTo(w * .65f, h - unit * .45f)
        if (jagged) {
            lineTo(w * .47f, h - unit * 1.25f)
            lineTo(w * .41f, h)
            lineTo(w * .22f, h - unit * .5f)
        }
        lineTo(unit, h - unit * .6f)
        lineTo(0f, h * .44f)
        close()
    }
    drawPath(paper, color)
    for (i in 1..18) {
        val x = w * ((i * 37) % 99) / 100
        val y = h * ((i * 21) % 81 + 9) / 100
        drawCircle(Color.Black.copy(alpha = .15f), .45.dp.toPx(), Offset(x, y))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrivacyStrip() {
    FlowRow(
        Modifier.fillMaxWidth().tornPaper(Color(0xFFE7E1D8), jagged = true).padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for ((label, glyph) in listOf(R.string.privacy_first to Glyph.SHIELD, R.string.offline to Glyph.BOLT)) {
            Row(Modifier.padding(horizontal = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Mark(glyph, DocColors.Background, Modifier.size(15.dp))
                Text(stringResource(label), color = DocColors.Background, fontFamily = CodeFont, fontSize = 11.sp)
            }
        }
    }
}
