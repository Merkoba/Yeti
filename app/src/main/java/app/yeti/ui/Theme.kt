package app.yeti.ui

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.yeti.R
import app.yeti.data.Face
import app.yeti.data.Settings
import app.yeti.data.Shade

@Immutable
data class Palette(val ground: Color, val surface: Color, val raised: Color, val line: Color, val ink: Color, val soft: Color, val faint: Color) {
    /** Orange is for what's hot and what you can act on. */
    val glow = Color(0xFFFF7F3A)
    /** Violet is for what's new to you, and for other people's words. */
    val violet = Color(0xFFAB92F5)
}

private val dusk = Palette(Color(0xFF22262E), Color(0xFF2A2F38), Color(0xFF353B46), Color(0xFF3A414D), Color(0xFFE2E0DA), Color(0xFFABB1BC), Color(0xFF8E95A1))
private val night = Palette(Color(0xFF14171C), Color(0xFF1C2027), Color(0xFF272C35), Color(0xFF2A303A), Color(0xFFE0DED8), Color(0xFF9DA4B0), Color(0xFF7D8592))
private val black = Palette(Color(0xFF000000), Color(0xFF111317), Color(0xFF1D2026), Color(0xFF22262D), Color(0xFFD6D4CE), Color(0xFF959CA8), Color(0xFF767D8A))

fun paletteOf(shade: Shade) = when (shade) { Shade.Dusk -> dusk; Shade.Night -> night; Shade.Black -> black }

val LocalPalette = staticCompositionLocalOf { night }
val LocalSettings = staticCompositionLocalOf { Settings() }

@OptIn(ExperimentalTextApi::class)
private fun family(upright: Int, italic: Int?) = FontFamily(
    listOf(400, 500, 600, 700).flatMap { w ->
        val v = FontVariation.Settings(FontVariation.weight(w))
        listOfNotNull(
            Font(upright, FontWeight(w), FontStyle.Normal, variationSettings = v),
            italic?.let { Font(it, FontWeight(w), FontStyle.Italic, variationSettings = v) },
        )
    },
)

private val literata = family(R.font.literata, R.font.literata_italic)
private val figtree = family(R.font.figtree, R.font.figtree_italic)
private val hyperlegible = family(R.font.hyperlegible, R.font.hyperlegible_italic)
val mono = family(R.font.jetbrains_mono, null)

fun fontOf(face: Face): FontFamily = when (face) {
    Face.Literata -> literata; Face.Figtree -> figtree; Face.Hyperlegible -> hyperlegible; Face.System -> FontFamily.Default
}

/** Interface text. */
fun ui(size: Int, weight: Int = 400, color: Color = Color.Unspecified) =
    TextStyle(fontFamily = figtree, fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = FontWeight(weight), color = color)

/** The reading font here: the one for titles and comments, except inside [ArticleType]. */
val LocalFace = compositionLocalOf { Face.Figtree }

@Composable
fun ArticleType(content: @Composable () -> Unit) = CompositionLocalProvider(LocalFace provides LocalSettings.current.face, content = content)

/** Reading text, following the reader's own settings. [scale] is relative to body size. */
@Composable
fun reading(scale: Float = 1f, weight: Int = 400, color: Color = LocalPalette.current.ink, leading: Float? = null): TextStyle {
    val s = LocalSettings.current
    return TextStyle(
        fontFamily = fontOf(LocalFace.current), fontSize = (s.size * scale).sp, lineHeight = (leading ?: s.leading).em,
        fontWeight = FontWeight(weight), color = color,
    )
}

