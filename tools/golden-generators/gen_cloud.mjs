// Golden for native/src/cloud.rs (src/lib/deletion-sync.ts + electron/sync-merge.ts + electron/cloud-payload.ts): ORIGINAL bundled with esbuild.
// Usage: node gen_cloud.mjs <original app dir> <out.json>
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const APP = path.resolve(process.argv[2]); const OUT = path.resolve(process.argv[3]);
const dir = path.dirname(OUT);
const entry = path.join(dir, "_cloud_entry.ts");
fs.writeFileSync(entry, `export * from "${APP}/src/lib/deletion-sync";\nexport * from "${APP}/electron/sync-merge";\nexport * from "${APP}/electron/cloud-payload";`);
const out = path.join(dir, "_cloud_bundle.mjs");
await build({ entryPoints: [entry], bundle: true, format: "esm", platform: "node", outfile: out, logLevel: "error" });
const B = await import(pathToFileURL(out).href);

let rs = 424242;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const pick = (a) => a[ri(a.length)];
const chance = (p) => rnd() < p;
const clean = (v) => JSON.parse(JSON.stringify(v ?? null));
const cases = [];
const add = (op, args, out) => cases.push({ op, args: clean(args), out: clean(out) });
const sub = (a, n) => { const c = [...a]; const o = []; while (o.length < n && c.length) o.push(c.splice(ri(c.length), 1)[0]); return o; };

/* ---------- fixtures ---------- */
const THUMBS = ["https://i.ytimg.com/vi/x/hqdefault.jpg", "", "data:image/png;base64,AAA", "javascript:alert(1)", "ftp://x/y.png", "HTTP://UP.example/a.jpg", "localart://abc", "blob:null/1", "file:///etc/passwd", "  https://x"];
const mkTrack = (id, v = 0) => ({ id, title: `Song ${id}${v ? " v" + v : ""}`, artist: pick(["Ann", "Bob", "Cy"]), thumb: pick(THUMBS.slice(0, 3)), duration: ri(400) });
const TID = ["t1", "t2", "t3", "t4", "t5", "t6", "t7", "t8", "t9", "t10"];
const tracks = (n) => sub(TID, n).map((id) => mkTrack(id, ri(3) === 0 ? 1 : 0));
const key = (group, id, parent) => JSON.stringify(group === "tracks" ? [group, parent ?? "", id] : [group, id]);
const T0 = 1_700_000_000_000;
const stamp = () => T0 + ri(40) * 1000;

