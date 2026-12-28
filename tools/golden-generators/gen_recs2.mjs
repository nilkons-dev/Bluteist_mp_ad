// Golden for native/src/mayseeds.rs (src/lib/recs/mayLikeSeeds.ts + the pure parts of starter.ts): the ORIGINAL TS bundled with esbuild.
// Usage: node gen_recs2.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_recs2_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/src/lib/recs/mayLikeSeeds"; export { seedsFor, assemble } from "${APP}/src/lib/recs/starter";`);
const stubs = {
  react: "export const useEffect=()=>{},useState=()=>{};",
  bridge: "export const requireBridge=()=>({});",
  gate: "export const afterIntro=()=>Promise.resolve();",
  region: "export const syncDiscoveryRegion=()=>Promise.resolve();",
};
const out = path.join(dir, "_recs2_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error",
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /^react$/ }, () => ({ path: "react", namespace: "stub" }));
    b.onResolve({ filter: /\/bridge$/ }, () => ({ path: "bridge", namespace: "stub" }));
    b.onResolve({ filter: /\/introGate$/ }, () => ({ path: "gate", namespace: "stub" }));
    b.onResolve({ filter: /^\.\/region$/ }, () => ({ path: "region", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
    b.onLoad({ filter: /recs\/starter\.ts$/ }, (a) => ({ contents: fs.readFileSync(a.path, "utf8") + "\nexport { assemble };", loader: "ts" }));
  } }] });
const R = await import(pathToFileURL(out).href);

let rs = 99;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const NAMES = ["Arijit Singh", "Pritam", "Shreya Ghoshal", "Unknown Artist", "Various Artists", "", " ", "X", "AB", "Σίσυφος", "İstanbul", "Taylor Swift", "BTS", "আর্টিস্ট", "Kaavish", "Atif Aslam", "Topic", "YouTube", "Ünal", "Coldplay", "Ed Sheeran", "Dua Lipa", "The Weeknd"];
const CREDITS = [...NAMES, "Arijit Singh, Pritam", "A & B", "A feat. B", "A ft B", "A Feat C", "a x b", "AxB", "X Japan", "a; b", "a/b", "  Pritam  & Co", "Max Ft. Joe", "Foxy", "Dex", "a FEAT b", "feature x", "Ed Sheeran x Dua"];
const TITLES = ["Song A", "Song A (Remix)", "Song A - Live", "Song A | Cover", "Karaoke Version", "Non-Stop Hits", "non stop party", "Full Album", "Reaction to X", "Tutorial", "Ringtone", "status video", "Lyrics Only Video", "audiobook ch1", "Jukebox 2020", "Tum Hi Ho", "Kal Ho Naa Ho [Official]", "Ünal – Song", "Hello", "Shape of You", "Blinding Lights", "Cold Plays", "Reactions", ""];
const track = () => { const t = { id: pick(["", "local:1", "v" + ri(60), "v" + ri(60), "v" + ri(60)]), title: pick(TITLES), artist: pick(CREDITS), duration: pick([0, 20, 59, 60, 200, 300, 900, 901, 1200]) };
  if (rnd() < 0.5) t.artistId = pick(["UC1", "UC2", "", "UC3", "UC4"]); if (rnd() < 0.05) t.episode = true; if (rnd() < 0.3) t.thumb = "u"; return t; };
const songs = (n) => Array.from({ length: n }, track);
const mood = (n) => Array.from({ length: n }, (_, i) => ({ id: "m" + ri(1e6), title: "Mood " + ri(1000), artist: "Artist " + ri(20), duration: 200 }));
const same = (n) => Array.from({ length: n }, (_, i) => ({ id: "s" + ri(1e6), title: pick(["Same Song", "Same Song (Remix)", "Same Song - Cover"]), artist: "Artist " + ri(8), duration: 200 }));
const oneArtist = (n, a) => Array.from({ length: n }, (_, i) => ({ id: "o" + ri(1e6), title: "T" + ri(1000), artist: rnd() < 0.7 ? a : "Other " + ri(9), duration: 200, artistId: "UCo" }));
const searchSongs = () => pick([() => songs(ri(14)), () => mood(ri(14)), () => same(ri(12)), () => oneArtist(ri(14), pick(NAMES.slice(0, 12)))])();
const keyOf = (n) => n.trim().toLowerCase();
const cases = [];
const add = (op, args, o) => cases.push({ op, args, out: JSON.parse(JSON.stringify(o)) });

