package app.yeti.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yeti.data.*
import kotlinx.coroutines.*
import java.io.IOException

/** What the stepper walks through and the map lights up. */
enum class Lens(val label: String) { Threads("Threads"), New("New"), Author("Author"), Links("Links"), Find("Find") }

class TalkState(private val nav: Nav, private val scope: CoroutineScope, private val id: Long, story: Story?) {
    private val repo get() = nav.repo
    var story by mutableStateOf(story); private set
    var talk by mutableStateOf<Discussion?>(null); private set
    private var blocks: Map<Long, List<Block>> = emptyMap()
    private var plain: List<String> = emptyList()
    var base by mutableLongStateOf(0L); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var lens by mutableStateOf(Lens.Threads)
    var find by mutableStateOf("")
    var skim by mutableStateOf(false); private set
    val collapsed = mutableStateMapOf<Long, Unit>()
    /** Comment to flash after a jump. */
    var flash by mutableLongStateOf(0L); private set
    val list = LazyListState()
    /** Set while on screen. Animated scrolling needs the frame clock that only the UI's own scope has. */
    var ui: CoroutineScope? = null
    private var focus = if (story == null) id else 0L
    private var cursor by mutableIntStateOf(-1)
    private var cursorAt by mutableStateOf(-1 to -1)

    val comments get() = talk?.comments.orEmpty()
    fun text(c: Comment) = blocks[c.id].orEmpty()

    /** Indices of comments on screen: everything not under a collapsed one. */
    val visible by derivedStateOf {
        val all = comments
        buildList {
            var i = 0
            while (i < all.size) { add(i); i += if (all[i].id in collapsed) all[i].size + 1 else 1 }
        }
    }

    val hits by derivedStateOf {
        val all = comments
        val word = find.trim().lowercase()
        all.indices.filter { i ->
            val c = all[i]
            when (lens) {
                Lens.Threads -> c.depth == 0
                Lens.New -> isNew(c)
                Lens.Author -> c.by != null && c.by == story?.by
                Lens.Links -> "<a " in c.html
                Lens.Find -> word.length > 1 && word in plain[i]
            }
        }
    }
    val newCount by derivedStateOf { comments.count(::isNew) }
    fun isNew(c: Comment) = base in 1 until c.id

    fun start() {
        if (talk != null || loading) return
        scope.launch {
            val kept = withContext(Dispatchers.IO) { repo.cachedDiscussion(id) }
            // A stored copy opens as it is, unless the list already showed there's more to read.
            if (kept != null && kept.story.comments >= (story?.comments ?: 0)) show(kept) else load(kept)
        }
    }

    fun refresh() { if (!loading) scope.launch { load(talk) } }

    private suspend fun load(kept: Discussion?) {
        loading = true; error = null
        try {
            val root = if (story == null) repo.api.rootOf(id) else id
            show(repo.discussion(root))
        } catch (e: IOException) {
            if (kept != null) { if (talk == null) show(kept); nav.say("${plain(e)}. This is your copy from ${agoLong(kept.fetchedAt)}") } else error = plain(e)
        } finally { loading = false }
    }

    private suspend fun show(d: Discussion) {
        val first = talk == null
        val at = if (first) null else current()?.let { comments[it].id }
        val (b, t) = withContext(Dispatchers.Default) {
            d.comments.associate { it.id to Reader.comment(it.html) } to d.comments.map { org.jsoup.Jsoup.parseBodyFragment(it.html).text().lowercase() }
        }
        val memory = withContext(Dispatchers.IO) { repo.store.memory(d.story.id) }
        base = withContext(Dispatchers.IO) { repo.visit(d) }
        if (first) withContext(Dispatchers.IO) { repo.store.folds(d.story.id) }.forEach { collapsed[it] = Unit }
        blocks = b; plain = t; story = d.story; talk = d
        val target = if (first) focus.takeIf { it > 0 && it != d.story.id } ?: memory?.commentPos ?: 0 else at ?: 0
        if (target > 0) {
            withFrameNanosOrNow()
            comments.indexOfFirst { it.id == target }.takeIf { it >= 0 }?.let { reveal(it, animate = false, flashing = target == focus) }
        }
        focus = 0
    }

    private suspend fun withFrameNanosOrNow() = yield()

