package app.yeti

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.yeti.data.*
import app.yeti.ui.annotate
import app.yeti.ui.threadText
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogicTest {
    private val hn = FakeHn()
    private val repo by lazy { hn.repo(ApplicationProvider.getApplicationContext<Context>()) }
    @After fun stop() { hn.server.shutdown() }

    @Test fun threadsKeepHackerNewsOrderAndShape() = runBlocking {
        val d = repo.api.discussion(9001)
        assertEquals(17, d.comments.size)
        val tops = d.comments.filter { it.depth == 0 }
        assertEquals(listOf("rolf_m", "starhopper", "gearhead84", "skeptic_tank", "lowtide"), tops.map { it.by })
        // Sizes let a collapsed branch be skipped in one hop.
        var i = 0; val walked = ArrayList<Long>()
        while (i < d.comments.size) { walked += d.comments[i].id; i += d.comments[i].size + 1 }
        assertEquals(tops.map { it.id }, walked)
    }

    @Test fun threadsLoadWithoutAlgolia() = runBlocking {
        val whole = repo.api.discussion(9001).comments.map { it.id }
        hn.algoliaDown = true
        assertEquals(whole, repo.api.discussion(9001).comments.map { it.id })
    }

    @Test fun commentLinksFindTheirStory() = runBlocking { assertEquals(9001L, repo.api.rootOf(repo.api.discussion(9001).comments[4].id)) }

    @Test fun newCommentsAreTheOnesSinceYourLastVisit() = runBlocking {
        val d = repo.api.discussion(9001)
        val early = d.copy(comments = d.comments.dropLast(3))
        val lastSeen = early.comments.maxOf { it.id }
        assertEquals("a first visit marks nothing", 0L, repo.visit(early))
        assertEquals("still the same visit", 0L, repo.visit(d))
        repo.store.update(d.story) { it.copy(maxId = lastSeen, visitedAt = now() - 3600) }
        assertEquals(lastSeen, repo.visit(d))
        assertEquals("reopening keeps the marks", lastSeen, repo.visit(d))
    }

    @Test fun searchIsNewestFirstByDefaultAndCanRank() = runBlocking {
        repo.api.searchStories("rust", "story", newest = true, since = null, page = 0)
        assertTrue(hn.asked.last().startsWith("/a/search_by_date?"))
        repo.api.searchStories("rust", "story", newest = false, since = 5, page = 1)
        assertTrue(hn.asked.last(), hn.asked.last().startsWith("/a/search?") && "created_at_i" in hn.asked.last() && "page=1" in hn.asked.last())
    }

    @Test fun oneBrokenStoryDoesNotEmptyTheListButAnOutageIsAnError() {
        runBlocking { assertEquals(1, repo.api.stories(listOf(9001, 123456)).size) }
        hn.down = true
        assertThrows(HttpError::class.java) { runBlocking { repo.api.stories(listOf(9001, 9002)) } }
    }

    @Test fun aWifiLoginPageIsAnErrorAndNotACrash() {
        hn.portal = true
        listOf<suspend () -> Any>({ repo.api.ids(Feed.Top) }, { repo.api.stories(listOf(9001)) }, { repo.api.rising(now()) }, { repo.api.discussion(9001) }).forEach { ask ->
            assertThrows(java.io.IOException::class.java) { runBlocking { ask() } }
        }
    }

    @Test fun plainTextStopsAtALimit() = runBlocking {
        hn.article = { okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "text/plain").setChunkedBody("x".repeat(9_000_000), 65_536) }
        assertEquals(200_000, (repo.reader.fetch("https://rfc.example/1.txt").blocks.single() as Block.Code).text.length)
    }

    @Test fun sitesMatchWholeNamesAndTheirPaths() {
        fun from(url: String, site: String) = Story(1, "", url).isFrom(site)
        assertTrue(from("https://www.lwn.net/a", "lwn.net")); assertTrue(from("https://blog.lwn.net", "lwn.net"))
        assertFalse("not the end of another name", from("https://netflix.com/a", "x.com"))
        assertTrue(from("https://github.com/Merkoba/yeti?tab=readme", "github.com/merkoba")); assertTrue(from("https://github.com/merkoba", "github.com/merkoba/"))
        assertFalse(from("https://github.com/merkobas/x", "github.com/merkoba")); assertFalse(from("https://github.com", "github.com/merkoba"))
    }

    @Test fun offlineCopiesSurviveAndPruningSparesSavedStories() = runBlocking {
        val a = repo.discussion(9001); repo.discussion(9200)
        repo.store.update(a.story) { it.copy(savedAt = now()) }
        repo.store.prune(-1)
        assertEquals(a, repo.cachedDiscussion(9001))
        assertNull(repo.cachedDiscussion(9200))
    }

    @Test fun readerFindsTheArticleAndNothingElse() {
        val a = Reader.extract(Jsoup.parse(FakeHn.read("hn/article.html"), "https://plotterlab.example/night-sky"), "https://plotterlab.example/night-sky")
        assertEquals("I taught a 1984 plotter to draw the night sky", a.title)
        assertEquals("Ines Kwell", a.byline)
        val all = a.blocks.toString()
        listOf("cookies", "Copyright", "You may also like", "About").forEach { assertFalse(it, it in all) }
        assertTrue(a.blocks.first().toString(), a.blocks.first() is Block.Para)
        assertEquals(2, a.blocks.count { it is Block.Heading })
        assertEquals(3, a.blocks.count { it is Block.Item })
        assertEquals(1, a.blocks.count { it is Block.Quote })
        assertTrue(a.blocks.filterIsInstance<Block.Code>().single().text.lines().size == 4)
    }

    @Test fun articleLinksPointAtTheirOwnSite() {
        val text = "Long enough to count as an article, with commas, clauses, and so on. ".repeat(6)
        val a = Reader.extract(Jsoup.parse("<title>Site - A headline to remember</title><article><h1>A headline to remember</h1><p>$text<a href='/b'>next</a> <a href='#top'>up</a></p></article>", "https://x.example/a"), "https://x.example/a")
        assertTrue(a.blocks.toString(), a.blocks.size == 1 && "https://x.example/b" in a.blocks.toString() && "#top" !in a.blocks.toString())
    }

    @Test fun readerRefusesPagesWithNoText() {
        assertThrows(NotReadable::class.java) { Reader.extract(Jsoup.parse("<div id=app></div><p>Enable JavaScript</p>"), "https://x.example") }
    }

    @Test fun commentsSplitIntoTextQuotesAndCode() {
        val b = Reader.comment("First &amp; foremost<p>&gt; a quoted line<p>See <a href=\"https:&#x2F;&#x2F;a.example&#x2F;b\">this</a><p><pre><code>if (a &lt; b) {\n  go()\n}</code></pre>")
        assertEquals(listOf(Block.Para::class, Block.Quote::class, Block.Para::class, Block.Code::class), b.map { it::class })
        assertEquals("if (a < b) {\n  go()\n}", (b[3] as Block.Code).text)
        var opened = ""
        val t = annotate((b[2] as Block.Para).html, Color.Red, Color.Black) { opened = it }
        assertEquals("See this", t.text)
        val link = t.getLinkAnnotations(0, t.length).single().item as androidx.compose.ui.text.LinkAnnotation.Clickable
        link.linkInteractionListener!!.onClick(link)
        assertEquals("https://a.example/b", opened)
    }

    @Test fun jobPostsAreParsedAndFiltered() = runBlocking {
        val posts = Hiring.posts(repo.api.discussion(9200), Board.Hiring)
        assertEquals("Northwind Instruments", posts[0].heading)
        assertEquals(listOf("Embedded Engineer", "Lisbon or REMOTE (EU)", "Full-time", "€70k-€95k"), posts[0].tags)
        fun find(q: String) = posts.filter { Hiring.Filter(q).accepts(it.haystack) }.map { it.heading }
        assertEquals(listOf("Northwind Instruments", "Quarry Labs"), find("rust"))
        assertEquals("go is a word, not a prefix", listOf("Tidepool"), find("go"))
        assertEquals(listOf("Northwind Instruments", "Lantern"), find("remote -crypto"))
        assertEquals(listOf("Quarry Labs"), find("intern/interns/internship"))
        assertEquals(listOf("Foldwise"), find("\"site reliability\""))
        assertEquals(5, find("").size)
        assertEquals(5, find("\" -").size)
    }

    @Test fun jobSeekersAreReadByTheirFields() {
        val c = Comment(1, "x", 0, "Location: Porto, Portugal<p>Remote: Yes<p>Willing to relocate: No<p>Technologies: Kotlin, Rust<p>Email: me at x.example", 0, 0, 0)
        val p = Hiring.parse(c, Board.Seeking)
        assertEquals("Kotlin, Rust", p.heading)
        assertEquals(listOf("Porto, Portugal", "Remote: Yes", "Relocate: No"), p.tags)
    }

    @Test fun votingAndReplyingUseTheSitesOwnForms() = runBlocking {
        assertThrows(NeedsLogin::class.java) { runBlocking { repo.account.vote(9100, true) } }
        hn.cookie = "user=ada&s3cret"
        repo.account.refresh()
        assertEquals("ada", repo.account.user.value)
        repo.vote(9100, true)
        assertTrue("auth=abc" in hn.asked.last())
        assertTrue(9100L in repo.votes.value)
        repo.account.reply(9100, "Hello & thanks")
        assertEquals("/hn/comment?parent=9100&hmac=h4sh&text=Hello%20%26%20thanks", hn.posted.single())
    }

    @Test fun copiedThreadsReadAsText() = runBlocking {
        val t = threadText(repo.api.discussion(9001))
        assertTrue("https://news.ycombinator.com/item?id=9001" in t)
        assertTrue("\n  inkwell:\n  That's a lovely trick." in t)
    }

    @Test fun hackerNewsAddressesHaveAPlaceInYeti() {
        val hn = "https://news.ycombinator.com"
        assertEquals(HnLink.Item(7), hnLink("$hn/item?id=7"))
        assertEquals(HnLink.Section(Feed.Top), hnLink(hn)); assertEquals(HnLink.Section(Feed.Top), hnLink("$hn/"))
        assertEquals(HnLink.Section(Feed.New), hnLink("http://news.ycombinator.com/newest?next=1"))
        assertEquals(HnLink.Section(Feed.Archive, java.time.LocalDate.of(2020, 2, 29)), hnLink("$hn/front?day=2020-02-29"))
        assertEquals(HnLink.Person("pg"), hnLink("$hn/user?id=pg"))
        assertEquals(HnLink.Site("lwn.net"), hnLink("$hn/from?site=lwn.net"))
        listOf("$hn/login", "$hn/user", "$hn/user?id=%zz", "https://example.com/news", "https://web.archive.org/web/2020/$hn/item?id=7").forEach { assertNull(it, hnLink(it)) }
    }

    @Test fun foldsAreKeptPerStory() {
        repo.store.setFolds(1, listOf(5, 6)); repo.store.setFolds(2, listOf(9)); repo.store.setFolds(2, emptyList())
        assertEquals(setOf(5L, 6L), repo.store.folds(1)); assertEquals(emptySet<Long>(), repo.store.folds(2))
    }

    @Test fun updatingFromVersionOneKeepsYourStories() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        // Not through the repo, whose background cleanup could reopen the old store and upgrade it at the same time.
        Store(app).use { old ->
            old.update(Story(5, "Kept")) { it.copy(savedAt = 1) }
            old.writableDatabase.apply { execSQL("DROP TABLE fold"); version = 1 }
        }

        val again = Store(app)
        again.setFolds(5, listOf(8))
        assertEquals("Kept", again.saved().single().story.title); assertEquals(setOf(8L), again.folds(5))
    }

    @Test fun hackerNewsLinksAreRecognised() {
        assertEquals(42L, hnItemId("https://news.ycombinator.com/item?id=42#43"))
        assertEquals(42L, hnItemId("see http://news.ycombinator.com/item?p=2&id=42"))
        assertEquals(42L, hnItemId("news.ycombinator.com/item?id=42"))
        assertNull(hnItemId("https://news.ycombinator.com/user?id=42"))
        assertNull(hnItemId("https://x.example/?to=https://news.ycombinator.com/item?id=42"))
        assertEquals("example.com", hostOf("https://www.Example.com/a|b?q=1 2"))
    }
}
