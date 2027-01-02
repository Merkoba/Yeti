package app.yeti.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.yeti.YetiApp
import app.yeti.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope as scopeOf
import kotlinx.coroutines.launch

enum class Tab { Stories, Search, Library, Settings }

/** What a full-screen page can be. Each owns its state and is closed when popped. */
sealed class Screen(parent: CoroutineScope) {
    val scope: CoroutineScope = scopeOf(parent.coroutineContext + Job(parent.coroutineContext[Job]))
    open fun close() = scope.cancel()
    /** Volume keys, when the setting is on. Returns whether the press was used. */
    open fun step(forward: Boolean): Boolean = false
}

class Toast(val text: String, val action: String? = null, val run: () -> Unit = {})

class Nav(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    val repo: Repo = (app as YetiApp).repo
    var tab by mutableStateOf(Tab.Stories)
    val stack = mutableStateListOf<Screen>()
    var toast by mutableStateOf<Toast?>(null)
    var sheet by mutableStateOf<Sheet?>(null)
    val feed = FeedState(this, viewModelScope)
    val search = SearchState(this, viewModelScope)

    init {
        repo.account.refresh()
        // Come back to the story you were on if Android reclaimed the app in the background.
        saved.get<String>("story")?.let { s ->
            runCatching { json.decodeFromString(Story.serializer(), s) }.getOrNull()?.let { openStory(it, article = saved["article"] ?: false) }
        }
    }

    private fun remember() {
        val s = stack.lastOrNull { it is StoryScreen } as? StoryScreen
        saved["story"] = s?.talk?.story?.let { json.encodeToString(Story.serializer(), it) }
        saved["article"] = s?.onArticle ?: false
    }

    fun push(s: Screen) { sheet = null; stack += s; remember() }
    fun pop() { stack.removeLastOrNull()?.let { if (it === guest) guest = null; it.close() }; remember() }

    fun openStory(story: Story, article: Boolean = repo.prefs.value.articleFirst, list: List<Story> = emptyList()) {
        if (article && story.url != null && repo.prefs.value.links == Links.Browser) openArticleOutside(story)
        else push(StoryScreen(this, viewModelScope, story.id, story, article && story.url != null, list))
    }

    fun openArticleOutside(story: Story) {
        sheet = null
        repo.scope.launch { repo.change(story) { it.copy(readAt = now()) } }
        openOutside(story.url!!)
    }

    fun openItem(id: Long) = push(StoryScreen(this, viewModelScope, id, null, false, emptyList()))

    fun replaceStory(story: Story, list: List<Story>) { pop(); openStory(story, list = list) }

    /** Every tapped link lands here: HN threads and articles stay inside Yeti. */
    fun openLink(url: String) {
        if (openHn(url)) return
        if (repo.prefs.value.links == Links.Browser) openOutside(url) else push(LinkScreen(this, viewModelScope, url))
    }

    /** Shows a Hacker News address in Yeti. Returns false for anything Yeti has no place for. */
    fun openHn(url: String): Boolean {
        when (val to = hnLink(url)) {
            null -> return false
            is HnLink.Item -> openItem(to.id)
            is HnLink.Person -> postsBy(to.name)
            is HnLink.Site -> searchFor("site:${to.host}")
            is HnLink.Section -> {
                home(Tab.Stories)
                feed.open(FeedQuery(to.feed).let { q -> if (to.day != null) q.copy(day = to.day) else q })
            }
        }
        return true
    }

    private fun home(to: Tab) { while (stack.isNotEmpty()) pop(); tab = to }

    fun searchFor(text: String) { home(Tab.Search); search.query = text; search.run() }

    /** The page another app sent us to. Back from it returns to that app. */
    var guest: Screen? = null; private set

    /** Called when the app leaves the screen, in case Android reclaims it. */
    fun savePlaces() { (stack.lastOrNull { it is StoryScreen } as? StoryScreen)?.savePlace(); stack.forEach { (it as? ReplyScreen)?.keep() }; remember() }

    fun openOutside(url: String) {
        val p = paletteOf(repo.prefs.value.shade)
        val bar = CustomTabColorSchemeParams.Builder().setToolbarColor(p.ground.toArgb()).setNavigationBarColor(p.ground.toArgb()).build()
        val intent = CustomTabsIntent.Builder().setDefaultColorSchemeParams(bar).setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
            .setShowTitle(true).build().intent.setData(Uri.parse(url))
        start(intent)
    }

    fun share(text: String) =
        start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

    /** Only the site's owner can claim its links automatically, so this opens the page where you can allow it. */
    fun openLinkSettings() {
        val app = getApplication<Application>()
        val page = if (android.os.Build.VERSION.SDK_INT >= 31) android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS
        else android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        start(Intent(page, Uri.parse("package:${app.packageName}")))
    }

    fun copy(text: String, done: String) {
        val app = getApplication<Application>()
        // Very long threads can exceed what the clipboard may carry between apps.
        runCatching { app.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Yeti", text)) }
            .onSuccess { say(done) }.onFailure { say("Too long for the clipboard") }
    }

    fun reply(parent: Long, thread: Long, who: String, html: String) =
        withLogin { push(ReplyScreen(this, viewModelScope, parent, thread, who, html)) }

    val scopeForPages: CoroutineScope get() = viewModelScope

    fun postsBy(name: String) {
        search.clear()
        search.set(comments = true)
        searchFor("by:$name")
    }

    fun submit() = withLogin { push(SubmitScreen(this, viewModelScope)) }

    fun findDiscussions(url: String) = searchFor(url)

    fun start(intent: Intent) {
        runCatching { getApplication<Application>().startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { say("No app can open that") }
    }

    fun say(text: String, action: String? = null, run: () -> Unit = {}) { toast = Toast(text, action, run) }

    /** Runs [then] straight away if logged in, or after a successful login. */
    fun withLogin(then: () -> Unit) {
        if (repo.account.user.value != null) then() else push(LoginScreen(viewModelScope, then))
    }

    fun vote(id: Long) = withLogin {
        val up = id !in repo.votes.value
        viewModelScope.launch {
            attempt(this@Nav) { repo.vote(id, up); say(if (up) "Upvoted" else "Vote removed") }
        }
    }

    fun toggleSaved(story: Story) = say(if (repo.toggleSaved(story)) "Saved for offline too" else "Removed from saved")

    fun onIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> if (intent.dataString?.let(::openHn) == true) guest = stack.lastOrNull()
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val url = Regex("https?://\\S+").find(text)?.value
                val id = url?.let(::hnItemId)
                if (id != null) openItem(id) else findDiscussions(url ?: text)
            }
        }
    }

    fun volume(forward: Boolean): Boolean =
        repo.prefs.value.volumeKeys && sheet == null && stack.lastOrNull()?.step(forward) == true

    override fun onCleared() { stack.forEach { it.close() } }
}

