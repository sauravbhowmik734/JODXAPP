package com.jodx.videomusic.instagram

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Instagram (Facebook) login inside the app, like the Spotify sign-in: the page opens in a WebView,
 * and the redirect carrying the code is caught before it loads. JODX never sees the password.
 */
class InstagramLoginActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val state = UUID.randomUUID().toString().take(16)
    private var handled = false
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        InstagramSession.init(this)
        val root = FrameLayout(this)
        root.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        CookieManager.getInstance().apply { setAcceptCookie(true); removeAllCookies(null); flush() }
        web = WebView(this)
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                intercept(request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                intercept(url)
            }
        }
        web.loadUrl(InstagramApi.loginUrl(state))
    }

    private fun intercept(url: String): Boolean {
        if (!url.startsWith(InstagramApi.REDIRECT_URI) || handled) return false
        handled = true
        web.stopLoading()
        val uri = Uri.parse(url)
        val code = uri.getQueryParameter("code")
        if (code == null) {
            Toast.makeText(this, uri.getQueryParameter("error_description") ?: "Instagram login cancelled", Toast.LENGTH_LONG).show()
            finish(); return true
        }
        Toast.makeText(this, "Connecting Instagram...", Toast.LENGTH_SHORT).show()
        scope.launch {
            val msg = runCatching { InstagramApi.completeLogin(code) }
                .fold({ "Connected as @$it" }, { "Instagram: ${it.message}" })
            Toast.makeText(this@InstagramLoginActivity, msg, Toast.LENGTH_LONG).show()
            setResult(RESULT_OK)
            finish()
        }
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        web.destroy()
        super.onDestroy()
    }
}
