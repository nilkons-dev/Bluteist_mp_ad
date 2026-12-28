// Golden for native/src/queue.rs + seeded.rs: drive the ORIGINAL src/stores/player.ts (real zustand) with random op sequences.
// Usage: node gen_queue.mjs <original app dir> <out.json>   (needs esbuild + zustand in node_modules next to this file)
import { build } from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const [APP, OUT] = process.argv.slice(2);
const tmp = path.join(path.dirname(OUT), "_player_bundle.mjs");
const stubs = {
  settings: "export const useSettings={getState:()=>({autoplay:globalThis.__autoplay})};",
  room: "export const inRoom=()=>globalThis.__inRoom;",
};
await build({
  entryPoints: [path.join(APP, "src/stores/player.ts")], bundle: true, format: "esm", platform: "node", outfile: tmp, logLevel: "error", nodePaths: [path.resolve("node_modules")],
  plugins: [{ name: "stub", setup(b) {
    b.onResolve({ filter: /^\.\/(settings|room)$/ }, (a) => ({ path: a.path.slice(2), namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, (a) => ({ contents: stubs[a.path], loader: "js" }));
  } }],
});
const { usePlayer, nextPass, upNext } = await import(pathToFileURL(tmp).href);

let rs = 12345;
const rnd = () => { rs = (Math.imul(rs, 1664525) + 1013904223) >>> 0; return rs / 4294967296; };
const ri = (n) => Math.floor(rnd() * n);
const IDS = ["aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd", "eeeeeeeeeee", "fffffffffff", "ggggggggggg", "hhhhhhhhhhh", "x1", "x2", "local:abc", "iiiiiiiiiii"];
const track = (i) => ({ id: IDS[i % IDS.length], title: "T" + i, artist: "A", duration: 200, thumb: "", ...(i % 7 === 3 ? { episode: true } : {}) });
const tracks = (n) => Array.from({ length: n }, () => track(ri(IDS.length)));
const FIELDS = ["queue", "index", "playing", "position", "duration", "volume", "muted", "shuffle", "repeat", "seekNonce", "error", "autoplayCount", "awaitingAutoplay", "contextId", "playingFrom", "unshuffled", "blendInto"];
const snap = () => { const s = usePlayer.getState(); return JSON.parse(JSON.stringify(Object.fromEntries(FIELDS.map((k) => [k, s[k] === undefined ? null : s[k]])))); };
const INIT = { queue: [], index: 0, playing: false, buffering: false, position: 0, duration: 0, buffered: 0, volume: 0.8, muted: false, shuffle: false, repeat: "off", seekNonce: 0, error: null, autoplayCount: 0, awaitingAutoplay: false, contextId: 0, playingFrom: null, unshuffled: null, blendInto: null };

const scenarios = [];
for (let sc = 0; sc < 150; sc++) {
  usePlayer.setState({ ...INIT });
  const first = snap();
  const steps = [];
  const n = 5 + ri(40);
  for (let k = 0; k < n; k++) {
    const seed = Math.floor(rnd() * 4294967296) >>> 0;
    Math.random = () => seed / 4294967296;
    globalThis.__autoplay = rnd() < 0.7; globalThis.__inRoom = rnd() < 0.15;
    const s = usePlayer.getState();
    const len = s.queue.length;
    const ctx = { autoplay: globalThis.__autoplay, inRoom: globalThis.__inRoom };
    let op, args = {}, result = null;
    const r = ri(100);
    if (r < 8) { op = "playQueue"; args = { tracks: tracks(1 + ri(8)), startIndex: ri(9) - 1, ...(rnd() < 0.5 ? { from: "pl_" + ri(3) } : {}) }; s.playQueue(args.tracks, args.startIndex, args.from); }
    else if (r < 13) { op = "playTrack"; args = { track: track(ri(IDS.length)) }; s.playTrack(args.track); }
    else if (r < 17) { op = "jumpTo"; args = { i: ri(len + 2) - 1 }; s.jumpTo(args.i); }
    else if (r < 33) { const list = rnd() < 0.3; op = "addToQueue"; args = { tracks: list ? track(ri(IDS.length)) : tracks(1 + ri(4)), playNext: rnd() < 0.5 }; result = s.addToQueue(args.tracks, args.playNext); }
    else if (r < 41) { op = "moveUpcoming"; args = { from: ri(len + 2), to: ri(len + 2) - 1 }; s.moveUpcoming(args.from, args.to); }
    else if (r < 47) { op = "removeAt"; args = { i: ri(len + 2) - 1 }; s.removeAt(args.i); }
    else if (r < 49) { op = "clearUpcoming"; s.clearUpcoming(); }
    else if (r < 56) { op = "appendAutoplay"; args = { tracks: tracks(1 + ri(5)) }; s.appendAutoplay(args.tracks); }
    else if (r < 58) { op = "dropAutoplay"; s.dropAutoplay(); }
    else if (r < 59) { op = "stopAwaiting"; s.stopAwaiting(); }
    else if (r < 73) { op = "next"; args = { manual: rnd() < 0.5, ...ctx }; s.next(args.manual); }
    else if (r < 76) { const nx = upNext(s); op = "finishBlend"; args = { id: nx && rnd() < 0.8 ? nx.id : "zzzzzzzzzzz", position: ri(50) }; result = s.finishBlend(args.id, args.position); }
    else if (r < 80) { op = "prev"; s.prev(); }
    else if (r < 82) { op = "toggle"; s.toggle(); }
    else if (r < 83) { op = "setPlaying"; args = { playing: rnd() < 0.5 }; s.setPlaying(args.playing); }
    else if (r < 85) { op = "seek"; args = { sec: ri(300) - 20 }; s.seek(args.sec); }
    else if (r < 86) { op = "setVolume"; args = { v: rnd() * 1.6 - 0.3 }; s.setVolume(args.v); }
    else if (r < 87) { op = "toggleMute"; s.toggleMute(); }
    else if (r < 94) { op = "toggleShuffle"; s.toggleShuffle(); }
    else if (r < 96) { op = "cycleRepeat"; s.cycleRepeat(); }
    else if (r < 98) { op = "setTime"; args = { position: ri(250) + 0.5, duration: rnd() < 0.7 ? 180 + ri(100) : 0 }; s._setTime(args.position, args.duration); }
    else { op = "upNext"; result = upNext(s) ?? null; }
    steps.push({ op, args: { ...args, seed }, ctx, after: snap(), result });
  }
  scenarios.push({ first, steps });
}
// nextPass on its own
const passes = [];
for (let i = 0; i < 300; i++) { const q = tracks(ri(9)); passes.push({ q: q.map((t) => t.id), out: nextPass(q).map((t) => t.id) }); }
fs.writeFileSync(OUT, JSON.stringify({ scenarios, passes }));
fs.unlinkSync(tmp);
console.log(scenarios.length, "scenarios,", scenarios.reduce((a, s) => a + s.steps.length, 0), "steps");
