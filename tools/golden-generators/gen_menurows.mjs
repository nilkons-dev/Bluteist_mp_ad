// Golden cases for ui/MenuRows.kt: runs `rows` cut out of the original components/ContextMenu.tsx.
// usage (from a scratch dir with esbuild): node gen_menurows.mjs <original-src-dir> <out.tsv>
// columns: items (one digit each: 1 subject, 2 separatorBefore, 4 header), afterSubject, entries
import { transform } from "esbuild";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const [src, out] = process.argv.slice(2);
const tsx = readFileSync(join(src, "components/ContextMenu.tsx"), "utf8");
const from = tsx.indexOf("function rows(");
const fn = tsx.slice(from, tsx.indexOf("\n}\n", from) + 2);
const { code } = await transform(fn, { loader: "tsx", jsxFactory: "h", jsxFragment: "F" });
const h = (tag, props) => ({ tag, key: props?.key ?? "" });
const rows = new Function("h", "F", "Fragment", code + "return rows;")(h, "F", "F");
let seed = 7;
const rnd = (n) => (seed = (seed * 48271) % 2147483647) % n;
const lines = [];
for (let c = 0; c < 600; c++) {
  const bits = Array.from({ length: rnd(9) }, () => rnd(8));
  const items = bits.map((b) => ({ label: "x", subject: b & 1 ? {} : undefined, separatorBefore: !!(b & 2), header: !!(b & 4) }));
  const after = rnd(2) === 1;
  const got = rows(items, () => null, after).map((e) =>
    e.key.startsWith("line-") ? "L" + e.key.slice(5) : e.key.startsWith("caption-") ? "C" + e.key.slice(8) : "R" + e.key.slice(2));
  lines.push([bits.join(""), after ? 1 : 0, got.join(",")].join("\t"));
}
writeFileSync(out, lines.join("\n") + "\n");