function metaFor(items, { garbage = true } = {}) {
  // items: [{group,id,parent}] live memberships
  if (chance(0.12)) return pick([undefined, null, {}, { schema: 2 }, "x", []]);
  const m = { schema: 1, clock: 0, floor: 0, adds: {}, deletes: {}, edits: {}, clears: {} };
  for (const it of items) {
    const k = key(it.group, it.id, it.parent);
    if (chance(0.7)) m.adds[k] = stamp();
    if (chance(0.25)) m.edits[k] = stamp();
    if (chance(0.15)) m.deletes[k] = stamp();
  }
  // tombstones for things that are not live
  for (let i = 0; i < ri(5); i++) m.deletes[key(pick(["liked", "playlists", "folders", "history", "followedArtists"]), pick(TID.concat(["p1", "p2", "f1"])))] = stamp();
  if (chance(0.2)) m.clears[pick(["history", "searches"])] = stamp();
  if (chance(0.15)) m.floor = stamp();
  if (chance(0.5)) m.clock = stamp();
  if (garbage && chance(0.3)) {
    m.adds["not json"] = 5; m.adds[JSON.stringify(["bogus", "x"])] = 5; m.adds[JSON.stringify(["liked"])] = 5; m.adds[JSON.stringify(["liked", ""])] = 5;
    m.adds[key("liked", "zz")] = pick([0, -5, 1.5, "7", null, 2 ** 53, T0]); m.deletes[key("liked", "zy")] = pick([0, -1, 3.2]); m.clears.liked = 5; m.clears.history = pick([0, 7, stamp()]);
  }
  return m;
}
const arr = (x) => (Array.isArray(x) ? x : []);
const liveOf = (st) => {
  const o = [];
  for (const g of ["liked", "folders", "followedArtists", "history"]) for (const x of arr(st[g])) if (x?.id) o.push({ group: g, id: x.id });
  for (const p of arr(st.playlists)) { if (!p?.id) continue; o.push({ group: "playlists", id: p.id }); for (const t of arr(p.tracks)) if (t?.id) o.push({ group: "tracks", id: t.id, parent: p.id }); }
  for (const q of arr(st.searches)) if (typeof q === "string") o.push({ group: "searches", id: q.trim().toLowerCase() });
  return o;
};
const PID = ["p1", "p2", "p3", "p4"], FID = ["f1", "f2"], AID = ["a1", "a2", "a3", "a4"];
function libState() {
  const st = {};
  if (chance(0.9)) st.liked = tracks(ri(7));
  if (chance(0.9)) st.history = tracks(ri(8));
  if (chance(0.85)) st.folders = sub(FID, ri(3)).map((id) => ({ id, name: "Folder " + id + (chance(0.3) ? "!" : ""), createdAt: stamp() }));
  if (chance(0.8)) st.followedArtists = sub(AID, ri(4)).map((id) => ({ id, name: "Artist " + id, followedAt: stamp() }));
  if (chance(0.95)) st.playlists = sub(PID, ri(4)).map((id) => {
    const p = { id, name: "PL " + id + (chance(0.3) ? " (x)" : ""), createdAt: stamp(), tracks: tracks(ri(6)) };
    if (chance(0.3)) p.folderId = pick(FID.concat(["gone", ""]));
    if (chance(0.3)) p.orderedAt = stamp();
    if (chance(0.2)) p.pinned = chance(0.5);
    if (chance(0.15)) p.extra = pick([1, "x", null]);
    return p;
  });
  if (chance(0.5)) st.pinnedSingles = { ...(chance(0.5) ? { v2: true } : {}), ...(chance(0.5) ? { s1: true } : {}), ...(chance(0.3) ? { s2: false } : {}) };
  if (chance(0.4)) st.libraryOrder = sub(["playlist:p1", "playlist:p2", "folder:f1", "liked"], ri(5));
  if (chance(0.3)) st.downloads = { t1: { path: "/x" } };
  if (chance(0.2)) st.other = ri(9);
  if (chance(0.1)) st.liked = [...(st.liked ?? []), null, 5, "x", { id: 7 }, [], { noid: 1 }];
  if (chance(0.08)) st.playlists = [...(st.playlists ?? []), { id: "pw", name: "w", createdAt: 1, tracks: "nope" }, null, { id: "p1", name: "dup", createdAt: 5 }];
  return st;
}
const withMeta = (st) => { const m = metaFor(liveOf(st)); if (m !== undefined) st.deletionSync = m; return st; };
const wrap = (st) => pick([{ state: st, version: ri(3) }, { state: st, version: ri(3) }, { state: st }, { state: st, version: -1 }, { state: st, version: 1.5 }, { state: st, version: "2" }]);
const wrapBad = () => pick([null, undefined, 5, "x", [1], { state: null }, { state: "x" }, {}, { version: 3 }]);

