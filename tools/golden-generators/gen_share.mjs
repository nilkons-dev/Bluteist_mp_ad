// Golden for native/src/share.rs (ytLink.ts, playlistShare.ts, importSongs.ts, moodMix.ts): ORIGINAL bundled with esbuild.
// Usage: node gen_share.mjs <original app dir> <out.json>   (needs esbuild; stores/bridge are stubbed)
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const tmp = fs.mkdtempSync(path.join(process.cwd(), "_share-"));
const entry = path.join(tmp, "entry.ts");
fs.writeFileSync(entry, ["ytLink", "playlistShare", "importSongs", "moodMix"].map((f) => `export * from "${APP}/src/lib/${f}";`).join("\n"));
const out = path.join(tmp, "bundle.mjs");
const stubs = { name: "stubs", setup(b) {
  b.onResolve({ filter: /(stores\/(ui|library)|\.\/bridge|\.\/spotify)$/ }, (a) => ({ path: a.path, namespace: "stub" }));
  b.onLoad({ filter: /.*/, namespace: "stub" }, () => ({ contents: "export const useUI={}, useLibrary={}; export const requireBridge=()=>null; export const ipcMessage=()=>'';" }));
} };
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error", plugins: [stubs] });
const M = await import(pathToFileURL(out).href);

let rs = 77;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const many = (n, f) => Array.from({ length: n }, f);
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];
const add = (op, args, fn) => cases.push({ op, args: clean(args), out: clean(fn()) });
const ID = () => many(11, () => "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"[ri(64)]).join("");
const SP = [" ", " ", "  ", "\t", "\u00a0", "\u3000", "\u2028", "\u0085", "\ufeff", "\r"];
const WORD = () => pick(["Song", "গান", "Love", "é", "😀", "Video", "lyrical", "OFFICIAL", "-", "–", "—", "|", ",", ";", '"', "'", "(Live)", "3:45", "#", "feat.", "&", "x", "ſ", "İ", "\\", "\u0007", "<", "\n"]);
const text = (n = 5) => many(1 + ri(n), WORD).join(pick([...SP, ""]));

/* links */
const hosts = ["youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be", "youtube-nocookie.com", "WWW.YouTube.COM", "gaming.youtube.com", "example.com", "youtube.com.evil.com", "youtube.co", "user@youtube.com", "youtube.com:443", "youtube.com.", "xn--youtube.com", "yоutube.com"];
for (let i = 0; i < 900; i++) {
  const id = pick([ID(), ID(), ID().slice(0, 10), ID() + "a", "abc!defghij", ""]);
  const list = pick(["PL" + ID(), "RD" + ID(), "short", "a".repeat(80), "a".repeat(81), "bad id!!!!!!"]);
  const p = pick([`/watch?v=${id}`, `/watch?v=${id}&list=${list}`, `/watch?list=${list}`, `/playlist?list=${list}`, `/shorts/${id}`, `/embed/${id}?x=1`, `/live/${id}`, `/v/${id}`, `/${id}`, `?v=${id}`, `/?v=${id}&list=${list}`, `/WATCH?v=${id}`, `/channel/${id}?list=${list}`, `//watch//?v=%41${id.slice(1)}`, `/a/../watch?v=${id}`, `/watch#v=${id}`, "", "/"]);
  const raw = pick(["", "", "https://", "http://", "HTTPS://", "ftp://", " "]) + pick(hosts) + p + pick(["", "", " ", "\n", " x"]);
  add("shareYtLink", { raw }, () => M.parseYouTubeLink(raw));
}
for (const raw of ["", "   ", "youtube", "hello world youtube.com", "youtube.com/" + "a".repeat(600), "https://", "a.bc", "https://[::1]/", "youtu.be/", "http://youtube.com:99999/watch"])
  add("shareYtLink", { raw }, () => M.parseYouTubeLink(raw));

/* export */
const track = () => ({ id: pick([ID(), ID(), ID(), "local:abc", ID().slice(1)]), title: text(), artist: text(), album: pick([undefined, "", text()]), duration: pick([0, 1, 180, 180.5, 99.4, -1.5, 90000]), thumb: "x" });
for (let i = 0; i < 150; i++) {
  const args = { name: text(), tracks: many(ri(5), track) };
  add("shareJson", args, () => M.playlistToJson(args.name, clean(args.tracks)));
  add("shareM3u8", args, () => M.playlistToM3u8(args.name, clean(args.tracks)));
}

