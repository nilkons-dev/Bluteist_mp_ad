import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import { build } from "esbuild";

/**
 * Local-library Windows-path and concurrency regressions run against the REAL
 * module (bundled with esbuild) in this process. Only "./persist" is replaced
 * — with the real atomic-write semantics on a scratch directory — and the
 * "music-metadata" dynamic import is intercepted. No Electron runtime needed:
 * the module only uses app.getPath().
 */
const require = createRequire(import.meta.url);

async function loadLocalLibrary({ parseFile, countReads = false } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "bytune-lib-"));
  const store = new Map();
  let reads = 0;
  const persistMock = {
    readData: (n) => {
      if (countReads) reads++;
      return store.has(n) ? JSON.parse(JSON.stringify(store.get(n))) : null;
    },
    writeData: async (n, v) => { store.set(n, JSON.parse(JSON.stringify(v))); },
    writeDataSync: (n, v) => { store.set(n, JSON.parse(JSON.stringify(v))); },
  };
  const electronStub = { app: { getPath: () => path.join(dir, "userdata") } };
  const { outputFiles } = await build({
    entryPoints: [fileURLToPath(new URL("../electron/local-library.ts", import.meta.url))],
    bundle: true, platform: "node", format: "cjs", write: false,
    plugins: [{
      name: "stub-electron-persist",
      setup(b) {
        b.onResolve({ filter: /^electron$|^\.\/persist$|^music-metadata$/ }, (a) => ({ path: a.path, namespace: "stub" }));
        b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({
          contents: a.path === "electron"
            ? "module.exports = globalThis.__electronStub;"
            : a.path === "./persist"
              ? "module.exports = globalThis.__persistStub;"
              : "module.exports = globalThis.__parseStub;",
          loader: "js",
        }));
      },
    }],
  });
  globalThis.__electronStub = electronStub;
  globalThis.__persistStub = persistMock;
  globalThis.__parseStub = { parseFile: parseFile ?? (async () => ({ common: {}, format: { duration: 120 } })) };
  const outfile = path.join(fs.mkdtempSync(path.join(os.tmpdir(), "bytune-lib-bundle-")), "local-library.cjs");
  fs.writeFileSync(outfile, outputFiles[0].text);
  const api = require(outfile);
  return {
    api, store, dir, reads: () => reads,
    cleanup: () => {
      fs.rmSync(dir, { recursive: true, force: true });
      fs.rmSync(path.dirname(outfile), { recursive: true, force: true });
    },
  };
}

function makeMusic() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "bytune-seed-"));
  const music = path.join(root, "Music");
  fs.mkdirSync(path.join(music, "Album One"), { recursive: true });
  for (const f of ["a.mp3", path.join("Album One", "b.mp3"), "Voice 001.mp3", "short.mp3", "old.wma"]) fs.writeFileSync(path.join(music, f), "x".repeat(2048));
  return { root, music };
}

