# HANDOFF — Meuesta (native Android)

This file is the source of truth for the project. A person or an AI should be able to continue from it without any earlier chat.

## 1. Status
- **Version 2.0.0** (`versionCode 100`). The owner declared the project **complete** on 28 December 2026. No step is pending.
- New work starts only when the owner asks for it.
- **31 December 2026:** mini player morph + scroll-hiding menu bar, section 5f. All 4 phases written; phases 1-4 built in CI. Fixed after the phone test: the page behind showed through the player (opaque floor in `PlayerSheet`).
- **30 December 2026:** YouTube link import and YouTube Music connect requested (section 5b). **All 3 phases work on the phone. Now: UI bug fixes, section 5c (all 4 fix phases confirmed on the phone; new capsule menu bar, section 5d, awaits the test).**
- **29 December 2026:** Discord Rich Presence added at the owner's request (section 5a). Not yet compiled by CI or tried on a phone.
- Repository: `nilkons-dev/Bluteist_mp_ad` (public). `main` is the native app. `native` holds an older porting snapshot; `old-app-backup` holds the original Electron/React app.

## 2. What the app is
Meuesta (published by Blutheist; formerly named Blutheist) is a music player for Android 8.0+: streaming search and playback, synced lyrics, offline downloads, local folders, a 10-band equalizer, live spectrum, crossfade, playlists, Spotify/CSV/text playlist import, listening replay ("Encore"), dark and light themes, backup and restore.

It is a native rewrite of the original app (Electron + React + TypeScript, shipped on Android as a Capacitor WebView with Node.js). The goal was the same features, UI and animations with better performance and security.

`applicationId` is `com.blutheist.music`, so it installs over the old APK when signed with the same key.

## 3. Stack
| Area | Choice |
|---|---|
| Language / UI | Kotlin 2.5.0, Jetpack Compose (BOM 2024.12.01) |
| Build | AGP 9.4.1 (built-in Kotlin), Gradle 9.8.1 in CI, KSP 2.3.15, JDK 17 |
| Android | minSdk 26, compile/target 35, NDK 27.0.12077973, build-tools 36 |
| Playback | Media3 1.5.0 |
| Network / parsing | OkHttp 4.12, kotlinx.serialization, Jsoup 1.18.3 |
| Images | Coil 2.7.0 |
| Native core | Rust crate `native/` (`blutheist_native`) over JNI |

Dependency versions live in `gradle/libs.versions.toml`. There is no Gradle wrapper (`gradlew`); CI installs Gradle itself.

## 4. Source map (`app/src/main/kotlin/com/blutheist/music/`)
| Folder | Content |
|---|---|
| root | `MainActivity`, `BlutheistApp`, `AppContainer` (object graph), `SpotifyLoginActivity`, `AccountFlows` |
| `audio/` | Engine, decks, crossfade, EQ, spectrum tap, loudness, sleep timer, `PlaybackService` |
| `backend/` | InnerTube client, stream resolving, PoToken, downloads, local library, lyrics engine and providers, matching |
| `data/` | Stores (settings, library, player, stats, profile), backup, sync, secrets |
| `presence/` | Discord Rich Presence (adapted from LastWave) |
| `playback/` | Collections, autoplay, download flow, Spotify hub, track actions |
| `recs/` | Recommendations and home feed |
| `ui/` | `shell`, `home`, `search`, `library`, `player`, `explore`, `settings`, `replay`, `collection`, `onboarding`, `intro`, `components`, `theme`, `icons` |
| `replay/`, `lyrics/`, `covers/`, `color/`, `util/` | Focused helpers |
| `nativebridge/NativeBridge.kt` | Every `external fun` (JNI) |

Other folders:
- `native/src/` — Rust: parsers, matching, lyrics, spectrum, colour, stats, recommendations.
- `native/tests/` — golden tests; `native/tests/golden/*.json` hold the output of the original TypeScript.
- `app/src/test/` — Kotlin unit tests and golden files.
- `tools/` — local check scripts and golden generators (their input paths need adjusting, and they need the original source).
- `docs/` — logo and wordmark images used by the README.

