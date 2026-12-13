/**
 * "You may like": five rows of ten songs picked for the listener, in the way Spotify's discovery rows are.
 *
 * Taste comes from three places, strongest first: what is played lately and most (the taste profile: plays, finishes,
 * early skips, likes, searches), the songs in the listener's own playlists (the profile reads those too), and the songs
 * in their Spotify playlists and Liked Songs (read here, a few at a time, and kept for a day). Each row follows one
 * artist from that taste, and is made of what that artist's neighbours play (their "fans also like" artists, skipping
 * artists already in the listener's taste) plus a few of the artist's own songs not heard yet. Songs already played,
 * liked, or placed in an earlier row never come back.
 *
 * Everything is fetched in the background, a few requests at a time, from the same artist pages Home already reads (and
 * caches for twelve hours), and the finished rows are kept on the phone, so the section paints the moment Home opens.
 */
import { useEffect, useRef, useState } from "react";
import { getArtistBundle, type ArtistBundle } from "./candidates";
import { useTasteProfile, type TasteProfile } from "./profile";
import { requireBridge } from "../bridge";
import { useLibrary } from "../../stores/library";
import { useSpotify } from "../spotify";
import { useUI } from "../../stores/ui";
import type { SearchResults, Track } from "../../types";

export interface MayLikeRow {
  id: string;
  /** "Because you listen to …" */
  title: string;
  tracks: Track[];
}

const KEY = "blutheist.mayLike.v1";
const SP_KEY = "blutheist.mayLike.spArtists";
const IDS_KEY = "blutheist.mayLike.artistIds";
const ROWS = 5;
/** Built a little over what is shown, so filtering out what Quick picks already holds still leaves ten. */
const PER_ROW = 13;
const REFRESH_MS = 6 * 3_600_000;
const SP_TTL_MS = 24 * 3_600_000;

interface Saved {
  at: number;
  sig: string;
  rows: MayLikeRow[];
}

function readJSON<T>(key: string): T | null {
  try {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : null;
  } catch {
    return null;
  }
}
function writeJSON(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    /* storage full or unavailable: the rows are simply rebuilt next time */
  }
}

const keyOf = (name: string): string => name.trim().toLowerCase();
/** The first credited artist of "A, B & C". */
function leadArtist(credit: string): string {
  return credit.split(/\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|\bx\b|;|\/)\s*/i)[0]?.trim() ?? "";
}

interface Seed {
  key: string;
  name: string;
  id: string | null;
  score: number;
}

/** Artists in the listener's Spotify library (Liked Songs and the first playlists), counted by songs. */
async function spotifyArtists(): Promise<Map<string, { name: string; n: number }>> {
  const cached = readJSON<{ at: number; artists: Array<[string, string, number]> }>(SP_KEY);
  if (cached && Date.now() - cached.at < SP_TTL_MS) return new Map(cached.artists.map(([k, name, n]) => [k, { name, n }]));
  const sp = useSpotify.getState();
  const out = new Map<string, { name: string; n: number }>();
  if (!sp.status.connected || !navigator.onLine) return out;
  const ids = sp.playlists.slice(0, 4).map((p) => p.id);
  for (const id of ids) {
    try {
      const pl = await requireBridge().spotifyPlaylist(id);
      for (const song of pl.songs.slice(0, 150)) {
        const name = leadArtist(song.artist);
        const k = keyOf(name);
        if (!k) continue;
        const cur = out.get(k);
        if (cur) cur.n++;
        else out.set(k, { name, n: 1 });
      }
    } catch {
      /* one playlist that won't open is skipped */
    }
  }
  if (out.size) writeJSON(SP_KEY, { at: Date.now(), artists: [...out].map(([k, v]) => [k, v.name, v.n]) });
  return out;
}

/** An artist's YouTube Music page id from a name (searched once, then remembered). */
async function artistIdFor(name: string): Promise<string | null> {
  const ids = readJSON<Record<string, string>>(IDS_KEY) ?? {};
  const k = keyOf(name);
  if (ids[k]) return ids[k];
  try {
    const res = (await requireBridge().search(name, true)) as SearchResults;
    const hit = res.artists.find((a) => keyOf(a.name) === k) ?? res.artists.find((a) => keyOf(a.name).includes(k) || k.includes(keyOf(a.name)));
    if (!hit) return null;
    ids[k] = hit.id;
    writeJSON(IDS_KEY, ids);
    return hit.id;
  } catch {
    return null;
  }
}

/** The artists to build rows around, strongest taste first. */
async function seedsFrom(profile: TasteProfile): Promise<Seed[]> {
  const byKey = new Map<string, Seed>();
  const top = profile.artists.slice(0, 16);
  const topScore = Math.max(1e-6, ...top.map((a) => a.score));
  const bump = (key: string, name: string, id: string | null, score: number): void => {
    const cur = byKey.get(key);
    if (cur) {
      cur.score += score;
      cur.id ||= id;
    } else byKey.set(key, { key, name, id, score });
  };
  for (const a of top) if (a.score > 0) bump(a.key, a.name, a.artistId, a.score / topScore);
  for (const a of profile.lately.slice(0, 6)) bump(a.key, a.name, a.artistId, 0.6);
  const sp = await spotifyArtists();
  const most = Math.max(1, ...[...sp.values()].map((v) => v.n));
  for (const [k, v] of sp) bump(k, v.name, null, 0.8 * (v.n / most));
  return [...byKey.values()].sort((a, b) => b.score - a.score);
}

