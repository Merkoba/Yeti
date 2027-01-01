package app.yeti.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.yeti.BuildConfig
import app.yeti.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val LocalRecent = compositionLocalOf<List<String>> { emptyList() }

@Composable
fun LibraryPage(nav: Nav) {
    val p = LocalPalette.current
    var history by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val changes by nav.repo.changes.collectAsState()
    val packing by nav.repo.packing.collectAsState()
    val all by produceState<List<Memory>?>(null, history, changes) {
        value = withContext(Dispatchers.IO) { if (history) nav.repo.store.history() else nav.repo.store.saved() }
    }
    val shown = all.orEmpty().filter { m -> filter.isBlank() || (m.story.title + " " + m.story.host + " " + m.story.by).contains(filter.trim(), ignoreCase = true) }
    val stories = shown.map { it.story }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Saved", !history) { history = false }
            Pill("Read", history) { history = true }
        }
        val list = remember(history) { androidx.compose.foundation.lazy.LazyListState() }
        Steady(list) {
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
                topAnchor()
                if (!history) item(key = "pack") {
                    val top = nav.feed.page?.stories.orEmpty().take(30)
                    val label = nav.feed.query.feed.label
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface)
                            .clickable(enabled = packing == null && top.isNotEmpty()) { nav.repo.scope.launch { nav.repo.pack(top); nav.say("Ready to read offline") } }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.download, null, Modifier.size(22.dp), tint = p.glow)
                        Column(Modifier.padding(start = 14.dp)) {
                            val now = packing
                            Text(if (now == null) "Take ${top.size} stories offline" else "Packing ${now.done} of ${now.total}", style = ui(16, 500, p.ink))
                            if (now == null) Text("Articles and discussions from $label, for flights and tunnels.", style = ui(14, color = p.soft))
                            else {
                                val cells = 24; val full = cells * now.done / now.total.coerceAtLeast(1)
                                Text("[" + "#".repeat(full) + "·".repeat(cells - full) + "]", Modifier.clearAndSetSemantics { }, style = term(12, p.glow))
                            }
                        }
                    }
                }
                if (all.orEmpty().size > 8) item(key = "filter") { PromptField(filter, { filter = it }, "filter", Modifier.padding(horizontal = 22.dp, vertical = 8.dp)) }
                items(shown, key = { it.story.id }) { m ->
                    StoryRow(nav, m.story, m.copy(readAt = if (history) 0 else m.readAt), stories, null, note = if (history) "read ${agoLong(m.readAt)}" else null)
                }
                item(key = "end") {
                    if (all != null && shown.isEmpty()) Notice(
                        if (filter.isNotBlank()) "No match" else if (history) "Nothing read yet" else "Nothing saved yet",
                        if (history || filter.isNotBlank()) null else "Hold a story and tap Save. Saved stories work offline.", mood = Mood.Asleep,
                    ) else if (shown.isNotEmpty()) EndMark()
                }
            }
        }
    }
}

@Composable
fun ReadingControls(nav: Nav) {
    val s = LocalSettings.current
    val p = LocalPalette.current
    fun edit(f: (Settings) -> Settings) = nav.repo.prefs.edit(f)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Shade.entries.forEach { sh ->
                val c = paletteOf(sh); val on = s.shade == sh
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(c.ground).border(if (on) 2.dp else 1.dp, if (on) p.glow else p.line, RoundedCornerShape(14.dp))
                        .clickable(role = Role.RadioButton) { edit { it.copy(shade = sh) } }.semantics { selected = on }.padding(14.dp),
                ) { Text("Aa", style = reading(1.3f, 500, c.ink)); Text(sh.label, style = ui(14, color = c.soft)) }
            }
        }
        FacePicker("Titles and comments", s.talkFace) { f -> edit { it.copy(talkFace = f) } }
        FacePicker("Articles", s.face) { f -> edit { it.copy(face = f) } }
        Slide("Text size", s.size, 13f..26f, 25, { "%.1f".format(it) }) { v -> edit { it.copy(size = v) } }
        Slide("Line spacing", s.leading, 1.25f..1.95f, 13, { "%.2f".format(it) }) { v -> edit { it.copy(leading = v) } }
        Slide("Margins", s.margin.toFloat(), 10f..40f, 14, { "${it.toInt()}" }) { v -> edit { it.copy(margin = v.toInt()) } }
    }
}

