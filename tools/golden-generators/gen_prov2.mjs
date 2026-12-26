import * as L from "./lyrics_g2.mjs";
import fs from "node:fs";
const safe = (fn) => { try { const r = fn(); return r === undefined ? null : r; } catch (e) { return { __err: String(e) }; } };
const Q = (title, artist, duration = 200, album = "") => ({ id: "x", title, artist, album, duration });
const hit = (title, artist, album, duration, isrc = "USUM71703861") => ({ isrc, title, artist, album, duration });
const hitsets = [
  [[hit("Song", "Artist", "Album", 200), hit("Song", "Artist", "Other", 199), hit("Song", "Artist", "Album", 203)], Q("Song", "Artist", 200, "Album")],
  [[hit("Song", "Artist", "Album - Single", 200), hit("Song", "Artist", "Other", 200)], Q("Song", "Artist", 200, "Album")],
  [[hit("Song", "Artist", "A", 210)], Q("Song", "Artist", 200)], [[hit("Song", "Artist", "A", 200, "bad")], Q("Song", "Artist", 200)], [[hit("Song", "Artist", "A", undefined)], Q("Song", "Artist", 200)],
  [[hit("Song", "Artist", "A", 200)], Q("Song", "", 0)], [[hit("Song", "Artist", "A", 200)], Q("Song", "Artist", 0)], [[hit("Despacito", "Luis Fonsi", "Despacito (Versión Pop) - Single", 229)], Q("Despacito", "Luis Fonsi", 229, "Despacito (Versión Pop) - Single")],
  [[hit("Despacito (Versión Pop)", "Luis Fonsi", "Despacito (Versión Pop) - EP", 229)], Q("Despacito", "Luis Fonsi", 229, "Despacito (Versión Pop) - EP")],
  [[hit("Song", "Artist", "A", "201")], Q("Song", "Artist", 200)], [[null, hit("Song", "Artist", "A", 200)], Q("Song", "Artist", 200)], [{}, Q("Song", "Artist")], [[], Q("Song", "Artist")], [[hit("Song", "Artist", "A", 200, " ususm71703861 ")], Q("Song", "Artist", 200)],
  [[hit("Song", "Artist", "A", 198), hit("Song", "Artist", "A", 201), hit("Song", "Artist", "A", 200.5)], Q("Song", "Artist", 200)],
];
const hitOut = hitsets.map(([h, q]) => safe(() => L.pickLrcRedHit(h, q)));
const row = (track_name, artist_name, album_name, duration, timing_type = "word", isrc = "USUM71703861", lyricsUrl = "http://x") => ({ isrc, lyricsUrl, track_name, artist_name, album_name, duration, timing_type });
const rowsets = [
  [[row("Song", "Artist", "Album", "200"), row("Song", "Artist", "Album", "200", "line")], Q("Song", "Artist", 200, "Album")],
  [[row("Song", "Artist", "Album", "200", "line"), row("Song", "Artist", "Other", "200", "word")], Q("Song", "Artist", 200, "Album")],
  [[row("Song", "Artist", "A", "190")], Q("Song", "Artist", 200)], [[row("Song", "Artist", "A", "190")], Q("Song", "Artist", 200, "")],
  [[row("Song", "Artist", "A", "190")], Q("Song", "Artist", 200, "A")], [[row("Song", "Artist", "A", "250")], Q("Song", "Artist", 200)],
  [[row("Song", "Artist", "A", "200", "none")], Q("Song", "Artist", 200)], [[row("Song", "Artist", "A", "200", "word", "USUM71703861", "")], Q("Song", "Artist", 200)], [[row("Song", "Artist", "A", "200", "word", "xx")], Q("Song", "Artist", 200)],
  [[row("Song", "Artist", "A", 200)], Q("Song", "Artist", 0)], [[row("Song", "Artist", "A", "200")], Q("Song", "", 0)], [[row("Song", "Artist", "A", undefined)], Q("Song", "Artist", 200)],
  [[row("Song", "Artist", "A", "201.5"), row("Song", "Artist", "A", "199.2"), row("Song", "Artist", "A", "200.1")], Q("Song", "Artist", 200)], [[null], Q("Song", "Artist")], [{}, Q("a", "b")],
  [[row("Song (Live)", "Artist", "A", "200"), row("Song", "Artist", "A", "202")], Q("Song", "Artist", 200)],
];
const rowOut = rowsets.map(([r, q]) => safe(() => L.pickLrcRedRow(r, q)));
const docs = ["USUM71703861", " usum71703861 ", "USUM7170386", "US-UM7-17-03861", "", null, undefined, "usum71703861x", "ÜSUM71703861"].map((s) => safe(() => L.lrcRedDocument(s)));
const track = (trackName, artistName, trackLength) => ({ trackId: 1, trackName, artistName, trackLength, hasSubtitles: 1, hasRichsync: 1 });
const mxIn = [[track("Song", "Artist", 200), "Song", "Artist", 200], [track(" SONG ", " artist ", 202), "song", "ART", 200], [track("Song (Live)", "Artist X", 203), "Song", "Artist", 200], [track("Other", "Z", 300), "Song", "Artist", 200], [track("Song", "Artist", null), "Song", "Artist", 200], [track("Song", "Artist", 0), "Song", "Artist", 200], [track("Song", "Artist", 207), "Song", "", 200], [track("a", "b", 211), "", "", 200], [track("Song", "Artist", 195), "Song", "Artist", 0], [track("Song", "Artist", 197), "Song", "Artist", 200], [track("İstanbul", "ÇAĞRI", 100), "istanbul", "çağrı", 100], [track("ΣΑΣ", "x", 1), "σας", "x", 1]];
const mx = mxIn.map(([t, a, b, c]) => L.mxScore(t, a, b, c));
const rs = (ts, te, l, x) => ({ ts, te, l, x });
const richIn = [
  JSON.stringify([rs(1, 3, [{ c: "Hel", o: 0 }, { c: "lo ", o: 0.5 }, { c: "world", o: 1.2 }], "Hello world")]),
  JSON.stringify([rs(1, 3, [{ c: " a", o: 0 }, { c: "b ", o: 0.4 }, { c: " c", o: 1 }, { c: "", o: 1.5 }, { c: "d", o: 1.6 }])]),
  JSON.stringify([rs("2", "4", [{ c: "x", o: "0.1" }, { c: "y", o: "bad" }]), rs(0, 0, [], "empty-words"), rs(5, 5, [{ c: "z", o: 0 }]), rs(null, null, null, null), null, 5, "s", rs(1, 0.5, [{ c: "w", o: 9 }])]),
  JSON.stringify([rs(10, 12, [{ c: "a", o: 0 }, { c: "b", o: 5 }, { c: "c", o: -1 }])]), JSON.stringify([rs(3, 4, [{ c: "one two", o: 0 }], "  ")]), JSON.stringify([rs(3, 4, [{ c: "q", o: 0 }], 42)]),
  JSON.stringify([rs(9, 10, [{ c: "late", o: 0 }]), rs(1, 2, [{ c: "early", o: 0 }])]), "not json", "{}", "[]", "null", JSON.stringify([rs(1, 2, [0, { c: "a", o: 0 }, null, { c: "b", o: 0.5 }])]),
];
const rich = richIn.map((b) => safe(() => L.parseMusixmatchRichSync(b)));
const sub = (text, total) => ({ text, time: { total } });
const subIn = [JSON.stringify([sub("a", 1.5), sub("  ", 2), sub("b", 61.234), sub("c", 3599.9996), sub("d", 0), { text: "e" }, { text: null }, sub(5, 7), { text: "f", time: { total: "12.5" } }, sub("neg", -1.5), sub("big", 6000)]), "[]", "oops", "{}", JSON.stringify([sub(" ", 1)]), JSON.stringify([sub("z", 0.0005), sub("y", 0.0015)])];
const subOut = subIn.map((b) => safe(() => L.mxSubtitleToLrc(b)));
const cq = ["Song (feat. X)", "Song [Official Video]", "Song Official Music Video", "Song | Artist", "Song prod. by Y", "Song ♪ ★ Name", "【MV】Song", "(Official)", "", "  ", "Song (Lyrical Video) HD Video", "Some Produced By Person\nline2", "Song (from \"Film\")", "Song  (  remix )  ", "SONG OFFICIAL AUDIO", "4K Video Song", "Rock & Roll ~ _ Part", "Prod. Mix", "Song (Official Video) | Label | X"];
const cqOut = cq.map((s) => L.geniusCleanQuery(s));
const cand = (title, artistNames, path, url) => ({ title, artistNames, path, url });
const gs = [
  [[cand("Song", "Artist", "/artist-song-lyrics", "u1"), cand("Song (Translation)", "Artist", "/artist-song-translation", "u2")], "Song", "Artist", Q("Song", "Artist")],
  [[cand("Song", "Artist & Other", "/x", "u1"), cand("Song", "Artist", "/y", "u2")], "Song", "Artist", Q("Song", "Artist")],
  [[cand("Song Tracklist", "Artist", "/song-tracklist", "u1")], "Song", "Artist", Q("Song", "Artist")], [[cand("Other", "Z", "/o", "u")], "Song", "Artist", Q("Song", "Artist")], [[], "Song", "Artist", Q("Song", "Artist")],
  [[cand("Song", "Artist", "/song-türkçe-çeviri", "u1")], "Song", "Artist", Q("Song", "Artist")], [[{ title: "Song", artistNames: "Artist", path: "/p" }], "Song", "Artist", Q("Song", "Artist")], [[cand("song", "artist", "/p", "u9")], "SONG", "ARTIST", Q("Song", "Artist")],
  [[cand(5, null, null, 7)], "5", "", Q("5", "")], [[cand("Song (Slowed)", "Artist", "/p", "u1")], "Song", "Artist", Q("Song", "Artist")], [[cand("Hello", "Adele", "/a", "u1"), cand("Hello", "Someone Else", "/b", "u2")], "Hello", "Adele", Q("Hello", "Adele")],
  [[cand("Song", "Artist", "/p-album-art", "u1")], "Song", "Artist", Q("Song", "Artist")],
];
const gsOut = gs.map(([c, t, a, q]) => safe(() => L.geniusBestMatch(c, t, a, q)));
const emb = ["[00:01.00]a\n[00:02.00]b", "[00:01.00]<00:01.00>a <00:01.50>b", "plain text only", "", "[00:01.00]  \n[00:02.00]", "[00:00.00]x\n[00:00.00]y", "[ar:x]\n[00:05.00]line"];
const embOut = emb.map((s) => safe(() => L.embeddedLrc2(s)));
fs.writeFileSync("providers2.json", JSON.stringify({ hitsets: hitsets.map(([h, q]) => ({ h, q })), hitOut, rowsets: rowsets.map(([r, q]) => ({ r, q })), rowOut, docs, docIn: ["USUM71703861", " usum71703861 ", "USUM7170386", "US-UM7-17-03861", "", null, null, "usum71703861x", "ÜSUM71703861"], mxIn, mx, richIn, rich, subIn, subOut, cq, cqOut, gs: gs.map(([c, t, a, q]) => ({ c, t, a, q })), gsOut, emb, embOut }));
const n = (a) => a.filter((x) => x && x.__err).length;
console.log("errs", n(hitOut), n(rowOut), n(docs), n(rich), n(subOut), n(gsOut), n(embOut), "| nonnull hit", hitOut.filter(Boolean).length, "row", rowOut.filter(Boolean).length, "gs", gsOut.filter(Boolean).length, "emb", embOut.filter(Boolean).length);
