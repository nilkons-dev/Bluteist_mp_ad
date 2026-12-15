# Blutheist v17 optimization pass: notes

Nothing here removes a feature, animation or visual effect. Not yet verified by a real build or on-device run.

## Changes
- public/intro.js: reverb tail generated once and reused (same maths, cheaper); fewer main-thread samples per launch.
- src/components/CoverWall.tsx: row widths from a ResizeObserver (no forced reflow in the frame loop); automatic frame-time downgrade removed. data-lite only for an explicit Battery saver choice.
- src/mobile/env.ts, src/App.tsx, src/views/SettingsView.tsx: one performance manager. "Automatic" = full effects; the hardware (CPU/RAM) downgrade is gone. Settings choice and the post-crash fallback in preboot.ts are unchanged.
- src/components/TrackList.tsx, RowLight.tsx: memoised rows, stable handlers; only the playing row follows play state.
- src/lib/likedSet.ts (new): set-based liked lookup used by every row and player.
- src/lib/lazyView.tsx (new) + src/App.tsx: heavy views are split into chunks and preloaded while idle after the intro; once loaded they render synchronously (no Suspense flash).
- src/views/ReplayView.tsx: selectors instead of the whole library store.
- electron/music-service.ts: when YouTube clients race, only the winner writes the stream cache / preferred client; losing clients' probes are aborted.
- scripts/android/blutheist-sideload.jks removed from the source package (keep it in the repo / use GitHub secrets).
- tsconfig.json, tsconfig.android.json, vite.config.ts, src/mobile/empty.ts: desktop typecheck/build no longer needs the Android-only capacitor-nodejs plugin (stubbed for desktop; Android keeps the real plugin and real types). This fixed the Windows workflow failing at `tsc` with TS2307.

## First things to check after a build
npm run typecheck, npm test, npm run build (confirm the split view chunks load), then open Settings, Replay, Local music, Podcasts, Spotify and a folder on a phone, including right after launch.

## Scroll smoothness pass
- src/mobile/PullToRefresh.tsx + mobile.css (#view-scroll overscroll-behavior-y: none): the document-level touchmove listener is passive now (no preventDefault), so the compositor no longer waits for the main thread before each scroll step of every page.
- src/lib/useEdgeFades.ts: no style write on scroll events that change nothing.
- mobile.css: the original already skipped off-screen song rows (content-visibility: auto); the placeholder is now the exact row height for each list (60 / 64 / 66 px), so nothing can jump.

## Second-stage audit
- CoverWall: Battery saver now applies immediately (env.ts onPerfChange); on touch screens the 432 cards no longer get a permanent GPU layer each (only the 12 rows do); only the rows near the middle load at high fetch priority. Same covers, layout and look.
- lazyView: a chunk that fails to load shows "Try again" inside the page (no full-screen crash); opening the menu warms every split view.
- intro.js: the fallback synthesis (used only when the ready-made sound cannot play) generates its two noise buffers with a faster generator; the normal path never builds them.
- build-android.yml: with no signing secrets and no committed sideload keystore the build now fails with an explanation. No keystore is ever generated.
- tests/stage2-regressions.test.mjs: regression tests for all of the above.
