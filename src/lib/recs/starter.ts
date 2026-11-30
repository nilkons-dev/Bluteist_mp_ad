/**
 * Starter songs — what Home and Search offer before the app knows a listener's taste.
 *
 * A fresh install has no history, so the personalised shelves are thin. This pool is a few dozen songs gathered
 * from searches seeded by the device's market (Bangla and Hindi hits for Bangladesh, Bollywood for India, charts
 * for the rest), cached for six hours so reopening the app is instant. The taste engine takes over as listening
 * builds a profile: Home puts what you play first and uses this pool only to fill up to a full screen.
 */
import { useEffect, useState } from "react";
import { requireBridge } from "../bridge";
import { afterIntro } from "../introGate";
import type { Track } from "../../types";

const KEY = "blutheist.starter.v2";
const TTL_MS = 6 * 3_600_000;
const POOL_MAX = 120;

interface Stored {
  at: number;
  country: string;
  songs: Track[];
}

/** Search seeds per market: a mix of local and global, so the pool is varied from the first launch. */
export function seedsFor(country: string): string[] {
  switch (country) {
    case "BD":
      return ["Bangla new songs", "Bangla hit songs", "Hindi hit songs", "Arijit Singh best songs", "Top global hits"];
    case "IN":
      return ["Bollywood hit songs", "Arijit Singh best songs", "Punjabi hit songs", "Tamil hit songs", "Top global hits"];
    case "PK":
      return ["Pakistani hit songs", "Coke Studio Pakistan", "Atif Aslam best songs", "Hindi hit songs", "Top global hits"];
    case "ID":
      return ["Lagu Indonesia hits", "Top global hits", "Pop hits", "Hip hop hits"];
    case "BR":
      return ["Sertanejo hits", "Funk brasil hits", "Top global hits", "Pop hits"];
    case "ES":
    case "MX":
    case "AR":
    case "CO":
      return ["Éxitos en español", "Reggaeton hits", "Top global hits", "Pop hits"];
    default:
      return ["Top hits", "Trending songs", "New releases", "Pop hits", "Hip hop hits", "Chill songs"];
  }
}

let memory: Stored | null = null;
let inflight: Promise<Track[]> | null = null;
const listeners = new Set<(songs: Track[]) => void>();

function readStored(): Stored | null {
  if (memory) return memory;
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Stored;
    if (parsed && Array.isArray(parsed.songs)) memory = parsed;
  } catch {
    /* corrupt cache: ignored, rebuilt below */
  }
  return memory;
}

function usable(t: Track | undefined): t is Track {
  return !!t && !!t.id && !!t.title && !t.episode && (t.duration === 0 || (t.duration >= 60 && t.duration <= 900));
}

/** Round-robin across the seed lists, so no single search floods the front of the pool. */
function interleave(lists: Track[][]): Track[] {
  const out: Track[] = [];
  const seen = new Set<string>();
  const perArtist = new Map<string, number>();
  for (let i = 0; out.length < POOL_MAX; i++) {
    let any = false;
    for (const list of lists) {
      const t = list[i];
      if (!t) continue;
      any = true;
      if (!usable(t) || seen.has(t.id)) continue;
      const artist = t.artist.toLowerCase();
      if ((perArtist.get(artist) ?? 0) >= 3) continue; // variety: at most three per artist
      seen.add(t.id);
      perArtist.set(artist, (perArtist.get(artist) ?? 0) + 1);
      out.push(t);
    }
    if (!any) break;
  }
  return out;
}

export async function loadStarterSongs(): Promise<Track[]> {
  const bridge = requireBridge();
  let country = "US";
  try {
    country = ((await bridge.marketInfo()) as { country?: string }).country ?? "US";
  } catch {
    /* default market */
  }
  const cached = readStored();
  if (cached && cached.country === country && Date.now() - cached.at < TTL_MS && cached.songs.length >= 24) return cached.songs;
  if (inflight) return inflight;

  inflight = (async () => {
    const seeds = seedsFor(country);
    // Three at a time: gentle on a phone's connection, and the first results are on screen quickly.
    const lists: Track[][] = seeds.map(() => []);
    let next = 0;
    const worker = async (): Promise<void> => {
      while (next < seeds.length) {
        const i = next++;
        try {
          const res = await bridge.search(seeds[i], true);
          lists[i] = res.songs ?? [];
          const partial = interleave(lists);
          if (partial.length) for (const l of listeners) l(partial);
        } catch {
          /* one failed seed: the others still fill the pool */
        }
      }
    };
    await Promise.all([worker(), worker(), worker()]);
    const songs = interleave(lists);
    if (songs.length >= 12) {
      memory = { at: Date.now(), country, songs };
      try {
        localStorage.setItem(KEY, JSON.stringify(memory));
      } catch {
        /* storage full or unavailable: memory cache only */
      }
    }
    return songs.length ? songs : cached?.songs ?? [];
  })().finally(() => {
    inflight = null;
  });
  return inflight;
}

/** The pool, as a hook: the cached one at once, then the fresh one when it has loaded. */
export function useStarterSongs(): Track[] {
  const [songs, setSongs] = useState<Track[]>(() => readStored()?.songs ?? []);
  useEffect(() => {
    let alive = true;
    const onPartial = (s: Track[]): void => {
      if (alive) setSongs((prev) => (s.length > prev.length ? s : prev));
    };
    listeners.add(onPartial);
    void afterIntro().then(() => loadStarterSongs()).then((s) => {
      if (alive && s.length) setSongs(s);
    }).catch(() => undefined);
    return () => {
      alive = false;
      listeners.delete(onPartial);
    };
  }, []);
  return songs;
}