## 5. Build and release
`.github/workflows/build-android.yml` runs on a push to `main`, a `v*` tag, or a manual run:
resolve plugins → Rust tests → build the Rust core (arm64-v8a, armeabi-v7a, x86_64) → Kotlin unit tests → signed release APK → upload as `Blutheist-<version>`.

**Kotlin test failures do not block the APK** (`continue-on-error`). Read the test log even when the run is green.

Add `[skip ci]` to a commit message to push without building.

### Signing
1. If the secret `ANDROID_KEYSTORE_BASE64` is set, CI uses it with `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
2. Otherwise it uses `scripts/android/blutheist-sideload.jks` from the repository (alias `blutheist`; password is in the workflow).

Notes:
- Source zips do **not** contain the `.jks`, and `.gitignore` excludes `*.jks`. Never delete `scripts/android/` when pushing, or the build fails.
- **Security:** the repository is public, so this key and its password are public. Anyone can sign an APK that installs as an update over Blutheist. Moving to secrets with a private repository or a new key is the fix. A new key means users must uninstall first (export a backup before that).

### Local checks
```sh
cargo test --manifest-path native/Cargo.toml
KOTLINC=/path/to/kotlinc/bin/kotlinc sh tools/kotlin-syntax-check.sh
KOTLINC_HOME=/path/to/kotlinc sh tools/kotlin-pure-tests.sh   # kotlinc 2.1.0 + junit4
```
Without the Android SDK and Maven access, Compose code cannot be compiled locally; CI is then the only real check.

## 5a. Discord Rich Presence
Adapted from LastWave (GPL-3.0, see `NOTICE`). The app binds to the Discord app's own RPC service; no token, login or SDK.
- `presence/DiscordPresence.kt`: pure payload builder; application id, asset key, button links and timings.
- `presence/DiscordIpcTransport.kt`: finds, binds and talks to Discord. `app/src/main/java/com/discord/socialsdk/rpc/`: the binder stubs (package names must not change).
- `presence/DiscordPresenceManager.kt`: watches the player and settings. Started in `AppContainer.start()`, cleared by `PlaybackService`.
- Settings -> Account: "Connect Discord" (`discordEnabled`, on for new installs) and "Show when paused" (`discordShowPaused`, off).
- The small badge is `docs/logo.png` fetched from this repository's `main` (the asset key showed black from a phone). Keep the file public at that path.
- The interface is Discord's internal one and can change. Debug with `adb logcat -s DiscordPresence DiscordIpcTransport`.
- On a phone, still to check: card appears, song change, seek, pause, switch off, swipe away from recents.

## 5b. YouTube import and YouTube Music connect (requested 30 December 2026)

One phase per delivery. After each: update this file and `MASTER_PROMPT.md`, give the source zip and the two push commands, then wait for the owner's CI result and phone test.

### Phase 1 — paste a link (written)
- `backend/YouTubeListLink.kt`: pure parser for playlist and Mix links (test: `YouTubeListLinkTest`).
- `InnerTube.queue()`, `ytm::parse_mix_page` (Rust op 23, test `native/tests/mix_page.rs`), `MusicService.openListLink()` / `mixPage()` (first 100 songs, cached per session).
- Search bar: a list link shows a Mix/playlist card (Open, Play, Save), plus the song card when the link also names a song.
- Import dialog ("Import from Spotify or YouTube"): a YouTube link opens the list page, which has "Save to Your Library".
- Old radio and pasted-song behaviour is unchanged.
- Checked here: Rust tests (`--lib --tests`), the new Kotlin test, syntax check of the changed Kotlin files. **Not** checked: Android compile, real YouTube responses, phone.
- Phone test: Mix link and YT Music playlist link in both places; Play, Save; a plain song link; a Spotify link; a song list.

### Phase 2 — YouTube Music connect (written)
The owner chose the web-sign-in cookie method (unofficial; the account risk was explained).
- `YtMusicLoginActivity`: Google sign-in in a WebView; takes the `music.youtube.com` cookie header, then removes all WebView cookies. Google may refuse WebView sign-in; report it, do not work around it silently.
- `data/YtMusic.kt`: cookie sealed with `KeystoreSecrets` in the `ytmusic` store (refused if it cannot be encrypted); not in sync or backup; removed on disconnect and data reset. Has its own `InnerTube` with `SAPISIDHASH` (`backend/YtmAuth.kt`) and no redirects, so search and playback stay anonymous.
- `playback/YtMusicHub.kt`: status and playlists (`Liked Music` = `LM` first), cached in `ytmusic-ui-cache`.
- `ytm::parse_library_playlists` / `parse_account` (ops 24, 25). Fixtures are hand-made, **not real responses**.
- `YtMusic.playlistPage(id)` reads a list's songs through the signed-in session (ready for phase 3).
- Settings -> Account -> Connected services: "YouTube Music" under Spotify (`YtMusicIcon`), with a confirm dialog before disconnecting.
- Checked here: Rust tests, `YtmAuthTest`, stub type-check of `YtMusic`/`YtMusicHub`. **Not** checked: Android compile, real sign-in, real library responses.
- Phone test: connect (note any Google refusal), name and playlist count, restart the app, disconnect; then that search, playback and Spotify still work.

### Phase 3 — YouTube Music in the app (written)
The owner reported on 30 December 2026 that phases 1 and 2 work on the phone.
- Removed the warning dialog before "Connect YouTube Music" (owner's request). The Settings group note still says it is unofficial.
- `ViewName.YTMUSIC`: without a param `ui/library/YtMusicView.kt`; with a list id `RemotePlaylistView(account = true)` (play, queue, download, "Save to Your Library").
- Menu (card under Spotify, with playlists), Library shelf "From YouTube Music", Home shortcuts, pull to refresh.
- Search bar: a Spotify playlist link shows an "Import playlist" card. Spotify song and album links are not supported.
- Checked here: syntax only for the UI files. **Not** compiled for Android or tried on a phone.
- Possible later work, only if asked: private links (`LL`, `LM`, `WL`) and personal Mixes read through the connected account.

### Push commands (Phase 3; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Blutheist-phase3.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Phase 3: YouTube Music in the menu and library, Spotify link in search"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-phase3.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "Phase 3: YouTube Music in the menu and library, Spotify link in search" && git push origin HEAD:main; cd ~
```
The commands overlay files only: add `git rm` for any file a change deletes.

