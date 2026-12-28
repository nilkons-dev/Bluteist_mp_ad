// Golden for native/src/sections.rs (src/lib/recs/sections.ts buildHomeSections): the ORIGINAL TS bundled with esbuild.
// Run with TZ=Asia/Dhaka (the cases pass tzOffsetMin 360). Usage: TZ=Asia/Dhaka node gen_sections.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_sec_entry.ts");
fs.writeFileSync(entry, `export { buildHomeSections } from "${APP}/src/lib/recs/sections";`);
const stubs = {
  library: "export const useLibrary={getState:()=>({})};",
  recents: "export const useRecents={getState:()=>({})};",
  bridge: "export const requireBridge=()=>({});",
};
const out = path.join(dir, "_sec_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error",
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /(stores\/(library|recents)|\/bridge)$/ }, (a) => ({ path: a.path.split("/").pop(), namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
  } }] });
const { buildHomeSections } = await import(pathToFileURL(out).href);

let rs = 31337;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const NOW = 1_800_000_000_000 + 12 * 3_600_000; const DAY = 86_400_000;
const NAMES = ["Arijit Singh", "Pritam", "Shreya Ghoshal", "Taylor Swift", "BTS", "Coldplay", "Ed Sheeran", "Dua Lipa", "The Weeknd", "Atif Aslam", "Kaavish", "Drake"];
const keyOf = (n) => n.trim().toLowerCase();
const trackOf = (artist) => ({ id: "t" + ri(500), title: "Song " + ri(500), artist, duration: 200, thumb: pick(["", "th" + ri(9), "th" + ri(9)]) });
const bundleOf = (i) => {
  const name = NAMES[i % NAMES.length]; const id = "UC" + i;
  return { artistId: id, name, thumb: pick([null, "bt" + i]), fetchedAt: NOW,
    topSongs: Array.from({ length: ri(45) }, () => trackOf(pick([name, name, NAMES[ri(NAMES.length)]]))),
    albums: Array.from({ length: ri(7) }, (_, k) => ({ id: "al" + ri(30), title: "Alb" + k, artist: pick([name, "2026", "Single • 2025", "Album • " + name, "2025 • EP", name + " • 2024"]), thumb: "a", ...(rnd() < 0.2 ? { year: pick(["2025", "2026", "2019"]) } : {}), ...(rnd() < 0.2 ? { releaseType: "Album" } : {}) })),
    related: Array.from({ length: ri(6) }, () => { const j = ri(10); return { id: "UC" + j, name: NAMES[j % NAMES.length], thumb: "r" + j }; }),
    ...(rnd() < 0.5 ? { playlists: Array.from({ length: ri(5) }, () => ({ id: pick(["RDCLAK5uy_" + ri(9), "PL" + ri(9)]), title: "P", subtitle: pick(NAMES), thumb: "pt" })) } : {}) };
};
const shelves = () => Array.from({ length: ri(9) }, (_, i) => {
  const kind = pick(["track", "track", "playlist", "artist", "mixed"]);
  const items = Array.from({ length: ri(10) }, () => {
    const k = kind === "mixed" ? pick(["track", "playlist"]) : kind;
    if (k === "track") return { kind: "track", track: trackOf(pick(NAMES)) };
    if (k === "playlist") return { kind: "playlist", playlist: { id: pick(["RDCLAK5uy_" + ri(20), "PL" + ri(20)]), title: "Pl", subtitle: pick(NAMES) + " • " + pick(NAMES), thumb: "pt" } };
    return { kind: "artist", artist: { id: "UC" + ri(10), name: pick(NAMES), thumb: "x" } };
  });
  return { title: "Shelf " + i, items };
});
const cases = [];
for (let c = 0; c < 30; c++) {
  const level = pick(["cold", "light", "warmed", "strong"]);
  const nArt = pick([0, 1, 2, 4, 8, 12]);
  const ids = Array.from({ length: 10 }, (_, i) => i);
  const bundlesArr = ids.filter(() => rnd() < 0.8).map((i) => bundleOf(i));
  const artists = Array.from({ length: nArt }, (_, i) => { const name = NAMES[i % NAMES.length]; return { key: keyOf(name), name, artistId: rnd() < 0.85 ? "UC" + (i % 10) : null, thumb: pick([null, "at" + i]), msMonth: 1, playsMonth: 1, msAll: 1, playsAll: 1, lastPlayedAt: NOW - ri(10 * DAY), likedTracks: 0, skips: 0, searchHits: pick([0, 0, 1, 2]), lately: pick([0, 0, 1.5, -1]), score: pick([ri(100), ri(100) / 3, 0, -4]) }; })
    .sort((a, b) => b.score - a.score);
  const lately = artists.filter((a) => a.lately > 0).sort((a, b) => b.lately - a.lately);
  const histTracks = Array.from({ length: ri(25) }, () => trackOf(pick(NAMES)));
  const liked = Array.from({ length: ri(15) }, () => trackOf(pick(NAMES)));
  const profile = {
    signature: "s", generatedAt: NOW, daySeed: Math.floor(NOW / DAY) * 2654435761, totalPlays: 10, maturity: level, artists, lately,
    heavyRotation: Array.from({ length: pick([0, 3, 6, 12]) }, () => ({ track: trackOf(pick(NAMES)), listens: pick([1, 2, 5, 9]), score: 3 })),
    dustOff: Array.from({ length: pick([0, 3, 6, 9]) }, () => ({ track: trackOf(pick(NAMES)), plays: 4, lastAt: NOW - (30 + ri(300)) * DAY })),
    pairs: new Map(artists.slice(0, 5).flatMap((a, i) => artists.slice(i + 1, 5).map((b) => [[a.key, b.key].sort().join("|"), ri(5)]))),
    playedTrackIds: new Set([...histTracks, ...liked].map((t) => t.id).concat(Array.from({ length: ri(20) }, () => "t" + ri(500)))),
    hours: Array(24).fill(0), hourEnergy: rnd(), topTracks: [], recentlyPlayed: histTracks, liked, searches: [],
  };
  const bundles = new Map(bundlesArr.map((b) => [b.artistId, b]));
  const market = rnd() < 0.7 ? shelves() : null;
  const ytShelves = rnd() < 0.5 ? (market ?? shelves()) : null;
  const queries = Array.from({ length: ri(4) }, (_, i) => ({ q: "q" + i, songs: Array.from({ length: ri(30) }, () => trackOf(pick(NAMES))) }));
  const taps = rnd() < 0.5 ? { "songs-for-you": ri(8), stations: ri(5), "more-like": ri(6), "albums-for-you": ri(3) } : {};
  const hidden = Array.from({ length: ri(8) }, () => "t" + ri(500));
  const variant = pick([0, 0, 1, 3]);
  const now = NOW + ri(30) * 3_600_000;
  const res = buildHomeSections({ profile, bundles, ytShelves, market, taps, hidden: new Set(hidden), queries, variant, now });
  const pj = { ...profile, playedTrackIds: [...profile.playedTrackIds], pairs: [...profile.pairs] };
  cases.push({ op: "buildHomeSections", args: { profile: pj, bundles: [...bundles].map(([id, b]) => [id, b]), ytShelves, market, taps, hidden, queries, variant, now, tzOffsetMin: 360 }, out: JSON.parse(JSON.stringify(res)) });
}
fs.writeFileSync(OUT, JSON.stringify(cases));
for (const f of [entry, out]) fs.rmSync(f, { force: true });
console.log(cases.length, "cases");
