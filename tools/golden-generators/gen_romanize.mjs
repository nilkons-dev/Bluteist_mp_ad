// Golden cases for native/src/romanize.rs: runs the original lib/romanize.ts.
// usage (from a scratch dir with esbuild): node gen_romanize.mjs <original-src-dir> <out.json>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve, join } from "node:path";

const [src, out] = process.argv.slice(2);
const r = await build({ entryPoints: [join(resolve(src), "lib/romanize.ts")], bundle: true, format: "esm", write: false });
const { romanize } = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));

let seed = 7;
const rnd = (n) => (seed = (seed * 48271) % 2147483647) % n;
const range = (a, b) => () => String.fromCodePoint(a + rnd(b - a + 1));
const pick = (s) => () => [...s][rnd([...s].length)];
const other = pick("a Z9.,'\t\u00a0\u3000\u0085\ufeff-İ😀");
const han = range(0x4e00, 0x4e10);
const scripts = [range(0xac00, 0xd7a3), range(0x3040, 0x3100), pick("っゃゅょーしちじきアッシャ"), range(0x400, 0x4ff)];
for (let b = 0x900; b < 0xd80; b += 0x80) scripts.push(range(b, b + 0x7f), pick(String.fromCodePoint(...[0x15, 0x1c, 0x2b, 0x3c, 0x4d, 0x3e, 0x3f, 0x05, 0x02, 0x64, 0x66].map((o) => b + o))));

const cases = [["", romanize("")]];
for (let n = 0; n < 6000; n++) {
  const main = scripts[rnd(scripts.length)], second = scripts[rnd(scripts.length)];
  let line = "";
  for (let k = 1 + rnd(14); k > 0; k--) {
    const x = rnd(20);
    line += x < 14 ? main() : x < 16 ? second() : x < 19 || rnd(10) ? other() : han();
  }
  cases.push([line, romanize(line)]);
}
writeFileSync(out, JSON.stringify(cases));
console.log(cases.length, "cases,", cases.filter((c) => c[1] !== null).length, "romanized");
