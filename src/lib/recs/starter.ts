/**
 * Starter content — what Home and Search offer before the app knows a listener's taste.
 *
 * A fresh install has no history, so the personalised shelves are thin. This gathers a dozen shelves from searches
 * seeded by the device's market (Bangla and Hindi hits for Bangladesh, Bollywood for India, charts for the rest) —
 * a row of songs per seed, plus albums, artists and playlists found along the way — and caches them for six hours so
 * reopening the app is instant. The taste engine takes over as listening builds a profile: Home puts what you play
 * first and uses these only to keep the screen full.
 */
import { useEffect, useState } from "react";
import { requireBridge } from "../bridge";
import { afterIntro } from "../introGate";
import type { Album, Artist, PlaylistCard, Track } from "../../types";

const KEY = "blutheist.starter.v3";
const TTL_MS = 6 * 3_600_000;

export interface StarterShelf {
  id: string;
  title: string;
  kind: "songs" | "albums" | "artists" | "playlists";
  songs?: Track[];
  albums?: Album[];
  artists?: Artist[];
  playlists?: PlaylistCard[];
}
export interface StarterData {
  shelves: StarterShelf[];
  /** every song of every row, de-duplicated and interleaved (Quick picks and Search draw from it) */
  songs: Track[];
}
interface Stored extends StarterData {
  at: number;
  country: string;
}

interface Seed {
  q: string;
  title: string;
}

/** Search seeds per market: local and global mixed, so the shelves are varied from the first launch. */
export function seedsFor(country: string): Seed[] {
  switch (country) {
    case "BD":
      return [
        { q: "Bangla new songs", title: "New Bangla songs" },
        { q: "Bangla hit songs", title: "Bangla hits" },
        { q: "Hindi hit songs", title: "Hindi hits" },
        { q: "Bangla romantic songs", title: "Bangla romance" },
        { q: "Arijit Singh best songs", title: "Arijit Singh essentials" },
        { q: "Bangla band songs", title: "Bangla band music" },
        { q: "Hindi sad songs", title: "Sad songs" },
        { q: "Top global hits", title: "Global top hits" },
        { q: "Lofi chill songs", title: "Chill and lofi" },
        { q: "Old Bangla songs", title: "Golden-era Bangla" },
        { q: "Rabindra Sangeet", title: "Rabindra Sangeet" },
        { q: "Punjabi hit songs", title: "Punjabi beats" },
      ];
    case "IN":
      return [
        { q: "Bollywood hit songs", title: "Bollywood hits" },
        { q: "Arijit Singh best songs", title: "Arijit Singh essentials" },
        { q: "Punjabi hit songs", title: "Punjabi beats" },
        { q: "Tamil hit songs", title: "Tamil hits" },
        { q: "Telugu hit songs", title: "Telugu hits" },
        { q: "Hindi romantic songs", title: "Romance" },
        { q: "Hindi sad songs", title: "Sad songs" },
        { q: "Top global hits", title: "Global top hits" },
        { q: "Lofi chill songs", title: "Chill and lofi" },
        { q: "Retro Bollywood songs", title: "Retro Bollywood" },
        { q: "Indian indie songs", title: "Indie India" },
        { q: "Devotional songs", title: "Devotional" },
      ];
    case "PK":
      return [
        { q: "Pakistani hit songs", title: "Pakistani hits" },
        { q: "Coke Studio Pakistan", title: "Coke Studio" },
        { q: "Atif Aslam best songs", title: "Atif Aslam essentials" },
        { q: "Rahat Fateh Ali Khan best songs", title: "Rahat Fateh Ali Khan" },
        { q: "Hindi hit songs", title: "Hindi hits" },
        { q: "Ghazal collection", title: "Ghazals" },
        { q: "Sufi songs", title: "Sufi" },
        { q: "Top global hits", title: "Global top hits" },
        { q: "Lofi chill songs", title: "Chill and lofi" },
        { q: "Punjabi hit songs", title: "Punjabi beats" },
      ];
    default:
      return [
        { q: "Top hits", title: "Top hits" },
        { q: "Trending songs", title: "Trending now" },
        { q: "New releases", title: "New releases" },
        { q: "Pop hits", title: "Pop hits" },
        { q: "Hip hop hits", title: "Hip hop" },
        { q: "R&B hits", title: "R&B" },
        { q: "Rock hits", title: "Rock" },
        { q: "Chill songs", title: "Chill" },
        { q: "Dance electronic hits", title: "Dance" },
        { q: "Latin hits", title: "Latin" },
        { q: "K-pop hits", title: "K-pop" },
        { q: "2000s throwback hits", title: "Throwback" },
      ];
  }
}

let memory: Stored | null = null;
let inflight: Promise<StarterData> | null = null;
const listeners = new Set<(d: StarterData) => void>();

function readStored(): Stored | null {
  if (memory) return memory;
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Stored;
    if (parsed && Array.isArray(parsed.shelves) && Array.isArray(parsed.songs)) memory = parsed;
  } catch {
    /* corrupt cache: ignored, rebuilt below */
  }
  return memory;
}

function usable(t: Track | undefined): t is Track {
  return !!t && !!t.id && !!t.title && !t.episode && (t.duration === 0 || (t.duration >= 60 && t.duration <= 900));
}

