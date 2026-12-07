package dev.adblocker

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/**
 * YouTube without ads, the way Brave does it: our own WebView loads m.youtube.com,
 * a document-start script strips ad data before YouTube's code reads it, and ad
 * requests are blocked at the network layer.
 *
 * Opens from the main screen, from youtube.com / youtu.be links, and from
 * "Share" in the YouTube app ("Watch ad-free").
 */
class YouTubeActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var earlyScript = false
    private val script by lazy { assets.open("youtube_adblock.js").bufferedReader().use { it.readText() } }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BlockEngine.ensureLoaded(this)

        web = WebView(this)
        root = FrameLayout(this)
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        root.applySystemBarPadding()

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, script, YOUTUBE_ORIGINS)
            earlyScript = true
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (isAdRequest(request.url)) EMPTY_RESPONSE() else null

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                // Older WebViews without document-start support: inject as early as we can.
                if (!earlyScript) view.evaluateJavascript(script, null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                keepOrOpenExternally(request.url)

            // Android 5-6 only call this older variant.
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                keepOrOpenExternally(Uri.parse(url))
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                if (msg.message().startsWith("[AdBlockYT]")) Log.i(TAG, msg.message())
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                fullscreenView = view
                fullscreenCallback = callback
                (window.decorView as FrameLayout).addView(
                    view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
                if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }

            override fun onHideCustomView() = exitFullscreen()
        }

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        web.loadUrl(targetUrl(intent))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        web.loadUrl(targetUrl(intent))
    }

    // Android 13+ registers an OnBackInvokedCallback in onCreate; this path is for Android 5-12.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used below Android 13")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        when {
            fullscreenView != null -> exitFullscreen()
            web.canGoBack() -> web.goBack()
            else -> finish()
        }
    }

    private fun exitFullscreen() {
        val view = fullscreenView ?: return
        (window.decorView as FrameLayout).removeView(view)
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars())
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    // Playback keeps going in the background: we deliberately don't call web.onPause().

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    /** YouTube and Google sign-in pages stay here; everything else opens in the user's browser. */
    private fun keepOrOpenExternally(url: Uri): Boolean {
        val host = url.host ?: return true
        val scheme = url.scheme?.lowercase()
        // Only plain web links leave the player; intent:, tel:, market: and app schemes are dropped.
        if (scheme != "https" && scheme != "http") return true
        if (isYouTubeHost(host) || host.endsWith(".google.com") || host == "google.com") return false
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url))
        } catch (_: ActivityNotFoundException) {
        }
        return true
    }

    /** Ad and ad-tracking requests inside the player. */
    private fun isAdRequest(uri: Uri): Boolean {
        val host = uri.host ?: return false
        if (BlockEngine.matcher.isBlocked(host)) return true
        if (!isYouTubeHost(host)) return false
        val path = uri.path ?: return false
        return AD_PATHS.any { path.startsWith(it) }
    }

    private fun targetUrl(intent: Intent?): String {
        val raw = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?.let { URL_IN_TEXT.find(it)?.value }
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return HOME
        val uri = Uri.parse(raw)
        val host = uri.host?.lowercase() ?: return HOME
        return when {
            host == "youtu.be" -> {
                val id = uri.pathSegments.firstOrNull() ?: return HOME
                "https://m.youtube.com/watch?v=" + Uri.encode(id)
            }
            isYouTubeHost(host) -> uri.buildUpon().scheme("https").authority("m.youtube.com").build().toString()
            else -> HOME // never load arbitrary sites here
        }
    }

    private fun isYouTubeHost(host: String) =
        host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"

    companion object {
        private const val TAG = "AdBlockYT"
        private const val HOME = "https://m.youtube.com/"
        private val YOUTUBE_ORIGINS = setOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")
        private val URL_IN_TEXT = Regex("https?://\\S+")
        private val AD_PATHS = listOf(
            "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info",
            "/youtubei/v1/player/ad_break", "/pcs/activeview", "/generate_204",
        )

        private fun EMPTY_RESPONSE() = WebResourceResponse(
            "text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)),
        )
    }
}