    /** Index of the comment at the top of the screen, or null while the header is showing. */
    private fun current(): Int? = visible.getOrNull(list.firstVisibleItemIndex - 1)

    /** Where the stepper stands: the last jump if you haven't scrolled since, else the top comment. */
    private fun standing(): Int = if (cursorAt == list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset) cursor else current() ?: -1

    val place by derivedStateOf {
        list.firstVisibleItemIndex; list.firstVisibleItemScrollOffset
        val at = standing(); hits.count { it <= at }
    }

    fun step(forward: Boolean): Boolean {
        if (talk == null) return false
        val at = standing()
        val target = if (forward) hits.firstOrNull { it > at } else hits.lastOrNull { it < at }
        if (target != null) ui?.launch { reveal(target, animate = true, flashing = lens != Lens.Threads) }
        else if (!forward) ui?.launch { list.animateScrollToItem(0); cursor = -1 }
        else if (hits.isNotEmpty()) ui?.launch { list.animateScrollToItem(visible.size + 1) }
        return true
    }

    fun ancestors(i: Int): List<Int> {
        val out = ArrayList<Int>(); var depth = comments[i].depth
        var j = i - 1
        while (j >= 0 && depth > 0) { if (comments[j].depth < depth) { out += j; depth = comments[j].depth }; j-- }
        return out
    }

    private suspend fun reveal(i: Int, animate: Boolean, flashing: Boolean) {
        ancestors(i).forEach { collapsed.remove(comments[it].id) }
        val row = visible.indexOf(i) + 1
        if (animate && kotlin.math.abs(row - list.firstVisibleItemIndex) < 25) list.animateScrollToItem(row) else list.scrollToItem(row)
        cursor = i; cursorAt = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        if (flashing) { flash = 0; flash = comments[i].id }
    }

    fun jumpTo(comment: Long) { val i = comments.indexOfFirst { it.id == comment }; if (i >= 0) ui?.launch { reveal(i, animate = true, flashing = true) } }

    /** Position on the map, 0..1 of the whole thread. */
    fun scrub(row: Int) { ui?.launch { list.scrollToItem(row + 1) } }

    fun toggle(i: Int) {
        val c = comments[i]
        if (c.id in collapsed) collapsed.remove(c.id) else {
            collapsed[c.id] = Unit
            // If its top was above the screen, bring what's left of it back into view.
            val row = visible.indexOf(i) + 1
            if (row in 1..list.firstVisibleItemIndex) ui?.launch { list.scrollToItem(row) }
        }
    }

    /** Folds the whole thread you're in, however deep. The next one is then right below. */
    fun foldThread() {
        val i = current() ?: return
        toggle(ancestors(i).lastOrNull() ?: i)
    }

    fun newWithin(c: Comment): Int {
        val i = comments.indexOfFirst { it.id == c.id }
        return if (i < 0) 0 else comments.subList(i + 1, i + 1 + comments[i].size).count(::isNew)
    }

    fun toggleSkim() {
        val at = current()?.let { i -> ancestors(i).lastOrNull() ?: i }
        skim = !skim
        comments.filter { it.depth == 0 && it.size > 0 }.forEach { if (skim) collapsed[it.id] = Unit else collapsed.remove(it.id) }
        at?.let { ui?.launch { list.scrollToItem(visible.indexOf(it).coerceAtLeast(0) + 1) } }
    }

    fun savePlace() {
        val s = talk?.story ?: return
        val here = current()?.let { comments[it].id } ?: 0
        // Skimming folds everything, which isn't a choice about any one thread.
        val folds = comments.filter { it.id in collapsed && !(skim && it.depth == 0) }.map { it.id }
        repo.scope.launch { repo.change(s) { it.copy(commentPos = here) }; repo.store.setFolds(s.id, folds) }
    }
}

