// Golden cases for ui/shell/TabMemory.kt: runs the original mobile/tabMemory.ts over random moves.
// usage (from a scratch dir with esbuild + zustand): node gen_tabmemory.mjs <original-src-dir> <out.tsv>
import { build } from "esbuild";
import { writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { createRequire } from "node:module";

const [src, out] = process.argv.slice(2);
// the ui store is replaced by the same history rules UiStore.kt has; only tabMemory is under test
const stub = `import { create } from "zustand";
const same = (a, b) => a.name === b.name && a.param === b.param;
export const useUI = create((set, get) => ({
  view: { name: "home" }, navPast: [], navFuture: [], pendingScroll: null, lyricsCenter: false, tintThumb: null,
  navigate: (view) => { const s = get(); if (same(s.view, view)) { if (s.lyricsCenter) set({ lyricsCenter: false }); return; }
    set({ view, navPast: [...s.navPast.slice(-40), { view: s.view, scroll: globalThis.__scroll }], navFuture: [], lyricsCenter: false, pendingScroll: 0 }); },
  goBack: () => { const s = get(); const p = s.navPast[s.navPast.length - 1]; if (!p) return;
    set({ view: p.view, navPast: s.navPast.slice(0, -1), pendingScroll: p.scroll, lyricsCenter: false }); },
}));`;
const nodePaths = [createRequire(resolve("x.js")).resolve("zustand").replace(/zustand.*$/, "")];
const r = await build({
  stdin: { contents: `export * from "./mobile/tabMemory"; export { useUI } from "../stores/ui";`.replace("../", "./"), resolveDir: resolve(src), loader: "ts" },
  bundle: true, format: "esm", write: false, nodePaths,
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /stores\/ui$/ }, () => ({ path: "ui", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, () => ({ contents: stub, loader: "js", resolveDir: resolve(src) }));
  } }],
});
globalThis.__scroll = 0;
globalThis.window = {};
globalThis.document = { getElementById: () => ({ scrollTop: globalThis.__scroll }) };
const m = await import("data:text/javascript," + encodeURIComponent(r.outputFiles[0].text));

let seed = 7;
const rnd = (n) => { seed = (seed * 48271) % 2147483647; return seed % n; };
const names = ["home", "local", "search", "library", "album", "playlist", "ytplaylist", "folder", "spotify", "settings", "artist", "replay"];
const tabs = ["home", "local", "search", "library"];
const v = (x) => x.name + (x.param === undefined ? "" : ":" + x.param);
const rows = [];
m.installTabMemory();
// one long walk: the saved snapshots are module state, so both sides replay it from the start
for (let i = 0; i < 6000; i++) {
  const k = rnd(10);
  let op;
  if (k < 3) { const t = tabs[rnd(4)]; op = "t " + t; m.switchTab(t); }
  else if (k < 6) { const name = names[rnd(names.length)], p = rnd(2) ? String(rnd(3)) : undefined;
    op = "n " + name + (p === undefined ? "" : " " + p); m.useUI.getState().navigate(p === undefined ? { name } : { name, param: p }); }
  else if (k < 8) { op = "b"; if (m.useUI.getState().navPast.length) m.useUI.getState().goBack(); else if (!m.backToHomeTab()) op = "b"; }
  else if (k < 9) { globalThis.__scroll = rnd(900); op = "s " + globalThis.__scroll; }
  else { op = "l"; m.useUI.setState({ lyricsCenter: true }); }
  const s = m.useUI.getState();
  rows.push([op, m.useTab.getState().tab, v(s.view), s.navPast.map((e) => v(e.view) + "@" + e.scroll).join(","), s.pendingScroll ?? "-", s.lyricsCenter ? 1 : 0].join("\t"));
}
writeFileSync(out, rows.join("\n") + "\n");
console.log(rows.length, "rows");
