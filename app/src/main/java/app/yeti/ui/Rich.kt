package app.yeti.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.yeti.data.Block
import coil3.compose.AsyncImage
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Turns inline HTML into styled text. Whitespace collapses the way a browser would. */
fun annotate(html: String, link: Color, codeBack: Color, onLink: (String) -> Unit): AnnotatedString {
    // Plain runs are the common case and need no parsing.
    if ('<' !in html && '&' !in html) return AnnotatedString(html.replace(Regex("\\s+"), " ").trim())
    return buildAnnotatedString {
        var space = true
        fun walk(n: Node) {
            if (n is TextNode) {
                val t = n.wholeText.replace(Regex("[ \\t\\n\\r]+"), " ")
                val s = if (space) t.trimStart(' ') else t
                if (s.isNotEmpty()) { append(s); space = s.endsWith(' ') }
                return
            }
            if (n !is Element) return
            fun kids() = n.childNodes().forEach(::walk)
            when (n.normalName()) {
                "br" -> { append('\n'); space = true }
                "i", "em", "cite", "var" -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { kids() }
                "b", "strong" -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { kids() }
                "code", "kbd", "samp", "tt" -> withStyle(SpanStyle(fontFamily = mono, fontSize = .86.em, background = codeBack)) { kids() }
                "sup" -> withStyle(SpanStyle(fontSize = .7.em, baselineShift = BaselineShift.Superscript)) { kids() }
                "sub" -> withStyle(SpanStyle(fontSize = .7.em, baselineShift = BaselineShift.Subscript)) { kids() }
                "del", "s", "strike" -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { kids() }
                "a" -> {
                    val url = n.absUrl("href").ifEmpty { n.attr("href") }
                    if (url.startsWith("http")) {
                        withLink(LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(color = link))) { onLink(url) }) { kids() }
                    } else kids()
                }
                else -> kids()
            }
        }
        Jsoup.parseBodyFragment(html, "https://news.ycombinator.com/").body().childNodes().forEach(::walk)
    }
}

val LocalLinks = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
fun rich(html: String): AnnotatedString {
    val p = LocalPalette.current
    val open = LocalLinks.current
    return remember(html, p, open) { annotate(html, p.glow, p.raised, open) }
}

/** One block of article or comment text. [scale] shrinks comments slightly against article text. */
@Composable
fun BlockView(block: Block, scale: Float = 1f, onImage: (String) -> Unit = {}) {
    val p = LocalPalette.current
    val body = reading(scale).copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph)
    when (block) {
        is Block.Para -> Text(rich(block.html), style = body)
        is Block.Heading -> Text(
            rich(block.html), Modifier.padding(top = 14.dp),
            style = reading(scale * when (block.level) { 1 -> 1.42f; 2 -> 1.3f; 3 -> 1.15f; else -> 1.04f }, 600, leading = 1.28f),
        )
        is Block.Quote -> Text(
            rich(block.html),
            Modifier.drawBehind {
                drawLine(p.violet.copy(alpha = .6f), Offset(1.dp.toPx(), 4.dp.toPx()), Offset(1.dp.toPx(), size.height - 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }.padding(start = 16.dp),
            style = body.copy(color = p.soft, fontStyle = FontStyle.Italic),
        )
        is Block.Item -> Row(Modifier.padding(start = (block.depth * 18).dp)) {
            DisableSelection { Text(block.marker, Modifier.widthIn(min = 22.dp).padding(end = 6.dp), style = body.copy(color = p.faint)) }
            Text(rich(block.html), style = body)
        }
        is Block.Code -> Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.surface).horizontalScroll(rememberScrollState()).padding(14.dp),
        ) {
            val size = LocalSettings.current.size * scale * .78f
            Text(block.text, style = TextStyle(fontFamily = mono, fontSize = size.sp, lineHeight = 1.5.em, color = p.ink), softWrap = false)
        }
        is Block.Image -> if (LocalSettings.current.images) Column {
            AsyncImage(
                block.url, block.caption.ifEmpty { "Picture" }, contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).background(p.surface).clickable { onImage(block.url) },
            )
            if (block.caption.isNotEmpty()) Text(block.caption, Modifier.padding(top = 8.dp), style = ui(13, color = p.faint))
        }
        Block.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(p.line))
    }
}
