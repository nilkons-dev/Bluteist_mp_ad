import * as Y from "./ytm_g.mjs";
import fs from "node:fs";
const load = (f) => JSON.parse(fs.readFileSync(`../app/tests/fixtures/${f}.json`, "utf8"));
const FIX = ["radio-first","radio-continuation","charts-page","explore-page","mood-category-page","moods-page","mood-telugu-page","podcasts-page"];
const out = {};
for (const f of FIX) {
  const r = load(f);
  const e = {};
  const t = (k, fn) => { try { e[k] = fn(); } catch (x) { e[k] = { __err: String(x) }; } };
  t("charts", () => Y.parseChartsShelves(r));
  t("moods", () => Y.parseMoods(r));
  t("covers", () => Y.parseMoodCovers(r, 2));
  t("covers5", () => Y.parseMoodCovers(r, 5));
  t("header", () => Y.parseBrowseHeader(r));
  t("credit", () => Y.pageCredit(r));
  t("deep", () => Y.collectSongsDeep(r));
  t("shelf", () => Y.parsePlaylistShelf(r));
  t("desc", () => Y.parseDescription(r));
  t("release", () => Y.parseReleasePage(r, "MPREx"));
  t("releasePL", () => Y.parseReleasePage(r, "VLPLx"));
  t("pcpage", () => Y.parsePodcastPage(r, "MPSPx"));
  t("pcshelves", () => Y.parsePodcastShelves(r));
  t("pccont", () => Y.parsePlaylistContinuation(r, Y.pageCredit(r)));
  out[f] = e;
  console.log(f, Object.entries(e).map(([k,v])=>k+":"+(Array.isArray(v)?v.length:v===null?"null":typeof v)).join(" "));
}
fs.writeFileSync("ytm3.json", JSON.stringify(out));
