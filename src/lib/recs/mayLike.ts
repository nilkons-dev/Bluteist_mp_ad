/**
 * "You may like": rows of songs picked for the listener, the way the big streaming apps' discovery rows are.
 *
 * Taste is read from everything the listener does (lib/recs/mayLikeSeeds): the songs they play, finish, like and skip,
 * the artists in their playlists and Spotify library, and — from the very first one — what they search for. A single
 * search is enough to start: look for "kaavish" and the next time Home opens there is a row from that artist's
 * neighbourhood; look for "lofi" and a row of the songs that found. The taste moves as the listener does: newer
 * searches count more, a song played or skipped today changes the order of the artists, and an artist they keep
 * leaving stops being followed. Nothing is suggested before there is something to follow: a new install shows no rows
 * (and no language the listener never chose).
 *
 * Each artist row is made of what that artist's neighbours play ("fans also like"), ranked by how many of the
 * listener's artists point at them, with a few of the artist's own songs not yet heard woven in. One more row gathers
 * the artists that several of the listener's favourites share. Songs already played, liked, hidden, seen in a search or
 * placed in an earlier row never come back, and no artist fills a row.
 *
 * Everything is fetched in the background, a few requests at a time, from the same artist pages Home already reads, and
 * the finished rows are kept on the phone, so the section paints the moment Home opens. A finished build replaces what
 * was kept in one step (never a half-built list), and a rebuild happens when what the rows follow has moved — a new
 * search, a new favourite, a changed playlist — rather than on every play.
 */
import { useEffect, useRef, useState } from "react";
import { create } from "zustand";
import { getArtistBundle, peekBundle } from "./candidates";
import { useTasteProfile, type TasteProfile } from "./profile";
import { latestQueries, loadQuerySongs, peekQuerySongs, usableQuery } from "./queries";
import {
  collectSeeds,
  consensusNeighbours,
  isArtistName,
  keyOf,
  leadArtist,
  moodSearches,
  usableSong,
  weaveRow,
  type Neighbour,
  type SearchedSongs,
  type Seed,
} from "./mayLikeSeeds";
import { DAY_MS, fadedCount } from "./taste";
import { requireBridge } from "../bridge";
import { useHomeEngagement, hiddenNow } from "../../stores/homeEngagement";
import { useLibrary } from "../../stores/library";
import { useSpotify } from "../spotify";
import { useUI } from "../../stores/ui";
import type { SearchResults, Track } from "../../types";

export interface MayLikeRow {
  id: string;
  /** what the row follows ("More like Kaavish"): read out by screen readers, never drawn */
  title: string;
  tracks: Track[];
}

const KEY = "blutheist.mayLike.v2";
const OLD_KEYS = ["blutheist.mayLike.v1"];
const SP_KEY = "blutheist.mayLike.spArtists";
const IDS_KEY = "blutheist.mayLike.artistIds";
const LITE_KEY = "blutheist.mayLike.artists.v1";
/** Artist rows built (the shared-neighbours row and the mood rows come on top). */
const ARTIST_ROWS = 5;
const MOOD_ROWS = 2;
/** Built a little over what is shown, so filtering out what Quick picks already holds still leaves ten. */
const PER_ROW = 14;
const PER_ARTIST_IN_ROW = 2;
const REFRESH_MS = 6 * 3_600_000;
const SP_TTL_MS = 24 * 3_600_000;
const LITE_TTL_MS = 12 * 3_600_000;
const LITE_MAX = 64;

interface Saved {
  at: number;
  sig: string;
  /** the newest searches the rows were built from (a new search is answered at once, a play waits) */
  searchSig: string;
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

/** Up to `limit` of these at a time, results in order. A failed one is null. */
async function pool<T, R>(items: readonly T[], limit: number, fn: (item: T) => Promise<R>, alive: () => boolean): Promise<Array<R | null>> {
  const out: Array<R | null> = items.map(() => null);
  let next = 0;
  const worker = async (): Promise<void> => {
    while (alive()) {
      const i = next++;
      if (i >= items.length) return;
      try {
        out[i] = await fn(items[i]);
      } catch {
        out[i] = null;
      }
    }
  };
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, () => worker()));
  return out;
}

/* ------------------------------------------------------------ the artists' pages, kept light */

