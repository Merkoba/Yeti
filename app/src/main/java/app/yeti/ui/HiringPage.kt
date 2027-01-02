package app.yeti.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yeti.data.*
import kotlinx.coroutines.*
import java.io.IOException

/** The monthly "Who is hiring?" family of threads, browsed as posts rather than comments. */
class HiringState(private val nav: Nav, private val scope: CoroutineScope) {
    private val repo get() = nav.repo
    var board by mutableStateOf(Board.Hiring); private set
    private var threads by mutableStateOf<List<Story>>(emptyList())
    var month by mutableIntStateOf(0); private set
    private var posts by mutableStateOf<List<Post>>(emptyList())
    var base by mutableLongStateOf(0L); private set
    var fetchedAt by mutableLongStateOf(0L); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var filter by mutableStateOf("")
    var starredOnly by mutableStateOf(false)
    var starred by mutableStateOf<Set<Long>>(emptySet()); private set
    val open = mutableStateMapOf<Long, Boolean>()
    var list by mutableStateOf(LazyListState()); private set
    private var job: Job? = null

    val months by derivedStateOf { threads.filter { board.matches(it.title) } }
    val thread: Story? get() = months.getOrNull(month)
    val total get() = posts.size
    val shown by derivedStateOf {
        val f = Hiring.Filter(filter)
        posts.filter { (!starredOnly || it.comment.id in starred) && f.accepts(it.haystack) }
    }

    fun start() { if (threads.isEmpty()) load(false) }
    fun pick(b: Board) { board = b; month = 0; load(false) }
    fun go(to: Int) { month = to.coerceIn(0, (months.size - 1).coerceAtLeast(0)); load(false) }
    fun refresh() = load(true)

    private fun load(refresh: Boolean) {
        job?.cancel()
        job = scope.launch {
            loading = true; error = null
            if (!refresh) { posts = emptyList(); open.clear(); list = LazyListState() }
            try {
                withContext(Dispatchers.IO) { repo.store.starred() }.let { starred = it }
                threads = repo.hiringThreads(refresh)
                val t = thread ?: throw IOException("No threads found")
                val d = (if (refresh) null else withContext(Dispatchers.IO) { repo.cachedDiscussion(t.id) }) ?: repo.discussion(t.id)
                val (parsed, since) = withContext(Dispatchers.Default) { Hiring.posts(d, board).sortedByDescending { it.comment.time } to repo.visit(d) }
                posts = parsed; base = since; fetchedAt = d.fetchedAt
            } catch (e: IOException) {
                error = plain(e)
            } finally { if (isActive) loading = false } // Else a newer load owns it.
        }
    }

    fun star(id: Long) {
        val on = id !in starred
        starred = if (on) starred + id else starred - id
        scope.launch(Dispatchers.IO) { repo.store.setStarred(id, on) }
    }

    /** Adds or removes a word from the filter, so the chips and typing are the same thing. */
    fun toggleWord(w: String) {
        val words = filter.split(' ').filter { it.isNotBlank() }
        filter = (if (w in words) words - w else words + w).joinToString(" ")
    }
}

