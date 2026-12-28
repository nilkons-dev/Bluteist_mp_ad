// Crate.tsx's per-cover layout, cut from the original loop and run with no hover.
// usage: REF=/path/to/original node gen_crate.mjs <out.tsv>   (needs esbuild)
import { readFileSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
const { transformSync } = createRequire(process.cwd() + "/")("esbuild");
const src = readFileSync(`${process.env.REF}/src/components/Crate.tsx`, "utf8");
const cut = (from, to) => src.slice(src.indexOf(from), src.indexOf(to) + to.length);
const code = cut("const cl = ", "Math.pow(1 - t, 4);") + `
function pose(i, N, pos, w, intro, reduce) {
  const small = w < 720, card = w < 720 ? 150 : w < 1000 ? 176 : 200, u = card / 200;
  const centerGap = (small ? 118 : 190) * u, sp = (small ? 34 : 52) * u, h = -1, kf = 0, ks = 0;
  const S = { pos }; let busy = false;
  const el = { style: {} }, q = { hv: 0, tx: 0, ty: 0, gx: 50, gy: 30, push: 0, mx: 0, my: 0 };
  for (let once = 0; once < 1; once++) {
` + cut("const d = around(i - S.pos, N);", "const y = (1 - st0) * 40 - q.hv * 14;") + `
    return [x, y, z, ry, sc, op * st0, cl(Math.min(a, 3) * 0.11, 0, 0.5)];
  }
  return null;
}`;
const pose = new Function(transformSync(code, { loader: "ts" }).code + "return pose;")();
let seed = 11;
const rnd = (n) => (seed = (seed * 48271) % 2147483647) % n;
const lines = [];
for (let k = 0; k < 600; k++) {
  const n = 1 + rnd(40), i = rnd(n), pos = (rnd(1600) - 800) / 16, w = [360, 411, 800, 1100][rnd(4)];
  const intro = rnd(3) ? 1 : rnd(17) / 16, still = rnd(8) === 0 ? 1 : 0;
  const p = pose(i, n, pos, w, intro, !!still);
  lines.push([i, n, pos, w, intro, still, p ? p.join(",") : "-"].join("\t"));
}
writeFileSync(process.argv[2], lines.join("\n") + "\n");
