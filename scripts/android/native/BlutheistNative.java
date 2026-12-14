package com.blutheist.music;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.media.audiofx.Visualizer;
import android.content.IntentFilter;
import androidx.core.content.ContextCompat;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import com.getcapacitor.JSArray;
import android.content.ContentUris;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.Size;
import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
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
     * Starts reading the sound the phone is actually outputting (Android's Visualizer on the players' shared audio
     * session, BlutheistAudio.sessionId), so the meter follows the real music without the song ever being routed
     * through the web page's audio graph: playback is untouched, whatever the equalizer is doing.
     * Events: "spectrum" { bands: int[30] } 0..100, about 25 times a second.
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
            final int size = Math.min(range[1], 2048); // finer bass bands; still cheap at ~25 reads a second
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
                            final double lo = f0 * Math.pow(f1 / f0, i / (double) SPEC_BANDS);
                            final double hi = f0 * Math.pow(f1 / f0, (i + 1) / (double) SPEC_BANDS);
                            final double centre = Math.sqrt(lo * hi);
                            final double pa = lo / perBin;
                            final double pb = hi / perBin;
                            double level;
                            if (pb - pa < 1.5) {
                                // narrower than a bin (the bass): read between the two bins either side of the centre
                                final double pos = Math.max(1.0, centre / perBin);
                                final int k0 = Math.min(bins - 2, (int) Math.floor(pos));
                                final double t = Math.min(1.0, pos - k0);
                                level = fftMag(fft, k0) * (1 - t) + fftMag(fft, k0 + 1) * t;
                            } else {
                                // wider: the band's loudest bin and its RMS, so a single tone shows and a noisy band is not spiky
                                final int a = Math.max(1, (int) Math.floor(pa));
                                final int b = Math.max(a, Math.min(bins - 1, (int) Math.ceil(pb) - 1));
                                double peak = 0;
                                double sq = 0;
                                for (int k = a; k <= b; k++) {
                                    final double m = fftMag(fft, k);
                                    if (m > peak) peak = m;
                                    sq += m * m;
                                }
                                level = 0.5 * peak + 0.5 * Math.sqrt(sq / (b - a + 1));
                            }
                            // dB of the 8-bit FFT magnitude, tilted 3 dB an octave from 1 kHz (music falls away toward the treble),
                            // 0..100 with a decimal
                            final double db = 20.0 * Math.log10(level + 1.0) + 3.0 * Math.log(centre / 1000.0) / Math.log(2.0);
                            final double val = Math.max(0, Math.min(1, (db - 4.0) / 40.0)) * 100.0;
                            try {
                                bands.put(Math.round(val * 10.0) / 10.0);
                            } catch (Throwable ignored) {
                                bands.put(0);
                            }
                        }
                        JSObject o = new JSObject();
                        o.put("bands", bands);
                        notifyListeners("spectrum", o);
                    }
                },
                Math.min(Visualizer.getMaxCaptureRate(), 25000),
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

    /** Magnitude of FFT bin k in Visualizer's layout: bin 0's real part and Nyquist share the first pair, then re/im pairs. */
    private static double fftMag(byte[] fft, int k) {
        final double re = fft[2 * k];
        final double im = fft[2 * k + 1];
        return Math.sqrt(re * re + im * im);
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


    /* ------------------------------------------------------------------ delete a song from the phone for good */

    private Uri audioUriForPath(String path) {
        try (Cursor c = getContext().getContentResolver().query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            new String[]{MediaStore.Audio.Media._ID},
            MediaStore.Audio.Media.DATA + "=?",
            new String[]{path},
            null
        )) {
            if (c != null && c.moveToFirst()) return android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
        } catch (Throwable ignored) {
            // not in the media index
        }
        return null;
    }

    /**
     * Deletes an audio file permanently. Files the app may touch go straight away; for the others Android 11+ shows its
     * own "allow Blutheist to delete this?" sheet (that consent is the system's rule, not ours).
     * args: path. Resolves { ok }.
     */
    @PluginMethod
    public void deleteAudio(final PluginCall call) {
        final String path = call.getString("path");
        final JSObject r = new JSObject();
        if (path == null || path.isEmpty()) {
            r.put("ok", false);
            call.resolve(r);
            return;
        }
        boolean ok = false;
        try {
            final File f = new File(path);
            ok = !f.exists() || f.delete();
        } catch (SecurityException ignored) {
            // fall through to the media index
        }
        final Uri uri = ok ? null : audioUriForPath(path);
        if (!ok && uri != null) {
            try {
                ok = getContext().getContentResolver().delete(uri, null, null) > 0;
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        final android.app.PendingIntent pi = MediaStore.createDeleteRequest(getContext().getContentResolver(), Collections.singletonList(uri));
                        final androidx.activity.ComponentActivity act = (androidx.activity.ComponentActivity) getActivity();
                        act.runOnUiThread(() -> {
                            final androidx.activity.result.ActivityResultLauncher<androidx.activity.result.IntentSenderRequest>[] holder = new androidx.activity.result.ActivityResultLauncher[1];
                            holder[0] = act.getActivityResultRegistry().register(
                                "blutheist-delete-" + System.nanoTime(),
                                new androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult(),
                                result -> {
                                    final JSObject o = new JSObject();
                                    o.put("ok", result.getResultCode() == Activity.RESULT_OK);
                                    call.resolve(o);
                                    if (holder[0] != null) holder[0].unregister();
                                }
                            );
                            holder[0].launch(new androidx.activity.result.IntentSenderRequest.Builder(pi.getIntentSender()).build());
                        });
                        return;
                    } catch (Throwable t) {
                        ok = false;
                    }
                }
            }
        }
        if (ok) android.media.MediaScannerConnection.scanFile(getContext(), new String[]{path}, null, null);
        r.put("ok", ok);
        call.resolve(r);
    }


    /**
     * "All files access": a one-time switch (Settings > Special access) that lets the app delete the songs on the phone
     * without Android asking about every single file. Below Android 11 deleting needs no such switch.
     */
    @PluginMethod
    public void allFilesAccess(PluginCall call) {
        JSObject r = new JSObject();
        r.put("ok", Build.VERSION.SDK_INT < Build.VERSION_CODES.R || android.os.Environment.isExternalStorageManager());
        call.resolve(r);
    }

    @PluginMethod
    public void requestAllFilesAccess(PluginCall call) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getContext().getPackageName()));
                getActivity().startActivity(i);
            }
        } catch (Throwable t) {
            try {
                getActivity().startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable ignored) {
                // no settings screen for it on this phone: deleting falls back to Android's per-file question
            }
        }
        call.resolve();
    }

    /** Opens this app's page in the phone's Settings, where its permissions (Music and audio, Files) can be switched on. */
    @PluginMethod
    public void openAppSettings(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Throwable ignored) {
            // no such screen on this phone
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

    /** Signs the sign-in web view out of Spotify (called by Disconnect). */
    @PluginMethod
    public void spotifyLogout(PluginCall call) {
        SpotifyLoginActivity.clearSpotifyCookies();
        call.resolve();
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

    /**
     * Every song the phone's media index knows, in one answer (path, title, artist, album, length in ms, size in bytes,
     * modified time in seconds), so Local Music can show the whole collection the moment it opens. Reading each file's
     * tags to learn the same things took minutes on a big collection; the index already has them.
     */
    @PluginMethod
    public void audioFiles(PluginCall call) {
        JSObject ret = new JSObject();
        JSArray arr = new JSArray();
        if (getPermissionState(audioAlias()) != PermissionState.GRANTED) {
            ret.put("granted", false);
            ret.put("files", arr);
            call.resolve(ret);
            return;
        }
        String selection = MediaStore.Audio.Media.IS_RINGTONE + "=0 AND " + MediaStore.Audio.Media.IS_NOTIFICATION + "=0 AND "
                + MediaStore.Audio.Media.IS_ALARM + "=0";
        String[] cols = new String[] {
                MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATE_MODIFIED };
        try (Cursor c = getContext().getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, selection, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String p = c.getString(0);
                    if (p == null || p.isEmpty()) continue;
                    JSArray row = new JSArray();
                    row.put(p);
                    row.put(c.isNull(1) ? "" : c.getString(1));
                    row.put(c.isNull(2) ? "" : c.getString(2));
                    row.put(c.isNull(3) ? "" : c.getString(3));
                    row.put(c.isNull(4) ? 0L : c.getLong(4));
                    row.put(c.isNull(5) ? 0L : c.getLong(5));
                    row.put(c.isNull(6) ? 0L : c.getLong(6));
                    arr.put(row);
                }
            }
        } catch (Exception ignored) {
            // no media index: the page falls back to scanning the folders
        }
        ret.put("granted", true);
        ret.put("files", arr);
        call.resolve(ret);
    }

    /* ------------------------------------------------------------------ cover art, fast */

    private static final int ART_SIZE = 320;
    private ExecutorService artPool;
    /** path -> [media id, album id] from the media index, read once per scan. */
    private volatile Map<String, long[]> artIds;
    /** "albumId|folder" -> the thumbnail already made for a song of that album. */
    private final Map<String, byte[]> albumArt = new ConcurrentHashMap<>();
    private static final String[] COVER_FILES = new String[] {
            "cover", "folder", "album", "albumart", "albumartsmall", "front", "artwork" };

    private synchronized ExecutorService artPool() {
        if (artPool == null) {
            int n = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
            artPool = Executors.newFixedThreadPool(n);
        }
        return artPool;
    }

    private synchronized Map<String, long[]> artIds(boolean reset) {
        if (artIds != null && !reset) return artIds;
        Map<String, long[]> map = new ConcurrentHashMap<>();
        try (Cursor c = getContext().getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[] { MediaStore.Audio.Media.DATA, MediaStore.Audio.Media._ID, MediaStore.Audio.Media.ALBUM_ID },
                null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String p = c.getString(0);
                    if (p != null) map.put(p, new long[] { c.getLong(1), c.isNull(2) ? 0L : c.getLong(2) });
                }
            }
        } catch (Exception ignored) {
        }
        artIds = map;
        return map;
    }

    /** Any picture's bytes as a small JPEG (the long side at most ART_SIZE), or null when it is not a picture. */
    private static byte[] smallJpeg(byte[] data) {
        if (data == null || data.length == 0) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1;
            while ((o.outWidth / (sample * 2)) >= ART_SIZE && (o.outHeight / (sample * 2)) >= ART_SIZE) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, d);
            return jpegOf(bmp);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] jpegOf(Bitmap bmp) {
        if (bmp == null) return null;
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            int longSide = Math.max(w, h);
            Bitmap use = bmp;
            if (longSide > ART_SIZE) {
                float k = (float) ART_SIZE / longSide;
                use = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(24 * 1024);
            use.compress(Bitmap.CompressFormat.JPEG, 85, out);
            if (use != bmp) use.recycle();
            bmp.recycle();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readFile(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(f.length(), 8L * 1024 * 1024));
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /** The thumbnail for one song: its own embedded picture, the media index's, or a cover file beside it. */
    private byte[] artFor(String path, long[] ids) {
        String albumKey = null;
        File file = new File(path);
        if (ids != null && ids[1] > 0 && file.getParent() != null) {
            albumKey = ids[1] + "|" + file.getParent();
            byte[] shared = albumArt.get(albumKey);
            if (shared != null) return shared;
        }
        byte[] jpg = null;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            jpg = smallJpeg(r.getEmbeddedPicture());
        } catch (Throwable ignored) {
        } finally {
            try { r.release(); } catch (Throwable ignored) { }
        }
        if (jpg == null && ids != null && ids[0] > 0 && Build.VERSION.SDK_INT >= 29) {
            try {
                Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ids[0]);
                jpg = jpegOf(getContext().getContentResolver().loadThumbnail(uri, new Size(ART_SIZE, ART_SIZE), null));
            } catch (Throwable ignored) {
            }
        }
        if (jpg == null && file.getParentFile() != null) {
            File dir = file.getParentFile();
            outer:
            for (String base : COVER_FILES) {
                for (String ext : new String[] { ".jpg", ".jpeg", ".png" }) {
                    File f = new File(dir, base + ext);
                    if (f.isFile() && f.length() > 0 && f.length() < 8L * 1024 * 1024) {
                        jpg = smallJpeg(readFile(f));
                        if (jpg != null) break outer;
                    }
                }
            }
        }
        if (jpg != null && albumKey != null) albumArt.put(albumKey, jpg);
        return jpg;
    }

    /**
     * Writes a small cover thumbnail (<name>.jpg) into `dir` for each [path, name] pair, several songs at a time on
     * threads of its own (the engine's thread is never involved). Replies with the names written and the names of the
     * songs that have no cover anywhere. A thumbnail newer than its song is left alone.
     */
    @PluginMethod
    public void extractArt(final PluginCall call) {
        final JSArray items = call.getArray("items");
        final String dir = call.getString("dir");
        final JSObject ret = new JSObject();
        if (items == null || dir == null || getPermissionState(audioAlias()) != PermissionState.GRANTED) {
            ret.put("done", new JSArray());
            ret.put("missed", new JSArray());
            call.resolve(ret);
            return;
        }
        if (Boolean.TRUE.equals(call.getBoolean("reset"))) {
            albumArt.clear();
            artIds(true);
        }
        final File out = new File(dir);
        out.mkdirs();
        final Map<String, long[]> ids = artIds(false);
        final int total = items.length();
        if (total == 0) {
            ret.put("done", new JSArray());
            ret.put("missed", new JSArray());
            call.resolve(ret);
            return;
        }
        final ConcurrentLinkedQueue<String> done = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<String> missed = new ConcurrentLinkedQueue<>();
        final AtomicInteger left = new AtomicInteger(total);
        for (int i = 0; i < total; i++) {
            String p = null, name = null;
            try {
                org.json.JSONArray pair = items.getJSONArray(i);
                p = pair.getString(0);
                name = pair.getString(1);
            } catch (Exception ignored) {
            }
            final String path = p, hash = name;
            artPool().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (path == null || hash == null || !hash.matches("[a-f0-9]{16}")) return;
                        File target = new File(out, hash + ".jpg");
                        File src = new File(path);
                        if (target.length() > 0 && target.lastModified() >= src.lastModified()) {
                            done.add(hash + ".jpg");
                            return;
                        }
                        byte[] jpg = artFor(path, ids.get(path));
                        if (jpg == null) {
                            missed.add(hash);
                            return;
                        }
                        File tmp = new File(out, hash + ".tmp");
                        try (FileOutputStream fos = new FileOutputStream(tmp)) {
                            fos.write(jpg);
                        }
                        if (tmp.renameTo(target)) done.add(hash + ".jpg");
                        else tmp.delete();
                    } catch (Throwable ignored) {
                    } finally {
                        if (left.decrementAndGet() == 0) {
                            JSArray d = new JSArray();
                            for (String n : done) d.put(n);
                            JSArray m = new JSArray();
                            for (String n : missed) m.put(n);
                            ret.put("done", d);
                            ret.put("missed", m);
                            call.resolve(ret);
                        }
                    }
                }
            });
        }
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
