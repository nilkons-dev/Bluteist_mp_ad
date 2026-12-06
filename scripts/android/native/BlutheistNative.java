package com.blutheist.music;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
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
        @Permission(alias = "notifications", strings = { Manifest.permission.POST_NOTIFICATIONS })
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
    private BroadcastReceiver controlReceiver;

    private PendingIntent controlIntent(Context ctx, String action, int code) {
        Intent i = new Intent(action).setPackage(ctx.getPackageName());
        return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /**
     * A normal notification (it stays in the notification list, under the system's media card) with previous /
     * play-pause / next buttons. The buttons come back to the page as a "controlAction" event.
     * args: show (false removes it), title, artist, playing.
     */
    @PluginMethod
    public void setControls(PluginCall call) {
        final Context ctx = getContext();
        final NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            call.resolve();
            return;
        }
        if (!Boolean.TRUE.equals(call.getBoolean("show", true))) {
            nm.cancel(CTL_ID);
            call.resolve();
            return;
        }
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
                        JSObject o = new JSObject();
                        String a = intent.getAction();
                        o.put("action", ACT_PREV.equals(a) ? "prev" : ACT_NEXT.equals(a) ? "next" : "toggle");
                        notifyListeners("controlAction", o, true);
                    }
                };
                IntentFilter f = new IntentFilter();
                f.addAction(ACT_PREV);
                f.addAction(ACT_TOGGLE);
                f.addAction(ACT_NEXT);
                ContextCompat.registerReceiver(ctx.getApplicationContext(), controlReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
            }
            final boolean playing = Boolean.TRUE.equals(call.getBoolean("playing", false));
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            PendingIntent open = launch == null ? null : PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CTL_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(call.getString("title", "Blutheist"))
                .setContentText(call.getString("artist", ""))
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setOngoing(playing)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_previous, "Previous", controlIntent(ctx, ACT_PREV, 1))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", controlIntent(ctx, ACT_TOGGLE, 2))
                .addAction(android.R.drawable.ic_media_next, "Next", controlIntent(ctx, ACT_NEXT, 3));
            if (open != null) b.setContentIntent(open);
            Notification n = b.build();
            nm.notify(CTL_ID, n);
        } catch (Exception ignored) {
            // no notification permission / channel trouble: the system media card still works
        }
        call.resolve();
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
