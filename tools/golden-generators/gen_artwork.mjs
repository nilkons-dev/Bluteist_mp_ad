// Golden for the lib/artwork.ts part of native/src/artwork.rs: run the ORIGINAL module.
// Usage: node gen_artwork.mjs <original app dir> <out.json>   (needs esbuild in node_modules above this file)
import { build } from "esbuild";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";

const [APP, OUT] = process.argv.slice(2);
const tmp = path.join(os.tmpdir(), "_artwork_bundle.mjs");
await build({ entryPoints: [path.join(APP, "src/lib/artwork.ts")], bundle: true, format: "esm", platform: "node", outfile: tmp, logLevel: "error" });
const m = await import(pathToFileURL(tmp).href);
let s = 4242;
const int = (n) => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return Math.floor((s / 4294967296) * n); };
const pick = (a) => a[int(a.length)];
const ids = ["ab67616d00004851", "ab67616d00001e02", "ab6761610000f178", "ab67616100005174", "ab67706c0000da84", "ab67706c00001e02", "ab67706c00004851", "AB67616D00001E02", "0123456789abcdef", "ab67616d0000b273"];
const make = () => pick([
  () => `https://${pick(["i.scdn.co", "image-cdn-ak.spotifycdn.com", "image-cdn-fa.spotifycdn.com", "evil.co"])}/image/${pick(ids)}${pick(["deadbeef", "", "0a1b2c"])}${pick(["", "?x=1", "/z"])}`,
  () => `https://mosaic.scdn.co/${pick([60, 120, 300, 640, 30])}/abc${pick(ids)}`,
  () => `https://lh3.googleusercontent.com/abc${pick(["=w60-h60-l90-rj", "=w120-c-h120", "=s60", "=w544-h544-p-l90-rj", "", "=s0"])}`,
  () => `https://yt3.ggpht.com/a/w60-h60${pick(["", "-c", "-l90-rj"])}/p.jpg`,
  () => `${pick(["http", "https", "HTTPS"])}://i.ytimg.com/vi/dQw4w9WgXcQ/${pick(["default", "mqdefault", "hqdefault", "sddefault", "hq720", "maxresdefault", "MQDEFAULT"])}${pick([".jpg", "", ".jpg?sqp=a&rs=b", ".webp"])}`,
  () => `https://x.test/${pick(["150x150", "50x50", "1500x150", "a"])}/${pick(["default.jpg", "default.jpg?q=1", "c.png"])}`,
  () => pick(["", "  ", "file:///etc/passwd", "javascript:alert(1)", "data:image/png;base64,AA", "data:text/html,x", "blob:abc", "localart://ab.jpg", "//x.test/a", "ftp://x/a", "Localart:q"]),
])();
const cases = [];
for (let n = 0; n < 3000; n++) {
  const url = pick(["", "", "", " ", "\n", "\u00a0"]) + make() + pick(["", "", "", " ", "\t"]);
  const target = pick([544, 512, 120, 1200]);
  cases.push({ url, target, ok: m.artworkUrlOk(url), up: m.upgradeArtwork(url, target), wide: m.wideArtwork(url), hi: m.spotifyHiRes(url), hiP: m.spotifyHiRes(url, true) });
}
fs.writeFileSync(OUT, JSON.stringify(cases));
fs.unlinkSync(tmp);
console.log(cases.length, "cases");
