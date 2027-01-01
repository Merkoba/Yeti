package app.yeti.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

enum class Mood { Awake, Asleep }

/** The yeti. Drawn on a 200 x 200 grid; the launcher icon uses the same shapes. */
private object Shapes {
    private fun path(d: String) = PathParser().parsePathString(d).toPath()
    val fur = path(
        "M100,30 Q100.6,25.7 108.2,25.3 Q109.6,28.4 111,31.5 Q111.6,26.9 120.4,26.4 Q121.2,29.7 122,33 Q124.8,28 134.6,30 Q133.3,34.2 132,3" +
        "8.5 Q134.1,34.6 143.5,40 Q142.7,42 142,44 Q145.7,41.3 153.8,49.4 Q151.2,51.2 148.5,53 Q152.4,50.2 160.7,58.4 Q157.8,60.2 155,62 Q1" +
        "58.5,61.1 164,70.3 Q161,71.6 158,73 Q162.4,71.8 168.7,81.7 Q164.8,82.8 161,84 Q165.9,83.5 171.1,93.2 Q166.6,93.6 162,94 Q167.3,93." +
        "5 173,103.5 Q168,103.8 163,104 Q166,102.5 172.2,110.1 Q169.8,111.5 167.5,113 Q171,111.2 177.7,119.2 Q174.8,120.6 172,122 Q174.9,12" +
        "0.4 182.1,129.2 Q180.1,131.1 178,133 Q182.7,130.4 191.4,140.4 Q187.7,142.2 184,144 Q188.9,142.7 195.9,154.1 Q191.7,155.6 187.5,157" +
        " Q190.6,156.2 196.2,166.4 Q193.6,168.2 191,170 Q196.9,169.4 203,179.9 Q197.5,179.9 192,180 Q197.8,179.4 203.9,189.8 Q198.4,189.9 1" +
        "93,190 Q197.9,189.5 203.3,199.3 Q198.6,199.6 194,200 L182.9,200 L171.9,200 L160.8,200 L149.8,200 L138.7,200 L127.6,200 L116.6,200 " +
        "L105.5,200 L94.5,200 L83.4,200 L72.4,200 L61.3,200 L50.2,200 L39.2,200 L28.1,200 L17.1,200 L6,200 Q1.2,199.5 -3.1,199.2 Q2.2,189.5" +
        " 7,190 Q3.5,189.6 0.3,188.4 Q4.5,179.6 8,180 Q4.9,179.7 2.1,178.2 Q5.9,169.7 9,170 Q4.6,168.8 1.4,166.9 Q8.1,155.8 12.5,157 Q9.4,1" +
        "56.2 7.2,153.4 Q12.9,143.2 16,144 Q12.8,142.3 11.4,140.2 Q18.8,131.3 22,133 Q18.7,131.2 17.2,129.2 Q24.7,120.2 28,122 Q25.2,120.6 " +
        "23.6,119.1 Q29.7,111.6 32.5,113 Q28.6,111 26.1,110.2 Q33.1,102 37,104 Q32.7,103.6 28.8,102.9 Q33.7,93.6 38,94 Q32.5,93.5 27.8,93.6" +
        " Q33.5,83.5 39,84 Q34.6,82.8 31.3,81.7 Q37.6,71.8 42,73 Q37.3,71.7 33.7,70.8 Q40.3,60.7 45,62 Q41.3,59.4 39.7,58.4 Q47.8,50.4 51.5" +
        ",53 Q47.5,50.1 45.5,49.4 Q54,41.1 58,44 Q55.9,40.2 56.6,40 Q65.9,34.7 68,38.5 Q66.1,35.1 67,32.1 Q76.1,29.6 78,33 Q77.2,27.1 79.2," +
        "24.8 Q88.2,25.6 89,31.5 Q88.2,25.6 90.2,23.3 Q99.2,24.1 100,30 Z",
    )
    val face = path(
        "M62,82 C60,68 74,62 86,68 C92,71 96,75 100,75 C104,75 108,71 114,68 C126,62 140,68 138,82 C144,98 142,118 130,130 C122,138 112,141" +
        " 100,141 C88,141 78,138 70,130 C58,118 56,98 62,82 Z",
    )
    val brow = path(
        "M56,76 L60,66 L70,60 L100,56 L130,60 L140,66 L144,76 L136,72 L133,80 L125,71 L120,78 L112,70 L106,80 L100,71 L95,82 L88,70 L81,77 " +
        "L76,70 L68,80 L64,71 Z",
    )
    val mouth = path(
        "M72,112 C82,119 118,120 131,108 C131,124 118,134 101,134 C85,134 74,126 72,112 Z",
    )
    val teeth = path(
        "M78,115.500 L82,125 L87,117.300 Z M90,117.700 L93,122.500 L96.500,118 Z M112,117.500 L117,128.500 L122.500,114.500 Z M101,118 L104" +
        ",121.500 L107.500,117.900 Z M88,132 L91.500,126.500 L95,133.700 Z M104,134 L107,128.500 L111,133 Z",
    )
    val tongue = path(
        "M94,133.500 C97,127.500 108,127.500 112,132 C108,134 99,134.500 94,133.500 Z",
    )
    val strands = path(
        "M46,150 L50,164 L55,153 M78,166 L83,182 L88,168 M118,160 L122,175 L128,162 M150,156 L153,170 L159,158 M98,184 L102,196 L107,185 M6" +
        "2,190 L65,199 L70,190 M136,186 L139,197 L144,187",
    )
    val horns = path("M52,58 C36,54 24,40 25,16 C32,30 44,38 62,42 Z M148,58 C166,56 180,44 184,24 C174,34 160,38 140,42 Z")
    val ridges = path("M33,44 L40,36 M42,51 L49,40 M170,47 L163,38 M160,52 L154,41")
    val lids = path("M72,97 Q82,103 92,97 M110,96 Q118,101 126,96")
    val snooze = path("M86,118 Q100,125 114,118")
    val fang = path("M106,120.5 L109.5,128 L113,118.5 Z")
}