@Composable
private fun FacePicker(label: String, value: Face, onChange: (Face) -> Unit) {
    val p = LocalPalette.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = ui(15, color = p.soft))

        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            Face.entries.forEach { f ->
                val on = value == f

                Box(
                    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (on) p.glow.copy(alpha = .16f) else p.surface)
                        .clickable(role = Role.RadioButton) { onChange(f) }.semantics { selected = on; contentDescription = "$label: ${f.label}" }.padding(horizontal = 16.dp),
                    Alignment.Center,
                ) { Text(f.label, style = ui(16, 500, if (on) p.glow else p.soft).copy(fontFamily = fontOf(f))) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Slide(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, show: (Float) -> String, onChange: (Float) -> Unit) {
    val p = LocalPalette.current
    Column {
        Row { Text(label, Modifier.weight(1f), style = ui(15, color = p.soft)); Text(show(value), style = meta(14, p.ink)) }
        Slider(value, onChange, Modifier.semantics { contentDescription = label }, valueRange = range, steps = steps,
            colors = SliderDefaults.colors(activeTrackColor = p.glow, inactiveTrackColor = p.raised, thumbColor = p.glow, activeTickColor = p.glow, inactiveTickColor = p.raised))
    }
}

@Composable
private fun Toggle(label: String, body: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!on) }.semantics { toggleableState = androidx.compose.ui.state.ToggleableState(on) }.padding(horizontal = 22.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, style = ui(16, color = p.ink))
            if (body != null) Text(body, style = ui(14, color = p.faint))
        }
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = p.glow, uncheckedTrackColor = p.raised, uncheckedBorderColor = p.line, uncheckedThumbColor = p.soft))
    }
}

@Composable
private fun Section(title: String) = Text("// $title", Modifier.padding(start = 22.dp, top = 30.dp, bottom = 12.dp).semantics { heading() }, style = term(13, LocalPalette.current.violet))

@Composable
fun SettingsPage(nav: Nav) {
    val s = LocalSettings.current
    val p = LocalPalette.current
    val user by nav.repo.account.user.collectAsState()
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { bytes = withContext(Dispatchers.IO) { nav.repo.store.offlineBytes() } }
    fun edit(f: (Settings) -> Settings) = nav.repo.prefs.edit(f)
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        Section("reading")
        Column(Modifier.padding(horizontal = 22.dp)) {
            ReadingControls(nav)
            Text("The quick brown yeti jumps over the lazy comment thread.", Modifier.padding(top = 10.dp), style = reading())
            ArticleType { Text("Then he sits down with a long article and reads it properly.", Modifier.padding(top = 10.dp), style = reading()) }
        }
        Section("links")
        Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 8.dp)) {
            Text("Open articles and links in", style = ui(16, color = p.ink))
            Row(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) { Links.entries.forEach { l -> Pill(l.label, s.links == l) { edit { it.copy(links = l) } } } }
            Text(s.links.blurb, style = ui(14, color = p.faint))
        }
        if (s.links == Links.Reader && s.webHosts.isNotEmpty()) ActionRow(Icons.web, "Forget ${plural(s.webHosts.size, "site")} shown as web pages") { edit { it.copy(webHosts = emptySet()) } }
        ActionRow(Icons.external, "Open Hacker News links in Yeti") { nav.openLinkSettings() }
        Text("Android asks you to allow this yourself. Turn on supported links, then add news.ycombinator.com.", Modifier.padding(start = 63.dp, end = 22.dp), style = ui(14, color = p.faint))
        Section("behaviour")
        Toggle("Open the article first", "Tapping a title opens the article. The comment count always opens the discussion.", s.articleFirst) { v -> edit { it.copy(articleFirst = v) } }
        Toggle("Pictures in articles", null, s.images) { v -> edit { it.copy(images = v) } }
        Toggle("Volume keys turn pages", "In a discussion they step between threads.", s.volumeKeys) { v -> edit { it.copy(volumeKeys = v) } }
        Toggle("Keep the screen on while reading", null, s.keepAwake) { v -> edit { it.copy(keepAwake = v) } }
        Section("account")
        if (user == null) ActionRow(Icons.person, "Log in to Hacker News") { nav.withLogin { } }
        else {
            ActionRow(Icons.person, "Your profile, $user") { nav.push(LinkScreen(nav, nav.scopeForPages, "https://news.ycombinator.com/user?id=$user").also { it.article.showWeb(true) }) }
            ActionRow(Icons.pen, "Submit a story") { nav.submit() }
            ActionRow(Icons.close, "Log out") { nav.repo.account.logOut() }
        }
        Section("storage")
        ActionRow(Icons.download, "Clear offline copies (${bytes / 1_048_576} MB)") {
            scope.launch { withContext(Dispatchers.IO) { nav.repo.store.prune(-1) ; bytes = nav.repo.store.offlineBytes() }; nav.say("Cleared. Saved stories were kept") }
        }
        ActionRow(Icons.hide, "Clear reading history") {
            scope.launch { withContext(Dispatchers.IO) { nav.repo.store.clearHistory() }; nav.repo.changes.value++; nav.say("History cleared") }
        }
        Column(Modifier.fillMaxWidth().padding(top = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Mascot(Mood.Asleep, Modifier.size(150.dp))
            Text("yeti ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 14.dp), style = meta(14, p.soft))
            Text("free software, GPLv3", style = meta(13, p.faint))
        }
    }
}
