package app.yeti.data

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

data class FeedQuery(val feed: Feed, val span: Span = Span.Away, val day: LocalDate = LocalDate.now(ZoneOffset.UTC).minusYears(1)) {
    val key get() = when (feed) { Feed.Missed -> "Missed-$span"; Feed.Archive -> "Archive-$day"; else -> feed.name }
}

/** A list as it was at [at], with the ids that haven't been loaded yet. */
@Serializable
data class FeedPage(val stories: List<Story>, val rest: List<Long>, val at: Long)

/** Progress of a "take it offline" run. */
data class Packing(val done: Int, val total: Int)

class Repo(
    context: Context,
    val http: OkHttpClient = client(),
    val api: Api = Api(http),
    val account: Account = Account(http, WebCookies()),
    val reader: Reader = Reader(http),
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store = Store(context)
    val prefs = Prefs(context)

    /** Bumped whenever a story is read, saved or hidden, so lists can refresh their marks. */
    val changes = MutableStateFlow(0)
    val votes = MutableStateFlow<Set<Long>>(emptySet())
    val packing = MutableStateFlow<Packing?>(null)

    init {
        scope.launch {
            votes.value = store.voted()
            runCatching { store.prune(21) }
        }
    }

    // --- Sessions --------------------------------------------------------------------------

    fun onForeground() = prefs.edit { s ->
        val t = now()
        when {
            s.lastSeen == 0L -> s.copy(lastSeen = t, awaySince = t - Span.Day.seconds)
            // A quick hop to another app isn't "being away".
            t - s.lastSeen > 2 * 3600 -> s.copy(lastSeen = t, awaySince = s.lastSeen)
            else -> s
        }
    }

    fun onBackground() = prefs.edit { it.copy(lastSeen = now()) }

    // --- Feeds -----------------------------------------------------------------------------

    fun cachedFeed(q: FeedQuery): FeedPage? = store.get("feed", q.key, FeedPage.serializer())

    suspend fun feed(q: FeedQuery): FeedPage = withContext(Dispatchers.IO) {
        val t = now()
        val (stories, rest) = when (q.feed) {
            Feed.Rising -> api.rising(t) to emptyList()
            Feed.Missed -> {
                val from = if (q.span == Span.Away) prefs.value.awaySince else t - q.span.seconds
                val floor = when (q.span) { Span.Away, Span.Day -> 40; Span.Week -> 100; Span.Month -> 200; Span.Year -> 500 }
                val all = api.range(from, t, floor, hits = 200)
                val known = store.memories(all.map { it.id })
                all.filter { known[it.id]?.readAt.let { r -> r == null || r == 0L } }.sortedByDescending { it.points }.take(80) to emptyList()
            }
            Feed.Archive -> {
                val start = q.day.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
                api.range(start, start + 86_400, 5, hits = 200).sortedByDescending { it.points }.take(90) to emptyList()
            }
            else -> {
                val ids = api.ids(q.feed)
                api.stories(ids.take(PAGE)) to ids.drop(PAGE)
            }
        }
        FeedPage(stories, rest, t).also { keepFeed(q, it) }
    }

    suspend fun hiringThreads(refresh: Boolean): List<Story> = withContext(Dispatchers.IO) {
        val cached = store.get("hiring", "threads", FeedPage.serializer())
        // Threads appear on the first weekday of the month, so the index only needs a daily look.
        if (cached != null && !refresh && now() - cached.at < 86_400) return@withContext cached.stories
        try {
            api.hiringThreads().also { store.put("hiring", "threads", FeedPage.serializer(), FeedPage(it, emptyList(), now())) }
        } catch (e: IOException) { cached?.stories ?: throw e }
    }

    fun keepFeed(q: FeedQuery, page: FeedPage) = store.put("feed", q.key, FeedPage.serializer(), page)

    // --- Discussions and articles ----------------------------------------------------------

    fun cachedDiscussion(id: Long): Discussion? = store.get("thread", "$id", Discussion.serializer())

    suspend fun discussion(id: Long): Discussion = withContext(Dispatchers.IO) {
        api.discussion(id).also { store.put("thread", "$id", Discussion.serializer(), it) }
    }

    fun cachedArticle(url: String): Article? = store.get("article", url, Article.serializer())

    suspend fun article(url: String): Article = withContext(Dispatchers.IO) {
        cachedArticle(url) ?: reader.fetch(url).also { store.put("article", url, Article.serializer(), it) }
    }

    /** Records a visit and returns the id above which comments are new to you (0 on a first visit). */
    fun visit(d: Discussion): Long {
        val t = now()
        val top = d.comments.maxOfOrNull { it.id } ?: 0
        val m = store.update(d.story) { m ->
            // Reopening within ten minutes is the same visit, so what was new stays marked.
            val base = if (m.maxId > 0 && t - m.visitedAt > 600) m.maxId else m.baseId
            m.copy(story = d.story, readAt = t, visitedAt = t, baseId = base, maxId = maxOf(top, m.maxId), seenCount = d.story.comments)
        }
        changes.update { it + 1 }
        return m.baseId
    }

    fun change(story: Story, edit: (Memory) -> Memory) {
        store.update(story, edit)
        changes.update { it + 1 }
    }

    fun toggleSaved(story: Story): Boolean {
        val m = store.update(story) { it.copy(savedAt = if (it.savedAt > 0) 0 else now()) }
        changes.update { it + 1 }
        if (m.savedAt > 0) scope.launch { pack(listOf(story), quiet = true) }
        return m.savedAt > 0
    }

    // --- Offline ---------------------------------------------------------------------------

    /** Downloads discussions and articles so they open with no connection. */
    suspend fun pack(stories: List<Story>, quiet: Boolean = false) = withContext(Dispatchers.IO) {
        if (!quiet) packing.value = Packing(0, stories.size)
        var done = 0
        try {
            stories.chunked(3).forEach { group ->
                group.map { s ->
                    launch {
                        try {
                            val old = cachedDiscussion(s.id)
                            if (old == null || old.story.comments < s.comments) discussion(s.id)
                            s.url?.let { article(it) }
                        } catch (_: IOException) {
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }.joinAll()
                done += group.size
                if (!quiet) packing.value = Packing(done, stories.size)
            }
        } finally {
            if (!quiet) packing.value = null
        }
    }

    suspend fun vote(id: Long, up: Boolean) {
        account.vote(id, up)
        withContext(Dispatchers.IO) { store.setVoted(id, up) }
        votes.update { if (up) it + id else it - id }
    }

    companion object {
        const val PAGE = 30
        fun client(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 32; maxRequests = 64 })
            .build()
    }
}
