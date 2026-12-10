/**
 * Notification-shade and lock-screen controls.
 *
 * The song's title, artist and cover, play state and position are pushed to Android's media session through the
 * Capacitor plugin (which owns the foreground service that keeps the app alive with the screen off), and the
 * notification's buttons — previous, play/pause, next, seek — are wired back to the player. This calls the plugin
 * directly instead of relying on it overriding navigator.mediaSession, so it works either way.
 */
import { MediaSession } from "@jofr/capacitor-media-session";
import { usePlayer, shownTrack } from "../stores/player";
import { upgradeArtwork } from "../lib/artwork";
import { androidNative } from "./androidBridge";
import type { Track } from "../types";

type Action = "play" | "pause" | "previoustrack" | "nexttrack" | "seekto" | "seekbackward" | "seekforward" | "stop";

function artworkFor(track: Track): Array<{ src: string; sizes: string; type: string }> {
  const thumb = track.thumb;
  if (!thumb) return [];
  let src = upgradeArtwork(thumb, 512);
  const m = /^localart:\/\/([a-f0-9]{16}\.(?:jpg|png))$/i.exec(src);
  if (m) {
    const base = androidNative.artBase();
    if (!base) return [];
    src = `${base}/art/${m[1].toLowerCase()}`;
  }
  if (/^https?:/i.test(src) && !navigator.onLine) return []; // nothing to download without a connection
  return [{ src, sizes: "512x512", type: "image/jpeg" }];
}

export function installMediaControls(): void {
  if (!MediaSession) return; // desktop bundle: the package is stubbed out
  const ms = MediaSession as {
    setMetadata(o: unknown): Promise<void>;
    setPlaybackState(o: { playbackState: "none" | "paused" | "playing" }): Promise<void>;
    setPositionState(o: { duration: number; playbackRate: number; position: number }): Promise<void>;
    setActionHandler(o: { action: Action }, h: ((d: { seekTime?: number; seekOffset?: number }) => void) | null): Promise<void>;
  };
  const quiet = (p: Promise<unknown> | undefined): void => void p?.catch(() => undefined);

  const handlers: Array<[Action, (d: { seekTime?: number; seekOffset?: number }) => void]> = [
    // Absolute commands: the lock screen's play and pause buttons must do exactly what they say whatever the store
    // currently believes (a toggle guarded by that belief could do nothing when it was a moment out of date).
    ["play", () => usePlayer.getState().setPlaying(true)],
    ["pause", () => usePlayer.getState().setPlaying(false)],
    ["previoustrack", () => usePlayer.getState().prev()],
    ["nexttrack", () => usePlayer.getState().next(true)],
    ["seekto", (d) => typeof d.seekTime === "number" && usePlayer.getState().seek(d.seekTime)],
    ["seekbackward", (d) => usePlayer.getState().seek(Math.max(0, usePlayer.getState().position - (d.seekOffset ?? 10)))],
    ["seekforward", (d) => usePlayer.getState().seek(Math.min(usePlayer.getState().duration, usePlayer.getState().position + (d.seekOffset ?? 10)))],
    ["stop", () => usePlayer.getState().setPlaying(false)],
  ];
  for (const [action, fn] of handlers) quiet(ms.setActionHandler({ action }, fn));

  let lastId: string | null = null;
  let lastPlaying: boolean | null = null;
  let lastDuration = 0;
  const pushPosition = (): void => {
    const s = usePlayer.getState();
    if (s.duration > 0) quiet(ms.setPositionState({ duration: s.duration, playbackRate: 1, position: Math.min(s.position, s.duration) }));
  };

  usePlayer.subscribe((s) => {
    const t = shownTrack(s);
    if (t && t.id !== lastId) {
      lastId = t.id;
      quiet(
        ms.setMetadata({ title: t.title, artist: t.artist, album: (t as { album?: string }).album ?? "", artwork: artworkFor(t) })
      );
      lastDuration = 0;
    }
    if (!t && lastId !== null) {
      lastId = null;
      quiet(ms.setPlaybackState({ playbackState: "none" }));
    }
    if (t && s.playing !== lastPlaying) {
      lastPlaying = s.playing;
      quiet(ms.setPlaybackState({ playbackState: s.playing ? "playing" : "paused" }));
      pushPosition();
      void androidNative.keepAwake(s.playing); // the CPU stays awake while a song plays, screen off or not
    }
    if (t && s.duration > 0 && s.duration !== lastDuration) {
      lastDuration = s.duration;
      pushPosition();
    }
  });
  // Keeps the notification's progress bar honest across seeks and buffering.
  window.setInterval(() => {
    if (usePlayer.getState().playing) pushPosition();
  }, 5000);
}