## 5c. UI bugs reported 30 December 2026 (nine screenshots)

The owner reports section 5b works on the phone. One phase per delivery, same rules as 5b (update both files, source zip, both push commands, wait for the test). Item numbers = the owner's screenshot numbers.

### Fix phase 1 — done
- (4) Spectrum: the treble tilt in `spectrum.rs` raised right-hand bars out of near-silence; it now scales with the real level. `MobileSpectrum` no longer falls back to synthetic movement: flat unless real levels exist.
- (5) Settings identity card: `clip(shape)` (posters poked out of the rounded corner) and wall alpha moved off the rotated layer (which cut the top-right).
- (6) Context menu: cover light clipped to the sheet's rounded shape.
- (9) "Isn't responding": **likely** causes fixed, not proven (no ANR trace): the Home feed's native build ran on the UI thread (`Feed.sectionsFor`), playlist/Mix parsing did too, and the YT Music cookie was decrypted by Keystore on every request. If it happens again ask for a bug report / `adb` ANR trace.
- Checked here: Rust tests (new `faint_noise_does_not_raise_the_treble`), syntax check of changed Kotlin, stub type-check of `YtMusic`. Not compiled for Android.

### Fix phase 2 — floating posters (done)
- (3, 8) `playback/AccountCovers.kt` reads the song covers of the first page of up to 12 lists per account (16 each), once a session, cached in `account-covers`. `ui/library/AccountWall.kt` gives them to the headers of Library (mixed with own songs), the Spotify page and the YouTube Music page. Collage list pictures are no longer used on those walls.
- Checked here: stub type-check of `AccountCovers`, a small run of the cover mixing; syntax of the UI files. Not compiled for Android.

