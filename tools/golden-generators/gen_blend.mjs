// Golden for app/.../audio/Blend.kt `plan`: the ORIGINAL planBlend, cut out of src/lib/audio.ts and type-stripped by esbuild.
// Usage: node gen_blend.mjs <original app dir> <out.json>   (esbuild in node_modules next to this file)
import { transformSync } from "esbuild";
import fs from "node:fs";
const [APP, OUT] = process.argv.slice(2);
const src = fs.readFileSync(APP + "/src/lib/audio.ts", "utf8");
const a = src.indexOf("export function planBlend(");
const b = src.indexOf("\n}\n", a) + 3;
const js = transformSync(src.slice(a, b).replace("export function", "function"), { loader: "ts" }).code + "\nreturn planBlend;";
const planBlend = new Function(js)();
let s = 4242;
const rnd = () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; };
const r = (lo, hi) => lo + rnd() * (hi - lo);
const grid = () => (rnd() < 0.2 ? null : { bpm: r(70, 190), at: r(0, 30) });
const analysis = () => (rnd() < 0.15 ? null : { head: r(0, 6), tail: r(0, 10), lufs: -14, onset: null, intro: grid(), outro: grid() });
const cases = [];
for (let i = 0; i < 400; i++) {
  const out = analysis(), inc = analysis();
  // close tempos often, so the "within 4%" branch is exercised
  if (out?.outro && inc?.intro && rnd() < 0.5) inc.intro.bpm = out.outro.bpm * r(0.94, 1.06);
  const c = { out, outDuration: rnd() < 0.05 ? 0 : r(30, 400), inc, blendSec: r(0.5, 12), edges: rnd() < 0.5, beats: rnd() < 0.5 };
  const p = planBlend(c.out, c.outDuration, c.inc, c.blendSec, c.edges, c.beats);
  cases.push({ ...c, want: p });
}
fs.writeFileSync(OUT, JSON.stringify(cases));
console.log(cases.length, "cases");
