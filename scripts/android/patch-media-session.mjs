/**
 * Fixes the "app crashes the moment it opens with no internet" crash.
 *
 * @jofr/capacitor-media-session downloads the cover for the lock-screen / notification card INSIDE its setMetadata
 * plugin method, with no error handling. With no connection that throws UnknownHostException on the plugin thread and
 * the whole app dies (the crash report shows "Unable to resolve host i.ytimg.com" under thread CapacitorPlugins).
 * It also blocked that thread on the download (no timeouts), which delayed the media card on a slow connection.
 *
 * Patched here (build time, idempotent, loud when the plugin source changed):
 *   - a failed or slow cover download only means "no cover": it can no longer throw out of the plugin method;
 *   - the download gets connect / read timeouts;
 *   - a missing artwork array is not a NullPointerException.
 */
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const MARK = "// BLUTHEIST-SAFE-ARTWORK";

function must(src, needle, label) {
  if (!src.includes(needle)) throw new Error(`[patch-media-session] expected code not found (${label}); the plugin version changed - update this patch`);
}

const MARK2 = "// BLUTHEIST-NATIVE-TRANSPORT";

/**
 * The plugin is its own Gradle module, so it cannot import the app's BlutheistAudio at compile
 * time. The call goes through reflection instead: no compile-time dependency, and it silently
 * does nothing if the class is missing.
 */
function transportCall(play) {
  return `try { Class.forName("com.blutheist.music.BlutheistAudio").getMethod("nativeTransport", boolean.class).invoke(null, ${play}); } catch (Throwable ignored) {}`;
}

