// Golden for native/src/spotify.rs (electron/spotify-web.ts): the ORIGINAL bundled with esbuild.
// Usage: node gen_spotify.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_spotify_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/electron/spotify-web";`);
const out = path.join(dir, "_spotify_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error" });
const W = await import(pathToFileURL(out).href);

let rs = 4711;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];
const A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
const id22 = () => Array.from({ length: 22 }, () => A[ri(A.length)]).join("");
const call = (op, args, fn) => { let o; try { o = fn(); } catch (e) { o = { error: e.message }; if (!(e instanceof W.SpotifyFormatError)) throw e; } cases.push({ op, args, out: clean(o) }); };

// links
for (const input of [
  `https://open.spotify.com/playlist/${id22()}`, `https://open.spotify.com/intl-de/playlist/${id22()}?si=abc`, `http://spotify.com/playlist/${id22()}`, `https://play.spotify.com/user/x/playlist/${id22()}`,
  `spotify:playlist:${id22()}`, `spotify:user:bob:playlist:${id22()}`, `spotify:user:bo b:playlist:${id22()}`, `  https://open.spotify.com/playlist/${id22()}  `,
  `https://open.spotify.com/playlist/short`, `https://open.spotify.com/album/${id22()}`, `https://evilspotify.com/playlist/${id22()}`, `https://open.spotify.com.evil.com/playlist/${id22()}`,
  `https://OPEN.SPOTIFY.COM/playlist/${id22()}`, `ftp://open.spotify.com/playlist/${id22()}`, "", "not a url", `https://open.spotify.com/playlist/${id22()}/playlist/${id22()}`, `https://open.spotify.com/playlist`,
  `spotify:playlist:${id22()}x`, `https://spotify.link/AbCdEf123`, `https://spotify.link/AbCdEf123/`, `https://spotify.link/abc`, `https://spotify.link/AbCdEf123?x=1`, ` https://spotify.link/AbCdEf123 `,
]) { cases.push({ op: "spotPlaylistId", args: { input }, out: clean(W.spotifyPlaylistId(input)) }); cases.push({ op: "spotIsShortLink", args: { input }, out: W.isSpotifyShortLink(input) }); }

const img = () => Array.from({ length: ri(4) }, () => pick([{ url: "https://i.scdn.co/" + ri(99), width: pick([64, 300, 640, undefined]) }, { url: "http://x/" + ri(9), width: 640 }, { url: "  ", width: 1 }, { url: "https://i.scdn.co/" + ri(99) }, { width: 5 }, null]));
const maybe = (v, p = 0.8) => (rnd() < p ? v : undefined);
const NAMES = ["Song A", " Song B ", "", "   ", "Ünal", 5, null, "Tum Hi Ho", "Blinding Lights"];
const artistsOf = () => ({ items: Array.from({ length: ri(4) }, () => pick([{ profile: { name: pick(["Arijit", " Pritam ", "", "A&B"]) } }, { profile: {} }, {}, null])) });
const trackData = () => ({ __typename: pick(["Track", "Track", "Track", "Episode"]), uri: maybe(pick([`spotify:track:${id22()}`, "spotify:track:short", `spotify:episode:${id22()}`])), name: pick(NAMES),
  artists: maybe(artistsOf()), albumOfTrack: maybe({ name: pick(["Album", "", null, " Alb "]), coverArt: { sources: img() } }), trackDuration: maybe({ totalMilliseconds: pick([180000, 0, -5, 86_400_000, 1500, "x", 200499, 200500]) }),
  duration: maybe({ totalMilliseconds: pick([100000, 5]) }, 0.3), contentRating: maybe({ label: pick(["EXPLICIT", "NONE"]) }, 0.5) });

