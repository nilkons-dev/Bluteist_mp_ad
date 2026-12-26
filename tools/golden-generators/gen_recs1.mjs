// Golden for native/src/recs.rs (taste.ts, sides.ts, region.ts banglaTaste): the ORIGINAL TS bundled with esbuild.
// Usage: node gen_recs1.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_recs1_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/src/lib/recs/taste"; export * from "${APP}/src/lib/recs/sides"; export { banglaTaste } from "${APP}/src/lib/recs/region";`);
const stubs = {
  library: "export const useLibrary={getState:()=>globalThis.__lib};",
  recents: "export const useRecents={getState:()=>globalThis.__recents};",
  bridge: "export const requireBridge=()=>({});",
};
const out = path.join(dir, "_recs1_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error",
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /(stores\/(library|recents)|\/bridge)$/ }, (a) => ({ path: a.path.split("/").pop(), namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
  } }] });
const R = await import(pathToFileURL(out).href);

let rs = 777;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const ARTISTS = ["Arijit Singh", "  Pritam ", "Shreya Ghoshal", "UNKNOWN ARTIST", "Unknown artist", "", "Σίσυφος", "İstanbul", "Taylor Swift", "BTS", "আর্টিস্ট", "A & B", "X", "Ünal"];
const NOW = 1_800_000_000_000;
const DAY = 86_400_000;
const track = (i) => ({ id: "t" + (i % 9), title: "T" + i, artist: pick(ARTISTS), duration: pick([0, 20, 200, 300]), thumb: "u" + ri(3) });
const entry_ = () => { const t = track(ri(12)); return { track: t, at: NOW - ri(40 * DAY) - ri(1000), heard: ri(300), out: pick(["done", "part", "skip"]) }; };
const cases = [];
const add = (op, args, o) => cases.push({ op, args, out: o });
for (let c = 0; c < 60; c++) {
  const entries = Array.from({ length: ri(30) }, entry_);
  add("latelyByArtist", { entries, now: NOW }, [...R.latelyByArtist(entries, NOW)]);
  add("latelyByArtist", { entries, now: NOW, opts: { halfLifeMs: 7 * DAY } }, [...R.latelyByArtist(entries, NOW, 7 * DAY)]);
  add("heavyRotation", { entries, now: NOW }, R.heavyRotation(entries, NOW));
  add("heavyRotation", { entries, now: NOW, opts: { minListens: 1, max: 3, windowMs: 30 * DAY } }, R.heavyRotation(entries, NOW, { minListens: 1, max: 3, windowMs: 30 * DAY }));
  add("backToBack", { entries }, [...R.backToBack(entries)]);
  add("backToBack", { entries, opts: { gapMs: 5 * DAY } }, [...R.backToBack(entries, 5 * DAY)]);
}
for (let c = 0; c < 40; c++) {
  const tracks = Array.from({ length: ri(15) }, (_, i) => ({ id: "t" + i, title: "x", artist: "a", thumb: "", plays: ri(8), lastAt: NOW - ri(60 * DAY) }));
  const recent = { played: tracks.filter(() => rnd() < 0.2).map((t) => t.id), skipped: tracks.filter(() => rnd() < 0.2).map((t) => t.id) };
  add("dustOff", { tracks, recent, now: NOW }, R.dustOff(tracks, { played: new Set(recent.played), skipped: new Set(recent.skipped) }, NOW));
}
const LINES = ["Arijit Singh, Pritam & Shreya Ghoshal and more", "A and B", "X x Y", "A feat. B", "A ft B", "A Feat C", "Artist • 15M views", "1.2K subscribers", "Unknown artist", "  ", "Rock and Roll & more", "A, B, C & more ", "A & MORE", "Song • 3 songs", "a x b X c", "Ünal, İstanbul", "A and more", "BTS • 2.5M plays", "50 tracks", "A,B&C•D"];
for (const line of LINES) add("artistsInLine", { line }, R.artistsInLine(line));
for (let c = 0; c < 30; c++) {
  const items = Array.from({ length: ri(10) }, (_, i) => ({ id: "i" + i, subtitle: rnd() < 0.15 ? undefined : pick(LINES) }));
  const aff = {}; for (const a of ARTISTS.concat(["a", "b", "c", "x", "y", "pritam", "arijit singh"])) if (rnd() < 0.5) aff[a.trim().toLowerCase()] = Math.round(rnd() * 100) / 100;
  const affinity = new Map(Object.entries(aff));
  add("rankByTaste", { items, affinity: [...affinity] }, R.rankByTaste(items, affinity));
}
for (let c = 0; c < 60; c++) {
  const n = ri(9);
  const artists = Array.from({ length: n }, (_, i) => ({ key: "k" + i, artistId: rnd() < 0.2 ? null : "id" + i, score: Math.round(rnd() * 20) / 4 + (rnd() < 0.2 ? 1 : 0) }));
  const related = {}; artists.forEach((a) => { if (a.artistId && rnd() < 0.7) related[a.artistId] = artists.filter(() => rnd() < 0.25).map((b) => b.artistId).filter(Boolean); });
  const pairs = new Map(); for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) if (rnd() < 0.3) pairs.set(R.pairKey("k" + i, "k" + j), ri(5));
  const maxSides = rnd() < 0.8 ? undefined : 1 + ri(3);
  add("findSides", { artists, related, pairs: [...pairs], ...(maxSides ? { maxSides } : {}) }, R.findSides(artists, (id) => related[id], pairs, maxSides));
}
const W = ["Bangla songs", "bangladesh", "Rabindra  Sangeet", "nazrul geeti", "baul", "Bauls", "bengalis", "hello", "আমার", "BENGALI hits", "banglaX", "x bangla y", "RabindraSangeet"];
for (let c = 0; c < 60; c++) {
  const tr = () => ({ title: pick(["a", "b", "বাংলা", "Song"]), artist: pick(["x", "y", "আ"]), ...(rnd() < 0.3 ? { album: pick(["", "alb", "অ"]) } : {}) });
  const lib = { liked: Array.from({ length: ri(8) }, tr), history: Array.from({ length: rnd() < 0.1 ? 700 : ri(5) }, tr), playlists: Array.from({ length: ri(4) }, () => ({ name: pick(["mix", "chill", pick(W)]), tracks: Array.from({ length: ri(5) }, tr) })) };
  if (rnd() < 0.5) for (const k of ["liked", "history"]) lib[k] = lib[k].map((t) => ({ ...t, title: "plain", artist: "plain", album: undefined }));
  const searches = Array.from({ length: ri(3) }, () => pick(["rock", "pop", pick(W)]));
  globalThis.__lib = lib; globalThis.__recents = { searches };
  add("banglaTaste", { searches, playlists: lib.playlists, liked: lib.liked, history: lib.history }, R.banglaTaste());
}
fs.writeFileSync(OUT, JSON.stringify(cases));
fs.unlinkSync(entry); fs.unlinkSync(out);
console.log(cases.length, "cases");