### Fix phase 3 — account playlist page and library removal (done, waiting for CI and phone test)
The owner confirmed fix phases 1 and 2 (build and phone).
- (7) `ui/library/YtMusicPlaylistView.kt` replaces `RemotePlaylistView` for account lists: same header and rows (`MatchRow`) as the Spotify page. No save button.
- `playback/HiddenLists.kt` (`hidden-account-lists`): long press on a Spotify or YouTube Music list in Your Library -> "Remove from Library" (Library shelves only; menu, Home and account pages still show it). Its page then has a + / "Save to Your Library" that restores it. Cleared on disconnect.
- The Spotify account list page no longer offers "save a local copy"; pasted links and files still do.
- Checked here: syntax only. Not compiled for Android.

### Fix phase 4 — pasted list links show their songs in the search bar (done, waiting for CI and phone test)
- (1, 2) `ui/search/LinkResult.kt` is now a `LazyColumn`. YouTube Mix / playlist link: the card (Open, Play, Save), the song card if the link names one, then every song (`getPlaylistPage`, rows are `SongRow`; a tap plays the list from there). The card's hint turns into the song count once read.
- Spotify playlist link: heading, Import button, list name and count, then `MatchRow`s matched like `MatchedPlaylistView`. No Play/Save there; Import works as before.
- Checked here: syntax only. Not compiled for Android.
- Phone test: Mix link, YT Music playlist link, Spotify playlist link (and a spotify.link short one), a plain song link; scroll, tap a song, Play, Save, Import, then normal search.

### Push commands (fix phase 4; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Blutheist-fix4.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Fix 4: songs of a pasted list link in search"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-fix4.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "Fix 4: songs of a pasted list link in search" && git push origin HEAD:main; cd ~
```
## 5d. Capsule menu bar (owner's design, 30 December 2026; waiting for CI and phone test)
The owner supplied an HTML mock and asked for an exact native copy. Fix phases 3 and 4 were confirmed first.
- `ui/shell/BottomNav.kt` rewritten (Compose, no WebView): 72 dp capsule, max 420 dp, radius 22; selected pill grows 1:2 in 450 ms; colours fade 300 ms; icon stroke drawn in 750 ms with 0/120/240/320 ms delays. No labels, as in the mock. Dark and light colours taken from it.
- Tabs react on touch-down (not release). `MainActivity.preferHighRefresh()` asks for the fastest screen mode.
- Scrolling code itself was not changed; if a screen still stutters, ask which one and profile it.
- Checked here: syntax only. Not compiled for Android.

### Push commands (menu bar; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Blutheist-nav1.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "New capsule menu bar, faster tab switching"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-nav1.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "New capsule menu bar, faster tab switching" && git push origin HEAD:main; cd ~
```
## 5e. Fixes after the first phone test of 5d (waiting for CI and phone test)
- Bar icons were deformed: Compose `PathParser` cannot read packed SVG arc flags; the data is spaced now.
- Tabs switch on release again (owner: touch-down causes mistaken taps). Do not change this.
- Three-dot sheet: rises from below (260 ms), with the cover's colour already on it; scrim dims and takes all outside taps; the shell behind blurs on Android 12+. The close-on-touch-down listener was removed.
- Checked here: syntax only.

