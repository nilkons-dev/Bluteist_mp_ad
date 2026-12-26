// Golden cases for audio/EqScale.kt: runs the original lib/eqScale.ts.
// usage (from a scratch dir with esbuild): node gen_eqscale.mjs <original-src-dir> <out.tsv>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve, join } from "node:path";

const [src, out] = process.argv.slice(2);
const r = await build({ entryPoints: [join(resolve(src), "lib/eqScale.ts")], bundle: true, format: "esm", write: false });
const m = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));
const rows = [];
for (const g of [-99, -12.5, -12, -7.3, -0.1, 0, 0.1, 3, 11.999, 12, 40])
  for (const h of [0, 18, 120, 157.5, 240])
    for (const t of [0, 12, 18.5]) rows.push([g, h, t, m.eqY(g, h, t)].join("\t"));
writeFileSync(out, rows.join("\n") + "\n");
console.log(rows.length, "cases", m.EQ_RANGE);
