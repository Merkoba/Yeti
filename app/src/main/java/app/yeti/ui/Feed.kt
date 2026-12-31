package app.yeti.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yeti.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Loads a list once and then leaves it alone. Only [refresh], a user's action, replaces it. */
class FeedState(private val nav: Nav, private val scope: CoroutineScope) {
    private val repo get() = nav.repo
    var query by mutableStateOf(FeedQuery(Feed.Top)); private set
    var page by mutableStateOf<FeedPage?>(null); private set
    var memories by mutableStateOf<Map<Long, Memory>>(emptyMap()); private set
    var remarks by mutableStateOf<List<CommentHit>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var more by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var list by mutableStateOf(LazyListState()); private set
    val hiring = HiringState(nav, scope)
    private var job: Job? = null

    init {
        scope.launch { repo.changes.collect { recall() } }
        open(query)
    }

    private suspend fun recall() {
        val ids = page?.stories?.map { it.id }.orEmpty()
        memories = withContext(Dispatchers.IO) { repo.store.memories(ids) }
    }

    fun open(q: FeedQuery) {
        job?.cancel()
        query = q; error = null; page = null; loading = false; more = false; list = LazyListState()
        if (q.feed == Feed.Hiring) { hiring.start(); return }
        if (q.feed == Feed.Comments) { if (remarks.isEmpty()) refresh(); return }
        job = scope.launch {
            val kept = withContext(Dispatchers.IO) { repo.cachedFeed(q) }
            if (kept != null) { page = kept; recall() } else load()
        }
    }

    fun refresh() {
        if (query.feed == Feed.Hiring) { hiring.refresh(); return }
        job?.cancel()
        job = scope.launch { load() }
    }

    private suspend fun load() {
        loading = true; error = null
        try {
            if (query.feed == Feed.Comments) remarks = repo.api.searchComments("", "comment", newest = true, since = null, page = 0)
            else { page = repo.feed(query); recall() }
            list.scrollToItem(0)
        } catch (e: IOException) {
            error = plain(e)
            if (page != null) nav.say(plain(e))
        } finally { loading = false }
    }

    fun loadMore() {
        val now = page ?: return
        if (more || now.rest.isEmpty() || loading) return
        more = true
        job = scope.launch {
            try {
                val next = repo.api.stories(now.rest.take(Repo.PAGE))
                val have = now.stories.mapTo(HashSet()) { it.id }
                page = now.copy(stories = now.stories + next.filter { it.id !in have }, rest = now.rest.drop(Repo.PAGE))
                recall()
                withContext(Dispatchers.IO) { repo.keepFeed(query, page!!) }
            } catch (_: IOException) {
            } finally { more = false }
        }
    }

    fun hide(story: Story) {
        repo.change(story) { it.copy(hidden = true) }
        nav.say("Hidden", "Undo") { repo.change(story) { it.copy(hidden = false) } }
    }
}

