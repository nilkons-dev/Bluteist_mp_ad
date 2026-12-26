// Golden cases for util/AvatarChoices.kt: runs the original lib/avatars.ts.
// usage (from a scratch dir with esbuild): node gen_avatars.mjs <original-src-dir> <out.tsv>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve, join } from "node:path";

const [src, out] = process.argv.slice(2);
const r = await build({ entryPoints: [join(resolve(src), "lib/avatars.ts")], bundle: true, format: "esm", write: false, loader: { ".webp": "empty" } });
const m = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));
const N = "\u2205"; // null
const s = (v) => (v === null || v === undefined ? N : v);
const rows = [];
for (const v of ["b:01_leaping_cat", "b:10_shy_cat", "b:", "b:nope", "b:01_leaping_cat ", "B:01_leaping_cat", "c:data:image/png;base64,AAAA", "c:data:image/", "c:data:text/plain,x", "c:data:image", "c:", "x", "", "01_leaping_cat"])
  rows.push(["isChoice", v, String(m.isAvatarChoice(v))].join("\t"));
for (const mode of ["account", "guest", null])
  for (const u of ["Bob", "  Alice  ", "ÀÉ", "", "   ", "a b", "\u00a0x\u00a0", null])
    rows.push(["key", s(mode), s(u), s(m.avatarKey(mode, u))].join("\t"));
for (const x of [0, 0.05, 0.099, 0.1, 0.5, 0.95, 0.999, 1, 1.5, -1, 0.3333])
  rows.push(["random", String(x), m.randomAvatarChoice(() => x)].join("\t"));
rows.push(["builtInChoice", "07_sly_cat", m.builtInChoice("07_sly_cat")].join("\t"));
rows.push(["customChoice", "data:image/png;base64,QQ", m.customChoice("data:image/png;base64,QQ")].join("\t"));
// boundary: 400000 UTF-16 units is still a choice, one more is not
const edge = "c:data:image/" + "x".repeat(400000 - 13);
rows.push(["limit", "400000", String(m.isAvatarChoice(edge))].join("\t"));
rows.push(["limit", "400001", String(m.isAvatarChoice(edge + "x"))].join("\t"));
writeFileSync(out, rows.join("\n") + "\n");
console.log(rows.length, "cases");
