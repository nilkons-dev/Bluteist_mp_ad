package com.blutheist.music;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.widget.RemoteViews;
import android.content.pm.PackageManager;
import android.media.audiofx.Visualizer;
import android.content.IntentFilter;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import com.getcapacitor.JSArray;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.annotation.ActivityCallback;
import android.os.Build;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

/**
 * Runtime permissions the web layer can't ask for by itself:
 *  - reading the music on the phone (READ_MEDIA_AUDIO on Android 13+, READ_EXTERNAL_STORAGE before)
 *  - showing the playback notification (POST_NOTIFICATIONS on Android 13+)
 */
@CapacitorPlugin(
    name = "BlutheistNative",
    permissions = {
        @Permission(alias = "audio33", strings = { Manifest.permission.READ_MEDIA_AUDIO }),
        @Permission(alias = "audioLegacy", strings = { Manifest.permission.READ_EXTERNAL_STORAGE }),
        @Permission(alias = "notifications", strings = { Manifest.permission.POST_NOTIFICATIONS }),
        @Permission(alias = "spectrum", strings = { Manifest.permission.RECORD_AUDIO })
    }
)
public class BlutheistNative extends Plugin {

    /** Audio files handed to the app before the page was ready (a cold "Open with"), waiting to be taken. */
    private static final List<String> PENDING_OPEN = Collections.synchronizedList(new ArrayList<String>());
    private static BlutheistNative instance;
    private PowerManager.WakeLock wake;

    @Override
    public void load() {
        instance = this;
    }

    /** Called from MainActivity (any thread) with the path of a file the user opened with Blutheist. */
    static void deliverOpenedFile(String path) {
        PENDING_OPEN.add(path);
        if (instance != null) instance.notifyListeners("openFiles", new JSObject(), true);
    }


    private String audioAlias() {
        return Build.VERSION.SDK_INT >= 33 ? "audio33" : "audioLegacy";
    }

    private void respond(PluginCall call, boolean granted) {
        JSObject ret = new JSObject();
        ret.put("granted", granted);
        call.resolve(ret);
    }

    @PluginMethod
    public void audioPermission(PluginCall call) {
        respond(call, getPermissionState(audioAlias()) == PermissionState.GRANTED);
    }

    @PluginMethod
    public void requestAudioPermission(PluginCall call) {
        if (getPermissionState(audioAlias()) == PermissionState.GRANTED) {
            respond(call, true);
            return;
        }
        requestPermissionForAlias(audioAlias(), call, "audioPermsCallback");
    }

    @PermissionCallback
    private void audioPermsCallback(PluginCall call) {
        respond(call, getPermissionState(audioAlias()) == PermissionState.GRANTED);
    }

