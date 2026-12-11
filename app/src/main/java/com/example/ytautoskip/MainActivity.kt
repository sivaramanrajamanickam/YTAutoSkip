package com.example.ytautoskip

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

class MainActivity : Activity() {

    companion object {
        const val EXTRA_EXIT = "exit"
    }

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var toolsButton: TextView
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var webViewGone = false

    // Servers contacted while an ad is showing (used to learn new ad servers).
    private val adHosts = HashSet<String>()
    @Volatile
    private var adActive = false

    private val script: String by lazy {
        assets.open("autoskip.js").bufferedReader().use { it.readText() }
    }

    // Runs every second from the Android side, so skipping still works when the page's
    // own timers are slowed down in the background, and re-adds the script if it was lost.
    private val watchdog = object : Runnable {
        override fun run() {
            if (destroyed || webViewGone) return
            webView.evaluateJavascript(
                "(function(){if(window.__ytTick){window.__ytTick();return 1;}return 0;})()"
            ) { result ->
                if (result == "0" && !destroyed && !webViewGone) {
                    webView.evaluateJavascript(script, null)
                }
            }
            handler.postDelayed(this, 1000)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_EXIT, false) == true) {
            exitApp()
            return
        }
        EventLog.add("App opened")

        root = FrameLayout(this)
        webView = BackgroundWebView(this)
        root.addView(webView, matchParent())
        setContentView(root)
        addToolsButton()

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // Look like regular mobile Chrome instead of an embedded WebView
            userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
        }
        webView.addJavascriptInterface(Bridge(), "AndroidBridge")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        // Add the script before YouTube's own code starts, on every page.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*"))
            } catch (e: Exception) {
                EventLog.add("Early script not available: ${e.message}")
            }
        }

        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        }
        startForegroundService(Intent(this, KeepAliveService::class.java))

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(intent?.data?.toString() ?: "https://m.youtube.com")
        }
        handler.post(watchdog)
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun addToolsButton() {
        val density = resources.displayMetrics.density
        toolsButton = TextView(this).apply {
            text = "⚙"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            alpha = 0.75f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xAA2B2F77.toInt())
            }
            contentDescription = "Tools"
            setOnClickListener { startActivity(Intent(this@MainActivity, ToolsActivity::class.java)) }
        }
        val size = (40 * density).toInt()
        root.addView(
            toolsButton,
            FrameLayout.LayoutParams(size, size, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = (6 * density).toInt()
            }
        )
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            // Keep web links inside this app; block intent:, vnd.youtube: and similar
            // links so Chrome or the YouTube app never opens by itself.
            val scheme = request.url.scheme ?: return false
            return !(scheme == "http" || scheme == "https")
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val host = request.url.host ?: return null
            if (adActive) synchronized(adHosts) { adHosts.add(host.lowercase()) }
            return if (AdBlocklist.isBlocked(request.url)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else null
        }

        override fun onPageFinished(view: WebView, url: String?) {
            view.evaluateJavascript(script, null)
        }

        // If the web page crashes or Android closes it, reload instead of crashing the app.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            val why = if (detail.didCrash()) "crashed" else "was closed by Android to save memory"
            CrashStore.save(this@MainActivity, "Web page $why. The app reloaded it.")
            EventLog.add("Web page $why, reloading")
            webViewGone = true
            handler.removeCallbacksAndMessages(null)
            root.removeView(view)
            view.destroy()
            handler.post { recreate() }
            return true
        }
    }

    // Fullscreen video
    private inner class Chrome : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            customView = view
            customViewCallback = callback
            webView.visibility = View.GONE
            toolsButton.visibility = View.GONE
            root.addView(view, matchParent())
        }

        override fun onHideCustomView() {
            customView?.let { root.removeView(it) }
            customView = null
            customViewCallback?.onCustomViewHidden()
            customViewCallback = null
            webView.visibility = View.VISIBLE
            toolsButton.visibility = View.VISIBLE
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun adStart() {
            synchronized(adHosts) { adHosts.clear() }
            adActive = true
        }

        @JavascriptInterface
        fun adEnd(durationMs: Double, how: String) {
            adActive = false
            val hosts = synchronized(adHosts) { adHosts.toList().also { adHosts.clear() } }
            Learned.countAd()
            EventLog.add(String.format("Ad gone after %.1fs (%s)", durationMs / 1000, how))
            if (durationMs > 8000) {
                val candidates = hosts.filter { !AdBlocklist.isSafe(it) && !AdBlocklist.isBlockedHost(it) }
                val newly = Learned.noteFailedAdHosts(candidates)
                if (newly.isNotEmpty()) EventLog.add("Learned new ad servers: " + newly.joinToString())
            }
        }

        @JavascriptInterface
        fun adFailed(details: String) {
            Learned.addFailedAd(details)
            EventLog.add("Ad not skipped within 6s")
        }

        @JavascriptInterface
        fun learnSkip(selector: String) {
            if (Learned.addSkipSelector(selector.take(120))) EventLog.add("Learned new skip button: $selector")
        }

        @JavascriptInterface
        fun learnedSkip(): String = Learned.skipSelectorsJson()

        @JavascriptInterface
        fun log(msg: String) {
            EventLog.add(msg.take(300))
        }

        // A real screen tap at a spot on the page (YouTube can ignore script clicks).
        @JavascriptInterface
        fun tap(x: Double, y: Double, viewportWidth: Double) {
            handler.post {
                if (destroyed || webViewGone) return@post
                val target: View = customView ?: webView
                val scale = if (viewportWidth > 0 && target.width > 0) target.width / viewportWidth
                else resources.displayMetrics.density.toDouble()
                val px = (x * scale).toFloat()
                val py = (y * scale).toFloat()
                val t = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, px, py, 0)
                val up = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, px, py, 0)
                target.dispatchTouchEvent(down)
                target.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::webView.isInitialized && !webViewGone) webView.evaluateJavascript("window.__ytBg=false", null)
    }

    override fun onStop() {
        super.onStop()
        if (::webView.isInitialized && !webViewGone) webView.evaluateJavascript("window.__ytBg=true", null)
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized && !webViewGone) {
            webView.onResume()
            webView.resumeTimers()
        }
    }
    // Deliberately no webView.onPause(), so playback continues in the background.

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_EXIT, false)) {
            exitApp()
            return
        }
        intent.data?.let { if (::webView.isInitialized) webView.loadUrl(it.toString()) }
    }

    private fun exitApp() {
        EventLog.add("Stopped by user")
        stopService(Intent(this, KeepAliveService::class.java))
        finishAndRemoveTask()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> webView.webChromeClient?.onHideCustomView()
            webView.canGoBack() -> webView.goBack()
            // Keep playing in the background instead of closing.
            else -> moveTaskToBack(true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized && !webViewGone) webView.saveState(outState)
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        if (isFinishing) stopService(Intent(this, KeepAliveService::class.java))
        if (::webView.isInitialized && !webViewGone) {
            try {
                webView.destroy()
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }
}

/**
 * WebView that always reports its window as visible, so audio and video
 * keep playing when the app is in the background.
 */
class BackgroundWebView(context: Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(View.VISIBLE)
    }
}
