// Golden run of the original public/intro.js on a fake page with a virtual clock (phone user agent).
// usage: node gen_intro.mjs <original-root> <out.tsv>
// rows: "s <showMs> outlineOffset bodyOpacity logoScale lid pupilY" (pupilY only before the eye looks around, else -)
//       "a <element> <showStartMs> <showDurationMs> <showDelayMs>" for every element.animate() call
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import vm from "node:vm";

const [root, out] = process.argv.slice(2);
let now = 0, seq = 0;
const queue = [];
const at = (ms, fn) => queue.push({ t: now + ms, n: seq++, fn });
const anims = [];
function el(name) {
  const attrs = {};
  const node = {
    name, attrs, style: {}, offsetHeight: 100, children: [], className: "",
    classList: { add() {} },
    setAttribute: (k, v) => (attrs[k] = v),
    appendChild(c) { this.children.push(c); c.name ||= c.className || name + ">" + this.children.length; return c; },
    get firstChild() { return this.children[0]; },
    querySelector: () => el("halo"),
    querySelectorAll() { return this.children.filter((c) => c.className === "l"); },
    animate(kf, o) { anims.push([this.className || this.name, now, o.duration, o.delay || 0]); return { playbackRate: 1, cancel() {} }; },
  };
  return node;
}
const ids = {};
const sandbox = {
  URLSearchParams, Promise, Math, console,
  window: null,
  document: {
    readyState: "complete",
    documentElement: el("html"),
    getElementById: (id) => (ids[id] ||= el(id)),
    createElement: (tag) => el(tag === "i" ? "letter" : ""),
  },
  navigator: { userAgent: "Android" },
  localStorage: { getItem: () => "off" },
  performance: { now: () => now },
  setTimeout: (fn, ms) => at(ms || 0, fn),
  requestAnimationFrame: (fn) => at(1, () => fn(now)),
  Event: class {},
};
sandbox.window = sandbox;
sandbox.location = { search: "" };
sandbox.matchMedia = () => ({ matches: false });
sandbox.dispatchEvent = () => {};
let done = false;
vm.runInNewContext(readFileSync(join(root, "public/intro.js"), "utf8"), sandbox);
sandbox.bytuneIntro.done.then(() => (done = true));

const S = 0.72, rows = [];
let next = 100;
while (!done) {
  for (let i = 0; i < 20; i++) await null;
  if (done) break;
  queue.sort((a, b) => a.t - b.t || a.n - b.n);
  const job = queue.shift();
  while (now < job.t && job.t >= next * S && next * S >= now) {
    const show = next; next += 37;
    const num = (id, k, d) => Number(ids[id]?.attrs[k] ?? d);
    const scale = Number(/scale\(([\d.]+)\)/.exec(ids["intro-logo"].style.transform)?.[1] ?? 0.9);
    const lid = Number(/scale\(1 ([\d.e-]+)\)/.exec(ids["ig-eye"].attrs.transform)?.[1] ?? 0.025);
    const y = show < 4000 ? Number(/translate\(\S+ (\S+)\)/.exec(ids["ig-pupilG"].attrs.transform)?.[1] ?? -320) : "-";
    rows.push(["s", show, num("ig-outline", "stroke-dashoffset", 1), num("ig-body", "opacity", 0), scale, lid, y].join(" "));
  }
  now = Math.max(now, job.t);
  job.fn();
}
for (const [name, start, dur, delay] of anims) rows.push(["a", name, Math.round(start / S), dur, delay].join(" "));
rows.push("end " + Math.round(now / S));
writeFileSync(out, rows.join("\n") + "\n");
