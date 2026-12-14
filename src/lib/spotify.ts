/**
 * Connect Spotify as the page sees it: connected or not, the account's name, and its playlists
 * for the sidebar. The session itself never leaves main (electron/spotify.ts).
 */
import { create } from "zustand";
import { hasBridge, requireBridge } from "./bridge";
import { useUI } from "../stores/ui";
import type { SpotifyPlaylistInfo, SpotifyStatus } from "../types";

/** An IPC error's own message, without Electron's "Error invoking remote method" prefix. */
export function ipcMessage(err: unknown, fallback: string): string {
  const text = err instanceof Error ? err.message.replace(/^Error invoking remote method '[^']+': (?:Error: )?/, "") : "";
  return text || fallback;
}

interface SpotifyState {
  status: SpotifyStatus;
  playlists: SpotifyPlaylistInfo[];
  /** the sign-in window is open */
  connecting: boolean;
  refresh(): Promise<void>;
  connect(): Promise<void>;
  disconnect(): Promise<void>;
}

/**
 * The last good answer is kept on the phone, so the menu shows the account's playlists the moment the app opens instead of
 * waiting for the local backend to start and Spotify to answer. The live read replaces it as soon as it arrives.
 */
const CACHE_KEY = "blutheist.spotifyCache.v1";
interface SpotifyCache {
  status: SpotifyStatus;
  playlists: SpotifyPlaylistInfo[];
}
function readCache(): SpotifyCache | null {
  try {
    const raw = localStorage.getItem(CACHE_KEY);
    if (!raw) return null;
    const c = JSON.parse(raw) as SpotifyCache;
    return c?.status?.connected && Array.isArray(c.playlists) ? c : null;
  } catch {
    return null;
  }
}
function writeCache(status: SpotifyStatus, playlists: SpotifyPlaylistInfo[]): void {
  try {
    if (status.connected && !status.problem && playlists.length) localStorage.setItem(CACHE_KEY, JSON.stringify({ status, playlists }));
    else if (!status.connected) localStorage.removeItem(CACHE_KEY);
  } catch {
    /* storage unavailable: the live read still works */
  }
}
const cached = readCache();

export const useSpotify = create<SpotifyState>((set, get) => ({
  status: cached?.status ?? { connected: false },
  playlists: cached?.playlists ?? [],
  connecting: false,
  refresh: async () => {
    if (!hasBridge()) return;
    const bridge = requireBridge();
    const status = await bridge.spotifyStatus();
    set({ status, ...(status.connected ? {} : { playlists: [] }) });
    if (!status.connected) {
      writeCache(status, []);
      return;
    }
    try {
      set({ playlists: await bridge.spotifyPlaylists() });
    } catch {
      // the failure is in the status now ("session has ended", "Spotify changed something")
    }
    const after = await bridge.spotifyStatus();
    set({ status: after });
    writeCache(after, get().playlists);
  },
  connect: async () => {
    if (get().connecting) return;
    set({ connecting: true });
    try {
      const status = await requireBridge().spotifyConnect();
      // Connected: show it at once, with Liked Songs already in the list. The rest of the playlists fill in as they arrive,
      // so the menu never sits on "Connecting…" while Spotify is still being read.
      set({
        status,
        ...(status.connected && !get().playlists.length ? { playlists: [{ id: "liked", name: "Liked Songs" } as SpotifyPlaylistInfo] } : {}),
      });
    } finally {
      set({ connecting: false });
    }
    if (get().status.connected) void get().refresh().catch(() => undefined);
  },
  disconnect: async () => {
    set({ status: await requireBridge().spotifyDisconnect(), playlists: [] });
    writeCache({ connected: false }, []);
    // The artists of that library no longer steer "You may like".
    try {
      localStorage.removeItem("blutheist.mayLike.spArtists");
    } catch {
      /* nothing kept */
    }
  },
}));

