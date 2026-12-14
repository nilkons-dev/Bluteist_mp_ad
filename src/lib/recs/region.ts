/**
 * Discovery region: which catalogue Home, Charts and Explore are read from.
 *
 * On a phone in Bangladesh, YouTube Music's own charts, home feed and categories are mostly Bangla songs. Blutheist does
 * not suggest a language the listener never chose, so until their own taste says Bangla — a Bangla playlist, a Bangla
 * search, Bangla songs they play or like — those pages come from the worldwide catalogue instead (the engine, in
 * electron/music-service, does the switching; this module tells it when). Search, artists, albums and playback are never
 * affected, and the taste engine (lib/recs/mayLike) follows the listener into Bangla by itself the moment they go there.
 *
 * The signal is deliberately plain: Bengali script anywhere in what the listener keeps (a title, an artist, a playlist
 * name, a search) or one of a few unmistakable words in a search or a playlist name. A listener of Bangla songs written
 * only in Latin letters is still served by the engine's neighbours rows; this switch only decides whether the region's
 * own charts join them.
 */
import { useLibrary } from "../../stores/library";
import { useRecents } from "../../stores/recents";
import { requireBridge } from "../bridge";

export type DiscoveryMode = "global" | "regional";

const BENGALI_SCRIPT = /[ঀ-৿]/;
/** Words that name the language or its best-known genres; matched only in text the listener typed or named. */
const BANGLA_WORDS = /\b(bangla|bengali|bangladeshi|bangladesh|rabindra\s*sangeet|rabindrasangeet|nazrul\s*(?:geeti|sangeet)|baul)\b/i;

const MAX_TRACKS_READ = 600;

/** Whether what the listener keeps and searches for is Bangla. Pure reads of the stores; never throws. */
export function banglaTaste(): boolean {
  try {
    const lib = useLibrary.getState();
    const searches = useRecents.getState().searches;
    for (const q of searches) if (BENGALI_SCRIPT.test(q) || BANGLA_WORDS.test(q)) return true;
    for (const pl of lib.playlists) {
      if (BENGALI_SCRIPT.test(pl.name) || BANGLA_WORDS.test(pl.name)) return true;
    }
    let read = 0;
    const scan = (tracks: readonly { title: string; artist: string; album?: string }[]): boolean => {
      for (const t of tracks) {
        if (read++ > MAX_TRACKS_READ) return false;
        if (BENGALI_SCRIPT.test(t.title) || BENGALI_SCRIPT.test(t.artist) || (t.album && BENGALI_SCRIPT.test(t.album))) return true;
      }
      return false;
    };
    if (scan(lib.liked)) return true;
    if (scan(lib.history)) return true;
    for (const pl of lib.playlists) if (scan(pl.tracks)) return true;
  } catch {
    /* stores not ready: no signal yet */
  }
  return false;
}

let mode: DiscoveryMode | null = null;
let inflight: Promise<void> | null = null;
const listeners = new Set<(mode: DiscoveryMode) => void>();

/** The mode last told to the engine, or null before the first sync. */
export function currentDiscoveryMode(): DiscoveryMode | null {
  return mode;
}

/** Called when the mode is first settled and every time it changes afterwards (a cache of the other mode is stale). */
export function onDiscoveryMode(fn: (mode: DiscoveryMode) => void): () => void {
  listeners.add(fn);
  if (mode) fn(mode);
  return () => listeners.delete(fn);
}

/**
 * Tells the engine which catalogue the discovery pages should come from, when the answer has changed. Awaited before
 * every read of those pages, so the first request already goes to the right one. Never throws.
 */
export function syncDiscoveryRegion(): Promise<void> {
  const next: DiscoveryMode = banglaTaste() ? "regional" : "global";
  if (next === mode && !inflight) return Promise.resolve();
  if (inflight) return inflight.then(() => (next === mode ? undefined : syncDiscoveryRegion()));
  inflight = (async () => {
    try {
      const bridge = requireBridge() as { setDiscoveryGlobal?: (global: boolean) => Promise<boolean> };
      if (bridge.setDiscoveryGlobal) await bridge.setDiscoveryGlobal(next === "global");
      mode = next;
      for (const l of listeners) l(next);
    } catch {
      /* no engine yet (or an older one): the engine's own default (worldwide) stands, and the next read asks again */
    } finally {
      inflight = null;
    }
  })();
  return inflight;
}