/* playlist files */
const jsonRow = () => pick([null, 5, "x", [], {}, { id: ID(), title: pick([text(), "", 5, "a".repeat(400), "😀".repeat(150)]), artist: pick([text(), "", null]), duration: pick([0, 12.5, "12", " 0x10 ", "1e3", "inf", "abc", "", true, false, null, -3, 90000, [5]].filter((v) => !Array.isArray(v))), album: pick([text(), "", undefined]) }, { id: "bad" }]);
for (let i = 0; i < 250; i++) {
  const doc = { format: pick(["bytune-playlist", "bytune-playlist", "other"]), version: 1, name: pick([text(), "  ", "", 5, "n".repeat(250)]), tracks: pick([many(ri(5), jsonRow), "x", undefined]) };
  const t = pick(["", "\ufeff", "  \n", "\u00a0"]) + JSON.stringify(doc, null, pick([0, 2])) + pick(["", "", "\n", "x"]);
  add("shareParseFile", { text: t, fallbackName: "Fallback" }, () => M.parsePlaylistFile(t, "Fallback"));
}
const m3uLine = () => pick(["#EXTM3U", `#PLAYLIST:${text()}`, "#PLAYLIST:   ", `#EXTINF:${pick([-1, 0, 200, "x", "-", 99999])},${text()} - ${text()}`, `#EXTINF:12 tvg="a",${text()}`, `#EXTINF:5, - ${text()}`, `#EXTINF:5,A - B`, "#EXTINF:5", `https://music.youtube.com/watch?v=${ID()}`, `https://youtu.be/${ID()}?t=1`, `/shorts/${ID()}`, `watch?list=1&v=${ID()}xyz`, "C:\\music\\a.mp3", "# comment", "", "  ", text()]);
for (let i = 0; i < 300; i++) {
  const t = pick(["", "\ufeff"]) + many(ri(10), m3uLine).join(pick(["\n", "\r\n"]));
  add("shareParseFile", { text: t, fallbackName: "F" }, () => M.parsePlaylistFile(t, "F"));
}

/* song lists */
const HEAD = ["Track Name", "Song", "song name", "Title", "Name", "Artist Name(s)", "Artists", "artist", "Album Name", "Album", "Duration (ms)", "duration_ms", "Track Duration (ms)", "Duration", "Length", "Added At", '"Title"', " TITLE "];
const cell = () => pick([text(3), "", "  ", '"a, b"', '"say ""hi"""', '"two\nlines"', '"open', "215000", "3:45", "1:02:03", "225", "3:", ":", "x:1", "0x10", "-5", "99999999", "A;B ; C", "1500.5"]);
for (let i = 0; i < 500; i++) {
  const n = 1 + ri(6);
  const rows = [many(n, () => pick(HEAD)).join(",")].concat(many(ri(6), () => many(pick([n, n, n - 1, n + 1]), cell).join(",")));
  const t = pick(["", "\ufeff", "\n"]) + rows.join(pick(["\n", "\r\n"]));
  add("shareSongList", { text: t }, () => M.parseSongList(t));
}
const songLine = () => pick([`${text(3)} - ${text(3)}`, `${text(2)}${pick(SP)}–${pick(SP)}${text(2)}`, `${pick(["1. ", "12) ", "- ", "* ", "• ", "  3.  ", "12345. "])}${text()}`, "# note", "", "  ", " - ", "A - ", text(), "x".repeat(320) + " - y"]);
for (let i = 0; i < 300; i++) {
  const t = many(ri(8), songLine).join(pick(["\n", "\r\n"]));
  add("shareSongList", { text: t }, () => M.parseSongList(t));
}
for (const t of ["https://open.spotify.com/playlist/abc", " HTTPS://OPEN.SPOTIFY.COM/x ", "http://spotify.link/AbC", "spotify:playlist:123", "spotify:user:bob:playlist:123", "SPOTIFY:PLAYLIST:1", "spotify:track:1", "https://open.spotify.com/", "https://open.spotify.com/a b", "ſpotify:playlist:1", "https://spotify.com/x", "x https://open.spotify.com/a"])
  add("shareSpotifyLink", { text: t }, () => M.isSpotifyLink(t));

/* mood mix */
const NAMES = ["Arijit Singh", "Arijit Singh, Shreya", "Taylor Swift", "Taylor Swift & Ed", "Coldplay", "", "AC/DC", "Tyler, The Creator", "Anupam Roy feat. X"];
const TITLES = ["Yellow", "Yellow (Official Video)", "Yellow - Lyrics Video", "Kesariya", "Kesariya | Brahmastra", "Loser", "Loser (Remix)", "Promotion", "The Trailer", "lyrical", "Song|Film", "गीत", "বাংলা গান", "", "Jukebox hits", "video song"];
for (const t of TITLES) add("shareUploadTitle", { title: t }, () => M.isUploadTitle(t));
for (let i = 0; i < 200; i++) {
  const pool = many(5 + ri(30), (_, k) => ({ id: "id" + k, title: pick(TITLES), artist: pick(NAMES), duration: 100, thumb: "t", ...(rnd() < 0.1 ? { episode: true } : {}) }));
  const lists = many(ri(5), () => many(ri(25), () => pick(pool)));
  const size = pick([undefined, 0, 1, 5, 60]);
  add("shareBuildMix", { lists, size }, () => M.buildMix(lists, size));
}

fs.writeFileSync(OUT, JSON.stringify(cases));
fs.rmSync(tmp, { recursive: true, force: true });
console.log(cases.length);
