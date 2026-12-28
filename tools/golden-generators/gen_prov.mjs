import * as L from "./lyrics_g2.mjs";
import fs from "node:fs";
let seed = 777; const rnd = () => (seed = (seed * 1664525 + 1013904223) >>> 0) / 4294967296; const pick = (a) => a[Math.floor(rnd() * a.length)];
const safe = (fn) => { try { const r = fn(); return r === undefined ? null : r; } catch (e) { return { __err: String(e) }; } };
// ---- LyricsPlus
const syl = (t, d, text) => ({ time: t, duration: d, text });
const plusCases = [
  { lyrics: [{ time: 1000, duration: 2000, text: "Hello world", syllabus: [syl(1000, 500, "Hel"), syl(1500, 500, "lo "), syl(2000, 1000, "world")] }] },
  { lyrics: [{ time: 1000, syllabus: [syl(1000, 500, "你"), syl(1500, 500, "好"), syl(2000, 500, "吗")] }] },
  { lyrics: [{ time: 500, text: "  plain  ", duration: 1500 }, { time: 100, text: "first" }, { time: 4000, text: "  " }, { text: "no time" }] },
  { lyrics: [{ time: "1500", duration: "500", syllabus: [syl("1500", "500", "a ")] }, { time: null, text: "x" }] },
  { lyrics: [{ time: 0, syllabus: [syl(null, 5, "a "), syl(10, 5, "  "), { time: 10, text: 5 }, syl(20, null, "b ")] }] },
  { lyrics: [{ time: 3000, syllabus: [syl(1000, 500, "early "), syl(1500, 100, "bird")] }] },
  { lyrics: [{ time: 1000, duration: 0, text: "zero" }, { time: 2000, duration: -5, text: "neg" }, { time: 3000, duration: "x", text: "str" }] },
  { lyrics: [] }, { lyrics: null }, {}, { lyrics: "nope" }, { lyrics: [{ time: 1000, syllabus: [syl(1000, 100, "a"), syl(1100, 100, "b "), syl(1200, 100, "c")] }] },
  { lyrics: [{ time: 1, syllabus: [syl(1000, 1, "x "), syl(2000, 1, "y　"), syl(3000, 1, "z")] }] },
];
const plus = plusCases.map((c) => safe(() => L.parsePlusResponse(c)));
// ---- Pax
const pw = (t, text) => ({ timestamp: t, text });
const pax = [
  { data: { content: [{ timestamp: 1000, text: [pw(1000, "He"), pw(1500, "llo"), pw(2000, " ")] }, { timestamp: 4000, text: [pw(4000, "Next")] }] } },
  [{ a: 1 }, { content: [{ timestamp: 10, text: [pw(10, "x")] }] }],
  { content: [{ timestamp: null, text: [] }], inner: { content: [{ timestamp: 5, text: [pw(5, "deep")] }] } },
  { content: [{ timestamp: 1000, text: "notarray" }, { timestamp: 2000, text: [pw("3", "bad"), pw(2500, "ok")] }] },
  { content: [{ timestamp: 3000, text: [pw(2000, "early")] }, { timestamp: 1000, text: [pw(1000, "first"), pw(1200, "  "), pw(1400, "w")] }] },
  { "10": { content: [{ timestamp: 1, text: [pw(1, "ten")] }] }, "2": { content: [{ timestamp: 2, text: [pw(2, "two")] }] }, z: 1 },
  { content: [] }, {}, null, "str", 5, { content: [{ x: 1 }] }, { content: [{ timestamp: 1000, text: [] }] },
];
const paxOut = pax.map((c) => safe(() => L.parsePaxStructured(c)));
// ---- KuGou
const Q = (title, artist, duration = 200) => ({ id: "x", title, artist, duration });
const body = "[00:10.00]First line\n[00:15.00]Second line\n[00:20.00]Third line\n[00:30.00]Fourth line";
const kug = [
  [body, Q("Song", "Artist"), false, null],
  ["[00:00.00]Song - Artist\n[00:01.00]词：Someone\n[00:02.00]曲：Other\n" + body, Q("Song", "Artist"), false, null],
  ["[00:00.00]Other Song - Other Artist\n" + body, Q("Song", "Artist"), false, null],
  ["[00:00.00]Artist - Song\n" + body, Q("Song", "Artist"), true, 200],
  ["[ti:Song]\n[ar:Artist]\n" + body, Q("Song", "Artist"), true, null],
  ["[ti:Else]\n[ar:Artist]\n" + body, Q("Song", "Artist"), false, null],
  ["[TI:Song]\r\n[AR:Artist]  \r\n" + body, Q("Song", "Artist"), true, 199],
  [body, Q("Song", "Artist"), true, null],
  ["[00:00.00]纯音乐，请欣赏\n[00:05.00]纯音乐", Q("Song", "Artist"), false, null],
  ["[00:01.00]  \n[00:02.00]純音樂", Q("Song", "Artist"), false, null],
  ["[00:00.00]Song - Artist\n[00:01.00]Lyrics by: Someone\n[00:02.00]Real\n[00:03.00]Composer：Other", Q("Song", "Artist"), false, null],
  ["[00:00.00]Song - Artist", Q("Song", "Artist"), false, null], ["", Q("a", "b"), false, null], ["no stamps\nat all", Q("a", "b"), false, null],
  ["[00:05.00]Title - Singer\n[00:06.00]x\n[00:07.00]y", Q("Title", "Singer", 0), true, null],
  ["[00:03.00]Late - Name\n[00:06.00]x\n[00:07.00]y", Q("Late", "Name"), true, null],
  ["[00:00.00]A - B - C\n[00:06.00]x", Q("A - B", "C"), true, null],
  ["[00:00.00]词曲：A\n[00:01.00]作词 : B\n[00:02.00]line\n[00:03.00]制作人：C", Q("t", "a"), false, null],
  ["[00:00.00]" + "x".repeat(41) + "：y\n[00:01.00]" + "y".repeat(40) + "：z\n[00:02.00]real", Q("t", "a"), false, null],
  ["[00:00.00]\u{1F600}".repeat(1) + "\u{1F600}".repeat(20) + "：k\n[00:02.00]real", Q("t", "a"), false, null],
];
const kugOut = kug.map(([lrc, q, must, len]) => safe(() => L.kugouLines(lrc, q, must, len)));
// head/tail credits for strip
const stripIn = [body, "[00:00.00]词：A\n[00:01.00]曲：B\n" + body, body + "\n[01:00.00]Producer: X", "[00:00.00]a: b\n[00:01.00]c: d\n[00:02.00]e: f", "[00:00.00]only", "", Array.from({ length: 40 }, (_, i) => `[00:${String(i).padStart(2, "0")}.00]credit: ${i}`).join("\n"), "junk\n[00:01.00]x\r\n[00:02.00]y: z\r\n[00:03.00]w"];
const strip = stripIn.map((s) => safe(() => L.kugouStripCredits(s)));
// ---- LRCLIB
const rec = (trackName, artistName, duration, synced, plain) => ({ trackName, artistName, duration, ...(synced !== undefined ? { syncedLyrics: synced } : {}), ...(plain !== undefined ? { plainLyrics: plain } : {}) });
const S3 = "[00:01.00]a\n[00:02.00]b\n[00:03.00]c"; const S1 = "[00:01.00]a";
const lrclib = [
  [[rec("Song", "Artist", 200, S3), rec("Song", "Artist", 230, S3), rec("Other", "X", 200, S3)], Q("Song", "Artist", 201)],
  [[rec("Song", "Artist", 100, S3), rec("Song", "Artist", 260, S3)], Q("Song", "Artist", 200)],
  [[rec("Song", "Artist", 100, S3)], Q("Song", "", 200)], [[rec("Song", "Artist", 100, S3)], Q("Song", "Artist", 0)], [[rec("Song", "", 100, S3)], Q("Song", "", 0)],
  [[rec("Song", "Artist", null, S3), rec("Song", "Artist", 205, S3)], Q("Song", "Artist", 200)], [[rec("Song", "Artist", 0, S3), rec("Song", "Artist", 4, S3)], Q("Song", "Artist", 200)],
  [[rec("Song", "Artist", "200", S3)], Q("Song", "Artist", 200)], [[rec("Song", "Artist", 200, S1, "plain text")], Q("Song", "Artist", 200)], [[rec("Song", "Artist", 200, S1)], Q("Song", "Artist", 200)],
  [[rec("Song", "Artist", 200, "   ", "plain")], Q("Song", "Artist", 200)], [[rec("Song", "Artist", 200, "no stamps")], Q("Song", "Artist", 200)], [[], Q("a", "b")], [{}, Q("a", "b")], [null, Q("a", "b")],
  [[rec(5, "Artist", 200, S3)], Q("5", "Artist", 200)], [[{ syncedLyrics: S3 }], Q("Song", "Artist", 200)], [[rec("Song (Live)", "Artist", 200, S3), rec("Song", "Artist", 210, S3)], Q("Song", "Artist", 200)],
  [[rec("Song", "Artist", 200.5, S3), rec("Song", "Artist", 199.5, S3)], Q("Song", "Artist", 200.5)], [[rec("Song", "Artist", 200, S3)], Q("Song", "Artist", 2.5)],
];
const lrclibOut = lrclib.map(([r, q]) => safe(() => L.pickLrclibSearchHit(r, q)));
const recs = [rec("a", "b", 1, S3, "p"), rec("a", "b", 1, S1, "p"), rec("a", "b", 1, S1), rec("a", "b", 1, undefined, "p"), rec("a", "b", 1, "", ""), rec("a", "b", 1, "  ", "  x  "), {}, null, rec("a", "b", 1, "garbage", "pl")];
const recOut = recs.map((r) => safe(() => L.lyricsFromLrclibRecord(r)));
fs.writeFileSync("providers.json", JSON.stringify({ plusIn: plusCases, plus, paxIn: pax, paxOut, kug: kug.map(([lrc, q, must, len]) => ({ lrc, q, must, len })), kugOut, stripIn, strip, lrclib: lrclib.map(([r, q]) => ({ r, q })), lrclibOut, recs, recOut }));
const c = (a) => a.filter((x) => x && !x.__err).length; const e = (a) => a.filter((x) => x && x.__err).length;
console.log("plus", c(plus), e(plus), "pax", c(paxOut), e(paxOut), "kug", c(kugOut), e(kugOut), "strip", strip.length, "lrclib", c(lrclibOut), e(lrclibOut), "rec", c(recOut), e(recOut));