/** Runs a posting action and says plainly what went wrong; an expired session sends you to log in. */
suspend fun attempt(nav: Nav, block: suspend () -> Unit): Boolean = try {
    block(); true
} catch (e: NeedsLogin) {
    nav.repo.account.logOut()
    nav.push(LoginScreen(nav.viewModelScope) {})
    nav.say("Your session ended. Log in again")
    false
} catch (e: java.io.IOException) {
    nav.say(plain(e)); false
}

fun plain(e: Throwable): String = when (e) {
    is NotReadable -> e.message!!
    is HttpError -> if (e.code == 404) "That isn't on Hacker News" else "Hacker News answered with an error (${e.code})"
    is java.net.UnknownHostException, is java.net.ConnectException -> "No connection"
    is java.net.SocketTimeoutException -> "The connection timed out"
    else -> e.message?.takeIf { it.length < 170 } ?: "Something went wrong"
}

fun threadUrl(id: Long) = "https://news.ycombinator.com/item?id=$id"

/** A discussion as plain text, with replies indented: handy for notes, or for pasting into an assistant. */
fun threadText(d: Discussion): String = buildString {
    fun plain(html: String) = org.jsoup.Jsoup.parseBodyFragment(html.replace("<p>", "\n<p>")).body().wholeText().trim()
    appendLine(d.story.title)
    d.story.url?.let(::appendLine)
    appendLine(threadUrl(d.story.id))
    d.story.text?.let { appendLine(); appendLine(plain(it)) }
    d.comments.forEach { c ->
        if (c.by == null) return@forEach
        val pad = "  ".repeat(c.depth)
        appendLine()
        appendLine("$pad${c.by}:")
        plain(c.html).lines().filter { it.isNotBlank() }.forEach { appendLine(pad + it) }
    }
}
