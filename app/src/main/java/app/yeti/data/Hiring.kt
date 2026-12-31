package app.yeti.data

import org.jsoup.Jsoup

enum class Board(val label: String, private val phrase: String) {
    Hiring("Who's hiring", "who is hiring"),
    Seeking("Wants to be hired", "who wants to be hired"),
    Freelance("Freelance", "freelancer");

    fun matches(title: String) = title.lowercase().contains(phrase)
}

/** A top-level comment in a hiring thread, read as a job post. */
data class Post(
    val comment: Comment,
    val heading: String,
    val tags: List<String>,
    /** Lowercased plain text, for filtering. */
    val haystack: String,
)

object Hiring {
    private val field = Regex("""^\s*(location|remote|willing to relocate|relocate|relocation|technologies|tech|skills|stack|résumé/cv|resume/cv|résumé|resume|cv|email|e-mail)\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun posts(d: Discussion, board: Board): List<Post> =
        d.comments.filter { it.depth == 0 && it.by != null }.map { parse(it, board) }

    fun parse(c: Comment, board: Board): Post {
        val body = Jsoup.parseBodyFragment(c.html.replace("<p>", "\n<p>")).body()
        val lines = body.wholeText().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val haystack = lines.joinToString(" ").lowercase()
        if (board == Board.Seeking) {
            val fields = lines.mapNotNull { field.find(it)?.destructured?.let { (k, v) -> k.lowercase() to v.trim() } }.toMap()
            val skills = fields["technologies"] ?: fields["tech"] ?: fields["skills"] ?: fields["stack"]
            if (skills != null) {
                val remote = fields["remote"]?.let { "Remote: $it" }
                val move = (fields["willing to relocate"] ?: fields["relocate"] ?: fields["relocation"])?.let { "Relocate: $it" }
                return Post(c, skills, listOfNotNull(fields["location"], remote, move).map { it.take(60) }, haystack)
            }
        }
        // The house style is "Company | Role | Location | REMOTE | ...".
        val first = lines.firstOrNull().orEmpty()
        val parts = first.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size > 1) Post(c, parts[0].take(120), parts.drop(1).map { it.take(60) }, haystack)
        else Post(c, first.let { if (it.length > 120) it.take(118).trimEnd() + "…" else it }, emptyList(), haystack)
    }

    /**
     * Every word has to appear; `-word` must not; `"two words"` stay together; `a/b` accepts either.
     * Short words match whole, so "go" doesn't find "good".
     */
    class Filter(query: String) {
        private class Term(val anyOf: List<Regex>, val not: Boolean)

        private val terms = Regex("""(-?)(?:"([^"]+)"|(\S+))""").findAll(query.lowercase()).mapNotNull { m ->
            val quoted = m.groupValues[2]
            val words = if (quoted.isNotEmpty()) listOf(quoted) else m.groupValues[3].trim('"').split('/')
            val patterns = words.filter { it.isNotBlank() && it != "-" }.map {
                val start = if (it.first().isLetterOrDigit()) "(?<![\\p{L}\\p{N}])" else ""
                val end = if (it.length <= 3 && it.last().isLetterOrDigit()) "(?![\\p{L}\\p{N}])" else ""
                Regex(start + Regex.escape(it) + end)
            }
            if (patterns.isEmpty()) null else Term(patterns, m.groupValues[1] == "-")
        }.toList()

        fun accepts(text: String) = terms.all { t -> t.anyOf.any { it.containsMatchIn(text) } != t.not }
    }
}
