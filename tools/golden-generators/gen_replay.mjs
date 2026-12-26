// Golden for native/src/replay.rs (src/lib/replayFormat.ts): ORIGINAL bundled with esbuild, run in several time zones.
// Usage: node gen_replay.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const tmp = fs.mkdtempSync(path.join(process.cwd(), "_replay-"));
const out = path.join(tmp, "bundle.mjs");
await build({ entryPoints: [`${APP}/src/lib/replayFormat.ts`], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error" });
const R = await import(pathToFileURL(out).href);

let rs = 99;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const many = (n, f) => Array.from({ length: n }, f);
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];
const add = (op, args, fn) => cases.push({ op, args: clean(args), out: clean(fn()) });
const PERIODS = ["week", "month", "lastMonth", "year", "all"];
const ZONES = ["Asia/Dhaka", "Asia/Kolkata", "America/New_York", "Europe/London", "Australia/Lord_Howe", "UTC"];
const NAMES = ["A", "B", "Mumford & Sons", "Luis Fonsi, Daddy Yankee", "X feat. Y", "Z ft Q", "Unknown artist", "", "  Spaced  ", "শিল্পী", "a", "Featuring Me", "P featuring R & S, T"];

for (let i = 0; i < 1500; i++) {
  process.env.TZ = pick(ZONES);
  const now = new Date(2024 + ri(4), pick([0, 1, 2, 3, 9, 10, 11]), pick([1, 2, 28, 29, 30, 31, 1 + ri(28)]), pick([0, 2, 12, 23]), ri(60));
  const today = R.isoDay(now);
  const near = () => R.shiftDay(today, pick([0, -1, -ri(8), -ri(70), -ri(400), ri(3)]));
  const run = () => { const s = near(); return many(1 + ri(6), (_, k) => ({ date: R.shiftDay(s, k), ms: pick([0, 1, 5000, 90000.5]) })); };
  const days = many(ri(6), run).flat();
  const unique = [...new Map(days.map((d) => [d.date, d])).values()];
  const period = pick(PERIODS);
  add("replayActivityDays", { period, days: unique, today }, () => R.activityDays(period, unique, now));
  add("replayStreaks", { days }, () => R.streaks(days));
  add("replayStreakNow", { days, today }, () => R.streakNow(days, now));
  add("replayBiggestDay", { days }, () => R.biggestDay(days));
  add("replayPeriodRange", { period, today }, () => R.periodRange(period, now));
  const by = ri(800) - 400; add("replayShiftDay", { date: today, by }, () => R.shiftDay(today, by));
  const range = R.periodRange(period, now); const firstDay = ri(7);
  if (i % 4 === 0) add("replayCalendar", { ...range, days: unique, today, firstDay }, () => R.calendarWeeks(range.from, range.to, unique, today, firstDay));
}
for (let i = 0; i < 100; i++) { const hours = many(24, () => pick([0, 0, 0, 10, 500, 500, 7.5])); add("replayPeakHour", { hours }, () => R.peakHour(hours)); }
add("replayPeakHour", { hours: many(24, () => 0) }, () => null);
for (let i = 0; i < 500; i++) {
  const triplet = pick([`${ri(256)} ${ri(256)} ${ri(256)}`, `  ${ri(300) - 20}   ${ri(256)}  ${ri(256)} `, `${ri(8) + 100} ${ri(8) + 100} ${ri(8) + 100}`, "x 10 200", "255 0 0", "0 0 0", "12.5 200 90"]);
  const minS = pick([0, 0.45, 0.6, 1]); const l = pick([0.1, 0.3, 0.5, 0.62, 0.9]);
  add("replayVivid", { triplet, minS, l }, () => R.vividRgb(triplet, minS, l));
}
for (let i = 0; i < 300; i++) {
  const lines = many(ri(8), () => ({ name: pick(NAMES), ms: pick([0, 10, 10, 500.5]), plays: ri(3), ...(rnd() < 0.5 ? { thumb: pick(["t1", "t2", ""]) } : {}) }));
  const whole = many(ri(3), () => pick(NAMES).trim().toLowerCase());
  add("replayCreditArtists", { lines, whole }, () => R.creditArtists(lines, new Set(whole)));
}
for (let i = 0; i < 600; i++) {
  process.env.TZ = pick(ZONES);
  const now = new Date(2024 + ri(4), ri(12), 1 + ri(28), ri(24), ri(60)).getTime();
  const start = new Date(now); start.setHours(0, 0, 0, 0); start.setDate(start.getDate() - 6);
  const pool = many(1 + ri(8), (_, k) => ({ id: "id" + k, title: "T" + ri(4), artist: pick(NAMES), thumb: pick(["", "a", "b"]), duration: 200, ...(rnd() < 0.6 ? { album: pick(["One", "one", "Two", ""]) } : {}) }));
  const entries = many(ri(i % 50 === 0 ? 200 : 14), () => ({ track: { ...pick(pool), ...(rnd() < 0.3 ? { title: "New", thumb: pick(["", "z"]) } : {}) }, at: now - ri(9 * 86400000) + (rnd() < 0.05 ? 3600000 : 0), heard: pick([0, -5, 3, 61.2345, 180, 4000]), out: pick(["full", "part", "skip"]) }));
  const offs = entries.map((e) => -new Date(e.at - Math.max(0, e.heard) * 1000).getTimezoneOffset());
  add("replayJournal", { entries, now, since: start.getTime(), offs }, () => R.journalReplay(entries, now));
}
fs.writeFileSync(OUT, JSON.stringify(cases));
fs.rmSync(tmp, { recursive: true, force: true });
console.log(cases.length);