@Composable
fun TalkPage(nav: Nav, s: TalkState, next: Story?, onNext: () -> Unit, top: PaddingValues) {
    val p = LocalPalette.current
    val margin = LocalSettings.current.margin.dp
    val ui = rememberCoroutineScope()
    DisposableEffect(s, ui) { s.ui = ui; onDispose { s.ui = null } }
    LaunchedEffect(s) { s.start() }
    Box(Modifier.fillMaxSize()) {
        val story = s.story
        val visible = s.visible
        // The rows keep the list their indices belong to. A refresh can bring a shorter one.
        val comments = s.comments
        Steady(s.list) {
            LazyColumn(Modifier.fillMaxSize(), s.list, contentPadding = PaddingValues(top = top.calculateTopPadding(), bottom = 96.dp)) {
                item(key = "head") { if (story != null) TalkHeader(nav, s, story) else Spacer(Modifier.height(1.dp)) }
                items(visible, key = { comments[it].id }) { i -> CommentRow(nav, s, comments[i], i, Modifier.animateItem(fadeInSpec = tween(140), fadeOutSpec = null, placementSpec = tween(160))) }
                item(key = "end") {
                    when {
                        s.talk == null && s.error != null -> Notice(s.error!!, null, "Try again", onAction = s::refresh)
                        s.talk == null -> Loading("fetching thread")
                        s.comments.isEmpty() -> Notice("No comments yet", mood = Mood.Asleep)
                        else -> EndMark()
                    }
                    if (next != null && s.talk != null) Column(
                        Modifier.padding(horizontal = margin, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).clickable(onClick = onNext).padding(18.dp),
                    ) {
                        Text("next", style = meta(13, p.glow))
                        Text(next.title, Modifier.padding(top = 4.dp), style = reading(1f, 500, leading = 1.32f))
                    }
                }
            }
        }
        if (s.comments.size > 6) {
            ThreadMap(s, Modifier.align(Alignment.CenterEnd).padding(top = top.calculateTopPadding() + 8.dp, bottom = 88.dp).navigationBarsPadding())
            Stepper(s, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp))
        }
    }
}

@Composable
private fun TalkHeader(nav: Nav, s: TalkState, story: Story) {
    val p = LocalPalette.current
    val votes by nav.repo.votes.collectAsState()
    Column(Modifier.padding(horizontal = LocalSettings.current.margin.dp).padding(top = 14.dp)) {
        Text(story.title, Modifier.semantics { heading() }, style = reading(1.45f, 600, leading = 1.24f))
        Text(
            listOfNotNull(story.host, story.by, ago(story.time), "${story.points} points".takeIf { story.points > 0 }).joinToString("   "),
            Modifier.padding(top = 10.dp), style = meta(13, p.faint),
        )
        story.text?.let { html ->
            val blocks = remember(html) { Reader.comment(html) }
            Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(12.dp)) { blocks.forEach { BlockView(it) } }
        }
        Row(Modifier.padding(top = 8.dp).offset(x = (-12).dp), verticalAlignment = Alignment.CenterVertically) {
            val up = story.id in votes
            IconAction(Icons.vote, if (up) "Remove vote" else "Upvote", if (up) p.glow else p.soft) { nav.vote(story.id) }
            IconAction(Icons.reply, "Add a comment") { nav.reply(story.id, story.id, story.title, story.text.orEmpty()) }
            IconAction(if (s.skim) Icons.unskim else Icons.skim, if (s.skim) "Expand all" else "Top comments only", if (s.skim) p.glow else p.soft) { s.toggleSkim() }
            val changes by nav.repo.changes.collectAsState()
            val saved by produceState(false, changes) { value = withContext(Dispatchers.IO) { (nav.repo.store.memory(story.id)?.savedAt ?: 0) > 0 } }
            IconAction(if (saved) Icons.saved else Icons.save, if (saved) "Remove from saved" else "Save", if (saved) p.glow else p.soft) { nav.toggleSaved(story) }
            Spacer(Modifier.weight(1f))
            s.talk?.let {
                Row(Modifier.offset(x = 24.dp).clip40().clickable(onClickLabel = "Refresh", onClick = s::refresh).padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.newCount > 0) Text("${s.newCount} new  ", style = meta(13, p.violet, 600))
                    Text(if (s.loading) "refreshing" else agoLong(it.fetchedAt), style = if (s.loading) term(12, p.soft) else meta(13, p.soft))
                    Icon(Icons.refresh, "Refresh", Modifier.padding(start = 7.dp).size(14.dp), tint = p.glow)
                }
            }
        }
    }
}

private val RAIL = 13.dp

