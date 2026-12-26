import * as L from "./lyrics_g2.mjs";
import fs from "node:fs";
const stripParen = (s) => s.replace(/[(（].*?[)）]/g, "").trim() || s;
const ac = ["Song (Official Video)", "Song [Lyrics] x", "Song (Remastered 2011)", "Song (feat. X)", "Song (Live at Y) rest", " Song ", "Song (Deluxe)", "Song  (HD)  (4K)", "Song (Version)", "Song (remaster)", "A (video", "Song (Official\nVideo)", "Song (audio)", ""];
const sp = ["Despacito (Remix)", "(only)", "Song（全角）x", "A (b) (c) d", "(", "x (y\nz) w", "  ", "Song (feat. X) - Artist (Y)", ""];
const names = [["Song", "Song"], ["Song", "Song (Remix)"], ["Despacito", "Despacito 缓缓 (Mandarin Version)"], ["Song (Sped Up)", "Song"], ["Song (Live)", "Song (Live)"], ["Baby (Acoustic)", "Baby"], ["", ""], ["Song - Radio Edit", "Song"]];
fs.writeFileSync("providers3.json", JSON.stringify({ ac, acOut: ac.map(L.appleClean), sp, spOut: sp.map(stripParen), names, namesOut: names.map(([a, b]) => L.sameName(L.recordingName(a), L.recordingName(b))) }));
console.log(JSON.stringify(names.map(([a, b]) => L.sameName(L.recordingName(a), L.recordingName(b)))));