const usable = (t: Track): boolean => !!t.id && !!t.title && !t.episode;

/** Ten-odd songs for one seed: its neighbours' best songs, with a few of its own the listener hasn't played. */
async function buildRow(
  seed: Seed,
  bundle: ArtistBundle,
  taste: Set<string>,
  blocked: Set<string>,
  used: Set<string>
): Promise<MayLikeRow | null> {
  const neighbours = bundle.related.filter((a) => !taste.has(keyOf(a.name))).slice(0, 4);
  const bundles = (await Promise.all(neighbours.map((a) => getArtistBundle(a.id).catch(() => null)))).filter(
    (b): b is ArtistBundle => !!b
  );
  const fresh = (t: Track): boolean => usable(t) && !blocked.has(t.id) && !used.has(t.id);
  const lists: Track[][] = bundles.map((b) => b.topSongs.filter(fresh).slice(0, 6));
  const own = bundle.topSongs.filter(fresh).slice(0, 4);
  const picked: Track[] = [];
  const add = (t: Track | undefined): void => {
    if (!t || picked.length >= PER_ROW || used.has(t.id) || picked.some((p) => p.id === t.id)) return;
    picked.push(t);
  };
  // The seed's own songs are woven in (after the first neighbour's) so a row opens with something new, not a rerun.
  let round = 0;
  while (picked.length < PER_ROW && (lists.some((l) => l[round]) || round < own.length)) {
    lists.forEach((l, i) => {
      add(l[round]);
      if (i === 0 && round % 2 === 1) add(own[Math.floor(round / 2)]);
    });
    round++;
    if (round > 12) break;
  }
  for (const t of own) add(t);
  if (picked.length < 6) return null;
  for (const t of picked) used.add(t.id);
  return { id: `ml-${seed.key}`, title: `Because you listen to ${seed.name}`, tracks: picked };
}

async function build(profile: TasteProfile, onRow: (rows: MayLikeRow[]) => void, alive: () => boolean): Promise<MayLikeRow[]> {
  const seeds = await seedsFrom(profile);
  if (!alive() || seeds.length === 0) return [];
  const taste = new Set<string>([...profile.artists.map((a) => a.key), ...seeds.map((s) => s.key)]);
  const blocked = new Set<string>([...profile.playedTrackIds, ...profile.liked.map((t) => t.id), ...profile.recentlyPlayed.map((t) => t.id)]);
  const used = new Set<string>();
  const rows: MayLikeRow[] = [];
  const queue = [...seeds];
  let guard = 0;
  while (rows.length < ROWS && alive() && guard++ < 14) {
    const seed = queue.shift();
    if (!seed) break;
    seed.id ||= await artistIdFor(seed.name);
    if (!seed.id) continue;
    const bundle = await getArtistBundle(seed.id).catch(() => null);
    if (!bundle) continue;
    // Too few seeds: the neighbours of the first ones become seeds, so five rows still come out.
    if (queue.length < ROWS - rows.length) {
      for (const a of bundle.related.slice(0, 6)) {
        const k = keyOf(a.name);
        if (!taste.has(k)) {
          taste.add(k);
          queue.push({ key: k, name: a.name, id: a.id, score: 0 });
        }
      }
    }
    const row = await buildRow(seed, bundle, taste, blocked, used);
    if (!row) continue;
    rows.push(row);
    if (alive()) onRow([...rows]);
  }
  return rows;
}

/** The rows for the listener, from the phone's copy at once and rebuilt in the background when it is old. */
export function useMayLike(): MayLikeRow[] {
  const profile = useTasteProfile();
  const reload = useUI((s) => s.homeReloadNonce);
  const spotifyOn = useSpotify((s) => s.status.connected);
  const playlistCount = useLibrary((s) => s.playlists.length);
  const [rows, setRows] = useState<MayLikeRow[]>(() => readJSON<Saved>(KEY)?.rows ?? []);
  const lastReload = useRef(reload);
  const building = useRef(false);

  useEffect(() => {
    if (!profile || (profile.maturity === "cold" && !spotifyOn && playlistCount === 0)) return;
    const saved = readJSON<Saved>(KEY);
    const forced = lastReload.current !== reload;
    lastReload.current = reload;
    const sig = `${profile.artists.slice(0, 5).map((a) => a.key).join(",")}|${spotifyOn ? 1 : 0}|${playlistCount}`;
    // Rebuilt at most hourly while the taste keeps moving, and every six hours otherwise.
    const age = saved ? Date.now() - saved.at : Infinity;
    const fresh = !!saved && saved.rows.length >= 3 && (age < 3_600_000 || (age < REFRESH_MS && saved.sig === sig));
    if (fresh && !forced) return;
    if (building.current || !navigator.onLine) return;
    let alive = true;
    // After the first screen has settled: this work is never in the way of what the listener is looking at.
    const timer = window.setTimeout(() => {
      building.current = true;
      void build(profile, (next) => alive && setRows(next), () => alive)
        .then((done) => {
          if (done.length >= 2) writeJSON(KEY, { at: Date.now(), sig, rows: done } satisfies Saved);
        })
        .catch(() => undefined)
        .finally(() => {
          building.current = false;
        });
    }, 2500);
    return () => {
      alive = false;
      window.clearTimeout(timer);
    };
    // The profile object changes with every play; its leading artists, the Spotify state and a refresh are what matter.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [profile?.signature, spotifyOn, playlistCount, reload]);

  return rows;
}
