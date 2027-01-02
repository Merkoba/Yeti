package app.yeti.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.yeti.data.*
import kotlinx.coroutines.*
import java.io.IOException

/** A link being read: as clean text, or as the original page. */
class ArticleState(private val nav: Nav, private val scope: CoroutineScope, val url: String, private val story: Story?) {
    var article by mutableStateOf<Article?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    /** The last failure may pass, such as a lost connection, so it says nothing about the site. */
    var canRetry by mutableStateOf(false); private set
    var web by mutableStateOf(nav.repo.prefs.value.let { it.links == Links.Web || hostOf(url) in it.webHosts } || skipsReader(url)); private set
    var webProgress by mutableIntStateOf(0)
    var webGone by mutableStateOf(false); private set
    val list = LazyListState()
    var page: WebPage? = null
    /** Set while on screen, for animated scrolling. */
    var ui: CoroutineScope? = null
    private var started = false

    val progress by derivedStateOf {
        val i = list.layoutInfo
        val last = i.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf 0f
        if (!list.canScrollForward) 1f else ((last.index + (i.viewportEndOffset - last.offset) / last.size.coerceAtLeast(1).toFloat()) / i.totalItemsCount).coerceIn(0f, 1f)
    }

    fun start() { if (!started) { started = true; if (!web) load() } }

    fun load() {
        error = null
        scope.launch {
            try {
                val a = nav.repo.article(url)
                val at = story?.let { withContext(Dispatchers.IO) { nav.repo.store.memory(it.id) } }?.articlePos ?: 0
                article = a
                if (at > 0) { yield(); list.scrollToItem(at.coerceAtMost(a.blocks.size)) }
            } catch (e: IOException) { canRetry = e !is NotReadable || e.passing; error = plain(e) }
            catch (e: IllegalArgumentException) { canRetry = false; error = "That link looks broken" }
        }
    }

    /** Switching is remembered for the site. When web pages are the default there's nothing to remember. */
    fun toggleWeb() {
        val host = hostOf(url)
        if (host != null && nav.repo.prefs.value.links != Links.Web) nav.repo.prefs.edit { it.copy(webHosts = if (!web) it.webHosts + host else it.webHosts - host) }
        showWeb(!web)
    }

    fun showWeb(on: Boolean) { web = on; if (!web && article == null) { started = true; load() } }

    fun markRead() { story?.let { s -> nav.repo.scope.launch { nav.repo.change(s) { it.copy(readAt = now()) } } } }

    fun savePlace() {
        val s = story ?: return
        if (article == null) return
        // Finishing an article resets it, so the next visit starts from the top.
        val at = if (progress >= 1f) 0 else list.firstVisibleItemIndex
        nav.repo.scope.launch { nav.repo.change(s) { it.copy(articlePos = at) } }
    }

    fun step(forward: Boolean): Boolean {
        if (web || article == null) return false
        val h = list.layoutInfo.viewportSize.height * .86f
        ui?.launch { list.animateScrollBy(if (forward) h else -h, tween(220)) }
        return true
    }

    fun close() { page?.destroy(); page = null }

    fun lostPage() { webGone = true; webProgress = 100; val dead = page; page = null; dead?.post { dead.destroy() } ?: Unit }
    fun reloadPage() { webProgress = 0; webGone = false }

    companion object {
        private val hosts = setOf("youtube.com", "m.youtube.com", "youtu.be", "vimeo.com", "twitter.com", "x.com")
        fun skipsReader(url: String) = hostOf(url) in hosts
    }
}

class StoryScreen(private val nav: Nav, parent: CoroutineScope, id: Long, story: Story?, article: Boolean, val siblings: List<Story>) : Screen(parent) {
    val talk = TalkState(nav, scope, id, story)
    private val known = mutableMapOf<String, ArticleState>()
    val article: ArticleState? get() = talk.story?.let { s -> s.url?.let { known.getOrPut(it) { ArticleState(nav, scope, it, s) } } }
    /** With links set to open in the browser, the story here is only its discussion. */
    private val outside = nav.repo.prefs.value.links == Links.Browser
    val hasArticle get() = !outside && talk.story?.url != null
    val pager = PagerState(if (!article && hasArticle) 1 else 0) { if (hasArticle) 2 else 1 }
    /** Opened from a bare id: once we learn it has an article, stay on the discussion. */
    var settled by mutableStateOf(story != null)
    val onArticle get() = pager.pageCount == 2 && pager.currentPage == 0
    val next: Story? get() = siblings.indexOfFirst { it.id == talk.story?.id }.takeIf { it >= 0 }?.let { siblings.getOrNull(it + 1) }