### Push commands (menu fixes; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Blutheist-nav2.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Fix menu bar icons, tap on release, three-dot sheet"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-nav2.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "Fix menu bar icons, tap on release, three-dot sheet" && git push origin HEAD:main; cd ~
```
## 5f. Mini player morph and scroll-hiding menu bar (approved by the owner, 31 December 2026)

**Reference:** `docs/design/mini-player-morph.html` (open it in a browser). The owner approved it and wants the app to look **exactly** like it, with no lag and no reduced quality. When this text and the file differ, the file wins. Its cover art and list rows are placeholders.

One phase per delivery. After each: update this section and `MASTER_PROMPT.md`, give the source zip and the PowerShell + Termux commands, then **wait** for the CI result and phone test.

| Phase | Content | State |
|---|---|---|
| 1 | Menu bar hides on scroll | written; not compiled, not phone-tested |
| 2 | One progress value drives mini player <-> full player: card grows, follows the finger | written; not compiled, not phone-tested |
| 3 | Shared elements travel (cover, title, buttons, seek line) | written; not compiled, not phone-tested |
| 4 | Eye button morph, fade timing, polish, performance pass | written; not compiled, not phone-tested |

### Phase 1 (done)
`ui/BarMath.kt` (+ `BarMathTest`), `ui/shell/HidingBar.kt`, wiring in `MobileShell.kt`.
Down the page: bar slides off with blur (Android 12+; older: slide and fade only), mini player follows it down, the page grows.
Returns 2.5 s after scrolling rests, at once when scrolled back, on a new page or the drawer. Spring: damping 1, stiffness 121.
The page is re-measured while the bar moves (about 0.4 s). If the phone test shows stutter there, profile it first.

### Phases 2+ code map
`ui/MorphMath.kt` (+ test) holds the numbers, `ui/player/PlayerMorph.kt` the state and modifiers (`miniAnchor`, `fullAnchor`, `reveal`, `CardShape`). The holder lives in `MobileShell`, provided as `LocalPlayerMorph`. The specs below describe what each phase does.

### Phase 2: container and gesture
- Old animation to remove: `PlayerSheet` rise/drop (`Rise`, `Drop`, `Held`, sheet scale/radius) and the mini player's upward pull (`MiniMath.pulled` with pull < 0). **Keep** pull-down-to-dismiss, left/right song swipe, Back, the close button.
- New holder (for example `PlayerMorph`): `Animatable` p, 0 = mini, 1 = full. `nowPlayingOpen` changes animate p (tap, Back, button). The sheet must be composed while p > 0.
- Measure the mini card's window rect (it moves with the phase 1 bar) and use it at p = 0.
- Drag up on the mini player: p = start + (-dy / distance), distance = mini card top. Drag down on the full player: the same, reversed.
- Release: flick faster than 0.4 dp/ms decides by direction (ignore velocity if the finger rested 80 ms); else from mini open when p > 0.2, from full stay open when p >= 0.8. Spring: damping 1, stiffness 169, starting with the finger's velocity.
- Card: clip rect lerps from mini rect to full screen. Radius = lerp(16, 30, s(5p)) * (1 - s((p - .8) / .2)), where s(x) = smoothstep of x clamped to 0..1.
- Sheet gradient over the mini colour, opacity s(2.2p), its top moves with the card top.
- Menu bar: translate down 110 dp * p, opacity 1 - s(3.5p). Shell behind: scale 1 - .04p, alpha 1 - .7p.
- In this phase the full player content may simply fade with s((p - .78) / .22).

### Phase 3: shared elements (written)
`Modifier.shared` / `sharedText` in `PlayerMorph.kt`: the full-player element is the only copy and travels from the mini one's centre (`miniAnchor` keys in `MiniPlayer.kt`). Cover in `PlayerScreen.Cover`, seek line drawn at the in-between place in `EyeTransport.SeekBar`. The times travel too, as in the reference.
- Previous / next keep the app's own transport glyphs (scaled to 0.75 at p = 0), so their shape changes at the hand-off from the card.
- At p = 0 the right time reads the total (the card shows time remaining).
- Checked here: syntax check of all Kotlin, `MorphMathTest`. **Not** checked: Android compile, phone.
- Phone test: tap open, slow drag up and down, flick, Back; long title, paused cover, liked and unliked song, light theme.

The specification:
Draw one element only; hide the mini copy while p > 0. Move with `graphicsLayer` translation/scale from measured mini and full anchors.
- Cover: size lerps with p^2.2, position with p, corner 10 -> 22 dp. Keep the paused scale 0.9 of the full player.
- Title and artist: y with p; x goes left -> 30 dp with s((p - .25) / .35), then to centre with s((p - .45) / .55). Scale the text, do not change `sp` per frame.
- Previous, next, more: straight line with p. Heart: fades out 1 - s(12p), back with s((p - .8) / .2) at its full-player place.
- Cover's three-dot button: stays on the cover's corner, opacity s((p - .8) / .2).
- Seek line: lerps to the full seek bar; knob opacity s((p - .4) / .45).

### Phase 4: polish (written)
- `PlayButton`: one shape from the round button to the eye (`MorphMath.circle` blended with `EyeBrand.BODY`); play and pause glyphs blend too and turn from dark to light. Paths are reused.
- Header fades in at s((p - .93) / .07) without rising. The sheet's brushes are cached (`drawWithCache`).
- Reduced motion: release and taps jump (`PlayerMorph.still`); a drag still follows the finger.
- Checked here: syntax check, `MorphMathTest`. **Not** checked: Android compile, phone, light theme and short screens on a device.
- Phone test: slow drag while playing and while paused (watch the button), light theme, reduced motion, stutter.

The specification:
- One play button, never two cross-faded: a circle that morphs into the eye (`EyeBrand.BODY`, 12 cubic segments against a 12-segment circle) with progress s((p - .15) / .7); almond scales 0 -> 1; the play/pause glyph turns black -> white at (k - .42) / .16. See `morph()` in the reference. Handle the pause glyph the same way.
- Header opacity s((p - .93) / .07). Spectrum, shuffle, repeat, add-to-playlist, chips, extras: s((p - .78) / .22), moving up 14 dp.
- Light theme, reduced motion (jump, no animation), tall/short screens.

### Performance rules (all phases)
Read p only inside `layout`, `graphicsLayer` or draw lambdas, never in composition. No allocation-heavy work per frame (reuse `Path`). No JNI per frame. Pure math goes in a tested object. No overlapping or doubled elements at any p: check 0, .1 ... 1.

### Push commands (morph phase 4; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Blutheist-morph5.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Mini player morph, phases 1-4"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-morph5.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "Mini player morph, phases 1-4" && git push origin HEAD:main; cd ~
```

