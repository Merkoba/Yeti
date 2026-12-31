package app.yeti.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

enum class Shade(val label: String) { Dusk("Dusk"), Night("Night"), Black("Black") }
enum class Face(val label: String) { Literata("Literata"), Figtree("Figtree"), Hyperlegible("Hyperlegible"), System("System") }

@Serializable
data class Settings(
    val shade: Shade = Shade.Night,
    val face: Face = Face.Literata,
    val size: Float = 17.5f,
    val leading: Float = 1.55f,
    val margin: Int = 22,
    val images: Boolean = true,
    /** Tapping a story opens its article page; otherwise its discussion. */
    val articleFirst: Boolean = true,
    /** Open links as clean text when possible; otherwise as web pages. */
    val readerFirst: Boolean = true,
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
