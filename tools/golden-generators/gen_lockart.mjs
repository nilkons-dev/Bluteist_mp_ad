// Golden cases for audio/LockArt.kt: runs the original lib/lockArt.ts + lib/localArt.ts.
// usage (from a scratch dir with esbuild): node gen_lockart.mjs <original-src-dir> <out.tsv>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve, join } from "node:path";

const [src, out] = process.argv.slice(2);
const r = await build({
  stdin: {
    contents: `export { lockScreenArt } from "./lib/lockArt"; export { setLocalArtBase } from "./lib/localArt";`,
    resolveDir: resolve(src), loader: "ts",
  },
  bundle: true, format: "esm", write: false,
  // upgradeArtwork has its own golden (artwork.json); here it passes the address through.
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /^\.\/artwork$/ }, () => ({ path: "a", namespace: "stub" }));
    b.onResolve({ filter: /^react$/ }, () => ({ path: "r", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({
      contents: a.path === "a" ? "export const upgradeArtwork = (u) => u;" : "export const useSyncExternalStore = () => {};",
    }));
  } }],
});
const m = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));
m.setLocalArtBase("http://127.0.0.1:1");

const h = "0123456789abcdef";
const inputs = ["", `localart://${h}.jpg`, `localart://${h}.png`, `LOCALART://${h.toUpperCase()}.JPG`, `localart://${h}.gif`,
  "localart://short.jpg", `localart://../${h}.jpg`, `localart://${h}.jpg?x`, "https://i.ytimg.com/a.jpg", "HTTP://a/b", "http:x",
  "data:image/png;base64,AA==", "DATA:x", "blob:abc", "file:///sdcard/a.jpg", "content://media/1", "//a/b.jpg", "a.jpg"];
const rows = [];
for (const onLine of [true, false]) {
  Object.defineProperty(globalThis, "navigator", { value: { onLine }, configurable: true });
  for (const i of inputs) rows.push([onLine ? "0" : "1", i, m.lockScreenArt(i)].join("\t"));
}
writeFileSync(out, rows.join("\n") + "\n");
console.log(rows.length, "cases");
