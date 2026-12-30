# HANDOFF — Blutheist (native Android)

This file is the source of truth for the project. A person or an AI should be able to continue from it without any earlier chat.

## 1. Status
- **Version 2.0.0** (`versionCode 100`). The owner declared the project **complete** on 28 December 2026. No step is pending.
- New work starts only when the owner asks for it.
- **30 December 2026:** YouTube link import and YouTube Music connect requested (section 5b). **All 3 phases work on the phone. Now: UI bug fixes, section 5c (all 4 fix phases confirmed on the phone; new capsule menu bar, section 5d, awaits the test).**
- **29 December 2026:** Discord Rich Presence added at the owner's request (section 5a). Not yet compiled by CI or tried on a phone.
- Repository: `nilkons-dev/Bluteist_mp_ad` (public). `main` is the native app. `native` holds an older porting snapshot; `old-app-backup` holds the original Electron/React app.

## 2. What the app is
Blutheist is a music player for Android 8.0+: streaming search and playback, synced lyrics, offline downloads, local folders, a 10-band equalizer, live spectrum, crossfade, playlists, Spotify/CSV/text playlist import, listening replay ("Encore"), dark and light themes, backup and restore.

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
$z="$HOME\Downloads\Blutheist-phase3.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; git -C $d add -A; git -C $d commit -m "Phase 3: YouTube Music in the menu and library, Spotify link in search"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-phase3.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && git add -A && git commit -m "Phase 3: YouTube Music in the menu and library, Spotify link in search" && git push origin HEAD:main; cd ~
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
$z="$HOME\Downloads\Blutheist-fix4.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; git -C $d add -A; git -C $d commit -m "Fix 4: songs of a pasted list link in search"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-fix4.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && git add -A && git commit -m "Fix 4: songs of a pasted list link in search" && git push origin HEAD:main; cd ~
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
$z="$HOME\Downloads\Blutheist-nav1.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; git -C $d add -A; git -C $d commit -m "New capsule menu bar, faster tab switching"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-nav1.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && git add -A && git commit -m "New capsule menu bar, faster tab switching" && git push origin HEAD:main; cd ~
```
## 5e. Fixes after the first phone test of 5d (waiting for CI and phone test)
- Bar icons were deformed: Compose `PathParser` cannot read packed SVG arc flags; the data is spaced now.
- Tabs switch on release again (owner: touch-down causes mistaken taps). Do not change this.
- Three-dot sheet: rises from below (260 ms), with the cover's colour already on it; scrim dims and takes all outside taps; the shell behind blurs on Android 12+. The close-on-touch-down listener was removed.
- Checked here: syntax only.

### Push commands (menu fixes; zip in Downloads)
PowerShell:
```powershell
$z="$HOME\Downloads\Blutheist-nav2.zip"; $d="$env:TEMP\blu-$(Get-Random)"; if (Test-Path $z) { git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git $d; if ($LASTEXITCODE -eq 0) { Expand-Archive $z -DestinationPath $d -Force; git -C $d add -A; git -C $d commit -m "Fix menu bar icons, tap on release, three-dot sheet"; git -C $d push origin HEAD:main } } else { Write-Host "Zip not found: $z" }
```
Termux (once: `pkg install git unzip && termux-setup-storage`):
```sh
z=~/storage/downloads/Blutheist-nav2.zip; d=$(mktemp -d) && test -f "$z" && git clone --depth 1 https://github.com/nilkons-dev/Bluteist_mp_ad.git "$d/r" && unzip -oq "$z" -d "$d/r" && cd "$d/r" && git add -A && git commit -m "Fix menu bar icons, tap on release, three-dot sheet" && git push origin HEAD:main; cd ~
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
