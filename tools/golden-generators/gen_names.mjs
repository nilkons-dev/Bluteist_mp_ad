import * as L from "./lyrics_g.mjs";
import fs from "node:fs";
const rows = fs.readFileSync("names_log.jsonl", "utf8").trim().split("\n").map((l) => JSON.parse(l));
const titles = [...new Set(rows.flatMap((r) => [r.name, r.q.title]))];
const artists = [...new Set(rows.flatMap((r) => [r.artist, r.q.artist]))];
const extra = ["Song (Official Video)", "Song [Lyrics]", "A - Song - Official Video HD", "Video Games", "周杰倫 - 告白氣球 歌詞", "GANGNAM STYLE(강남스타일) M/V",
  "Song (feat. X) (Sped Up Version)", "Song (Lo-Fi)", "Song（Live版）", "Song (粤语版)", "Song (唱片版)", "Song (Versión en Español)", "Song (Hype Intro)",
  "  Song   -  Lyrics (HD) ", "Tom &amp; Jerry", "A | B | C", "Song ft. X - Live", "X x Y - Song", "", "   "];
const extraA = ["Artist - Topic", "Unknown artist", "A & B & C", "Earth, Wind & Fire", "Tyler, The Creator", "A x B", "A、B", "Ed Sheeran (艾德·希兰)", "(G)I-DLE", "X (Cover)", "Y (Ft. A & B)", "", "Various Artists"];
const T = [...titles, ...extra], A = [...artists, ...extraA];
const cases = [];
const op = (o, a, out) => cases.push({ op: o, a, out });
for (const t of T) {
  op("cleanTitle", [t], L.cleanTitle(t)); op("queryTitle", [t], L.queryTitle(t)); op("searchTitle", [t], L.searchTitle(t));
  op("plainWords", [t], L.plainWords(t));
  for (const p of [false, true]) op("recordingName", [t, p], L.recordingName(t, p));
}
for (const a of A) { op("searchArtist", [a], L.searchArtist(a)); op("creditForms", [a], L.creditForms(a)); op("artistNames", [a], L.artistNames(a)); }
for (const [r, s] of [[0, 0], [100, 0], [0, 100], [100, 108], [100, 112], [100, 120], [300, 330], [300, 323]]) op("withinTolerance", [r, s], L.withinTolerance(r, s));
// every logged case, plus a cross product of names x queries (artist from the same rows)
const q0 = rows.map((r) => r.q);
for (const r of rows) cases.push({ op: "names", a: [r.name, r.artist, r.q, r.check], out: r.out });
for (let i = 0; i < rows.length; i++) for (let j = 0; j < rows.length; j += 3) {
  const a = [rows[i].name, rows[i].artist, q0[j], j % 2 ? { plainText: true } : { length: 200 }];
  cases.push({ op: "names", a, out: L.namesRecording(...a) });
}
fs.writeFileSync("names.json", JSON.stringify(cases));
console.log(cases.length, "cases;", cases.filter((c) => c.op === "names" && c.out).length, "true");
