import { tagM4a } from "./m4a_g.mjs";
import fs from "node:fs";
const FX = "../app/tests/fixtures/m4a/";
const fix = (n) => fs.readFileSync(FX + n);
const names = ["faststart.m4a", "moov-last.m4a", "dash.m4a", "frag-base-offset.m4a"];
const covers = { none: null, jpg: { data: fix("cover.jpg"), mime: "image/jpeg" }, png: { data: fix("cover.png"), mime: "image/png" } };
const fnv = (b) => { let h = 0xcbf29ce484222325n; for (const x of b) { h ^= BigInt(x); h = (h * 0x100000001b3n) & 0xffffffffffffffffn; } return h.toString(16).padStart(16, "0"); };
function apply(buf, ops) {
  let b = Buffer.from(buf);
  for (const op of ops) {
    if (op.t !== undefined) b = b.subarray(0, op.t);
    else if (op.x) { b = Buffer.from(b); if (op.x[0] < b.length) b[op.x[0]] ^= op.x[1]; }
    else if (op.w32) { b = Buffer.from(b); if (op.w32[0] + 4 <= b.length) b.writeUInt32BE(op.w32[1] >>> 0, op.w32[0]); }
  }
  return b;
}
function run(input, tags, twice) {
  try {
    let out = Buffer.from(tagM4a(input, tags));
    if (twice) out = Buffer.from(tagM4a(out, { ...tags, title: tags.title + " II", album: undefined }));
    return { ok: true, len: out.length, fnv: fnv(out) };
  } catch (e) { return { ok: false }; }
}
const tagSets = [
  { title: "Halo Drive", artist: "Blutheist", album: "Fixtures", cover: "none" },
  { title: "Ünï ☃ 𝄞", artist: "A & B", cover: "jpg" },
  { title: "", artist: "", album: "", cover: "png" },
  { title: "x".repeat(300), artist: "y", album: "z", cover: "jpg" },
];
const toTags = (t) => ({ title: t.title, artist: t.artist, ...(t.album !== undefined ? { album: t.album } : {}), ...(covers[t.cover] ? { cover: covers[t.cover] } : {}) });
const cases = [];
const add = (src, ops, ts, twice = false) => {
  const input = apply(src.data ?? src, ops);
  cases.push({ fixture: src.name, hex: src.hex, ops, tags: ts, twice, res: run(input, toTags(ts), twice) });
};
for (const n of names) for (const ts of tagSets) { add({ name: n, data: fix(n) }, [], ts); add({ name: n, data: fix(n) }, [], ts, true); }
// deterministic pseudo-random mutations
let seed = 12345; const rnd = (m) => (seed = (seed * 1103515245 + 12345) & 0x7fffffff) % m;
for (const n of names) {
  const f = fix(n);
  const src = { name: n, data: f };
  for (let i = 0; i < 40; i++) add(src, [{ t: rnd(f.length) }], tagSets[i % 4]);
  for (let i = 0; i < 60; i++) add(src, [{ x: [rnd(Math.min(f.length, 3000)), 1 + rnd(255)] }], tagSets[i % 4]);
  for (let i = 0; i < 40; i++) add(src, [{ x: [rnd(f.length), 1 + rnd(255)] }], tagSets[i % 4]);
  for (let i = 0; i < 30; i++) add(src, [{ w32: [rnd(Math.min(f.length, 2000)), [0, 1, 8, 0xffffffff, 7, 100000][rnd(6)]] }], tagSets[i % 4]);
}
// handcrafted
const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32BE(n >>> 0); return b; };
const u64 = (n) => { const b = Buffer.alloc(8); b.writeBigUInt64BE(BigInt(n)); return b; };
const box = (t, ...p) => { const body = Buffer.concat(p); return Buffer.concat([u32(body.length + 8), Buffer.from(t, "latin1"), body]); };
const ftyp = box("ftyp", Buffer.from("M4A "), u32(0), Buffer.from("M4A isom"));
const hdlr = (k) => box("hdlr", u32(0), u32(0), Buffer.from(k + "appl", "latin1"), u32(0), u32(0), Buffer.alloc(1));
const item = (t, v) => box(t, box("data", u32(1), u32(0), Buffer.from(v)));
const mk = (stco, extra = []) => { // moov before mdat: offsets point into mdat
  const mdat = box("mdat", Buffer.from("AUDIODATA"));
  let moov;
  for (let pass = 0; pass < 2; pass++) {
    const off = ftyp.length + (moov ? moov.length : 0) + 8;
    const tab = stco === "co64" ? box("co64", u32(0), u32(2), u64(off), u64(off + 4)) : box("stco", u32(0), u32(2), u32(off), u32(off + 4));
    moov = box("moov", box("mvhd", Buffer.alloc(100)), box("trak", box("mdia", box("minf", box("stbl", tab, ...extra)))));
  }
  return Buffer.concat([ftyp, moov, mdat]);
};
const hand = {
  stco: mk("stco"), co64: mk("co64"),
  saio: mk("stco", [box("saio", u32(0), u32(0))]),
  withMeta: (() => { const meta = box("meta", u32(0), hdlr("mdir"), box("ilst", item("©nam", "old"), item("©too", "enc"), item("©alb", "oldalb"))); const mdat = box("mdat", Buffer.from("AUDIODATA")); const moov = box("moov", box("mvhd", Buffer.alloc(100)), box("udta", box("chpl", Buffer.alloc(9)), meta, box("free", Buffer.alloc(3)))); return Buffer.concat([ftyp, mdat, moov]); })(),
  qtMeta: (() => { const meta = box("meta", hdlr("mdir"), box("ilst", item("©ART", "old"), item("©gen", "g"))); const moov = box("moov", box("udta", meta)); return Buffer.concat([ftyp, moov, box("mdat", Buffer.alloc(4))]); })(),
  otherMeta: (() => { const meta = box("meta", u32(0), hdlr("ID32"), box("ilst", item("©nam", "keep"))); const moov = box("moov", box("udta", meta)); return Buffer.concat([ftyp, moov, box("mdat", Buffer.alloc(4))]); })(),
  twoMoov: Buffer.concat([ftyp, box("moov", Buffer.alloc(8)), box("moov", Buffer.alloc(8))]),
  noMoov: Buffer.concat([ftyp, box("mdat", Buffer.alloc(8))]),
  noFtyp: Buffer.concat([box("free", Buffer.alloc(8)), box("moov", Buffer.alloc(8))]),
  sizeZeroLast: Buffer.concat([ftyp, box("moov", box("udta", box("free", Buffer.alloc(2)))), (() => { const m = box("mdat", Buffer.alloc(6)); m.writeUInt32BE(0, 0); return m; })()]),
  largeSize: Buffer.concat([ftyp, (() => { const m = box("free", Buffer.alloc(5)); return Buffer.concat([u32(1), Buffer.from("free"), u64(16 + 5)]).length ? Buffer.concat([u32(1), Buffer.from("free"), u64(16 + 5), Buffer.alloc(5)]) : m; })(), box("moov", box("udta", box("free", Buffer.alloc(1)))), box("mdat", Buffer.alloc(3))]),
  tfhdBase: (() => { const tfhd = box("tfhd", u32(1), u32(1), u64(500)); const moof = box("moof", box("mfhd", u32(0), u32(1)), box("traf", tfhd)); return Buffer.concat([ftyp, box("moov", box("mvhd", Buffer.alloc(100))), moof, box("mdat", Buffer.alloc(8))]); })(),
  tfraV0: (() => { const entries = Buffer.concat([u32(0), u32(300), Buffer.from([1, 1, 1]), u32(0), u32(900), Buffer.from([1, 1, 1])]); const tfra = box("tfra", u32(0), u32(1), u32(0), u32(2), entries); return Buffer.concat([ftyp, box("moov", box("mvhd", Buffer.alloc(100))), box("mdat", Buffer.alloc(8)), box("mfra", tfra)]); })(),
  tfraV1: (() => { const entries = Buffer.concat([u64(0), u64(300), Buffer.from([1, 1, 1])]); const tfra = box("tfra", Buffer.from([1, 0, 0, 0]), u32(1), u32(0), u32(1), entries); return Buffer.concat([ftyp, box("moov", box("mvhd", Buffer.alloc(100))), box("mdat", Buffer.alloc(8)), box("mfra", tfra)]); })(),
  tfraBadCount: (() => { const tfra = box("tfra", u32(0), u32(1), u32(0), u32(99), Buffer.alloc(11)); return Buffer.concat([ftyp, box("moov", box("mvhd", Buffer.alloc(100))), box("mfra", tfra)]); })(),
  stcoBadCount: (() => { const moov = box("moov", box("trak", box("mdia", box("minf", box("stbl", box("stco", u32(0), u32(50), u32(1))))))); return Buffer.concat([ftyp, moov, box("mdat", Buffer.alloc(4))]); })(),
};
for (const [name, data] of Object.entries(hand)) for (const ts of tagSets.slice(0, 3)) add({ name: null, hex: data.toString("hex"), data }, [], ts, false);
fs.writeFileSync("m4a.json", JSON.stringify(cases));
const ok = cases.filter((c) => c.res.ok).length;
console.log(cases.length, "cases;", ok, "ok;", cases.length - ok, "refused");
