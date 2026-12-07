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
    ["play", () => !usePlayer.getState().playing && usePlayer.getState().toggle()],
    ["pause", () => usePlayer.getState().playing && usePlayer.getState().toggle()],
    ["previoustrack", () => usePlayer.getState().prev()],
    ["nexttrack", () => usePlayer.getState().next(true)],
    ["seekto", (d) => typeof d.seekTime === "number" && usePlayer.getState().seek(d.seekTime)],
    ["seekbackward", (d) => usePlayer.getState().seek(Math.max(0, usePlayer.getState().position - (d.seekOffset ?? 10)))],
    ["seekforward", (d) => usePlayer.getState().seek(Math.min(usePlayer.getState().duration, usePlayer.getState().position + (d.seekOffset ?? 10)))],
    ["stop", () => usePlayer.getState().playing && usePlayer.getState().toggle()],
  ];
  for (const [action, fn] of handlers) quiet(ms.setActionHandler({ action }, fn));

  let lastId: string | null = null;
  let lastPlaying: boolean | null = null;
  let lastDuration = 0;
  const pushPosition = (): void => {
    const s = usePlayer.getState();
    if (s.duration > 0) quiet(ms.setPositionState({ duration: s.duration, playbackRate: 1, position: Math.min(s.position, s.duration) }));
  };

  // The same three buttons, as a notification of their own in the notification list.
  androidNative.onControlAction((a) => {
    const st = usePlayer.getState();
    if (a === "prev") st.prev();
    else if (a === "next") st.next(true);
    else if (a === "back30") st.seek(Math.max(0, st.position - 30));
    else if (a === "fwd30") st.seek(Math.min(st.duration || Infinity, st.position + 30));
    else st.toggle(); // (play / pause are done natively; this is only the fallback)
  });
  let ctlKey = "";
  const syncControls = (t: Track | null, playing: boolean): void => {
    const key = t ? `${t.id}|${playing}|${t.thumb ?? ""}` : "";
    if (key === ctlKey) return;
    ctlKey = key;
    void androidNative.setControls(t ? { show: true, title: t.title, artist: t.artist, art: upgradeArtwork(t.thumb, 400) ?? "", playing } : { show: false });
  };

  usePlayer.subscribe((s) => {
    const t = shownTrack(s);
    syncControls(t ?? null, s.playing);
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
