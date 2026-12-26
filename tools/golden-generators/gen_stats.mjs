// Golden for native/src/stats.rs (electron/stats.ts): the ORIGINAL bundled with esbuild, electron/persist stubbed.
// Usage: TZ=<zone> node gen_stats.mjs <original app dir> <out.json>
// "now" is pinned and kept on day <= 28 (the original's setMonth overflows on 29-31; the port steps whole months).
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_stats_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/electron/stats"; export { creditNames } from "${APP}/src/lib/replayFormat";`);
const stubs = {
  electron: "export const app={getPath:()=>'/nonexistent'};",
  persist: "export const readData=()=>null,writeData=async()=>{},writeDataSync=()=>{};",
};
const out = path.join(dir, "_stats_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error", external: ["fs", "path"],
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /^electron$/ }, () => ({ path: "electron", namespace: "stub" }));
    b.onResolve({ filter: /\/persist$/ }, () => ({ path: "persist", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
  } }] });
const S = await import(pathToFileURL(out).href);

const RealDate = Date;
let NOW = Date.UTC(2026, 11, 15, 10, 30);
globalThis.Date = class extends RealDate { constructor(...a) { if (a.length === 0) super(NOW); else super(...a); } static now() { return NOW; } };
const tzAt = (ms) => -new RealDate(ms).getTimezoneOffset();

let rs = 777;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const DAY = 86_400_000;
const ARTISTS = ["Arijit Singh", "Pritam", "Shreya Ghoshal", "Unknown artist", "UNKNOWN ARTIST", "", "A & B", "Luis Fonsi feat. Daddy Yankee", "X ft. Y", "Mumford & Sons", "Taylor Swift, BTS", "Ünal", "Σίσυφος", "Dua featuring Elton", "benefit", "Eminem feat.", "A  ,  B"];
const ALBUMS = [undefined, undefined, "Aashiqui 2", "ALBUM", "Folklore", "", "Ünal Album"];
const mkTrack = (i) => { const t = { id: "t" + i, title: "Title " + ri(5), artist: pick(ARTISTS), thumb: pick(["", "u1", "u2", undefined]), duration: pick([0, 20, 90, 200, 300, 900]) };
  const al = pick(ALBUMS); if (al !== undefined) t.album = al; if (rnd() < 0.4) t.artistImage = pick(["", "i1", "i2"]); return t; };
const POOL = Array.from({ length: 30 }, (_, i) => mkTrack(i));
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];

function atRandom() { return NOW - ri(40 * 31) * DAY - ri(DAY); }

for (let c = 0; c < 60; c++) {
  S.resetStats(); S.initStats();
  const initial = [];
  if (rnd() < 0.7) { // seed from a prior run's export, plus junk
    S.importAll([]); const warm = ri(30);
    for (let i = 0; i < warm; i++) S.recordListening(pick(POOL), pick([5000, 40_000, 200_000, 700_000]), new Date(atRandom()));
    initial.push(...clean(S.exportAll()));
    if (rnd() < 0.4) initial.push({ month: "bad" }, null, 5, { month: "2026-13x" });
    if (rnd() < 0.3 && initial.length) initial[0].hours = [1, 2];
    if (rnd() < 0.3 && initial.length) { initial[0].days = { "2026-01-02": 5, "x": 1, "2026-01-03": "z", "2026-01-04": -5 }; initial[0].tracks.zz = { name: "Only name", ms: 10, artist: 7, thumb: 5 }; initial[0].tracks.yy = { title: 1, ms: 3 }; initial[0].artists.qq = "str"; }
  }
  S.resetStats(); S.initStats(); S.importAll(clean(initial));
  const events = [];
  const n = ri(80);
  let at = NOW - ri(35 * 31) * DAY;
  for (let i = 0; i < n; i++) {
    if (rnd() < 0.3) at += ri(3) * DAY + ri(DAY / 2); else at += ri(40_000);
    if (at > NOW) at = NOW - ri(1000);
    const tr = pick(POOL);
    if (rnd() < 0.25) { S.noteTrackStart(tr.id); events.push({ start: tr.id }); }
    const ms = pick([-5, 0, 1000, 12_000, 29_999, 30_000, 45_000, 100_000, 130_000, 250_000, 600_000]);
    events.push({ track: tr, ms, at, tz: tzAt(at) });
    S.recordListening(tr, ms, new Date(at));
  }
  const final = clean(S.exportAll());
  const sums = {};
  for (const p of ["month", "lastMonth", "year", "all", "weird"]) sums[p] = clean(S.summary(p));
  cases.push({ op: "seq", args: { initial: clean(initial), events, now: NOW, tz: tzAt(NOW) }, out: { final, sums } });
}

