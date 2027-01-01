package app.yeti.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

enum class Shade(val label: String) { Dusk("Dusk"), Night("Night"), Black("Black") }
enum class Face(val label: String) { Literata("Literata"), Figtree("Figtree"), Hyperlegible("Hyperlegible"), System("System") }

/** How articles and links open. */
enum class Links(val label: String, val blurb: String) {
    Reader("Reader", "Clean text in Yeti. Switch a site to its original page once and Yeti remembers."),
    Web("Web page", "The original page, inside Yeti."),
    Browser("Browser", "Your own browser, with its logins and ad blocker."),
}

@Serializable
data class Settings(
    val shade: Shade = Shade.Night,
    /** The font of articles. */
    val face: Face = Face.Literata,
    /** The font of titles and comments. */
    val talkFace: Face = Face.Figtree,
    val size: Float = 17.5f,
    val leading: Float = 1.55f,
    val margin: Int = 22,
    val images: Boolean = true,
    /** Tapping a story opens its article page; otherwise its discussion. */
    val articleFirst: Boolean = true,
    val links: Links = Links.Reader,
    /** Sites where you switched away from reader view, so they open as web pages from then on. */
    val webHosts: Set<String> = emptySet(),
    val volumeKeys: Boolean = true,
    val keepAwake: Boolean = true,
    val recent: List<String> = emptyList(),
    val lastSeen: Long = 0,
    /** Start of the "Since last time" window: when the previous session ended. */
    val awaySince: Long = 0,
)

class Prefs(context: Context) {
    private val disk = context.getSharedPreferences("yeti", Context.MODE_PRIVATE)
    val flow = MutableStateFlow(
        disk.getString("settings", null)?.let { runCatching { json.decodeFromString(Settings.serializer(), it) }.getOrNull() } ?: Settings(),
    )
    val value get() = flow.value

    fun edit(change: (Settings) -> Settings) {
        flow.value = change(flow.value)
        disk.edit().putString("settings", json.encodeToString(Settings.serializer(), flow.value)).apply()
    }
}