@Composable
fun FeedPage(nav: Nav) {
    val s = nav.feed
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        FeedTabs(s)
        if (s.query.feed == Feed.Hiring) { HiringPage(nav, s.hiring); return@Column }
        val pull = rememberPullToRefreshState()
        val p = LocalPalette.current
        PullToRefreshBox(
            s.loading && s.page != null, s::refresh, Modifier.fillMaxSize(), state = pull,
            indicator = {
                PullToRefreshDefaults.Indicator(pull, s.loading && s.page != null, Modifier.align(Alignment.TopCenter), containerColor = p.raised, color = p.glow)
            },
        ) {
            val stories = remember(s.page, s.memories) { s.page?.stories.orEmpty().filter { s.memories[it.id]?.hidden != true } }
            LazyColumn(Modifier.fillMaxSize(), s.list, contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "caption") { FeedCaption(s) }
                if (s.query.feed == Feed.Missed) item(key = "span") { SpanPicker(s) }
                if (s.query.feed == Feed.Archive) item(key = "day") { DayPicker(s) }
                if (s.query.feed == Feed.Comments) {
                    items(s.remarks, key = { it.id }) { RemarkRow(nav, it) }
                } else items(stories, key = { it.id }) { story ->
                    StoryRow(nav, story, s.memories[story.id], stories, onHide = { s.hide(story) }, modifier = Modifier.animateItem(fadeInSpec = null))
                }
                item(key = "end") {
                    val empty = stories.isEmpty() && s.remarks.isEmpty() || s.query.feed != Feed.Comments && stories.isEmpty()
                    when {
                        s.loading && empty -> Loading("fetching ${s.query.feed.label.lowercase()}")
                        s.error != null && empty -> Notice(s.error!!, "Saved stories still open without a connection.", "Try again", onAction = s::refresh)
                        s.more -> Loading("more")
                        s.page != null && stories.isEmpty() -> Notice("Nothing here", if (s.query.feed == Feed.Missed) "You're all caught up. He is resting." else null, mood = Mood.Asleep)
                        !empty -> EndMark()
                    }
                }
            }
            LaunchedEffect(s.list, s.page) {
                snapshotFlow { s.list.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 6 && it.totalItemsCount > 10 } }
                    .distinctUntilChanged().collect { if (it) s.loadMore() }
            }
        }
    }
}

@Composable
private fun FeedTabs(s: FeedState) {
    val p = LocalPalette.current
    val state = rememberLazyListState()
    LaunchedEffect(Unit) { state.scrollToItem((s.query.feed.ordinal - 1).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth(), state, contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(Feed.entries) { f ->
            val on = s.query.feed == f
            Text(
                f.label,
                Modifier.clickable(role = Role.Tab) { if (on) s.refreshOrTop() else s.open(FeedQuery(f)) }
                    .semantics { selected = on }.padding(horizontal = 10.dp, vertical = 14.dp),
                style = reading(1.2f, if (on) 600 else 400, if (on) p.ink else p.faint, leading = 1.3f).copy(fontSize = ui(21).fontSize),
            )
        }
    }
}

/** Tapping the current section goes to the top; it never fetches by surprise. */
private fun FeedState.refreshOrTop() { list.requestScrollToItem(0) }

@Composable
private fun FeedCaption(s: FeedState) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Decode("// " + s.query.feed.blurb.lowercase(), term(12, p.faint), Modifier.weight(1f).padding(vertical = 10.dp))
        val at = s.page?.at
        if (at != null && !s.loading) {
            Row(Modifier.clip40().clickable(onClickLabel = "Refresh", onClick = s::refresh).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(agoLong(at), style = term(12, p.soft))
                Icon(Icons.refresh, "Refresh", Modifier.padding(start = 7.dp).size(14.dp), tint = p.glow)
            }
        }
    }
}