@Composable
private fun CommentRow(nav: Nav, s: TalkState, c: Comment, i: Int, modifier: Modifier) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val folded = c.id in s.collapsed
    val indent = c.depth.coerceAtMost(9)
    val margin = LocalSettings.current.margin.dp
    val railPx = with(LocalDensity.current) { RAIL.toPx() }
    val leftPx = with(LocalDensity.current) { margin.toPx() }
    val fresh = s.isNew(c)
    val flashing = s.flash == c.id
    val byPoster = c.by != null && c.by == s.story?.by
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(flashing) { if (flashing) { lit = true; delay(500); lit = false } }
    val wash by animateFloatAsState(if (lit) .16f else 0f, tween(if (lit) 80 else 900), label = "flash")

    Column(
        modifier.fillMaxWidth()
            .drawBehind {
                if (byPoster) drawRect(p.glow.copy(alpha = .055f), Offset(leftPx + indent * railPx - 8.dp.toPx(), 2.dp.toPx()), Size(size.width, size.height - 4.dp.toPx()))
                if (wash > 0) drawRect(p.glow.copy(alpha = wash))
                if (c.depth == 0) drawLine(p.line, Offset(leftPx, 0f), Offset(size.width - leftPx, 0f), 1.dp.toPx())
                for (d in 0 until indent) {
                    val x = leftPx + d * railPx + 1.dp.toPx()
                    drawLine(p.line, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                }
            }
            .tapsHoldStill()
            .pointerInput(c.id, i, folded) {
                detectTapGestures(
                    onLongPress = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); nav.sheet = Sheet.OnComment(s, c.id) },
                    // Reading taps do nothing. A folded comment has to open somehow, though.
                    onTap = if (folded) { _ -> s.toggle(i) } else null,
                )
            }
            .semantics(mergeDescendants = false) {
                if (folded) onClick("Unfold") { s.toggle(i); true }
                onLongClick("More") { nav.sheet = Sheet.OnComment(s, c.id); true }
            }
            .padding(start = margin + RAIL * indent, end = margin, top = if (c.depth == 0) 16.dp else 9.dp, bottom = if (folded) 14.dp else 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.by ?: "[deleted]", style = ui(14, 600, if (byPoster) p.glow else p.soft), maxLines = 1)
            if (byPoster) Text("OP", Modifier.padding(start = 6.dp), style = meta(11, p.glow, 600))
            Text(ago(c.time), Modifier.padding(start = 9.dp), style = meta(13, p.faint))
            if (fresh) Box(Modifier.padding(start = 8.dp).size(6.dp).clip(CircleShape).background(p.violet).semantics { contentDescription = "New" })
            Spacer(Modifier.weight(1f))
            if (folded && c.size > 0) {
                val inside = s.newWithin(c)
                if (inside > 0) Text("$inside new  ", style = meta(13, p.violet, 600))
                Text("+${c.size}", style = meta(13, p.glow, 500))
            }
        }
        val blocks = s.text(c)
        if (folded) {
            val preview = remember(c.id) { org.jsoup.Jsoup.parseBodyFragment(c.html).text() }
            if (preview.isNotEmpty()) Text(preview, Modifier.padding(top = 4.dp), style = reading(.94f, color = p.soft, leading = 1.42f), maxLines = if (s.skim && c.depth == 0) 4 else 1, overflow = TextOverflow.Ellipsis)
        } else Column(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp)) { blocks.forEach { BlockView(it, .96f) } }
    }
}

/**
 * The whole thread as a strip: one tick per comment, spaced by length and indented by depth.
 * Orange marks what the current lens is looking for, violet what's new since your last visit.
 * While stepping through threads, orange marks the poster's own comments. Drag to travel.
 */
