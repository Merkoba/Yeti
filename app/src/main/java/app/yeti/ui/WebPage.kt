package app.yeti.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.webkit.*
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.yeti.data.hnItemId

/** The original page, darkened where the site allows it. HN links still open in Yeti. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class WebPage(context: Context, url: String, openItem: (Long) -> Unit, onProgress: (Int) -> Unit, private val onGone: () -> Unit) : WebView(context) {
    private val touch = StopTouch()

    init {
        // Claiming the long press is how a WebView is kept from selecting text.
        setOnLongClickListener { touch.active }

        setBackgroundColor(0xFF14171C.toInt())
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
        }

        // Some WebViews report this as supported and then throw.
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val to = request.url.toString()
                if (request.isForMainFrame) hnItemId(to)?.let { openItem(it); return true } // Other HN pages may be here on purpose, such as a profile.
                // Pages may not launch other apps on their own.
                return request.url.scheme !in setOf("http", "https")
            }

            /** Pages run in their own process. Android closes the whole app when it dies unless we say it's handled. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onGone()
                return true
            }
        }
        loadUrl(url)
    }

    /** Left alone, a page keeps playing and running scripts after you leave it or the app. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) onResume() else onPause()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        touch.moved()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) touch.down()
        return super.onTouchEvent(event)
    }
}
