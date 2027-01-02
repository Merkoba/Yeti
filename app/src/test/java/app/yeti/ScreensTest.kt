package app.yeti

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.yeti.data.*
import app.yeti.ui.Nav
import app.yeti.ui.Sheet
import app.yeti.ui.StoryScreen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drives the real app against [FakeHn] and leaves pictures of it in app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ScreensTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val hn = FakeHn()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as YetiApp

    @Before fun open() {
        app.makeRepo = { hn.repo(app) }
    }
    @After fun close() { scenario.close(); hn.server.shutdown() }

    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java); see("append-only") }
    private fun see(text: String) = try {
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) { shot("failed"); throw AssertionError("never saw \"$text\"; last requests: ${hn.asked.takeLast(4)}", e) }
    private fun shot(name: String) { rule.waitForIdle(); rule.onAllNodes(isRoot()).onLast().captureRoboImage("build/screens/$name.png") }
    private fun tap(text: String) = rule.onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
    private fun press(label: String) = rule.onNodeWithContentDescription(label).performClick()

    @Test fun readingAStoryFromListToDiscussion() {
        launch(); shot("1-stories")
        tap("1984 plotter"); see("banana box"); shot("2-article")
        rule.onNode(hasText("Discussion") and hasClickAction()).performClick()
        see("pen pressure"); shot("3-discussion")

        press("Next"); press("Next"); rule.waitForIdle()
        see("2/5")
        rule.onNodeWithText("threads  2/5").performClick(); rule.waitForIdle(); shot("4-lenses")
        rule.onNode(hasText("Links") and hasClickAction()).performClick()
        see("links  1/1")

        press("Copy thread link"); see("Thread link copied")
        val clip = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text
        assertEquals("https://news.ycombinator.com/item?id=9001", clip.toString())

        press("Back"); see("append-only")
        rule.onNodeWithText("Library").performClick(); rule.onNodeWithText("Read").performClick(); see("read just now")
    }

    @Test fun onlyHoldingFoldsACommentAndTappingUnfoldsIt() {
        launch()
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        val first = { rule.onNodeWithText("The part about pen pressure", substring = true) }
        val reply = { rule.onAllNodes(hasText("That's a lovely trick", substring = true)) }

        first().performTouchInput { click() }
        reply().onFirst().performTouchInput { click() }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        rule.onAllNodesWithText("+5").assertCountEquals(0); reply().assertCountEquals(1)

        first().performTouchInput { longClick() }; see("Fold this thread"); shot("16-hold")
        rule.onNodeWithText("Fold this thread").performScrollTo().performClick(); see("+5"); shot("5-collapsed")
        reply().assertCountEquals(0)

        rule.waitUntil(5000) { rule.onAllNodesWithText("Copy comment link").fetchSemanticsNodes().isEmpty() }
        first().performTouchInput { click() }; see("That's a lovely trick")
    }

    @Test fun listsNeverRefreshOnTheirOwn() {
        launch()
        val before = hn.asked.size
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        rule.onNodeWithText("Library").performClick(); rule.onNodeWithText("Stories").performClick(); rule.waitForIdle()
        rule.onNode(hasText("Show") and hasClickAction()).performClick(); rule.waitForIdle()
        see("append-only")
        val afterShow = hn.asked.size
        assertTrue(afterShow > before)
        rule.onNode(hasText("Top") and hasClickAction()).performClick(); see("append-only")
        assertEquals("coming back to a loaded list costs nothing", afterShow, hn.asked.size)
        rule.onAllNodes(hasClickAction() and hasContentDescription("Refresh")).onFirst().performClick()
        rule.waitUntil(5000) { hn.asked.size > afterShow }
    }

    @Test fun hiringBoard() {
        launch()
        rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText("Hiring"))
        rule.onNode(hasText("Hiring") and hasClickAction()).performClick(); see("Northwind")
        rule.onNode(hasSetTextAction()).performTextInput("rust")
        see("2 of 5 posts")
        rule.onAllNodes(hasText("Northwind", substring = true)).onFirst().performClick(); see("weather buoys"); shot("6-hiring")
    }

    @Test fun slowSearchesStillOpenAtTheTop() {
        launch(); hn.searchDelay = 3000
        rule.onNodeWithText("Search").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("plotter"); rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitUntil(1400) { rule.onAllNodesWithContentDescription("Loading").fetchSemanticsNodes().isNotEmpty() }
        shot("15-loading"); see("Writing a compiler"); rule.onAllNodesWithText("Show HN: I taught a 1984 plotter", substring = true).onFirst().assertIsDisplayed()
    }

    private fun nav(): Nav { var n: Nav? = null; scenario.onActivity { n = androidx.lifecycle.ViewModelProvider(it)[Nav::class.java] }; return n!! }

    @Test fun changingASearchWhileItRunsDoesNotClaimThereIsNothing() {
        launch(); hn.searchDelay = 2000
        rule.onNodeWithText("Search").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("plotter"); rule.onNode(hasSetTextAction()).performImeAction(); rule.waitForIdle()
        rule.onNodeWithText("Best match").performClick(); Thread.sleep(300); rule.waitForIdle()
        rule.onAllNodesWithText("No results").assertCountEquals(0); assertTrue(nav().search.loading)
        see("Writing a compiler"); assertFalse(nav().search.loading)
    }

    @Test fun aFailedArticleCanBeTriedAgainAndIsNotHeldAgainstTheSite() {
        launch(); hn.article = { okhttp3.mockwebserver.MockResponse().setResponseCode(503) }
        tap("1984 plotter"); see("Try again"); shot("17-article-failed")
        hn.article = null; tap("Try again"); see("banana box")
        assertEquals(emptySet<String>(), app.repo.prefs.value.webHosts)
    }

    @Test fun longPlainTextCanBeShown() {
        launch(); hn.article = { okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "text/plain").setBody((1..8000).joinToString("\n") { "$it some of a long RFC" }) }
        tap("1984 plotter"); see("1 some of a long RFC"); shot("18-plain")
    }

    @Test fun webPagesRestWhenYouLeaveTheApp() {
        launch(); tap("1984 plotter"); see("banana box"); press("Original page")
        val page = org.robolectric.Shadows.shadowOf(webPage())
        scenario.onActivity { webPage(it).dispatchWindowVisibilityChanged(android.view.View.GONE) }; assertTrue(page.wasOnPauseCalled())
        scenario.onActivity { webPage(it).dispatchWindowVisibilityChanged(android.view.View.VISIBLE) }; assertTrue(page.wasOnResumeCalled())
    }

    @Test fun aHalfWrittenReplyIsKeptWhenYouLeaveTheApp() {
        hn.cookie = "user=ada&x"
        launch(); val nav = nav()
        scenario.onActivity { nav.reply(9100, 9001, "rolf_m", "hi") }; see("Quote it")
        rule.onNode(hasSetTextAction()).performTextInput("Half a thought")
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        rule.waitUntil(5000) { app.repo.store.draft("reply-9100") == "Half a thought" }
    }

    @Test fun commentActionsFollowTheCommentThroughARefresh() {
        launch()
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        val nav = nav(); val talk = (nav.stack.last() as StoryScreen).talk
        val last = talk.comments.last()
        scenario.onActivity { nav.sheet = Sheet.OnComment(talk, last.id) }; see("More from ${last.by}")
        hn.gone += talk.comments.first().id
        scenario.onActivity { talk.refresh() }
        rule.waitUntil(5000) { rule.waitForIdle(); talk.comments.size < 17 }
        see("More from ${last.by}")
    }

    @Test fun searchPeekLibraryAndSettings() {
        launch()
        rule.onNodeWithText("A field guide to undersea cable repair ships").performTouchInput { longClick() }
        see("Read the article"); shot("7-peek")
        rule.onNodeWithText("Save").performClick(); see("Saved for offline too")
        rule.onNodeWithText("Search").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("plotter"); rule.onNode(hasSetTextAction()).performImeAction()
        see("1984 plotter"); shot("8-search")
        assertTrue(hn.asked.any { it.startsWith("/a/search_by_date?query=plotter") })
        rule.onNodeWithText("Library").performClick(); see("undersea"); shot("9-library")
        rule.onNodeWithText("Settings").performClick(); see("Text size"); shot("10-settings"); rule.onNodeWithText("Open Hacker News links in Yeti").performScrollTo(); shot("14-links")
        press("Articles: Hyperlegible"); press("Titles and comments: System"); rule.onNodeWithText("Dusk").performClick()
        assertEquals(listOf(Face.Hyperlegible, Face.System, Shade.Dusk), app.repo.prefs.value.let { listOf(it.face, it.talkFace, it.shade) })
        rule.onNodeWithContentDescription("The yeti, asleep").performScrollTo().performClick(); shot("11-yeti")
    }

    @Test fun volumeKeysStepAndOutagesAreExplained() {
        launch()
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        scenario.onActivity { assertTrue(it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN))) }
        see("1/5")
        press("Back"); see("append-only")
        hn.down = true
        rule.onNode(hasText("Best") and hasClickAction()).performClick(); see("Try again"); shot("12-outage")
    }

    @Test fun foldsLastAndTheStepperFoldsTheThreadYouAreIn() {
        launch()
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        press("Next"); see("1/5"); press("Fold this thread"); see("+5"); shot("5-folded")
        press("Back"); see("append-only")
        rule.onNodeWithContentDescription("17 comments").performClick(); see("+5")
    }

    @Test fun linksOpenWhereYouChose() {
        launch()
        tap("1984 plotter"); see("banana box")
        app.repo.prefs.edit { it.copy(links = Links.Browser) }
        press("Back"); see("append-only")
        tap("1984 plotter"); rule.waitForIdle()
        val sent = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        assertEquals("https://plotterlab.example/night-sky", sent.dataString)
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        rule.onNodeWithContentDescription("Open article in browser").assertExists()
        rule.onAllNodes(hasText("Article") and hasClickAction()).assertCountEquals(0)
    }

    @Test fun aLinkFromAnotherAppOpensAndBackReturnsThere() {
        val link = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://news.ycombinator.com/item?id=9100")).setClass(app, MainActivity::class.java)
        scenario = ActivityScenario.launch(link); see("pen pressure")
        scenario.onActivity { a ->
            assertTrue(a.packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://news.ycombinator.com/newest")), 0).isNotEmpty())
            a.onBackPressedDispatcher.onBackPressed()
            assertFalse("the app stays alive behind the one you came from", a.isFinishing)
        }
        see("append-only")
    }

    @Test fun nothingHappensWhenAScrollDriftsSideways() {
        launch()
        rule.onNodeWithText("The quiet elegance of append-only logs").performTouchInput { swipeRight() }
        rule.onNodeWithText("The quiet elegance of append-only logs").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        rule.onNodeWithText("The quiet elegance of append-only logs").assertExists()
        assertNull(app.repo.store.memory(9002))
        tap("1984 plotter"); see("banana box")
        rule.onNodeWithText("The machine arrived in a banana box", substring = true).performTouchInput { swipeLeft() }
        rule.waitForIdle()
        rule.onNode(hasText("Article") and hasClickAction()).assertIsSelected()
        rule.onNode(hasText("Discussion") and hasClickAction()).performClick(); see("pen pressure")
        rule.onNodeWithText("The part about pen pressure", substring = true).performTouchInput { swipeRight() }
        rule.waitForIdle(); rule.onAllNodesWithText("+5").assertCountEquals(0)
        // A slanted drag still scrolls.
        val list = (rule.onAllNodes(hasScrollToIndexAction()).onLast())
        val before = list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        rule.onNodeWithText("The part about pen pressure", substring = true).performTouchInput { swipe(bottomLeft, topRight - androidx.compose.ui.geometry.Offset(0f, 400f), 300) }
        rule.waitForIdle()
        assertTrue(list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value() > before)
        rule.onAllNodesWithText("+5").assertCountEquals(0)
    }

    @Test fun savingAndHidingHaveButtons() {
        launch()
        rule.onNodeWithText("Fonts that survive a photocopier").performTouchInput { longClick() }
        see("Read the article"); rule.onNodeWithText("Hide").performScrollTo().performClick(); see("Hidden")
        rule.onAllNodesWithText("Fonts that survive a photocopier").assertCountEquals(0)
        rule.onNodeWithText("Undo").performClick(); see("Fonts that survive")
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        press("Save"); see("Saved for offline too"); shot("3-discussion")
        rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("Remove from saved").fetchSemanticsNodes().isNotEmpty() }
    }

    @Config(shadows = [NoMagnifier::class])
    @Test fun stoppingAScrollNeverSelectsText() {
        launch(); tap("1984 plotter"); see("banana box")
        val handles = SemanticsMatcher("selection handle") { n -> n.config.any { it.key.name == "SelectionHandleInfo" } }
        val page = { rule.onAllNodes(hasScrollToIndexAction()).onLast() }
        rule.mainClock.autoAdvance = false
        fun hold() { page().performTouchInput { down(center) }; repeat(70) { rule.mainClock.advanceTimeByFrame() }; }
        fun lift() { page().performTouchInput { up() }; repeat(10) { rule.mainClock.advanceTimeByFrame() } }

        page().performTouchInput { swipe(center, center - androidx.compose.ui.geometry.Offset(0f, 300f), 60) }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        hold(); assertEquals("a touch that stops a scroll", 0, rule.onAllNodes(handles).fetchSemanticsNodes().size); lift()

        // The same touch on a page at rest does select.
        repeat(60) { rule.mainClock.advanceTimeByFrame() }
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        hold(); lift(); assertTrue("a deliberate long press", rule.onAllNodes(handles).fetchSemanticsNodes().isNotEmpty())
        rule.mainClock.autoAdvance = true
    }

    private fun webPage(activity: android.app.Activity): app.yeti.ui.WebPage {
        fun find(v: android.view.View): app.yeti.ui.WebPage? =
            v as? app.yeti.ui.WebPage ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }

        return find(activity.window.decorView)!!
    }

    private fun webPage(): app.yeti.ui.WebPage {
        var page: app.yeti.ui.WebPage? = null
        rule.waitForIdle()
        scenario.onActivity { page = webPage(it) }
        return page!!
    }

    @Test fun webPagesIgnoreStoppingTouchesAndSurviveACrash() {
        launch(); tap("1984 plotter"); see("banana box"); press("Original page")
        val page = webPage()

        fun holdSelects(): Boolean {
            val t = android.os.SystemClock.uptimeMillis()
            page.onTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, 50f, 50f, 0))
            return !org.robolectric.Shadows.shadowOf(page as android.view.View).onLongClickListener.onLongClick(page) // Claimed long presses never reach the page.
        }

        scenario.onActivity {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
            assertTrue("at rest", holdSelects())
            page.scrollTo(0, 400); assertFalse("just after moving", holdSelects())
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
            assertTrue("at rest again", holdSelects())
            assertTrue(org.robolectric.Shadows.shadowOf(page).webViewClient.onRenderProcessGone(
                page, object : android.webkit.RenderProcessGoneDetail() { override fun didCrash() = false; override fun rendererPriorityAtExit() = 0 },
            ))
        }
        see("This page stopped working"); tap("Reload"); rule.waitForIdle()
        assertNotSame(page, webPage())
    }

    @Test fun replying() {
        hn.cookie = "user=ada&x"
        launch()
        rule.onNodeWithContentDescription("17 comments").performClick(); see("pen pressure")
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) and hasAnyDescendant(hasText("rolf_m"))).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        see("Upvote"); rule.onNodeWithText("Reply").performClick()
        see("Quote it"); rule.onNodeWithText("Quote it").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Same here."); shot("13-reply")
        rule.onNodeWithText("Post").performClick(); see("Posted")
        assertTrue(hn.posted.single().contains("Same%20here."))
    }
}

/** The magnifier over a text selection needs a real screen, and crashes without one. */
@org.robolectric.annotation.Implements(android.widget.Magnifier::class)
class NoMagnifier {
    @org.robolectric.annotation.Implementation fun show(x: Float, y: Float) = Unit
    @org.robolectric.annotation.Implementation fun show(x: Float, y: Float, magnifierX: Float, magnifierY: Float) = Unit
    @org.robolectric.annotation.Implementation fun update() = Unit
    @org.robolectric.annotation.Implementation fun dismiss() = Unit
}
