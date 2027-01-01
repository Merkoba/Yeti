package app.yeti.ui

import android.provider.Settings.Global
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Terminal type, for asides, waiting and prompts. Anything you actually read uses [meta] or [reading]. */
fun term(size: Int, color: androidx.compose.ui.graphics.Color, weight: Int = 400) =
    TextStyle(fontFamily = mono, fontSize = size.sp, lineHeight = 1.4.em, color = color, fontWeight = FontWeight(weight))

/** Small details such as sites, names, times and counts. Digits share one width so that columns line up. */
fun meta(size: Int, color: androidx.compose.ui.graphics.Color, weight: Int = 400) =
    ui(size, weight, color).copy(fontFeatureSettings = "tnum")

/** Honours the system's "remove animations" setting. */
@Composable
fun motionAllowed(): Boolean {
    val context = LocalContext.current
    return remember { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
}

/** Text that resolves out of noise, left to right, once, whenever it changes. */
@Composable
fun Decode(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val glyphs = "01<>/\\|=+*#%{}[]:;"
    val animate = motionAllowed()
    var shown by remember { mutableStateOf(text) }
    LaunchedEffect(text) {
        if (animate) for (step in 0..11) {
            val solid = text.length * step / 12
            shown = buildString {
                text.forEachIndexed { i, c -> append(if (i < solid || c == ' ') c else glyphs[Random.nextInt(glyphs.length)]) }
            }
            delay(28)
        }
        shown = text
    }
    Text(shown, modifier.clearAndSetSemantics { contentDescription = text }, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The waiting state: a prompt and a block cursor. */
@Composable
fun Loading(what: String = "loading", modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var on by remember { mutableStateOf(true) }
    if (motionAllowed()) LaunchedEffect(Unit) { while (true) { delay(480); on = !on } }
    Row(modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp).clearAndSetSemantics { contentDescription = "Loading" }) {
        Text("> ", style = term(14, p.glow))
        Text(what, style = term(14, p.soft))
        Text(if (on) "█" else " ", style = term(14, p.glow))
    }
}

@Composable
fun EndMark(modifier: Modifier = Modifier) {
    Text("// EOF", modifier.padding(22.dp).clearAndSetSemantics { }, style = term(12, LocalPalette.current.faint))
}
