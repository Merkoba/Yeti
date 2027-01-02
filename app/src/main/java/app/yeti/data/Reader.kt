package app.yeti.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.IOException

/** A piece of readable text. Articles and comments are both made of these. */
@Serializable
sealed interface Block {
    @Serializable data class Para(val html: String) : Block
    @Serializable data class Heading(val html: String, val level: Int) : Block
    @Serializable data class Quote(val html: String) : Block
    @Serializable data class Item(val html: String, val marker: String, val depth: Int) : Block
    @Serializable data class Code(val text: String) : Block
    @Serializable data class Image(val url: String, val caption: String) : Block
    @Serializable data object Rule : Block
}

@Serializable
data class Article(
    val url: String,
    val title: String,
    val byline: String,
    val blocks: List<Block>,
    val words: Int,
) {
    val minutes: Int get() = (words / 230).coerceAtLeast(1)
}

/** [passing] means trying again later may work. */
class NotReadable(message: String, val passing: Boolean = false) : IOException(message)

class Reader(private val http: OkHttpClient) {
    suspend fun fetch(url: String): Article = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.8").build()
        http.fetch(request).use { r ->
            if (!r.isSuccessful) throw NotReadable("The site answered with an error (${r.code}).", passing = r.code == 429 || r.code >= 500)
            val body = r.body!!
            val type = body.contentType()
            val kind = "${type?.type}/${type?.subtype}"
            if (body.contentLength() > MAX_BYTES) throw NotReadable("This page is too big for reader view.")
            // Most replies don't say how long they are, so the limit has to hold while reading too.
            fun bytes(): ByteArray {
                val source = body.source()
                source.request(MAX_BYTES)
                return source.buffer.let { it.readByteArray(minOf(it.size, MAX_BYTES)) }
            }
            when {
                kind == "text/plain" -> Article(url, "", "", listOf(Block.Code(String(bytes(), type?.charset() ?: Charsets.UTF_8).take(200_000))), 0)
                "html" in kind || type == null -> extract(Jsoup.parse(bytes().inputStream(), type?.charset()?.name(), r.request.url.toString()), url)
                kind == "application/pdf" -> throw NotReadable("This is a PDF.")
                else -> throw NotReadable("This isn't a text page.")
            }
        }
    }

    companion object {
        private const val MAX_BYTES = 6_000_000L

        private val JUNK = Regex("comment|sidebar|footer|related|share|social|promo|newsletter|subscribe|cookie|popup|modal|breadcrumb|advert|sponsor|recirc|byline|author-bio|toolbar|pagination", RegexOption.IGNORE_CASE)
        private val GOOD = Regex("article|body|content|entry|main|post|story|markdown|prose|text", RegexOption.IGNORE_CASE)

        fun extract(doc: Document, url: String): Article {
            fun meta(vararg keys: String) = keys.firstNotNullOfOrNull { k ->
                doc.selectFirst("meta[property=$k], meta[name=$k]")?.attr("content")?.trim()?.ifEmpty { null }
            }
            val title = meta("og:title", "twitter:title") ?: doc.title()
            val byline = meta("author", "article:author").orEmpty().takeUnless { "://" in it }.orEmpty()

            // Links have to survive outside the page. Jumps within it have nowhere to go.
            doc.select("a[href]").forEach { a -> if (a.attr("href").startsWith("#")) a.removeAttr("href") else a.attr("href", a.absUrl("href")) }

            // Lazy-loaded pictures often keep the real one inside <noscript>.
            doc.select("noscript").forEach { n ->
                val inner = Jsoup.parseBodyFragment(n.html().ifBlank { n.data() }, doc.baseUri())
                val img = inner.selectFirst("img[src]")
                if (img != null) n.replaceWith(img) else n.remove()
            }
            doc.select("script, style, nav, form, button, input, select, textarea, iframe, object, svg, canvas, template, dialog, [hidden], [aria-hidden=true]:not(img), [role=navigation], [role=dialog]").remove()
            doc.select("footer, aside").remove()
            doc.body().select("div, section, ul, ol, p, span").toList().forEach { e ->
                val name = e.className() + " " + e.id()
                if (e.parent() != null && JUNK.containsMatchIn(name) && !GOOD.containsMatchIn(name)) e.remove()
            }

            val scores = LinkedHashMap<Element, Double>()
            for (p in doc.select("p, pre, blockquote, li, td")) {
                val text = p.text()
                if (text.length < 25) continue
                val gain = 1 + text.count { it == ',' } + minOf(text.length / 100.0, 4.0)
                var up = p.parent(); var share = 1.0
                while (up != null && up.normalName() !in setOf("body", "html", "#root") && share > 0.2) {
                    scores.merge(up, gain * share, Double::plus)
                    up = up.parent(); share /= 2
                }
            }
            fun linkDensity(e: Element) = e.select("a").sumOf { it.text().length } / e.text().length.coerceAtLeast(1).toDouble()
            fun weigh(e: Element, s: Double): Double {
                val bonus = when {
                    e.normalName() in setOf("article", "main") -> 1.5
                    GOOD.containsMatchIn(e.className() + " " + e.id()) -> 1.2
                    else -> 1.0
                }
                return s * bonus * (1 - linkDensity(e))
            }
            val ranked = scores.mapValues { (e, s) -> weigh(e, s) }
            var top = ranked.maxByOrNull { it.value }?.key ?: doc.body()
            // Text split across sibling sections: climb while the parent holds clearly more of it.
            while (true) {
                val up = top.parent() ?: break
                if (up.normalName() == "html") break
                val more = up.text().length
                if (more > top.text().length * 1.35 && linkDensity(up) < 0.25 && up.select("p").size > top.select("p").size) top = up else break
            }

            val blocks = blocks(top).toMutableList()
            // The page's own headline would repeat the one we already show.
            (blocks.firstOrNull() as? Block.Heading)?.let { if (sameTitle(Jsoup.parse(it.html).text(), title)) blocks.removeAt(0) }
            val words = blocks.sumOf { b ->
                when (b) {
                    is Block.Para -> words(b.html); is Block.Quote -> words(b.html)
                    is Block.Item -> words(b.html); is Block.Heading -> words(b.html); else -> 0
                }
            }
            if (words < 60 && blocks.none { it is Block.Code && it.text.length > 200 }) {
                throw NotReadable("There isn't enough text here for reader view.")
            }
            return Article(url, title, byline, blocks, words)
        }

        private fun words(html: String) = Jsoup.parseBodyFragment(html).text().split(' ').count { it.isNotEmpty() }
        private fun sameTitle(a: String, b: String): Boolean {
            fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
            val x = norm(a); val y = norm(b)
            return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.length > 12 && x in y || y.length > 12 && y in x)
        }

        /** HN comments: loose text and <p>s, with "> " as the unofficial way to quote. */
        fun comment(html: String): List<Block> = blocks(Jsoup.parseBodyFragment(html).body()).map { b ->
            if (b is Block.Para) {
                val t = b.html.trimStart()
                if (t.startsWith("&gt;")) Block.Quote(t.removePrefix("&gt;").removePrefix("&gt;").trimStart()) else b
            } else b
        }

        private val CONTAINERS = setOf("div", "section", "article", "main", "header", "body", "center", "details", "summary", "dl", "dd", "dt", "table", "tbody", "thead", "tfoot", "tr", "td", "th", "figure", "picture", "ul", "ol", "li", "p", "pre", "blockquote", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "img", "video", "address")

        fun blocks(root: Element): List<Block> {
            val out = ArrayList<Block>()
            val line = StringBuilder()
            fun flush(make: (String) -> Block) {
                val s = line.toString().trim().removePrefix("<br>").removeSuffix("<br>").trim()
                line.clear()
                if (Jsoup.parseBodyFragment(s).text().isNotBlank()) out += make(s)
            }
            fun hasBlocks(e: Element): Boolean = e.children().any { it.normalName() in CONTAINERS || hasBlocks(it) }

            fun walk(node: Node, depth: Int, make: (String) -> Block) {
                if (node is TextNode) { line.append(node.outerHtml()); return }
                if (node !is Element) return
                fun inside(m: (String) -> Block = make, d: Int = depth) { flush(make); node.childNodes().forEach { walk(it, d, m) }; flush(m) }
                when (val tag = node.normalName()) {
                    "h1", "h2", "h3", "h4", "h5", "h6" -> { flush(make); line.append(node.html()); flush { Block.Heading(it, tag[1] - '0') } }
                    "pre" -> {
                        flush(make)
                        node.select("br").forEach { it.replaceWith(TextNode("\n")) }
                        val code = node.wholeText().trimEnd().trim('\n')
                        if (code.isNotBlank()) out += Block.Code(code.trimIndent())
                    }
                    "blockquote" -> inside({ Block.Quote(it) })
                    "ul", "ol" -> {
                        flush(make)
                        var n = node.attr("start").toIntOrNull() ?: 1
                        node.children().forEach { li ->
                            var first = true
                            val marker = if (tag == "ol") "${n++}." else "•"
                            val item = { s: String -> Block.Item(s, if (first) marker else "", depth).also { first = false } }
                            li.childNodes().forEach { walk(it, depth + 1, item) }
                            flush(item)
                        }
                    }
                    "tr" -> {
                        if (hasBlocks(Element("div").also { d -> node.children().forEach { c -> c.childNodes().forEach { d.appendChild(it.clone()) } } })) inside()
                        else { flush(make); line.append(node.children().joinToString("  ·  ") { it.html() }); flush(make) }
                    }
                    "hr" -> { flush(make); out += Block.Rule }
                    "img" -> image(node)?.let { flush(make); if (out.lastOrNull() != it) out += it }
                    "figure" -> {
                        val caption = node.selectFirst("figcaption")?.text().orEmpty()
                        node.select("figcaption").remove()
                        val at = out.size
                        inside()
                        val i = (at until out.size).lastOrNull { out[it] is Block.Image }
                        if (i != null && caption.isNotEmpty()) out[i] = (out[i] as Block.Image).copy(caption = caption)
                    }
                    else -> when {
                        tag in CONTAINERS -> inside()
                        hasBlocks(node) -> node.childNodes().forEach { walk(it, depth, make) }
                        else -> line.append(node.outerHtml())
                    }
                }
            }
            val para = { s: String -> Block.Para(s) }
            root.childNodes().toList().forEach { walk(it, 0, para) }
            flush(para)
            return out
        }

        private fun image(e: Element): Block.Image? {
            val set = e.attr("srcset").ifEmpty { e.attr("data-srcset") }
            val fromSet = set.split(Regex(",\\s+")).map { it.trim().split(' ') }
                .filter { it[0].isNotEmpty() && it[0].startsWith("data:").not() }
                .minByOrNull { kotlin.math.abs((it.getOrNull(1)?.dropLast(1)?.toDoubleOrNull() ?: 1.0) - 1080) }?.get(0)
            val src = listOfNotNull(fromSet, e.attr("data-src"), e.attr("data-original"), e.attr("src"))
                .firstOrNull { it.isNotBlank() && !it.startsWith("data:") } ?: return null
            fun dim(k: String) = e.attr(k).toIntOrNull()
            if ((dim("width") ?: 999) < 80 || (dim("height") ?: 999) < 50) return null
            val full = org.jsoup.internal.StringUtil.resolve(e.baseUri(), src)
            return if (full.startsWith("http")) Block.Image(full, "") else null
        }
    }
}