    override fun step(forward: Boolean) = if (onArticle) article?.step(forward) == true else talk.step(forward)
    fun savePlace() { talk.savePlace(); known.values.forEach { it.savePlace() } }
    override fun close() { savePlace(); known.values.forEach { it.close() }; super.close() }
}

/** A link opened from a comment or an article. */
class LinkScreen(nav: Nav, parent: CoroutineScope, val url: String) : Screen(parent) {
    val article = ArticleState(nav, scope, url, null)
    override fun step(forward: Boolean) = article.step(forward)
    override fun close() { article.close(); super.close() }
}

/** Bars get out of the way while you read down, and return when you scroll up. */
class Bars : NestedScrollConnection {
    var shown by mutableStateOf(true)
    private var run = 0f
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y * run < 0) run = 0f
        run += available.y
        if (run < -40) shown = false else if (run > 60) shown = true
        return Offset.Zero
    }
}

@Composable
private fun KeepAwake() {
    val view = LocalView.current
    val on = LocalSettings.current.keepAwake
    DisposableEffect(on) { view.keepScreenOn = on; onDispose { view.keepScreenOn = false } }
}

private val BAR = 56.dp

@Composable
private fun TopBar(shown: Boolean, content: @Composable RowScope.() -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().background(p.ground).statusBarsPadding())
    AnimatedVisibility(shown, enter = slideInVertically(tween(180)) { -it }, exit = slideOutVertically(tween(180)) { -it }) {
        Row(Modifier.fillMaxWidth().background(p.ground).statusBarsPadding().height(BAR).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
private fun barPadding() = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + BAR)

@Composable
fun StoryPage(nav: Nav, s: StoryScreen) {
    val p = LocalPalette.current
    val bars = remember(s) { Bars() }
    val scope = rememberCoroutineScope()
    val story = s.talk.story
    KeepAwake()
    LaunchedEffect(story != null) { if (story != null && !s.settled) { if (s.hasArticle) s.pager.scrollToPage(1); s.settled = true } }
    LaunchedEffect(s.pager.currentPage) { bars.shown = true }
    Box(Modifier.fillMaxSize().background(p.ground).nestedScroll(bars)) {
        // The tabs turn the page. Swiping stays off, because a slightly slanted scroll would turn it too.
        HorizontalPager(s.pager, Modifier.fillMaxSize(), userScrollEnabled = false, key = { if (s.pager.pageCount == 2 && it == 0) "article" else "talk" }) { page ->
            if (s.pager.pageCount == 2 && page == 0) s.article?.let { a ->
                ArticlePage(nav, a, story!!.title, barPadding()) {
                    EndCard("discussion", if (story.comments > 0) plural(story.comments, "comment") else "No comments yet") { scope.launch { s.pager.animateScrollToPage(1) } }
                }
            } else TalkPage(nav, s.talk, s.next, { s.next?.let { nav.replaceStory(it, s.siblings) } }, barPadding())
        }
        TopBar(bars.shown) {
            IconAction(Icons.back, "Back", p.ink) { nav.pop() }
            if (s.pager.pageCount == 2) {
                PageTab("Article", s.pager.currentPage == 0) { scope.launch { s.pager.animateScrollToPage(0) } }
                PageTab("Discussion", s.pager.currentPage == 1, story?.comments) { scope.launch { s.pager.animateScrollToPage(1) } }
            } else if (story?.url != null) PageTab("Discussion", true, story.comments) {}
            Spacer(Modifier.weight(1f))
            if (story?.url != null && !s.hasArticle) IconAction(Icons.external, "Open article in browser", size = 20.dp) { nav.openArticleOutside(story) }
            if (s.onArticle) s.article?.let { WebToggle(it) }
            else IconAction(Icons.copy, "Copy thread link", size = 20.dp, enabled = story != null) { nav.copy(threadUrl(story!!.id), "Thread link copied") }
            IconAction(Icons.more, "More", enabled = story != null) { nav.sheet = Sheet.OnStory(story!!) }
        }
        if (s.onArticle) s.article?.let { ProgressLine(it) }
    }
}

@Composable
private fun PageTab(label: String, on: Boolean, number: Int? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxHeight().clickable(role = Role.Tab, onClick = onClick).semantics { selected = on }.drawBehind {
            if (on) drawRect(p.glow, Offset(10.dp.toPx(), size.height - 9.dp.toPx()), Size(size.width - 20.dp.toPx(), 2.dp.toPx()))
        }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = ui(16, if (on) 600 else 500, if (on) p.ink else p.faint))
        if (number != null && number > 0) Text("$number", Modifier.padding(start = 6.dp), style = meta(13, if (on) p.soft else p.faint))
    }
}

@Composable
private fun WebToggle(a: ArticleState) =
    IconAction(if (a.web) Icons.book else Icons.web, if (a.web) "Reader view" else "Original page") { a.toggleWeb() }

