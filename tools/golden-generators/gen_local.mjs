// Golden generator for native/src/local.rs: runs the ORIGINAL electron/local-library.ts (seedLibraryFromIndex,
// addLibraryFolders) with electron/persist stubbed. Usage: node gen_local.mjs <path to original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";
const [APP, OUT] = [process.argv[2], process.argv[3]];
const outfile = path.resolve("local_g.mjs");
await build({
  entryPoints: [path.join(APP, "electron/local-library.ts")], bundle: true, format: "esm", platform: "node", outfile, logLevel: "error",
  external: ["music-metadata"],
  plugins: [{ name: "stubs", setup(b) {
    b.onResolve({ filter: /^electron$/ }, () => ({ path: "electron", namespace: "stub" }));
    b.onResolve({ filter: /^\.\/persist$/ }, () => ({ path: "persist", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({
      contents: a.path === "electron" ? `export const app = { getPath: () => "/tmp/gl-userdata" };`
        : `export const store = {}; export const readData = (n) => (n in store ? JSON.parse(JSON.stringify(store[n])) : null); export const writeData = async (n, v) => { store[n] = JSON.parse(JSON.stringify(v)); };`,
      loader: "js" }));
  } }],
});
const L = await import(pathToFileURL(outfile).href);
const persist = await import(pathToFileURL(outfile).href); // same bundle; store reached through readLocalLibrary
let seed = 12345;
const rnd = (n) => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed % n; };
const pick = (a) => a[rnd(a.length)];

const BASE = "/tmp/glx";
fs.rmSync(BASE, { recursive: true, force: true });
const dirs = ["music", "music/rock", "music/rock/sub", "music/pop", "music/Recordings", "music/Voice Recorder", "music/Podcasts/x", "music/Whatsapp Voice Notes", "other", "other/Ünï ☃", "nested/deep/er"];
for (const d of dirs) fs.mkdirSync(path.join(BASE, d), { recursive: true });

const names = ["Artist - Title.mp3", "under_score_name.flac", "voice memo 1.m4a", "my memo song.mp3", "note.opus", "x - .mp3", "- x.mp3", ".hidden.mp3", "a.wma", "b.aiff", "c.txt", "d.MP3", "e.M4A",
  "Ünï - ☃ song.ogg", "A – B – C.ogg", "A - B - C.wav", "a  -  b.webm", "clip one.mp3", "my clip song.mp3", "record_1.aac", "Call_x.mp3", "audio_1.mp3", "noext", "dots.in.name.mp3", "trailing.", "a\\b.mp3", "line\nbreak - x.mp3", "x\u2028y - z.mp3",
  " lead - trail .mp3", "Band - Song (feat. X).oga", "\u00a0nb - sp.mp3", "AUDIO_UPPER.mp3", "x.aifc", "y.AIF"];
const subdirs = ["", "", "rock/", "rock/sub/", "pop/", "Recordings/", "Voice Recorder/", "Podcasts/x/", "Whatsapp Voice Notes/", "pop/../rock/", "./", "rock//"];
const tags = ["", "<unknown>", " Spaced ", "T".repeat(300), null, 5, "Real Title", "  <unknown> ", "Ünï ☃", "x".repeat(200), "y".repeat(201)];
const durs = [0, 1, 29999, 30000, 30499, 30500, 30501, 45000.5, 180000, 3600000, null, "180000", -5, 1e12, 29999.5];
const sizes = [0, 12345, 1.5, null, "9", 4e9];
const mods = [0, 1700000000, 1700000000.9, null, "5", 1.5];
const prefixes = [BASE + "/music/", BASE + "/music/", BASE + "/other/", BASE + "/other/Ünï ☃/", BASE + "/nested/deep/er/", BASE + "/elsewhere/", BASE + "/music2/", "relative/", ""];

function rows(n) {
  const out = [];
  for (let i = 0; i < n; i++) {
    const p = pick(prefixes) + (pick(prefixes) === "" ? "" : "") ;
    const base = pick(prefixes);
    const sd = base.endsWith("/music/") || base.endsWith("/other/") ? pick(subdirs) : "";
    const full = base + sd + pick(names);
    const r = [full, pick(tags), pick(tags), pick(tags), pick(durs), pick(sizes), pick(mods)];
    const k = rnd(40);
    if (k === 0) out.push(null); else if (k === 1) out.push("str"); else if (k === 2) out.push([full]); else if (k === 3) out.push([5, "t"]);
    else if (k === 4 && out.length) out.push(out[out.length - 1]); else out.push(r);
  }
  return out;
}

const cases = [];
const rawRootSets = [
  [BASE + "/music"],
  [BASE + "/music", BASE + "/music/rock"],
  [BASE + "/music/", BASE + "/other/", BASE + "/nested/deep/er", BASE + "/missing"],
  [BASE + "/other/Ünï ☃", BASE + "/other", BASE + "/music/rock/sub"],
  [BASE],
];
for (let c = 0; c < 60; c++) {
  const rawRoots = rawRootSets[c % rawRootSets.length];
  const filter = c % 2 === 0;
  const norm = [];
  for (const r of rawRoots) { const n = path.resolve(r.trim()).replace(/[\\/]+$/, "") || "/"; try { if (fs.statSync(n).isDirectory() && !norm.includes(n)) norm.push(n); } catch {} }
  // fresh store
  const first = rows(120), second = rows(120);
  const results = [];
  let have = [];
  for (const batch of [first, second]) {
    const before = L.readLocalLibrary();
    const res = await L.seedLibraryFromIndex(batch, rawRoots, filter);
    const after = L.readLocalLibrary();
    const fresh = after.tracks.slice(before.tracks.length);
    const newFolders = after.folders.slice(before.folders.length).map((f) => f.path);
    results.push({ rows: batch, have: [...have], added: res.added, fresh, newFolders });
    have = after.tracks.map((t) => t.path);
  }
  cases.push({ kind: "seed", filter, rawRoots, roots: norm, batches: results });
  // reset store between cases by bumping nothing: use a distinct approach — clear tracks/folders via set
  await L.setLibraryFolders([]);
}
// normalize via addLibraryFolders
const norms = [];
const raws = ["/tmp/glx/music", "/tmp/glx/music/", "/tmp/glx//music/./rock/..", "  /tmp/glx/other  ", "/tmp/glx/missing", "/tmp/glx/other/Ünï ☃/", "/", "/tmp/glx/music\\", "/tmp/glx/music//\\/", "", "   ", "/tmp/glx/../glx/nested/deep/er", "/a/b/../../..", "/tmp/./glx"];
for (const r of raws) {
  await L.setLibraryFolders([]);
  const res = await L.addLibraryFolders([r]);
  const n = res.added[0]?.path ?? res.skipped[0] ?? null;
  norms.push({ raw: r, norm: n });
  await L.setLibraryFolders([]);
}
fs.writeFileSync(OUT, JSON.stringify({ base: BASE, cases, norms }));
console.log("cases", cases.length, "tracks", cases.reduce((a, c) => a + c.batches.reduce((x, b) => x + b.fresh.length, 0), 0), "norms", norms.length);
