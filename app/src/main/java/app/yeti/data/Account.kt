package app.yeti.data

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException

interface CookieSource { fun get(): String?; fun clear() }

class WebCookies : CookieSource {
    override fun get(): String? = runCatching { CookieManager.getInstance().getCookie("https://news.ycombinator.com") }.getOrNull()
    override fun clear() { CookieManager.getInstance().apply { setCookie("https://news.ycombinator.com", "user=; Max-Age=0; Path=/"); flush() } }
}

class NeedsLogin : IOException("Log in to Hacker News first")

/**
 * HN has no write API, so this uses the same forms the website does. You log in on HN's own page;
 * Yeti only ever holds the session cookie and never sees the password.
 */
class Account(http: OkHttpClient, private val cookies: CookieSource, private val site: String = "https://news.ycombinator.com") {
    private val http = http.newBuilder().followRedirects(false).build()
    val user = MutableStateFlow<String?>(null)

    fun refresh() {
        user.value = cookies.get()?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("user=") }
            ?.removePrefix("user=")?.substringBefore('&')?.ifBlank { null }
    }

    fun logOut() { cookies.clear(); user.value = null }

    private suspend fun send(url: String, form: FormBody? = null): Response {
        if (user.value == null) throw NeedsLogin()
        val request = Request.Builder().url(url).header("Cookie", cookies.get().orEmpty())
        if (form != null) request.post(form)
        return http.fetch(request.build())
    }

    private suspend fun page(path: String): Document = withContext(Dispatchers.IO) {
        send("$site/$path").use {
            if (it.code == 302) throw NeedsLogin()
            if (!it.isSuccessful) throw HttpError(it.code)
            Jsoup.parse(it.body!!.string(), "$site/")
        }
    }

    suspend fun vote(id: Long, up: Boolean) = withContext(Dispatchers.IO) {
        val doc = page("item?id=$id")
        val link = doc.getElementById(if (up) "up_$id" else "un_$id")
        if (link == null || link.hasClass("nosee")) {
            // The opposite link being there means the vote already stands the way we want it.
            if (up && doc.getElementById("un_$id") != null) return@withContext
            throw IOException(if (up) "Hacker News won't take a vote on this one" else "It's too late to undo this vote")
        }
        if ("auth=" !in link.attr("href")) throw NeedsLogin()
        send(link.absUrl("href")).use { if (it.code >= 400) throw HttpError(it.code) }
    }

    suspend fun reply(parent: Long, text: String) = withContext(Dispatchers.IO) {
        val doc = page("item?id=$parent")
        val form = doc.select("form").firstOrNull { it.attr("action").endsWith("comment") }
            ?: throw IOException("This can't be replied to any more")
        submit(form, mapOf("text" to text))
    }

    suspend fun post(title: String, url: String, text: String) = withContext(Dispatchers.IO) {
        val form = page("submit").selectFirst("form:has(input[name=title])") ?: throw NeedsLogin()
        submit(form, mapOf("title" to title, "url" to url, "text" to text))
    }

    private suspend fun submit(form: org.jsoup.nodes.Element, fields: Map<String, String>) {
        val body = FormBody.Builder()
        form.select("input[type=hidden]").forEach { body.add(it.attr("name"), it.attr("value")) }
        fields.forEach { (k, v) -> body.add(k, v) }
        send(form.absUrl("action"), body.build()).use {
            // Success is a redirect. A page back means HN is telling us why not.
            if (it.code in 300..399) return
            if (it.code >= 400) throw HttpError(it.code)
            val said = Jsoup.parse(it.body!!.string()).body().text().trim().take(160)
            throw IOException(said.ifEmpty { "Hacker News didn't accept it" })
        }
    }
}
