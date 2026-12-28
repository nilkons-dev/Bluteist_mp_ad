// Golden for native/src/backup.rs (electron/backup-transfer.ts + the validation half of backup.ts): ORIGINAL bundled with esbuild.
// Usage: node gen_backup.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_backup_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/electron/backup-transfer";`);
const out = path.join(dir, "_backup_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error" });
const B = await import(pathToFileURL(out).href);

let rs = 31337;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];
const KEYS = [...B.SETTINGS_KEYS, "junk", "__proto__x"];
const gains = () => pick([Array.from({ length: 10 }, () => ri(25) - 12), Array.from({ length: 9 }, () => 0), Array.from({ length: 10 }, () => 13), [1, "a", ...Array(8).fill(0)], null, "x"]);
const presets = () => pick([[{ name: "A", gains: gains() }], [{ name: "  ", gains: gains() }], [{ name: "x".repeat(41), gains: gains() }], [{ name: "é".repeat(40), gains: gains() }], [{ name: "😀".repeat(21), gains: gains() }], Array.from({ length: 21 }, () => ({ name: "p", gains: Array(10).fill(1) })), [], [null], [[]], "x", [{ name: 5, gains: gains() }]]);
const value = (k) => k === "eqGains" ? gains() : k === "eqPresets" ? presets() : k === "loudnessLevel" ? pick(["off", "quiet", "normal", "loud", "LOUD", 5, ""]) : k === "matchLanguage" ? pick(["", "hindi", "english", "klingon", 3, null]) : pick([true, 5, "x", null, [1], { a: 1 }]);
const settingsState = () => { const o = {}; for (const k of KEYS) if (rnd() < 0.5) o[k] = value(k); return o; };
const wrapped = (s) => pick([{ state: s, version: 0 }, s, { state: [1], version: 0 }, { state: null, ...s }, [1, 2], null, 5, "x", undefined]);

for (let i = 0; i < 200; i++) {
  const env = wrapped(settingsState()), cur = wrapped(settingsState());
  cases.push({ op: "backupSettingsTo", args: { env: clean(env) }, out: clean(B.settingsToBackup(env)) });
  cases.push({ op: "backupSettingsFrom", args: { incoming: clean(env), current: clean(cur) }, out: clean(B.settingsFromBackup(env, cur)) });
}
const S = () => pick(["a", "b c", "", "  ", 5, null, "ü", ["x"]]);
for (let i = 0; i < 150; i++) {
  const list = Array.from({ length: ri(60) }, S);
  const env = pick([{ state: { searches: list }, version: 0 }, { searches: list }, list, { state: { searches: "x" } }, null, { state: {} }]);
  cases.push({ op: "backupSearchesTo", args: { env: clean(env) }, out: clean(B.searchesToBackup(env)) });
  cases.push({ op: "backupSearchesFrom", args: { raw: clean(env) }, out: clean(B.searchesFromBackup(env)) });
}
for (const raw of [{ state: { a: 1 }, version: 3 }, { state: {}, version: 0 }, { state: [] , version: 1 }, { state: { a: 1 } }, { state: { a: 1 }, version: "1" }, { state: { a: 1 }, version: 1.5 }, [], null, 5, "x", { version: 1 }, { state: null, version: 1 }]) {
  let o; try { o = B.storeEnvelopeFromBackup(raw, "library"); } catch (e) { o = { error: e.message }; }
  cases.push({ op: "backupStoreEnvelope", args: { raw: clean(raw), name: "library" }, out: clean(o) });
}
for (let i = 0; i < 60; i++) { const v = gains(); cases.push({ op: "backupEqGainsOk", args: { v: clean(v) }, out: B.eqGainsOk(v) }); const p = presets(); cases.push({ op: "backupEqPresetsOk", args: { v: clean(p) }, out: B.eqPresetsOk(p) }); }

// the document half of backupImport(), written out as in backup.ts
function prepare(doc, current) {
  if (!doc || typeof doc !== "object" || Array.isArray(doc)) return { error: "That doesn't look like a Blutheist backup" };
  if (doc.app !== "bytune") return { error: "That backup is from another app" };
  if (typeof doc.version !== "number" || doc.version > 1) return { error: "That backup was written by a newer version of Blutheist" };
  let library = null, player = null;
  try {
    library = doc.library != null ? B.storeEnvelopeFromBackup(doc.library, "library") : null;
    player = doc.player != null ? B.storeEnvelopeFromBackup(doc.player, "player") : null;
  } catch (e) { return { error: e.message }; }
  const out = { settings: B.envelope(B.settingsFromBackup(doc.settings, current)) };
  if (library) out.library = library;
  if (player) out.player = player;
  if (doc.recentSearches != null) out.recentSearches = B.envelope({ searches: B.searchesFromBackup(doc.recentSearches) });
  let months = 0;
  if (Array.isArray(doc.listening)) {
    const buckets = doc.listening.filter((b) => !!b && typeof b === "object" && typeof b.month === "string").slice(0, 36);
    out.listening = buckets; months = buckets.length;
  }
  out.months = months;
  return out;
}
for (let i = 0; i < 200; i++) {
  const env = () => pick([{ state: { a: i }, version: pick([0, 1, 2]) }, { state: [] }, [1], null, "x"]);
  const doc = pick([null, [1], 5, { app: "other" }, { app: "bytune", version: "1" }, { app: "bytune", version: 2 }, {
    app: "bytune", version: pick([0, 1]), settings: pick([clean(settingsState()), undefined, null, 5]), library: pick([undefined, null, env(), env()]), player: pick([undefined, null, env()]),
    recentSearches: pick([undefined, null, ["a", "b", 5], { state: { searches: ["q"] } }, "x"]),
    listening: pick([undefined, null, "x", Array.from({ length: ri(45) }, (_, k) => pick([{ month: "2026-01", k }, { month: 5 }, null, 7, { x: 1 }, [1]]))]) }]);
  cases.push({ op: "backupPrepare", args: { doc: clean(doc), current: clean(wrapped(settingsState())) }, out: null });
  const last = cases[cases.length - 1]; last.out = clean(prepare(doc, JSON.parse(JSON.stringify(last.args.current))));
}
fs.writeFileSync(OUT, JSON.stringify(cases));
console.log(cases.length);
