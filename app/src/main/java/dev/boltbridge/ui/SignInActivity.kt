package dev.boltbridge.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import dev.boltbridge.BuildConfig
import dev.boltbridge.Log
import dev.boltbridge.Store
import dev.boltbridge.ha.SignIn

/** Shows Home Assistant's own login page. The app never sees the password. */
class SignInActivity : Activity() {
    private lateinit var web: WebView
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val signIn = try {
            SignIn(intent.getStringExtra("address").orEmpty(), BuildConfig.DEBUG)
        } catch (e: IllegalArgumentException) { return fail(e.message) }
        val name = intent.getStringExtra("name")?.trim().orEmpty().ifEmpty { "Bolt" }

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                signIn.codeFrom(url)?.let { finishWith(signIn, it, name); return true }
                return !url.startsWith(signIn.baseUrl + "/")
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail("Couldn't open Home Assistant: ${error.description}")
            }
        }
        // The page itself ignores padding, so the frame around it keeps clear instead.
        setContentView(FrameLayout(this).apply { addView(web); keepClearOfSystemBars() })
        web.loadUrl(signIn.loginUrl)
    }

    private fun finishWith(signIn: SignIn, code: String, name: String) {
        if (done) return
        done = true
        web.visibility = android.view.View.INVISIBLE
        Thread {
            val error = try {
                val store = Store(this)
                store.registration = signIn.finish(code, store.deviceId, name, BuildConfig.VERSION_NAME)
                Log.add("connected to Home Assistant")
                null
            } catch (e: Exception) { e.message ?: e.toString() }
            runOnUiThread { if (error != null) fail(error) else finish() }
        }.start()
    }

    private fun fail(why: String?) {
        Log.add("sign-in: $why")
        Toast.makeText(this, why, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        // Don't leave a signed-in browser session behind.
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}