private val snow = Color(0xFFEFECE4)
private val glow = Color(0xFFFF7F3A)
private val dark = Color(0xFF14171C)

/** What he's up to. [mouth] goes from 0, shut, to 1, wide open. [look] moves his pupils. */
private class Pose(val asleep: Boolean = false, val blink: Boolean = false, val mouth: Float = 1f, val look: Offset = Offset.Zero)

private fun DrawScope.yeti(pose: Pose) {
    val line = Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    with(Shapes) {
        drawPath(horns, Color(0xFF8B93A1)); drawPath(ridges, Color(0xFF5E6674), style = line)
        drawPath(fur, snow); drawPath(strands, Color(0xFFC3C4C4), style = line)
        drawPath(face, Color(0xFF2B323E))

        if (pose.asleep || pose.blink) drawPath(lids, glow, style = Stroke(3.5f, cap = StrokeCap.Round))
        else {
            drawCircle(glow, 13f, Offset(82f, 94f)); drawCircle(glow, 9f, Offset(118f, 95f))
            drawCircle(dark, 4.5f, Offset(84f, 95f) + pose.look); drawCircle(dark, 2.8f, Offset(117f, 96f) + pose.look * .6f)
            drawCircle(Color(0xFFFFE3D1), 2.6f, Offset(79f, 90f)); drawCircle(Color(0xFFFFE3D1), 1.8f, Offset(115f, 92f))
        }

        if (pose.asleep) {
            drawPath(snooze, dark, style = Stroke(3f, cap = StrokeCap.Round)); drawPath(fang, snow)
        } else scale(1f, .16f + .84f * pose.mouth, Offset(100f, 114f)) {
            drawPath(mouth, Color(0xFF0E1014)); drawPath(tongue, Color(0xFF8E6FE8)); drawPath(teeth, snow)
        }

        drawPath(brow, snow)
    }
}

