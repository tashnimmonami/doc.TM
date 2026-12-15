package org.doctm.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.doctm.R

object DocColors {
    val Background = Color(0xFF0D0D11)
    val Surface = Color(0xFF18181F)
    val Elevated = Color(0xFF22222A)
    val Text = Color(0xFFF5F5F7)
    val Muted = Color(0xFFB3B3BF)
    val Pink = Color(0xFFF53CA0)
    val Lime = Color(0xFFD4F83D)
    val Violet = Color(0xFFA477F5)
    val Orange = Color(0xFFFF873E)
    val Blue = Color(0xFF659BFF)
    val Yellow = Color(0xFFFFE34F)
}

object DocStyle {
    val gutter = 20.dp
    val gap = 12.dp
    val radius = 16.dp
    const val pressDuration = 140
}

@OptIn(ExperimentalTextApi::class)
private fun variableFont(resource: Int, weight: Int) = Font(
    resource, weight = FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight))
)

val HeadlineFont = FontFamily(variableFont(R.font.space_grotesk, 500), variableFont(R.font.space_grotesk, 700))
val BodyFont = FontFamily(variableFont(R.font.manrope, 400), variableFont(R.font.manrope, 700))
val CodeFont = FontFamily(Font(R.font.jetbrains_mono))

@Composable
fun DocTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = DocColors.Lime, onPrimary = DocColors.Background, secondary = DocColors.Pink,
            background = DocColors.Background, surface = DocColors.Surface, surfaceVariant = DocColors.Elevated,
            onBackground = DocColors.Text, onSurface = DocColors.Text, onSurfaceVariant = DocColors.Muted,
            outline = Color(0xFF777783), error = Color(0xFFFFA4AF),
        ),
        typography = Typography(
            displaySmall = TextStyle(fontFamily = HeadlineFont, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
            headlineMedium = TextStyle(fontFamily = HeadlineFont, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
            titleLarge = TextStyle(fontFamily = HeadlineFont, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold),
            titleMedium = TextStyle(fontFamily = HeadlineFont, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
            bodyLarge = TextStyle(fontFamily = BodyFont, fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontFamily = BodyFont, fontSize = 14.sp, lineHeight = 21.sp),
            bodySmall = TextStyle(fontFamily = BodyFont, fontSize = 12.sp, lineHeight = 17.sp),
            labelLarge = TextStyle(fontFamily = BodyFont, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
        ),
        content = content,
    )
}

val Category.accent: Color get() = when (this) {
    Category.SCAN, Category.COMPRESS -> DocColors.Pink
    Category.RESIZE -> DocColors.Lime
    Category.CONVERT -> DocColors.Violet
    Category.MERGE -> DocColors.Orange
    Category.MORE -> DocColors.Blue
}

enum class Glyph {
    SEARCH, SETTINGS, BACK, SHIELD, BOLT, CODE, SCAN, RESIZE, CONVERT, MERGE, COMPRESS, MORE,
}

@Composable
fun Mark(glyph: Glyph, tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier) {
        fun point(x: Float, y: Float) = Offset(size.width * x / 24, size.height * y / 24)
        fun lines(vararg coords: Float) {
            val path = Path()
            for (i in coords.indices step 2) {
                val point = point(coords[i], coords[i + 1])
                if (i == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
            }
            drawPath(path, tint, style = Stroke(1.65.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        fun ring(x: Float, y: Float, radius: Float) =
            drawCircle(tint, size.minDimension * radius / 24, point(x, y), style = Stroke(1.65.dp.toPx()))
        when (glyph) {
            Glyph.SEARCH -> { ring(10f, 10f, 5.8f); lines(14.5f, 14.5f, 20f, 20f) }
            Glyph.SETTINGS -> {
                lines(10f, 3f, 14f, 3f, 15f, 6f, 18f, 6f, 20f, 9f, 19f, 12f, 20f, 15f, 18f, 18f,
                    15f, 18f, 14f, 21f, 10f, 21f, 9f, 18f, 6f, 18f, 4f, 15f, 5f, 12f, 4f, 9f, 6f, 6f, 9f, 6f, 10f, 3f)
                ring(12f, 12f, 3f)
            }
            Glyph.BACK -> { lines(11f, 5f, 4f, 12f, 11f, 19f); lines(4f, 12f, 21f, 12f) }
            Glyph.SHIELD -> { lines(12f, 3f, 20f, 6f, 19f, 15f, 12f, 21f, 5f, 15f, 4f, 6f, 12f, 3f); lines(8f, 12f, 11f, 15f, 16f, 9f) }
            Glyph.BOLT -> lines(13f, 2f, 5f, 13f, 11f, 13f, 10f, 22f, 19f, 10f, 13f, 10f, 13f, 2f)
            Glyph.CODE -> { lines(8f, 7f, 3f, 12f, 8f, 17f); lines(16f, 7f, 21f, 12f, 16f, 17f); lines(14f, 5f, 10f, 19f) }
            Glyph.SCAN -> {
                lines(4f, 9f, 4f, 4f, 9f, 4f); lines(15f, 4f, 20f, 4f, 20f, 9f)
                lines(20f, 15f, 20f, 20f, 15f, 20f); lines(9f, 20f, 4f, 20f, 4f, 15f)
                lines(7f, 12f, 17f, 12f)
            }
            Glyph.RESIZE -> {
                lines(4f, 9f, 4f, 4f, 9f, 4f); lines(4f, 4f, 10f, 10f)
                lines(15f, 20f, 20f, 20f, 20f, 15f); lines(20f, 20f, 14f, 14f)
                lines(15f, 4f, 20f, 4f, 20f, 9f); lines(4f, 15f, 4f, 20f, 9f, 20f)
            }
            Glyph.CONVERT -> {
                lines(3f, 8f, 21f, 8f, 17f, 4f); lines(21f, 16f, 3f, 16f, 7f, 20f)
            }
            Glyph.MERGE -> {
                lines(5f, 4f, 5f, 9f, 12f, 15f, 12f, 21f); lines(19f, 4f, 19f, 9f, 12f, 15f)
            }
            Glyph.COMPRESS -> {
                lines(4f, 4f, 9f, 9f, 9f, 5f); lines(5f, 9f, 9f, 9f)
                lines(20f, 20f, 15f, 15f, 15f, 19f); lines(19f, 15f, 15f, 15f)
            }
            Glyph.MORE -> for (x in listOf(5f, 12f, 19f)) drawCircle(tint, 1.5.dp.toPx(), point(x, 12f))
        }
    }
}

@Composable
fun GlassToolFolder(category: Category, haptics: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = category.accent
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .975f else 1f, tween(DocStyle.pressDuration), label = "folderPress")
    val feedback = LocalHapticFeedback.current
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                if (haptics) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val width = size.width
            val height = size.height
            val corner = 13.dp.toPx()
            fun silhouette(top: Float, tab: Boolean): Path = Path().apply {
                moveTo(1f, top + corner)
                quadraticTo(1f, top, corner, top)
                if (tab) {
                    lineTo(width * .31f, top)
                    cubicTo(width * .37f, top, width * .37f, top + 12.dp.toPx(), width * .44f, top + 12.dp.toPx())
                }
                val edge = if (tab) top + 12.dp.toPx() else top
                lineTo(width - corner, edge)
                quadraticTo(width - 1, edge, width - 1, edge + corner)
                lineTo(width - 1, height - corner)
                quadraticTo(width - 1, height - 1, width - corner, height - 1)
                lineTo(corner, height - 1)
                quadraticTo(1f, height - 1, 1f, height - corner)
                close()
            }

            val rear = silhouette(37.dp.toPx(), true)
            drawPath(rear, Brush.linearGradient(listOf(DocColors.Elevated, accent.copy(alpha = .43f))))
            drawPath(rear, accent.copy(alpha = .65f), style = Stroke(1.dp.toPx()))

            val paperWidth = minOf(width * .47f, 104.dp.toPx())
            val paperHeight = 56.dp.toPx()
            val paperStart = width * .92f - paperWidth
            val palette = listOf(accent.copy(alpha = .66f), Color(0xFFE5DDE3))
            for ((index, paperColor) in palette.withIndex()) {
                val left = paperStart + index * 6.dp.toPx()
                val top = (9 + index * 8).dp.toPx()
                val paper = Offset(left, top)
                val angle = if (index == 0) -15f + category.ordinal * 3 else 10f - category.ordinal * 2
                rotate(angle, paper + Offset(paperWidth / 2, paperHeight / 2)) {
                    drawRoundRect(Color.Black.copy(alpha = .35f), paper + Offset(0f, 3.dp.toPx()), Size(paperWidth, paperHeight), CornerRadius(5.dp.toPx()))
                    drawRoundRect(paperColor, paper, Size(paperWidth, paperHeight), CornerRadius(5.dp.toPx()))
                    for (line in 0..2) {
                        val y = top + (11 + line * 6).dp.toPx()
                        drawLine(DocColors.Background.copy(alpha = .28f), Offset(left + 10.dp.toPx(), y),
                            Offset(left + paperWidth * if (line == 0) .55f else .76f, y), .8.dp.toPx())
                    }
                }
            }

            val frontTop = 60.dp.toPx()
            val front = silhouette(frontTop, false)
            drawPath(front, Brush.linearGradient(
                listOf(accent.copy(alpha = .45f), Color(0xFF292333).copy(alpha = .91f), Color(0xFF17151E).copy(alpha = .97f)),
                start = Offset(width, frontTop), end = Offset(width * .38f, height),
            ))
            drawPath(front, Brush.linearGradient(listOf(accent.copy(alpha = .78f), accent.copy(alpha = .19f))),
                style = Stroke(1.dp.toPx()))
            drawLine(Color.White.copy(alpha = .26f), Offset(corner, frontTop + 1), Offset(width * .59f, frontTop + 1), .8.dp.toPx())
        }
        Column(
            Modifier.fillMaxWidth().heightIn(min = 163.dp).padding(start = 13.dp, end = 13.dp, top = 70.dp, bottom = 13.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Mark(Glyph.valueOf(category.name), accent, Modifier.size(17.dp))
                Text(stringResource(category.title), style = MaterialTheme.typography.titleMedium, color = DocColors.Text)
            }
            Text(stringResource(category.description), color = DocColors.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}
