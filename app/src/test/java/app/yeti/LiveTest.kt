package app.yeti

import app.yeti.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Checks the real services still answer the way Yeti expects. Skipped unless LIVE is set. */
class LiveTest {
    private val http = Repo.client()
    private val api = Api(http)
    @Before fun only() = assumeTrue(System.getenv("LIVE") != null)

    @Test fun everySectionLoads() = runBlocking {
        for (f in listOf(Feed.Top, Feed.New, Feed.Best, Feed.Ask, Feed.Show, Feed.Jobs)) {
            val s = api.stories(api.ids(f).take(10)); println("$f: ${s.size}  ${s.firstOrNull()?.title}"); assertTrue(f.name, s.isNotEmpty())
        }
        val r = api.rising(now()); println("Rising: ${r.size}"); r.take(3).forEach { println("  ${it.points} ${ (now() - it.time) / 60}m ${it.title}") }; assertTrue(r.isNotEmpty())
        val old = api.range(1_400_000_000, 1_400_086_400, 5); println("Archive: ${old.size}"); assertTrue(old.isNotEmpty())
    }

    @Test fun searchIsNewestFirst() = runBlocking {
        val s = api.searchStories("sqlite", "story", newest = true, since = null, page = 0)
        assertEquals(s.map { it.time }.sortedDescending(), s.map { it.time }); assertTrue(s.size > 10)
        assertTrue(api.searchComments("", "comment,author_pg", true, null, 0).all { it.by == "pg" })
        assertTrue(api.discussionsOf("https://www.sqlite.org/appfileformat.html").isNotEmpty())
    }

    @Test fun aBusyThreadIsCompleteAndRanked() = runBlocking {
        val busy = api.stories(api.ids(Feed.Top).take(30)).maxBy { it.comments }
        val t = System.nanoTime(); val d = api.discussion(busy.id)
        println("${busy.title}: ${d.comments.size} of ${busy.comments} comments in ${(System.nanoTime() - t) / 1_000_000} ms")
        assertTrue(d.comments.size > busy.comments * .8)
        val shown = api.discussion(busy.id).comments.filter { it.depth == 0 }.map { it.id }
        assertEquals(shown.size, shown.toSet().size)
    }

    @Test fun hiringThreadsParse() = runBlocking {
        val threads = api.hiringThreads()
        for (b in Board.entries) {
            val t = threads.first { b.matches(it.title) }
            val posts = Hiring.posts(api.discussion(t.id), b)
            println("${t.title}: ${posts.size} posts, ${posts.count { it.tags.isNotEmpty() }} with tags"); posts.take(3).forEach { println("  ${it.heading.take(60)} ${it.tags.take(3)}") }
        }
        assertTrue(threads.count { Board.Hiring.matches(it.title) } > 50)
    }

    @Test fun readerHandlesRealPages() = runBlocking {
        for (url in listOf("https://nodejs.org/en/blog/announcements/v20-release-announce", "https://commons.wikimedia.org/wiki/Commons:Welcome")) {
            val a = Reader(http).fetch(url)
            println("${a.title}: ${a.words} words, ${a.blocks.groupingBy { it::class.simpleName }.eachCount()}"); a.blocks.take(6).forEach { println("  ${it.toString().take(150)}") }
            assertTrue(url, a.words > 200)
        }
    }
}