/** Songs of a row: usable, unique across the whole page, at most three per artist, up to `max`. */
function pickSongs(list: Track[], taken: Set<string>, max: number): Track[] {
  const out: Track[] = [];
  const perArtist = new Map<string, number>();
  for (const t of list) {
    if (!usable(t) || taken.has(t.id)) continue;
    const a = t.artist.toLowerCase();
    if ((perArtist.get(a) ?? 0) >= 3) continue;
    perArtist.set(a, (perArtist.get(a) ?? 0) + 1);
    out.push(t);
    if (out.length >= max) break;
  }
  return out;
}

function assemble(seeds: Seed[], results: Array<Awaited<ReturnType<ReturnType<typeof requireBridge>["search"]>> | null>): StarterData {
  const taken = new Set<string>();
  const shelves: StarterShelf[] = [];
  const albumSeen = new Set<string>();
  const artistSeen = new Set<string>();
  const playlistSeen = new Set<string>();
  const albums: Album[] = [];
  const artists: Artist[] = [];
  const playlists: PlaylistCard[] = [];
  const all: Track[][] = [];

  seeds.forEach((seed, i) => {
    const res = results[i];
    if (!res) return;
    const songs = pickSongs(res.songs ?? [], taken, 16);
    if (songs.length >= 6) {
      for (const t of songs) taken.add(t.id);
      shelves.push({ id: `songs-${i}`, title: seed.title, kind: "songs", songs });
      all.push(songs);
    }
    for (const a of res.albums ?? []) if (a?.id && !albumSeen.has(a.id)) (albumSeen.add(a.id), albums.push(a));
    for (const a of res.artists ?? []) if (a?.id && !artistSeen.has(a.id)) (artistSeen.add(a.id), artists.push(a));
    for (const p of res.playlists ?? []) if (p?.id && !playlistSeen.has(p.id)) (playlistSeen.add(p.id), playlists.push(p));
  });

  // Albums, artists and playlists found along the way become shelves of their own, spread between the song rows.
  const extra: StarterShelf[] = [];
  if (playlists.length >= 6) extra.push({ id: "playlists", title: "Playlists to start with", kind: "playlists", playlists: playlists.slice(0, 18) });
  if (albums.length >= 6) extra.push({ id: "albums", title: "Popular albums", kind: "albums", albums: albums.slice(0, 18) });
  if (artists.length >= 6) extra.push({ id: "artists", title: "Artists you might like", kind: "artists", artists: artists.slice(0, 18) });
  const ordered: StarterShelf[] = [];
  let e = 0;
  shelves.forEach((s, i) => {
    ordered.push(s);
    if ((i + 1) % 3 === 0 && e < extra.length) ordered.push(extra[e++]);
  });
  while (e < extra.length) ordered.push(extra[e++]);

  // Quick picks / Search: round-robin across the song rows, so no single row floods the front.
  const songs: Track[] = [];
  for (let i = 0; songs.length < 140; i++) {
    let any = false;
    for (const list of all) {
      if (list[i]) {
        any = true;
        songs.push(list[i]);
      }
    }
    if (!any) break;
  }
  return { shelves: ordered, songs };
}

export async function loadStarter(): Promise<StarterData> {
  const bridge = requireBridge();
  let country = "US";
  try {
    country = ((await bridge.marketInfo()) as { country?: string }).country ?? "US";
  } catch {
    /* default market */
  }
  const cached = readStored();
  if (cached && cached.country === country && Date.now() - cached.at < TTL_MS && cached.shelves.length >= 5) return cached;
  if (inflight) return inflight;

  inflight = (async () => {
    const seeds = seedsFor(country);
    const results: Array<Awaited<ReturnType<typeof bridge.search>> | null> = seeds.map(() => null);
    let next = 0;
    const worker = async (): Promise<void> => {
      while (next < seeds.length) {
        const i = next++;
        try {
          results[i] = await bridge.search(seeds[i].q, true);
          const partial = assemble(seeds, results);
          if (partial.shelves.length) for (const l of listeners) l(partial);
        } catch {
          /* one failed seed: the others still fill the page */
        }
      }
    };
    // Three at a time: gentle on a phone's connection, and the first rows are on screen quickly.
    await Promise.all([worker(), worker(), worker()]);
    const data = assemble(seeds, results);
    if (data.shelves.length >= 5) {
      memory = { ...data, at: Date.now(), country };
      try {
        localStorage.setItem(KEY, JSON.stringify(memory));
      } catch {
        /* storage full or unavailable: memory cache only */
      }
    }
    return data.shelves.length ? data : cached ?? data;
  })().finally(() => {
    inflight = null;
  });
  return inflight;
}

/** The starter content as a hook: the cached copy at once, then rows appear as the searches land. */
export function useStarter(): StarterData {
  const [data, setData] = useState<StarterData>(() => {
    const c = readStored();
    return c ? { shelves: c.shelves, songs: c.songs } : { shelves: [], songs: [] };
  });
  useEffect(() => {
    let alive = true;
    const onPartial = (d: StarterData): void => {
      if (alive) setData((prev) => (d.shelves.length >= prev.shelves.length ? d : prev));
    };
    listeners.add(onPartial);
    void afterIntro()
      .then(() => loadStarter())
      .then((d) => {
        if (alive && d.shelves.length) setData(d);
      })
      .catch(() => undefined);
    return () => {
      alive = false;
      listeners.delete(onPartial);
    };
  }, []);
  return data;
}

/** Just the songs (Search's "Popular right now"). */
export function useStarterSongs(): Track[] {
  return useStarter().songs;
}