@Composable
private fun ThreadMap(s: TalkState, modifier: Modifier) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val visible = s.visible
    val comments = s.comments
    // Cumulative weight of rows, so ticks are spaced roughly like the page itself.
    val sums = remember(visible, comments) {
        FloatArray(visible.size + 1).also { a -> visible.forEachIndexed { k, i -> a[k + 1] = a[k] + 60f + if (comments[i].id in s.collapsed) 40f else comments[i].html.length.toFloat() } }
    }
    val hits = remember(s.hits) { s.hits.toHashSet() }
    val bright = s.lens != Lens.Threads
    var held by remember { mutableStateOf(false) }
    val strength by animateFloatAsState(if (held) 1f else .6f, label = "map")
    fun rowAt(f: Float): Int {
        val w = f.coerceIn(0f, 1f) * sums.last()
        return sums.toList().binarySearch(w).let { if (it < 0) -it - 2 else it }.coerceIn(0, visible.size - 1)
    }
    Canvas(
        modifier.fillMaxHeight().width(22.dp).clearAndSetSemantics { }.pointerInput(visible) {
            var last = -1
            awaitEachGesture {
                val down = awaitFirstDown()
                held = true
                fun go(y: Float) {
                    val r = rowAt(y / size.height)
                    if (r != last) {
                        if (visible[r].let { comments[it].depth == 0 }) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        last = r; s.scrub(r)
                    }
                }
                down.consume(); go(down.position.y)
                do {
                    val e = awaitPointerEvent()
                    e.changes.forEach { if (it.pressed) { it.consume(); go(it.position.y) } }
                } while (e.changes.any { it.pressed })
                held = false
            }
        },
    ) {
        if (visible.isEmpty()) return@Canvas
        val total = sums.last()
        val info = s.list.layoutInfo.visibleItemsInfo
        val first = ((info.firstOrNull()?.index ?: 0) - 1).coerceIn(0, visible.size - 1)
        val end = ((info.lastOrNull()?.index ?: 0)).coerceIn(first + 1, visible.size)
        val y0 = sums[first] / total * size.height
        val y1 = sums[end] / total * size.height
        drawRoundRect(p.ink.copy(alpha = .10f * strength / .6f), Offset(4.dp.toPx(), y0), Size(size.width - 6.dp.toPx(), (y1 - y0).coerceAtLeast(6.dp.toPx())), CornerRadius(3.dp.toPx()))
        visible.forEachIndexed { k, i ->
            val c = comments[i]
            val hit = i in hits
            val y = (sums[k] + sums[k + 1]) / 2 / total * size.height
            val x = 7.dp.toPx() + c.depth.coerceAtMost(6) * 1.4.dp.toPx()
            val color = when { hit && s.lens != Lens.New && bright -> p.glow; s.isNew(c) -> p.violet; !bright && c.by != null && c.by == s.story?.by -> p.glow.copy(alpha = strength); c.depth == 0 -> p.soft.copy(alpha = strength); else -> p.faint.copy(alpha = strength * .6f) }
            drawLine(color, Offset(x, y), Offset(size.width - 5.dp.toPx(), y), if (hit && bright) 2.dp.toPx() else 1.dp.toPx())
        }
    }
}

@Composable
private fun Stepper(s: TalkState, modifier: Modifier) {
    val p = LocalPalette.current
    var picking by remember { mutableStateOf(false) }
    Column(modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(picking, enter = fadeIn(tween(120)) + slideInVertically(tween(160)) { it / 3 }, exit = fadeOut(tween(90))) {
            Column(Modifier.padding(bottom = 8.dp).clip(RoundedCornerShape(20.dp)).background(p.raised).padding(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
                    Lens.entries.filter { it != Lens.New || s.newCount > 0 }.forEach { l ->
                        Pill(if (l == Lens.New) "New ${s.newCount}" else l.label, s.lens == l) { s.lens = l; if (l != Lens.Find) { picking = false; if (l != Lens.Threads) s.step(true) } }
                    }
                }
                if (s.lens == Lens.Find) PromptField(s.find, { s.find = it }, "find in thread", Modifier.padding(top = 8.dp).widthIn(max = 340.dp), autoFocus = true) { picking = false; s.step(true) }
            }
        }
        Row(Modifier.clip(CircleShape).background(p.raised).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.up, "Previous") { s.step(false) }
            Text(
                (if (s.lens == Lens.Find && s.find.isNotBlank()) "“${s.find.take(12)}”" else s.lens.label.lowercase()) + "  ${s.place}/${s.hits.size}",
                Modifier.fillMaxHeight().clickable(onClickLabel = "Choose what to step through") { picking = !picking }.wrapContentHeight().padding(horizontal = 8.dp).widthIn(min = 108.dp),
                style = meta(14, if (s.lens == Lens.Threads) p.soft else p.glow, 500), textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1,
            )
            IconAction(Icons.down, "Next") { s.step(true) }
            Box(Modifier.size(1.dp, 22.dp).background(p.line))
            IconAction(Icons.fold, "Fold this thread") { s.foldThread() }
        }
    }
}
