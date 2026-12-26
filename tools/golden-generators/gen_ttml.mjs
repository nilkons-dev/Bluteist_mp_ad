import * as L from "./lyrics_g2.mjs";
import fs from "node:fs";
let seed = 12345; const rnd = () => (seed = (seed * 1664525 + 1013904223) >>> 0) / 4294967296; const pick = (a) => a[Math.floor(rnd() * a.length)];
const base = JSON.parse(fs.readFileSync("ttml_log.json")).ttml; const harvested = [...new Set(base)];
const T = (body, head = "") => `<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><head>${head}</head><body><div>${body}</div></body></tt>`;
const hand = [
  T(`<p begin="0:01.000" end="0:03.500" itunes:key="L1"><span begin="0:01.000" end="0:01.500">Hel</span><span begin="0:01.500" end="0:02.000">lo</span> <span begin="0:02.000" end="0:03.500">world</span></p>`),
  T(`<p begin="1.5s" end="800ms">plain line &amp; more &#x263A; &#65;</p><p begin="12" end="2">second</p>`),
  T(`<p begin="01:02:03.5"><span begin="1" end="2">a</span><span begin="2" end="3">b</span></p>`),
  T(`<p begin="5"><span begin="5" end="6">main</span><span ttm:role="x-bg"><span begin="5.5" end="6.5">(back</span><span begin="6.5" end="7">ing)</span></span></p>`),
  T(`<p begin="5"><span ttm:role="x-bg"><span begin="5.5" end="6.5">only</span> <span begin="6.5" end="7">bg</span></span></p>`),
  T(`<p begin="3" ttm:role="x-translation">skip me</p><p begin="4"><span begin="4" end="5">x</span><span ttm:role="x-translation" begin="4" end="5">trans</span></p>`),
  T(`<p begin="1" itunes:key="a"><span begin="1" end="2">東京</span></p><p begin="3" itunes:key="b"><span begin="3" end="4">大阪</span></p>`, `<metadata><iTunesMetadata><transliterations><transliteration xml:lang="ja-Latn"><text for="a"><span>Tokyo</span></text><text for="b"><span>Osaka &amp; co</span></text><text for="a">Tokyo2</text></transliteration></transliterations></iTunesMetadata></metadata>`),
  T(`<p begin="1"><span begin="1" end="2">a</span><br/><span begin="2" end="3">b</span></p>`),
  T(`<p begin="1"><span begin="1" end="2">a</span><spanx>zz</spanx><span begin="2" end="3">b</span></p>`),
  T(`<p begin="1"/><p begin="2">two</p>`),
  T(`<p begin="1"><span begin="1" end="2"/>x<span begin="2" end="3">y</span></p>`),
  T(`<p begin="x"> bad time</p><p begin="9">  </p><p begin="10">ok</p>`),
  T(`<p begin="1"><span begin="1" end="2">一</span><span begin="2" end="3">二</span><span begin="3" end="4">三</span></p>`),
  T(`<p begin="1"><span begin="1" end="2"> a</span><span begin="2" end="3">b </span><span begin="3" end="1">c</span></p>`),
  T(`<pé begin="1">x</pé><pé begin="2">y</p>`),
  T(`<p begin="2"><span begin="2" end="3">one</span> </p><p begin="1"><span begin="1" end="2">zero</span></p>`),
  `<p begin="1">no tt wrapper</p>`, ``, `<tt></tt>`,
];
const muts = [];
const all0 = [...harvested, ...hand];
for (let i = 0; i < 500; i++) {
  let s = pick(all0); const n = 1 + Math.floor(rnd() * 3);
  for (let k = 0; k < n; k++) {
    const a = Math.floor(rnd() * s.length), b = Math.min(s.length, a + 1 + Math.floor(rnd() * 12));
    const m = Math.floor(rnd() * 6);
    if (m === 0) s = s.slice(0, a) + s.slice(b);
    else if (m === 1) s = s.slice(0, a) + pick(["&amp;", "&#x41;", "&lt;", " ", "\n", " ", "　", "</span>", "<span>", "<br/>", '<span begin="1" end="2">', "﻿"]) + s.slice(a);
    else if (m === 2) s = s.replace(/begin="[^"]*"/, `begin="${pick(["1", "0:02.5", "800ms", "abc", "1:2:3:4", "", "5s"])}"`);
    else if (m === 3) s = s.replace(/<\/span>/, "");
    else if (m === 4) s = s.slice(0, a) + s.slice(a, b).toUpperCase() + s.slice(b);
    else s = s.replace(/ttm:role="[^"]*"/, `x-role="${pick(["x-bg", "x-roman", "x-translation", "x-other"])}"`);
  }
  muts.push(s);
}
const ttmlCases = [...harvested, ...hand, ...muts];
const ttml = ttmlCases.map((s) => { try { return L.parseTtml(s); } catch (e) { return { __err: String(e) }; } });
// provider payloads
const lrc = "[00:01.00]one\n[00:05.50]two\n[00:20.00]three";
const enh = "[00:01.00]<00:01.00>a <00:01.50>b\n[00:03.00]<00:03.00>c";
const kar = "[1000,500](1000,200)he(1200,300)llo\n[2000,500]x(2000,250)y(2250,250)";
const flat = "[00:00.00]just\n[00:00.00]text";
const ttml1 = hand[0];
const any = [
  lrc, enh, kar, flat, "plain\nlines\n[ar:Someone]\n[ti:Song]\nmore", "", "   ", "﻿" + lrc, "```\n" + lrc + "\n```", "```lrc\n" + lrc + "\n```", "```\n```", "```", "123", "true", "null", '"quoted"', "[]", "{}", "<html>no</html>", "Lyrics not found", "error", "lyrics unavailable here",
  JSON.stringify({ lyrics: lrc }), JSON.stringify({ data: { lrc } }), JSON.stringify({ isError: true, lyrics: lrc }), JSON.stringify({ ok: false, lyrics: lrc }), JSON.stringify({ error: "nope", lyrics: lrc }), JSON.stringify({ error: false, lyrics: lrc }), JSON.stringify({ error: "", lyrics: lrc }), JSON.stringify({ error: "false", lyrics: lrc }), JSON.stringify({ error: 0, lyrics: lrc }),
  JSON.stringify({ metadata: { text: lrc } }), JSON.stringify({ lines: [lrc.split("\n")[0], lrc.split("\n")[1]] }), JSON.stringify([{ text: "a" }, { text: "b" }]),
  JSON.stringify({ ttml: ttml1 }), JSON.stringify({ content: ttml1.replace(/</g, "&lt;").replace(/>/g, "&gt;") }), ttml1.replace(/</g, "&lt;").replace(/>/g, "&gt;"), ttml1, JSON.stringify({ result: JSON.stringify({ lyrics: lrc }) }),
  JSON.stringify({ lyrics: "{not json}" }), JSON.stringify({ lyrics: "[also not" }), JSON.stringify({ a: 1 }), JSON.stringify({ lyrics: null, text: "t" }), JSON.stringify({ lyrics: "  ", content: "c" }),
  JSON.stringify({ response: { response: { response: { response: { response: { response: { response: { lyrics: "deep" } } } } } } } }),
  ...harvested.map((h) => h), ...harvested.map((h) => JSON.stringify({ ttml: h })),
  "[ar:x]\n[ti:y]", "[ar:x]\nreal line", "line1\r\nline2\r\n\r\nline3", "a [x:y] b", "<tt>broken", 'xmlns="http://www.w3.org/ns/ttml" <p begin="1">x</p>', "  <not lrc", "Error 404",
];
const anyOut = any.map((s) => { try { return L.parseProviderAny(s) ?? null; } catch (e) { return { __err: String(e) }; } });
// toResult / gaps on synthetic lines
const lineSets = [
  [], [{ time: 0, text: "a" }, { time: 0, text: "b" }], [{ time: 0, text: " " }], [{ time: 1, text: "a" }, { time: 2, text: "b" }, { time: 30, text: "c" }],
  [{ time: 1, text: "a", end: 3 }, { time: 20, text: "b" }, { time: 21, text: "c", words: [{ start: 21, end: 40, text: "c" }] }, { time: 60, text: "d" }],
  [{ time: 0, text: "w", words: [{ start: 0, end: 1, text: "w" }] }, { time: 9, text: "z" }], [{ time: 0, text: "w", words: [] }], [{ time: 0, text: "a" }, { time: 4.9999, text: "b" }, { time: 15, text: "c" }],
];
const toRes = lineSets.map((ls) => ({ in: ls, out: L.toResult("src", ls), gaps: L.withInstrumentalGaps(ls) }));
fs.writeFileSync("ttml.json", JSON.stringify({ ttmlIn: ttmlCases, ttmlOut: ttml, anyIn: any, anyOut, toRes }));
console.log(ttmlCases.length, "ttml;", ttml.filter((x) => Array.isArray(x) && x.length).length, "non-empty;", ttml.filter((x) => x.__err).length, "errs;", any.length, "any;", anyOut.filter((x) => x).length, "non-null;", anyOut.filter((x) => x?.__err).length, "errs");
