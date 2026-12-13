package com.blutheist.music;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.audiofx.Equalizer;
import android.os.Build;
import android.os.Handler;
import android.net.wifi.WifiManager;
import android.os.Looper;
import android.os.PowerManager;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * The song player. Playing audio through the web page's <audio> element made songs stutter on weak phones (the page's
 * audio pipeline competes with everything else the page does); this plays through Android's own media stack (Media3
 * ExoPlayer), exactly like any native music player, and the page only sends commands and receives events.
 *
 * Two decks (0 and 1) exist so the page can crossfade and play gapless, like it did with two audio elements. Because
 * the play / pause glide, audio focus, the notification buttons and the position clock all live here, they keep
 * working with the screen off and the page asleep.
 *
 * Events ("audio"): { id, type, pos, dur, buf } with type one of
 *   loadedmetadata, canplay, waiting, playing, pause, ended, seeked, error, tick (every 250 ms while playing).
 * pos / dur / buf are milliseconds (dur is -1 until known).
 */
@CapacitorPlugin(name = "BlutheistAudio")
public class BlutheistAudio extends Plugin {
    private static final int GLIDE_MS = 150;

    private final ExoPlayer[] players = new ExoPlayer[2];
    private final boolean[] metaSent = new boolean[2];
    private final boolean[] wantPlay = new boolean[2];
    private final int[] gen = new int[2];
    private final float[] volume = new float[]{1f, 1f};
    private final Runnable[] glide = new Runnable[2];
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int mainDeck = 0;
    // The song that follows the main deck, already prepared on the other deck. When the main deck runs out, THIS class
    // starts it on the spot, so the queue moves on even while the page is frozen with the screen off.
    private volatile int chainId = -1;
    private volatile int chainGen = 0;
    private volatile float chainVol = 1f;
    private boolean ticking = false;

    /** Per-song loudness gain of the songs waiting in the runway, by track id (the page decides it). */
    private final HashMap<String, Float> itemVol = new HashMap<>();
    /** What the lock screen shows for each queued song: title, artist, album, cover address, seconds. */
    private final HashMap<String, String[]> itemMeta = new HashMap<>();
    /** Loudness gain of the song that plays now on each deck (the page reports it with runwaySet). */
    private final float[] curGain = new float[]{1f, 1f};

    /*
     * Locks that keep the phone's CPU and Wi-Fi awake for as long as a song is meant to play. The player's own
     * network wake mode only holds while it is actively loading or playing, so the short gap between two songs (or a
     * slow stream with the screen off) let the phone doze, and the queue stalled after a song or two. They are
     * released ten minutes after the music stops, so a paused player costs no battery.
     */
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private final Runnable releaseLocks = () -> {
        try {
            if (wake != null && wake.isHeld()) wake.release();
            if (wifi != null && wifi.isHeld()) wifi.release();
        } catch (Exception ignored) {
            // already released
        }
    };

