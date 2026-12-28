import { parseFile } from "music-metadata";
import fs from "node:fs";
const [DIR, OUT] = process.argv.slice(2);
const out = {};
for (const f of fs.readdirSync(DIR).sort()) {
  const res = [];
  try {
    const { common } = await parseFile(DIR + "/" + f, { duration: false, skipCovers: true });
    for (const tag of common.lyrics ?? []) {
      if (typeof tag.text !== "string" || tag.text.length > 256 * 1024) continue;
      const stamp = (t) => `[${Math.floor(t / 60000)}:${String(Math.floor(t / 1000) % 60).padStart(2, "0")}.${String(t % 1000).padStart(3, "0")}]`;
      res.push(tag.syncText?.length ? tag.syncText.map(({ timestamp, text }) => stamp(Math.round(timestamp ?? 0)) + text).join("\n") : tag.text);
    }
  } catch (e) {}
  out[f] = res;
}
fs.writeFileSync(OUT, JSON.stringify(out, null, 1));
