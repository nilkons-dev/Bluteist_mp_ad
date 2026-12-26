// Golden cases for util/LibraryOrder.kt and util/AvatarLetter.kt: runs the original lib/libraryOrder.ts and lib/avatar.ts.
// usage (from a scratch dir with esbuild): node gen_small_lib.mjs <original-src-dir> <out.tsv>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve } from "node:path";

const [src, out] = process.argv.slice(2);
const r = await build({
  stdin: { contents: `export * from "./lib/libraryOrder"; export { avatarFor } from "./lib/avatar";`, resolveDir: resolve(src), loader: "ts" },
  bundle: true, format: "esm", write: false,
});
const m = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));

let seed = 5;
const rnd = (n) => (seed = (seed * 48271) % 2147483647) % n;
const keys = "abcdefg";
const some = (dup) => { const a = Array.from({ length: rnd(7) }, () => keys[rnd(keys.length)]); return dup ? a : [...new Set(a)]; };
const rows = [];
for (let n = 0; n < 800; n++) {
  const d = some(false), s = some(true);
  rows.push(["arrange", d.join(""), s.join(""), m.arrange(d, s).join("")]);
  if (d.length) { const f = rnd(d.length), t = rnd(d.length); rows.push(["move", d.join(""), `${f},${t}`, m.moveKey(d, f, t).join("")]); }
}
const esc = (s) => [...Array(s.length).keys()].map((i) => s.charCodeAt(i).toString(16)).join(".");
const names = ["", " ", "guest", " Ab ", "RAHIM", "করিম", "ß", "ı", "İpek", "😀x", "\ufeffzed", "x".repeat(40), "éa"];
for (const mode of ["guest", "account", null]) for (const u of [null, ...names]) for (const shown of [null, ...names]) {
  const a = m.avatarFor(mode, u, shown);
  rows.push(["avatar", mode === "account" ? "1" : "0", u === null ? "-" : esc(u), shown === null ? "-" : esc(shown), a.color.slice(1), esc(a.letter)]);
}
writeFileSync(out, rows.map((x) => x.join("\t")).join("\n") + "\n");
console.log(rows.length, "rows");
