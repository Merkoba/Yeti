package app.yeti

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.yeti.data.Repo
import app.yeti.ui.Nav
import app.yeti.ui.Root

class YetiApp : Application() {
    /** Tests swap this for one that talks to a local server. */
    var makeRepo: () -> Repo = { Repo(this) }
    val repo: Repo by lazy { makeRepo() }
}

class MainActivity : ComponentActivity() {
    private val nav: Nav by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        nav.repo.onForeground()
        if (savedInstanceState == null) nav.onIntent(intent)
        setContent { Root(nav) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); nav.onIntent(intent) }

    override fun onStart() { super.onStart(); nav.repo.onForeground() }
    override fun onStop() { super.onStop(); nav.savePlaces(); nav.repo.onBackground() }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val forward = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> true
            KeyEvent.KEYCODE_VOLUME_UP -> false
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) return nav.volume(forward) || super.dispatchKeyEvent(event)
        // Swallow the release too, or the system volume panel appears.
        return nav.repo.prefs.value.volumeKeys && nav.stack.isNotEmpty() || super.dispatchKeyEvent(event)
    }
}