for (let i = 0; i < 200; i++) {
  const j = { data: { playlistV2: rnd() < 0.9 ? { name: pick(["My List", "", " x ", undefined]), ownerV2: maybe({ data: { name: pick(["Bob", "", undefined]) } }), images: maybe({ items: [{ sources: img() }, { sources: img() }].slice(0, ri(3)) }),
    content: rnd() < 0.95 ? { items: Array.from({ length: ri(6) }, () => ({ itemV2: { data: trackData() } })), totalCount: pick([undefined, 10, 250, "x", 0]) } : undefined } : null } };
  call("spotParsePlaylist", { json: clean(j) }, () => W.parsePlaylistPage(j));
}
call("spotParsePlaylist", { json: {} }, () => W.parsePlaylistPage({}));
for (let i = 0; i < 150; i++) {
  const j = { data: { me: { library: rnd() < 0.95 ? { tracks: { items: Array.from({ length: ri(6) }, () => ({ track: { _uri: maybe(`spotify:track:${id22()}`, 0.7), data: pick([trackData(), trackData(), null]) } })), totalCount: pick([undefined, 3000, "x"]) } } : {} } } };
  call("spotParseLiked", { json: clean(j) }, () => W.parseLikedPage(j));
}
for (let i = 0; i < 150; i++) {
  const j = { data: { me: { libraryV3: rnd() < 0.95 ? { items: Array.from({ length: ri(8) }, () => ({ item: { _uri: maybe(pick([`spotify:playlist:${id22()}`, "spotify:playlist:x", `spotify:folder:${id22()}`])), data: { __typename: pick(["Playlist", "Playlist", "PseudoPlaylist", "Folder"]), name: pick(NAMES), ownerV2: maybe({ data: { name: pick(["Bob", ""]) } }), images: maybe({ items: [{ sources: img() }] }) } } })), totalCount: pick([undefined, 80, 3]) } : null } } };
  call("spotParseLibrary", { json: clean(j) }, () => W.parseLibraryPage(j));
}
for (const j of [{ data: { me: { profile: { name: "Bob" } } } }, { data: { me: { profile: { name: " ", username: "bob99" } } } }, { data: { me: { profile: {} } } }, { data: {} }, null, { data: { me: { profile: [] } } }])
  call("spotParseProfile", { json: clean(j) }, () => W.parseProfileName(j));

// embed
const embedHtml = (root, raw) => `<html><script id="__NEXT_DATA__" type="application/json">${raw ?? JSON.stringify(root)}</script></html>`;
for (let i = 0; i < 100; i++) {
  const root = { props: { pageProps: { state: { data: { entity: rnd() < 0.9 ? { name: pick(["Pl", "", undefined]), title: pick(["T", undefined]), subtitle: pick(["Bob", "", undefined]), coverArt: { sources: img() },
    trackList: Array.from({ length: ri(5) }, () => pick([{ title: pick(NAMES), uri: pick([`spotify:track:${id22()}`, "x", undefined]), subtitle: pick(["Arijit", "", undefined]), duration: pick([180000, 0, undefined, "x"]), isExplicit: pick([true, false, "true", undefined]) }, null, 5])) } : null },
    settings: maybe({ session: { accessToken: pick(["tok", " ", undefined, 5]) } }) } } } };
  const html = embedHtml(root); call("spotParseEmbed", { html }, () => W.parseEmbedPage(html));
}
for (const html of ["", "<html></html>", embedHtml(null, "{not json"), embedHtml({ props: {} })]) call("spotParseEmbed", { html }, () => W.parseEmbedPage(html));

// script values
const scriptWith = () => {
  let s = "var a=1;"; const n = ri(5);
  for (let i = 0; i < n; i++) s += `x={secret:${pick(["'", '"'])}${pick(["abc", "Ab\\x41\\u0042\\u{43}", "q\\'r", "a\\nb", "ä", "Z", "k\\\\k", "\\0\\v"])}${pick(["'", '"'])},version:${ri(100)}},`;
  return s;
};
for (let i = 0; i < 120; i++) { let s = scriptWith(); s = s.replace(/(['"])([^'"]*)(['"])/g, (m, a, b, c) => (rnd() < 0.8 ? `${a}${b}${a}` : m)); call("spotPlayerSecret", { script: s }, () => W.playerSecret(s)); }
for (const s of ["", "{secret:'a',version:1}{secret:'b',version:1}", "{secret:'a',version:2}{secret:'b',version:10}", "{secret:'a\\\nb',version:3}", "{secret:\"it's\",version:4}", "{secret:'x\\u{1F600}y',version:5}", "{secret:'x',version:007}"]) call("spotPlayerSecret", { script: s }, () => W.playerSecret(s));
const H = () => Array.from({ length: 64 }, () => "0123456789abcdef"[ri(16)]).join("");
for (let i = 0; i < 60; i++) {
  const op = pick(["fetchPlaylist", "libraryV3", "canvas"]);
  const sc = `a("${op}","query","${pick([H(), "zz", H().slice(1)])}")` + pick(["", ` ; b('${op}' , 'query' ,\n '${H()}')`, `'fetchPlaylist',"query","${H()}"`]);
  call("spotQueryHash", { script: sc, operation: op }, () => W.queryHash(sc, op));
}
for (const html of ["<script src=\"https://open.spotifycdn.com/cdn/build/web-player/web-player.abc123.js\"></script>", "x https://open.spotifycdn.com/cdn/build/web-player/web-player.zzz.js", "", "https://open.spotifycdn.com/cdn/build/web-player/web-player.12ab.js https://open.spotifycdn.com/cdn/build/web-player/web-player.99.js"])
  cases.push({ op: "spotPlayerScriptUrl", args: { html }, out: clean(W.playerScriptUrl(html)) });

