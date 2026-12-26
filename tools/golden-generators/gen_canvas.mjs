// Golden for native/src/canvas.rs (electron/canvas.ts): the ORIGINAL bundled with esbuild, music-service/spotify stubbed, fetch mocked.
// Usage: node gen_canvas.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_canvas_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/electron/canvas";`);
const out = path.join(dir, "_canvas_bundle.mjs");
const stubs = {
  music: "export const currentMarket=()=>({country: globalThis.__country});",
  spotify: "export const spotifyCanvas=async()=>null;",
};
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error",
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /\/music-service$/ }, () => ({ path: "music", namespace: "stub" }));
    b.onResolve({ filter: /\/spotify$/ }, () => ({ path: "spotify", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
    b.onLoad({ filter: /electron\/canvas\.ts$/ }, (a) => ({ contents: fs.readFileSync(a.path, "utf8") +
      "\nexport { normalizeForMatch, splitArtists, isMatch, cleaned, albumKey, readJwt, motionUrls, communityCanvas, tidalCanvas, appleCanvas };", loader: "ts" }));
  } }] });
const C = await import(pathToFileURL(out).href);

let FAKE_NOW = 1_800_000_000_000;
const RealNow = Date.now; Date.now = () => FAKE_NOW;
let rs = 99;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];

const TITLES = ["Daylight", "Daylight (Official Video)", "Tum Hi Ho [4K]", "Café del Mar", "Señorita feat. Camila", "Blinding Lights - Remastered", "Song | Lyrical", "ÀÉÎ", "", "  ", "(only paren)", "A (B) C [D] E", "Song with Taylor", "Deluxe Mix", "Song (from \"Film\")", "full song Tum Hi Ho", "x", "Ünal & Co", "line\nbreak (a\nb) feat. x\ny", "feat", "with", "Song Ft. X", "4K video thing", "Official Audio"];
const ARTISTS = ["Arijit Singh", "Taylor Swift, Camila Cabello", "A & B", "Dua x Elton", "Tom and Jerry", "BTS; Halsey", "AB", "X", "Beyoncé", "", "TOM AND JERRY", "A X B", "Mumford & Sons", "Σίσυφος"];
const ALBUMS = [undefined, "Daylight - Single", "Aashiqui 2", "Folklore - EP", "Deluxe Edition", "", "Café del Mar (Remastered)", "Hits - ep"];

for (let i = 0; i < 400; i++) { const t = pick(TITLES); cases.push({ op: "canvasNormalize", args: { text: t }, out: C.normalizeForMatch(t) }); cases.push({ op: "canvasCleaned", args: { text: t }, out: C.cleaned(t) }); }
for (let i = 0; i < 120; i++) { const l = pick(ARTISTS); const _ = C.splitArtists(l); }
for (let i = 0; i < 500; i++) {
  const gotName = pick(TITLES), wantName = rnd() < 0.5 ? gotName : pick(TITLES);
  const gotArtists = Array.from({ length: ri(4) }, () => pick(ARTISTS)); const wantArtist = pick(ARTISTS);
  cases.push({ op: "canvasIsMatch", args: { gotName, gotArtists, wantName, wantArtist }, out: C.isMatch(gotName, gotArtists, wantName, wantArtist) });
}
for (let i = 0; i < 700; i++) {
  const title = pick(TITLES), artist = pick(ARTISTS), album = pick(ALBUMS);
  const hit = { name: rnd() < 0.5 ? title : pick(TITLES.concat(["Daylight - Remix", "Daylight Deluxe Version", "Best Playlist"])), artistName: rnd() < 0.5 ? artist : pick(ARTISTS), albumName: pick(ALBUMS.concat(["Apple Music Essentials", "Today's Hits"])) ?? "" };
  hit.albumName = hit.albumName ?? "";
  const r = C.appleScore(hit, title, artist, album);
  cases.push({ op: "canvasAppleScore", args: { name: hit.name, artistName: hit.artistName, albumName: hit.albumName, title, artist, ...(album !== undefined ? { album } : {}) }, out: r });
}
for (const u of ["https://a.b/c.mp4", "http://a.b/c.mp4", "file:///etc/passwd", "//a.b/c", "/x/y", "https:example.com/x", "HTTPS://A.B/x", "javascript:alert(1)", "", "https://", "ftp://x", "\\\\host\\share", "https://a b/c"])
  cases.push({ op: "canvasUrlOk", args: { url: u }, out: C.canvasUrlOk(u) });

