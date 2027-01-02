package app.yeti.data

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.*
import java.io.IOException
import kotlin.coroutines.resumeWithException

class HttpError(val code: Int) : IOException("HTTP $code")

val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

suspend fun OkHttpClient.fetch(request: Request): Response = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) =
            cont.resume(response) { _, r, _ -> r.close() }
    })
}

/**
 * Two sources. The official API knows live scores and the order HN ranks comments in; Algolia
 * returns a whole thread in one request and can search by date.
 */
class Api(
    private val http: OkHttpClient,
    private val firebase: String = "https://hacker-news.firebaseio.com/v0",
    private val algolia: String = "https://hn.algolia.com/api/v1",
) {
    private val gate = Semaphore(24)

    private suspend fun get(url: String): JsonElement = withContext(Dispatchers.IO) {
        http.fetch(Request.Builder().url(url).build()).use {
            if (!it.isSuccessful) throw HttpError(it.code)
            // Hotel and airport networks like to answer everything with a page of their own.
            try { json.parseToJsonElement(it.body!!.string()) } catch (_: SerializationException) { throw unexpected() }
        }
    }

    private fun unexpected() = IOException("That reply didn't come from Hacker News. Your network may want you to sign in")

    private suspend fun item(id: Long): JsonObject? = gate.withPermit { get("$firebase/item/$id.json") as? JsonObject }

    // --- Stories ---------------------------------------------------------------------------

    suspend fun ids(feed: Feed): List<Long> {
        val name = when (feed) {
            Feed.New -> "newstories"; Feed.Best -> "beststories"
            Feed.Ask -> "askstories"; Feed.Show -> "showstories"; Feed.Jobs -> "jobstories"; else -> "topstories"
        }
        return (get("$firebase/$name.json") as? JsonArray ?: throw unexpected()).mapNotNull { it.jsonPrimitive.longOrNull }
    }

    /** One story failing to load shouldn't blank the page, but all of them failing is an error. */
    suspend fun stories(ids: List<Long>): List<Story> = coroutineScope {
        val results = ids.map { id ->
            async {
                try { Result.success(item(id)?.let(::firebaseStory)) } catch (e: IOException) { Result.failure(e) }
            }
        }.awaitAll()
        if (ids.isNotEmpty() && results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        results.mapNotNull { it.getOrNull() }
    }

    private fun firebaseStory(o: JsonObject): Story? {
        if (o.bool("deleted") || o.bool("dead")) return null
        return Story(
            id = o.long("id") ?: return null,
            title = o.str("title") ?: return null,
            url = o.str("url")?.ifBlank { null },
            by = o.str("by").orEmpty(),
            time = o.long("time") ?: 0,
            points = o.int("score"),
            comments = o.int("descendants"),
            text = o.str("text")?.ifBlank { null },
        )
    }

    suspend fun range(from: Long, to: Long, minPoints: Int, newestFirst: Boolean = false, hits: Int = 100): List<Story> {
        val url = "$algolia/${if (newestFirst) "search_by_date" else "search"}".toHttpUrl().newBuilder()
            .addQueryParameter("tags", "story")
            .addQueryParameter("numericFilters", "created_at_i>=$from,created_at_i<$to,points>=$minPoints")
            .addQueryParameter("hitsPerPage", "$hits").build()
        return hits(url).mapNotNull(::hitStory)
    }

    suspend fun rising(now: Long): List<Story> =
        range(now - 8 * 3600, now - 600, 4, newestFirst = true, hits = 300).sortedByDescending { it.velocity(now) }.take(60)

    private fun searchUrl(query: String, tag: String, newest: Boolean, since: Long?, page: Int) =
        "$algolia/${if (newest) "search_by_date" else "search"}".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("tags", tag)
            .addQueryParameter("hitsPerPage", "40")
            .addQueryParameter("page", "$page")
            .apply { since?.let { addQueryParameter("numericFilters", "created_at_i>=$it") } }

    suspend fun searchStories(query: String, tag: String, newest: Boolean, since: Long?, page: Int): List<Story> =
        hits(searchUrl(query, tag, newest, since, page).build()).mapNotNull(::hitStory)

    suspend fun searchComments(query: String, tag: String, newest: Boolean, since: Long?, page: Int): List<CommentHit> =
        hits(searchUrl(query, tag, newest, since, page).build()).mapNotNull { h ->
            CommentHit(
                id = h.str("objectID")?.toLongOrNull() ?: return@mapNotNull null,
                by = h.str("author").orEmpty(),
                time = h.long("created_at_i") ?: 0,
                html = h.str("comment_text") ?: return@mapNotNull null,
                storyTitle = h.str("story_title").orEmpty(),
            )
        }

    /** The monthly hiring threads, newest first. They're all posted by the same account. */
    suspend fun hiringThreads(): List<Story> =
        hits("$algolia/search_by_date".toHttpUrl().newBuilder()
            .addQueryParameter("tags", "story,author_whoishiring")
            .addQueryParameter("hitsPerPage", "200").build()).mapNotNull(::hitStory)

    /** Every time this link was submitted, most discussed first. */
    suspend fun discussionsOf(link: String): List<Story> {
        fun key(u: String) = u.substringAfter("://").removePrefix("www.").substringBefore('#').trimEnd('/').lowercase()
        val url = "$algolia/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", link.substringAfter("://").substringBefore('#'))
            .addQueryParameter("tags", "story")
            .addQueryParameter("restrictSearchableAttributes", "url")
            .addQueryParameter("hitsPerPage", "50").build()
        return hits(url).mapNotNull(::hitStory)
            .filter { it.url != null && key(it.url) == key(link) }
            .sortedByDescending { it.comments }
    }

    private suspend fun hits(url: HttpUrl): List<JsonObject> =
        ((get(url.toString()) as? JsonObject)?.get("hits") as? JsonArray ?: throw unexpected()).map { it.jsonObject }

    private fun hitStory(h: JsonObject): Story? {
        return Story(
            id = h.str("objectID")?.toLongOrNull() ?: return null,
            title = h.str("title") ?: return null,
            url = h.str("url")?.ifBlank { null },
            by = h.str("author").orEmpty(),
            time = h.long("created_at_i") ?: 0,
            points = h.int("points"),
            comments = h.int("num_comments"),
            text = h.str("story_text")?.ifBlank { null },
        )
    }

    // --- Discussions -----------------------------------------------------------------------

    /** For a comment id, the story it hangs from. For a story id, itself. */
    suspend fun rootOf(id: Long): Long {
        var o = item(id) ?: throw HttpError(404)
        repeat(200) {
            val parent = o.long("parent") ?: return o.long("id")!!
            o = item(parent) ?: throw HttpError(404)
        }
        throw HttpError(404)
    }

    private class Node(val id: Long, val by: String?, val time: Long, val html: String, val kids: List<Node>)

    suspend fun discussion(id: Long): Discussion = coroutineScope {
        val live = async { item(id) }
        val tree = async {
            try { get("$algolia/items/$id").jsonObject } catch (e: IOException) { null } catch (e: IllegalArgumentException) { null }
        }
        val official = try { live.await() } catch (e: IOException) { null }
        val whole = tree.await()
        if (official == null && whole == null) throw IOException("Couldn't reach Hacker News")

        val story = official?.let(::firebaseStory) ?: whole?.let {
            Story(id, it.str("title") ?: "[deleted]", it.str("url")?.ifBlank { null }, it.str("author").orEmpty(),
                it.long("created_at_i") ?: 0, it.int("points"), 0, it.str("text")?.ifBlank { null })
        } ?: throw HttpError(404)

        var roots = whole?.get("children")?.jsonArray?.map { algoliaNode(it.jsonObject) }.orEmpty()
        val order = official?.ids("kids").orEmpty()

        // Algolia runs a little behind, so pick up whatever it hasn't indexed from the official API.
        val have = roots.mapTo(HashSet()) { it.id }
        val missing = order.filter { it !in have }.take(if (whole == null) 300 else 40)
        if (missing.isNotEmpty()) roots = roots + missing.map { async { branch(it, 0) } }.awaitAll().filterNotNull()

        val ranks = HashMap<Long, Int>()
        order.forEachIndexed { i, k -> ranks[k] = i }
        rankReplies(roots, ranks)

        val flat = ArrayList<Comment>()
        flatten(roots, id, 0, ranks, flat)
        Discussion(story.copy(comments = maxOf(story.comments, flat.size)), flat, now())
    }

    private fun algoliaNode(o: JsonObject): Node = Node(
        o.long("id")!!, o.str("author"), o.long("created_at_i") ?: 0, o.str("text").orEmpty(),
        o["children"]?.jsonArray?.map { algoliaNode(it.jsonObject) }.orEmpty(),
    )

    private suspend fun branch(id: Long, depth: Int): Node? = coroutineScope {
        val o = (try { item(id) } catch (e: IOException) { null }) ?: return@coroutineScope null
        val gone = o.bool("deleted") || o.bool("dead")
        val kids = if (depth < 12) o.ids("kids").map { async { branch(it, depth + 1) } }.awaitAll().filterNotNull() else emptyList()
        if (gone && kids.isEmpty()) null
        else Node(id, if (gone) null else o.str("by"), o.long("time") ?: 0, if (gone) "" else o.str("text").orEmpty(), kids)
    }

    /**
     * Algolia lists replies oldest first; HN ranks them. Ask for the ranking where it matters most
     * (the busiest branches) and give up quickly: a good order is nice, a fast thread is nicer.
     */
    private suspend fun rankReplies(roots: List<Node>, ranks: MutableMap<Long, Int>) {
        val busy = ArrayList<Node>()
        fun visit(n: Node) { if (n.kids.size > 1) busy += n; n.kids.forEach(::visit) }
        roots.forEach(::visit)
        val found = java.util.concurrent.ConcurrentHashMap<Long, Int>()
        withTimeoutOrNull(2500) {
            busy.sortedByDescending { it.kids.size }.take(90).map { n ->
                launch {
                    try { item(n.id)?.ids("kids")?.forEachIndexed { i, k -> found[k] = i } } catch (_: IOException) {}
                }
            }.joinAll()
        }
        ranks.putAll(found)
    }

    private fun flatten(nodes: List<Node>, parent: Long, depth: Int, ranks: Map<Long, Int>, out: MutableList<Comment>) {
        for (n in nodes.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }) {
            val gone = n.by == null || n.html.isBlank()
            if (gone && n.kids.isEmpty()) continue
            val at = out.size
            out += Comment(n.id, if (gone) null else n.by, n.time, n.html, parent, depth, 0)
            flatten(n.kids, n.id, depth + 1, ranks, out)
            out[at] = out[at].copy(size = out.size - at - 1)
        }
    }
}

private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: 0
private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
private fun JsonObject.ids(k: String) = (this[k] as? JsonArray)?.mapNotNull { it.jsonPrimitive.longOrNull }.orEmpty()
