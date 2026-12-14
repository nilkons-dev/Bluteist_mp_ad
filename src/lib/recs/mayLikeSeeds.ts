/**
 * "You may like": the taste behind the rows — which artists to follow, how strongly, and why.
 *
 * Pure and dependency-free (types only), so every rule here can be tested on its own. The network half that turns
 * these seeds into rows of songs lives in ./mayLike.
 *
 * A listener's taste is read from every place it shows, each with its own weight:
 *
 *   plays      what they play, finish, like and skip (the taste profile's artist score, already faded over days)
 *   lately     the net vote of their latest listens: a new obsession climbs within a few songs
 *   searches   what they look for, in their own words. One search is enough: "kaavish" is an artist, so the artist
 *              leads the rows from that moment on; "lofi" is a mood, so the songs it found become a row of their own.
 *              Newer searches count more (each older one a little less).
 *   playlists  the artists whose songs they gathered themselves, and the likes
 *   spotify    the artists of their linked Spotify library
 *
 * What they skip or mark "Not interested" is a vote the other way: an artist they keep leaving is pushed down hard and
 * never joins the neighbours the rows are made of. Nothing here is random: the same listener gets the same seeds.
 */
import type { Track } from "../../types";

export const keyOf = (name: string): string => name.trim().toLowerCase();

/** The first credited artist of "A, B & C", "A feat. B", "A x B". */
export function leadArtist(credit: string): string {
  return credit.split(/\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|\bx\b|;|\/)\s*/i)[0]?.trim() ?? "";
}

const NOT_AN_ARTIST = new Set(["", "unknown artist", "various artists", "various", "unknown", "<unknown>", "youtube", "topic"]);
export const isArtistName = (name: string): boolean => !NOT_AN_ARTIST.has(keyOf(name)) && keyOf(name).length >= 2;

/** Songs that are not a song to put in a row: karaoke and jukebox uploads, hour-long mixes, clips, episodes. */
const NOT_A_SONG = /\b(karaoke|jukebox|non[\s-]?stop|full\s+album|reaction|tutorial|ringtone|status\s+video|lyrics\s+only\s+video|audiobook)\b/i;
export function usableSong(t: Track | undefined | null): t is Track {
  if (!t || !t.id || !t.title || t.episode) return false;
  if (t.id.startsWith("local:")) return false;
  if (t.duration > 0 && (t.duration < 60 || t.duration > 900)) return false;
  return !NOT_A_SONG.test(t.title);
}

/* ------------------------------------------------------------------ seeds */

export type SeedSource = "play" | "lately" | "search" | "playlist" | "like" | "spotify";

export interface Seed {
  key: string;
  name: string;
  /** the artist's YouTube Music page id, when known */
  id: string | null;
  /** how strongly this artist leads the rows: 0..2 */
  weight: number;
  /** where the weight came from, strongest first */
  from: SeedSource[];
}

export interface ProfileArtist {
  key: string;
  name: string;
  artistId: string | null;
  score: number;
  lately: number;
  skips: number;
}

export interface SearchedSongs {
  q: string;
  songs: Track[];
}

export interface SeedInput {
  /** the taste profile's artists, best first */
  artists: readonly ProfileArtist[];
  /** the latest searches with the songs each found, newest first */
  searches: readonly SearchedSongs[];
  /** the listener's own playlists (songs of each) */
  playlists: readonly (readonly Track[])[];
  liked: readonly Track[];
  /** artists of the Spotify library: key, name, song count */
  spotify: ReadonlyArray<{ key: string; name: string; n: number }>;
  /** artist keys the listener turns away from (skipped again and again, or marked "Not interested") */
  avoid: ReadonlySet<string>;
}

export interface SearchRead {
  /** the artist the search is about, when it is about one */
  artist: { name: string; id: string | null; share: number } | null;
  /** the first result's artist: the song the listener meant, whatever the words */
  topArtist: { name: string; id: string | null } | null;
  /** a search for a kind of music ("lofi", "sad songs"): diverse artists, many different songs */
  mood: boolean;
}

const normTitle = (title: string): string =>
  title
    .toLowerCase()
    .replace(/[(\[].*?[)\]]/g, " ")
    .replace(/\s[-–—|].*$/, " ")
    .replace(/[^\p{L}\p{N}]+/gu, " ")
    .trim();