// HLS
const mkMaster = () => {
  let t = "#EXTM3U\n"; const n = ri(5);
  for (let i = 0; i < n; i++) {
    const w = pick([640, 1280, 1920]), h = w; const codec = pick(["avc1.640028,mp4a.40.2", "hvc1.2.4.L93.B0", "xavc1.x", "avc1.4d401f"]);
    t += `#EXT-X-STREAM-INF:BANDWIDTH=${pick([800000, 2000000, 5000000])},AVERAGE-BANDWIDTH=900000,RESOLUTION=${w}x${h},CODECS="${codec}"` + pick(["", ",FRAME-RATE=30"]) + "\n";
    t += pick([`v${i}/prog.m3u8`, `/abs/v${i}.m3u8`, `https://cdn.example/v${i}.m3u8`, "#comment", ""]) + pick(["\n", "\r\n"]);
  }
  return t;
};
for (let i = 0; i < 150; i++) { const m = mkMaster(); const base = pick(["https://x.example/a/b/master.m3u8", "https://y.example/master.m3u8?x=1"]); cases.push({ op: "canvasHlsVariant", args: { master: m, base }, out: (() => { try { return clean(hlsV(m, base)); } catch { return "THROW"; } })() }); }
function hlsV(m, b) { return C.hlsVariant(m, b); }
for (let i = 0; i < 150; i++) {
  const init = pick(["init.mp4", "https://cdn.example/init.mp4", "http://cdn.example/init.mp4", "../x/init.mp4"]);
  const segs = Array.from({ length: ri(4) }, () => pick([init, init, init, "other.mp4"]));
  const media = `#EXTM3U\n` + pick([`#EXT-X-MAP:URI="${init}"\n`, ""]) + segs.map((s) => `#EXT-X-BYTERANGE:100@0\n${pick(["", " "])}${s}${pick(["", "\r"])}`).join("\n") + "\n";
  const base = pick(["https://x.example/a/b/prog.m3u8", "https://y.example/p.m3u8"]);
  cases.push({ op: "canvasHlsSingle", args: { media, base }, out: clean(C.hlsSingleFile(media, base)) });
}
// motion urls
const asset = () => pick([undefined, null, {}, { video: "https://v/1.m3u8" }, { videoUrl: "https://v/2.m3u8" }, { hlsUrl: "http://v/3.m3u8" }, { url: "https://v/4.m3u8" }, { video: null, url: "https://v/5.m3u8" }, { video: "" , hlsUrl: "https://v/6"}, { video: 5 }, { video: "https://v/1.m3u8", url: "x" }]);
for (let i = 0; i < 150; i++) {
  const v = {}; for (const k of ["motionDetailSquare", "motionSquareVideo1x1", "motionDetailRaw", "motionDetailTall", "motionTallVideo3x4"]) { const a = asset(); if (a !== undefined) v[k] = a; }
  cases.push({ op: "canvasMotionUrls", args: { video: v }, out: clean(C.motionUrls(v)) });
}
// jwt
const b64u = (o) => Buffer.from(typeof o === "string" ? o : JSON.stringify(o)).toString("base64url");
for (let i = 0; i < 60; i++) {
  const exp = pick([FAKE_NOW / 1000 + 3600, 0, 1, "x", 1999999999]);
  const jwt = [b64u(pick([{ alg: "ES256", kid: "WebPlayKid" }, { alg: "ES256", kid: "other" }])), b64u(pick([{ iss: "AMPWebPlay", exp }, { iss: "x", exp }, `{"exp" :  ${exp}}`, "{}", { exp: "12" }])), "sig"].join(".");
  cases.push({ op: "canvasJwt", args: { jwt }, out: clean(C.readJwt(jwt)) });
}
cases.push({ op: "canvasJwt", args: { jwt: "a.b.c" }, out: clean(C.readJwt("a.b.c")) });