/**
 * Keeps the connected account's playlists current: read at start, again whenever Blutheist comes back
 * to the front (a playlist just made in Spotify shows up), and every few minutes.
 */
export function watchSpotify(): () => void {
  let last = 0;
  let stopped = false;
  let retry = 0;
  let retryTimer = 0;
  // The first read can land before the local backend is up (it throws): try again a few times, widening the wait,
  // instead of leaving the menu without the account's playlists until the next focus or five-minute tick.
  const read = (): void => {
    if (stopped) return;
    last = Date.now();
    // Someone already connected: have Spotify's web player read before the first playlist read needs it.
    if (retry === 0 && useSpotify.getState().status.connected) (window.bytune as unknown as { spotifyWarm?: () => void } | undefined)?.spotifyWarm?.();
    useSpotify
      .getState()
      .refresh()
      .then(() => {
        retry = 0;
      })
      .catch(() => {
        if (stopped || retry >= 6) return;
        retry += 1;
        window.clearTimeout(retryTimer);
        retryTimer = window.setTimeout(read, Math.min(15_000, 800 * 2 ** retry));
      });
  };
  const reread = (): void => {
    if (Date.now() - last < 15_000) return;
    read();
  };
  const whenConnected = (): void => {
    if (useSpotify.getState().status.connected) reread();
  };
  const onVisible = (): void => {
    if (!document.hidden) whenConnected();
  };
  const onOnline = (): void => {
    retry = 0;
    if (useSpotify.getState().status.connected) read();
  };
  read();
  window.addEventListener("focus", whenConnected);
  window.addEventListener("online", onOnline);
  document.addEventListener("visibilitychange", onVisible);
  const timer = window.setInterval(whenConnected, 5 * 60_000);
  return () => {
    stopped = true;
    window.clearTimeout(retryTimer);
    window.removeEventListener("focus", whenConnected);
    window.removeEventListener("online", onOnline);
    document.removeEventListener("visibilitychange", onVisible);
    window.clearInterval(timer);
  };
}

/** Opens Spotify's sign-in and says how it went; true once connected. */
export async function connectSpotify(): Promise<boolean> {
  const ui = useUI.getState();
  try {
    await useSpotify.getState().connect();
  } catch (err) {
    ui.toast(ipcMessage(err, "Couldn't connect Spotify."), "error");
    return false;
  }
  const { status } = useSpotify.getState();
  if (status.problem) ui.toast(status.problem, "error");
  else if (status.connected) ui.toast(`Connected Spotify${status.name ? ` as ${status.name}` : ""}`, "success");
  return status.connected && !status.problem;
}

/** A playlist of the connected account on Spotify's web player ("liked": its Liked Songs). */
export function spotifyUrl(id: string): string {
  return id === "liked" ? "https://open.spotify.com/collection/tracks" : `https://open.spotify.com/playlist/${encodeURIComponent(id)}`;
}

/** Disconnect, asking first (Settings › Connected services, and the Spotify page's own menu). */
export function askToDisconnectSpotify(): void {
  const ui = useUI.getState();
  ui.openDialog({
    title: "Disconnect Spotify?",
    body: "Blutheist forgets your Spotify session and its playlists here. Playlists you saved to your library stay.",
    confirmLabel: "Disconnect",
    danger: true,
    onConfirm: () => void useSpotify.getState().disconnect().then(() => ui.toast("Spotify disconnected")),
  });
}

/** The Spotify row while nothing is connected: asks first, then shows the playlists once connected. */
export function askToConnectSpotify(): void {
  useUI.getState().openDialog({
    title: "Connect Spotify",
    body: "Sign in to Spotify in a window of its own, and your playlists and Liked Songs show up here, played in Blutheist. Blutheist reads them the way Spotify's web player does, which isn't an official Spotify feature, so it may stop working.",
    confirmLabel: "Connect",
    onConfirm: () =>
      void connectSpotify().then((ok) => {
        if (ok) useUI.getState().navigate({ name: "spotify" });
      }),
  });
}