/** What a search says about taste, from the songs it found. */
export function readSearch(songs: readonly Track[]): SearchRead {
  const head = songs.filter(usableSong).slice(0, 10);
  if (head.length === 0) return { artist: null, topArtist: null, mood: false };
  const counts = new Map<string, { name: string; id: string | null; w: number }>();
  let total = 0;
  head.forEach((t, i) => {
    const name = leadArtist(t.artist);
    if (!isArtistName(name)) return;
    const w = 1 / (1 + 0.25 * i);
    total += w;
    const k = keyOf(name);
    const cur = counts.get(k) ?? { name, id: null, w: 0 };
    cur.w += w;
    cur.id ||= t.artistId ?? null;
    counts.set(k, cur);
  });
  const best = [...counts.values()].sort((a, b) => b.w - a.w)[0];
  const share = best && total > 0 ? best.w / total : 0;
  const first = head.find((t) => isArtistName(leadArtist(t.artist)));
  const topArtist = first ? { name: leadArtist(first.artist), id: first.artistId ?? null } : null;
  // The same song many times over (covers, remixes) is a search for a song, not for a kind of music.
  const titles = new Map<string, number>();
  for (const t of head) titles.set(normTitle(t.title), (titles.get(normTitle(t.title)) ?? 0) + 1);
  const sameSong = Math.max(0, ...titles.values()) >= 4;
  const artist = best && share >= 0.34 ? { name: best.name, id: best.id, share } : null;
  return { artist, topArtist, mood: !artist && !sameSong && counts.size >= 6 };
}

const SEARCH_FADE = 0.85;
const MAX_WEIGHT = 2;
/** The least weight an artist needs to lead a row. */
export const MIN_SEED_WEIGHT = 0.12;

interface Acc {
  key: string;
  name: string;
  id: string | null;
  weight: number;
  parts: Array<[SeedSource, number]>;
}

/** The artists the rows follow, strongest first, with what each is followed for. */
export function collectSeeds(input: SeedInput): Seed[] {
  const acc = new Map<string, Acc>();
  const bump = (name: string, id: string | null, source: SeedSource, amount: number): void => {
    if (!isArtistName(name) || amount <= 0) return;
    const key = keyOf(name);
    const cur = acc.get(key) ?? { key, name: name.trim(), id: null, weight: 0, parts: [] };
    cur.weight += amount;
    cur.id ||= id;
    cur.parts.push([source, amount]);
    acc.set(key, cur);
  };

  // plays, finishes, likes, skips: the profile's own score, against the best one
  const topScore = Math.max(1e-6, ...input.artists.map((a) => a.score));
  for (const a of input.artists.slice(0, 24)) {
    if (a.score > 0) bump(a.name, a.artistId, "play", Math.min(1, a.score / topScore));
    if (a.lately > 0) bump(a.name, a.artistId, "lately", 0.45);
  }

  // searches, newest first
  input.searches.forEach((s, i) => {
    const read = readSearch(s.songs);
    const recency = Math.pow(SEARCH_FADE, i);
    if (read.artist) bump(read.artist.name, read.artist.id, "search", 1.1 * recency * Math.min(1, read.artist.share * 2));
    else if (read.topArtist && !read.mood) bump(read.topArtist.name, read.topArtist.id, "search", 0.55 * recency);
  });

  // what they gathered: playlists and likes, by how many songs of an artist
  const tally = (lists: readonly (readonly Track[])[]): Map<string, { name: string; id: string | null; n: number }> => {
    const out = new Map<string, { name: string; id: string | null; n: number }>();
    for (const list of lists) {
      for (const t of list) {
        if (t.episode) continue;
        const name = leadArtist(t.artist);
        if (!isArtistName(name)) continue;
        const k = keyOf(name);
        const cur = out.get(k) ?? { name, id: null, n: 0 };
        cur.n++;
        cur.id ||= t.artistId ?? null;
        out.set(k, cur);
      }
    }
    return out;
  };
  const scaled = (n: number, max: number, top: number): number => top * Math.pow(n / Math.max(1, max), 0.7);
  const inPlaylists = tally(input.playlists);
  const playlistSongs = [...inPlaylists.values()].reduce((s, v) => s + v.n, 0);
  const maxPl = Math.max(1, ...[...inPlaylists.values()].map((v) => v.n));
  for (const v of inPlaylists.values()) {
    // One song of an artist in a big playlist is noise; in a small one it is the whole taste.
    if (v.n >= 2 || playlistSongs < 15) bump(v.name, v.id, "playlist", scaled(v.n, maxPl, 0.65));
  }
  const inLikes = tally([input.liked]);
  const maxLk = Math.max(1, ...[...inLikes.values()].map((v) => v.n));
  for (const v of inLikes.values()) bump(v.name, v.id, "like", scaled(v.n, maxLk, 0.6));

  const maxSp = Math.max(1, ...input.spotify.map((v) => v.n));
  for (const v of input.spotify) if (v.n >= 2) bump(v.name, null, "spotify", scaled(v.n, maxSp, 0.7));

  const seeds: Seed[] = [];
  for (const a of acc.values()) {
    let weight = Math.min(MAX_WEIGHT, a.weight);
    if (input.avoid.has(a.key)) weight *= 0.15;
    if (weight < MIN_SEED_WEIGHT) continue;
    seeds.push({
      key: a.key,
      name: a.name,
      id: a.id,
      weight,
      from: [...a.parts].sort((x, y) => y[1] - x[1]).map(([s]) => s).filter((s, i, all) => all.indexOf(s) === i),
    });
  }
  // Ties go to the name, so the same listener always gets the same order.
  return seeds.sort((a, b) => b.weight - a.weight || (a.key < b.key ? -1 : 1));
}