/** Lock-screen play / pause go to the native player first, so they work while the page is asleep. */
function patchCallback(rootDir) {
  const file = join(rootDir, "node_modules", "@jofr", "capacitor-media-session", "android", "src", "main", "java", "io", "github", "jofr", "capacitor", "mediasessionplugin", "MediaSessionCallback.java");
  if (!existsSync(file)) return false;
  let s = readFileSync(file, "utf8");
  // Drop an earlier (direct-reference) version of this patch so it is never applied twice.
  s = s.replace(/[ \t]*\/\/ BLUTHEIST-NATIVE-TRANSPORT\r?\n/g, "");
  s = s.replace(/^[ \t]*try \{[^\n]*com\.blutheist\.music\.BlutheistAudio[^\n]*\r?\n/gm, "");
  const play = '    public void onPlay() {\n        plugin.actionCallback("play");';
  const pause = '    public void onPause() {\n        plugin.actionCallback("pause");';
  must(s, play, "onPlay");
  must(s, pause, "onPause");
  s = s.replace(play, `    public void onPlay() {\n        ${MARK2}\n        ${transportCall(true)}\n        plugin.actionCallback("play");`);
  s = s.replace(pause, `    public void onPause() {\n        ${transportCall(false)}\n        plugin.actionCallback("pause");`);
  writeFileSync(file, s);
  console.log("[patch-media-session] lock-screen play/pause now reach the native player directly");
  return true;
}

/**
 * The notification's Play and Pause buttons did nothing. The plugin builds their PendingIntent from the OR of two
 * actions (PLAY_PAUSE | PLAY, PLAY_PAUSE | PAUSE); MediaButtonReceiver turns an action into a key code by comparing it
 * to ONE action, so the OR matches none, the key code is "unknown" and the tap is dropped. The other buttons (next,
 * previous, ...) use a single action, which is why only play/pause were dead. Each button now asks for exactly one.
 */
function patchNotificationButtons(rootDir) {
  const file = join(rootDir, "node_modules", "@jofr", "capacitor-media-session", "android", "src", "main", "java", "io", "github", "jofr", "capacitor", "mediasessionplugin", "MediaSessionService.java");
  if (!existsSync(file)) return false;
  let s = readFileSync(file, "utf8");
  const play = "MediaButtonReceiver.buildMediaButtonPendingIntent(this, (PlaybackStateCompat.ACTION_PLAY_PAUSE | PlaybackStateCompat.ACTION_PLAY))";
  const pause = "MediaButtonReceiver.buildMediaButtonPendingIntent(this, (PlaybackStateCompat.ACTION_PLAY_PAUSE | PlaybackStateCompat.ACTION_PAUSE))";
  if (!s.includes(play) && !s.includes(pause)) {
    if (s.includes("buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY)")) return true; // already patched
    throw new Error("[patch-media-session] expected play/pause button code not found; the plugin version changed - update this patch");
  }
  s = s.replace(play, "MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY)");
  s = s.replace(pause, "MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PAUSE)");
  writeFileSync(file, s);
  console.log("[patch-media-session] notification play/pause buttons send a real key code");
  return true;
}
const MARK3 = "// BLUTHEIST-NATIVE-META";

/**
 * With the screen off the page is asleep, so nothing told the lock screen about the song the native player moved to
 * by itself. This adds a method the app's native player calls (by reflection) to put the next song's title, artist,
 * album, cover and length on the card straight away. Text first, cover when it has downloaded.
 */
function patchNativeMetadata(rootDir) {
  const file = join(rootDir, "node_modules", "@jofr", "capacitor-media-session", "android", "src", "main", "java", "io", "github", "jofr", "capacitor", "mediasessionplugin", "MediaSessionPlugin.java");
  if (!existsSync(file)) return false;
  let s = readFileSync(file, "utf8");
  if (s.includes(MARK3)) return true;
  const anchor = "    @PluginMethod\n    public void setMetadata(PluginCall call)";
  must(s, anchor, "setMetadata");
  const method = `    ${MARK3}
    /** Called by the app's native player when it moves to the next song itself (the page may be asleep). */
    public void nativeMetadata(String newTitle, String newArtist, String newAlbum, String artUrl, double durationSec) {
        try {
            this.title = newTitle == null ? "" : newTitle;
            this.artist = newArtist == null ? "" : newArtist;
            this.album = newAlbum == null ? "" : newAlbum;
            this.artwork = null;
            this.duration = durationSec > 0 ? durationSec : 0.0;
            this.position = 0.0;
            final String forTitle = this.title;
            if (service != null) {
                updateServiceMetadata();
                updateServicePositionState();
            }
            if (artUrl != null && !artUrl.isEmpty()) {
                Bitmap bm = null;
                try {
                    bm = urlToBitmap(artUrl);
                } catch (Throwable t) {
                    Log.w(TAG, "Could not load the cover: " + t);
                }
                // Still the same song when the cover arrives (another song may have replaced it meanwhile).
                if (bm != null && forTitle.equals(this.title)) {
                    this.artwork = bm;
                    if (service != null) updateServiceMetadata();
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "native metadata: " + t);
        }
    }

`;
  s = s.replace(anchor, method + anchor);
  writeFileSync(file, s);
  console.log("[patch-media-session] lock screen follows the native player's next song");
  return true;
}

export function patchMediaSession(rootDir = root) {
  patchCallback(rootDir);
  patchNotificationButtons(rootDir);
  patchNativeMetadata(rootDir);
  const file = join(rootDir, "node_modules", "@jofr", "capacitor-media-session", "android", "src", "main", "java", "io", "github", "jofr", "capacitor", "mediasessionplugin", "MediaSessionPlugin.java");
  if (!existsSync(file)) {
    console.warn("[patch-media-session] plugin source not found; skipped");
    return false;
  }
  let s = readFileSync(file, "utf8");
  if (s.includes(MARK)) return true;

  const conn = "            connection.setDoInput(true);\n            connection.connect();";
  must(s, conn, "connection");
  s = s.replace(conn, "            connection.setConnectTimeout(3000);\n            connection.setReadTimeout(4000);\n            connection.setDoInput(true);\n            connection.connect();");

  const loop = `        final JSArray artworkArray = call.getArray("artwork");
        final List<JSONObject> artworkList = artworkArray.toList();
        for (JSONObject artwork : artworkList) {
            String src = artwork.getString("src");
            if (src != null) {
                this.artwork = urlToBitmap(src);
            }
        }
`;
  must(s, loop, "artwork loop");
  s = s.replace(
    loop,
    `        ${MARK}: no connection / a bad cover never takes the app down
        this.artwork = null;
        try {
            final JSArray artworkArray = call.getArray("artwork");
            if (artworkArray != null) {
                final List<JSONObject> artworkList = artworkArray.toList();
                for (JSONObject artwork : artworkList) {
                    String src = artwork.getString("src");
                    if (src != null) {
                        Bitmap bm = urlToBitmap(src);
                        if (bm != null) this.artwork = bm;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Could not load the media artwork: " + t);
        }
`
  );
  writeFileSync(file, s);
  console.log("[patch-media-session] media session plugin patched: offline-safe artwork");
  return true;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) patchMediaSession();
