package app.yeti

import app.yeti.data.*
import android.content.Context
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*

/** A tiny Hacker News, served from test resources, with every time shifted to the present. */
class FakeHn {
    private val data = Json.parseToJsonElement(read("hn/hn.json")).jsonObject
    private val shift = now() - data["now"]!!.jsonPrimitive.long
    val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    val posted = java.util.Collections.synchronizedList(ArrayList<String>())
    var algoliaDown = false
    var down = false
    var searchDelay = 0L
    /** Ids that have since been deleted, along with their replies. */
    val gone = java.util.Collections.synchronizedSet(HashSet<Long>())
    /** Answers everything with a login page, as hotel networks do. */
    var portal = false
    /** What article addresses answer with, instead of the sample article. */
    var article: (() -> MockResponse)? = null
    val server = MockWebServer()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                asked += path
                if (request.method == "POST") {
                    posted += path + "?" + request.body.readUtf8()
                    return MockResponse().setResponseCode(302).setHeader("Location", "/newest")
                }
                if (down) return MockResponse().setResponseCode(503)
                if (portal) return MockResponse().setBody("<html>Welcome to our wifi</html>")
                if (path.startsWith("/article")) article?.let { return it() }
                val body = answer(path) ?: return MockResponse().setResponseCode(404)
                return MockResponse().setHeader("Content-Type", if (path.startsWith("/a/") || path.startsWith("/f/")) "application/json" else "text/html; charset=utf-8").setBody(body)
                    .setHeadersDelay(if (path.startsWith("/a/search")) searchDelay else 0, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
        }
        server.start()
    }

    private fun moved(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (k, v) -> if (k == "time" || k == "created_at_i") JsonPrimitive(v.jsonPrimitive.long + shift) else moved(v) })
        is JsonArray -> JsonArray(e.filter { (it as? JsonObject)?.get("id")?.jsonPrimitive?.long !in gone && (it as? JsonPrimitive)?.longOrNull !in gone }.map(::moved))
        else -> e
    }

    private fun answer(path: String): String? {
        val items = data["items"]!!.jsonObject
        return when {
            path.startsWith("/f/item/") -> items[path.removePrefix("/f/item/").removeSuffix(".json")]?.let { moved(it).toString() } ?: "null"
            path.startsWith("/f/") -> data["top"].toString()
            path.startsWith("/a/items/") -> if (algoliaDown) null else data["trees"]!!.jsonObject[path.removePrefix("/a/items/")]?.let { moved(it).toString() }
            path.startsWith("/a/search") -> """{"hits":${moved(data[if ("whoishiring" in path) "hiring" else "hits"]!!)}}"""
            path.startsWith("/article") -> read("hn/article.html")
            path.startsWith("/hn/item") -> """<a id='up_9100' class='clicky' href='vote?id=9100&amp;how=up&amp;auth=abc&amp;goto=item'></a>
                <form action="comment" method="post"><input type="hidden" name="parent" value="9100"><input type="hidden" name="hmac" value="h4sh"><textarea name="text"></textarea></form>"""
            path.startsWith("/hn/vote") -> "ok"
            else -> null
        }
    }

    var cookie: String? = null
    fun repo(context: Context): Repo {
        val http = Repo.client()
        val base = server.url("/").toString().trimEnd('/')
        val account = Account(http, object : CookieSource { override fun get() = cookie; override fun clear() { cookie = null } }, "$base/hn")
        // Articles in the fixtures live at made-up addresses, so send them all to the one sample page.
        val pages = http.newBuilder().addInterceptor { c -> c.proceed(c.request().newBuilder().url("$base/article").build()) }.build()
        return Repo(context, http, Api(http, "$base/f", "$base/a"), account, Reader(pages))
    }

    companion object { fun read(name: String) = FakeHn::class.java.classLoader!!.getResource(name)!!.readText() }
}
