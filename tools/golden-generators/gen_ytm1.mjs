import * as Y from "./ytm_g.mjs";
import fs from "node:fs";
const FIX = ["radio-first", "radio-continuation", "charts-page", "explore-page", "mood-category-page", "search-suggestions"];
const out = { files: FIX, thumbs: [], rows: {} };
// thumbnails: every url found in the fixtures, through upgradeThumb / bestThumbUrl
const urls = new Set(["", "https://i.ytimg.com/vi/abc/default.jpg?sqp=x&rs=y", "https://i.ytimg.com/vi/abc/hq720.jpg", "https://lh3.googleusercontent.com/a=w60-c-h60-l90-rj", "https://yt3.ggpht.com/x=s88-c-k-c0x00ffffff-no-rj", "https://x/150x150bb.jpg", "https://x/w120-h120-p/y", "https://x/vi/abc/mqdefault.jpg", "  https://x/default.jpg?x  "]);
for (const f of FIX) {
  const raw = fs.readFileSync(`../app/tests/fixtures/${f}.json`, "utf8");
  for (const m of raw.matchAll(/"url":\s*"(https?:[^"]+)"/g)) { if (urls.size < 400) urls.add(m[1]); }
}
for (const u of urls) out.thumbs.push([u, Y.upgradeThumb(u), Y.upgradeThumb(u, 300)]);
const FALLBACKS = [{}, { artistId: "UCfb", artistName: "Fallback Artist", albumId: "MPREfb", albumName: "Fallback Album" }];
for (const f of FIX) {
  const root = JSON.parse(fs.readFileSync(`../app/tests/fixtures/${f}.json`, "utf8"));
  const rends = Y.collectRenderers(root, "musicResponsiveListItemRenderer");
  out.rows[f] = rends.map((r) => FALLBACKS.map((fb) => Y.parseResponsiveListItem(r, fb)));
  console.log(f, rends.length, "rows,", out.rows[f].filter((x) => x[0]).length, "parsed");
}
fs.writeFileSync("ytm1.json", JSON.stringify(out));

// ---- synthetic rows covering the subtitle / credits / thumbnail / badge branches
const run = (text, id, type) => ({ text, ...(id ? { navigationEndpoint: { browseEndpoint: { browseId: id, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: type } } } } } : {}) });
const col = (runs) => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs } } });
const subs = [
  ["Song", " • ", run("Ed Sheeran", "UCed", "MUSIC_PAGE_TYPE_ARTIST"), " • ", run("÷", "MPREdiv", "MUSIC_PAGE_TYPE_ALBUM"), " • ", "3:53"],
  ["Video", " • ", run("Artist A & Artist B", "UCaa", "MUSIC_PAGE_TYPE_ARTIST"), " • ", "1.2M views", " • ", "4:01"],
  [run("Solo Artist", "UCs", "MUSIC_PAGE_TYPE_ARTIST"), " • ", "4:44", " • ", "4:44"],
  ["12.4M plays", " • ", "Some Artist", " • ", "1:02:33"],
  ["21 Savage", " • ", "Album", " • ", "2:00"],
  ["Song", " • ", "Artist"], ["Artist"], [], ["EP", " • ", "x", " • ", "2024"],
];
const thumbs = [null, [{ url: "https://lh3.googleusercontent.com/a=w60-h60-l90-rj", width: 60, height: 60 }, { url: "https://lh3.googleusercontent.com/a=w120-h120-l90-rj", width: 120, height: 120 }],
  [{ url: "https://i.ytimg.com/vi/xyz/hqdefault.jpg?sqp=a&rs=b", width: 480, height: 270 }], [{ url: "https://x/y.jpg", width: "226", height: "226" }], [{ url: "https://x/y.jpg" }]];
const synth = [];
let n = 0;
for (const sub of subs) for (const th of thumbs) for (const withId of [0, 1, 2]) for (const badge of [false, true]) for (const fixed of [false, true]) {
  const r = {
    ...(withId === 1 ? { playlistItemData: { videoId: "vid" + n } } : withId === 2 ? { overlay: { musicItemThumbnailOverlayRenderer: { content: { musicPlayButtonRenderer: { playNavigationEndpoint: { watchEndpoint: { videoId: "ov" + n } } } } } } } : {}),
    flexColumns: [col([{ text: n % 7 === 0 ? "   " : "Title " + n }]), col(sub.map((x) => (typeof x === "string" ? { text: x } : x)))],
    ...(fixed ? { fixedColumns: [{ musicResponsiveListItemFixedColumnRenderer: { text: { runs: [{ text: "5:55" }] } } }] } : {}),
    ...(th ? { thumbnail: { musicThumbnailRenderer: { thumbnail: { thumbnails: th } } } } : {}),
    ...(badge ? { subtitleBadges: [{ musicInlineBadgeRenderer: { icon: { iconType: "MUSIC_EXPLICIT_BADGE" } } }] } : {}),
  };
  n++;
  const fb = FALLBACKS[n % 2];
  synth.push({ r, fb, out: Y.parseResponsiveListItem(r, fb) });
}
out.synth = synth;
console.log("synthetic", synth.length, "parsed", synth.filter((x) => x.out).length);
fs.writeFileSync("ytm1.json", JSON.stringify(out));