test("seed: songs appear from the media index with no file opened, folders included, junk left out", async () => {
  const lib = await loadLocalLibrary({ parseFile: async () => { throw new Error("no file may be opened by a seed"); } });
  const { root, music } = makeMusic();
  try {
    const rows = [
      [path.join(music, "a.mp3"), "Song A", "<unknown>", "", 200000, 2048, 1700000000],
      [path.join(music, "Album One", "b.mp3"), "", "Artist B", "Alb", 181000, 2048, 1700000001],
      [path.join(music, "Voice 001.mp3"), "Voice", "", "", 90000, 2048, 1700000002],
      [path.join(music, "short.mp3"), "Short", "", "", 12000, 2048, 1700000003],
      [path.join(music, "old.wma"), "Wma", "", "", 200000, 2048, 1700000004],
      ["relative/path.mp3", "x", "", "", 200000, 1, 1],
    ];
    const res = await lib.api.seedLibraryFromIndex(rows, [music], true);
    assert.equal(res.added, 2);
    const saved = lib.api.readLocalLibrary();
    assert.equal(saved.tracks.length, 2);
    const a = saved.tracks.find((t) => t.title === "Song A");
    assert.equal(a.artist, "Unknown artist"); // "<unknown>" is not a name
    assert.equal(a.duration, 200);
    assert.equal(a.codec, undefined); // no codec: the scan reads it properly
    assert.equal(saved.tracks.find((t) => t.artist === "Artist B").album, "Alb");
    const folderNames = saved.folders.map((f) => path.basename(f.path)).sort();
    assert.deepEqual(folderNames, ["Album One", "Music"]);
    // Asking again changes nothing.
    const again = await lib.api.seedLibraryFromIndex(rows, [music], true);
    assert.equal(again.added, 0);
    assert.equal(lib.api.readLocalLibrary().tracks.length, 2);
  } finally {
    lib.cleanup();
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test("seed then scan: songs are read once, keep the index length when the tags have none, header length asked first", async () => {
  const calls = [];
  const lib = await loadLocalLibrary({
    parseFile: async (file, opts) => {
      calls.push([path.basename(file), opts.duration]);
      return { common: { title: "Tagged " + path.basename(file) }, format: { duration: undefined, codec: "MPEG 1 Layer 3" } };
    },
  });
  const { root, music } = makeMusic();
  try {
    const rows = [
      [path.join(music, "a.mp3"), "Song A", "", "", 200000, 2048, 1700000000],
      [path.join(music, "Album One", "b.mp3"), "Song B", "", "", 181000, 2048, 1700000001],
    ];
    await lib.api.seedLibraryFromIndex(rows, [music], true);
    const res = await lib.api.scanLibrary(true);
    const a = res.tracks.find((t) => t.path.endsWith("a.mp3"));
    assert.ok(a, "the song is still there after the scan");
    assert.equal(a.duration, 200); // the tags had no length, the index's is kept
    assert.equal(a.codec, "mpeg 1 layer 3");
    assert.equal(a.title, "Tagged a.mp3");
    // The index length was known, so no full-file length read was needed: only the header read ran.
    const seededCalls = calls.filter(([name]) => name === "a.mp3" || name === "b.mp3");
    assert.equal(seededCalls.length, 2);
    assert.ok(seededCalls.every(([, d]) => d === false), JSON.stringify(calls));
    // A second scan carries the finished records forward without opening those files again (clips left out are re-read, as before).
    calls.length = 0;
    await lib.api.scanLibrary(true);
    assert.equal(calls.filter(([name]) => name === "a.mp3" || name === "b.mp3").length, 0);
  } finally {
    lib.cleanup();
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test("cover pass: songs without a cover are listed, the phone's thumbnails are attached, a scan keeps them and skips the file's own picture", async () => {
  const reads = [];
  const lib = await loadLocalLibrary({
    parseFile: async (file, opts) => {
      reads.push([path.basename(file), opts.skipCovers]);
      return { common: { title: "T" }, format: { duration: 200, codec: "MPEG 1 Layer 3" } };
    },
  });
  const { root, music } = makeMusic();
  try {
    const rows = [
      [path.join(music, "a.mp3"), "Song A", "", "", 200000, 2048, 1700000000],
      [path.join(music, "Album One", "b.mp3"), "Song B", "", "", 181000, 2048, 1700000001],
    ];
    await lib.api.seedLibraryFromIndex(rows, [music], true);
    const targets = lib.api.artTargets();
    assert.equal(targets.length, 2);
    const [pathA, hashA] = targets.find(([p]) => p.endsWith("a.mp3"));
    const [, hashB] = targets.find(([p]) => p.endsWith("b.mp3"));
    // The phone writes a thumbnail for A (newer than the file); none exists for B.
    const artDir = path.join(lib.dir, "userdata", "local-art");
    fs.mkdirSync(artDir, { recursive: true });
    fs.writeFileSync(path.join(artDir, `${hashA}.jpg`), "jpegbytes");
    const future = new Date(Date.now() + 5000);
    fs.utimesSync(path.join(artDir, `${hashA}.jpg`), future, future);
    const changed = await lib.api.attachArt([`${hashA}.jpg`, "../../etc/passwd"], [hashB]);
    assert.equal(changed, 2);
    let saved = lib.api.readLocalLibrary();
    assert.equal(saved.tracks.find((t) => t.path === pathA).art, `localart://${hashA}.jpg`);
    assert.equal(saved.tracks.find((t) => t.id === `local:${hashB}`).noArt, true);
    // Neither is asked for again.
    assert.equal(lib.api.artTargets().length, 0);
    // The scan reads the tags without the picture of A (its thumbnail is fresh), and keeps the cover.
    await lib.api.scanLibrary(true);
    saved = lib.api.readLocalLibrary();
    assert.equal(saved.tracks.find((t) => t.path === pathA).art, `localart://${hashA}.jpg`);
    assert.equal(reads.find(([n]) => n === "a.mp3")[1], true);
    assert.equal(reads.find(([n]) => n === "b.mp3")[1], false);
  } finally {
    lib.cleanup();
    fs.rmSync(root, { recursive: true, force: true });
  }
});
