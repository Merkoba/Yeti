package app.yeti.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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

/** Drag a row sideways past the threshold to act on it. Right keeps, left puts away. */
@Composable
fun SwipeRow(rightIcon: ImageVector, leftIcon: ImageVector?, onRight: () -> Unit, onLeft: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { 84.dp.toPx() }
    var x by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { d ->
        val next = (x + d * if (kotlin.math.abs(x) > threshold) .35f else 1f).coerceIn(if (leftIcon == null) 0f else -threshold * 1.8f, threshold * 1.8f)
        if (kotlin.math.abs(next) >= threshold && kotlin.math.abs(x) < threshold) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        x = next
    }
    Box(
        Modifier.fillMaxWidth().draggable(drag, Orientation.Horizontal, onDragStopped = {
            val end = x
            settle(end) { x = it }
            if (end >= threshold) onRight() else if (end <= -threshold) onLeft()
        }),
    ) {
        if (x != 0f) {
            val icon = if (x > 0) rightIcon else leftIcon!!
            val armed = kotlin.math.abs(x) >= threshold
            Box(Modifier.matchParentSize().background(p.surface).padding(horizontal = 28.dp), if (x > 0) Alignment.CenterStart else Alignment.CenterEnd) {
                Icon(icon, null, Modifier.size(24.dp), tint = if (armed) p.glow else p.faint)
            }
        }
        Box(Modifier.graphicsLayer { translationX = x }.background(p.ground)) { content() }
    }
}

private suspend fun settle(from: Float, set: (Float) -> Unit) =
    androidx.compose.animation.core.animate(from, 0f, animationSpec = androidx.compose.animation.core.tween(180)) { v, _ -> set(v) }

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
