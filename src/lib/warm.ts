import { useEffect } from "react";
import type { Track } from "../types";
import { isAndroid } from "./platform";
import { useSettings } from "../stores/settings";

/**
 * Asks the music engine to resolve songs ahead of time, so pressing play on one starts from a ready source instead of
 * waiting for the round trip to YouTube. The engine always serves the song the listener asked for first and warms
 * these in the background, a few at a time. Only songs that stream are sent (local files and episodes need nothing).
 */
export function warmTracks(tracks: ReadonlyArray<Track | null | undefined>, opts: { limit?: number; front?: boolean } = {}): void {
  if (!isAndroid) return;
  const ids: string[] = [];
  for (const t of tracks) {
    if (!t || t.localPath || t.id.startsWith("local:") || t.episode) continue;
    if (!/^[A-Za-z0-9_-]{11}$/.test(t.id) || ids.includes(t.id)) continue;
    ids.push(t.id);
    if (ids.length >= (opts.limit ?? 12)) break;
  }
  if (!ids.length) return;
  try {
    (window.bytune as unknown as { warmStreams?: (ids: string[], quality?: string, front?: boolean) => void } | undefined)?.warmStreams?.(
      ids,
      useSettings.getState().streamingQuality,
      opts.front === true
    );
  } catch {
    /* warming is only an optimisation */
  }
}

/** A page of songs was opened (an album, a playlist, search results): warm its first songs, ahead of older work. */
export function useWarmTracks(tracks: ReadonlyArray<Track> | null | undefined, limit = 12): void {
  const key = tracks ? tracks.slice(0, limit).map((t) => t.id).join(",") : "";
  useEffect(() => {
    if (!tracks || !key) return;
    // after the screen has drawn, so opening the page itself is never slowed
    const t = window.setTimeout(() => warmTracks(tracks, { limit, front: true }), 250);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
}