## 5g. Rebrand to Meuesta (requested 1 January 2027) - all phases written
Owner's assets are in `docs/brand/`. One phase per delivery: update this file and MASTER_PROMPT.md, send zip and both commands.
- Phase 1 (done, not yet built): launcher icons, in-app wordmark PNG, docs images, README, app label, APK name.
- Phase 2 (done, not yet built): every user-visible "Blutheist" string -> "Meuesta" (and affected tests); redraw in-app logo `ui/components/EyeLogo.kt` from the new mark.
- The player's eye play button (`EyeTransport.kt`, uses `EyeBrand`) keeps the old shape for now (owner, 1 January 2027). The owner will send a new design preview later.
- Phase 3 (done, not yet built): replaced intro (`ui/intro/IntroScreen.kt`, letters/spark PNGs) with `docs/brand/logo-intro.html`. Logo only, NO wordmark; same on-screen logo size as the current intro; check the onboarding hand-off that targets logo/wordmark.
- Phase 4 (done, not yet built): owner feedback - intro sound removed completely, top bar logo no longer clipped, wordmark and launcher foreground are vectors, docs images 4K.
- Phase 5 (done, not yet built): top bar mark 28 dp, wordmark letters 19 dp, baseline-aligned (owner found it too big).
- Phase 6 (written, not compiled): titles, Gradle project name, NOTICE, publisher spelling "Blutheist" in README, wordmark drawable renamed to `meuesta_wordmark`, removed unused `blutheist_letters.png`, `blutheist_spark.png` and `tools/gen_icons.mjs`.
App name: Meuesta. Company and publisher: Blutheist (owner, 1 January 2027).
Keep unchanged: applicationId, Kotlin package, internal class names, `blutheist://` schemes, `Music/Blutheist` folder (existing downloads live there).

