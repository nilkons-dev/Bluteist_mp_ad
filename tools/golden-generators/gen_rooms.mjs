// Golden for native/src/rooms.rs (src/lib/roomSync.ts + fitQueue of electron/rooms.ts): ORIGINAL bundled with esbuild.
// Usage: node gen_rooms.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_rooms_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/src/lib/roomSync";`);
const out = path.join(dir, "_rooms_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error" });
const R = await import(pathToFileURL(out).href);

let rs = 2024;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];
const ID = () => Array.from({ length: 11 }, () => "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"[ri(64)]).join("");
const CODE = () => Array.from({ length: 6 }, () => "ABCDEFGHJKMNPQRSTUVWXYZ23456789"[ri(31)]).join("");

for (const text of ["abc-234", " ABC234 ", "blutheist://room/ABC234", "BLUTHEIST://ROOM/abc-234/", "blutheist://room/ABC234//", "blutheist://room/", "ABC 234", "abc\u00a0234", "ABCDEF", "ABC0EF", "ABCIEF", "abc23", "abc2345", "ſbc234", "http://room/ABC234", "", "---", ...Array.from({ length: 30 }, () => pick([CODE(), CODE().toLowerCase(), "blutheist://room/" + CODE(), " " + CODE().slice(0, 3) + "-" + CODE().slice(3) + " "]))])
  cases.push({ op: "roomCodeIn", args: { text }, out: clean(R.roomCodeIn(text)) });

for (let i = 0; i < 150; i++) {
  const samples = Array.from({ length: ri(8) }, () => { const sent = 1_700_000_000_000 + ri(100000); return pick([{ sentAt: sent, receivedAt: sent + ri(300), serverMs: sent + ri(300) - 150 }, { sentAt: sent, receivedAt: sent - 5, serverMs: sent }, { sentAt: sent, receivedAt: sent + 10, serverMs: pick([null, "x"]) }, { sentAt: sent, receivedAt: sent + 11, serverMs: sent + 5.5 }]); });
  cases.push({ op: "roomClockOffset", args: { samples: clean(samples) }, out: clean(R.clockOffset(samples)) });
}
for (let i = 0; i < 100; i++) {
  const s = { positionMs: ri(300000), anchorMs: 1_700_000_000_000 + ri(10000), playing: rnd() < 0.7 }; const now = s.anchorMs + ri(20000) - 8000;
  cases.push({ op: "roomPosition", args: { ...s, serverNow: now }, out: clean(R.roomPosition(s, now)) });
}
const str = (n) => pick(["", "x", "é".repeat(n), "a".repeat(n + 1), 5, null, "Song"]);
const trk = () => pick([{ id: ID(), title: str(300), artist: str(300), duration: pick([0, 180, 180.5, -1, 86400, 86399.9, "x", null]), thumb: pick(["https://i/x.jpg", "http://i/x", "", "https://" + "a".repeat(2000), 5]), album: str(300), artistId: str(100), albumId: str(101), explicit: pick([true, false, "true"]) }, { id: "short" }, { id: ID() + "x" }, null, 5, "x", [], { id: ID(), title: "T" }, { id: "abc!defghij" }]);
for (let i = 0; i < 250; i++) { const v = trk(); cases.push({ op: "roomTrack", args: { v: clean(v) }, out: clean(R.roomTrack(v)) }); }
const state = () => ({ id: pick(["room1", "", "x".repeat(65), 5]), code: pick([CODE(), CODE(), "abc", "ABCDEFG", "ABC0EF"]), hostId: pick(["u1", "", null]), hostOnly: pick([true, false, "x"]), track: pick([undefined, null, trk()]),
  positionMs: pick([0, 1000, -1, 86400000, 86400001, "x", 5.5]), anchorMs: pick([1700000000000, -5, 9007199254740991, 9007199254740992]), playing: pick([true, false, 1]), seq: pick([0, 5, -1, 1e20, "1"]),
  queue: pick([undefined, "x", Array.from({ length: ri(130) }, trk)]),
  activity: pick([undefined, Array.from({ length: ri(25) }, () => pick([{ atMs: 5, text: "played" }, { atMs: -1, text: "x" }, { atMs: 5, text: "" }, { atMs: 5, text: "é".repeat(201) }, null, 3]))]),
  members: pick([undefined, Array.from({ length: ri(55) }, () => pick([{ userId: "u", name: "Bob", lastSeenMs: 5 }, { userId: "u", name: "Bob" }, { userId: "u", name: "" }, { userId: "u", name: "x".repeat(41) }, { userId: "", name: "a" }, { userId: "u", name: "B", lastSeenMs: -3 }, null]))]) });
for (let i = 0; i < 300; i++) { const v = rnd() < 0.05 ? pick([null, 5, "x", []]) : state(); if (rnd() < 0.5 && v && typeof v === "object") { v.id = "room1"; v.hostId = "u1"; if (rnd() < 0.8) { v.positionMs = ri(1000); v.anchorMs = 1700000000000; v.seq = ri(9); } } cases.push({ op: "roomState", args: { v: clean(v) }, out: clean(R.roomState(v)) }); }
// fitQueue, as in rooms.ts
function fitQueue(queue) { const fit = []; let bytes = 2; for (const song of queue.map(R.roomTrack)) { if (!song) continue; bytes += Buffer.byteLength(JSON.stringify(song)) + 1; if (fit.length >= R.MAX_ROOM_QUEUE || bytes > 120_000) break; fit.push(song); } return fit; }
for (let i = 0; i < 40; i++) { const q = Array.from({ length: ri(150) }, () => pick([{ id: ID(), title: "T".repeat(ri(300)), artist: "é".repeat(ri(300)), duration: ri(400) + 0.5, thumb: "https://x/" + "u".repeat(ri(2000)) }, null, { id: "bad" }])); cases.push({ op: "roomFitQueue", args: { queue: clean(q) }, out: clean(fitQueue(q)) }); }
fs.writeFileSync(OUT, JSON.stringify(cases));
console.log(cases.length);