    @PluginMethod
    public void requestNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notifications") == PermissionState.GRANTED) {
            respond(call, true);
            return;
        }
        requestPermissionForAlias("notifications", call, "notificationsCallback");
    }

    @PermissionCallback
    private void notificationsCallback(PluginCall call) {
        respond(call, getPermissionState("notifications") == PermissionState.GRANTED);
    }


    /* ------------------------------------------------------------------ controls in the notification list */

    private static final String CTL_CHANNEL = "blutheist_controls";
    private static final int CTL_ID = 7311;
    private static final String ACT_PREV = "com.blutheist.music.CTL_PREV";
    private static final String ACT_TOGGLE = "com.blutheist.music.CTL_TOGGLE";
    private static final String ACT_NEXT = "com.blutheist.music.CTL_NEXT";
    private static final String ACT_BACK = "com.blutheist.music.CTL_BACK30";
    private static final String ACT_FWD = "com.blutheist.music.CTL_FWD30";
    private BroadcastReceiver controlReceiver;

    // What the notification currently shows, so a native play / pause can redraw it with the page asleep.
    private static BlutheistNative self;
    private String ctlTitle = "Blutheist";
    private String ctlArtist = "";
    private String ctlArtUrl = "";
    private android.graphics.Bitmap ctlArt = null;
    private boolean ctlShown = false;

    private PendingIntent controlIntent(Context ctx, String action, int code) {
        Intent i = new Intent(action).setPackage(ctx.getPackageName());
        return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Called by the native player when playback starts or stops by itself (notification button, focus loss ...). */
    static void onNativePlayState(final boolean playing) {
        final BlutheistNative n = self;
        if (n == null || !n.ctlShown) return;
        new Thread(() -> n.postControls(playing)).start();
    }

    private android.graphics.Bitmap fetchArt(String url) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(5000);
            try (java.io.InputStream in = c.getInputStream()) {
                byte[] data = readAll(in);
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                int sample = 1;
                while (o.outWidth / (sample * 2) >= 256 && o.outHeight / (sample * 2) >= 256) sample *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = sample;
                return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < 4_000_000) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private synchronized void postControls(boolean playing) {
        final Context ctx = getContext();
        final NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CTL_CHANNEL, "Playback controls", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            if (controlReceiver == null) {
                controlReceiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent intent) {
                        String a = intent.getAction();
                        // Play / pause and the 30 s skips are done by the native player itself: they work with the
                        // screen off and the page asleep. Only previous / next need the page (it owns the queue).
                        if (ACT_TOGGLE.equals(a)) {
                            if (BlutheistAudio.nativeToggle()) return;
                        } else if (ACT_BACK.equals(a)) {
                            if (BlutheistAudio.nativeSeekBy(-30000)) return;
                        } else if (ACT_FWD.equals(a)) {
                            if (BlutheistAudio.nativeSeekBy(30000)) return;
                        }
                        JSObject o = new JSObject();
                        o.put("action", ACT_PREV.equals(a) ? "prev" : ACT_NEXT.equals(a) ? "next" : ACT_BACK.equals(a) ? "back30" : ACT_FWD.equals(a) ? "fwd30" : "toggle");
                        notifyListeners("controlAction", o, true);
                    }
                };
                IntentFilter f = new IntentFilter();
                f.addAction(ACT_PREV);
                f.addAction(ACT_TOGGLE);
                f.addAction(ACT_NEXT);
                f.addAction(ACT_BACK);
                f.addAction(ACT_FWD);
                ContextCompat.registerReceiver(ctx.getApplicationContext(), controlReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
            }
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            PendingIntent open = launch == null ? null : PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.blutheist_notif);
            rv.setTextViewText(R.id.bn_title, ctlTitle);
            rv.setTextViewText(R.id.bn_artist, ctlArtist);
            if (ctlArt != null) rv.setImageViewBitmap(R.id.bn_logo, ctlArt);
            else rv.setImageViewResource(R.id.bn_logo, R.mipmap.ic_launcher);
            rv.setImageViewResource(R.id.bn_play, playing ? R.drawable.bn_pause : R.drawable.bn_play);
            rv.setOnClickPendingIntent(R.id.bn_prev, controlIntent(ctx, ACT_PREV, 1));
            rv.setOnClickPendingIntent(R.id.bn_back, controlIntent(ctx, ACT_BACK, 4));
            rv.setOnClickPendingIntent(R.id.bn_play, controlIntent(ctx, ACT_TOGGLE, 2));
            rv.setOnClickPendingIntent(R.id.bn_fwd, controlIntent(ctx, ACT_FWD, 5));
            rv.setOnClickPendingIntent(R.id.bn_next, controlIntent(ctx, ACT_NEXT, 3));
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CTL_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_blutheist)
                .setContentTitle(ctlTitle)
                .setContentText(ctlArtist)
                .setStyle(new NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(rv)
                .setCustomBigContentView(rv)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setOngoing(playing)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
            if (ctlArt != null) b.setLargeIcon(ctlArt);
            if (open != null) b.setContentIntent(open);
            nm.notify(CTL_ID, b.build());
        } catch (Exception ignored) {
            // no notification permission / channel trouble: the system media card still works
        }
    }

    /**
     * A normal notification (it stays in the notification list, under the system's media card) with the song's cover,
     * previous / back 30 s / play-pause / forward 30 s / next. args: show (false removes it), title, artist, art (url),
     * playing.
     */
    @PluginMethod
    public void setControls(final PluginCall call) {
        self = this;
        final Context ctx = getContext();
        final NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            call.resolve();
            return;
        }
        if (!Boolean.TRUE.equals(call.getBoolean("show", true))) {
            ctlShown = false;
            nm.cancel(CTL_ID);
            call.resolve();
            return;
        }
        ctlShown = true;
        ctlTitle = call.getString("title", "Blutheist");
        ctlArtist = call.getString("artist", "");
        final String art = call.getString("art", "");
        final boolean playing = Boolean.TRUE.equals(call.getBoolean("playing", false));
        call.resolve();
        new Thread(() -> {
            if (art != null && !art.equals(ctlArtUrl)) {
                // the previous song's cover must not stay on a new song
                ctlArtUrl = art;
                ctlArt = null;
                postControls(playing);
                if (!art.isEmpty()) {
                    android.graphics.Bitmap bm = fetchArt(art);
                    if (art.equals(ctlArtUrl) && bm != null) {
                        ctlArt = bm;
                        postControls(BlutheistAudio.nativePlaying() || playing);
                    }
                }
            } else {
                postControls(playing);
            }
        }).start();
    }

    /* ------------------------------------------------------------------ live spectrum (what is really playing) */

    private Visualizer visualizer;
    private static final int SPEC_BANDS = 30;

    private boolean spectrumGranted() {
        return ContextCompat.checkSelfPermission(getContext(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @PluginMethod
    public void spectrumPermission(PluginCall call) {
        respond(call, spectrumGranted());
    }

    @PluginMethod
    public void requestSpectrumPermission(PluginCall call) {
        if (spectrumGranted()) {
            respond(call, true);
            return;
        }
        requestPermissionForAlias("spectrum", call, "spectrumPermsCallback");
    }

    @PermissionCallback
    private void spectrumPermsCallback(PluginCall call) {
        respond(call, spectrumGranted());
    }

    /**
     * Starts reading the sound the phone is actually outputting (Android's Visualizer on the output mix), so the
     * meter follows the real music without the song ever being routed through the web page's audio graph.
     * Events: "spectrum" { bands: int[30] } 0..100, about 20 times a second.
     */
    @PluginMethod
    public synchronized void spectrumStart(PluginCall call) {
        stopVisualizer();
        if (!spectrumGranted()) {
            respond(call, false);
            return;
        }
        try {
            Visualizer v = new Visualizer(BlutheistAudio.sessionId());
            int[] range = Visualizer.getCaptureSizeRange();
            final int size = Math.min(range[1], 1024);
            v.setCaptureSize(Math.max(range[0], size));
            v.setDataCaptureListener(
                new Visualizer.OnDataCaptureListener() {
                    @Override
                    public void onWaveFormDataCapture(Visualizer vis, byte[] waveform, int samplingRate) {}

                    @Override
                    public void onFftDataCapture(Visualizer vis, byte[] fft, int samplingRate) {
                        final int bins = fft.length / 2;
                        if (bins < 8) return;
                        final double sr = samplingRate / 1000.0; // Hz
                        final double perBin = sr / (bins * 2.0);
                        final double f0 = 40.0;
                        final double f1 = Math.min(16000.0, sr * 0.47);
                        JSArray bands = new JSArray();
                        for (int i = 0; i < SPEC_BANDS; i++) {
                            double lo = f0 * Math.pow(f1 / f0, i / (double) SPEC_BANDS);
                            double hi = f0 * Math.pow(f1 / f0, (i + 1) / (double) SPEC_BANDS);
                            int a = Math.max(1, (int) Math.floor(lo / perBin));
                            int b = Math.max(a, Math.min(bins - 1, (int) Math.ceil(hi / perBin) - 1));
                            double peak = 0;
                            for (int k = a; k <= b; k++) {
                                double re = fft[2 * k];
                                double im = fft[2 * k + 1];
                                double m = Math.sqrt(re * re + im * im);
                                if (m > peak) peak = m;
                            }
                            // 0 dB .. ~42 dB of 8-bit FFT magnitude -> 0..100, tilted up a little toward the treble
                            double db = 20.0 * Math.log10(peak + 1.0) + 2.5 * Math.log(Math.sqrt(lo * hi) / 100.0) / Math.log(2.0);
                            int val = (int) Math.round(Math.max(0, Math.min(1, (db - 6.0) / 38.0)) * 100.0);
                            bands.put(val);
                        }
                        JSObject o = new JSObject();
                        o.put("bands", bands);
                        notifyListeners("spectrum", o);
                    }
                },
                Math.min(Visualizer.getMaxCaptureRate(), 20000),
                false,
                true
            );
            v.setEnabled(true);
            visualizer = v;
            respond(call, true);
        } catch (Throwable t) {
            // some phones refuse the output mix (or the service is busy): the page falls back to its own meter
            stopVisualizer();
            respond(call, false);
        }
    }

    @PluginMethod
    public synchronized void spectrumStop(PluginCall call) {
        stopVisualizer();
        call.resolve();
    }

    private synchronized void stopVisualizer() {
        Visualizer v = visualizer;
        visualizer = null;
        if (v == null) return;
        try {
            v.setEnabled(false);
        } catch (Throwable ignored) {
            // already gone
        }
        try {
            v.release();
        } catch (Throwable ignored) {
            // already gone
        }
    }

    @Override
    protected void handleOnDestroy() {
        stopVisualizer();
    }

    /** The recorded crash report (empty when the last run ended normally). */
    @PluginMethod
    public void lastCrash(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("text", CrashLog.read(getContext()));
        call.resolve(ret);
    }

    @PluginMethod
    public void clearLastCrash(PluginCall call) {
        CrashLog.clear(getContext());
        call.resolve();
    }

    /** Opens Spotify's sign-in screen; resolves with the sp_dc cookie once signed in, rejects if the user backs out. */
    @PluginMethod
    public void spotifyLogin(PluginCall call) {
        Intent intent = new Intent(getContext(), SpotifyLoginActivity.class);
        startActivityForResult(call, intent, "spotifyLoginResult");
    }

    @ActivityCallback
    private void spotifyLoginResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
            JSObject ret = new JSObject();
            ret.put("cookie", result.getData().getStringExtra("cookie"));
            call.resolve(ret);
        } else {
            call.reject("cancelled");
        }
    }

    /** Paths of audio files opened with the app since last asked (and clears them). */
    @PluginMethod
    public void takeOpenFiles(PluginCall call) {
        JSArray arr = new JSArray();
        synchronized (PENDING_OPEN) {
            for (String p : PENDING_OPEN) arr.put(p);
            PENDING_OPEN.clear();
        }
        JSObject ret = new JSObject();
        ret.put("paths", arr);
        call.resolve(ret);
    }

    /**
     * Every folder that holds music, as Android's own media index knows it — the reliable way to find all the songs
     * on the phone (internal storage and SD card) without walking directories the app may not be allowed to list.
     */
    @PluginMethod
    public void audioFolders(PluginCall call) {
        JSObject ret = new JSObject();
        JSArray arr = new JSArray();
        if (getPermissionState(audioAlias()) != PermissionState.GRANTED) {
            ret.put("granted", false);
            ret.put("folders", arr);
            call.resolve(ret);
            return;
        }
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        String selection = MediaStore.Audio.Media.IS_RINGTONE + "=0 AND " + MediaStore.Audio.Media.IS_NOTIFICATION + "=0 AND "
                + MediaStore.Audio.Media.IS_ALARM + "=0";
        try (Cursor c = getContext().getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, new String[] { MediaStore.Audio.Media.DATA }, selection, null, null)) {
            if (c != null) {
                int col = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA);
                while (c.moveToNext()) {
                    String p = c.getString(col);
                    if (p == null) continue;
                    File parent = new File(p).getParentFile();
                    if (parent == null) continue;
                    String dir = parent.getAbsolutePath();
                    Integer n = counts.get(dir);
                    counts.put(dir, n == null ? 1 : n + 1);
                }
            }
        } catch (Exception ignored) {
            // no media index: the page falls back to the standard Music and Download folders
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            JSObject o = new JSObject();
            o.put("path", e.getKey());
            o.put("count", e.getValue());
            arr.put(o);
        }
        ret.put("granted", true);
        ret.put("folders", arr);
        call.resolve(ret);
    }

    /** Holds the CPU awake while a song plays, so the screen can be off. */
    @PluginMethod
    public void keepAwake(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on"));
        try {
            if (on) {
                if (wake == null) {
                    PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Blutheist:playback");
                    wake.setReferenceCounted(false);
                }
                if (!wake.isHeld()) wake.acquire(6L * 60 * 60 * 1000);
            } else if (wake != null && wake.isHeld()) {
                wake.release();
            }
        } catch (Exception ignored) {
        }
        call.resolve();
    }

    /** Asks the system (once, by a dialog) to leave the app running in the background, so playback isn't cut off. */
    @PluginMethod
    public void ignoreBatteryOptimizations(PluginCall call) {
        JSObject ret = new JSObject();
        try {
            PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
            String pkg = getContext().getPackageName();
            boolean already = pm != null && pm.isIgnoringBatteryOptimizations(pkg);
            if (!already) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + pkg));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(i);
            }
            ret.put("granted", already);
        } catch (Exception e) {
            ret.put("granted", false);
        }
        call.resolve(ret);
    }
}
