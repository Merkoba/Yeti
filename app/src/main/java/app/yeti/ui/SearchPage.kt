package app.yeti.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yeti.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.IOException

class SearchState(private val nav: Nav, private val scope: CoroutineScope) {
    private val repo get() = nav.repo
    var query by mutableStateOf("")
    var comments by mutableStateOf(false); private set
    /** Newest first, always the starting point. */
    var newest by mutableStateOf(true); private set
    var span by mutableStateOf<Span?>(null); private set
    var stories by mutableStateOf<List<Story>>(emptyList()); private set
    var remarks by mutableStateOf<List<CommentHit>>(emptyList()); private set
    var memories by mutableStateOf<Map<Long, Memory>>(emptyMap()); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    /** What the results on screen are for, or null before the first search. */
    var ran by mutableStateOf<String?>(null); private set
    var list by mutableStateOf(LazyListState()); private set
    private var page = 0
    private var more = false
    private var job: Job? = null

    val isLink get() = query.trim().let { it.startsWith("http://") || it.startsWith("https://") }
    val empty get() = stories.isEmpty() && remarks.isEmpty()

    fun set(comments: Boolean = this.comments, newest: Boolean = this.newest, span: Span? = this.span) {
        this.comments = comments; this.newest = newest; this.span = span
        if (ran != null) run()
    }

    fun clear() { job?.cancel(); query = ""; ran = null; stories = emptyList(); remarks = emptyList(); error = null; loading = false }

    fun run() {
        val q = query.trim()
        if (q.isEmpty()) { clear(); return }
        val id = hnItemId(q) ?: q.removePrefix("#").toLongOrNull()?.takeIf { q.startsWith("#") }
        if (id != null) { nav.openItem(id); return }
        repo.prefs.edit { it.copy(recent = (listOf(q) + (it.recent - q)).take(12)) }
        job?.cancel()
        page = 0; ran = q; stories = emptyList(); remarks = emptyList(); error = null; list = LazyListState()
        job = scope.launch { fetch() }
    }

    fun loadMore() { if (!loading && more && !isLink) { page++; job = scope.launch { fetch() } } }

    private suspend fun fetch() {
        val q = ran ?: return
        loading = true
        try {
            // "by:name" narrows to one person, "site:host" to one website.
            val by = Regex("""\bby:(\S+)""").find(q)?.groupValues?.get(1)
            val site = Regex("""\bsite:(\S+)""").find(q)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.")
            val words = q.replace(Regex("""\b(by|site):\S+"""), "").trim().let { w -> if (site != null) "$w $site".trim() else w }
            val since = span?.let { now() - it.seconds }
            fun tag(kind: String) = if (by != null) "$kind,author_$by" else kind
            if (isLink) { stories = repo.api.discussionsOf(q); more = false }
            else if (comments) {
                val got = repo.api.searchComments(words, tag("comment"), newest, since, page)
                more = got.size >= 20; remarks = (remarks + got).distinctBy { it.id }
            } else {
                val got = repo.api.searchStories(words, tag("story"), newest, since, page)
                more = got.size >= 20
                stories = (stories + got.filter { site == null || it.isFrom(site) }).distinctBy { it.id }
            }
            memories = withContext(Dispatchers.IO) { repo.store.memories(stories.map { it.id }) }
        } catch (e: IOException) { if (page > 0) page-- else more = false; if (empty) error = plain(e) else nav.say(plain(e)) }
        finally { if (currentCoroutineContext().isActive) loading = false } // Else a newer search owns it.
    }
}

@Composable
fun SearchPage(nav: Nav) {
    val s = nav.search
    val p = LocalPalette.current
    val recent = LocalRecent.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PromptField(s.query, { s.query = it; if (it.isEmpty()) s.clear() }, "search, or paste a link", Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp), autoFocus = s.ran == null, onDone = s::run)
        if (!s.isLink) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Newest", s.newest) { s.set(newest = true) }
            Pill("Best match", !s.newest) { s.set(newest = false) }
            Box(Modifier.padding(vertical = 8.dp).size(1.dp, 24.dp).background(p.line))
            Pill("Stories", !s.comments) { s.set(comments = false) }
            Pill("Comments", s.comments) { s.set(comments = true) }
            Box(Modifier.padding(vertical = 8.dp).size(1.dp, 24.dp).background(p.line))
            listOf(Span.Day, Span.Week, Span.Month, Span.Year).forEach { d -> Pill(d.label, s.span == d) { s.set(span = if (s.span == d) null else d) } }
        } else Spacer(Modifier.height(10.dp))
        Steady(s.list) {
            LazyColumn(Modifier.fillMaxSize(), s.list, contentPadding = PaddingValues(bottom = 24.dp)) {
                topAnchor()
                if (s.ran == null) {
                    items(recent) { r ->
                        Row(Modifier.fillMaxWidth().clickable { s.query = r; s.run() }.padding(horizontal = 22.dp, vertical = 14.dp)) {
                            Text("$ ", style = term(15, p.faint)); Text(r, style = meta(16, p.soft), maxLines = 1)
                        }
                    }
                    item { Text("by:pg  posts by one person\nsite:lwn.net  from one website\n#8863  straight to an item\nPaste any link to see where it was discussed.", Modifier.padding(22.dp), style = meta(14, p.faint).copy(lineHeight = ui(20).lineHeight)) }
                }
                items(s.stories, key = { it.id }) { StoryRow(nav, it, s.memories[it.id], s.stories, null) }
                items(s.remarks, key = { -it.id }) { RemarkRow(nav, it) }
                item(key = "end") {
                    when {
                        s.loading -> Loading("searching", small = !s.empty)
                        s.error != null -> Notice(s.error!!, null, "Try again", onAction = s::run)
                        s.ran != null && s.empty -> Notice(if (s.isLink) "Not discussed yet" else "No results", if (s.isLink) "Nobody has posted this link." else "Try fewer words, or a longer time span.", mood = Mood.Asleep)
                        !s.empty -> EndMark()
                    }
                }
            }
        }
        LaunchedEffect(s.list) {
            snapshotFlow { s.list.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 5 && it.totalItemsCount > 10 } }
                .distinctUntilChanged().collect { if (it) s.loadMore() }
        }
    }
}
