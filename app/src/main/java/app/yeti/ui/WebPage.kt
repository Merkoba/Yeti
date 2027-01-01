package app.yeti.ui

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.yeti.data.hnItemId

/** The original page, darkened where the site allows it. HN links still open in Yeti. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class WebPage(context: Context, url: String, openItem: (Long) -> Unit, onProgress: (Int) -> Unit) : WebView(context) {
    init {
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
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val to = request.url.toString()
                hnItemId(to)?.let { openItem(it); return true } // Other HN pages may be here on purpose, such as a profile.
                // Pages may not launch other apps on their own.
                return request.url.scheme !in setOf("http", "https")
            }
        }
        loadUrl(url)
    }
}
