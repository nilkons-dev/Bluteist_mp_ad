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
import kotlinx.coroutines.CompletableDeferred

/** Hands the sign-in screen's answer back to the coroutine that opened it. Main thread only. */
object SpotifySignIn {
    private var pending: CompletableDeferred<String?>? = null

    /** Shows the sign-in screen; the `sp_dc` cookie, or null when it was closed. */
    suspend fun request(context: Context): String? {
        pending?.complete(null)
        val answer = CompletableDeferred<String?>()
        pending = answer
        context.startActivity(Intent(context, SpotifyLoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return answer.await()
    }

    fun finish(cookie: String?) {
        pending?.complete(cookie)
        pending = null
    }
}

/**
 * Spotify sign-in in a WebView of its own (scripts/android/native/SpotifyLoginActivity.java). Once Spotify's web
 * player has set its `sp_dc` session cookie, that cookie is handed back and the screen closes. It never leaves the phone.
 */
class SpotifyLoginActivity : ComponentActivity() {
    private var web: WebView? = null
    private var done = false

    // Spotify's sign-in can finish without any page load (it moves on inside the page), so the cookie is also polled
    private val poll = object : Runnable {
        override fun run() {
            checkCookie()
            if (!done) web?.postDelayed(this, 700)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = WebView(this)
        web = page
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // edge to edge is forced from Android 15: keep the page clear of the system bars and the keyboard
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)

        page.settings.javaScriptEnabled = true
        page.settings.domStorageEnabled = true
        // some sign-in providers refuse an embedded "wv" browser: present as the plain mobile Chrome it is
        page.settings.userAgentString = page.settings.userAgentString.replace("; wv", "").replace(" Version/4.0", "")

        // a sign-in is always a fresh one: a session left over from before is never taken for it
        if (savedInstanceState == null) clearSpotifyCookies()
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(page, true)

        page.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                checkCookie()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                checkCookie()
            }

            // the web player may try to open the Spotify app (spotify:, intent:): stay here
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https" && request.url.scheme != "http"
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page.canGoBack()) page.goBack() else finish()
            }
        })
        page.loadUrl("https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F")
        page.postDelayed(poll, 700)
    }

    private fun checkCookie() {
        if (done) return
        val all = CookieManager.getInstance().getCookie("https://open.spotify.com") ?: return
        val cookie = all.split(";").map { it.trim() }.firstOrNull { it.startsWith("sp_dc=") && it.length > 6 } ?: return
        done = true
        SpotifySignIn.finish(cookie.substring(6))
        finish()
    }

    override fun onDestroy() {
        // left by the launcher or the system after signing in: the session is still taken
        if (!isChangingConfigurations) checkCookie()
        web?.removeCallbacks(poll)
        web?.let {
            it.stopLoading()
            it.destroy()
        }
        web = null
        // closed without signing in (after a sign-in this finds nothing waiting)
        if (!isChangingConfigurations) SpotifySignIn.finish(null)
        super.onDestroy()
    }

    /** Signs the web view out of Spotify only: its cookie jar is shared with the rest of the app. */
    private fun clearSpotifyCookies() {
        runCatching {
            val cookies = CookieManager.getInstance()
            val urls = listOf(
                "https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com",
                "https://spotify.com", "https://api.spotify.com", "https://spclient.wg.spotify.com",
            )
            for (url in urls) {
                val all = cookies.getCookie(url) ?: continue
                for (part in all.split(";")) {
                    val name = part.substringBefore('=').trim()
                    if (name.isEmpty()) continue
                    val gone = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
                    cookies.setCookie(url, gone)
                    cookies.setCookie(url, "$gone; Domain=.spotify.com")
                    cookies.setCookie(url, "$gone; Domain=${url.removePrefix("https://")}")
                }
            }
            cookies.flush()
        }.onFailure { android.util.Log.w("blutheist", "spotify: clearing cookies", it) }
    }
}
