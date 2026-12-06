package com.blutheist.music;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;

/**
 * Turns an audio file another app handed over ("Open with Blutheist") into a path the embedded Node.js can read.
 * A content:// URI cannot be opened from Node, so the bytes are copied into the app's cache first. A plain file://
 * URI is used as it is.
 */
final class OpenedAudio {
    private static final long MAX_BYTES = 400L * 1024 * 1024;
    private static final long KEEP_MS = 3L * 24 * 3600 * 1000;

    private OpenedAudio() {}

    private static String extensionFor(String mime) {
        if (mime == null) return "";
        String m = mime.toLowerCase(Locale.US);
        if (m.contains("mpeg") || m.contains("mp3")) return ".mp3";
        if (m.contains("flac")) return ".flac";
        if (m.contains("ogg") || m.contains("opus")) return ".ogg";
        if (m.contains("wav")) return ".wav";
        if (m.contains("aac")) return ".aac";
        if (m.contains("mp4") || m.contains("m4a")) return ".m4a";
        if (m.contains("webm")) return ".webm";
        return "";
    }

    private static String displayName(ContentResolver cr, Uri uri) {
        try (Cursor c = cr.query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "audio" : last;
    }

    /** Returns an absolute file path for the audio, or null if it could not be read. */
    static String toPath(Context ctx, Uri uri, String mime) {
        try {
            if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
                File f = new File(uri.getPath());
                if (f.canRead()) return f.getAbsolutePath();
            }
            ContentResolver cr = ctx.getContentResolver();
            String name = displayName(cr, uri).replaceAll("[^A-Za-z0-9._ -]", "_");
            if (!name.contains(".")) name = name + extensionFor(mime != null ? mime : cr.getType(uri));
            File dir = new File(ctx.getCacheDir(), "open");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            long now = System.currentTimeMillis();
            File[] old = dir.listFiles();
            if (old != null) {
                for (File f : old) {
                    if (now - f.lastModified() > KEEP_MS) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
            File out = new File(dir, Long.toString(now, 36) + "-" + name);
            try (InputStream in = cr.openInputStream(uri); FileOutputStream os = new FileOutputStream(out)) {
                if (in == null) return null;
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_BYTES) {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                        return null;
                    }
                    os.write(buf, 0, n);
                }
            }
            return out.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }
}
