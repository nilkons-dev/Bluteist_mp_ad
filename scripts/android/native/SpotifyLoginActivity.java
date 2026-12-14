package com.blutheist.music;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * Spotify sign-in in a WebView of its own — the Android counterpart of the desktop sign-in window. Once Spotify's
 * web player has set its sp_dc session cookie, that cookie is handed back to the app (which is how a Spotify
 * account is connected) and the screen closes. The cookie never leaves the phone.
 */
public class SpotifyLoginActivity extends Activity {
    private WebView web;
    private boolean done = false;

    /**
     * Signs the phone's web view out of Spotify. The web view keeps its cookies between visits, so without this the
     * sign-in screen recognised the old account and handed back the same session: "Disconnect" changed nothing.
     * Only Spotify's own cookies are removed (the cookie jar is shared with the rest of the app).
     */
    static void clearSpotifyCookies() {
        try {
            CookieManager cm = CookieManager.getInstance();
            String[] urls = new String[] {
                    "https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com",
                    "https://spotify.com", "https://api.spotify.com", "https://spclient.wg.spotify.com" };
            for (String url : urls) {
                String all = cm.getCookie(url);
                if (all == null) continue;
                for (String part : all.split(";")) {
                    int eq = part.indexOf('=');
                    String name = (eq > 0 ? part.substring(0, eq) : part).trim();
                    if (name.isEmpty()) continue;
                    String gone = name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/";
                    cm.setCookie(url, gone);
                    cm.setCookie(url, gone + "; Domain=.spotify.com");
                    cm.setCookie(url, gone + "; Domain=" + url.replace("https://", ""));
                }
            }
            cm.flush();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // Some sign-in providers refuse an embedded "wv" browser; present as the plain mobile Chrome it is.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace(" Version/4.0", ""));

        // A sign-in is always a fresh one: a session left over from before is never taken for it.
        clearSpotifyCookies();
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                checkCookie();
            }
        });
        web.loadUrl("https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F");
    }

    private void checkCookie() {
        if (done) return;
        String all = CookieManager.getInstance().getCookie("https://open.spotify.com");
        if (all == null) return;
        for (String part : all.split(";")) {
            String p = part.trim();
            if (p.startsWith("sp_dc=") && p.length() > 6) {
                done = true;
                Intent data = new Intent();
                data.putExtra("cookie", p.substring(6));
                setResult(Activity.RESULT_OK, data);
                finish();
                return;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        setResult(Activity.RESULT_CANCELED);
        finish();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