@Composable
private fun SpanPicker(s: FeedState) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp),
) { Span.entries.forEach { Pill(it.label, s.query.span == it) { s.open(s.query.copy(span = it)) } } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(s: FeedState) {
    val p = LocalPalette.current
    val day = s.query.day
    val today = LocalDate.now(ZoneOffset.UTC)
    val first = LocalDate.of(2007, 2, 19)
    var picking by remember { mutableStateOf(false) }
    fun go(d: LocalDate) = s.open(s.query.copy(day = d.coerceIn(first, today)))
    Column(Modifier.padding(horizontal = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.left, "Day before", enabled = day > first) { go(day.minusDays(1)) }
            Text(
                day.format(DateTimeFormatter.ofPattern("EEE d MMMM yyyy")),
                Modifier.weight(1f).clickable(onClickLabel = "Pick a day") { picking = true }.padding(vertical = 12.dp),
                style = ui(17, 500, p.ink), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            IconAction(Icons.right, "Day after", enabled = day < today) { go(day.plusDays(1)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Yesterday", day == today.minusDays(1)) { go(today.minusDays(1)) }
            listOf(1L, 5L, 10L, 15L).forEach { y -> Pill(if (y == 1L) "1 year ago" else "$y years ago", day == today.minusYears(y)) { go(today.minusYears(y)) } }
        }
    }
    if (picking) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = day.toEpochDay() * 86_400_000, yearRange = 2007..today.year,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / 86_400_000 in first.toEpochDay()..today.toEpochDay()
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton({ picking = false; state.selectedDateMillis?.let { go(LocalDate.ofEpochDay(it / 86_400_000)) } }) { Text("Open") } },
            dismissButton = { TextButton({ picking = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StoryRow(nav: Nav, story: Story, memory: Memory?, list: List<Story>, onHide: (() -> Unit)?, modifier: Modifier = Modifier, note: String? = null) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val read = (memory?.readAt ?: 0) > 0
    val saved = (memory?.savedAt ?: 0) > 0
    val fresh = memory?.takeIf { it.seenCount >= 0 }?.let { story.comments - it.seenCount }?.takeIf { it > 0 } ?: 0
    // Warmth: how fast a story is climbing, as the strength of the bar beside it.
    val warmth = (story.velocity(now()) / 110).coerceIn(0.0, 1.0).toFloat()
    Box(modifier) {
        SwipeRow(if (saved) Icons.saved else Icons.save, onHide?.let { Icons.hide }, { nav.toggleSaved(story) }, { onHide?.invoke() }) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).drawBehind {
                if (warmth > .2f && !read) drawLine(p.glow.copy(alpha = warmth), Offset(9.dp.toPx(), 17.dp.toPx()), Offset(9.dp.toPx(), size.height - 17.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
            }) {
                Column(
                    Modifier.weight(1f).combinedClickable(
                        onLongClickLabel = "Preview", onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); nav.sheet = Sheet.Peek(story) },
                    ) { nav.openStory(story, list = list) }.padding(start = 22.dp, top = 13.dp, bottom = 13.dp, end = 4.dp),
                ) {
                    Text(story.title, style = reading(1f, 500, if (read) p.faint else p.ink, leading = 1.32f))
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (saved) Icon(Icons.saved, "Saved", Modifier.padding(end = 6.dp).size(12.dp), tint = p.glow)
                        if (story.points > 0) Text("${story.points}", Modifier.semantics { contentDescription = plural(story.points, "point") }, style = term(12, if (read) p.faint else p.glow, 500))
                        Text(
                            listOfNotNull(story.host ?: story.by.takeIf { story.url == null }, note ?: ago(story.time)).joinToString("  "),
                            Modifier.padding(start = if (story.points > 0) 10.dp else 0.dp), style = term(12, p.faint), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(
                    Modifier.width(66.dp).fillMaxHeight().clickable(onClickLabel = "Open discussion") { nav.openStory(story, article = false, list = list) }
                        .clearAndSetSemantics { contentDescription = plural(story.comments, "comment") + if (fresh > 0) ", $fresh new" else ""; role = Role.Button },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Text(if (story.comments > 0) "${story.comments}" else "·", style = term(15, if (read) p.faint else p.soft, 500))
                    if (fresh > 0) Text("+$fresh", style = term(12, p.violet, 600))
                }
            }
        }
    }
}

@Composable
fun RemarkRow(nav: Nav, hit: CommentHit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().clickable { nav.openItem(hit.id) }.padding(horizontal = 22.dp, vertical = 13.dp)) {
        Text("${hit.by}  ${ago(hit.time)}", style = term(12, p.faint))
        val text = remember(hit.id) { org.jsoup.Jsoup.parseBodyFragment(hit.html).text() }
        Text(text, Modifier.padding(vertical = 5.dp), style = reading(.94f, leading = 1.42f), maxLines = 5, overflow = TextOverflow.Ellipsis)
        Text(hit.storyTitle, style = ui(13, 500, p.soft), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