// Retention caps: many tracks with tied ms in one bucket.
{
  S.resetStats(); S.initStats(); S.importAll([]);
  const at = NOW - DAY;
  const events = [];
  for (let i = 0; i < 700; i++) { const t = { id: "m" + i, title: "T" + i, artist: "Art" + (i % 450), duration: 200, album: "Al" + (i % 430) }; const ms = 1000 * (1 + (i % 7)); events.push({ track: t, ms, at: at + i, tz: tzAt(at) }); S.recordListening(t, ms, new Date(at + i)); }
  cases.push({ op: "seq", args: { initial: [], events, now: NOW, tz: tzAt(NOW) }, out: { final: clean(S.exportAll()), sums: { all: clean(S.summary("all")), month: clean(S.summary("month")) } } });
}

// Retention horizon: importAll drops months older than 36.
{
  const months = []; for (let i = 0; i < 44; i++) { const d = new RealDate(NOW); d.setMonth(d.getMonth() - i); months.push(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`); }
  const initial = months.map((m) => ({ month: m, tracks: { a: { title: "A", artist: "X", ms: 1000, plays: 1, lastAt: 5 } }, artists: {}, albums: {}, hours: new Array(24).fill(1), days: {} }));
  S.resetStats(); S.initStats(); S.importAll(clean(initial));
  cases.push({ op: "seq", args: { initial, events: [], now: NOW, tz: tzAt(NOW) }, out: { final: clean(S.exportAll()), sums: { year: clean(S.summary("year")), all: clean(S.summary("all")) } } });
}

// fitForSync with several budgets.
for (const budget of [200, 1500, 6 * 1024 * 1024]) {
  const buckets = Array.from({ length: 6 }, (_, i) => ({ month: `2026-0${i + 1}`, tracks: { a: { title: "Aé", artist: "X", ms: 1000 * i, plays: 1, lastAt: 5 } }, artists: {}, albums: {}, hours: new Array(24).fill(i), days: {} }));
  const payload = { state: { buckets }, version: 1, extra: 1 };
  // the original has a fixed budget: reproduce its loop with this one
  let o = buckets; while (o.length > 0 && Buffer.byteLength(JSON.stringify({ state: { buckets: o }, version: 1 })) > budget) o = o.slice(1);
  const want = o === buckets ? payload : { ...payload, state: { buckets: o } };
  cases.push({ op: "statsFitForSync", args: { payload, budget }, out: clean(want) });
}
cases.push({ op: "statsFitForSync", args: { payload: { nope: 1 }, budget: 10 }, out: { nope: 1 } });

for (const line of ["A feat. B", "A ft. B", "A ft B", "A featuring B", "A, B & C", "Mumford & Sons", "", "  ", ",", "A feat.B", "Afeat. B", "Tom FEAT. Jerry", "a\u00a0&\u00a0b", "benefit", "A featuring", "A feat.", "x,,y"])
  cases.push({ op: "creditNames", args: { line }, out: clean(S.creditNames(line)) });

fs.writeFileSync(OUT, JSON.stringify(cases));
console.log(cases.length, "cases", process.env.TZ);