/* ---------- library ---------- */
for (let i = 0; i < 500; i++) {
  const l = chance(0.05) ? wrapBad() : wrap(withMeta(libState()));
  const r = chance(0.05) ? wrapBad() : wrap(withMeta(libState()));
  const dev = pick([{}, { downloads: { t9: { path: "/d" } } }, { downloads: null }, { other: 1 }]);
  add("cloudMergeLibrary", { local: l, remote: r, device: dev }, B.mergeLibrary(clean(l), clean(r), clean(dev)));
}
// two devices that grew from a common ancestor (the realistic case): same ids, diverging metadata
for (let i = 0; i < 300; i++) {
  const base = libState(); const a = JSON.parse(JSON.stringify(base)); const b = JSON.parse(JSON.stringify(base));
  for (const s of [a, b]) {
    if (s.liked && chance(0.5)) s.liked.pop();
    if (s.liked && chance(0.5)) s.liked.unshift(mkTrack(pick(TID), ri(3)));
    if (s.playlists && Array.isArray(s.playlists[0]?.tracks) && chance(0.5)) { s.playlists[0].tracks.reverse(); s.playlists[0].orderedAt = stamp(); }
    if (s.playlists && s.playlists[0]?.name && chance(0.5)) s.playlists[0].name += " *";
  }
  withMeta(a); withMeta(b);
  const l = wrap(a), r = wrap(b);
  add("cloudMergeLibrary", { local: l, remote: r, device: {} }, B.mergeLibrary(clean(l), clean(r), {}));
}
/* ---------- listening signals ---------- */
const skipsOf = () => { const o = {}; for (const n of sub(["Ann", "Bob", "Cy", "Dee", "É"], ri(5))) o[n] = chance(0.1) ? pick([null, 5, "x", {}, { count: "3" }, { count: null, updatedAt: 9 }, { count: -2, updatedAt: 1 }]) : { count: ri(6), updatedAt: stamp() }; return o; };
for (let i = 0; i < 250; i++) {
  const mk = () => ({ state: { ...(chance(0.9) ? { skips: chance(0.05) ? pick([null, 5]) : skipsOf() } : {}), ...(chance(0.7) ? { version: pick([0, 1, 2, "3", -1, null]) } : {}), ...(chance(0.2) ? { other: 1 } : {}) }, version: ri(3) });
  const l = chance(0.05) ? wrapBad() : mk(), r = chance(0.05) ? wrapBad() : mk();
  add("cloudMergeListening", { local: l, remote: r }, B.mergeListening(clean(l), clean(r)));
}
/* ---------- recent searches ---------- */
const QS = ["Rock", "rock ", " JAZZ", "jazz", "Ünï", "x", "", "  ", "Lo-fi", "pop", "ΑΣ", "İ", "classic"];
for (let i = 0; i < 300; i++) {
  const mk = () => { const st = { searches: chance(0.95) ? sub(QS, ri(10)).concat(chance(0.1) ? [5, null] : []) : pick([null, "x", {}]) }; const m = metaFor(liveOf(st)); if (m !== undefined) st.deletionSync = m; if (chance(0.2)) st.other = 1; return chance(0.05) ? wrapBad() : wrap(st); };
  const l = mk(), r = mk();
  add("cloudMergeSearches", { local: l, remote: r }, B.mergeRecentSearches(clean(l), clean(r)));
}
/* ---------- settings ---------- */
const SET = { downloadDir: "/d", localMusicFolder: "/m", audioSinkId: "s", lyricsOffset: true, closeToTray: true, discordEnabled: false, discordAppId: true, autoplay: true, smartFade: false, crossfadeSeconds: 5, loudnessLevel: "loud", eqEnabled: true, eqGains: [0, 1, 2, 3, 4, 5, 6, 7, 8, 9], matchLanguage: "hindi", other: 7 };
const setState = () => { const o = {}; for (const k of Object.keys(SET)) if (chance(0.5)) o[k] = chance(0.8) ? SET[k] : pick([true, 3, "z", null]); return o; };
for (let i = 0; i < 250; i++) {
  const l = chance(0.05) ? wrapBad() : wrap(setState()), r = chance(0.05) ? wrapBad() : wrap(setState());
  const dev = pick([{}, { downloadDir: "/dev", audioSinkId: "d" }, { closeToTray: false, x: 1 }]);
  add("cloudMergeSettings", { local: l, remote: r, device: dev }, B.mergeSettings(clean(l), clean(r), clean(dev)));
  add("cloudStripDevice", { payload: r }, B.stripDeviceSettings(clean(r)));
}
/* ---------- listening history ---------- */
const NAMES = ["Ann", "Bob", "Cy", "Dee", "Eve", "Fay"];
const rec = (kind) => { const o = {}; for (const n of sub(NAMES, ri(5))) o[n] = chance(0.05) ? pick([null, 0, "", 5, { ms: "9" }, { ms: null }]) : kind === "t" ? { title: n, artist: "A", thumb: "", ms: ri(5000), plays: ri(9) } : { name: n, ms: ri(5000), plays: ri(9) }; return o; };
const bucket = (month) => ({ month, tracks: rec("t"), artists: rec("n"), albums: rec("n"), hours: chance(0.9) ? Array.from({ length: 24 }, () => ri(100)) : pick([[1, 2], "x", null]), days: chance(0.9) ? Object.fromEntries(sub(["2026-01-01", "2026-01-02", "2026-01-03"], ri(4)).map((d) => [d, ri(9999)])) : pick([null, 5]) });
for (let i = 0; i < 250; i++) {
  const mk = () => { const months = sub(["2026-01", "2026-02", "2026-03", "2026-04", "2025-12"], ri(5)); const bs = months.map(bucket); if (chance(0.1)) bs.push(null, 5, { month: 3 }); if (chance(0.1) && bs.length) bs.push({ ...bs[0], tracks: rec("t") }); return chance(0.05) ? wrapBad() : wrap({ ...(chance(0.95) ? { buckets: chance(0.05) ? "x" : bs } : {}), ...(chance(0.2) ? { other: 1 } : {}) }); };
  const l = mk(), r = mk();
  add("cloudMergeHistory", { local: l, remote: r }, B.mergeListeningHistory(clean(l), clean(r)));
}
/* ---------- artist meta ---------- */
for (let i = 0; i < 200; i++) {
  const mk = () => { const o = {}; for (const n of sub(NAMES, ri(5))) o[n] = chance(0.08) ? pick([null, 5, "x", {}]) : { id: "UC" + n, thumb: pick([null, "", "https://x/y.jpg"]), resolvedAt: chance(0.1) ? pick([null, "5", undefined]) : ri(20) }; return chance(0.05) ? wrapBad() : wrap({ ...(chance(0.95) ? { byName: chance(0.05) ? pick([null, 5]) : o } : {}) }); };
  const l = mk(), r = mk();
  add("cloudMergeArtistMeta", { local: l, remote: r }, B.mergeArtistMeta(clean(l), clean(r)));
}
/* ---------- sync meta ---------- */
for (let i = 0; i < 100; i++) {
  const mk = () => { const s = {}; for (const n of sub(["library", "settings", "recent-searches", "listening-signals"], ri(5))) s[n] = { syncedAt: ri(100), changedAt: ri(100) }; return { stores: s, ...(chance(0.6) ? { lastUserId: pick(["u1", "u2"]) } : {}) }; };
  const d = mk(), m = mk();
  add("cloudMergeSyncMeta", { disk: d, memory: m }, B.mergeSyncMeta(clean(d), clean(m)));
}
/* ---------- deletion-sync itself ---------- */
for (let i = 0; i < 200; i++) {
  const st = libState(); const meta = metaFor(liveOf(st));
  add("cloudDelRead", { value: meta }, B.readDeletionSync(clean(meta)));
  const full = { ...st, deletionSync: meta };
  add("cloudDelCompact", { meta: meta, state: st }, B.compactDeletionSync(B.readDeletionSync(clean(meta)), clean(st)));
  const changes = Array.from({ length: ri(5) }, () => pick([{ kind: "add", group: "liked", id: pick(TID) }, { kind: "delete", group: "liked", id: pick(TID) }, { kind: "edit", group: "playlists", id: pick(PID) }, { kind: "add", group: "tracks", id: pick(TID), parent: pick(PID) }, { kind: "clear", group: "history" }, { kind: "clear", group: "liked" }, { kind: "add", group: "searches", id: " Rock " }, { kind: "add", group: "liked" }, { kind: "add", group: "liked", id: "" }]));
  const next = pick([{}, { liked: tracks(3) }, { playlists: [{ id: "p1", tracks: tracks(2) }] }, { searches: ["rock"] }]);
  const realNow = Date.now; const now = T0 + ri(60) * 1000; Date.now = () => now;
  const rec2 = B.recordDeletionChanges(clean(full), clean(next), clean(changes));
  Date.now = realNow;
  add("cloudDelRecord", { state: full, next, changes, now }, rec2);
}