### Push commands (rebrand phase 1; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Meuesta-p1.zip"; $d="$env:TEMP\mu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Rebrand phase 1: Meuesta icon, wordmark, README"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux:
```sh
z=~/storage/downloads/Meuesta-p1.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "Rebrand phase 1: Meuesta icon, wordmark, README" && git push origin HEAD:main; cd ~
```

### Push commands (rebrand phase 5; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Meuesta-p5.zip"; $d="$env:TEMP\mu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Rebrand phase 5: smaller aligned top bar logo"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux:
```sh
z=~/storage/downloads/Meuesta-p5.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png && git add -A && git commit -m "Rebrand phase 5: smaller aligned top bar logo" && git push origin HEAD:main; cd ~
```

### Push commands (rebrand phase 6 with tour phase 2; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Meuesta-final.zip"; $d="$env:TEMP\mu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png","$d\app\src\main\res\drawable-nodpi\blutheist_letters.png","$d\app\src\main\res\drawable-nodpi\blutheist_spark.png","$d\app\src\main\res\drawable\blutheist_wordmark.xml","$d\tools\gen_icons.mjs" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Meuesta: feature tour controls and rebrand cleanup"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux:
```sh
z=~/storage/downloads/Meuesta-final.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png app/src/main/res/drawable-nodpi/blutheist_letters.png app/src/main/res/drawable-nodpi/blutheist_spark.png app/src/main/res/drawable/blutheist_wordmark.xml tools/gen_icons.mjs && git add -A && git commit -m "Meuesta: feature tour controls and rebrand cleanup" && git push origin HEAD:main; cd ~
```

## 5h. Feature tour after sign-in (requested 1 January 2027) - CURRENT WORK
Owner's HTML preview; reference CSS in `docs/design/onboarding-preview.css`. One phase per delivery.
- `ui/onboarding/TourScreen.kt`: all sizes are preview units (290 x 600) scaled with a local `Density`.
- `MainActivity`: pref `AppContainer.KEY_TOUR` is set while the sign-in screen is up and cleared when the tour ends, so existing installs never see it. To see it again, clear the app data.
- Posters: `res/drawable-nodpi/tour_(dark|light)_(1..3).webp`, 1440 x 3008 from the 1838 x 3840 images in the owner's preview (blurred bottom).
- 1 January 2027: the owner found the Next button too big. It is now a flat capsule in real dp (112 / 148 x 46), in the colours of the menu bar's selected tab, with the sliding arrow circle (38 dp). The owner wants the preview's layout but flat: no shadows, edge or gradients; do not add them back.
- 1 January 2027: tour phase 2 runs on the owner's phone. He reported the text was hard to read: the preview's blur and fade are baked into its images. The six `tour_*.webp` files now come from the images embedded in the owner's preview HTML (not from the clean 4K posters). Do not replace them with unblurred art. Waiting for the phone test.
- Phase 1 (written, not compiled): posters, `TourScreen.kt` pager and texts, wired after the sign-in screen. Temporary text-only Next button.
- Phase 2 (written 1 January 2027, not compiled for Android, not phone-tested): dots, Skip (jumps to the last page), Next capsule with sliding arrow circle, "Let's Listen" widening, text rise-in, circular exit. Sizes and timing from `docs/design/onboarding-preview.css`.
  - Exit: the preview grows a solid "You're all set" layer; in the app the same circle is a hole that shows `MobileShell` underneath (`MainActivity`, `TourScreen(onExit, onDone)`). Reduced motion skips it.
  - Circle radius: `ui/TourMath.kt` (+ `TourMathTest`).
  - Checked here: Kotlin syntax check, 48 pure test classes. Compose code was **not** type-checked.
  - Phone test (clear app data first): both themes; swipe, dots, Skip, Next, Back; arrow slide and "Let's Listen"; exit circle (stutter when the app appears under it?); gesture and 3-button navigation.