// --- mocked network flows ---
const realFetch = globalThis.fetch;
let route = () => null; let log = [];
globalThis.fetch = async (url) => {
  url = String(url); log.push(url);
  const r = route(url);
  if (r === null || r === undefined) return { ok: false, status: 404, text: async () => "", json: async () => null };
  if (r.status) return { ok: false, status: r.status, text: async () => "", json: async () => null };
  return { ok: true, status: 200, text: async () => (typeof r === "string" ? r : JSON.stringify(r)), json: async () => (typeof r === "string" ? JSON.parse(r) : r) };
};

// community
for (let i = 0; i < 60; i++) {
  FAKE_NOW += 3 * 3600_000;
  const manifest = rnd() < 0.1 ? { not: "array" } : Array.from({ length: ri(8) }, () => pick([null, 5, "x", { song: pick(TITLES), artist: pick(ARTISTS), album: pick(ALBUMS) ?? "", url: pick(["https://c.example/a.mp4", "http://c.example/b.mp4", "file:///x", ""]) }, { song: 7, artist: "A", url: "https://z.example/q" }, {}]));
  route = (u) => (u.includes("vivimusicanvas") ? manifest : null);
  const title = pick(TITLES), artist = pick(ARTISTS), album = pick(ALBUMS);
  const hit = await C.communityCanvas(title, artist, album);
  cases.push({ op: "community", args: { manifest: clean(manifest), title, artist, ...(album !== undefined ? { album } : {}) }, out: clean(hit?.url ?? null) });
}
// tidal
for (let i = 0; i < 120; i++) {
  const title = pick(TITLES), artist = pick(ARTISTS), album = pick(ALBUMS);
  const item = (kind) => ({ title: rnd() < 0.5 ? (kind === "album" ? (album ?? title) : title) : pick(TITLES), artists: Array.from({ length: ri(3) }, () => ({ name: rnd() < 0.5 ? artist : pick(ARTISTS) })),
    ...(kind === "album" ? { videoCover: pick(["a-b-c-d-e", "a-b-c-d", "", undefined, 5]) } : { album: { videoCover: pick(["1-2-3-4-5", "x", undefined]) } }) });
  const albums = Array.from({ length: ri(4) }, () => item("album")), tracks = Array.from({ length: ri(4) }, () => item("track"));
  route = (u) => (u.includes("types=ALBUMS") ? { albums: { items: albums } } : u.includes("types=TRACKS") ? { tracks: { items: tracks } } : null);
  const hit = await C.tidalCanvas(title, artist, album);
  cases.push({ op: "tidal", args: { albums: clean(albums), tracks: clean(tracks), title, artist, ...(album !== undefined ? { album } : {}) }, out: clean(hit?.url ?? null) });
}
// apple
const header = b64u({ alg: "ES256", kid: "WebPlayKid" });
const goodJwt = () => [header, b64u({ iss: "AMPWebPlay", exp: FAKE_NOW / 1000 + 7200 }), "sig"].join(".");
for (let i = 0; i < 80; i++) {
  FAKE_NOW += 3 * 3600_000; // fresh token each case
  const jwt = goodJwt();
  const title = pick(TITLES.slice(0, 6)), artist = pick(ARTISTS.slice(0, 4)), album = pick(ALBUMS);
  const store = pick(["us", "BD", "", "bangladesh"]); globalThis.__country = store;
  const masters = Array.from({ length: 6 }, (_, k) => `https://m.example/${i}/${k}/master.m3u8`);
  const videoOf = () => { const v = {}; for (const k of ["motionDetailSquare", "motionDetailRaw", "motionDetailTall"]) if (rnd() < 0.6) v[k] = { video: pick(masters.concat(["http://bad/x.m3u8"])) }; return v; };
  const songs = Array.from({ length: ri(7) }, () => { const good = rnd() < 0.6; const a = { name: good ? title : pick(TITLES), artistName: good ? artist : pick(ARTISTS), albumName: good ? (album ?? "") : pick(ALBUMS) ?? "", url: pick([`https://music.apple.com/us/album/x/${ri(900)}?i=1`, "", "https://music.apple.com/us/song/x"]) };
    if (rnd() < 0.35) a.editorialVideo = videoOf(); const s = { attributes: a }; if (rnd() < 0.4) s.relationships = { albums: { data: [{ id: pick([String(ri(900)), "abc", 12]) }] } }; return s; });
  const albumsFx = {}; for (let k = 0; k < 1000; k++) { if (rnd() < 0.003) albumsFx[k] = { data: [{ attributes: { name: pick(["Real Album", "Best Playlist"]), editorialVideo: videoOf() } }] }; }
  const mediaFx = {};
  const masterText = (k) => { let t = "#EXTM3U\n"; for (let j = 0; j < 2; j++) t += `#EXT-X-STREAM-INF:BANDWIDTH=${1000 * (j + 1)},RESOLUTION=1280x1280,CODECS="avc1.640028"\nv${j}.m3u8\n`; return t; };
  const mediaText = () => pick([`#EXTM3U\n#EXT-X-MAP:URI="file${ri(3)}.mp4"\n#EXT-X-BYTERANGE:1@0\nfile0.mp4\n`, `#EXTM3U\n#EXT-X-MAP:URI="file0.mp4"\n#EXT-X-BYTERANGE:1@0\nfile0.mp4\n#EXT-X-BYTERANGE:1@0\nfile0.mp4\n`, "#EXTM3U\nseg.ts\n"]);
  const masterKeep = {}; masters.forEach((m, k) => { if (rnd() < 0.5) masterKeep[m] = true; });
  const mediaKeep = {};
  route = (u) => {
    if (u === "https://music.apple.com/us/browse") return `<script src="/assets/index-abc123.js"></script>`;
    if (u.startsWith("https://music.apple.com/assets/")) return `var a="${goodJwt()}";`;
    if (u.includes("/catalog/") && u.includes("/search?")) return { results: { songs: { data: songs } } };
    const m = /\/albums\/(\d+)\?/.exec(u); if (m) return albumsFx[m[1]] ?? null;
    if (masters.includes(u)) return masterKeep[u] ? masterText() : null;
    if (/\/v\d\.m3u8$/.test(u)) if (!(u in mediaKeep)) mediaKeep[u] = rnd() < 0.7 ? mediaText() : null; return mediaKeep[u];
    return null;
  };
  log = [];
  const hit = await C.appleCanvas(title, artist, album);
  const visited = log.filter((u) => !u.startsWith("https://music.apple.com/") || u.includes("/search?") === false && false).filter((u) => !u.startsWith("https://music.apple.com/us/browse") && !u.startsWith("https://music.apple.com/assets/"));
  cases.push({ op: "apple", args: { songs: clean(songs), title, artist, ...(album !== undefined ? { album } : {}), store, albums: clean(albumsFx), masters: clean(masterKeep), masterTexts: clean(Object.fromEntries(Object.keys(masterKeep).map((m) => [m, masterText()]))), media: clean(mediaKeep) },
    out: { url: clean(hit?.url ?? null), visited: clean(visited.slice(1)), term: new URL(visited[0]).searchParams.get("term"), storeUsed: /catalog\/([^/]+)\//.exec(visited[0])?.[1] } });
}
fs.writeFileSync(OUT, JSON.stringify(cases));
console.log(cases.length);
