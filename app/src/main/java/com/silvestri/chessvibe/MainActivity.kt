package com.silvestri.chessvibe

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var haptics: Haptics

    /** Host of the page currently loaded; read by the bridge's origin check. */
    @Volatile
    private var currentHost: String = ""

    /** Full URL of the page currently loaded — file:// pages have no host. */
    @Volatile
    private var currentUrl: String = ""

    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooser = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        callback.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        )
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        progressBar = findViewById(R.id.progressBar)
        haptics = Haptics(this)

        configureWebView()

        // ---- Native vibration bridge -------------------------------------
        // Exposed as window.Android. The origin check means only pages on an
        // allowed host can actually make it buzz, even though the object itself
        // is injected into every frame.
        webView.addJavascriptInterface(
            HapticBridge(haptics) { isBridgeAllowed() },
            BRIDGE_NAME
        )

        // ---- Tap haptics -------------------------------------------------
        // A light tick on finger-down anywhere in the page. Routed through
        // performHapticFeedback so it respects the system touch-feedback setting.
        webView.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                HapticBridge.tapHapticsEnabled &&
                isBridgeAllowed()
            ) {
                haptics.viewFeedback(view, HapticFeedbackConstants.VIRTUAL_KEY)
            }
            false // never consume — the WebView still handles the gesture
        }

        swipeRefresh.setColorSchemeResources(R.color.chess_green)
        swipeRefresh.setOnRefreshListener {
            haptics.predefined(Haptics.Kind.TICK)
            webView.reload()
        }
        // Only allow pull-to-refresh when the page is already scrolled to the top,
        // otherwise it fights with the board and with in-page scrolling.
        swipeRefresh.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            // If launched from a chess.com link in another app, open that URL;
            // otherwise start at the home page.
            val deepLink = intent?.data?.takeIf { isAllowedHost(it.host.orEmpty()) }
            webView.loadUrl(deepLink?.toString() ?: getString(R.string.start_url))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() = with(webView.settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = false
        displayZoomControls = false
        cacheMode = WebSettings.LOAD_DEFAULT
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // Move/capture sounds should play without a separate tap.
        mediaPlaybackRequiresUserGesture = false
        // Chess.com serves its own mobile layout off the default UA; leave it alone.

        webView.isScrollbarFadingEnabled = true
        webView.overScrollMode = View.OVER_SCROLL_NEVER

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri = request.url
                val url = uri.toString()

                // The bundled fallback page stays in-app.
                if (url.startsWith(ASSET_BASE)) return false

                // Non-http schemes (mailto:, intent:, market:) go to the system.
                if (uri.scheme?.lowercase() !in setOf("http", "https")) {
                    return openExternally(uri)
                }
                // Keep chess.com in-app, push everything else to the browser.
                return if (isAllowedHost(uri.host.orEmpty())) false else openExternally(uri)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                trackLocation(url)
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String) {
                trackLocation(url)
                progressBar.visibility = View.GONE
                swipeRefresh.isRefreshing = false
                if (isBridgeAllowed()) injectHapticShim(view)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                // Chess.com is a single-page app — this fires on client-side
                // navigation, where onPageStarted does not.
                trackLocation(url)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                // Only a failed top-level page load is worth replacing; a dead
                // image or tracker request is not.
                if (request.isForMainFrame && !request.url.toString().startsWith(ASSET_BASE)) {
                    showFallbackPage()
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: android.webkit.WebResourceResponse
            ) {
                if (request.isForMainFrame && errorResponse.statusCode >= 500) {
                    showFallbackPage()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                if (newProgress == 100) progressBar.visibility = View.GONE
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    fileChooser.launch(params.createIntent())
                    true
                } catch (e: ActivityNotFoundException) {
                    filePathCallback = null
                    false
                }
            }
        }
    }

    /**
     * Gives the page a friendlier API than the raw bridge, and makes the standard
     * web `navigator.vibrate()` call route through native vibration — so any
     * existing site code that already asks for vibration just works.
     */
    private fun injectHapticShim(view: WebView) {
        val js = """
            (function () {
              if (window.__chessVibeReady) return;
              var A = window.$BRIDGE_NAME;
              if (!A) return;
              window.__chessVibeReady = true;

              var H = {
                supported: function () { return A.hasVibrator(); },
                amplitude: function () { return A.hasAmplitudeControl(); },
                buzz: function (ms, amp) {
                  if (typeof amp === 'number') A.vibrateAmplitude(ms | 0, amp | 0);
                  else A.vibrate(ms | 0);
                },
                pattern: function (arr, repeat) {
                  A.vibratePattern(arr.join(','), typeof repeat === 'number' ? repeat : -1);
                },
                tick: function () { A.tick(); },
                click: function () { A.click(); },
                heavy: function () { A.heavy(); },
                doubleClick: function () { A.doubleClick(); },
                cancel: function () { A.cancel(); },
                setTapHaptics: function (on) { A.setTapHapticsEnabled(!!on); }
              };
              window.NativeHaptics = H;

              // Route navigator.vibrate through the native motor.
              try {
                navigator.vibrate = function (arg) {
                  if (Array.isArray(arg)) H.pattern(arg, -1);
                  else H.buzz(arg);
                  return true;
                };
              } catch (e) {}

              document.dispatchEvent(new Event('nativehapticsready'));
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    private fun openExternally(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No app can open that link", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun trackLocation(url: String) {
        currentUrl = url
        currentHost = Uri.parse(url).host.orEmpty()
    }

    private fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase()
        return ALLOWED_HOSTS.any { h == it || h.endsWith(".$it") }
    }

    /**
     * The bridge answers to chess.com and to our own bundled page, nothing else.
     * Called from the WebView's JS thread, so it only reads @Volatile fields.
     */
    private fun isBridgeAllowed(): Boolean =
        isAllowedHost(currentHost) || currentUrl.startsWith(ASSET_BASE)

    /** Swap in the bundled offline page (assets/index.html). */
    private fun showFallbackPage() {
        swipeRefresh.isRefreshing = false
        progressBar.visibility = View.GONE
        webView.loadUrl(FALLBACK_URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        webView.onPause()
        haptics.cancel()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // launchMode is singleTop, so a chess.com link tapped while we're already
        // running arrives here rather than in onCreate.
        intent.data
            ?.takeIf { isAllowedHost(it.host.orEmpty()) }
            ?.let { webView.loadUrl(it.toString()) }
    }

    override fun onDestroy() {
        haptics.cancel()
        webView.removeJavascriptInterface(BRIDGE_NAME)
        webView.stopLoading()
        webView.loadUrl("about:blank")
        // Detach before destroying — Chromium complains (and can leak a native
        // handle) if the view is still in the hierarchy.
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val BRIDGE_NAME = "Android"

        /** Hosts kept inside the app, and the only ones the bridge answers to. */
        private val ALLOWED_HOSTS = setOf("chess.com", "chesscomfiles.com")

        /** Everything bundled in app/src/main/assets is served from here. */
        private const val ASSET_BASE = "file:///android_asset/"
        private const val FALLBACK_URL = ASSET_BASE + "index.html"
    }
}