- Owner decision (1 January 2027): keep the Rooms sentence on slide 3; Rooms will be added later.
- Next: wait for the CI result and phone test.

### Push commands (tour phase 2; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Meuesta-tour2.zip"; $d="$env:TEMP\mu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; git -C $d add -A; git -C $d commit -m "Feature tour phase 2: controls and circle exit"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux:
```sh
z=~/storage/downloads/Meuesta-tour2.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && git add -A && git commit -m "Feature tour phase 2: controls and circle exit" && git push origin HEAD:main; cd ~
```

### Push commands (tour button and blur fix, includes rebrand phase 6; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Meuesta-button.zip"; $d="$env:TEMP\mu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; Remove-Item "$d\app\src\main\res\raw\intro_sound.*","$d\app\src\main\res\drawable-nodpi\blutheist_wordmark.png","$d\app\src\main\res\mipmap-*\ic_launcher_foreground.png","$d\app\src\main\res\drawable-nodpi\blutheist_letters.png","$d\app\src\main\res\drawable-nodpi\blutheist_spark.png","$d\app\src\main\res\drawable\blutheist_wordmark.xml","$d\tools\gen_icons.mjs" -ErrorAction SilentlyContinue; git -C $d add -A; git -C $d commit -m "Tour: flat Next button with arrow circle"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux:
```sh
z=~/storage/downloads/Meuesta-button.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && rm -f app/src/main/res/raw/intro_sound.* app/src/main/res/drawable-nodpi/blutheist_wordmark.png app/src/main/res/mipmap-*/ic_launcher_foreground.png app/src/main/res/drawable-nodpi/blutheist_letters.png app/src/main/res/drawable-nodpi/blutheist_spark.png app/src/main/res/drawable/blutheist_wordmark.xml tools/gen_icons.mjs && git add -A && git commit -m "Tour: flat Next button with arrow circle" && git push origin HEAD:main; cd ~
```

## 6. Fixed decisions
- `ACCOUNTS_ENABLED = false` and `UPDATES_ENABLED = false`, as in the original. Accounts and room modals are unreachable and were not ported; Room shows "Coming soon".
- `allowBackup = false`. No `RECORD_AUDIO`, `MANAGE_EXTERNAL_STORAGE`, battery-optimisation request or cleartext traffic.
- YouTube cookies (including the YouTube Music session) and the Spotify `sp_dc` value never go into sync or backup.
- Supabase URL and key come from environment variables, never from the repository.
- The README does not name streaming sources or APIs (owner's choice).
- The live spectrum is computed from the player's own audio.

## 7. Known limitations
- **No NewPipeExtractor fallback** (optional, never added). Stream clients that return ciphered URLs are skipped, so playback relies on the clients that return direct URLs.
- The PoToken is not appended to stream URLs (`&pot=`).
- Streaming depends on unofficial interfaces that can change without notice. If playback or search breaks, start at `backend/InnerTube.kt`, `StreamResolver.kt`, `PlayerClients.kt` and `PoToken.kt`.
- Not every screen has a written record of on-device verification. Treat an area as unverified until tested on a phone.

## 8. Rules for changes
1. Change only what was asked. Do not remove or alter features, UI or animations without asking.
2. Read this file and the relevant code first; reuse existing functions.
3. Keep colours, sizes and timing consistent; check light theme and reduced motion.
4. Heavy pure logic goes in Rust, but never a JNI call per frame.
5. No new build errors or warnings, no committed secrets, no unneeded permissions.
6. When a public signature changes, update every caller and test.
7. Say plainly what was not compiled or tested.
8. Update this file after each change.

The older step-by-step log (in Bangla) remains in the Git history of this file.