    private void syncLocks() {
        main.removeCallbacks(releaseLocks);
        if (!anyWanted()) {
            main.postDelayed(releaseLocks, 600000);
            return;
        }
        try {
            final Context app = getContext().getApplicationContext();
            if (wake == null) {
                final PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Blutheist:playback");
                    wake.setReferenceCounted(false);
                }
            }
            if (wifi == null) {
                final WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Blutheist:playback");
                    wifi.setReferenceCounted(false);
                }
            }
            if (wake != null && !wake.isHeld()) wake.acquire(6 * 60 * 60 * 1000L);
            if (wifi != null && !wifi.isHeld()) wifi.acquire();
        } catch (Exception ignored) {
            // a phone that refuses the locks still plays; the other safeguards stay
        }
    }

    /**
     * Puts a song's title, cover and length on the lock screen and notification from here. The media session belongs
     * to a plugin that is normally told by the page; with the screen off the page is asleep, so the card kept showing
     * the song before. The plugin is reached by reflection (nativeMetadata is added to it at build time by
     * scripts/android/patch-media-session.mjs), and the cover is downloaded off the main thread.
     */
    private void pushLockScreen(final String[] m) {
        final com.getcapacitor.Bridge br = getBridge();
        if (br == null) return;
        new Thread(() -> {
            try {
                final com.getcapacitor.PluginHandle h = br.getPlugin("MediaSession");
                if (h == null) return;
                final Object inst = h.getInstance();
                if (inst == null) return;
                double dur = 0;
                try {
                    dur = Double.parseDouble(m[4]);
                } catch (Exception ignored) {
                    // unknown length
                }
                inst.getClass()
                    .getMethod("nativeMetadata", String.class, String.class, String.class, String.class, double.class)
                    .invoke(inst, m[0], m[1], m[2], m[3], dur);
            } catch (Throwable ignored) {
                // the page updates the card when it wakes
            }
        }, "bl-lockmeta").start();
    }

    private AudioManager audio;
    private AudioFocusRequest focusRequest;
    private boolean hasFocus = false;
    private boolean pausedByFocus = false;

    @Override
    public void load() {
        audio = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        if (sharedSession <= 0 && audio != null) {
            try {
                final int id = audio.generateAudioSessionId();
                if (id > 0) sharedSession = id;
            } catch (Throwable ignored) {
                // no shared session: the spectrum listens to the output mix instead
            }
        }
        instance = this;
    }

    private static BlutheistAudio instance;

    /**
     * Lock-screen / notification play and pause, applied right here on the player. These buttons used to wait for the
     * page to be awake and answer; while the phone is locked the page can be asleep, and the button seemed dead. The
     * page is still told (the deck's own "playing" / "pause" events, and the media session's action), and it agrees.
     * Only acts on the song deck that is current; does nothing when no song is loaded.
     */
    public static void nativeTransport(final boolean play) {
        final BlutheistAudio a = instance;
        if (a == null) return;
        a.main.post(() -> {
            try {
                final int id = a.mainDeck;
                final ExoPlayer p = a.players[id];
                if (p == null || p.getMediaItemCount() == 0) return;
                if (play) {
                    if (!a.wantPlay[id] && p.getPlaybackState() != Player.STATE_ENDED) a.doPlay(id, 0); // an ended song is the page's to move past
                } else if (a.wantPlay[id] || p.isPlaying()) {
                    a.doPause(id, 0);
                }
            } catch (Throwable ignored) {
                // the page's own handler still runs
            }
        });
    }

    /**
     * One audio session shared by both decks, created up front. The live spectrum (BlutheistNative.spectrumStart) attaches
     * Android's Visualizer to it, so it hears exactly what is playing from either deck, through a crossfade, from the
     * first note. It used to ask a player for its session id: that call is only legal on the player's own (main) thread,
     * the plugin method runs on another, so it threw, the Visualizer never started and the meter fell back to a made-up
     * animation. A session id fixed in advance needs no player at all.
     */
    private static volatile int sharedSession = 0;

    /** The audio session both decks play in (0 when the system would not give one: the output mix). */
    static int sessionId() {
        return sharedSession;
    }

    /* ------------------------------------------------------------------ players */

    /**
     * The page moves the queue on when a deck says "ended". With the screen off the page can be busy, throttled or
     * not yet awake when that single event arrives, and the music then stopped for good at the end of a song. So the
     * event is repeated, every 1.5 s for up to 20 s, for as long as that deck still sits at its end with the same
     * source (loading the next song, clearing the deck or repeating it moves the deck out of the ended state, which
     * stops the repeats). The page ignores an "ended" for a song it has already moved past.
     */
    private void nudgeEnded(final int id, final int forGen, final int attempt) {
        if (attempt > 13) return;
        main.postDelayed(
            () -> {
                final ExoPlayer p = players[id];
                if (p == null || gen[id] != forGen || p.getMediaItemCount() == 0 || p.getPlaybackState() != Player.STATE_ENDED) return;
                emit(id, "ended");
                nudgeEnded(id, forGen, attempt + 1);
            },
            1500
        );
    }

    /** The main deck ran out: start the prepared next song right here, without waiting for the page. */
    private boolean tryChain(int endedId) {
        final int to = chainId;
        if (to < 0 || to == endedId || endedId != mainDeck) return false;
        final ExoPlayer q = players[to];
        if (q == null || q.getMediaItemCount() == 0 || gen[to] != chainGen) return false;
        final int st = q.getPlaybackState();
        if (st != Player.STATE_READY && st != Player.STATE_BUFFERING) return false;
        chainId = -1;
        cancelGlide(to);
        volume[to] = chainVol;
        q.setVolume(chainVol);
        mainDeck = to;
        wantPlay[to] = true;
        requestFocus();
        q.setPlayWhenReady(true);
        updateTicker();
        final JSObject o = base(to, "chained");
        o.put("from", endedId);
        notifyListeners("audio", o);
        return true;
    }

    private ExoPlayer player(final int id) {
        ExoPlayer p = players[id];
        if (p != null) return p;
        final Context ctx = getContext();
        p =
            new ExoPlayer.Builder(ctx)
                // Starts after 0.8 s of sound instead of 2.5 s (a slow connection no longer waits for a big first
                // helping), then keeps 30-60 s ahead so a dip in the signal does not stop the song.
                .setLoadControl(
                    new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                        .setBufferDurationsMs(30_000, 60_000, 800, 2_500)
                        .build())
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        p.setAudioAttributes(
            new androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            false // focus is managed once for both decks below: a crossfade must not make one deck steal it from the other
        );
        if (sharedSession > 0) p.setAudioSessionId(sharedSession);
        final ExoPlayer pl = p;
        p.addListener(
            new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_BUFFERING) {
                        if (pl.getMediaItemCount() > 0) emit(id, "waiting");
                    } else if (state == Player.STATE_READY) {
                        if (!metaSent[id]) {
                            metaSent[id] = true;
                            emit(id, "loadedmetadata");
                        }
                        emit(id, "canplay");
                        if (pl.getPlayWhenReady()) emit(id, "playing");
                    } else if (state == Player.STATE_ENDED) {
                        wantPlay[id] = false;
                        final boolean chained = tryChain(id);
                        emit(id, "ended");
                        if (!chained) nudgeEnded(id, gen[id], 1);
                        updateTicker();
                    }
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    if (isPlaying) emit(id, "playing");
                    updateTicker();
                }

                @Override
                public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                    // the system stopped it (headphones unplugged, a call): tell the page, it shows a paused player
                    if (!playWhenReady && wantPlay[id] && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                        wantPlay[id] = false;
                        emit(id, "pause");
                    }
                }

                @Override
                public void onMediaItemTransition(MediaItem item, int reason) {
                    // the runway: the player moved to the next prepared song on its own (or by runwaySkip)
                    if (item == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return;
                    final String mid = item.mediaId == null ? "" : item.mediaId;
                    if (mid.isEmpty()) return;
                    metaSent[id] = false;
                    final Float v = itemVol.get(mid);
                    if (v != null) {
                        // the volume the listener set carries the old song's gain: swap it for this song's
                        final float base = curGain[id] > 0.001f ? volume[id] / curGain[id] : volume[id];
                        volume[id] = Math.max(0f, Math.min(1f, base * v));
                        curGain[id] = v;
                        if (glide[id] == null) pl.setVolume(volume[id]);
                    }
                    if (pl.getPlaybackState() == Player.STATE_READY) {
                        metaSent[id] = true;
                        emit(id, "loadedmetadata");
                        emit(id, "canplay");
                        if (pl.getPlayWhenReady()) emit(id, "playing");
                    }
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        // The lock screen and notification follow at once, without waiting for the (maybe sleeping) page.
                        final String[] meta = itemMeta.get(mid);
                        if (meta != null) pushLockScreen(meta);
                        final JSObject o = base(id, "advanced");
                        o.put("mid", mid);
                        notifyListeners("audio", o);
                    }
                    // played songs are dropped so the list holds only the current song and what follows it
                    main.post(() -> {
                        final int ci = pl.getCurrentMediaItemIndex();
                        if (ci > 0) pl.removeMediaItems(0, ci);
                    });
                }

                @Override
                public void onPositionDiscontinuity(Player.PositionInfo oldPos, Player.PositionInfo newPos, int reason) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) emit(id, "seeked");
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    if (pl.hasNextMediaItem()) {
                        // The failing source may be a queued song, not the one playing: drop the queue and carry on
                        // with the current song from where it is. The page is told, and re-queues later.
                        try {
                            final long at = pl.getCurrentPosition();
                            pl.removeMediaItems(pl.getCurrentMediaItemIndex() + 1, pl.getMediaItemCount());
                            pl.prepare();
                            pl.seekTo(at);
                            if (wantPlay[id]) pl.setPlayWhenReady(true);
                            emit(id, "runwaylost");
                            return;
                        } catch (Exception ignored) {
                            // fall through to the ordinary error report
                        }
                    }
                    wantPlay[id] = false;
                    JSObject o = base(id, "error");
                    o.put("code", error.errorCode);
                    o.put("message", String.valueOf(error.getMessage()));
                    notifyListeners("audio", o);
                    updateTicker();
                }
            }
        );
        players[id] = p;
        return p;
    }

    private JSObject base(int id, String type) {
        JSObject o = new JSObject();
        o.put("id", id);
        o.put("type", type);
        o.put("gen", gen[id]);
        final ExoPlayer p = players[id];
        if (p != null) {
            o.put("pos", p.getCurrentPosition());
            long d = p.getDuration();
            o.put("dur", d == C.TIME_UNSET ? -1 : d);
            o.put("buf", p.getBufferedPosition());
        }
        return o;
    }

    private void emit(int id, String type) {
        notifyListeners("audio", base(id, type));
    }

    private void updateTicker() {
        syncLocks();
        boolean any = false;
        for (int i = 0; i < 2; i++) if (players[i] != null && players[i].isPlaying()) any = true;
        if (any && !ticking) {
            ticking = true;
            main.postDelayed(tick, 250);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            boolean any = false;
            for (int i = 0; i < 2; i++) {
                if (players[i] != null && (players[i].isPlaying() || (i == mainDeck && wantPlay[i]))) {
                    any = true;
                    emit(i, "tick");
                }
            }
            if (any) main.postDelayed(this, 250);
            else ticking = false;
        }
    };

    /* ------------------------------------------------------------------ audio focus (one request for both decks) */

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> main.post(() -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            hasFocus = false;
            pausedByFocus = false;
            for (int i = 0; i < 2; i++) if (wantPlay[i]) doPause(i, 0);
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (anyWanted()) {
                pausedByFocus = true;
                for (int i = 0; i < 2; i++) if (wantPlay[i]) doPause(i, 0, true);
            }
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            for (int i = 0; i < 2; i++) if (players[i] != null) players[i].setVolume(volume[i] * 0.3f);
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            hasFocus = true;
            for (int i = 0; i < 2; i++) if (players[i] != null) players[i].setVolume(volume[i]);
            if (pausedByFocus) {
                pausedByFocus = false;
                doPlay(mainDeck, 0);
            }
        }
    });

    private boolean anyWanted() {
        return wantPlay[0] || wantPlay[1];
    }

    private boolean requestFocus() {
        if (hasFocus || audio == null) return true;
        int r;
        if (Build.VERSION.SDK_INT >= 26) {
            focusRequest =
                new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setOnAudioFocusChangeListener(focusListener, main)
                    .build();
            r = audio.requestAudioFocus(focusRequest);
        } else {
            r = audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return hasFocus;
    }

    private void abandonFocusIfIdle() {
        if (anyWanted() || audio == null || !hasFocus) return;
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest != null) audio.abandonAudioFocusRequest(focusRequest);
        } else {
            audio.abandonAudioFocus(focusListener);
        }
        hasFocus = false;
    }

    /* ------------------------------------------------------------------ play / pause with a glide (all on the main thread) */

    private void cancelGlide(int id) {
        if (glide[id] != null) main.removeCallbacks(glide[id]);
        glide[id] = null;
    }

    private void rampVolume(final int id, final float from, final float to, final int ms, final Runnable done) {
        cancelGlide(id);
        final ExoPlayer p = players[id];
        if (p == null) return;
        if (ms <= 0) {
            p.setVolume(to);
            if (done != null) done.run();
            return;
        }
        final long start = System.currentTimeMillis();
        glide[id] =
            new Runnable() {
                @Override
                public void run() {
                    float t = Math.min(1f, (System.currentTimeMillis() - start) / (float) ms);
                    float eased = (float) ((1 - Math.cos(Math.PI * t)) / 2);
                    p.setVolume(from + (to - from) * eased);
                    if (t >= 1f) {
                        glide[id] = null;
                        if (done != null) done.run();
                    } else {
                        main.postDelayed(this, 16);
                    }
                }
            };
        main.post(glide[id]);
    }

    private void doPlay(int id, int glideMs) {
        final ExoPlayer p = player(id);
        if (p.getMediaItemCount() == 0) return;
        requestFocus();
        wantPlay[id] = true;
        if (p.getPlaybackState() == Player.STATE_ENDED) p.seekTo(0);
        if (glideMs > 0) p.setVolume(0f);
        p.setPlayWhenReady(true);
        rampVolume(id, 0f, volume[id], glideMs, null);
        updateTicker();
    }

    private void doPause(final int id, int glideMs) {
        doPause(id, glideMs, false);
    }

    private void doPause(final int id, int glideMs, final boolean keepWanted) {
        final ExoPlayer p = players[id];
        if (p == null) return;
        wantPlay[id] = keepWanted ? wantPlay[id] : false;
        final Runnable finish = () -> {
            // a play that arrived during the glide wins
            if (!wantPlay[id] || keepWanted) {
                p.setPlayWhenReady(false);
                p.setVolume(volume[id]);
            }
            emit(id, "pause");
            if (!keepWanted) abandonFocusIfIdle();
            updateTicker();
        };
        if (!p.isPlaying() || glideMs <= 0) {
            cancelGlide(id);
            finish.run();
        } else {
            rampVolume(id, volume[id], 0f, glideMs, finish);
        }
    }

    /* ------------------------------------------------------------------ plugin methods */

    private int deck(PluginCall call) {
        Integer id = call.getInt("id", 0);
        return id != null && id == 1 ? 1 : 0;
    }

    /* ---------------- equalizer ---------------- */

    private Equalizer eq;

    /**
     * The equalizer, applied to the shared audio session by Android's own Equalizer effect: it works on the native
     * player, so turning it on or off needs no restart and playback never stops. The page's ten bands
     * ("freqs" Hz, "gains" dB) are interpolated onto the bands this phone's equalizer has (usually five).
     * Resolves { bands } or rejects when this phone has no usable equalizer (the page then uses its own audio graph).
     */
    @PluginMethod
    public void eqSet(final PluginCall call) {
        try {
            final boolean on = Boolean.TRUE.equals(call.getBoolean("enabled", false));
            final JSArray gains = call.getArray("gains");
            final JSArray freqs = call.getArray("freqs");
            synchronized (this) {
                if (eq == null) {
                    if (sharedSession <= 0) {
                        call.reject("no audio session");
                        return;
                    }
                    eq = new Equalizer(0, sharedSession);
                }
                final short n = eq.getNumberOfBands();
                final short[] range = eq.getBandLevelRange();
                for (short b = 0; b < n; b++) {
                    double level = 0;
                    if (on && gains != null && freqs != null && gains.length() > 0 && gains.length() == freqs.length()) {
                        level = bandGain(eq.getCenterFreq(b) / 1000.0, freqs, gains);
                    }
                    final int mb = (int) Math.round(level * 100.0);
                    eq.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], mb)));
                }
                eq.setEnabled(on);
                final JSObject out = new JSObject();
                out.put("bands", (int) n);
                call.resolve(out);
            }
        } catch (Throwable t) {
            call.reject("equalizer unavailable: " + t.getMessage());
        }
    }

    /** dB at hz: linear in log-frequency between the page's bands, held flat beyond the outer ones. */
    private static double bandGain(double hz, JSArray freqs, JSArray gains) throws Exception {
        final int n = freqs.length();
        final double lf = Math.log(Math.max(hz, 1.0));
        if (lf <= Math.log(freqs.getDouble(0))) return gains.getDouble(0);
        for (int i = 1; i < n; i++) {
            final double f1 = Math.log(freqs.getDouble(i));
            if (lf <= f1) {
                final double f0 = Math.log(freqs.getDouble(i - 1));
                final double t = (lf - f0) / (f1 - f0);
                return gains.getDouble(i - 1) + (gains.getDouble(i) - gains.getDouble(i - 1)) * t;
            }
        }
        return gains.getDouble(n - 1);
    }

    @PluginMethod
    public void load(final PluginCall call) {
        final int id = deck(call);
        final String url = call.getString("url");
        final long at = call.getInt("at", 0) == null ? 0 : call.getInt("at", 0);
        gen[id] = call.getInt("gen", 0) == null ? 0 : call.getInt("gen", 0);
        if (url == null || url.isEmpty()) {
            call.reject("no url");
            return;
        }
        chainId = -1; // any ordinary load changes what is playing or about to: the prepared next song is stale
        main.post(() -> {
            cancelGlide(id);
            final ExoPlayer p = player(id);
            wantPlay[id] = false;
            metaSent[id] = false;
            p.setPlayWhenReady(false);
            curGain[id] = 1f;
            p.setMediaItem(MediaItem.fromUri(url), Math.max(0, at));
            p.setVolume(volume[id]);
            p.prepare();
            call.resolve();
        });
    }

    /** Prepares the next song on the standby deck (paused) and remembers it as the one to start when the main deck ends. */
    @PluginMethod
    public void chainNext(final PluginCall call) {
        final int id = deck(call);
        final String url = call.getString("url");
        final int g = call.getInt("gen", 0) == null ? 0 : call.getInt("gen", 0);
        final Double vol = call.getDouble("vol", 1.0);
        if (url == null || url.isEmpty() || id == mainDeck) {
            call.reject("no chain");
            return;
        }
        gen[id] = g;
        chainId = -1;
        main.post(() -> {
            cancelGlide(id);
            final ExoPlayer p = player(id);
            wantPlay[id] = false;
            metaSent[id] = false;
            p.setPlayWhenReady(false);
            p.setMediaItem(MediaItem.fromUri(url), 0);
            p.setVolume(0f);
            p.prepare();
            chainGen = g;
            chainVol = vol == null ? 1f : (float) Math.max(0.0, Math.min(1.0, vol));
            chainId = id;
            call.resolve();
        });
    }

    /**
     * Next was pressed and the following song is already prepared on the other deck: swap to it at once. The song that
     * was playing is silenced and its events are muted (its generation is invalidated) so the page does not take its
     * pause for the listener pausing; the page then retires that deck.
     */
    @PluginMethod
    public void chainStart(final PluginCall call) {
        main.post(() -> {
            final int from = mainDeck;
            if (tryChain(from)) {
                gen[from] = -1;
                cancelGlide(from);
                wantPlay[from] = false;
                final ExoPlayer old = players[from];
                if (old != null) old.setPlayWhenReady(false);
                call.resolve();
            } else {
                call.reject("no chain");
            }
        });
    }

    /** The prepared next song is no longer wanted (queue changed): drop it, and put a song that already started back. */
    @PluginMethod
    public void chainCancel(final PluginCall call) {
        final int id = deck(call);
        final boolean started = Boolean.TRUE.equals(call.getBoolean("started", false));
        // the main deck is only stopped here when it is a follow-on song that started by itself and is not wanted
        if (id == mainDeck && !started) {
            call.resolve();
            return;
        }
        gen[id] = call.getInt("gen", 0) == null ? 0 : call.getInt("gen", 0);
        main.post(() -> {
            if (chainId == id) chainId = -1;
            cancelGlide(id);
            final ExoPlayer p = players[id];
            wantPlay[id] = false;
            metaSent[id] = false;
            if (p != null) {
                p.setPlayWhenReady(false);
                p.stop();
                p.clearMediaItems();
            }
            if (mainDeck == id) mainDeck = id == 0 ? 1 : 0;
            abandonFocusIfIdle();
            call.resolve();
        });
    }

    @PluginMethod
    public void clear(final PluginCall call) {
        final int id = deck(call);
        gen[id] = call.getInt("gen", 0) == null ? 0 : call.getInt("gen", 0);
        chainId = -1;
        main.post(() -> {
            cancelGlide(id);
            final ExoPlayer p = players[id];
            wantPlay[id] = false;
            metaSent[id] = false;
            if (p != null) {
                p.stop();
                p.clearMediaItems();
            }
            abandonFocusIfIdle();
            call.resolve();
        });
    }

    @PluginMethod
    public void play(final PluginCall call) {
        final int id = deck(call);
        final int ramp = call.getInt("ramp", 0) == null ? 0 : call.getInt("ramp", 0);
        main.post(() -> {
            final ExoPlayer p = player(id);
            if (p.getMediaItemCount() == 0) {
                call.reject("no source");
                return;
            }
            doPlay(id, ramp);
            call.resolve();
        });
    }

    @PluginMethod
    public void pause(final PluginCall call) {
        final int id = deck(call);
        final int ramp = call.getInt("ramp", 0) == null ? 0 : call.getInt("ramp", 0);
        main.post(() -> {
            doPause(id, ramp);
            call.resolve();
        });
    }

    @PluginMethod
    public void seek(final PluginCall call) {
        final int id = deck(call);
        final long ms = call.getInt("ms", 0) == null ? 0 : call.getInt("ms", 0);
        main.post(() -> {
            final ExoPlayer p = players[id];
            if (p != null) p.seekTo(Math.max(0, ms));
            call.resolve();
        });
    }

    @PluginMethod
    public void setVolume(final PluginCall call) {
        final int id = deck(call);
        final Double v = call.getDouble("v", 1.0);
        main.post(() -> {
            volume[id] = (float) Math.max(0.0, Math.min(1.0, v == null ? 1.0 : v));
            final ExoPlayer p = players[id];
            if (p != null && glide[id] == null) p.setVolume(volume[id]);
            call.resolve();
        });
    }

    @PluginMethod
    public void setSpeed(final PluginCall call) {
        final Double r = call.getDouble("rate", 1.0);
        main.post(() -> {
            final float rate = (float) Math.max(0.25, Math.min(4.0, r == null ? 1.0 : r));
            for (ExoPlayer p : players) if (p != null) p.setPlaybackParameters(new PlaybackParameters(rate, 1f));
            call.resolve();
        });
    }

    /** The deck whose song the user is listening to (the notification buttons act on it). */
    @PluginMethod
    public void setMain(PluginCall call) {
        mainDeck = deck(call);
        call.resolve();
    }

    /* ---------------- runway: the songs after the current one, queued inside the player ---------------- */

    /**
     * Makes the songs after the current one the player's own playlist: { id, current, items: [{ id, url, vol }] }.
     * The player then moves from song to song by itself, with the page asleep or the screen off. The page's idea of
     * the current song must be the one playing here ("stale" otherwise, and the page re-syncs). Songs already queued
     * in the same order are kept (so nothing re-buffers), the rest are replaced.
     * Resolves { ok, why? }.
     */
    @PluginMethod
    public void runwaySet(final PluginCall call) {
        final int id = deck(call);
        final String cur = call.getString("current", "");
        final Double gainNow = call.getDouble("gain", 1.0);
        final JSArray items = call.getArray("items", new JSArray());
        main.post(() -> {
            final JSObject res = new JSObject();
            try {
                final ExoPlayer p = players[id];
                if (p == null || p.getMediaItemCount() == 0) {
                    res.put("ok", false);
                    res.put("why", "empty");
                    call.resolve(res);
                    return;
                }
                final MediaItem now = p.getCurrentMediaItem();
                final String nowId = now == null || now.mediaId == null ? "" : now.mediaId;
                if (!nowId.isEmpty() && !nowId.equals(cur)) {
                    res.put("ok", false);
                    res.put("why", "stale");
                    res.put("native", nowId);
                    call.resolve(res);
                    return;
                }
                if (gainNow != null && gainNow > 0.001) curGain[id] = (float) Math.min(1.0, gainNow.doubleValue());
                final ArrayList<String> ids = new ArrayList<>();
                final ArrayList<String> urls = new ArrayList<>();
                if (itemVol.size() > 100) itemVol.clear();
                if (itemMeta.size() > 100) itemMeta.clear();
                for (int i = 0; i < items.length(); i++) {
                    final org.json.JSONObject o = items.getJSONObject(i);
                    final String tid = o.optString("id", "");
                    final String url = o.optString("url", "");
                    if (tid.isEmpty() || url.isEmpty()) continue;
                    ids.add(tid);
                    urls.add(url);
                    itemVol.put(tid, (float) Math.max(0.0, Math.min(1.0, o.optDouble("vol", 1.0))));
                    itemMeta.put(tid, new String[]{
                        o.optString("title", ""), o.optString("artist", ""), o.optString("album", ""),
                        o.optString("art", ""), String.valueOf(o.optDouble("dur", 0.0))
                    });
                }
                final int ci = p.getCurrentMediaItemIndex();
                final int count = p.getMediaItemCount();
                int k = 0;
                while (k < ids.size() && ci + 1 + k < count && ids.get(k).equals(p.getMediaItemAt(ci + 1 + k).mediaId)) k++;
                if (ci + 1 + k < count) p.removeMediaItems(ci + 1 + k, count);
                if (k < ids.size()) {
                    final List<MediaItem> add = new ArrayList<>();
                    for (int j = k; j < ids.size(); j++) add.add(new MediaItem.Builder().setUri(urls.get(j)).setMediaId(ids.get(j)).build());
                    p.addMediaItems(add);
                }
                res.put("ok", true);
                call.resolve(res);
            } catch (Exception e) {
                res.put("ok", false);
                res.put("why", String.valueOf(e.getMessage()));
                call.resolve(res);
            }
        });
    }

    /** Drops every queued song after the current one. */
    @PluginMethod
    public void runwayClear(final PluginCall call) {
        final int id = deck(call);
        main.post(() -> {
            final ExoPlayer p = players[id];
            if (p != null) {
                final int ci = p.getCurrentMediaItemIndex();
                final int count = p.getMediaItemCount();
                if (count > 0 && ci + 1 < count) p.removeMediaItems(ci + 1, count);
            }
            call.resolve();
        });
    }

    /** Next: jumps to the queued song at once. Resolves { ok, mid } (ok false when nothing is queued). */
    @PluginMethod
    public void runwaySkip(final PluginCall call) {
        final int id = deck(call);
        main.post(() -> {
            final JSObject res = new JSObject();
            final ExoPlayer p = players[id];
            if (p == null || !p.hasNextMediaItem()) {
                res.put("ok", false);
                call.resolve(res);
                return;
            }
            p.seekToNextMediaItem();
            final MediaItem now = p.getCurrentMediaItem();
            res.put("ok", true);
            res.put("mid", now == null || now.mediaId == null ? "" : now.mediaId);
            call.resolve(res);
        });
    }

    @PluginMethod
    public void ping(PluginCall call) {
        JSObject o = new JSObject();
        o.put("ok", true);
        call.resolve(o);
    }

    @Override
    protected void handleOnDestroy() {
        main.removeCallbacksAndMessages(null);
        releaseLocks.run();
        for (int i = 0; i < 2; i++) {
            if (players[i] != null) {
                players[i].release();
                players[i] = null;
            }
        }
        wantPlay[0] = wantPlay[1] = false;
        abandonFocusIfIdle();
        if (instance == this) instance = null;
    }
}
