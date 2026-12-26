// Golden for native/src/profile.rs (src/lib/recs/profile.ts computeTasteProfile): the ORIGINAL TS bundled with esbuild.
// Usage: node gen_profile.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_profile_entry.ts");
fs.writeFileSync(entry, `export { computeTasteProfile } from "${APP}/src/lib/recs/profile";`);
const stubs = {
  react: "export const useEffect=()=>{},useMemo=()=>{},useRef=()=>{},useState=()=>{};",
  artistMeta: "export const peekArtistMeta=(n)=>globalThis.__meta[n.trim().toLowerCase()]??null;",
  empty: "export const useHomeEngagement=()=>{},useJournal=()=>{},useLibrary=()=>{},useListening=()=>{},usePlayer=()=>{},useRecents=()=>{},useUI=()=>{};",
};
const out = path.join(dir, "_profile_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error",
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /^react$/ }, () => ({ path: "react", namespace: "stub" }));
    b.onResolve({ filter: /stores\/artistMeta$/ }, () => ({ path: "artistMeta", namespace: "stub" }));
    b.onResolve({ filter: /stores\/(homeEngagement|journal|library|listening|player|recents|ui)$/ }, () => ({ path: "empty", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
  } }] });
const { computeTasteProfile } = await import(pathToFileURL(out).href);

const RealDate = Date;
globalThis.Date = class extends RealDate { getHours() { return globalThis.__hour; } };

let rs = 4242;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const ARTISTS = ["Arijit Singh", "  Pritam ", "Shreya Ghoshal", "UNKNOWN ARTIST", "Unknown artist", "", "Σίσυφος", "İstanbul", "Taylor Swift", "BTS", "আর্টিস্ট", "A & B", "X", "Ünal", "arijit", "swift", "Pritam"];
const NOW = 1_800_000_000_000;
const DAY = 86_400_000;
const track = () => { const t = { id: "t" + ri(25), title: "T" + ri(9), artist: pick(ARTISTS), duration: pick([0, 20, 200, 300]), thumb: "u" + ri(3) };
  if (rnd() < 0.5) t.artistId = pick(["UC1", "UC2", "", "UC3"]); if (rnd() < 0.4) t.artistImage = pick(["i1", "", "i2"]); if (rnd() < 0.1) t.episode = true; return t; };
const statTrack = (i) => ({ id: "t" + ri(25), title: "S" + i, artist: pick(ARTISTS), thumb: "s" + ri(3), plays: ri(9), lastAt: NOW - ri(60 * DAY) });
const summary = (period) => ({
  plays: ri(300), totalMs: 1, tracks: Array.from({ length: ri(14) }, (_, i) => statTrack(i)),
  artists: Array.from({ length: ri(8) }, () => ({ name: pick(ARTISTS), ms: ri(5_000_000), plays: ri(60) })),
  hours: rnd() < 0.85 ? Array.from({ length: 24 }, () => ri(100)) : [1, 2], period,
});
const cases = [];
for (let c = 0; c < 150; c++) {
  const sparse = rnd() < 0.25;
  const all = sparse ? { plays: 0, tracks: [], artists: [], hours: [], period: "all" } : summary("all");
  const month = sparse ? { plays: 0, tracks: [], artists: [], hours: [], period: "month" } : summary("month");
  const history = Array.from({ length: ri(sparse ? 6 : 25) }, track).filter((t) => !t.episode);
  const liked = Array.from({ length: ri(sparse ? 6 : 15) }, track).filter((t) => !t.episode);
  const playlists = Array.from({ length: ri(3) }, (_, i) => ({ id: "p" + i, name: "P", tracks: Array.from({ length: ri(6) }, track) }));
  const searches = Array.from({ length: ri(5) }, () => pick(["arijit", "pritam", "", " ", "lofi", "swift song", "x", "UNKNOWN"]));
  const skips = {}; for (const a of ARTISTS) if (rnd() < 0.3) skips[a.trim().toLowerCase()] = { count: 1 + ri(5), updatedAt: NOW - ri(90 * DAY) };
  const followed = Array.from({ length: ri(4) }, () => { const f = { id: pick(["UCf1", "UCf2", ""]), name: pick(ARTISTS) }; if (rnd() < 0.5) f.thumb = "ft"; return f; });
  const journal = Array.from({ length: ri(sparse ? 5 : 40) }, () => ({ track: track(), at: NOW - ri(40 * DAY) - ri(1000), heard: ri(300), out: pick(["done", "part", "skip"]) })).sort((a, b) => a.at - b.at);
  const hiddenArtists = {}; for (const a of ARTISTS) if (rnd() < 0.2) hiddenArtists[a.trim().toLowerCase()] = { n: 1 + ri(3), at: NOW - ri(60 * DAY) };
  const meta = {}; for (const a of ARTISTS) if (rnd() < 0.4) meta[a.trim().toLowerCase()] = { id: "M" + ri(5), thumb: rnd() < 0.5 ? "mt" : null };
  const hour = ri(24);
  globalThis.__meta = meta; globalThis.__hour = hour;
  const now = NOW + ri(3 * DAY);
  const r = computeTasteProfile({ all, month, history, liked, playlists, searches, skips, now, followed, journal, hiddenArtists });
  const { topTracks, recentlyPlayed, liked: _l, searches: _s, ...rest } = r;
  rest.playedTrackIds = [...rest.playedTrackIds]; rest.pairs = [...rest.pairs];
  cases.push({ op: "tasteProfile", args: { all, month, history, liked, playlists, searches, skips, now, followed, journal, hiddenArtists, artistMeta: meta, hour }, out: JSON.parse(JSON.stringify(rest)) });
}
fs.writeFileSync(OUT, JSON.stringify(cases));
for (const f of [entry, out]) fs.rmSync(f, { force: true });
console.log(cases.length, "cases");