/** The searches that are about a kind of music rather than an artist: each becomes a row of the songs it found. */
export function moodSearches(searches: readonly SearchedSongs[]): SearchedSongs[] {
  return searches.filter((s) => readSearch(s.songs).mood && s.songs.filter(usableSong).length >= 8);
}

/* ----------------------------------------------------------------- rows */

export interface Neighbour {
  id: string;
  name: string;
}

/**
 * Artists several of the listener's artists have in common as neighbours ("fans also like"), best first. An artist two
 * or three of their favourites share is a far stronger pick than one only one of them mentions, so the neighbours are
 * scored by who points at them (strongest seed, nearest rank) and not by order of discovery.
 */
export function consensusNeighbours(
  related: ReadonlyArray<{ seed: Seed; neighbours: readonly Neighbour[] }>,
  taste: ReadonlySet<string>,
  avoid: ReadonlySet<string>
): Array<Neighbour & { score: number; votes: number }> {
  const byKey = new Map<string, Neighbour & { score: number; votes: number }>();
  for (const { seed, neighbours } of related) {
    neighbours.forEach((n, rank) => {
      const k = keyOf(n.name);
      if (!isArtistName(n.name) || taste.has(k) || avoid.has(k)) return;
      const cur = byKey.get(k) ?? { ...n, score: 0, votes: 0 };
      cur.score += seed.weight / (1 + 0.18 * rank);
      cur.votes += 1;
      byKey.set(k, cur);
    });
  }
  // Pointed at by several artists counts for more than the sum: it is the listener's taste agreeing with itself.
  for (const v of byKey.values()) v.score *= 1 + 0.35 * (v.votes - 1);
  return [...byKey.values()].sort((a, b) => b.score - a.score || (a.name < b.name ? -1 : 1));
}

/**
 * One row of songs: the neighbours' songs taken in turn (so no single artist fills the front), the seed's own songs
 * the listener has not heard woven in after the first neighbour's, at most `perArtist` songs of one artist, nothing
 * already used elsewhere on the page.
 */
export function weaveRow(args: {
  lists: readonly (readonly Track[])[];
  own?: readonly Track[];
  size: number;
  perArtist: number;
  used: ReadonlySet<string>;
  /** songs that may not appear at all (played, liked, hidden) */
  blocked: ReadonlySet<string>;
  /** how many songs of each artist the page already holds */
  artistCount?: ReadonlyMap<string, number>;
  maxPerArtistOnPage?: number;
}): Track[] {
  const { lists, own = [], size, perArtist, used, blocked, artistCount, maxPerArtistOnPage = 4 } = args;
  const picked: Track[] = [];
  const inRow = new Map<string, number>();
  const ok = (t: Track | undefined): t is Track => {
    if (!usableSong(t) || used.has(t.id) || blocked.has(t.id) || picked.some((p) => p.id === t.id)) return false;
    const a = keyOf(leadArtist(t.artist));
    if ((inRow.get(a) ?? 0) >= perArtist) return false;
    if ((artistCount?.get(a) ?? 0) + (inRow.get(a) ?? 0) >= maxPerArtistOnPage) return false;
    return true;
  };
  const add = (t: Track | undefined): void => {
    if (picked.length >= size || !ok(t)) return;
    picked.push(t);
    const a = keyOf(leadArtist(t.artist));
    inRow.set(a, (inRow.get(a) ?? 0) + 1);
  };
  const longest = Math.max(0, ...lists.map((l) => l.length));
  for (let round = 0; round < longest + own.length && picked.length < size; round++) {
    lists.forEach((l, i) => {
      add(l[round]);
      if (i === 0 && round % 2 === 1) add(own[Math.floor(round / 2)]);
    });
    if (round > 20) break;
  }
  for (const t of own) add(t);
  return picked;
}