@Composable
private fun ProgressLine(a: ArticleState) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().statusBarsPadding().height(2.dp)) {
        val f = if (a.web) a.webProgress.takeIf { it < 100 }?.div(100f) ?: 0f else if (a.article != null) a.progress else 0f
        drawRect(p.glow, size = Size(size.width * f, size.height))
    }
}

@Composable
fun LinkPage(nav: Nav, s: LinkScreen) {
    val p = LocalPalette.current
    val bars = remember(s) { Bars() }
    KeepAwake()
    Box(Modifier.fillMaxSize().background(p.ground).nestedScroll(bars)) {
        ArticlePage(nav, s.article, null, barPadding()) { EndCard("hacker news", "Find discussions of this page") { nav.findDiscussions(s.url) } }
        TopBar(bars.shown) {
            IconAction(Icons.back, "Back", p.ink) { nav.pop() }
            Text(hostOf(s.url) ?: s.url, Modifier.weight(1f).padding(start = 6.dp), style = meta(14, p.soft), maxLines = 1)
            WebToggle(s.article)
            IconAction(Icons.more, "More") { nav.sheet = Sheet.OnLink(s.url) }
        }
        ProgressLine(s.article)
    }
}

@Composable
private fun EndCard(label: String, text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.padding(top = 26.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).clickable(onClick = onClick).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = meta(13, p.glow))
            Text(text, Modifier.padding(top = 3.dp), style = reading(1f, 500, leading = 1.32f))
        }
        Icon(Icons.right, null, Modifier.size(20.dp), tint = p.soft)
    }
}

@Composable
private fun ArticlePage(nav: Nav, s: ArticleState, title: String?, top: PaddingValues, end: @Composable () -> Unit) {
    val p = LocalPalette.current
    val margin = LocalSettings.current.margin.dp
    var zoom by remember { mutableStateOf<String?>(null) }
    val ui = rememberCoroutineScope()
    DisposableEffect(s, ui) { s.ui = ui; onDispose { s.ui = null } }
    LaunchedEffect(s) { s.start(); s.markRead() }
    val a = s.article
    when {
        s.web && s.webGone -> Notice(
            "This page stopped working", "Your phone may be short on memory.", "Reload", Modifier.padding(top).verticalScroll(rememberScrollState()),
            second = "In browser" to { nav.openOutside(s.url) }, onAction = s::reloadPage,
        )
        s.web -> AndroidView(
            { c -> (s.page ?: WebPage(c, s.url, nav::openItem, { s.webProgress = it }, s::lostPage).also { s.page = it }).also { (it.parent as? android.view.ViewGroup)?.removeView(it) } },
            Modifier.fillMaxSize().padding(top).navigationBarsPadding(),
        )
        a != null -> Steady(s.list) {
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize(), s.list, contentPadding = PaddingValues(start = margin, end = margin, top = top.calculateTopPadding() + 14.dp, bottom = 40.dp)) {
                    item(key = "head") {
                        Column(Modifier.padding(bottom = 22.dp)) {
                            ArticleType { Text((title ?: a.title).ifEmpty { s.url }, Modifier.semantics { heading() }, style = reading(1.62f, 600, leading = 1.2f)) }
                            Text(
                                listOfNotNull(hostOf(s.url), a.byline.take(60).ifBlank { null }, if (a.words > 0) "${a.minutes} min" else null).joinToString("   "),
                                Modifier.padding(top = 12.dp), style = meta(13, p.faint),
                            )
                        }
                    }
                    itemsIndexed(a.blocks) { i, b ->
                        val tight = b is Block.Item && a.blocks.getOrNull(i + 1) is Block.Item
                        Box(Modifier.padding(bottom = if (tight) 7.dp else 16.dp)) { ArticleType { BlockView(b) { zoom = it } } }
                    }
                    item(key = "end") { Column(Modifier.navigationBarsPadding()) { Text("// EOF", style = term(12, p.faint)); end() } }
                }
            }
        }
        s.error != null && s.canRetry -> Notice(
            s.error!!, null, "Try again", Modifier.padding(top).verticalScroll(rememberScrollState()),
            second = "Open the page" to { s.showWeb(true) }, onAction = s::load,
        )
        s.error != null -> Notice(
            s.error!!, "You can still read the original page.", "Open the page", Modifier.padding(top).verticalScroll(rememberScrollState()),
            second = "In browser" to { nav.openOutside(s.url) }, onAction = s::toggleWeb,
        )
        else -> Loading("fetching ${hostOf(s.url) ?: "page"}", Modifier.padding(top))
    }
    zoom?.let { PictureView(it) { zoom = null } }
}
