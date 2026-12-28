// Golden for native/src/ambient.rs: run the ORIGINAL src/lib/ambient.ts `extractPalette` with a fake Image/canvas.
// Usage: node gen_ambient.mjs <original app dir> <out.json>   (needs esbuild in node_modules above this file)
import { build } from "esbuild";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";

const [APP, OUT] = process.argv.slice(2);
const tmp = path.join(os.tmpdir(), "_ambient_bundle.mjs");
await build({ entryPoints: [path.join(APP, "src/lib/ambient.ts")], bundle: true, format: "esm", platform: "node", outfile: tmp, logLevel: "error" });

let data;
globalThis.Image = class { naturalWidth = 1; naturalHeight = 1; set src(_) { queueMicrotask(() => this.onload()); } };
globalThis.document = { createElement: () => ({ getContext: () => ({ drawImage() {}, getImageData: () => ({ data }) }) }) };
const { extractPalette } = await import(pathToFileURL(tmp).href);

let s = 22122026;
const rnd = () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; };
const int = (n) => Math.floor(rnd() * n);
const colour = () => [() => { const g = int(256); return [g, g, g]; }, () => [int(30), int(30), int(30)],
  () => [245 + int(11), 245 + int(11), 245 + int(11)], () => [int(256), int(256), int(256)], () => [int(256), int(256), int(256)]][int(5)]();
const cases = [];
for (let n = 0; n < 900; n++) {
  const count = n < 20 ? 900 : [1, 4, 16, 64, 100][n % 5];
  const pal = Array.from({ length: 1 + int(4) }, colour);
  const jitter = int(3) === 0 ? 0 : int(20);
  const noise = int(5) === 0;
  data = new Uint8ClampedArray(count * 4);
  for (let i = 0; i < count; i++) {
    const c = noise ? [int(256), int(256), int(256)] : pal[int(pal.length)];
    data.set([...c.map((v) => v + (jitter ? int(jitter) - (jitter >> 1) : 0)), 255], i * 4);
  }
  const p = await extractPalette("https://example.invalid/a.jpg");
  cases.push({ px: Buffer.from(data).toString("hex"), out: p && [p.primary, p.secondary] });
}
fs.writeFileSync(OUT, JSON.stringify(cases));
fs.unlinkSync(tmp);
console.log(cases.length, "cases,", cases.filter((c) => !c.out).length, "null");
