// Golden for native/src/analysis.rs: drive the ORIGINAL src/lib/analysis.ts `analyseBuffer` on synthetic songs.
// The synth uses only integer maths and IEEE basic ops, so tests/golden_analysis.rs rebuilds identical samples.
// Usage: node gen_analysis.mjs <original app dir> <out.json>   (esbuild in node_modules next to this file)
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const [APP, OUT] = process.argv.slice(2);
const tmp = path.join(path.dirname(OUT), "_analysis_bundle.mjs");
await build({
  entryPoints: [path.join(APP, "src/lib/analysis.ts")], bundle: true, format: "esm", platform: "node", outfile: tmp, logLevel: "error",
  external: ["./bridge", "../stores/settings"],
});
const { analyseBuffer } = await import(pathToFileURL(tmp).href);

function synth(c) {
  const n = Math.floor(c.sr * c.secs);
  const L = new Float32Array(n), R = c.ch > 1 ? new Float32Array(n) : null;
  let s = c.seed >>> 0;
  const rnd = () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; };
  const h0 = Math.floor(c.sr * c.head), t0 = n - Math.floor(c.sr * c.tail);
  const beat = Math.max(100, Math.round((c.sr * 60) / c.bpm));
  const kl = c.sr * 0.12, half = Math.floor(beat / 2), quietTo = Math.floor(c.sr * c.quiet);
  for (let i = 0; i < n; i++) {
    if (i >= h0 && i < t0) {
      const pos = (i - h0) % beat;
      const e = Math.max(0, 1 - pos / kl);
      const q = i < quietTo ? 0.1 : 1;
      const saw1 = ((i * 55) % c.sr) / c.sr * 2 - 1;
      const saw2 = ((i * 330) % c.sr) / c.sr * 2 - 1;
      const hat = (pos % half) < c.sr * 0.02 ? 0.3 : 0;
      const base = c.amp * q * (e * saw1 + hat * saw2);
      L[i] = base + c.noise * (rnd() - 0.5);
      if (R) R[i] = base * 0.9 + c.noise * (rnd() - 0.5);
    }
  }
  return R ? [L, R] : [L];
}

let rs = 777;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const pick = (a) => a[Math.floor(rnd() * a.length)];
const cases = [];
for (let i = 0; i < 48; i++) {
  cases.push({
    sr: pick([11025, 22050, 22050, 44100, 48000, 16000, 8000]), secs: 12 + Math.floor(rnd() * 28), ch: pick([1, 2, 2]),
    bpm: 70 + Math.floor(rnd() * 130), head: pick([0, 0, 0.3, 1.5, 4]), tail: pick([0, 0, 0.5, 2, 6]),
    amp: pick([0.02, 0.1, 0.3, 0.6, 0.9]), noise: pick([0, 0.002, 0.02, 0.1]), quiet: pick([0, 0, 0, 10, 25]), seed: 1000 + i,
  });
}
// edge cases: pure silence, tiny buffer, noise only, near-threshold, short song
cases.push({ sr: 22050, secs: 20, ch: 2, bpm: 120, head: 20, tail: 0, amp: 0.5, noise: 0, quiet: 0, seed: 1 });
cases.push({ sr: 22050, secs: 0.4, ch: 2, bpm: 120, head: 0, tail: 0, amp: 0.5, noise: 0, quiet: 0, seed: 2 });
cases.push({ sr: 22050, secs: 15, ch: 1, bpm: 100, head: 0, tail: 0, amp: 0, noise: 0.3, quiet: 0, seed: 3 });
cases.push({ sr: 22050, secs: 15, ch: 2, bpm: 100, head: 0, tail: 0, amp: 0.016, noise: 0, quiet: 0, seed: 4 });
cases.push({ sr: 11025, secs: 9, ch: 1, bpm: 140, head: 0, tail: 0, amp: 0.5, noise: 0.01, quiet: 0, seed: 5 });
cases.push({ sr: 44100, secs: 70, ch: 2, bpm: 128, head: 2, tail: 3, amp: 0.4, noise: 0.01, quiet: 30, seed: 6 });

const num = (v) => (v === null ? null : Number.isFinite(v) ? v : String(v));
const out = cases.map((c) => {
  const r = analyseBuffer(synth(c), c.sr);
  const g = (b) => (b ? { bpm: num(b.bpm), at: num(b.at) } : null);
  return { c, head: num(r.head), tail: num(r.tail), lufs: num(r.lufs), onset: num(r.onset), intro: g(r.intro), outro: g(r.outro) };
});
fs.writeFileSync(OUT, JSON.stringify(out, null, 1));
console.log(out.length, "cases;", out.filter((o) => o.intro).length, "with intro grid;", out.filter((o) => o.onset !== null).length, "with onset;", out.filter((o) => o.lufs !== null).length, "with lufs");