@Composable
fun HiringPage(nav: Nav, s: HiringState) {
    val p = LocalPalette.current
    Steady(s.list) {
        LazyColumn(Modifier.fillMaxSize(), s.list, contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "head") {
                Column {
                    Decode("// the monthly threads, as a job board", term(12, p.faint), Modifier.padding(horizontal = 22.dp, vertical = 10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp), Arrangement.spacedBy(8.dp)) {
                        Board.entries.forEach { b -> Pill(b.label, s.board == b) { s.pick(b) } }
                    }
                    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconAction(Icons.left, "Month before", enabled = s.month < s.months.size - 1) { s.go(s.month + 1) }
                        Text(
                            s.thread?.title?.let { Regex("\\(([^)]+)\\)").find(it)?.groupValues?.get(1) ?: it } ?: "",
                            Modifier.weight(1f), style = ui(17, 500, p.ink), textAlign = TextAlign.Center,
                        )
                        IconAction(Icons.right, "Month after", enabled = s.month > 0) { s.go(s.month - 1) }
                    }
                    PromptField(s.filter, { s.filter = it }, "rust remote -crypto", Modifier.padding(horizontal = 22.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
                        val words = s.filter.split(' ')
                        Pill("Starred", s.starredOnly) { s.starredOnly = !s.starredOnly }
                        listOf("remote", "hybrid", "onsite", "visa", "intern/interns/internship").forEach { w ->
                            Pill(w.substringBefore('/').replaceFirstChar { it.uppercase() }, w in words) { s.toggleWord(w) }
                        }
                    }
                    if (s.total > 0) Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (s.shown.size == s.total) plural(s.total, "post") else "${s.shown.size} of ${plural(s.total, "post")}", Modifier.weight(1f), style = meta(13, p.soft))
                        Row(Modifier.clip40().clickable(onClickLabel = "Refresh", onClick = s::refresh).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (s.loading) "refreshing" else agoLong(s.fetchedAt), style = if (s.loading) term(12, p.soft) else meta(13, p.soft))
                            Icon(Icons.refresh, "Refresh", Modifier.padding(start = 7.dp).size(14.dp), tint = p.glow)
                        }
                    }
                }
            }
            items(s.shown, key = { it.comment.id }) { PostCard(nav, s, it) }
            item(key = "end") {
                when {
                    s.loading && s.total == 0 -> Loading("reading the thread")
                    s.error != null && s.total == 0 -> Notice(s.error!!, null, "Try again", onAction = s::refresh)
                    s.total > 0 && s.shown.isEmpty() -> Notice("No posts match", "Try fewer words. Use - to exclude and / for either-or.", "Clear filter") { s.filter = ""; s.starredOnly = false }
                    s.total > 0 -> EndMark()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostCard(nav: Nav, s: HiringState, post: Post) {
    val p = LocalPalette.current
    val c = post.comment
    val open = s.open[c.id] == true
    val star = c.id in s.starred
    Column(
        Modifier.padding(horizontal = 14.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface)
            .tapsHoldStill().clickable(onClickLabel = if (open) "Close" else "Read") { s.open[c.id] = !open }.animateContentSize().padding(start = 16.dp, top = 6.dp, bottom = 14.dp, end = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(post.heading, Modifier.weight(1f).padding(top = 6.dp), style = reading(1f, 600, leading = 1.3f), maxLines = if (open) 8 else 3, overflow = TextOverflow.Ellipsis)
            IconAction(if (star) Icons.saved else Icons.save, if (star) "Remove star" else "Star", if (star) p.glow else p.faint, 19.dp) { s.star(c.id) }
        }
        if (post.tags.isNotEmpty()) FlowRow(Modifier.padding(top = 6.dp, end = 10.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            post.tags.forEach { tag ->
                val hot = "remote" in tag.lowercase()
                Text(tag, Modifier.clip(RoundedCornerShape(6.dp)).background(p.raised).padding(horizontal = 8.dp, vertical = 3.dp), style = meta(13, if (hot) p.violet else p.soft))
            }
        }
        if (open) {
            val blocks = remember(c.id) {
                // The first line is already shown as the heading and tags, unless it carries a link.
                Reader.comment(c.html).let { b -> val h = (b.firstOrNull() as? Block.Para)?.html; if (post.tags.isNotEmpty() && h != null && '|' in h && "<a " !in h) b.drop(1) else b }
            }
            Column(Modifier.padding(top = 14.dp, end = 10.dp), Arrangement.spacedBy(10.dp)) {
                blocks.forEach { BlockView(it, .94f) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (c.size > 0) "Replies ${c.size}" else "In thread", false) { nav.openItem(c.id) }
                    Pill("Share", false) { nav.share("https://news.ycombinator.com/item?id=${c.id}") }
                }
            }
        }
        Row(Modifier.padding(top = 10.dp)) {
            if (s.base > 0 && c.id > s.base) Text("new  ", style = meta(13, p.violet, 600))
            Text("${c.by}   ${ago(c.time)}", style = meta(13, p.faint))
        }
    }
}
