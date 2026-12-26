// Golden for native/src/local_gain.rs: the ORIGINAL music-metadata (as electron/local-library.ts used it).
// Usage: node gen_gain.mjs <dir of fixtures> <out.json>
import { parseFile } from "music-metadata";
import fs from "node:fs";
const [DIR, OUT] = process.argv.slice(2);
const out = {};
for (const f of fs.readdirSync(DIR).sort()) {
  let db = null, err = null;
  try {
    const m = await parseFile(DIR + "/" + f, { duration: false, skipCovers: true });
    const g = m.common.replaygain_track_gain?.dB;
    db = Number.isFinite(g) ? g : null;
  } catch (e) { err = String(e.message).slice(0, 80); }
  out[f] = { db, err };
}
fs.writeFileSync(OUT, JSON.stringify(out, null, 1));
const withDb = Object.values(out).filter((v) => v.db !== null).length;
console.log(Object.keys(out).length, "files;", withDb, "with gain;", Object.values(out).filter((v) => v.err).length, "errors");
