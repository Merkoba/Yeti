package app.yeti.ui

import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.yeti.data.Reader
import kotlinx.coroutines.*

class LoginScreen(parent: CoroutineScope, val then: () -> Unit) : Screen(parent)

class ReplyScreen(private val nav: Nav, parent: CoroutineScope, private val target: Long, private val thread: Long, val who: String, val html: String) : Screen(parent) {
    private val key = "reply-$target"
    var text by mutableStateOf(TextFieldValue()); private set
    var sending by mutableStateOf(false); private set

    init { scope.launch { val d = withContext(Dispatchers.IO) { nav.repo.store.draft(key) }; if (text.text.isEmpty()) text = TextFieldValue(d, TextRange(d.length)) } }

    fun type(v: TextFieldValue) { text = v }

    fun quote() {
        val plain = org.jsoup.Jsoup.parseBodyFragment(html.replace("<p>", "\n<p>")).body().wholeText().lines().filter { it.isNotBlank() }
        val add = plain.joinToString("\n\n") { "> ${it.trim()}" } + "\n\n"
        val s = text.text; val at = text.selection.min
        text = TextFieldValue(s.take(at) + add + s.drop(at), TextRange(at + add.length))
    }

    /** Drafts are kept when you leave, so backing out by accident costs nothing. */
    override fun close() { keep(); super.close() }

    fun keep() { val t = text.text; nav.repo.scope.launch { nav.repo.store.setDraft(key, t) } }

    fun send() {
        if (sending || text.text.isBlank()) return
        sending = true
        scope.launch {
            if (attempt(nav) { nav.repo.account.reply(target, text.text.trim()) }) {
                text = TextFieldValue()
                nav.pop()
                nav.say("Posted", "Refresh") { (nav.stack.lastOrNull() as? StoryScreen)?.talk?.refresh() }
            }
            sending = false
        }
    }
}

class SubmitScreen(private val nav: Nav, parent: CoroutineScope) : Screen(parent) {
    var title by mutableStateOf(""); var url by mutableStateOf(""); var text by mutableStateOf("")
    var sending by mutableStateOf(false); private set
    val ready get() = title.isNotBlank() && title.length <= 80 && (url.isNotBlank() || text.isNotBlank()) && !sending

    fun send() {
        if (!ready) return
        sending = true
        scope.launch {
            if (attempt(nav) { nav.repo.account.post(title.trim(), url.trim(), text.trim()) }) { nav.pop(); nav.say("Submitted. It'll be under New") }
            sending = false
        }
    }
}

@Composable
private fun WriteBar(title: String, nav: Nav, action: String?, ready: Boolean, onAction: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 4.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.close, "Close", p.ink) { nav.pop() }
        Text(title, Modifier.weight(1f).padding(start = 6.dp), style = ui(16, 600, p.ink), maxLines = 1)
        if (action != null) Button(onAction, enabled = ready, contentPadding = PaddingValues(horizontal = 20.dp)) { Text(action, style = ui(15, 600)) }
    }
}

@Composable
fun ReplyPage(nav: Nav, s: ReplyScreen) {
    val p = LocalPalette.current
    val focus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize().background(p.ground).imePadding().navigationBarsPadding()) {
        WriteBar("Reply", nav, if (s.sending) "Posting" else "Post", !s.sending && s.text.text.isNotBlank(), s::send)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
                Text(s.who, style = ui(14, 600, p.violet))
                remember(s.html) { Reader.comment(s.html) }.forEach { BlockView(it, .9f) }
            }
            if (s.html.isNotBlank()) Row(Modifier.padding(vertical = 10.dp)) { Pill("Quote it", false, onClick = s::quote) } else Spacer(Modifier.height(16.dp))
            BasicTextField(
                s.text, s::type, Modifier.fillMaxWidth().heightIn(min = 220.dp).focusRequester(focus), textStyle = reading(), cursorBrush = SolidColor(p.glow),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                decorationBox = { inner -> if (s.text.text.isEmpty()) Text("Say something thoughtful", style = reading(color = p.faint)); inner() },
            )
        }
    }
    LaunchedEffect(s) { focus.requestFocus() }
}

@Composable
fun SubmitPage(nav: Nav, s: SubmitScreen) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.ground).imePadding().navigationBarsPadding()) {
        WriteBar("Submit a story", nav, if (s.sending) "Sending" else "Submit", s.ready, s::send)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp), Arrangement.spacedBy(14.dp)) {
            val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = p.glow, unfocusedBorderColor = p.line)
            OutlinedTextField(s.title, { s.title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, isError = s.title.length > 80, supportingText = { Text("${s.title.length}/80") }, colors = colors)
            OutlinedTextField(s.url, { s.url = it }, Modifier.fillMaxWidth(), label = { Text("Link") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), colors = colors)
            OutlinedTextField(s.text, { s.text = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text("Text") }, colors = colors)
            Text("Leave the link empty to ask a question. With a link, the text becomes the first comment.", style = ui(14, color = p.faint))
        }
    }
}

@Composable
fun LoginPage(nav: Nav, s: LoginScreen) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.ground).imePadding().navigationBarsPadding()) {
        WriteBar("Log in", nav, null, false) {}
        Text("This is Hacker News's own page. Yeti never sees your password.", Modifier.padding(horizontal = 22.dp, vertical = 8.dp), style = ui(14, color = p.soft))
        AndroidView({ c ->
            WebView(c).apply {
                settings.allowFileAccess = false
                webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (nav.stack.lastOrNull() === s) { nav.pop(); nav.say("The login page stopped working. Try again") }
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        android.webkit.CookieManager.getInstance().flush()
                        nav.repo.account.refresh()
                        if (nav.repo.account.user.value != null && nav.stack.lastOrNull() === s) {
                            nav.pop(); nav.say("Logged in as ${nav.repo.account.user.value}"); s.then()
                        }
                    }
                }
                loadUrl("https://news.ycombinator.com/login")
            }
        }, Modifier.fillMaxSize(), onRelease = { it.destroy() })
    }
}

/** A one-line input that looks like a shell prompt. */
@Composable
fun PromptField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, autoFocus: Boolean = false, onDone: () -> Unit = {}) {
    val p = LocalPalette.current
    val keys = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).heightIn(min = 50.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(">", Modifier.padding(end = 10.dp), style = term(16, p.glow, 600))
        BasicTextField(
            value, onChange, Modifier.weight(1f).padding(vertical = 12.dp).focusRequester(focus), singleLine = true, textStyle = meta(15, p.ink), cursorBrush = SolidColor(p.glow),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keys?.hide(); onDone() }),
            decorationBox = { inner -> if (value.isEmpty()) Text(hint, style = meta(15, p.faint), maxLines = 1); inner() },
        )
        if (value.isNotEmpty()) IconAction(Icons.close, "Clear", size = 18.dp) { onChange("") }
    }
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
}
