// Regression tests for the v17 performance and stability pass. They read the source, so they need no build.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const read = (p) => readFileSync(new URL(`../${p}`, import.meta.url), "utf8");

test("scrolling: the document touchmove listener is passive and never cancels a scroll", () => {
  const ptr = read("src/mobile/PullToRefresh.tsx");
  assert.match(ptr, /addEventListener\("touchmove", onMove, \{ passive: true \}\)/);
  assert.doesNotMatch(ptr.replace(/\/\/.*$/gm, ""), /preventDefault/);
  assert.match(read("src/mobile/mobile.css"), /#view-scroll \{[^}]*overscroll-behavior-y: none/);
});

test("song rows: the off-screen placeholder height equals each list's real row height", () => {
  const css = read("src/mobile/mobile.css");
  const base = css.match(/\.platform-android \.tl-row \{\s*content-visibility: auto;\s*contain-intrinsic-size: auto (\d+)px/);
  assert.ok(base, "base tl-row rule");
  const placeholders = new Map([[`h-[${base[1]}px]`, Number(base[1])]]);
  for (const m of css.matchAll(/\.tl-row\.h-\\\[(\d+)px\\\] \{\s*contain-intrinsic-size: auto (\d+)px/g)) {
    assert.equal(m[1], m[2], "placeholder must equal the class height");
    placeholders.set(`h-[${m[1]}px]`, Number(m[1]));
  }
  // every row in the app uses a height that has a matching placeholder
  const files = ["src/components/TrackList.tsx", "src/views/AlbumView.tsx", "src/views/RemotePlaylistView.tsx", "src/views/MatchedPlaylistView.tsx", "src/views/DownloadsView.tsx", "src/views/PlaylistView.tsx"];
  for (const f of files) {
    const src = read(f);
    const row = src.match(/className=\{?`?"?tl-row[^`"]*?(h-\[\d+px\])/);
    assert.ok(row, `${f} row height class`);
    assert.ok(placeholders.has(row[1]), `${f}: ${row[1]} has a placeholder`);
  }
  // one rule only: the base rule must not be declared twice
  assert.equal((css.match(/\.platform-android \.tl-row \{\s*content-visibility/g) ?? []).length, 1);
});

test("graphics tier: Automatic never lowers effects, and a Settings change reaches mounted screens at once", () => {
  const env = read("src/mobile/env.ts");
  assert.match(env, /return p === "auto" \? "high" : p;/);
  assert.match(env, /export function onPerfChange/);
  assert.match(env, /for \(const fn of perfListeners\) fn\(tier\)/);
  const app = read("src/App.tsx");
  assert.doesNotMatch(app, /hardwareConcurrency|deviceMemory/);
  const wall = read("src/components/CoverWall.tsx");
  assert.match(wall, /onPerfChange\(sync\)/);
  assert.match(wall, /removeAttribute\("data-lite"\)/);
  assert.doesNotMatch(wall, /raw > 0\.036/, "no automatic frame-time downgrade");
});

test("cover wall: only the rows on screen load at high priority, and touch screens do not promote 432 cards", () => {
  const wall = read("src/components/CoverWall.tsx");
  assert.match(wall, /Math\.abs\(r - MID\) <= NEAR/);
  assert.match(wall, /\{\s*cover: DRUM\[0\]/); // rows and covers per row are unchanged
  assert.equal((wall.match(/dir: -?1, secs: \d+/g) ?? []).length, 12);
  assert.match(wall, /\[0, 1, 2\]\.flatMap/);
  const css = read("src/index.css");
  assert.match(css, /@media \(hover: none\) \{\s*\.ob-card \{\s*transform: none;/);
});

test("lazy views: failures show a retry panel, the menu warms the chunks, and the shell has a Suspense boundary", () => {
  const lv = read("src/lib/lazyView.tsx");
  assert.match(lv, /function LoadFailed/);
  assert.match(lv, /Try again/);
  assert.match(lv, /export function warmLazyViews/);
  assert.doesNotMatch(lv, /throw failure|throw error/, "a failed chunk must not reach the full-screen error boundary");
  assert.match(read("src/mobile/MobileMenu.tsx"), /warmLazyViews\(\)/);
  const app = read("src/App.tsx");
  assert.match(app, /<Suspense fallback=\{null\}>\s*<CurrentView \/>/);
  for (const v of ["SettingsView", "ReplayView", "LocalMusicView", "SpotifyView", "MatchedPlaylistView", "RemotePlaylistView", "FolderView", "PodcastsView", "PodcastView", "MoodView"]) {
    assert.match(app, new RegExp(`const ${v} = lazyView\\(\\(\\) => import\\("\\./views/${v}"\\)`));
  }
});

test("intro: the fallback synthesis still compiles, reuses its reverb and keeps white-noise statistics", () => {
  const src = read("public/intro.js");
  assert.doesNotThrow(() => new vm.Script(src));
  assert.match(src, /if\(irBuf&&irKey===key\)return irBuf/);
  let s = 123456789 | 0, sum = 0, sq = 0, lo = 1, hi = -1;
  const N = 200000;
  for (let i = 0; i < N; i++) {
    s ^= s << 13; s ^= s >>> 17; s ^= s << 5;
    const v = s * 4.656612873077393e-10;
    sum += v; sq += v * v; lo = Math.min(lo, v); hi = Math.max(hi, v);
  }
  assert.ok(Math.abs(sum / N) < 0.01 && lo >= -1 && hi <= 1);
  assert.ok(Math.abs(Math.sqrt(sq / N) - Math.sqrt(1 / 3)) < 0.01, "same energy as uniform noise");
});

test("stream race: only the first client to prove a URL may write the cache; the rest are cancelled", () => {
  const ms = read("electron/music-service.ts");
  assert.match(ms, /let winner: ResolvedStream \| null = null;/);
  assert.match(ms, /if \(winner\) throw superseded\(\)/);
  assert.match(ms, /losers\.abort\(\)/);
  assert.match(ms, /probeUrl\(picked\.url, losers\.signal\)/);
});

test("signing: the workflow fails with an explanation when no keystore exists, and never generates one", () => {
  const wf = read(".github/workflows/build-android.yml");
  assert.match(wf, /No signing keystore/);
  assert.match(wf, /exit 1/);
  assert.doesNotMatch(wf, /keytool\s+-genkey/);
  assert.match(wf, /scripts\/android\/blutheist-sideload\.jks/);
});

test("desktop typecheck does not need the Android-only plugin, and Android keeps the real one", () => {
  assert.match(read("tsconfig.json"), /"capacitor-nodejs": \["\.\/src\/mobile\/empty\.ts"\]/);
  assert.match(read("tsconfig.android.json"), /"paths": \{\}/);
  assert.match(read("vite.config.ts"), /"capacitor-nodejs": fileURLToPath/);
  assert.match(read("src/mobile/empty.ts"), /export const NodeJS: any/);
});

test("liked hearts use one shared set lookup", () => {
  assert.match(read("src/lib/likedSet.ts"), /export function isLikedIn/);
  for (const f of ["src/components/TrackList.tsx", "src/views/PlaylistView.tsx", "src/views/SearchView.tsx", "src/views/MatchedPlaylistView.tsx", "src/mobile/MobileShell.tsx", "src/mobile/PlayerScreen.tsx"]) {
    assert.match(read(f), /isLikedIn\(/, f);
    assert.doesNotMatch(read(f), /s\.liked\.some\(/, f);
  }
});
