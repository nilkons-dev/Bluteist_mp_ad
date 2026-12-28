// Golden cases for lyrics/LyricsText.kt: runs the original lib/lyricsLines, lyricsPhrases and lyricsOffset.
// usage (from a scratch dir with esbuild): node gen_lyricstext.mjs <original-src-dir> <out.tsv>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve } from "node:path";

const [src, out] = process.argv.slice(2);
const r = await build({
  stdin: { contents: `export * from "./lib/lyricsLines"; export * from "./lib/lyricsPhrases"; export { nextNudges, describeLyricsShift } from "./lib/lyricsOffset";`, resolveDir: resolve(src), loader: "ts" },
  bundle: true, format: "esm", write: false,
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /^(zustand|zustand\/middleware|\.\.\/stores\/settings|\.\/persist)$/ }, (a) => ({ path: a.path, namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, () => ({ contents: "export const create = () => () => ({}); export const persist = () => null; export const createJSONStorage = () => null; export const useSettings = null; export const storage = null;" }));
  } }],
});
const m = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));

let seed = 11;
const rnd = (n) => (seed = (seed * 48271) % 2147483647) % n;
const esc = (s) => [...s].map((c) => c.charCodeAt(0).toString(16)).join(".");
const rows = [];
rows.push(["load", ...m.LYRICS_LOADING_LINES], ["intro", ...m.LYRICS_INTRO_LINES]);
const atoms = ["a", "b", "[", "]", "(", ")", " ", " ", "\u00a0", "\u3000", "\ufeff", "\u0085", "\t", "\n", "\r", "\u2028", "Chorus"];
for (let n = 0; n < 3000; n++) {
  const lines = Array.from({ length: rnd(7) }, () => ({ text: Array.from({ length: rnd(6) }, () => atoms[rnd(atoms.length)]).join(""), time: rnd(4), gap: rnd(6) === 0 }));
  const kept = m.visibleLyricLines(lines).map((l) => lines.indexOf(l));
  rows.push(["vis", lines.map((l) => `${esc(l.text)}:${l.time}:${l.gap ? 1 : 0}`).join(";"), kept.join(",")]);
}
const deltas = [0.25, -0.25, 0.5, -0.5, 3, -3, 25, -25, 0.001, 0.005, -0.005, 0.105, 0];
let nudges = {};
for (let n = 0; n < 1500; n++) {
  const id = "t" + rnd(6), d = deltas[rnd(deltas.length)];
  nudges = m.nextNudges(nudges, id, d);
  rows.push(["nudge", id, String(d), Object.entries(nudges).map(([k, v]) => `${k}=${v}`).join(",")]);
}
let big = {};
for (let n = 0; n < 520; n++) big = m.nextNudges(big, "s" + n, 0.25);
rows.push(["cap", String(Object.keys(big).length), Object.keys(big)[0]]);
for (let i = -1000; i <= 1000; i += 1) rows.push(["say", String(i / 100), m.describeLyricsShift(i / 100)]);
for (const x of [0.001, -0.004, 0.005, 1.005, 10, -10, 13.25]) rows.push(["say", String(x), m.describeLyricsShift(x)]);
writeFileSync(out, rows.map((r) => r.join("\t")).join("\n") + "\n");
console.log(rows.length, "rows");
