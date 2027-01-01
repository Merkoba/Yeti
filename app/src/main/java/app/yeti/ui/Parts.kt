package app.yeti.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import android.os.SystemClock
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yeti.data.now
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun ago(time: Long, at: Long = now()): String {
    val s = (at - time).coerceAtLeast(0)
    return when {
        s < 60 -> "now"
        s < 3600 -> "${s / 60}m"
        s < 86_400 -> "${s / 3600}h"
        s < 30 * 86_400L -> "${s / 86_400}d"
        else -> DateTimeFormatter.ofPattern(if (s < 300 * 86_400L) "d MMM" else "d MMM yyyy")
            .format(Instant.ofEpochSecond(time).atZone(ZoneId.systemDefault()))
    }
}

fun agoLong(time: Long): String = ago(time).let { if (it == "now") "just now" else if (it.last() in "mhd" && it[0].isDigit() && ' ' !in it) "$it ago" else it }

fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)
fun plural(n: Int, one: String, many: String = one + "s") = "${count(n)} ${if (n == 1) one else many}"

@Composable
fun IconAction(icon: ImageVector, label: String, tint: Color = LocalPalette.current.soft, size: Dp = 22.dp, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) { Icon(icon, label, Modifier.size(size), tint = if (enabled) tint else tint.copy(alpha = .35f)) }
}

@Composable
fun Pill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.heightIn(min = 40.dp).clip(CircleShape).background(if (selected) p.glow.copy(alpha = .16f) else p.surface)
            .clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }.padding(horizontal = 15.dp, vertical = 9.dp),
        Alignment.Center,
    ) { Text(text, style = ui(14, 500, if (selected) p.glow else p.soft), maxLines = 1) }
}

@Composable
fun Notice(title: String, body: String? = null, action: String? = null, modifier: Modifier = Modifier, second: Pair<String, () -> Unit>? = null, mood: Mood? = Mood.Awake, onAction: () -> Unit = {}) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (mood != null) Mascot(mood, Modifier.padding(bottom = 22.dp).size(132.dp))
        Text(title, style = reading(1.12f, 500, leading = 1.35f), textAlign = TextAlign.Center)
        if (body != null) Text(body, Modifier.padding(top = 8.dp), style = ui(15, color = p.soft), textAlign = TextAlign.Center)
        if (action != null) Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(10.dp)) {
            Pill(action, true, onClick = onAction)
            second?.let { Pill(it.first, false, onClick = it.second) }
        }
    }
}

@Composable
fun ToastHost(nav: Nav, modifier: Modifier) {
    val p = LocalPalette.current
    val current = nav.toast
    LaunchedEffect(current) { if (current != null) { delay(if (current.action != null) 5000 else 2600); if (nav.toast === current) nav.toast = null } }
    AnimatedVisibility(current != null, modifier, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
        val shown = remember { current } ?: return@AnimatedVisibility
        val t = current ?: shown
        Row(
            Modifier.padding(16.dp).clip(RoundedCornerShape(14.dp)).background(p.raised).padding(start = 18.dp, end = if (t.action != null) 6.dp else 18.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(t.text, Modifier.weight(1f, fill = false), style = ui(15, color = p.ink))
            if (t.action != null) TextButton({ nav.toast = null; t.run() }) { Text(t.action, style = ui(15, 600, p.glow)) }
        }
    }
}

@Composable
fun ActionRow(icon: ImageVector, label: String, tint: Color = LocalPalette.current.soft, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = tint)
        Text(label, Modifier.padding(start = 18.dp), style = ui(16, color = LocalPalette.current.ink))
    }
}

/** Rounds the touch highlight of small inline buttons. */
fun Modifier.clip40() = clip(RoundedCornerShape(12.dp))

/**
 * Cancels the tap once a finger has moved. Compose only does that when something else claims the
 * drag, so a sideways one would count as a tap. The final pass reaches the list before its rows,
 * which means consuming here stops the tap but never the scroll.
 */
fun Modifier.tapsHoldStill() = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)

        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val finger = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((finger.position - down.position).getDistance() > viewConfiguration.touchSlop) event.changes.forEach { it.consume() }
        } while (finger.pressed)
    }
}

private const val SETTLE_MS = 250L
private const val NEVER_MS = 3_600_000L

/**
 * Goes first in a list whose rows arrive later. A list holds on to the first row on screen, so
 * without this it would hold on to the loading row and open scrolled to the bottom.
 */
fun LazyListScope.topAnchor() = item(key = "top") { Spacer(Modifier.height(1.dp)) }

/** A touch that lands while the page moves, or just after, is there to stop it and never becomes a long press. */
class StopTouch {
    private var movedAt = -SETTLE_MS
    var active = false; private set

    fun moved() { movedAt = SystemClock.uptimeMillis() }
    fun down(moving: Boolean = false) { active = moving || SystemClock.uptimeMillis() - movedAt < SETTLE_MS }
}

/**
 * Keeps touches that stop [scroll] from selecting text or opening menus. A resting finger sends no
 * events that could be consumed, so this lengthens the long press timeout for that one touch.
 */
@Composable
fun Steady(scroll: ScrollableState, content: @Composable () -> Unit) {
    val touch = remember(scroll) { StopTouch() }
    val base = LocalViewConfiguration.current

    val config = remember(base, touch) {
        object : ViewConfiguration by base {
            override val longPressTimeoutMillis get() = if (touch.active) NEVER_MS else base.longPressTimeoutMillis
        }
    }

    LaunchedEffect(scroll) {
        var was = false

        snapshotFlow { scroll.isScrollInProgress }.collect {
            if (was && !it) touch.moved()
            was = it
        }
    }

    Box(
        Modifier.pointerInput(scroll) {
            awaitEachGesture {
                // The first pass reaches this before the list, which stops moving once it sees the touch.
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch.down(scroll.isScrollInProgress)
            }
        },
    ) { CompositionLocalProvider(LocalViewConfiguration provides config, content) }
}
