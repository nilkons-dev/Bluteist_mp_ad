// greetingFor (HomeView.tsx), buildQuickPicks (QuickPicks.tsx) and YouMayLike's row filter, cut from the original sources and run.
// usage: REF=/path/to/original node gen_home.mjs <out.tsv>   (needs esbuild)
import { readFileSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
const { transformSync } = createRequire(process.cwd() + "/")("esbuild");
const src = (p) => readFileSync(`${process.env.REF}/src/${p}`, "utf8");
const cut = (s, from, to) => s.slice(s.indexOf(from), s.indexOf(to, s.indexOf(from)) + to.length);
const home = src("views/HomeView.tsx"), quick = src("mobile/QuickPicks.tsx"), ml = src("mobile/YouMayLike.tsx");
const code = [
  cut(home, "function greetingFor", "\n}\n"),
  "const QUICK_PICKS_COUNT = 48;",
  cut(quick, "export function buildQuickPicks", "\n}\n").replace("export ", ""),
  "const PER_ROW = 10;",
  "function mayLike(rows, skip) " + cut(ml, "{\n    const seen", "return out;\n  }"),
].join("\n");
const js = transformSync(code, { loader: "ts" }).code;
const f = new Function(js + "return { greetingFor, buildQuickPicks, mayLike };")();
let seed = 7;
const rnd = (n) => (seed = (seed * 48271) % 2147483647) % n;
// a song is "<id>" or "<id>!" (episode); id 0 is the empty id
const track = (top) => { const n = rnd(top); return { id: n ? `t${n}` : "", episode: rnd(9) === 0 }; };
const enc = (t) => t.id + (t.episode ? "!" : "");
const list = (max, top) => Array.from({ length: rnd(max) }, () => track(top));
const lines = [];
for (let h = 0; h < 24; h++) lines.push(["g", h, f.greetingFor({ getHours: () => h })].join("\t"));
for (let i = 0; i < 200; i++) {
  const rows = list(40, 90), others = list(30, 90), starter = list(60, 90);
  const sections = [{ layout: "songrows", rows: [rows], items: [] }, { layout: "row", items: others.map((t) => ({ style: "track", track: t })) }];
  lines.push(["q", ...[rows, others, starter].map((l) => l.map(enc).join(",")), f.buildQuickPicks(sections, starter).map(enc).join(",")].join("\t"));
}
for (let i = 0; i < 200; i++) {
  const rows = Array.from({ length: rnd(5) }, (_, r) => ({ id: String(r), title: "", tracks: list(22, 60).filter((t) => t.id) }));
  const skip = list(12, 60);
  const out = f.mayLike(rows, skip);
  lines.push(["m", rows.map((r) => r.tracks.map((t) => t.id).join(",")).join(";"), skip.map((t) => t.id).join(","),
    out.map((r) => `${r.id}:${r.tracks.map((t) => t.id).join(",")}`).join(";")].join("\t"));
}
writeFileSync(process.argv[2], lines.join("\n") + "\n");
