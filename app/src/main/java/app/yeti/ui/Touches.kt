package app.yeti.ui

import android.provider.Settings.Global
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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

/** The waiting state: the yeti, having a snack. [small] is for the end of a list. */
@Composable
fun Loading(what: String = "loading", modifier: Modifier = Modifier, small: Boolean = false) {
    val p = LocalPalette.current
    val time = remember { mutableFloatStateOf(0f) }
    val shown = remember { Animatable(0f) }

    if (motionAllowed()) LaunchedEffect(Unit) {
        val start = withInfiniteAnimationFrameMillis { it }
        while (true) withInfiniteAnimationFrameMillis { time.floatValue = (it - start).toFloat() }
    }

    // Most things arrive sooner than this, and a yeti who flashes by is just alarming.
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(220, delayMillis = 180)) }

    Column(
        modifier.fillMaxWidth().padding(vertical = if (small) 14.dp else 64.dp).graphicsLayer { alpha = shown.value }.clearAndSetSemantics { contentDescription = "Loading" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HungryYeti({ time.floatValue }, Modifier.fillMaxWidth().height(if (small) 56.dp else 150.dp))
        if (!small) Text(what, Modifier.padding(top = 16.dp), style = term(13, p.faint))
    }
}

@Composable
fun EndMark(modifier: Modifier = Modifier) {
    Text("// EOF", modifier.padding(22.dp).clearAndSetSemantics { }, style = term(12, LocalPalette.current.faint))
}
