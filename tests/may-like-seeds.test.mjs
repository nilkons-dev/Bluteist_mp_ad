import test from "node:test";
import assert from "node:assert/strict";
import { srcModule } from "./helpers/src-module.mjs";

const seeds = srcModule("../src/lib/recs/mayLikeSeeds");

const song = (id, artist, title = `song ${id}`, extra = {}) => ({ id, title, artist, duration: 200, thumb: "", ...extra });
const none = { artists: [], searches: [], playlists: [], liked: [], spotify: [], avoid: new Set() };

test("one search is enough to follow an artist (nothing played, nothing saved)", () => {
  const found = Array.from({ length: 10 }, (_, i) => song(`a${i}`, "Kaavish", `Kaavish song ${i}`, { artistId: "UC_kaavish" }));
  const out = seeds.collectSeeds({ ...none, searches: [{ q: "kaavish", songs: found }] });
  assert.equal(out.length, 1);
  assert.equal(out[0].name, "Kaavish");
  assert.equal(out[0].id, "UC_kaavish");
  assert.deepEqual(out[0].from, ["search"]);
  assert.ok(out[0].weight > 0.9);
});

test("a search for a kind of music names no artist and becomes a row of its own", () => {
  const found = Array.from({ length: 12 }, (_, i) => song(`l${i}`, `Artist ${i}`, `Chill track ${i}`));
  const read = seeds.readSearch(found);
  assert.equal(read.artist, null);
  assert.equal(read.mood, true);
  assert.equal(seeds.moodSearches([{ q: "lofi", songs: found }]).length, 1);
});

test("a search for one song (covers, remixes) is not a mood, and follows the first result's artist gently", () => {
  const found = [
    song("o", "Arijit Singh", "Tum Hi Ho"),
    ...Array.from({ length: 9 }, (_, i) => song(`c${i}`, `Cover ${i}`, `Tum Hi Ho (Cover ${i})`)),
  ];
  const read = seeds.readSearch(found);
  assert.equal(read.mood, false);
  const out = seeds.collectSeeds({ ...none, searches: [{ q: "tum hi ho", songs: found }] });
  assert.equal(out[0].name, "Arijit Singh");
  assert.ok(out[0].weight < 0.6);
});

test("newer searches count more than older ones", () => {
  const a = Array.from({ length: 10 }, (_, i) => song(`a${i}`, "Artist A"));
  const b = Array.from({ length: 10 }, (_, i) => song(`b${i}`, "Artist B"));
  const out = seeds.collectSeeds({ ...none, searches: [{ q: "b", songs: b }, { q: "a", songs: a }] });
  assert.deepEqual(out.map((s) => s.name), ["Artist B", "Artist A"]);
  assert.ok(out[0].weight > out[1].weight);
});

test("playlists and likes follow the artists the listener gathered; unknown artists never lead", () => {
  const playlist = [song("1", "Lata Mangeshkar"), song("2", "Lata Mangeshkar"), song("3", "Kishore Kumar"), song("4", "Unknown artist"), song("5", "Various Artists")];
  const out = seeds.collectSeeds({ ...none, playlists: [playlist], liked: [song("6", "Kaavish")] });
  const names = out.map((s) => s.name);
  assert.ok(names.includes("Lata Mangeshkar"));
  assert.ok(names.includes("Kaavish"));
  assert.ok(!names.some((n) => /unknown|various/i.test(n)));
  assert.equal(names[0], "Lata Mangeshkar");
});

test("an artist the listener keeps skipping is pushed far down", () => {
  const found = Array.from({ length: 10 }, (_, i) => song(`a${i}`, "Skipped Singer"));
  const out = seeds.collectSeeds({ ...none, searches: [{ q: "x", songs: found }], avoid: new Set(["skipped singer"]) });
  assert.ok(out.length === 0 || out[0].weight < 0.3);
});

test("the taste profile's plays and the lately vote lead; weights are capped", () => {
  const out = seeds.collectSeeds({
    ...none,
    artists: [
      { key: "alpha", name: "Alpha", artistId: "UCa", score: 40, lately: 3, skips: 0 },
      { key: "beta", name: "Beta", artistId: null, score: 10, lately: 0, skips: 0 },
    ],
    liked: Array.from({ length: 8 }, (_, i) => song(`l${i}`, "Alpha")),
  });
  assert.equal(out[0].name, "Alpha");
  assert.ok(out[0].weight <= 2);
  assert.deepEqual(out[0].from.slice(0, 1), ["play"]);
});

test("neighbours several favourites share outrank one only a single favourite mentions", () => {
  const A = { key: "a", name: "A", id: "a", weight: 1, from: ["play"] };
  const B = { key: "b", name: "B", id: "b", weight: 1, from: ["play"] };
  const out = seeds.consensusNeighbours(
    [
      { seed: A, neighbours: [{ id: "x", name: "Only A" }, { id: "s", name: "Shared" }] },
      { seed: B, neighbours: [{ id: "s", name: "Shared" }, { id: "y", name: "Only B" }, { id: "a", name: "A" }] },
    ],
    new Set(["a", "b"]),
    new Set()
  );
  assert.equal(out[0].name, "Shared");
  assert.equal(out[0].votes, 2);
  assert.ok(!out.some((n) => n.name === "A"), "the listener's own artists are not neighbours");
});

test("a row never holds a blocked or used song, and no artist fills it", () => {
  const rowOf = (artist, n, p) => Array.from({ length: n }, (_, i) => song(`${p}${i}`, artist));
  const out = seeds.weaveRow({
    lists: [rowOf("One", 6, "o"), rowOf("Two", 6, "t"), rowOf("Three", 6, "h")],
    own: rowOf("Seed", 4, "s"),
    size: 12,
    perArtist: 2,
    used: new Set(["o0"]),
    blocked: new Set(["t0"]),
  });
  assert.ok(out.length >= 6);
  assert.ok(!out.some((t) => t.id === "o0" || t.id === "t0"));
  const per = new Map();
  for (const t of out) per.set(t.artist, (per.get(t.artist) ?? 0) + 1);
  assert.ok([...per.values()].every((n) => n <= 2));
  assert.equal(new Set(out.map((t) => t.id)).size, out.length);
});

test("karaoke, hour-long mixes, episodes and local files are not songs for a row", () => {
  assert.equal(seeds.usableSong(song("k", "A", "Tum Hi Ho (Karaoke Version)")), false);
  assert.equal(seeds.usableSong({ ...song("m", "A"), duration: 3600 }), false);
  assert.equal(seeds.usableSong({ ...song("e", "A"), episode: true }), false);
  assert.equal(seeds.usableSong(song("local:abc", "A")), false);
  assert.equal(seeds.usableSong(song("ok", "A")), true);
});

test("a new install follows nothing: no seeds, no rows, no language suggested", () => {
  assert.deepEqual(seeds.collectSeeds(none), []);
});

test("the Bangladesh starter shelves carry no Bangla seed", async () => {
  const fs = await import("node:fs");
  const src = fs.readFileSync(new URL("../src/lib/recs/starter.ts", import.meta.url), "utf8");
  const bd = src.slice(src.indexOf("export function seedsFor"), src.indexOf("let memory"));
  assert.ok(!/case "BD"/.test(bd), "Bangladesh falls to the worldwide seeds");
  assert.ok(!/bangla|bengali|rabindra/i.test(bd), "no Bangla query in any market's seeds");
});
