package app.yeti.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.yeti.data.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bottom sheets. */
sealed interface Sheet {
    data class Peek(val story: Story, val onHide: (() -> Unit)?) : Sheet
    data class OnStory(val story: Story) : Sheet
    /** Held by id, because a refresh that finishes meanwhile moves comments around. */
    data class OnComment(val talk: TalkState, val id: Long) : Sheet
    data class OnLink(val url: String) : Sheet
    data class Select(val html: String) : Sheet
}

@Composable
fun Root(nav: Nav) {
    val settings by nav.repo.prefs.flow.collectAsState()
    val activity = androidx.activity.compose.LocalActivity.current
    YetiTheme(settings) {
        val p = LocalPalette.current
        CompositionLocalProvider(LocalLinks provides remember(nav) { nav::openLink }, LocalRecent provides settings.recent) {
            Box(Modifier.fillMaxSize().background(p.ground)) {
                val top = nav.stack.lastOrNull()
                val depth = nav.stack.size
                AnimatedContent(
                    depth to top, contentKey = { it.second ?: "home" }, label = "screens",
                    transitionSpec = {
                        val deeper = targetState.first >= initialState.first
                        (fadeIn(tween(170)) + slideInHorizontally(tween(210)) { if (deeper) it / 9 else -it / 9 }) togetherWith fadeOut(tween(110))
                    },
                ) { (_, screen) ->
                    when (screen) {
                        null -> Home(nav)
                        is StoryScreen -> StoryPage(nav, screen)
                        is LinkScreen -> LinkPage(nav, screen)
                        is LoginScreen -> LoginPage(nav, screen)
                        is ReplyScreen -> ReplyPage(nav, screen)
                        is SubmitScreen -> SubmitPage(nav, screen)
                    }
                }
                ToastHost(nav, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = if (top == null) 64.dp else 56.dp))
            }
            BackHandler(nav.stack.isNotEmpty() || nav.tab != Tab.Stories) {
                val web = when (val t = nav.stack.lastOrNull()) {
                    is StoryScreen -> t.article?.takeIf { t.onArticle && it.web }?.page
                    is LinkScreen -> t.article.takeIf { it.web }?.page
                    else -> null
                }
                val top = nav.stack.lastOrNull()
                if (web?.canGoBack() == true) web.goBack()
                else if (top != null && top === nav.guest) { activity?.moveTaskToBack(true); nav.pop() }
                else if (nav.stack.isNotEmpty()) nav.pop() else nav.tab = Tab.Stories
            }
            nav.sheet?.let { SheetHost(nav, it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Home(nav: Nav) {
    val p = LocalPalette.current
    val holder = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            holder.SaveableStateProvider(nav.tab) {
                when (nav.tab) {
                    Tab.Stories -> FeedPage(nav)
                    Tab.Search -> SearchPage(nav)
                    Tab.Library -> LibraryPage(nav)
                    Tab.Settings -> SettingsPage(nav)
                }
            }
        }
        if (!WindowInsets.isImeVisible) Row(Modifier.fillMaxWidth().background(p.surface).navigationBarsPadding().height(58.dp)) {
            TabButton(nav, Tab.Stories, Icons.stories)
            TabButton(nav, Tab.Search, Icons.search)
            TabButton(nav, Tab.Library, Icons.save)
            TabButton(nav, Tab.Settings, Icons.settings)
        }
    }
}

@Composable
private fun RowScope.TabButton(nav: Nav, tab: Tab, icon: ImageVector) {
    val p = LocalPalette.current
    val on = nav.tab == tab
    Column(
        Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Tab) { if (on && tab == Tab.Stories) nav.feed.list.requestScrollToItem(0) else nav.tab = tab }.semantics { selected = on },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(21.dp), tint = if (on) p.glow else p.faint)
        Text(tab.name, Modifier.padding(top = 3.dp), style = ui(12, 500, if (on) p.ink else p.faint))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetHost(nav: Nav, sheet: Sheet) {
    val p = LocalPalette.current
    ModalBottomSheet({ nav.sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.surface) {
        val scroll = rememberScrollState()

        Column(Modifier.verticalScroll(scroll).padding(bottom = 14.dp)) {
            when (sheet) {
                is Sheet.Peek -> PeekSheet(nav, sheet.story, sheet.onHide)
                is Sheet.OnStory -> StorySheet(nav, sheet.story)
                is Sheet.OnComment -> CommentSheet(nav, sheet.talk, sheet.id)
                is Sheet.OnLink -> LinkActions(nav, sheet.url)
                is Sheet.Select -> Steady(scroll) {
                    SelectionContainer {
                        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) { Reader.comment(sheet.html).forEach { BlockView(it) } }
                    }
                }
            }
        }
    }
}

/** Close the sheet, then act. */
private fun Nav.act(block: () -> Unit): () -> Unit = { sheet = null; block() }

@Composable
private fun LinkActions(nav: Nav, url: String) {
    ActionRow(Icons.copy, "Copy link", onClick = nav.act { nav.copy(url, "Link copied") })
    ActionRow(Icons.share, "Share link", onClick = nav.act { nav.share(url) })
    ActionRow(Icons.external, "Open in browser", onClick = nav.act { nav.openOutside(url) })
    ActionRow(Icons.talk, "Find discussions", onClick = nav.act { nav.findDiscussions(url) })
    Text("// text", Modifier.padding(start = 24.dp, top = 16.dp, bottom = 12.dp), style = term(12, LocalPalette.current.violet))
    Box(Modifier.padding(horizontal = 24.dp)) { ReadingControls(nav) }
}

/** The first look at a story without leaving the list. */
@Composable
private fun PeekSheet(nav: Nav, story: Story, onHide: (() -> Unit)?) {
    val p = LocalPalette.current
    val talk by produceState<Result<Discussion>?>(null, story.id) {
        value = withContext(Dispatchers.IO) { runCatching { nav.repo.cachedDiscussion(story.id) ?: nav.repo.discussion(story.id) } }
    }
    Column(Modifier.padding(horizontal = 24.dp)) {
        Text(story.title, style = reading(1.15f, 600, leading = 1.28f))
        Text(listOfNotNull(story.host, story.by, ago(story.time)).joinToString("   "), Modifier.padding(top = 6.dp), style = meta(13, p.faint))
        val d = talk
        when {
            d == null -> Loading(small = true)
            d.isFailure -> Text(plain(d.exceptionOrNull()!!), Modifier.padding(vertical = 20.dp), style = ui(15, color = p.soft))
            else -> Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(14.dp)) {
                val first = d.getOrThrow().comments.filter { it.depth == 0 && it.by != null }.take(3)
                if (first.isEmpty()) Text("No comments yet", style = ui(15, color = p.soft))
                first.forEach { c ->
                    Column {
                        Text(c.by!!, style = ui(14, 600, p.violet))
                        Text(remember(c.id) { org.jsoup.Jsoup.parseBodyFragment(c.html).text() }, style = reading(.92f, leading = 1.42f), maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    ActionRow(Icons.talk, if (story.comments > 0) plural(story.comments, "comment") else "Discussion", p.glow, nav.act { nav.openStory(story, article = false, list = nav.feed.page?.stories.orEmpty()) })
    if (story.url != null) ActionRow(Icons.book, "Read the article", p.glow, nav.act { nav.openStory(story, article = true, list = nav.feed.page?.stories.orEmpty()) })
    val saved by produceState(false) { value = withContext(Dispatchers.IO) { (nav.repo.store.memory(story.id)?.savedAt ?: 0) > 0 } }
    ActionRow(if (saved) Icons.saved else Icons.save, if (saved) "Remove from saved" else "Save", onClick = nav.act { nav.toggleSaved(story) })
    if (onHide != null) ActionRow(Icons.hide, "Hide", onClick = nav.act(onHide))
    ActionRow(Icons.copy, "Copy thread link", onClick = nav.act { nav.copy(threadUrl(story.id), "Thread link copied") })
    ActionRow(Icons.share, "Share thread", onClick = nav.act { nav.share(threadUrl(story.id)) })
}

@Composable
private fun StorySheet(nav: Nav, story: Story) {
    val screen = nav.stack.lastOrNull() as? StoryScreen
    val changes by nav.repo.changes.collectAsState()
    val saved by produceState(false, changes) { value = withContext(Dispatchers.IO) { (nav.repo.store.memory(story.id)?.savedAt ?: 0) > 0 } }
    ActionRow(if (saved) Icons.saved else Icons.save, if (saved) "Remove from saved" else "Save", if (saved) LocalPalette.current.glow else LocalPalette.current.soft, nav.act { nav.toggleSaved(story) })
    ActionRow(Icons.copy, "Copy thread link", onClick = nav.act { nav.copy(threadUrl(story.id), "Thread link copied") })
    screen?.talk?.talk?.let { d -> ActionRow(Icons.quote, "Copy whole thread as text", onClick = nav.act { nav.copy(threadText(d), "Thread copied, ${plural(d.comments.size, "comment")}") }) }
    ActionRow(Icons.share, "Share thread", onClick = nav.act { nav.share(threadUrl(story.id)) })
    if (story.url != null) {
        ActionRow(Icons.copy, "Copy article link", onClick = nav.act { nav.copy(story.url, "Article link copied") })
        ActionRow(Icons.external, "Open article in browser", onClick = nav.act { nav.openOutside(story.url) })
        ActionRow(Icons.talk, "Earlier discussions", onClick = nav.act { nav.findDiscussions(story.url) })
    }
    Text("// text", Modifier.padding(start = 24.dp, top = 16.dp, bottom = 12.dp), style = term(12, LocalPalette.current.violet))
    Box(Modifier.padding(horizontal = 24.dp)) { ReadingControls(nav) }
}

@Composable
private fun CommentSheet(nav: Nav, s: TalkState, id: Long) {
    val i = s.comments.indexOfFirst { it.id == id }
    val c = s.comments.getOrNull(i) ?: return
    val votes by nav.repo.votes.collectAsState()
    val p = LocalPalette.current
    val up = s.ancestors(i)
    if (c.by != null) {
        ActionRow(Icons.vote, if (c.id in votes) "Remove vote" else "Upvote", if (c.id in votes) p.glow else p.soft, nav.act { nav.vote(c.id) })
        ActionRow(Icons.reply, "Reply", onClick = nav.act { nav.reply(c.id, s.story!!.id, c.by, c.html) })
    }
    ActionRow(Icons.copy, "Copy comment link", onClick = nav.act { nav.copy(threadUrl(c.id), "Comment link copied") })
    ActionRow(Icons.share, "Share comment", onClick = nav.act { nav.share(threadUrl(c.id)) })
    ActionRow(Icons.quote, "Select text") { nav.sheet = Sheet.Select(c.html) }
    if (c.size > 0 && c.id !in s.collapsed) ActionRow(Icons.fold, if (c.depth == 0) "Fold this thread" else "Fold this and its replies", onClick = nav.act { s.toggle(i) })
    if (up.isNotEmpty()) {
        ActionRow(Icons.up, "Go to parent", onClick = nav.act { s.jumpTo(c.parent); nav.say("Went to the parent", "Go back") { s.jumpTo(id) } })
        ActionRow(Icons.skim, "Fold this whole thread", onClick = nav.act { s.toggle(up.last()) })
    }
    if (c.by != null) ActionRow(Icons.person, "More from ${c.by}", onClick = nav.act { nav.postsBy(c.by) })
}

@Composable
fun PictureView(url: String, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        val change = rememberTransformableState { zoom, move, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            pan = if (scale == 1f) Offset.Zero else pan + move
        }
        Box(Modifier.fillMaxSize().background(LocalPalette.current.ground.copy(alpha = .96f)).transformable(change).pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; pan = Offset.Zero } else scale = 2.5f }, onTap = { onClose() })
        }) {
            AsyncImage(url, "Picture", Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y }, contentScale = ContentScale.Fit)
        }
    }
}
