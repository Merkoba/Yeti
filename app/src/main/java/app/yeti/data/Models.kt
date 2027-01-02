package app.yeti.data

import kotlinx.serialization.Serializable

@Serializable
data class Story(
    val id: Long,
    val title: String,
    val url: String? = null,
    val by: String = "",
    val time: Long = 0,
    val points: Int = 0,
    val comments: Int = 0,
    val text: String? = null,
) {
    val host: String? get() = url?.let(::hostOf)

    /** Points per hour, softened so a two-minute-old story can't top the chart on one vote. */
    fun velocity(now: Long): Double = points / ((now - time).coerceAtLeast(0) / 3600.0 + 1.5)
}

/**
 * Comments are kept as a flat, pre-order list. [size] is the number of descendants, so skipping a
 * collapsed branch is just `i += size + 1`.
 */
@Serializable
data class Comment(
    val id: Long,
    val by: String?,
    val time: Long,
    val html: String,
    val parent: Long,
    val depth: Int,
    val size: Int,
)

@Serializable
data class Discussion(val story: Story, val comments: List<Comment>, val fetchedAt: Long)

/** Someone's comment found through search. */
@Serializable
data class CommentHit(val id: Long, val by: String, val time: Long, val html: String, val storyTitle: String)

/** What Yeti remembers about a story you've touched. */
data class Memory(
    val story: Story,
    val readAt: Long = 0,
    val savedAt: Long = 0,
    val hidden: Boolean = false,
    /** Comments with a higher id than this arrived after your previous visit. HN ids only go up. */
    val baseId: Long = 0,
    val maxId: Long = 0,
    val visitedAt: Long = 0,
    val seenCount: Int = -1,
    val commentPos: Long = 0,
    val articlePos: Int = 0,
)

enum class Feed(val label: String, val blurb: String) {
    Top("Top", "The front page"),
    Rising("Rising", "Fastest climbers of the last eight hours"),
    Missed("Missed", "The best of what you haven't read"),
    Best("Best", "Highest voted recently"),
    Ask("Ask", "Questions for the community"),
    Show("Show", "Things people made"),
    Jobs("Jobs", "Openings at YC companies"),
    Hiring("Hiring", "The monthly threads, as a job board"),
    New("New", "Straight from the firehose"),
    Comments("Comments", "The latest remarks, from everywhere"),
    Archive("Archive", "Any day in Hacker News history"),
}

enum class Span(val label: String, val seconds: Long) {
    Away("Since last time", 0),
    Day("Day", 86_400),
    Week("Week", 7 * 86_400),
    Month("Month", 30 * 86_400),
    Year("Year", 365 * 86_400),
}

private val hostPattern = Regex("""^\s*https?://(?:[^/@?#]*@)?([^/:?#\s]+)""", RegexOption.IGNORE_CASE)

fun hostOf(url: String): String? = hostPattern.find(url)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.")

/** Whether this story links to [site]: a host such as "lwn.net", or one with a path such as "github.com/merkoba". */
fun Story.isFrom(site: String): Boolean {
    val want = site.lowercase().removePrefix("www.").trim('/')
    val at = host ?: return false
    val path = want.substringAfter('/', "")
    val domain = want.substringBefore('/')
    if (at != domain && !at.endsWith(".$domain")) return false
    val here = url!!.trim().substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#').lowercase()
    return path.isEmpty() || here == path || here.startsWith("$path/")
}

/** The item id if [text] is or contains a Hacker News item link. An archived copy of one, with the address inside its own, isn't. */
fun hnItemId(text: String): Long? =
    Regex("""(?:^|[\s("'<])(?:https?://)?news\.ycombinator\.com/(?:item|reply)\?(?:[^\s]*&)?id=(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull()

/** A Hacker News address, as the place in Yeti that shows the same thing. */
sealed interface HnLink {
    data class Item(val id: Long) : HnLink
    data class Section(val feed: Feed, val day: java.time.LocalDate? = null) : HnLink
    data class Person(val name: String) : HnLink
    data class Site(val host: String) : HnLink
}

fun hnLink(url: String): HnLink? {
    hnItemId(url)?.let { return HnLink.Item(it) }
    if (hostOf(url) != "news.ycombinator.com") return null
    val path = url.substringAfter("ycombinator.com", "").substringBefore('?').substringBefore('#').trim('/')
    fun arg(k: String) = Regex("[?&]$k=([^&#\\s]+)").find(url)?.groupValues?.get(1)?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
    return when (path) {
        "", "news" -> HnLink.Section(Feed.Top)
        "newest" -> HnLink.Section(Feed.New)
        "best" -> HnLink.Section(Feed.Best)
        "ask" -> HnLink.Section(Feed.Ask)
        "show" -> HnLink.Section(Feed.Show)
        "jobs" -> HnLink.Section(Feed.Jobs)
        "newcomments" -> HnLink.Section(Feed.Comments)
        "front" -> HnLink.Section(Feed.Archive, arg("day")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() })
        "user", "threads", "submitted" -> arg("id")?.let { HnLink.Person(it) }
        "from" -> arg("site")?.let { HnLink.Site(it) }
        else -> null
    }
}

fun now(): Long = System.currentTimeMillis() / 1000
