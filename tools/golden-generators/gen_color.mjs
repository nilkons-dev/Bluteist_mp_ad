// Golden for native/src/color.rs: run the ORIGINAL src/lib/coverColor.ts and palette.ts `toPalette`.
// Usage: node gen_color.mjs <original app dir> <out.json>   (needs esbuild in node_modules above this file)
import { build } from "esbuild";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";

const [APP, OUT] = process.argv.slice(2);
const tmp = path.join(os.tmpdir(), "_color_bundle.mjs");
const lib = path.join(path.resolve(APP), "src/lib");
await build({
  stdin: { contents: `export * from "./coverColor"; export { toPalette, NEUTRAL_LIGHT, NEUTRAL_DARK } from "./palette";`, resolveDir: lib, loader: "ts" },
  bundle: true, format: "esm", platform: "node", outfile: tmp, logLevel: "error",
  plugins: [{ name: "stub", setup(b) {
    // palette.ts keeps toPalette private: export it for the run, and stub its UI imports.
    b.onLoad({ filter: /palette\.ts$/ }, (a) => ({ contents: fs.readFileSync(a.path, "utf8") + "\nexport { toPalette, NEUTRAL_LIGHT, NEUTRAL_DARK };", loader: "ts" }));
    b.onResolve({ filter: /^(react|\.\/ambient|\.\/theme)$/ }, (a) => ({ path: a.path, namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, () => ({ contents: "export const useEffect=0,useState=0,loadArtworkImage=0,useTheme=0;", loader: "js" }));
  } }],
});
const m = await import(pathToFileURL(tmp).href);

let s = 20261222;
const rnd = () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; };
const int = (n) => Math.floor(rnd() * n);
const colour = () => {
  switch (int(5)) {
    case 0: { const g = int(256); return [g, g, g]; }
    case 1: return [120 + int(136), 60 + int(140), int(100)]; // warm: skin, brown, yellow
    case 2: return [int(40), int(40), int(40)];
    case 3: return [[255, 0, 0], [0, 255, 0], [0, 0, 255], [255, 255, 255], [0, 0, 0], [255, 255, 0]][int(6)];
    default: return [int(256), int(256), int(256)];
  }
};
function image(w, h) {
  const px = new Uint8Array(w * h * 4);
  const kind = int(7);
  const pal = Array.from({ length: 1 + int(4) }, colour);
  const split = rnd();
  const jitter = int(3) === 0 ? 0 : int(14);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let c;
    if (kind === 0) c = pal[0];
    else if (kind === 1) c = y / h < split ? pal[0] : pal[pal.length - 1];
    else if (kind === 2) c = pal[0].map((v, i) => Math.round(v + ((pal[pal.length - 1][i] - v) * x) / w));
    else if (kind === 3) c = [int(256), int(256), int(256)];
    else if (kind === 4) c = rnd() < 0.05 ? pal[pal.length - 1] : [90, 90, 90]; // mostly grey
    else c = pal[int(pal.length)];
    const alpha = kind === 6 ? (rnd() < split ? 0 : 127 + int(2)) : 255;
    px.set([...c.map((v) => Math.max(0, Math.min(255, v + (jitter ? int(jitter) - (jitter >> 1) : 0)))), alpha], (y * w + x) * 4);
  }
  return px;
}

const covers = [];
for (let n = 0; n < 700; n++) {
  const [w, h] = n < 12 ? [64, 64] : [[1, 1], [8, 8], [12, 12], [16, 11], [9, 17]][n % 5];
  const px = n === 12 ? new Uint8Array(w * h * 4) : image(w, h); // 12: fully transparent
  const read = m.readCover(px, w, h);
  const triplets = (p) => [p.background, p.wash, p.elevated, p.accent, p.onBackground, p.onBackgroundVariant, p.divider, p.glow, p.end];
  covers.push({
    w, h, px: Buffer.from(px).toString("hex"), read, glow: m.glowBrightness(read), cover: m.coverPalette(read),
    dark: triplets(read ? m.toPalette(read, false) : m.NEUTRAL_DARK),
    light: triplets(read ? m.toPalette(read, true) : m.NEUTRAL_LIGHT),
  });
}
const lch = [];
for (let n = 0; n < 4000; n++) {
  const c = { l: rnd() * 1.05, c: rnd() * 0.35, h: rnd() * 360 };
  lch.push({ ...c, rgb: m.lchToRgb(c) });
}
fs.writeFileSync(OUT, JSON.stringify({ covers, lch }));
fs.unlinkSync(tmp);
console.log(covers.length, "covers,", lch.length, "lch");