/* ---------- validate payload ---------- */
const bigStr = (n) => "x".repeat(n);
const poison = (v) => pick([null, 5, "x", [], {}, true, [1, 2], { id: 1 }, bigStr(16385)]);
function payloadFor(name) {
  let st;
  if (name === "library") {
    st = libState();
    for (const k of ["liked", "history"]) for (const t of arr(st[k])) { if (!t || typeof t !== "object") continue; if (chance(0.15)) t.thumb = pick(THUMBS); if (chance(0.05)) t.duration = pick([null, -1, "3", 1e999 > 0 ? 7 : 7]); if (chance(0.05)) delete t.title; if (chance(0.03)) t.title = bigStr(16385); }
    for (const p of arr(st.playlists)) { if (!p || typeof p !== "object") continue; if (chance(0.1)) p.createdAt = pick(["x", -1, 1.5]); if (chance(0.1)) p.orderedAt = pick(["x", -1, 2.5, null]); if (chance(0.1)) p.folderId = pick([null, 5, "", "f1"]); if (chance(0.1)) p.pinned = pick(["y", 1]); for (const t of arr(p.tracks)) if (t && typeof t === "object" && chance(0.15)) t.thumb = pick(THUMBS); if (chance(0.05)) p.tracks = pick([null, "x", [null, 1]]); if (chance(0.05)) p.id = pick(["", 5, "__proto__", bigStr(1025)]); }
    for (const f of arr(st.folders)) if (f && typeof f === "object" && chance(0.1)) f.name = pick([5, null]);
    if (chance(0.1)) st.folders = pick([null, "x", {}]);
    if (chance(0.1)) st.followedArtists = pick([null, [{ id: "a", name: "n", followedAt: "x" }], {}]);
    if (chance(0.1)) st.pinnedSingles = pick([null, "x", [], { a: true, b: 1, c: "no" }]);
    if (chance(0.1)) st.libraryOrder = pick([null, "x", [1, "", "ok", bigStr(201)], Array.from({ length: 5100 }, (_, i) => "k" + i)]);
    if (chance(0.1)) st.liked = pick([null, "x", {}, 5]);
    if (chance(0.1)) st.playlists = pick([null, "x", {}, 5]);
    if (chance(0.08)) { st.downloads = { x: 1 }; }
    delete st.deletionSync;
  } else if (name === "recent-searches") {
    st = chance(0.85) ? { searches: pick([sub(QS, ri(9)), [5, null, "", "ok", bigStr(16385)], "x", null, {}]) } : {};
  } else if (name === "listening-signals") {
    st = { ...(chance(0.9) ? { skips: pick([skipsOf(), skipsOf(), null, "x", [], { a: { count: -1, updatedAt: 1 }, b: { count: 1.5, updatedAt: 1 }, c: { count: 2, updatedAt: 3 }, d: null }]) } : {}), ...(chance(0.5) ? { version: pick([0, 3, -1, "x", null, 1.5]) } : {}) };
  } else if (name === "listening-history") {
    const bs = sub(["2026-01", "2026-02", "2026-03", "2025-12"], ri(4)).map(bucket);
    for (const b of bs) {
      if (chance(0.1)) b.month = pick(["2026-1", "x", "2026-01-01", "2026-01\n", 5]);
      for (const k of ["tracks"]) for (const e of Object.values(b[k])) if (e && typeof e === "object" && chance(0.2)) e.thumb = pick(THUMBS);
      if (chance(0.1)) b.days = { "2026-01-01": 5, "bad": 3, "2026-01-02": -1, "2026-01-03": "x" };
      if (chance(0.1)) b.hours = Array.from({ length: 24 }, () => pick([1, -1, "x", null, 5]));
      if (chance(0.05)) for (let j = 0; j < 700; j++) b.tracks["N" + j] = { title: "t", artist: "a", thumb: "", ms: (j * 37) % 1000, plays: 1 };
    }
    if (chance(0.1)) bs.push(null, 7);
    if (chance(0.1)) for (let j = 0; j < 40; j++) bs.push(bucket(`20${10 + (j % 30)}-${String(1 + (j % 12)).padStart(2, "0")}`));
    st = chance(0.9) ? { buckets: chance(0.05) ? pick([null, "x", {}]) : bs } : {};
  } else if (name === "artist-meta-cache") {
    const o = {};
    for (const n of sub(NAMES, ri(5))) o[n] = pick([{ id: "UC" + n, thumb: pick([null, "", "https://x/y.jpg", "javascript:1", 5]), resolvedAt: ri(99) }, { id: "UC", resolvedAt: 5 }, { id: "", resolvedAt: 5 }, { id: "UC", resolvedAt: "x" }, { resolvedAt: 5, id: "UC", thumb: "ftp://z", extra: 1 }, null, 5]);
    if (chance(0.05)) for (let j = 0; j < 450; j++) o["name" + j] = { id: "UC" + j, thumb: null, resolvedAt: j };
    st = chance(0.9) ? { byName: chance(0.05) ? pick([null, "x", []]) : o } : {};
  } else {
    st = {};
    for (const k of Object.keys(SET).concat(["downloadQuality", "streamingQuality", "playbackSpeed", "eqPresets", "weird", "autoplay"])) if (chance(0.5)) {
      const good = { downloadQuality: pick(["standard", "high", "lossless", "ultra"]), streamingQuality: pick(["low", "medium", "high", "lossless", "x"]), playbackSpeed: pick([1, 2, 2.5, -1, "1"]), crossfadeSeconds: pick([0, 30, 31, -1, "x"]), eqPresets: pick([[{ name: "A", gains: Array(10).fill(1) }], [], "x", [{ name: "", gains: [] }]]), eqGains: pick([Array(10).fill(0), Array(9).fill(0), "x"]), loudnessLevel: pick(["off", "loud", "LOUD", 5]), matchLanguage: pick(["", "hindi", "klingon", 5]), weird: pick([true, 1, "s"]) };
      st[k] = k in good ? good[k] : pick([true, false, 1, "z", null]);
    }
  }
  return st;
}
const STORES = ["library", "settings", "recent-searches", "listening-signals", "listening-history", "artist-meta-cache"];
const envelopeFor = (name) => {
  const e = { state: payloadFor(name), ...(chance(0.7) ? { version: pick([1, 0, 2]) } : chance(0.5) ? {} : { version: pick([-1, 1.5, "1", null]) }) };
  const r = rnd();
  if (r < 0.04) return pick([null, 5, "x", [], { state: null }, { state: [] }, { state: "x" }, { version: 1 }]);
  if (r < 0.07) { const o = JSON.parse('{"state":{"__proto__":{"a":1}}}'); return o; }
  if (r < 0.09) { e.state = JSON.parse('{"x":{"constructor":1}}'); return e; }
  if (r < 0.11) { let d = []; for (let i = 0; i < 30; i++) d = [d]; e.state = { x: d }; return e; }
  if (r < 0.12) { e.state = { x: Array.from({ length: 50001 }, () => 1) }; return e; }
  return e;
};
const run = (name, p) => { const c = clean(p); try { const s = B.validateCloudPayload(name, c); return { sanitized: s, payload: c }; } catch (e) { return { error: e.message }; } };
for (let i = 0; i < 1500; i++) {
  const name = pick(STORES.concat(chance(0.03) ? ["nope"] : []));
  const p = envelopeFor(name);
  add("cloudValidatePayload", { name, payload: p }, run(name, p));
}
/* ---------- validate rows ---------- */
const STAMPS = ["2026-12-20T07:33:12.123456+00:00", "2026-12-20T07:33:12Z", "2026-12-20", "2026-12-20T07:33:12.5Z", "2026-12-20T07:33+06:00", "2026-12-20 07:33:12+00", "garbage", "", "2026-02-30T00:00:00Z", "2026-13-01T00:00:00Z", "2026-12-20T25:00:00Z", "2026-12-20T24:00:00Z", "2024-02-29T10:00:00Z", "2025-02-29T10:00:00Z", 5, null, undefined];
for (let i = 0; i < 300; i++) {
  const rows = Array.from({ length: ri(6) }, () => { const name = pick(STORES.concat(["nope", 5])); const r = { store_name: name, payload: typeof name === "string" && STORES.includes(name) ? envelopeFor(name) : {}, updated_at: pick(STAMPS) }; if (chance(0.1)) delete r.updated_at; return chance(0.05) ? pick([null, 5, "x", []]) : r; });
  const dated = chance(0.5);
  const arg = chance(0.05) ? pick([null, {}, "x"]) : rows;
  const c = clean(arg);
  let o; try { o = B.validateCloudRows(c, dated); } catch (e) { o = { error: e.message }; }
  add("cloudValidateRows", { rows: arg, dated }, o);
}

