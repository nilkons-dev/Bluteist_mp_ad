package com.blutheist.music;

import android.annotation.TargetApi;
import android.os.Build;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

public class MainActivity extends BridgeActivity {
    /** Last system-bar insets in CSS pixels (top, bottom, left, right), re-sent to every page that loads. */
    private volatile String insetsJs = null;
    /** Edge-to-edge (transparent bars, the page paints behind them) on Android 11+; older phones keep the classic window. */
    private boolean edgeToEdge = false;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        CrashLog.install(getApplicationContext());
        // Local plugins must be registered before super.onCreate().
        registerPlugin(BlutheistNative.class);
        registerPlugin(BlutheistAudio.class);
        super.onCreate(savedInstanceState);
        CrashLog.recordPreviousExit(getApplicationContext());
        setupSystemBars();
        useHighestRefreshRate();
        guardRenderer();
        handleOpenIntent(getIntent());
    }

    /**
     * One system-bar strategy for every phone. Android 15 forces edge-to-edge (the page used to slide under the
     * status bar there while older phones placed it below), so the same layout is now used everywhere it is reliable:
     * transparent bars, the real inset sizes handed to the page as CSS variables (--bl-sat / --bl-sab / --bl-sal /
     * --bl-sar), and the keyboard shrinking the page. The page paints behind the bars, so a bar always has the
     * colour of the screen under it. Older phones (below Android 11) keep the classic window and get their bar
     * colour from {@link #bars}.
     */
    private void setupSystemBars() {
        final Window window = getWindow();
        final Bridge bridge = getBridge();
        if (bridge == null || bridge.getWebView() == null) return;
        bridge.getWebView().addJavascriptInterface(bars, "BlutheistBars");
        // The page's renderer keeps its high priority even when the app is in the background, so a song keeps
        // playing smoothly with the screen off (the page itself sleeps its animations then); in the foreground the
        // app simply gets everything the phone can give.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            bridge.getWebView().setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }
        window.setStatusBarColor(Color.BLACK);
        window.setNavigationBarColor(Color.BLACK);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(false);
            controller.setAppearanceLightNavigationBars(false);
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;

        edgeToEdge = true;
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }
        final View content = findViewById(android.R.id.content);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            boolean keyboard = ime.bottom > sys.bottom;
            // The keyboard shrinks the page (the viewport is set to resize with it); bars are the page's own padding.
            v.setPadding(0, 0, 0, keyboard ? ime.bottom : 0);
            float d = getResources().getDisplayMetrics().density;
            insetsJs =
                "(function(){var s=document.documentElement.style;"
                    + "s.setProperty('--bl-sat','" + (sys.top / d) + "px');"
                    + "s.setProperty('--bl-sab','" + (keyboard ? 0 : sys.bottom / d) + "px');"
                    + "s.setProperty('--bl-sal','" + (sys.left / d) + "px');"
                    + "s.setProperty('--bl-sar','" + (sys.right / d) + "px');})()";
            pushInsets();
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(content);
    }

    /**
     * While the app is in use it asks the display for its highest refresh rate (90 / 120 Hz where the phone has it),
     * at the screen's current resolution, so scrolling and animations get every frame the hardware can show.
     */
    private void useHighestRefreshRate() {
        try {
            final Display d = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ? getDisplay() : getWindowManager().getDefaultDisplay();
            if (d == null) return;
            final Display.Mode cur = d.getMode();
            Display.Mode best = cur;
            for (Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight() && m.getRefreshRate() > best.getRefreshRate()) best = m;
            }
            final WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            lp.preferredRefreshRate = best.getRefreshRate();
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {
            // the phone keeps its own refresh rate
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        useHighestRefreshRate();
    }

    private void pushInsets() {
        final String js = insetsJs;
        final Bridge bridge = getBridge();
        if (js == null || bridge == null || bridge.getWebView() == null) return;
        final WebView wv = bridge.getWebView();
        wv.post(() -> wv.evaluateJavascript(js, null));
    }

    /** Called by the page (preboot) to colour the bars on phones that are not edge-to-edge. */
    public final class BarsBridge {
        /** Light theme: dark status / navigation bar icons; dark theme: light ones. */
        @JavascriptInterface
        public void setLight(final boolean light) {
            runOnUiThread(() -> {
                try {
                    if (!edgeToEdge) {
                        // Classic window (below Android 11): the bars carry the theme's own colour.
                        int bar = light ? Color.parseColor("#FAF7F0") : Color.BLACK;
                        getWindow().setStatusBarColor(bar);
                        getWindow().setNavigationBarColor(bar);
                    }
                    WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
                    if (c != null) {
                        c.setAppearanceLightStatusBars(light);
                        c.setAppearanceLightNavigationBars(light);
                    }
                } catch (Exception ignored) {
                    // the icons keep their colour
                }
            });
        }

        @JavascriptInterface
        public void setColor(final String hex) {
            if (edgeToEdge) return; // the page itself is under the bars
            runOnUiThread(() -> {
                try {
                    int c = Color.parseColor(hex);
                    getWindow().setStatusBarColor(c);
                    getWindow().setNavigationBarColor(c);
                } catch (Exception ignored) {
                    // a bad colour string just leaves the bars as they are
                }
            });
        }
    }
    private final BarsBridge bars = new BarsBridge();

    /** The page keeps running with the screen off, so the queue moves on and the lock screen answers. */
    private void keepPageRunning() {
        try {
            final Bridge b = getBridge();
            if (b != null && b.getWebView() != null) b.getWebView().resumeTimers();
        } catch (Exception ignored) {
            // nothing to resume
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        keepPageRunning();
    }

    @Override
    protected void onStop() {
        super.onStop();
        keepPageRunning();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleOpenIntent(intent);
    }

    /** "Open with Blutheist" on an audio file: copy it where the music engine can read it, then hand the path over. */
    private void handleOpenIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        final Uri uri;
        if (Intent.ACTION_VIEW.equals(action)) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(action)) {
            uri = (Uri) intent.getParcelableExtra(Intent.EXTRA_STREAM);
        } else {
            return;
        }
        if (uri == null) return;
        final String type = intent.getType();
        final String scheme = uri.getScheme();
        if (!"content".equals(scheme) && !"file".equals(scheme)) return; // blutheist:// links are the page's business
        final android.content.Context ctx = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String path = OpenedAudio.toPath(ctx, uri, type);
                if (path != null) BlutheistNative.deliverOpenedFile(path);
            }
        }).start();
    }

    /**
     * Android's WebView runs the page in a separate process. If the system kills it (low memory) or it crashes,
     * an app that doesn't handle onRenderProcessGone is killed with it. Here the page is simply rebuilt, and the
     * event is recorded so the next start can say what happened and fall back to lighter graphics.
     */
    private void guardRenderer() {
        final Bridge bridge = getBridge();
        if (bridge == null) return;
        bridge.setWebViewClient(
            new BridgeWebViewClient(bridge) {
                @Override
                public void onPageCommitVisible(WebView view, String url) {
                    super.onPageCommitVisible(view, url);
                    pushInsets(); // the new document gets the bar sizes before its first paint
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    pushInsets();
                }

                @Override
                @TargetApi(Build.VERSION_CODES.O)
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    CrashLog.note(
                        getApplicationContext(),
                        "WEB ENGINE " + (detail.didCrash() ? "CRASHED" : "WAS KILLED BY THE SYSTEM (low memory)")
                            + " (renderer priority at exit: " + detail.rendererPriorityAtExit() + ")"
                    );
                    if (CrashLog.rendererLoop(getApplicationContext(), 3, 60_000L)) {
                        // It keeps dying: stop here instead of restarting forever.
                        runOnUiThread(MainActivity.this::finish);
                        return true;
                    }
                    runOnUiThread(MainActivity.this::recreate);
                    return true;
                }
            }
        );
    }
}