/** Poke him and he wakes up, or drops off again. */
@Composable
fun Mascot(mood: Mood, modifier: Modifier = Modifier) {
    var now by remember(mood) { mutableStateOf(mood) }
    val hop = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Canvas(
        modifier.semantics { contentDescription = if (now == Mood.Awake) "The yeti, awake" else "The yeti, asleep" }
            .clickable(remember { MutableInteractionSource() }, null) {
                now = if (now == Mood.Awake) Mood.Asleep else Mood.Awake
                scope.launch { hop.animateTo(1f, tween(90)); hop.animateTo(0f, tween(220)) }
            },
    ) {
        val s = size.minDimension / 200f
        scale(s * (1 + .02f * hop.value), s * (1 + .06f * hop.value), Offset(0f, size.height)) {
            // Scaling is anchored at the bottom left, so shift the grid to sit on that corner.
            drawContext.transform.translate((size.width / s - 200f) / 2, size.height - 200f)
            yeti(Pose(asleep = now == Mood.Asleep))
        }
    }
}

private const val BITE_MS = 1150f
private val snacks = listOf("{", ";", "</>", "&&", "#", "()", "*", "=>")

/** He waits by eating the thread, one bit of code at a time. [time] is in milliseconds and only read while drawing. */
@Composable
fun HungryYeti(time: () -> Float, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val food = remember(p, measurer) { snacks.mapIndexed { i, t -> measurer.measure(t, term(26, if (i % 2 == 0) p.glow else p.violet, 700)) } }

    Canvas(modifier) {
        val bite = (time() / BITE_MS).toInt()
        val u = time() / BITE_MS - bite
        val side = if (bite % 2 == 0) -1f else 1f
        val flight = (u / .5f).coerceAtMost(1f)
        val lips = Offset(101f, 122f)
        val snack = Offset(lips.x + side * 150f * (1 - flight), lips.y - 95f * 4 * flight * (1 - flight) * .8f + 30f * (1 - flight))

        val mouth = when {
            u < .2f -> 0f
            u < .4f -> 1.2f * (u - .2f) / .2f
            u < .5f -> 1.2f
            u < .55f -> 1.2f * (1f - (u - .5f) / .05f)
            else -> .38f * abs(sin((u - .55f) / .45f * 3 * PI.toFloat())) // Three chews.
        }

        val gulp = if (u in .5f.. .7f) sin((u - .5f) / .2f * PI.toFloat()) else 0f
        val look = if (u < .5f) (snack - Offset(100f, 95f)).let { it / it.getDistance().coerceAtLeast(1f) * 5f } else Offset(0f, 2f * mouth)
        val s = size.height / 232f

        withTransform({ translate(size.width / 2 - 100f * s, size.height - 200f * s); scale(s, s, Offset.Zero) }) {
            scale(1 + .035f * gulp, 1 - .05f * gulp, Offset(100f, 200f)) { yeti(Pose(blink = bite % 3 == 2 && u in .72f.. .84f, mouth = mouth, look = look)) }

            if (u < .5f) {
                val text = food[bite % food.size]
                val size = 66f / text.size.height * (if (flight > .8f) 1 - (flight - .8f) * 3.2f else 1f)

                withTransform({ translate(snack.x, snack.y); rotate(side * 200f * (1 - flight), Offset.Zero); scale(size, size, Offset.Zero) }) {
                    val at = Offset(-text.size.width / 2f, -text.size.height / 2f)
                    val fade = (u / .08f).coerceAtMost(1f)

                    // The outline keeps it readable against his fur.
                    drawText(text, dark, at, fade, drawStyle = Stroke(7f / size, join = StrokeJoin.Round))
                    drawText(text, topLeft = at, alpha = fade, drawStyle = Fill)
                }
            }
        }
    }
}