interface Lite {
  id: string;
  name: string;
  songs: Track[];
  related: Neighbour[];
  at: number;
}

let liteMem: Map<string, Lite> | null = null;
function lites(): Map<string, Lite> {
  if (!liteMem) liteMem = new Map(Object.entries(readJSON<Record<string, Lite>>(LITE_KEY) ?? {}));
  return liteMem;
}
function keepLite(lite: Lite): void {
  const map = lites();
  map.set(lite.id, lite);
  if (map.size > LITE_MAX) {
    [...map.values()]
      .sort((a, b) => a.at - b.at)
      .slice(0, map.size - LITE_MAX)
      .forEach((l) => map.delete(l.id));
  }
  writeJSON(LITE_KEY, Object.fromEntries(map));
}

/** An artist's best songs and neighbours: from this module's copy, Home's artist pages, or the artist's page itself. */
async function artistLite(id: string): Promise<Lite | null> {
  const hit = lites().get(id);
  if (hit && Date.now() - hit.at < LITE_TTL_MS) return hit;
  const peek = peekBundle(id);
  const bundle = peek && Date.now() - peek.fetchedAt < LITE_TTL_MS ? peek : await getArtistBundle(id).catch(() => peek ?? null);
  if (!bundle) return hit ?? null;
  const lite: Lite = {
    id,
    name: bundle.name,
    songs: bundle.topSongs.filter(usableSong).slice(0, 8),
    related: bundle.related.slice(0, 14).map((a) => ({ id: a.id, name: a.name })),
    at: Date.now(),
  };
  keepLite(lite);
  return lite;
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

/** Artists in the listener's Spotify library (Liked Songs and the first playlists), counted by songs. */
async function spotifyArtists(): Promise<Array<{ key: string; name: string; n: number }>> {
  const sp = useSpotify.getState();
  if (!sp.status.connected) return [];
  const cached = readJSON<{ at: number; artists: Array<[string, string, number]> }>(SP_KEY);
  if (cached && Date.now() - cached.at < SP_TTL_MS) return cached.artists.map(([key, name, n]) => ({ key, name, n }));
  const out = new Map<string, { key: string; name: string; n: number }>();
  if (!navigator.onLine) return [];
  // The first playlists are opened together, not one after another.
  const lists = await Promise.all(
    sp.playlists.slice(0, 4).map((p) =>
      requireBridge()
        .spotifyPlaylist(p.id)
        .catch(() => null)
    )
  );
  for (const pl of lists) {
    if (!pl) continue; // one playlist that won't open is skipped
    for (const song of pl.songs.slice(0, 150)) {
      const name = leadArtist(song.artist);
      const key = keyOf(name);
      if (!isArtistName(name)) continue;
      const cur = out.get(key);
      if (cur) cur.n++;
      else out.set(key, { key, name, n: 1 });
    }
  }
  const list = [...out.values()];
  if (list.length) writeJSON(SP_KEY, { at: Date.now(), artists: list.map((v) => [v.key, v.name, v.n]) });
  return list;
}

/* ------------------------------------------------------------------------ the build */

interface BuildInput {
  profile: TasteProfile;
  playlists: Array<{ tracks: Track[] }>;
  searches: string[];
  avoid: Set<string>;
  hidden: Set<string>;
}

/** A search as the search cache keys it (queries.ts): lower case, one space between words. */
const qKey = (q: string): string => keyOf(q).replace(/\s+/g, " ");

function row(id: string, title: string, tracks: Track[]): MayLikeRow {
  return { id, title, tracks };
}

async function build(input: BuildInput, alive: () => boolean): Promise<MayLikeRow[]> {
  const { profile, avoid, hidden } = input;

  // What the latest searches found, and the Spotify library, are read at the same time. A search made a moment ago
  // already counts; a Spotify library that is slow to answer is not waited for past 2.5 seconds (it is kept for the
  // next build).
  const spotifyTask = spotifyArtists().catch(() => []);
  const [, sp] = await Promise.all([
    loadQuerySongs(input.searches).catch(() => undefined),
    Promise.race([spotifyTask, new Promise<Array<{ key: string; name: string; n: number }>>((r) => window.setTimeout(() => r([]), 2500))]),
  ]);
  if (!alive()) return [];
  const searched: SearchedSongs[] = peekQuerySongs(input.searches);
  const seeds = collectSeeds({
    artists: profile.artists.map((a) => ({ key: a.key, name: a.name, artistId: a.artistId, score: a.score, lately: a.lately, skips: a.skips })),
    searches: searched,
    playlists: input.playlists.map((p) => p.tracks),
    liked: profile.liked,
    spotify: sp,
    avoid,
  });
  const moods = moodSearches(searched).slice(0, MOOD_ROWS);
  if (!alive() || (seeds.length === 0 && moods.length === 0)) return [];

  // Songs that may not come back: played, liked, hidden — and the ones a search just showed.
  const blocked = new Set<string>([...profile.playedTrackIds, ...profile.liked.map((t) => t.id), ...profile.recentlyPlayed.map((t) => t.id), ...hidden]);
  for (const s of searched) for (const t of s.songs.slice(0, 10)) blocked.add(t.id);
  const used = new Set<string>();
  const artistCount = new Map<string, number>();
  const count = (tracks: readonly Track[]): void => {
    for (const t of tracks) {
      used.add(t.id);
      const a = keyOf(leadArtist(t.artist));
      artistCount.set(a, (artistCount.get(a) ?? 0) + 1);
    }
  };

  // Every artist the listener already has is "taste": the neighbours are what is new to them.
  const taste = new Set<string>([...profile.artists.map((a) => a.key), ...seeds.map((s) => s.key)]);

  // The artists to follow: their pages (songs and neighbours), several at a time.
  const lead = seeds.slice(0, ARTIST_ROWS + 4);
  const pages = await pool(
    lead,
    6,
    async (seed) => {
      const id = seed.id ?? (await artistIdFor(seed.name));
      return id ? artistLite(id) : null;
    },
    alive
  );
  if (!alive()) return [];
  const followed: Array<{ seed: Seed; page: Lite }> = [];
  lead.forEach((seed, i) => {
    const page = pages[i];
    if (page) followed.push({ seed, page });
  });

  const nb = consensusNeighbours(
    followed.map(({ seed, page }) => ({ seed, neighbours: page.related })),
    taste,
    avoid
  );
  const nbScore = new Map(nb.map((n) => [keyOf(n.name), n.score]));

  // Which neighbours every row will need, worked out first, so all of their pages are fetched in one go (nothing waits
  // on an earlier row) and every row is made from the same moment's data.
  const wanted = followed.slice(0, ARTIST_ROWS);
  const plans = wanted.map(({ seed, page }) => ({
    seed,
    page,
    candidates: page.related
      .filter((n) => !taste.has(keyOf(n.name)) && !avoid.has(keyOf(n.name)) && isArtistName(n.name))
      .sort((a, b) => (nbScore.get(keyOf(b.name)) ?? 0) - (nbScore.get(keyOf(a.name)) ?? 0))
      .slice(0, 5),
  }));
  const sharedCandidates = nb.filter((n) => n.votes >= 2).slice(0, 10);
  const need = new Map<string, Neighbour>();
  for (const p of plans) for (const n of p.candidates) need.set(n.id, n);
  for (const n of sharedCandidates) need.set(n.id, n);
  const ids = [...need.keys()];
  const fetched = await pool(ids, 6, (id) => artistLite(id), alive);
  if (!alive()) return [];
  const pageOf = new Map<string, Lite>();
  ids.forEach((id, i) => {
    const l = fetched[i];
    if (l) pageOf.set(id, l);
  });

  // The rows, made in order from what was fetched.
  const artistRows: MayLikeRow[] = [];
  const usedNeighbours = new Set<string>();
  for (const { seed, page, candidates } of plans) {
    const neighbourPages = candidates.map((n) => pageOf.get(n.id)).filter((p): p is Lite => !!p);
    const own = page.songs.filter((t) => !blocked.has(t.id));
    const tracks = weaveRow({
      lists: neighbourPages.map((p) => p.songs.slice(0, 6)),
      own: own.slice(0, 4),
      size: PER_ROW,
      perArtist: PER_ARTIST_IN_ROW,
      used,
      blocked,
      artistCount,
    });
    if (tracks.length < 6) continue;
    count(tracks);
    for (const p of neighbourPages) usedNeighbours.add(keyOf(p.name));
    artistRows.push(row(`ml-${seed.key}`, `More like ${seed.name}`, tracks));
  }

  // The artists several of the listener's favourites share, that no row above used.
  let sharedRow: MayLikeRow | null = null;
  const sharedPages = sharedCandidates
    .filter((n) => !usedNeighbours.has(keyOf(n.name)))
    .slice(0, 6)
    .map((n) => pageOf.get(n.id))
    .filter((p): p is Lite => !!p);
  if (sharedPages.length >= 3) {
    const tracks = weaveRow({
      lists: sharedPages.map((p) => p.songs.slice(0, 6)),
      size: PER_ROW,
      perArtist: PER_ARTIST_IN_ROW,
      used,
      blocked,
      artistCount,
    });
    if (tracks.length >= 6) {
      count(tracks);
      sharedRow = row("ml-shared", "Artists your favourites share", tracks);
    }
  }

  // A search for a kind of music: the songs it found beyond the ones already shown.
  const moodRows: MayLikeRow[] = [];
  for (const m of moods) {
    const tracks = weaveRow({
      lists: [m.songs.slice(10)],
      size: PER_ROW,
      perArtist: PER_ARTIST_IN_ROW,
      used,
      blocked,
      artistCount,
    });
    if (tracks.length < 6) continue;
    count(tracks);
    moodRows.push(row(`ml-q-${qKey(m.q)}`, `More ${m.q}`, tracks));
  }

  // The newest search leads when it is a mood: that is what the listener is asking for right now.
  const newest = input.searches[0] ? qKey(input.searches[0]) : "";
  const first = moodRows.find((m) => m.id === `ml-q-${newest}`);
  const rows: MayLikeRow[] = [];
  if (first) rows.push(first);
  rows.push(...artistRows.slice(0, 2));
  if (sharedRow) rows.push(sharedRow);
  rows.push(...artistRows.slice(2));
  rows.push(...moodRows.filter((m) => m !== first));

  // A search must always be answered: when the neighbours gave too little (a small or unusual artist), the songs the
  // search itself found beyond the ones already shown make a row, so the section never stays empty after a search.
  if (rows.length < 2) {
    for (const s of searched.slice(0, 2)) {
      if (rows.some((r) => r.id === `ml-q-${qKey(s.q)}`)) continue;
      const tracks = weaveRow({
        lists: [s.songs.slice(10)],
        size: PER_ROW,
        perArtist: 3,
        used,
        blocked,
        artistCount,
      });
      if (tracks.length < 4) continue;
      count(tracks);
      rows.push(row(`ml-q-${qKey(s.q)}`, `More like ${s.q}`, tracks));
    }
  }
  return rows;
}

/* -------------------------------------------------------------------------- the hook */

/** Whether the listener has given any signal to follow at all. */
function hasSignal(profile: TasteProfile, playlistSongs: number, searches: string[], spotifyOn: boolean): boolean {
  return profile.artists.length > 0 || profile.liked.length > 0 || playlistSongs > 0 || searches.length > 0 || spotifyOn;
}

/* The rows live in a store of their own and are built by a runner that is always mounted (MobileShell), not by the
   Home screen: the analysis starts the moment a search is made or a playlist changes, whichever screen is open, and
   keeps going when the listener leaves Home or starts a song. Home only reads the finished rows. */

interface RowsState {
  rows: MayLikeRow[];
}

const useRows = create<RowsState>(() => {
  for (const old of OLD_KEYS) {
    try {
      localStorage.removeItem(old);
    } catch {
      /* unavailable: nothing to drop */
    }
  }
  return { rows: readJSON<Saved>(KEY)?.rows ?? [] };
});

/** The rows for the listener: the phone's copy at once, replaced as a whole when a rebuild finishes. */
export function useMayLike(): MayLikeRow[] {
  return useRows((s) => s.rows);
}

/** Which build is the current one, and what it is following. A new search replaces a build; a play does not. */
let buildToken = 0;
let running: { token: number; searchSig: string } | null = null;

function useMayLikeEngine(): void {
  const profile = useTasteProfile();
  const reload = useUI((s) => s.homeReloadNonce);
  const spotifyOn = useSpotify((s) => s.status.connected);
  const playlists = useLibrary((s) => s.playlists);
  const hiddenVersion = useHomeEngagement((s) => s.hiddenVersion);
  const [tick, setTick] = useState(0);
  const lastReload = useRef(reload);
  const latestSig = useRef("");

  const playlistSongs = playlists.reduce((n, p) => n + p.tracks.length, 0);
  const searches = profile ? latestQueries(profile.searches.filter(usableQuery)) : [];
  const signal = profile ? hasSignal(profile, playlistSongs, searches, spotifyOn) : false;
  // What the rows follow: the leading artists, the newest searches, how much was gathered. A play that changes none of
  // these does not rebuild; a new search, a new favourite or a new playlist does.
  const searchSig = searches.slice(0, 3).map(qKey).join("|");
  const lead = profile ? profile.artists.slice(0, 6).map((a) => a.key).join(",") : "";
  const sig = [
    lead,
    searchSig,
    spotifyOn ? 1 : 0,
    playlists.length,
    Math.floor(playlistSongs / 5),
    profile ? Math.floor(profile.liked.length / 3) : 0,
    hiddenVersion,
  ].join(";");
  latestSig.current = sig;

  useEffect(() => {
    if (!profile) return;
    const forced = lastReload.current !== reload;
    lastReload.current = reload;
    const saved = readJSON<Saved>(KEY);
    if (!signal) {
      // Nothing to follow (a new install, or data that was reset): no rows, and none left over from before.
      if (saved) {
        try {
          localStorage.removeItem(KEY);
        } catch {
          /* nothing to clear */
        }
      }
      buildToken++;
      running = null;
      useRows.setState((cur) => (cur.rows.length ? { rows: [] } : cur));
      return;
    }
    const age = saved ? Date.now() - saved.at : Infinity;
    const moved = saved?.sig !== sig;
    const searchMoved = saved?.searchSig !== searchSig;
    // A new search is answered at once; a change made by playing waits until the rows are two minutes old, so the rows
    // do not shuffle under a listener who is tapping through them.
    const fresh = !!saved && saved.rows.length >= 2 && age < REFRESH_MS && (!moved || (!searchMoved && age < 120_000));
    if (fresh && !forced) return;
    if (!navigator.onLine) return;
    // A build already following these searches is left to finish (a play must not throw its work away).
    if (running && running.searchSig === searchSig && !forced) return;

    const token = ++buildToken;
    const kept = saved?.rows.length ?? 0;
    // After the first screen has settled, so the work is never in the way of what the listener is looking at; a new
    // search starts almost at once, since it is what the listener wants to see change.
    const timer = window.setTimeout(
      () => {
        if (token !== buildToken) return;
        running = { token, searchSig };
        const hiddenState = useHomeEngagement.getState();
        const now = Date.now();
        const avoid = new Set<string>();
        for (const a of profile.artists) if ((a.skips >= 3 && a.lately <= 0) || a.lately < -1) avoid.add(a.key);
        for (const [k, h] of Object.entries(hiddenState.hiddenArtists)) if (fadedCount(h, now, 30 * DAY_MS) >= 2) avoid.add(k);
        // All the rows arrive together: nothing is drawn until the whole set is made, then it replaces the old one at once.
        build(
          { profile, playlists: useLibrary.getState().playlists, searches, avoid, hidden: hiddenNow(hiddenState.hiddenTracks, now) },
          () => token === buildToken
        )
          .then((done) => {
            if (token !== buildToken || done.length < (kept ? 2 : 1)) return;
            useRows.setState({ rows: done });
            writeJSON(KEY, { at: Date.now(), sig, searchSig, rows: done } satisfies Saved);
          })
          .catch(() => undefined)
          .finally(() => {
            if (running?.token === token) running = null;
            // Something the rows follow moved while they were being made: look again (the pages are kept, so it is quick).
            if (token === buildToken && latestSig.current !== sig) setTick((n) => n + 1);
          });
      },
      searchMoved && searches.length ? 120 : 2500
    );
    return () => window.clearTimeout(timer);
    // The profile object changes with every play; what the rows follow (the signature) and a refresh are what matter.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sig, signal, reload, tick, !!profile]);
}

/** Mounted once for the whole app: keeps "You may like" up to date wherever the listener is. */
export function MayLikeRunner(): null {
  useMayLikeEngine();
  return null;
}
