package com.jodx.videomusic.spotify

import com.jodx.videomusic.ui.theme.liquidGlass
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceResponse
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Spotify's own login page in a WebView, set up the way Meld's login screen is:
 * stale cookies are cleared first, the desktop page is used, the login page's
 * collapsed layout is patched on every page, and the sp_dc cookie is picked up
 * either at the redirect to open.spotify.com or when that page finishes.
 * JODX never sees the password.
 */
class SpotifyLoginActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tokenFetchStarted = AtomicBoolean(false)
    private var googleHinted = false
    // What the page itself reported (script errors, failed requests): shown under "Details".
    private val events = ArrayDeque<String>()

    private fun note(line: String) {
        if (events.size >= 40) events.removeFirst()
        events.addLast(line)
    }

    private fun short(url: String?): String {
        val u = url?.substringAfter("://")?.substringBefore("?").orEmpty()
        return if (u.length > 90) u.take(90) + "…" else u
    }
    private lateinit var web: WebView
    private lateinit var bar: ProgressBar
    private lateinit var overlay: LinearLayout
    private lateinit var status: TextView
    private lateinit var retry: Button

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SpotifySession.init(this)

        val root = FrameLayout(this)
        // Edge to edge is on by default; keep the page clear of the system bars.
        root.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        // A previous half-finished login leaves cookies that keep the page from showing the form.
        cm.removeAllCookies(null)
        cm.flush()

        web = WebView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // Always within reach: reload when the page shows an error, or leave for the cookie route.
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(Button(this@SpotifyLoginActivity).apply {
                text = "Reload page"
                setOnClickListener { startOver() }
            })
            if (com.jodx.videomusic.data.PasskeyVault.isSupported(this@SpotifyLoginActivity)) {
                addView(Button(this@SpotifyLoginActivity).apply {
                    text = getString(com.jodx.videomusic.R.string.pk_signin)
                    setOnClickListener { usePasskey() }
                })
            }
            addView(Button(this@SpotifyLoginActivity).apply {
                text = "Details"
                setOnClickListener { showDetails() }
            })
            addView(Button(this@SpotifyLoginActivity).apply {
                text = "Use cookie instead"
                setOnClickListener { setResult(RESULT_PASTE_COOKIE); finish() }
            })
        }
        column.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        cm.setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            // The desktop page is the one that logs in and hands out sp_dc.
            userAgentString = USER_AGENT_DESKTOP
        }
        // Google refuses sign-in when the request says which app it comes from
        // (the X-Requested-With header Android's WebView adds). The YouTube
        // login does not hit this because it is not an OAuth hand-off; Spotify's
        // "Continue with Google" is, so the header is dropped here.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(web.settings, emptySet()) }
        }

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 12, Gravity.TOP))

        status = TextView(this).apply { gravity = Gravity.CENTER; textSize = 16f; setPadding(48, 24, 48, 24) }
        retry = Button(this).apply {
            text = "Try again"
            setOnClickListener { startOver() }
        }
        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF121212.toInt())
            visibility = View.GONE
            addView(status)
            addView(retry)
        }
        status.setTextColor(0xFFFFFFFF.toInt())
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        // Passkey first; cancelling it leaves the normal Spotify login below.
        com.jodx.videomusic.data.PasskeyVault.offer(
            this, com.jodx.videomusic.data.PasskeyVault.Service.SPOTIFY, "Spotify",
            onRestored = { setResult(RESULT_OK); finish() }, onSkip = {}
        )

        // Same as Meld's login screen: without a WebChromeClient the page's script
        // errors are invisible and JS dialogs are dropped.
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                if (message != null && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    note("script: ${message.message().take(140)} (${short(message.sourceId())}:${message.lineNumber()})")
                }
                return true
            }
        }

        web.webViewClient = object : WebViewClient() {
            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                note("HTTP ${errorResponse?.statusCode} ${request?.method} ${short(request?.url?.toString())}")
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!overlay.isShown) bar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                bar.visibility = View.GONE
                // Re-created by every navigation inside the login flow, so it runs on every page.
                view?.evaluateJavascript(LAYOUT_FIX_JS, null)
                // Land on the phone number sign-in, the one route that works here.
                if (url?.startsWith("https://accounts.spotify.com") == true) {
                    view?.evaluateJavascript(PHONE_JS, null)
                }
                if (url?.startsWith("https://open.spotify.com") == true) tryFinish()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    showError("Couldn't load the page (${error?.description ?: "network error"}). Check your connection and try again.")
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // Spotify's page needs the desktop browser identity; Google's sign-in
                // pages need a plain mobile Chrome one (no WebView marker). Switched
                // per page, so the hop to Google and back both work.
                val host = request?.url?.host.orEmpty()
                val wanted = if (host == "google.com" || host.endsWith(".google.com")) USER_AGENT_GOOGLE else USER_AGENT_DESKTOP
                if (view?.settings?.userAgentString != wanted) view?.settings?.userAgentString = wanted
                if (url.startsWith("https://open.spotify.com") && cookie("sp_dc") != null) {
                    tryFinish()
                    return true
                }
                // sp_dc not ready yet: let the page load, onPageFinished picks it up.
                return false
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // Returning false would take the whole app down with the renderer.
                showError("The login page crashed. Try again.")
                return true
            }
        }
        web.loadUrl(SpotifyAuth.LOGIN_URL)
    }

    private fun showDetails() {
        val text = if (events.isEmpty()) "Nothing reported yet." else events.joinToString("\n")
        AlertDialog.Builder(this)
            .setTitle("What the page reported")
            .setMessage(text)
            .setPositiveButton("Copy") { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Spotify login details", text))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun startOver() {
        overlay.visibility = View.GONE
        tokenFetchStarted.set(false)
        events.clear()
        CookieManager.getInstance().removeAllCookies(null)
        web.loadUrl(SpotifyAuth.LOGIN_URL)
    }

    private fun showError(message: String) {
        bar.visibility = View.GONE
        status.text = message
        retry.visibility = View.VISIBLE
        overlay.visibility = View.VISIBLE
    }

    private fun tryFinish() {
        val spDc = cookie("sp_dc") ?: return
        if (!tokenFetchStarted.compareAndSet(false, true)) return
        status.text = "Connecting to Spotify…"
        retry.visibility = View.GONE
        overlay.visibility = View.VISIBLE
        bar.visibility = View.VISIBLE
        web.stopLoading()
        web.loadUrl("about:blank")
        scope.launch {
            val result = SpotifySession.signIn(spDc, cookie("sp_key").orEmpty())
            if (result.isSuccess) {
                setResult(RESULT_OK)
                finish()
            } else {
                val why = result.exceptionOrNull()?.message?.take(160).orEmpty()
                showError("Spotify sign-in failed. $why".trim())
            }
        }
    }

    private fun usePasskey() {
        com.jodx.videomusic.data.PasskeyVault.restoreAll(
            this,
            getString(com.jodx.videomusic.R.string.pk_prompt_title),
            getString(com.jodx.videomusic.R.string.pk_prompt_signin),
            getString(com.jodx.videomusic.R.string.pk_cancel)
        ) { r ->
            if (r.cancelled) return@restoreAll
            if (r.spotify) {
                setResult(RESULT_OK)
                finish()
            } else {
                android.widget.Toast.makeText(this, getString(com.jodx.videomusic.R.string.pk_nothing), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun cookie(name: String): String? =
        CookieManager.getInstance().getCookie("https://open.spotify.com")
            ?.split(";")?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")?.takeIf { it.isNotBlank() }

    override fun onDestroy() {
        scope.cancel()
        web.destroy()
        super.onDestroy()
    }

    companion object {
        /** Result code: the user asked for the paste-a-cookie route instead. */
        const val RESULT_PASTE_COOKIE = 2

        private const val USER_AGENT_GOOGLE =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private const val USER_AGENT_DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        // Clicks "Continue with phone number" once the page has drawn it. Retries for a few
        // seconds because the page is rendered by script; stops after the first click.
        private const val PHONE_JS = """
            (function () {
              try {
                if (window.__jodxPhone) return;
                window.__jodxPhone = true;
                var tries = 0;
                var t = setInterval(function () {
                  tries++;
                  var els = document.querySelectorAll('button, a');
                  for (var i = 0; i < els.length; i++) {
                    if (/phone/i.test(els[i].textContent || '')) {
                      els[i].click();
                      clearInterval(t);
                      return;
                    }
                  }
                  if (tries > 20) clearInterval(t);
                }, 300);
              } catch (e) {}
            })();
        """

        // The login page's <main> collapses to zero height in a phone WebView; this unpins it.
        private const val LAYOUT_FIX_JS = """
            (function () {
              try {
                var id = 'koda-login-layout-fix';
                if (!document.getElementById(id)) {
                  var st = document.createElement('style');
                  st.id = id;
                  st.textContent =
                    'html, body { height: auto !important; min-height: 100% !important; overflow: visible !important; }' +
                    'body > div { height: auto !important; min-height: 100% !important; }' +
                    'main { position: static !important; height: auto !important;' +
                    '       min-height: 100dvh !important; max-height: none !important;' +
                    '       overflow: visible !important; }';
                  document.head.appendChild(st);
                }
              } catch (e) {}
            })();
        """
    }
}