@Composable
fun YetiTheme(settings: Settings, content: @Composable () -> Unit) {
    val p = paletteOf(settings.shade)
    val colors = darkColorScheme(
        primary = p.glow, onPrimary = Color(0xFF1A0D05), secondary = p.violet, background = p.ground, onBackground = p.ink,
        surface = p.ground, onSurface = p.ink, surfaceVariant = p.raised, onSurfaceVariant = p.soft,
        surfaceContainerLow = p.surface, surfaceContainer = p.surface, surfaceContainerHigh = p.raised, surfaceContainerHighest = p.raised,
        outline = p.line, outlineVariant = p.line,
    )
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(
            LocalPalette provides p,
            LocalSettings provides settings,
            LocalFace provides settings.talkFace,
            LocalTextSelectionColors provides TextSelectionColors(p.glow, p.glow.copy(alpha = .35f)),
            content = content,
        )
    }
}

object Icons {
    private fun icon(vararg paths: String, width: Float = 1.7f): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            paths.forEach {
                addPath(PathParser().parsePathString(it).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            }
        }.build()

    val stories = icon("M4 5h16M4 10h16M4 15h10M4 20h7")
    val search = icon("M11 3a8 8 0 1 0 0 16a8 8 0 1 0 0-16", "M21 21l-4.3-4.3")
    val save = icon("M19 21l-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z")
    val saved = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(PathParser().parsePathString("M19 21l-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z").toNodes(), fill = SolidColor(Color.White)).build()
    val settings = icon("M21 5h-7M10 5H3M21 12h-9M8 12H3M21 19h-5M12 19H3M14 3v4M8 10v4M16 17v4")
    val back = icon("M12 19l-7-7 7-7M19 12H5")
    val web = icon("M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20", "M12 2a14.5 14.5 0 0 0 0 20a14.5 14.5 0 0 0 0-20M2 12h20")
    val book = icon("M12 7v14M3 18a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h5a4 4 0 0 1 4 4a4 4 0 0 1 4-4h5a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-6a3 3 0 0 0-3 3a3 3 0 0 0-3-3z")
    val up = icon("M18 15l-6-6-6 6")
    val down = icon("M6 9l6 6 6-6")
    val left = icon("M15 18l-6-6 6-6")
    val right = icon("M9 18l6-6-6-6")
    val fold = icon("M7 4l5 5 5-5M7 20l5-5 5 5")
    val vote = icon("M12 19V5M5 12l7-7 7 7")
    val reply = icon("M9 17l-5-5 5-5M20 18v-2a4 4 0 0 0-4-4H4")
    val talk = icon("M7.9 20A9 9 0 1 0 4 16.1L2 22z")
    val download = icon("M12 15V3M7 10l5 5 5-5M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4")
    val share = icon("M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8M16 6l-4-4-4 4M12 2v13")
    val close = icon("M18 6L6 18M6 6l12 12")
    val more = icon("M12 5h.01M12 12h.01M12 19h.01", width = 2.6f)
    val skim = icon("M4 6h16M4 12h16M4 18h16")
    val unskim = icon("M4 5h16M8 10h12M8 14h12M4 19h16")
    val hide = icon("M10.7 5.1A10.700 10.700 0 0 1 21.900 11.700a1 1 0 0 1 0 .7a10.700 10.700 0 0 1-1.400 2.500M14.100 14.200a3 3 0 0 1-4.200-4.200M17.500 17.500a10.700 10.700 0 0 1-15.400-5.200a1 1 0 0 1 0-.7a10.700 10.700 0 0 1 4.400-5.100M2 2l20 20")
    val external = icon("M15 3h6v6M10 14L21 3M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6")
    val copy = icon("M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z", "M4 16a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2")
    val pen = icon("M12 20h9M16.500 3.500a2.100 2.100 0 0 1 3 3L7 19l-4 1 1-4z")
    val person = icon("M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2M12 3a4 4 0 1 0 0 8a4 4 0 1 0 0-8")
    val refresh = icon("M3 12a9 9 0 0 1 15-6.700L21 8M21 3v5h-5M21 12a9 9 0 0 1-15 6.700L3 16M3 21v-5h5")
    val quote = icon("M5 5v14M10 8h10M10 12h10M10 16h6")
}