for (const c of CREDITS) add("leadArtist", { credit: c }, R.leadArtist(c));
for (let i = 0; i < 300; i++) { const t = track(); add("usableSong", { track: t }, R.usableSong(t)); }
for (let c = 0; c < 120; c++) { const sg = searchSongs(); add("readSearch", { songs: sg }, R.readSearch(sg)); }
for (let c = 0; c < 80; c++) {
  const artists = Array.from({ length: ri(30) }, () => { const nm = pick(NAMES); return { key: keyOf(nm), name: nm, artistId: pick([null, "UC1", "UC2", ""]), score: pick([0, -3, ri(100), ri(100) / 7]), lately: pick([0, 0, -1, 0.5, 2]), skips: ri(3) }; });
  const searches = Array.from({ length: ri(5) }, () => ({ q: "q", songs: searchSongs() }));
  const playlists = Array.from({ length: ri(4) }, () => songs(ri(20)));
  const liked = songs(ri(25));
  const spotify = Array.from({ length: ri(6) }, () => { const nm = pick(NAMES); return { key: keyOf(nm), name: nm, n: ri(12) }; });
  const avoid = NAMES.filter(() => rnd() < 0.2).map(keyOf);
  const input = { artists, searches, playlists, liked, spotify, avoid: new Set(avoid) };
  add("collectSeeds", { artists, searches, playlists, liked, spotify, avoid }, R.collectSeeds(input));
  add("moodSearches", { searches }, R.moodSearches(searches).map((s) => searches.indexOf(s)));
}
for (let c = 0; c < 80; c++) {
  const mk = () => { const nm = pick(NAMES); return { key: keyOf(nm), name: nm, id: pick([null, "UC1"]), weight: pick([0.2, 0.5, 1, 1.7, 2]), from: ["play"] }; };
  const related = Array.from({ length: 1 + ri(5) }, () => ({ seed: mk(), neighbours: Array.from({ length: ri(12) }, () => ({ id: "N" + ri(20), name: pick(NAMES.concat(["Neighbour " + ri(8), "neighbour 3"])) })) }));
  const taste = NAMES.filter(() => rnd() < 0.2).map(keyOf); const avoid = NAMES.filter(() => rnd() < 0.15).map(keyOf);
  add("consensusNeighbours", { related, taste, avoid }, R.consensusNeighbours(related, new Set(taste), new Set(avoid)));
}
for (let c = 0; c < 150; c++) {
  const lists = Array.from({ length: ri(5) }, () => songs(ri(16)));
  const own = songs(ri(12));
  const all = lists.flat().concat(own);
  const used = all.filter(() => rnd() < 0.1).map((t) => t.id); const blocked = all.filter(() => rnd() < 0.1).map((t) => t.id);
  const artistCount = {}; for (const n of NAMES) if (rnd() < 0.3) artistCount[keyOf(n)] = ri(5);
  const size = 1 + ri(14); const perArtist = 1 + ri(3);
  const full = rnd() < 0.5;
  const args = { lists, size, perArtist, used, blocked };
  if (rnd() < 0.7) args.own = own; if (full) { args.artistCount = artistCount; if (rnd() < 0.5) args.maxPerArtistOnPage = 1 + ri(5); }
  const ra = { ...args, used: new Set(used), blocked: new Set(blocked) }; if (args.artistCount) ra.artistCount = new Map(Object.entries(artistCount));
  add("weaveRow", args, R.weaveRow(ra));
}
for (const country of ["IN", "PK", "US", "BD", "", "in"]) add("starterSeeds", { country }, R.seedsFor(country));
const sres = () => ({ songs: songs(ri(40)).map((t) => ({ ...t, id: t.id || "z" + ri(99) })), albums: Array.from({ length: ri(10) }, () => ({ id: pick(["", "al" + ri(14)]), title: "A" })), artists: Array.from({ length: ri(10) }, () => ({ id: pick(["", "ar" + ri(14)]), name: "N" })), playlists: Array.from({ length: ri(10) }, () => ({ id: pick(["", "pl" + ri(14)]), title: "P" })) });
for (let c = 0; c < 15; c++) {
  const seeds = R.seedsFor(pick(["IN", "PK", "US"]));
  const results = seeds.map(() => (rnd() < 0.15 ? null : sres()));
  if (rnd() < 0.3) results.forEach((r) => { if (r) r.songs = Array.from({ length: 22 }, (_, i) => ({ id: "big" + ri(300), title: "T" + i, artist: "A" + ri(6), duration: 200 })); });
  add("starterAssemble", { seeds, results }, R.assemble(seeds, results));
}
fs.writeFileSync(OUT, JSON.stringify(cases));
for (const f of [entry, out]) fs.rmSync(f, { force: true });
console.log(cases.length, "cases");
