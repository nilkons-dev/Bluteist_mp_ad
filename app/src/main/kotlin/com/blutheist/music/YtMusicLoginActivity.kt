package com.blutheist.music

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.blutheist.music.backend.YtmAuth
import kotlinx.coroutines.CompletableDeferred

/** Hands the sign-in screen's answer back to the coroutine that opened it. Main thread only. */
object YtMusicSignIn {
    private var pending: CompletableDeferred<String?>? = null

    /** Shows the sign-in screen; the session's cookie header, or null when it was closed. */
    suspend fun request(context: Context): String? {
        pending?.complete(null)
        val answer = CompletableDeferred<String?>()
        pending = answer
        context.startActivity(Intent(context, YtMusicLoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return answer.await()
    }

    fun finish(cookie: String?) {
        pending?.complete(cookie)
        pending = null
    }
}

/**
 * Google sign-in for YouTube Music in a WebView. Once music.youtube.com holds a session, its cookie header is handed back and
 * the WebView's cookies are wiped, so no other WebView in the app (the playback token one) is ever signed in.
 */
class YtMusicLoginActivity : ComponentActivity() {
    private var web: WebView? = null
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = WebView(this)
        web = page
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)

        page.settings.javaScriptEnabled = true
        page.settings.domStorageEnabled = true
        page.settings.userAgentString = page.settings.userAgentString.replace("; wv", "").replace(" Version/4.0", "")

        val cookies = CookieManager.getInstance()
        if (savedInstanceState == null) cookies.removeAllCookies(null)
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(page, true)

        page.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                checkSession(url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https"
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page.canGoBack()) page.goBack() else finish()
            }
        })
        page.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F")
    }

    /** Only once the sign-in has landed on YouTube Music itself, so every cookie of the session is in. */
    private fun checkSession(url: String) {
        if (done || !url.startsWith("${YtmAuth.ORIGIN}/")) return
        val header = CookieManager.getInstance().getCookie(YtmAuth.ORIGIN) ?: return
        if (!YtmAuth.hasSession(header)) return
        done = true
        YtMusicSignIn.finish(header)
        finish()
    }

    override fun onDestroy() {
        web?.let {
            it.stopLoading()
            it.destroy()
        }
        web = null
        if (!isChangingConfigurations) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            YtMusicSignIn.finish(null)
        }
        super.onDestroy()
    }
}