/* ---------- sync.ts: strip for upload / device state / put local songs back ---------- */
const syncEntry = path.join(dir, "_sync_entry.ts");
fs.writeFileSync(syncEntry, `export * from "${APP}/electron/sync-merge";`);
const syncOut = path.join(dir, "_sync_bundle.mjs");
const stub = { name: "stub", setup(b) {
  b.onResolve({ filter: /^(electron|\.\/persist|\.\/data-transition|\.\/supabase|\.\/stats|@supabase\/supabase-js)$/ }, (a) => ({ path: a.path, namespace: "stub" }));
  b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: a.path === "./persist" ? "export const readData=(n)=>globalThis.__local?.[n]??null; export const writeData=async()=>{}; export const writeDataSync=()=>{};" : "export const app={getPath:()=>'/tmp'}; export const serializeData=(f)=>f(); export const authenticatedUserId=()=>null; export const readProfile=()=>null; export const sessionInfo=()=>({mode:null}); export const fitForSync=(x)=>x; export const flushSync=()=>{}; export const reloadStore=()=>{}; export const HISTORY_STORE='listening-history';", loader: "js" }));
  b.onLoad({ filter: /electron[\\/]sync\.ts$/ }, async (a) => ({ contents: (await fs.promises.readFile(a.path, "utf8")) + "\nexport { stripForUpload, localDeviceState, withDeviceState, withLocalSongs };", loader: "ts" }));
} };
await build({ entryPoints: [path.join(APP, "electron/sync.ts")], bundle: true, format: "esm", platform: "node", outfile: syncOut, logLevel: "error", plugins: [stub], external: ["fs", "path"] });
const S = await import(pathToFileURL(syncOut).href);
const lt = (id, extra = {}) => ({ id, title: "T " + id, artist: "A", thumb: "", duration: 5, ...extra });
const LID = ["local:a", "local:b", "local:c"], SID = ["s1", "s2", "s3", "s4"];
const mixTracks = (n) => sub(LID.concat(SID), n).map((id) => lt(id, id.startsWith("local:") && chance(0.7) ? { localPath: "/m/" + id } : chance(0.1) ? { localPath: "/x" } : {}));
const upState = () => ({ ...libState(), downloads: { a: 1 }, playlists: sub(PID, ri(4)).map((id) => ({ id, name: id, createdAt: 1, tracks: chance(0.1) ? "x" : mixTracks(ri(6)), ...(chance(0.2) ? { device: true } : {}) })), liked: chance(0.9) ? mixTracks(ri(5)) : undefined, ...(chance(0.15) ? { history: null } : {}) });
for (let i = 0; i < 300; i++) {
  const data = chance(0.05) ? pick([null, 5, "x", { state: null }, { version: 1 }]) : { state: upState(), version: 1 };
  add("cloudStripLibrary", { data }, S.stripForUpload("library", clean(data)));
  const remote = mixTracks(ri(5)).filter((t) => !t.id.startsWith("local:")), here = mixTracks(ri(7));
  add("cloudWithLocalSongs", { remote, here }, S.withLocalSongs(clean(remote), clean(here)));
}
for (let i = 0; i < 300; i++) {
  const name = pick(["library", "settings", "listening-signals"]);
  const localEnv = chance(0.1) ? null : { state: name === "settings" ? setState() : upState(), version: 1 };
  globalThis.__local = { [name]: clean(localEnv) };
  const dev = S.localDeviceState(name);
  add("cloudDeviceState", { name, local: localEnv }, dev);
  const payload = chance(0.1) ? pick([null, { state: null }, { version: 2 }]) : { state: name === "settings" ? setState() : { ...libState(), playlists: sub(PID, ri(4)).map((id) => ({ id, name: id, createdAt: 1, tracks: mixTracks(ri(5)).filter((t) => !t.id.startsWith("local:")) })) }, version: 1 };
  const device = chance(0.1) ? {} : dev;
  add("cloudWithDeviceState", { name, payload, device }, S.withDeviceState(name, clean(payload), clean(device)));
}

fs.writeFileSync(OUT, JSON.stringify(cases));
const per = {}; for (const c of cases) per[c.op] = (per[c.op] ?? 0) + 1;
console.log(cases.length, JSON.stringify(per));