// canvas
for (let i = 0; i < 100; i++) {
  const j = { data: { searchV2: { tracksV2: { items: Array.from({ length: ri(5) }, () => ({ item: { data: { uri: pick([`spotify:track:${id22()}`, "spotify:album:x", undefined]), name: pick(NAMES), artists: maybe(artistsOf()), albumOfTrack: maybe({ name: pick(["Al", ""]) }) } } })) } } } };
  cases.push({ op: "spotParseTrackSearch", args: { json: clean(j) }, out: clean(W.parseTrackSearch(j)) });
}
for (const url of ["https://c.scdn.co/a.mp4", "https://c.scdn.co/a.MP4?x=1", "https://c.scdn.co/a.mp4#f", "https://c.scdn.co/a.mp4x", "http://c.scdn.co/a.mp4", "https://c.scdn.co/a.jpg", "  https://c.scdn.co/a.mp4  ", "", undefined, 5])
  cases.push({ op: "spotParseCanvas", args: { json: { data: { trackUnion: { canvas: { url } } } } }, out: clean(W.parseCanvasAnswer({ data: { trackUnion: { canvas: { url } } } })) });
const hex = (b) => Buffer.from(b).toString("hex");
for (const uri of ["spotify:track:abc", "spotify:track:" + "x".repeat(200), ""]) cases.push({ op: "spotCanvazRequest", args: { trackUri: uri }, out: hex(W.canvazRequest(uri)) });
const enc = new TextEncoder();
const vi = (n) => { const o = []; for (; n > 0x7f; n >>>= 7) o.push((n & 0x7f) | 0x80); return [...o, n]; };
const ld = (f, b) => [(f << 3) | 2, ...vi(b.length), ...b];
const canvasMsg = (url, track, extra = []) => [...(url !== undefined ? ld(2, [...enc.encode(url)]) : []), ...(track !== undefined ? ld(5, [...enc.encode(track)]) : []), ...extra];
for (let i = 0; i < 150; i++) {
  const want = "spotify:track:" + id22();
  let bytes = [];
  const n = ri(4);
  for (let k = 0; k < n; k++) bytes.push(...ld(1, canvasMsg(pick(["https://v.scdn.co/a" + k + ".cnvs.mp4", "https://v.scdn.co/b.mp4", "http://v/x.mp4", "https://v/i.jpg", undefined, "https://v.scdn.co/é.mp4"]), pick([want, "spotify:track:other", undefined]), pick([[], [8, 5], [0x0d, 1, 2, 3, 4], [0x09, 1, 2, 3, 4, 5, 6, 7, 8]]))));
  if (rnd() < 0.2) bytes.push(...[0x08, 0x05]);
  if (rnd() < 0.15) bytes = bytes.slice(0, Math.max(0, bytes.length - ri(6)));
  if (rnd() < 0.1) bytes.push(0x1b);
  if (rnd() < 0.2) bytes.push(...enc.encode(" junk https://z.scdn.co/q.cnvs.mp4 tail\u0000"));
  const u8 = Uint8Array.from(bytes);
  cases.push({ op: "spotCanvazClip", args: { hex: hex(u8), trackUri: want }, out: clean(W.canvazClip(u8, want)) });
}
// totp
for (let i = 0; i < 60; i++) { const secret = pick(["abc", "Zxy!@#$%^&*()_+-=[]{}|;:,.<>?/0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ", "x".repeat(50), "ä", "é\u00ff"]) + (rnd() < 0.5 ? "q" : ""); const t = 1_700_000_000_000 + ri(1e10);
  cases.push({ op: "spotTotp", args: { secret, epochMs: t }, out: W.playerTotp(secret, t) }); }
fs.writeFileSync(OUT, JSON.stringify(cases));
console.log(cases.length);
