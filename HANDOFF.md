# HANDOFF — Blutheist native Android rewrite

## ✅ প্রজেক্ট সম্পন্ন (২৮ ডিসেম্বর ২০২৬)

**ব্যবহারকারী জানিয়েছেন: সমস্ত কাজ শেষ। কোনো ধাপ বাকি নেই।**

- ভার্সন 2.0.0; `main`-এ push, `v*` tag বা হাতে চালালে সাইন করা release APK `Blutheist-<version>` তৈরি হয়।
- সাইনিং কী `scripts/android/blutheist-sideload.jks` (নিজের secret না দিলে `main`-এ রাখতে হবে)।
- README পেশাদার ইংরেজি রূপে নতুন করে লেখা (লোগো ও ওয়ার্ডমার্ক `docs/`-এ)। README-তে স্ট্রিমিং সোর্স/API-র নাম লেখা হবে না (ব্যবহারকারীর সিদ্ধান্ত)।
- accounts বন্ধ (`ACCOUNTS_ENABLED=false`) থাকায় Room/Account অংশ পোর্ট হয়নি।
- নিচের সব "বাকি", চেকলিস্ট ও "পরবর্তী প্রম্পট" পুরনো ইতিহাস; সেগুলো থেকে নতুন কাজ শুরু করা যাবে না। নতুন কাজ কেবল ব্যবহারকারী চাইলে।

---

**ফাইনাল (৬-৩):** Debug অংশ মোছা; CI `main`-এ push হলে শুধু সাইন করা release APK `Blutheist-<version>` বানায়; সাইনিং কী `scripts/android/blutheist-sideload.jks` (main-এ রাখতেই হবে)। নিচের পুরনো `native` branch-এর push কমান্ড আর প্রযোজ্য নয়।


_এই ফাইল পড়লেই অন্য কেউ (মানুষ বা AI) আগের চ্যাট ছাড়াই কাজ চালাতে পারবে। প্রতিটি ধাপ শেষে আপডেট করা হয়।_

## প্রজেক্ট
- **অ্যাপ:** Blutheist — মিউজিক অ্যাপ (YouTube Music স্ট্রিম, লিরিক্স, লোকাল লাইব্রেরি, EQ/স্পেকট্রাম, সিঙ্ক)। মূল সোর্স `Blutheist-Android-v17.zip` = Electron + React + TypeScript, Capacitor দিয়ে WebView APK + ফোনে Node.js।
- **লক্ষ্য:** একই অ্যাপ নেটিভ Android (Kotlin + Jetpack Compose + Rust/JNI)। `applicationId com.blutheist.music` (পুরনো APK-র আপডেট হবে)।
- **মূল সোর্স:** ব্যবহারকারীর আপলোড করা zip। এই সেশনে `…/scratchpad/app/` এ খোলা ছিল। **পরের সেশনে না থাকলে ব্যবহারকারীকে zip আবার চাইতে হবে** (golden টেস্ট নতুন করে বানাতে লাগবে; আগে বানানো golden JSON `native/tests/golden/` এ আছে, সেগুলো আবার না বানালেও চলে)।
- **ভাষা/স্ট্যাক:** Kotlin 2.1, Compose BOM 2024.12.01, AGP 8.7.3 (Gradle ≥ 8.9, CI-তে 8.11.1), Media3 1.5.0, Room, DataStore, Coil, OkHttp 4.12, kotlinx.serialization, Jsoup 1.18.3। minSdk 26, target/compile 35। ভার্সন: `gradle/libs.versions.toml`।
- **Rust crate:** `native/` (`blutheist_native`, cdylib+rlib; jni 0.21, regex, fancy-regex, unicode-normalization, serde_json `preserve_order`)। CI-তে cargo-ndk।
- **ফাইল-মানচিত্র:**
  - `app/src/main/kotlin/com/blutheist/music/`
    - `audio/` — AudioEngine, DeckPlayer (SimpleBasePlayer), PlaybackService, SpectrumTap, EqMath, Transport
    - `backend/` — InnerTube (OkHttp), YtmParser, Market, LyricsParser/Providers/Sources/Engine/Net, TitleMatch, TrackMatch, Track, StreamPick, YtVideo, PlayerClients, JsText, LocalPaths, AudioTypes, HanFold
    - `nativebridge/NativeBridge.kt` — সব `external fun` (JNI)
    - `ui/theme/` (Tokens, Motion); `MainActivity` এখনও **placeholder**
  - `native/src/` — spectrum, lyrics, ttml, providers, han_fold, names, artwork, ytm, matching, jsutil, lib.rs (JNI এন্ট্রি: `ytmParse`, `lyricsOp`, `providerOp`, `titleOp`, `matchOp`, …)
  - `native/tests/` — golden টেস্ট; `native/tests/golden/*.json` = মূল TypeScript চালিয়ে পাওয়া ফল
  - `app/src/test/kotlin/…` — Kotlin ইউনিট টেস্ট (**কখনও চালানো হয়নি**)
  - `.github/workflows/build-android.yml` — CI (Rust build → Kotlin test → APK)। সাইনিং কী শুধু CI secret: `ANDROID_KEYSTORE_PATH/PASSWORD`, `ANDROID_KEY_ALIAS/PASSWORD`
  - `tools/golden-generators/` — golden JSON বানানোর Node স্ক্রিপ্ট (মূল TS esbuild দিয়ে বান্ডেল করে চালায়; পথ বদলাতে হবে)
- **চালানোর নিয়ম:**
  - Rust: `cd native && cargo test --release` (সব পাস হওয়ার কথা)।
  - Kotlin/APK: এই পরিবেশে Android SDK নেই, Maven/Google ব্লক → **Kotlin কম্পাইল করা যায় না**। ব্যবহারকারী GitHub Actions-এ বিল্ড করে লগ পাঠাবেন। (তবে kotlinc দিয়ে সিনট্যাক্স-চেক ও বিশুদ্ধ ফাইলের টেস্ট সম্ভব: `tools/kotlin-syntax-check.sh`।)
  - `gradlew` wrapper এখনও নেই। launcher icon আছে (step5-0b; মূল SVG থেকে `tools/gen_icons.mjs`)।

## বর্তমান অনুরোধ (ব্যবহারকারীর ভাষায়, বাংলা)
- "এই পুরো সোর্সকে একটি নেটিভ অ্যান্ড্রয়েড অ্যাপের সোর্সে রূপান্তর করো। ফিচার, UI এলিমেন্ট, অ্যানিমেশন — কিছুই বদলাবে না, সব হুবহু একই থাকবে।"
- "১–৫ পয়েন্টের সব পারফরম্যান্স/স্মুথনেস সমস্যা এবং সব নিরাপত্তা/পারমিশন সমস্যা ঠিক করো, আচরণ না বদলে। আরও অপটিমাইজ ও উন্নত করো। রাস্ট ভালো হলে রাস্ট ব্যবহার করো। একজন প্রফেশনাল ডেভেলপারের মতো ধাপে ধাপে কাজ করো, প্রতি ধাপ শেষে জানাও কী শেষ হলো ও পরে কী। অ্যাপ বাগ/এরর-মুক্ত হবে; প্রতিটি ফিচার এখনকার মতোই বা আরও ভালো চলবে।"
- "সব ধাপ শেষে আমি GitHub দিয়ে APK বিল্ড করে টেস্ট করব; আপাতত কোনো টেস্ট করছি না।" ব্যবহারকারী বারবার "Continue,, সাবধানে ও প্রফেশনাল ভাবে কাজ করো স্টেপ বাই স্টেপ" বলেন। বাংলায় লেখেন, কম টোকেন চান; চ্যাটে ব্যাখ্যা ছোট রাখতে বলেছেন।
- অনুমোদিত সিদ্ধান্ত: আর্কিটেকচার = Kotlin+Compose, ভারী অংশে Rust; যাচাই = স্টেজ ধরে লিখি, ব্যবহারকারী GitHub-এ বিল্ড করে লগ দেবেন; YouTube Music = নিজস্ব InnerTube ক্লায়েন্ট (OkHttp) + Rust পার্সার, স্ট্রিম URL এর জন্য নিজস্ব player-ক্লায়েন্ট (+ পরে NewPipeExtractor ফলব্যাক), সবচেয়ে দ্রুত/স্মুথ পথ।

## শেষ হয়েছে (ফাইলসহ)
- **১–২ (ভিত্তি, অডিও):** Gradle/CI/Manifest (পারমিশন কমানো: `MANAGE_EXTERNAL_STORAGE`, `RECORD_AUDIO`, ব্যাটারি-অপ্টিমাইজেশন, cleartext বাদ; `allowBackup=false`), থিম, AudioEngine/EQ, স্পেকট্রাম নিজের PCM থেকে (Rust FFT, `RECORD_AUDIO` ছাড়া), DeckPlayer + PlaybackService (মিডিয়া সেশন)।
- **৩a–৩c (YTM):** `InnerTube.kt` (সার্চ/ব্রাউজ/নেক্সট/রেডিও, কাঁচা JSON ফেরত) + `ytm.rs` (সব পার্সার) + `YtmParser.kt`; `Market.kt`। golden: আসল ফিক্সচার ও কৃত্রিম পেজ মূলের সাথে হুবহু।
- **৩d (লিরিক্স):** Rust `lyrics.rs/ttml.rs/providers.rs/names.rs`; Kotlin `LyricsParser/Providers/Sources/Engine/Net`। প্রোভাইডার: LRCLIB, KuGou, LyricsPlus, PaxSenix, BetterLyrics, lrc.red, BiniLyrics, Portato, Unison, YouTube ক্যাপশন/YTM, Musixmatch, Genius (Jsoup)। `LyricsEngine.fetchLyrics` + `takeInPriorityOrder` (১২ সেকেন্ড সিলিং, Genius লেজি)। golden + `PriorityOrderTest`।
- **৩e-১ (ম্যাচিং):** `native/src/matching.rs` (track-match + radio-filter; ~১৭,০০০ golden কেস পাস), `TrackMatch.kt`, `Track.kt`, `StreamPick.kt` (+`StreamPickTest`), `YtVideo.kt` (+`YtVideoTest`)।
- **৩e-২ (স্ট্রিম রিজলভ, লেখা শেষ, আনকম্পাইল্ড):**
  - `backend/PlayerClients.kt` — `StreamClient` enum (VISIONOS/IOS/ANDROID_VR/WEB/YTMUSIC/ANDROID/TV: context, headers, body; youtubei.js 18.0.0-র হুবহু মান), `PlayerResponse.parse` → `PlayerInfo(video, renditions)` (শুধু সরাসরি-URL audio-only; xtags protobuf ডিকোড → isDrc/isOriginal)।
  - `backend/StreamResolver.kt` — `StreamResolver` (ক্যাশ ≤৫০০ + TTL, in-flight শেয়ার, ৩-ক্লায়েন্ট রেস, বাকিগুলো সিরিয়াল, দুই রাউন্ড + `resetSession`, Piped, `warmStreams`, `retryStream`, refresh=একই ফাইল pin), `OkHttpPlayerApi`, `UrlProbe`, `PipedFallback`। `InnerTube.resetSession()` যোগ।
  - `backend/RangedFetcher.kt` — `RangedFetcher` (৩ বার, ৪০৩→re-resolve), `ChunkWindow` (১MiB×৪ সামনে, প্রথম ২৫৬KiB)।
  - `audio/YtStreamDataSource.kt` — Media3 `BaseDataSource`, URI `blutheist-yt://yt/<id>?kbps=&retry=` (`uriFor()`), চাঙ্কড + একক-স্ট্রিম ফলব্যাক, rendition-identity চেক। **এখনও কোথাও প্লেয়ারে জুড়ে দেওয়া হয়নি** (স্টেজ ৪: `ResolvingDataSource`/`ProgressiveMediaSource` + `StreamResolver` সিংগেলটন, scope = `CoroutineScope(SupervisorJob()+Dispatchers.IO)`)।
  - টেস্ট (লেখা, **চালানো হয়নি**): `PlayerResponseTest`, `StreamResolverTest`, `RangedFetcherTest`।

- **৩e-৩ (ডাউনলোড + m4a ট্যাগ, লেখা শেষ):**
  - Rust `native/src/m4a.rs` = `electron/m4a-tags.ts`-এর ১:১ পোর্ট; JNI `m4aTag`, `upgradeThumb` (`lib.rs`) + `NativeBridge.kt`-এ `external fun`। golden `m4a.json` (৭৬০ কেস: ৫৬১ হুবহু আউটপুট + ১৯৯ হুবহু প্রত্যাখ্যান) **পাস**; পুরো `cargo test --release` পাস।
  - Kotlin `backend/Downloads.kt` (`DownloadManager`: কিউ, সর্বোচ্চ ২, `.blutheist-<id>.part`, স্টল ২০s, ৪ চেষ্টা + একই rendition হলে resume, বাতিল, `reset()`, `abandon()`, `events: SharedFlow<DownloadEvent>`, `sanitizeFilename`, `staleDownloadIds`), `backend/AndroidDownloadStorage.kt` (অ্যাপ-নিজস্ব Music/Blutheist; exportCompat = MediaStore API 29+)।
  - টেস্ট (লেখা, **চালানো হয়নি**): `DownloadsTest` (sanitize কেসের প্রত্যাশিত মান মূল TS চালিয়ে নেওয়া)।
- **৩e-৪a (লোকাল লাইব্রেরি — বিশুদ্ধ যুক্তি + ফোল্ডার/স্টোর):**
  - Rust `native/src/local.rs` (`hash_path` sha1, `title_from_file`, `is_non_music`, POSIX path resolve/relative/join, `normalize_folder_path`, `seed`) + JNI `localOp` (ops 0 seed, 1 normalize, 2 trackBase, 3 nonMusic)। golden `native/tests/golden/local.json` (মূল `seedLibraryFromIndex`/`addLibraryFolders` চালিয়ে; ১২০ ব্যাচ, ১২৬২ ট্র্যাক হুবহু + ১৪ পাথ-নর্মালাইজ) `golden_local.rs` **পাস**; পুরো `cargo test --release` পাস। জেনারেটর: `tools/golden-generators/gen_local.mjs`।
  - Kotlin `backend/LocalLibrary.kt`: `LocalTrack`/`LocalFolderEntry`/`LocalLibraryData` (মূল স্টোরের ফিল্ড-নাম), `LocalLibrary` (সিরিয়ালাইজড mutate: addFolders + music-subfolder expand, renameFolder, removeFolder, folderStatuses, setFolders, seedFromIndex, trackById, artTargets, attachArt, legacy string-folder পড়া), ইন্টারফেস `LibraryPersistence`/`FolderFs`/`LocalLogic`। টেস্ট `LocalLibraryTest` (লেখা, **চালানো হয়নি**)।
- **৩e-৪b (স্ক্যান + Android রিডার, লেখা শেষ, আনকম্পাইল্ড):**
  - `LocalLibrary.scan(filterNonMusic, onProgress)` = মূল `scanLibraryNow`-এর পোর্ট: এক সময়ে একটি স্ক্যান (একই সেটিং join, ভিন্ন হলে অপেক্ষা), walk (গভীরতা ৮, `.`-ফাইল বাদ, লোয়ারকেসে ডেডুপ), খালি হলে ২ বার পুনরায়, unchanged (mtime + `codec != null`) carry-forward, WMA/AIFF/ALAC বাদ + গণনা, <৩০s বাদ, নন-মিউজিক ফিল্টার, ৩ ওয়ার্কার, আংশিক সেভ (২.৫s/৬s; শেষ সেভের আগে join), `failedDirs` ও `listingFailed` এ পুরনো গান রাখা, `withLiveArt`। ইন্টারফেস `TagReader`/`FileTags`/`FileStat`।
  - `backend/AndroidLocalMedia.kt`: `AndroidFolderFs` (java.io), `AndroidTagReader` (MediaMetadataRetriever + MediaExtractor কোডেক), `MediaStoreIndex` (`audioFiles()`, `audioFolders()`, `hasPermission()`)। Manifest-এ `READ_MEDIA_AUDIO`/`READ_EXTERNAL_STORAGE(≤32)` আগে থেকেই আছে।
  - টেস্ট `LocalScanTest` (fake Fs/Tags; লেখা, **চালানো হয়নি**)। Rust অপরিবর্তিত, `cargo test --release` পাস।
  - **বাকি/বিচ্যুতি:** `gainDb` (ReplayGain) ও এমবেডেড কভার এখনও পড়া হয় না (`AndroidTagReader` দেয় না), `art` = null; "opened files" নেই → ধাপ ৩e-৪c।
- **৩e-৪c (ReplayGain + কভার + opened files; লেখা শেষ):**
  - Rust `native/src/local_gain.rs` (ID3v2.3/2.4 TXXX, APEv2 ফুটার, FLAC/Ogg Vorbis/Opus কমেন্ট, MP4 `----` iTunes; প্রায়োরিটি মূল `music-metadata`-র মতো) + JNI `gainFromFile` + `NativeBridge.gainFromFile`। golden `native/tests/golden/gain.json` + ফিক্সচার `native/tests/fixtures/gain/` (১৬৮ ফাইল: ffmpeg + হাতে বানানো, মূল `music-metadata@11.15.0`-এ চালিয়ে) `golden_gain.rs` **পাস, ১৬৮টি হুবহু**। জেনারেটর: `tools/golden-generators/gen_gain.mjs`, `mk_gain_fixtures.py`।
  - **জানা বিচ্যুতি:** ID3v2.2 (TXX) থেকে মূল কিছু দেয় না → Rust-ও দেয় না (মেলানো); ID3v2.4 *extended header* ওয়ালা ফাইলে মূল (সম্ভবত বাগে) কিছু দেয় না, Rust ঠিকভাবে পড়ে — এই ফিক্সচার golden থেকে বাদ। ফাইল নষ্ট হলে মূল exception দিত → Rust None (একই ফল)। ফাইল-এক্সটেনশনের বদলে ম্যাজিক বাইটে ফরম্যাট ধরা হয়।
  - `AndroidTagReader` এখন `gainDb` দেয়। `LocalLibrary`: `freshArt` (কভার ফাইল ফাইলের চেয়ে নতুন হলে `art` রাখা), `openFiles`/`openedFiles`/`forgetOpenedFile`/`localStreamPath`, `trackById` opened-ও দেখে। `backend/AndroidLocalArt.kt` (embedded → MediaStore thumbnail → `cover/folder/...` ফাইল, ৩২০px JPEG, অ্যালবাম-ক্যাশ, `freshArt`, `readArtFile` নাম-ভ্যালিডেশন)। টেস্ট `LocalOpenedFilesTest` (লেখা, **চালানো হয়নি**)। Kotlin আনকম্পাইল্ড।
- **৩e-৫a (MusicService; লেখা শেষ):**
  - Rust `ytm.rs::parse_home_page` (হোম ফিড, raw JSON; `musicCarouselShelfRenderer`/`musicImmersiveCarouselShelfRenderer`, শেল্ফে ≥৩ আইটেম, সর্বোচ্চ ২৪) + `ytmParse` op 19 (হোম), 20 (পডকাস্ট এপিসোড continuation), 21 (প্লেলিস্ট shelf continuation token); `YtmParser.homePage/podcastEpisodes/playlistShelfContinuation`। টেস্ট `native/tests/home_page.rs` (৩টি পাস)। **ঘোষণা:** মূল youtubei.js নোড-ওয়াক থেকে raw-JSON-এ বদলানো হয়েছে, youtubei.js-এর সাথে golden নেই (হাতে বানানো ফিক্সচার)।
  - `backend/MusicService.kt`: searchPage/searchMore/searchAll/getSuggestions, getArtistPage, getPodcast(s), getAlbum, getPlaylistPage/getPlaylist, getHome (≤৪ পেজ, প্রথম ৮ shelf), getCharts (+"New releases"), getMoods/getMoodPage/getMoodCovers (discovery সেশন: `discoveryGlobal && country in {BD}`), resolveQueueCredits (FIFO ৬০০), getRadio, enrichDurations (≤৬০, ৪ ওয়ার্কার, ক্যাশ ২০০০), resolveVideo (VISIONOS→IOS→WEB→ANDROID, ক্যাশ ২০০), localGainDb। ফলাফল মূল IPC-র JSON শেপে।
  - টেস্ট `MusicServiceTest` (শুধু Rust-পার্সার-বিহীন পথ; **চালানো হয়নি**)। `cargo test --release` সব পাস। Kotlin আনকম্পাইল্ড।
- **৩e-৫b (লিরিক্স র‍্যাপার; লেখা শেষ):** Rust `local_gain.rs`-এ `lyrics_candidates(_file)` (ID3 USLT v2.3/2.4, Vorbis/Opus `LYRICS`, MP4 `©lyr`, APE `Lyrics`; LRC rebuild মূল `readEmbeddedLyrics`-এর মতো) + JNI `lyricsTagsFromFile`; golden `tests/golden/lyrics.json` (৩০ ফাইল, music-metadata থেকে) `golden_lyrics.rs` **হুবহু পাস**, `golden_gain` আবার পাস। ID3 SYLT মূলেও বাদ পড়ে (text নেই) তাই বাদ। `MusicService`: `getLyrics` (ক্যাশ ৪০০, miss/line-synced ১০ মিনিট পর retry, লোকাল ফাইলের নিজস্ব ট্যাগ আগে, placeholder আর্টিস্টে queue credits), `ytMusicPlain`, `youTubeTranscript` (Kotlin JSON-walk; **কোনো golden নেই, আনকম্পাইল্ড/অপরীক্ষিত**; transcript music.youtube.com এ যায়, মূল youtube.com সেশনে যেত — ব্যর্থ হলে null)। টেস্ট `MusicServiceTest`-এ ক্যাশ টেস্ট।
- **স্টেজ ৪a (ডেটা স্তর; সব Kotlin আনকম্পাইল্ড, শুধু Rust যাচাইকৃত):** `app/.../data/`:
  - `DataFiles.kt` (`persist.ts`-এর পোর্ট: `filesDir/data/<name>.json`, atomic write, reset, `CoalescedWriter` — ২ সেকেন্ড/position-only ১০ সেকেন্ড, `touch()` lazy build), `DeletionSync.kt` (`deletion-sync.ts` হুবহু ফাইল-ফরম্যাট), `Settings.kt` (`SettingsStore`, সব কী/ডিফল্ট/ক্ল্যাম্প), `Library.kt` (`LibraryStore`: liked/playlists/folders/followed/history/downloads/pins + deletionSync রেকর্ড), `Taste.kt`, `SmallStores.kt` (recents, listening, journal, artistMeta, homeEngagement), `Player.kt` (`PlayerStore : Transport`, কিউ লজিক Rust-এ)।
  - **Rust `native/src/queue.rs` + `seeded.rs`** + JNI `queueOp`: মূল `player.ts` (আসল zustand স্টোর esbuild দিয়ে) থেকে র‍্যান্ডম অপ সিকোয়েন্সে golden `tests/golden/queue.json` (১৫০ সিনারিও, ৩৮২৫ ধাপ; ১৫০০/৩৬৭২৫-তেও হুবহু পাস করেছিল) → **`golden_queue` হুবহু পাস**। `hydrate` অপ (পুরনো shuffle মাইগ্রেশন) golden-এ নেই।
  - সতর্কতা: `golden/lyrics.json` (লিরিক্স পার্সার) ভুলে একবার ওভাররাইট হয়েছিল (step3e5b জিপে ভাঙা ছিল); আসল ফেরানো হয়েছে, আমার ট্যাগ-golden এখন `lyrics_tags.json`। **সব `cargo test --release` পাস।**
  - এখনো নেই: `recentItems`, `avatar`, `room`, `ui` স্টোর; `lib/recs/*` (≈৪০০০ লাইন Home অ্যালগরিদম); persist `data-transition`/account-owner; সিঙ্ক।
- **স্টেজ ৪b (recs অ্যালগরিদম Rust-এ; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** মূল `src/lib/recs/*`-এর বিশুদ্ধ লজিক Rust-এ, মূল TS esbuild দিয়ে চালিয়ে golden — সব **হুবহু পাস** (`tests/golden_recs1.rs`, golden: `recs1.json`, `recs_profile.json`, `recs2.json`, `recs_sections.json`; জেনারেটর `tools/golden-generators/gen_recs1/gen_profile/gen_recs2/gen_sections.mjs`):
  - `native/src/recs.rs`: taste.ts (fade, lately, heavyRotation, backToBack, dustOff, artistsInLine, rankByTaste), sides.ts `findSides`, region.ts `banglaTaste`; ডিসপ্যাচার `recs_op(op,args)`।
  - `native/src/profile.rs`: `computeTasteProfile` (`now` ও `hour` আর্গুমেন্ট; artist-meta ক্যাশ lookup-অবজেক্ট হিসেবে)। pass-through ফিল্ড (topTracks/recentlyPlayed/liked/searches) Kotlin রাখবে।
  - `native/src/mayseeds.rs`: mayLikeSeeds.ts (leadArtist, usableSong, readSearch, collectSeeds, moodSearches→ইনডেক্স, consensusNeighbours, weaveRow) + starter.ts-এর `seedsFor`/`assemble`।
  - `native/src/sections.rs`: `buildHomeSections` (সব ডেসক্রিপ্টর, lane/priority/learned boost, diversity pass, variant daySeed)। `tzOffsetMin` আর্গুমেন্ট (লোকাল ঘণ্টা/বছর/মাস)। **বিচ্যুতি:** dust-off নোট `Last played Dec 2026` সবসময় en-US ফরম্যাটে (মূল `toLocaleDateString(undefined)` ডিভাইস-লোকেল অনুযায়ী)। মৃত কোড (`browse`, `because`: মূলে `false &&`) পোর্ট করা হয়নি।
  - JNI `recsOp(op, argsJson)` + `NativeBridge.recsOp` + Kotlin র‍্যাপার `app/.../recs/Recs.kt`। `data/Profile.kt` (Avatars, SessionStore, RecentItemsStore, RoomStore)।
  - জানা সূক্ষ্মতা: JS `Math.exp/pow` বনাম Rust শেষ-bit পার্থক্য সম্ভব (golden-এ ১e-১২ সহনশীলতা); `skips["constructor"]`-ধাঁচের প্রোটোটাইপ কী উপেক্ষিত।
- **স্টেজ ৪c (recs Kotlin অর্কেস্ট্রেশন; লেখা শেষ, আনকম্পাইল্ড):** `app/.../recs/`: `Candidates.kt` (`BundleCache`: `artist-bundle-cache`, ১২ঘ TTL, in-flight dedupe, `harvest`), `Queries.kt` (`QueryCache`: `search-song-cache`, ৬ঘ, `usable/latest`), `Region.kt` (`DiscoveryRegion.sync` → `MusicService.setDiscoveryGlobal`), `Feed.kt` (`HomeFeed`: market/charts/moods ক্যাশ + waves 0–3 + `reload()`/`refreshAfterReconnect()`; `run(profile, apply)` = Home hook-এর effect), `MayLike.kt` (build + engine + lite/ids ক্যাশ; ফাইল `may-like`), `Playback.kt` (`PlaybackSources.play`)। Rust নতুন op `shuffleBySeedKey` (test পাস)। টেস্ট `RecsHelpersTest` (লেখা, **চালানো হয়নি**)।
  - **বাকি/সংযোগ (স্টেজ ৫-এ):** `homeLead` (কভারের রঙ `coverRead` → Home-এর glow) UI স্তরে; `MayLike` এর `spotifyArtists` ডিফল্ট খালি — Spotify ধাপে (3e-6) জুড়তে হবে; `ui.ts` ViewModel, `data-transition`, account-owner এখনো বাকি (৪d); ViewModel-এ profile = `Recs.tasteProfile` + `liked`, `recentlyPlayed`, `searches` মিলিয়ে `HomeFeed.run`-এ দিতে হবে।
- **স্টেজ ৪d (UI-স্টেট + অ্যাকাউন্ট-মালিকানা; লেখা শেষ, আনকম্পাইল্ড):** `data/Ui.kt` (`UiStore`: `ui.ts`-এর সব ফিল্ড/অ্যাকশন — নেভিগেশন ইতিহাস ≤৪০ + স্ক্রল-মনে-রাখা, settings toggle, panels, toasts (শেষ ৪টি), context menu/dialog/playlist picker, nonce; `MenuItem.icon` = আইকনের নাম স্ট্রিং, UI স্টেজে drawable ম্যাপ হবে; `tintHoverHandlers` UI-তে হবে), `data/DataTransition.kt` (`data-transition.ts` হুবহু: owner, document token, archive `owner-<sha256>-<name>`, `changeOwner` (library.downloads ও settings device-fields ধরে রাখে), serialize/drain queue)। টেস্ট `UiStoreTest` (**চালানো হয়নি**)। `SYNCED_STORES`/`DEVICE_SETTINGS_FIELDS` ডিফল্ট মান কনস্ট্রাক্টরে আছে — sync-merge পোর্টের সময় মিলিয়ে নিতে হবে।
- **স্টেজ ৩e-৬a (stats; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** `native/src/stats.rs` (ops: `statsMonthKey/Coerce/Record/Prune/Expired/Summary/FitForSync`, `creditNames`; `recs_op` ডিসপ্যাচারে যুক্ত), golden `stats_{Asia_Dhaka,Asia_Kolkata,America_New_York}.json` (249 কেস, মূল `stats.ts` esbuild-এ বান্ডল; জেনারেটর `tools/golden-generators/gen_stats.mjs`, `TZ=<zone>` দিয়ে চালাও), টেস্ট `native/tests/golden_stats.rs` (সব পাস)। Kotlin `data/Stats.kt` (`Stats`: init/recordListening/noteTrackStart/summary/exportAll/importAll/reloadStore/resetStats/flushSync/fitForSync/onStoreWrite, ৫s flush, legacy `<YYYY-MM>.json` মাইগ্রেশন) + `Recs.stats*` র‍্যাপার। সংযোগ বাকি: `playback:event` (start→`noteTrackStart`; progress/stop/pause + deltaMs>0 + episode নয় → `recordListening`), `before-quit`→`flushSync`, sync-এ `onStoreWrite`/`reloadStore`/`fitForSync`, `data reset`→`resetStats`।
  - **ইচ্ছাকৃত সংশোধন (মূলের বাগ):** মূল `lastMonth` ও ৩৬-মাস কাট-অফ JS `setMonth` ব্যবহার করত — মাসের ২৯–৩১ তারিখে ভুল মাস আসত (যেমন ৩১ অক্টোবরে "গত মাস" = অক্টোবর)। পোর্টে পুরো মাস ধরে পিছানো হয়; golden-এ `now` ≤২৮ তারিখ, ২৯–৩১ এর আলাদা Rust টেস্ট আছে। `week` period `replayFormat.weekSummary`-এ (UI/জার্নাল) — UI স্টেজে।
  - `Object.keys` পূর্ণসংখ্যা-কী ক্রম (JS) উপেক্ষিত (ট্র্যাক id সংখ্যা নয়, ১১-অক্ষর)।
- **স্টেজ ৩e-৬b (canvas; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** `native/src/canvas.rs` (ops `canvas*`; নতুন ক্রেট `url`), golden `canvas.json` (২৭৮৪ কেস; মূল `canvas.ts` esbuild + mock `fetch` দিয়ে পুরো Apple/Tidal/community ফ্লো; জেনারেটর `gen_canvas.mjs`), টেস্ট `golden_canvas.rs` (পাস; Apple ফ্লো টেস্টে সিমুলেট)। Kotlin `backend/Canvas.kt` (`Canvas(client, scope, country, spotifyCanvas)`, `canvasFor`; Apple টোকেন, ক্যাশ ৬৪, in-flight ডেডুপ) + `Recs.canvas*`।
  - সংযোগ বাকি: `spotifyCanvas` ল্যাম্বডা Spotify ধাপে (৩e-৬c); `country` = `Market`-এর বর্তমান দেশ; UI স্টেজে প্লেয়ারের পেছনে ভিডিও।
  - সামান্য বিচ্যুতি: ভাঙা HLS URI-তে মূল exception ছুড়ে পুরো Apple খোঁজ বাতিল করত; পোর্টে শুধু ওই মাস্টার বাদ যায়।
- **স্টেজ ৩e-৬c (Spotify; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** `native/src/spotify.rs` (`spotify-web.ts` পুরোটা: লিংক/embed/playlist/liked/library/profile পার্স, প্লেয়ার-স্ক্রিপ্টের secret ও query-hash, canvas protobuf, TOTP/HMAC-SHA1; ops `spot*`), golden `spotify.json` (১১৭৩ কেস; জেনারেটর `gen_spotify.mjs`), টেস্ট `golden_spotify.rs` (পাস)। Kotlin: `data/Spotify.kt` (`Spotify`: publicPlaylist, connectWithCookie, playlists, playlist, canvas, status, disconnect, forgetAll, moveGuest, warm, matchSong (৪টি একসাথে, ৩০দিন/১দিন মনে রাখা, ফাইল `track-matches`); স্টোর ফাইল `spotify` `{owners:{id:{cookie(sealed),name,playlists}}, player}`), `data/Secrets.kt` (`KeystoreSecrets`: Android Keystore AES-GCM, `enc:` প্রিফিক্স), `recs/SpotifyArtists.kt` (`MayLike`-এর `spotifyArtists`, ক্যাশ ফাইল `may-like-sp-artists`, ২৪ঘ)।
  - **সংযোগ বাকি:** `Canvas(spotifyCanvas = { q, accept -> spotify.canvas(q, accept) })`; `MayLike(spotifyArtists = spotifyArtists::read)` (`isArtistName` MayLike-এর `internal` মেথড — লambda দিয়ে দাও); `Spotify(searchPage = { q, f -> musicService.searchPage(q, f) }, currentOwner = dataTransition::currentOwner, clearSignInStorage = WebView CookieManager.removeAllCookies)`; **সাইন-ইন স্ক্রিন (UI স্টেজ):** WebView `accounts.spotify.com/login?continue=https://open.spotify.com/`, শুধু spotify.com/accounts.google.com/appleid.apple.com/facebook.com HTTPS-এ নেভিগেশন, `sp_dc` কুকি (`CookieManager.getCookie`) পেলে `connectWithCookie` ডেকে WebView-এর স্টোরেজ মোছা; renderer-এর `src/lib/spotify.ts` ViewModel (status/playlists ক্যাশ, ইমপোর্ট ফ্লো) UI স্টেজে।
  - বিচ্যুতি: JS lone-surrogate (`\uD800`) secret-এ Rust U+FFFD দেয় (বাস্তবে secret ASCII)।
- **স্টেজ ৩e-৬d (backup; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** `native/src/backup.rs` (`backup-transfer.ts` পুরোটা + `backup.ts`-এর ডকুমেন্ট-যাচাই; ops `backup*`), golden `backup.json` (১০৩২ কেস; জেনারেটর `gen_backup.mjs`), টেস্ট `golden_backup.rs` (পাস)। Kotlin `data/Backup.kt` (`Backup(files, stats, transition, noteLocalWrite, onRestored)`: `exportText()`, `suggestedName()`, `import(text, sizeBytes)` → মাস সংখ্যা, ব্যর্থতায় `BackupException(বার্তা)`)। ফরম্যাট `app:"bytune"`, version 1 — মোবাইল/ডেস্কটপের সাথে এক; export-এ ২-স্পেস ইন্ডেন্ট।
  - **সংযোগ (UI স্টেজ):** SAF `CreateDocument("application/json")`/`OpenDocument` দিয়ে টেক্সট লেখা/পড়া (সাইজ `Backup.MAX_BACKUP_BYTES`); `onRestored` = সব স্টোরে `hydrate()` (settings/library/player/recents/stats `reloadStore`) আর UI রিফ্রেশ; `noteLocalWrite` = sync ইঞ্জিন।
- **স্টেজ ৩e-৬g (ছোট সার্ভিস; Kotlin আনকম্পাইল্ড):** `backend/DownloadedFiles.kt` (downloaded-files.ts: id→ফাইল সূচি, `noteLibrary/noteDownloaded/path`), `backend/RemoteArt.kt` (remote-art.ts: শুধু `i[0-9].ytimg.com`, https, ছবি, ≤৪ MB, রিডাইরেক্ট নয়), `backend/Updater.kt` (updater.ts: GitHub `/releases/latest` রিডাইরেক্ট থেকে ট্যাগ, `newerVersion/tagFromLocation`, ৬ ঘণ্টা পরপর; মূলের মতো `UPDATES_ENABLED=false`; Android-এ ইনস্টল নেই — "Update" ডাউনলোড পেজ খোলে) + `UpdaterTest.kt`। 
  - **Android-এ যে ফাইলগুলোর সমতুল্য দরকার নেই (সিদ্ধান্ত, ব্যবহারকারীকে জানানো):** `close-to-tray, mac-menu, window-state, scroll-direction` (ডেস্কটপ উইন্ডো/ট্র্যাকপ্যাড), `discord-rpc` (Android-এ Discord IPC নেই; সেটিংস কী `discordEnabled/discordAppId` সিঙ্ক/ব্যাকআপে আগের মতোই থাকে), `media-controls` (Windows SMTC; Android-এ Media3 `MediaSession`/নোটিফিকেশন আগেই PlaybackService-এ), `stream-proxy` (লোকাল HTTP প্রক্সি; Kotlin-এ `RangedFetcher` + `YtStreamDataSource` ExoPlayer-এ সরাসরি), `pip` (মিনি-প্লেয়ার উইন্ডো; Android-এ Activity PiP = UI স্টেজ), `preload` (IPC সারফেস = ViewModel স্টেজ ৪/৫)।
- **স্টেজ ৩e-৬h (PO টোকেন; Kotlin আনকম্পাইল্ড, WebView/BotGuard এখানে চালানো যায়নি):** `assets/po/po-page.js` = মূল `po-page.ts` + `bgutils-js` esbuild IIFE (minified, ৪.৫ KB+; `window.__bgSnapshot/__bgMint/__bgParseLoose`)। `backend/PoToken.kt`: `PoToken(http, runner)` (হোমপেজ ytcfg+ytAtN → না হলে `/att/get`; interpreter URL/inline; snapshot → GenerateIT POST; WebPO mint; ৩ ঘণ্টা ক্যাশ, একক-উড়ান, `invalidate()`, ১৫ সে টাইমআউট, হোমপেজ ব্যর্থ হলে att/get রিট্রাই) + `BotGuardRunner` ইন্টারফেস + `WebViewBotGuard(context)` (লুকানো WebView, base URL `https://www.youtube.com`, `shouldInterceptRequest` শুধু youtube/google হোস্ট, ফাইল/কনটেন্ট অ্যাক্সেস বন্ধ, ৬০ সে টাইমআউট)। `StreamClient.needsPoToken` (WEB, YTMUSIC) + `body(..., poToken)` → `serviceIntegrityDimensions.poToken`। `OkHttpPlayerApi(poTokens: PoToken?)`: মিন্ট ব্যর্থ হলে টোকেন ছাড়া চলে (মূলের মতো); `resetSession()` টোকেন invalidate করে। টেস্ট `PoTokenTest.kt` (GenerateIT পার্সিং + body)।
  - **সংযোগ (স্টেজ ৪):** `PoToken(http, WebViewBotGuard(appContext))` বানিয়ে `OkHttpPlayerApi(poTokens=…)`-এ দাও। ফোনে প্রথম ৩ ক্লায়েন্ট টোকেন ছাড়াই চলে, তাই এটা ফলব্যাক। সীমা: স্ট্রিম URL-এ `&pot=` যোগ করা হয়নি (মূল youtubei.js করত) — WEB ক্লায়েন্টের URL ব্যর্থ হলে ৩e-NewPipe/পরের রাউন্ডে দেখা হবে।
- **স্টেজ ৩e-৬f-২ (Supabase + অ্যাকাউন্ট; Kotlin আনকম্পাইল্ড):** `backend/Supabase.kt` = supabase-js-এর বদলে OkHttp: GoTrue (signup, password signin, refresh একক-উড়ান, PKCE Google `startGoogle`/`exchangeCode`, logout), PostgREST (`select/maybeSingle/insert/update/upsertRow`, `rpc`), Realtime Phoenix websocket (vsn 1.0.0, private `room:<id>` চ্যানেল, "state" broadcast, heartbeat ২৫ সে, টোকেন নবায়ন পাঠানো)। এটা `CloudRows` (Sync) ও `roomBackend(userId, isAccount)` (Rooms) দেয়। `backend/Accounts.kt` = `supabase.ts`-এর সব ফ্লো (signUp/signIn/signInGoogle+handleOAuthCallback/setUsername/skipUsernameClaim/continueAsGuest/clearGuestProfile/signOut/setDisplayName/syncDisplayName/usernameAvailable*/authenticatedUserId/sessionInfo/initAuth + অটো-রিফ্রেশ) + `AccountValidators` (account-validators.ts)। সেশন Keystore-sealed `auth` স্টোরে। `SessionInfo.isNewAccount` যোগ। `build.gradle.kts`: `BuildConfig.SUPABASE_URL/SUPABASE_ANON_KEY` (env `BYTUNE_SUPABASE_URL/KEY`, কমিট নয়) + `ACCOUNTS_ENABLED=false`।
  - বিচ্যুতি: Android-এ `freshInstall` সবসময় false (পুনর্ইনস্টলে ডেটা মোছে, allowBackup=false); `continueAsGuest` পুরনো অ্যাকাউন্টের userId/username প্রোফাইল থেকে মুছে দেয় (মূল রাখত, দেখা যেত না); display-name validator-এর JS `\s` একটি নিজস্ব সেটে।
  - **সংযোগ বাকি (স্টেজ ৪/UI):** `Supabase(http, BuildConfig.SUPABASE_URL, …, scope)` শুধু `ACCOUNTS_ENABLED && url/key ভরা` হলে বানাও, নাহলে `Accounts(client=null)`; `Sync(cloud = { supabase }, authenticatedUserId = accounts::authenticatedUserId, sessionMode = { accounts.sessionInfo().mode })`; `Rooms(supabase.roomBackend({ accounts.sessionInfo().userId }, { accounts.sessionInfo().mode == "account" }), …)`; deep link `blutheist://oauth/callback` (Manifest-এ scheme আছে) → `accounts.handleOAuthCallback(uri)`; main.ts-এর IPC গ্লু (সাইন-ইন/আউটের সময় `DataTransition.changeOwner` + `Sync.resetSyncState` + `syncNow`) UI স্টেজে।
- **স্টেজ ৩e-৬f-১ (cloud rules + sync; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** `native/src/cloud.rs` = `deletion-sync.ts` + `sync-merge.ts` পুরোটা + `cloud-payload.ts` (validate/sanitize) + `sync.ts`-এর বিশুদ্ধ অংশ (`stripForUpload` library, `localDeviceState`, `withDeviceState`, `withLocalSongs`); ops `cloud*`; golden `cloud.json` (৬০০০ কেস, ১৭ MB; জেনারেটর `gen_cloud.mjs`), টেস্ট `golden_cloud.rs` (পাস, কী-ক্রমসহ তুলনা)। Kotlin: `backend/Sync.kt` = `sync.ts`-এর ফ্লো (`Sync(files, transition, stats, scope, backupsDir, cloud: ()->CloudRows?, authenticatedUserId, sessionMode, …)`: `noteLocalWrite`, `syncNow`, `backupNow`, `restoreNow`, `flushPending`, `status`, `resetSyncState`, `flushMetaSync`, `bindRestoredNotifier`); `interface CloudRows { select(userId, withDates); upsert(userId, store, payload, updatedAtIso) }` — Supabase PostgREST এটা ইমপ্লিমেন্ট করবে। `Recs.cloud*` র‍্যাপার।
  - **গুরুত্বপূর্ণ আবিষ্কার:** মূল অ্যাপে `src/lib/config.ts`-এ `ACCOUNTS_ENABLED = false` — অ্যাপ এখন শুধু guest মোডে চলে; sync/rooms/অ্যাকাউন্ট ডর্মেন্ট। তবু সব কিছু পোর্ট করা হচ্ছে (কিছু বাদ নয়), `BuildConfig.ACCOUNTS_ENABLED=false` দিয়ে বন্ধ রাখা হবে।
  - বিচ্যুতি (নথিভুক্ত): `state` অ্যারে/স্ট্রিং হলে খালি ধরা; JS-এর integer-like কী-ক্রম অনুসরণ করা হয়নি; `Date.parse` শুধু ISO-8601 (সার্ভার যা লেখে); object-spread-এর স্ট্রিং/অ্যারে ফাঁদ (যেমন `byName:"x"`) golden-এ নেই। `readDeletionSync`-এর Kotlin ভার্সন (`DeletionSyncs`) স্টোরগুলো ব্যবহার করে — Rust-এরটা শুধু merge-এ; দুটোর আচরণ একই হওয়া উচিত (Kotlin ইউনিট টেস্ট আছে, রান হয়নি)।
  - **সংযোগ বাকি:** `Sync.beforeRead = coalescedWriter::flushAll`; `Sync.noteLocalWrite` ← DataFiles/Backup/Stats `onStoreWrite`; `bindRestoredNotifier` → সব স্টোরে `hydrate()`; `flushMetaSync` অ্যাপ বন্ধের আগে; `backupsDir = filesDir/data/backups`।
- **স্টেজ ৩e-৬e (audio-format + rooms; Rust ভেরিফাইড, Kotlin আনকম্পাইল্ড):** `audio-format.ts` আগেই `StreamPick`-এ পোর্ট করা (নতুন কাজ নেই)। `native/src/rooms.rs` = `src/lib/roomSync.ts` + `electron/rooms.ts`-এর `fitQueue` (ops `roomCodeIn/ClockOffset/Position/Track/State/FitQueue`), golden `rooms.json` (৮৮৭ কেস; জেনারেটর `gen_rooms.mjs`), টেস্ট `golden_rooms.rs` (পাস)। Kotlin `backend/Rooms.kt` = `electron/rooms.ts`-এর পোর্ট: `Rooms(backend: RoomBackend, files, store: RoomStore)`; `createRoom/joinRoom/leaveRoom/updateRoom(RoomChange)/setHostOnly/makeHost/removeMember/resync/stash/unstash/recover/roomView`; একক-থ্রেড ডিসপ্যাচার, ping ৩০ সে, backoff ১→৩০ সে, `room-stash` স্টোর; ভিউ `RoomStore.setView`-এ যায়। `Recs.room*` র‍্যাপার যোগ।
  - **`RoomBackend` ইন্টারফেস (৩e-৬f-এ supabase বানাবে):** `userId`, `isAccount`, `rpc(fn, args)` (ব্যর্থতায় `RoomRpcException(সার্ভারের বার্তা)`), `listen(roomId, onState, onStatus)` = প্রাইভেট Realtime চ্যানেল `room:<id>`, ইভেন্ট "state"।
  - নোট: `p_seq`/`p_position_ms` পূর্ণসংখ্যা হিসেবে পাঠানো হয় (bigint "1.0" নেয় না)। অ-সংখ্যা `serverMs` স্যাম্পল বাদ (JS NaN রাখত, কিন্তু অফসেটে ফিল্টার হয়)।
  - **সংযোগ বাকি (UI/৩e-৬f):** `Rooms.recover()` অ্যাপ চালুর সময়; `resync()` অ্যাপ ফোরগ্রাউন্ডে ফিরলে; `LocalStop`/`RoomStore.busy` UI-তে।
- **স্টেজ ৪-১ (ওয়্যারিং কোর; Kotlin আনকম্পাইল্ড):** `AppContainer.kt` (Application-স্কোপ অবজেক্ট গ্রাফ, lazy): `DataFiles(filesDir/data)`, `CoalescedWriter`, stores (`settings, recents, library, player, room`), YouTube (`PoToken(WebViewBotGuard)`, `innerTube`, `discoveryTube`(US/en), `OkHttpPlayerApi`, `StreamResolver`, `ytSource`=`YtStreamDataSource.Factory`), `localLibrary` (`FileLibraryPersistence` নাম `local-library`/`opened-files`, `AndroidLocalArt`, `AndroidTagReader`), `music`, `downloads` (resolve = `resolver.resolve(id,true,kbps,true)`, tagger = `NativeBridge.m4aTag`, thumb 1000px), `remoteArt`; `start()` IO-তে hydrate করে `ready` সম্পূর্ণ করে। intro-sound SharedPreferences `blutheist/introSound`। `BlutheistApp` এখন container বানায়, `engine = AudioEngine(this, ytSource={container.ytSource})`, `transport = container.player`। `AudioEngine` ExoPlayer-এ `DefaultMediaSourceFactory(DefaultDataSource.Factory(app, SchemeRoutingFactory(yt)))` (নতুন `audio/SchemeRouting.kt`: `blutheist-yt://` → YtStreamDataSource, বাকি http → DefaultHttpDataSource)।
  - **বাকি (৪-২):** Stats, DataTransition, Backup, Sync, Accounts/Supabase (`BuildConfig.ACCOUNTS_ENABLED`), Rooms, Spotify, Canvas, Updater, DownloadedFiles + hooks (নিচের পরবর্তী প্রম্পট)। **৪-৩:** recs (Feed, MayLike, Queries, Candidates, Region, SpotifyArtists), `DeletionSyncs` → Rust, deep link `blutheist://oauth/callback`, playback→Stats hooks (`noteTrackStart/recordListening/flushSync`), প্লেয়ার ইভেন্ট ↔ PlayerStore সংযোগ (engine events → store; store → engine load/chain)।
- **স্টেজ ৪-২ (আনকম্পাইল্ড):** `AppContainer` এখন আরও দেয়: `secrets, transition, stats, downloadedFiles, supabase (শুধু ACCOUNTS_ENABLED+url/key), accounts, sync, backup (onRestored=rehydrate), rooms (Supabase না থাকলে NoRooms), spotify (clearSignInStorage=WebView কুকি/স্টোরেজ মোছা), canvas, updater`, `rehydrate()`, `flushOnStop()`। `start()`: `transition.initializeOwner → stats.init → stores hydrate`, তারপর `StoreWrites.listener → sync.noteLocalWrite`, `stats.onStoreWrite`, `sync.bindRestoredNotifier → rehydrate`, `accounts.initAuth`, account মোড হলে `syncNow/syncDisplayName/rooms.recover`। নতুন `data/DataFiles.kt` → `object StoreWrites` (CoalescedWriter/SmallStores/Settings-এর ফ্লাশে নোটিফাই; sync/backup/owner-switch লেখা নোটিফাই করে না — লুপ এড়াতে)।
  - **৪-৩-তে বাকি:** `flushOnStop()` Activity/Service লাইফসাইকেলে (onStop) ডাকা; `rooms.resync()` ফোরগ্রাউন্ডে; sign-in/out গ্লু (`signIn`/`signOut`/`continueGuest`/`resetData` — main.ts ~১০৮৫–১১৬৫, ৯৩৬–৯৬০; UI-স্তরের ViewModel ফাংশন হিসেবে `AppContainer`-এ `suspend fun signIn(...)` ইত্যাদি লেখো), recs ও SpotifyArtists, `downloads` ইভেন্ট → `downloadedFiles.noteDownloaded`/`library` লেখায় `noteLibrary`, `Updater` নোটিফিকেশন, deep link, engine↔player, Stats hooks, `DeletionSyncs`→Rust।
- **স্টেজ ৪-৩a (আনকম্পাইল্ড):** `AccountFlows.kt` (main.ts-এর `signIn`/`continueGuest`/`signOut`/`resetData` ধাপে ধাপে, সবই `transition.serialize`-এ; window reload → `AppContainer.rehydrate()`); `AppContainer.flows`, `onDeepLink(uri)` (`blutheist://` → `accounts.handleOAuthCallback`), `onForeground()` (`rooms.resync`), `flushOnStop()`; `MainActivity`: cold-start/`onNewIntent` deep link, `onStart→onForeground`, `onStop→flushOnStop`। `CoalescedWriter.discardAll()` (reset-এ পুরনো অপেক্ষমাণ লেখা বাতিল)। `DownloadedFiles.noteLibraryDownloads`; `start()` → `downloads.events(done)→noteDownloaded`, `library.state→noteLibraryDownloads`। Spotify-এ guest→account `moveGuest`, reset-এ `forgetAll`।
- **⚠ নতুন আবিষ্কার (স্টেজ ৪-৩b-তে, অডিট):** মূল `src/lib` ও `src/mobile`-এর যে লজিক-ফাইলগুলো এখনো পোর্ট হয়নি (UI-র নিচের "কন্ট্রোলার" স্তর) — স্টেজ ৫ (Compose) শুরুর **আগে** এগুলো Kotlin (বিশুদ্ধ/ভারী অংশ Rust) হিসেবে শেষ করতে হবে। কিছুই বাদ যাবে না:
  1. **`lib/audio.ts` (২৩৯৫ লাইন) → `PlaybackController`** — সবচেয়ে বড়: ক্রসফেড/`planBlend`/`fadeMsForNext`, গ্যাপলেস chain (`armChain/adoptChain`), runway (`syncRunway/adoptAdvance`), লাউডনেস (`gainForLufs`, `fetchLoudness`, `levelLocal`), silence-skip/`getHeadTrim`, stall recovery, retry/`handleFailure`/`loadUrl` (stream resolve), play/pause ramp, volume/speed/EQ প্রয়োগ, history `accumulate/flushAccum`→Stats, `sleepStopsHere`, media-session মেটাডেটা। নেটিভ ইঞ্জিন `AudioEngine` (load/chainNext/runwaySet/…) আগেই আছে; এটা তার ওপরের অর্কেস্ট্রেটর। মূল `mobile/nativeAudio.ts` (৪৩৯) ও `mobile/liveSpectrum.ts` (১৪১) ও `mobile/mediaControls.ts` পড়ে মিলিয়ে নাও।
  2. `lib/analysis.ts` (৫১০; silence edges/লাউডনেস বিশ্লেষণ — Rust-এ যাবে, golden), `lib/audio-output.ts` (১৩৯), `lib/sleepTimer.ts` (৯৯), `lib/autoplay.ts` (২৯৩ — আগে `grep` করে দেখো কতটুকু `queue.rs`/`recs` এ আছে), `lib/playEvents.ts`।
  3. `lib/trackActions.ts` (৩৬৬), `lib/importSongs.ts`, `lib/playlistShare.ts`, `lib/ytLink.ts`, `lib/moodMix.ts`, `lib/collection.ts`, `lib/replayCard.ts` (৩৭০), `lib/artistImage.ts`/`artistAbout.ts`/`album.ts` (যেটুকু আগে পোর্ট হয়নি), `lib/syncRestore.ts`, `lib/useSongMatches.ts`, `lib/devicePlaylists.ts`, `lib/localArt/localTrack/likedSet/libraryOrder` (আংশিক আছে কি দেখো)।
  4. রঙ/ভিজ্যুয়াল লজিক (Rust-যোগ্য, golden): `lib/palette.ts` (২৬৪), `lib/coverColor.ts` (২৬২), `lib/ambient.ts` (২৩৯), `lib/coverDrum.ts`, `lib/lockArt.ts`, `lib/exploreCovers.ts`, `lib/playlistCovers.ts`, `lib/libraryCovers.ts`।
  5. UI-সংলগ্ন, স্টেজ ৫-এ Compose-এ যাবে: `searchFx.ts` (৯৬২), `useSortable.ts`/`dnd.ts`/`panelDrop.ts` (ড্র্যাগ-রিঅর্ডার), `swipeNav.ts`, `buttonFx.ts`, `useIdle/useEdgeFades`, `lazyView`, `mobile/tabMemory/systemBars/mobileUi/preboot`।
  - প্রতিটির আগে `grep -rli <নাম> app/src/main native/src` করে আংশিক পোর্ট আছে কি দেখো। ফাইল-ওয়াইজ ছোট ছোট ধাপে (৪-৩b-২, ৪-৩b-৩ …), প্রতি ধাপে জিপ।
- **স্টেজ ৪-৩b-১ (আনকম্পাইল্ড):** `recs/RecsHub.kt` (`AppContainer.recs`): `SearchOnce` (searchOnce.ts, নতুন `backend/SearchOnce.kt`), `bundles/queries/region/spotifyArtists/mayLike/feed` সংযোগ, `introDone` (UI intro শেষে `complete()` করবে), `spotifyPlaylists` (Spotify স্ক্রিন সেট করবে), `signals()` → `Recs.banglaTaste`, লাইব্রেরি/সার্চ বদলালে ১.৫ সে ডিবাউন্সে `region.sync()`, `start()` সব ক্যাশ hydrate। নতুন `backend/Online.kt` (`isOnline()`, `notices`/`raise(title)` = offline bar)। `AppContainer`-এ যোগ: `listening, journal, artistMeta, homeEngagement, recentItems, ui(UiStore), online`; `rehydrate()` ও `start()` এদেরও hydrate করে।
  - **সিদ্ধান্ত (সৎ সংশোধন):** Kotlin `DeletionSyncs` (data/DeletionSync.kt) **রাখা হলো**, Rust-এ ভাঙা হয়নি। কারণ: প্রতিটি like/edit-এ চলে (হট পাথ), Rust op-এর ইনপুট পুরো state-JSON চায় (Kotlin শুধু id-তালিকা দেয়), আর Kotlin এখানে কম্পাইল/চালানো যায় না — অন্ধভাবে বদলালে ঝুঁকি বেশি, লাভ কম। দুই বাস্তবায়ন একই `deletion-sync.ts` থেকে পোর্ট। **প্রথম GitHub বিল্ড পাস ও রানটাইম টেস্টের পর** চাইলে `Recs.cloudDelRecord` দিয়ে এক করা যাবে।
- **স্টেজ ৪-৩b-২a (আনকম্পাইল্ড): `audio.ts`-এর কোর পোর্ট।** নতুন: `audio/Deck.kt` (`NativeDeck` সদস্য-সদস্য: src/play/pause/currentTime/volume 50ms থ্রটল/chain/runway/adopt/events; `AudioEngine`-এর ওপর), `audio/PlaybackController.kt` (দুই ডেক, store↔ডেক subscribe, `loadTrack/loadUrl/handleFailure/onTrackEnded`, লাউডনেস `setLoudness/glides/fetchLoudness/levelLocal/prefetchLoudness`, `beginStartingSong/whenSongStarted`, ভলিউম+sleep level, speed, buffered/time, offline notice, MediaSession `setNowPlaying`), `audio/Loudness.kt` (বিশুদ্ধ গণিত; Kotlin-এই রাখা — প্রতি ২৫ms ডাকা হয়, JNI অযৌক্তিক), `audio/SleepTimer.kt` (sleepTimer.ts পূর্ণ পোর্ট), `audio/Analysis.kt` (`TrackAnalysis`, `TrackAnalyser` সিম), `util/Format.kt` (format.ts: `shortTitle/titleSource/fmtTime/fmtBytes/fmtTotal/titleStep/plural`)। `PlayerStore`-এ নতুন: `resetPlayback/beginLoad/stopForOffline/stopWithError`। `AppContainer`: `attachEngine`, `sleepTimer`, `playback` (main-confined scope), `start()` hydrate-এর পর `playback.engineBoot()`। টেস্ট: `FormatTest`, `LoudnessSleepTest`।
  - **শুধু নেটিভ মোড পোর্ট হয়েছে** (মূলের HTMLAudio/WebAudio ফলব্যাক Android-এ অপ্রয়োজনীয়: `nativeMode` সর্বদা সত্য)। stall-recovery নেটিভ প্লেয়ার নিজে করে।
  - **`PlaybackController.kt`-এ `STEP-b…e` চিহ্নিত খালি সিম আছে — এগুলো পরের ধাপে অবশ্যই ভরতে হবে:** (b) `armSilenceTail/disarmSilenceTail`, `TrackAnalyser` বাস্তবায়ন (MediaExtractor+MediaCodec ডিকোড → Rust `analysis`, golden), `analysis.ts`; (c) `abortFade/maybeArmTransition/fadeResumeIfPaused/freezeFade/fadeFromId`, fade state, `planBlend/fadeMsForNext`, `blendInto`/`finishBlend`, `refreshVolumes`-এ ক্রসফেড কার্ভ (`applyDeckVolumes(cosθ, sinθ)`), `completeTransition`; (d) `armChain/syncRunway/runwayReset/runwayLost/adoptAdvance/handleTrackChangeInFlight/onEndedWithChain` (+ `adoptChain/runwayNext`, `rwMirror`, `chainFor`); (e) `accumulate/flushAccum/onSongStarted/onSongResumed` (Stats `noteTrackStart/recordListening`, playEvents), `applyHeadroom` + EQ (`applyEq/applyNativeEq`, `EqMath.kt`), lockArt, `isBackground` সংযোগ (Activity lifecycle), `getPlaybackPosition()` (lyrics sweep: `el().currentTime`), `prewarmStreams/warmTracks`, audio-output watch (`audio-output.ts`), মিডিয়া-কী ডাবল-প্রেস (`mediaControls`)।
  - ছোট অমিল (জেনে রাখো): `upNext` তুলনা `onPlayerChange`-এ প্রায়-সমতুল্য (পুরনো state-এর upNext নেই, তাই `prefetchLoudness` প্রতি queue-বদলে একবার বেশি চলতে পারে — নিরীহ)।
- **স্টেজ ৪-৩b-২b (Rust ✅ golden; Kotlin আনকম্পাইল্ড): analysis + Skip silence।** `native/src/analysis.rs` = `analysis.ts` `analyseBuffer`-এর লাইন-বাই-লাইন পোর্ট (K-weighting BS.1770 লাউডনেস, silent edges, music onset, autocorr+comb beat grid; f32/f64 JS-সেমান্টিক্স হুবহু)। **golden `tests/golden_analysis.rs` ৫৪/৫৪ অভিন্ন** (জেনারেটর `tools/golden-generators/gen_analysis.mjs` মূল TS বান্ডল করে; সিন্থ শুধু পূর্ণসংখ্যা+IEEE মৌলিক অপারেশনে, তাই Rust একই নমুনা বানায়)। JNI `NativeBridge.analyse(left: direct ByteBuffer, right?, frames, rate): DoubleArray?` (NaN=null; জাভা হিপে কপি নেই)। Kotlin: `audio/PcmDecoder.kt` (MediaExtractor+MediaCodec → ১–২ চ্যানেল float32, `BoxResampler` গড়-রিস্যাম্পলার ২২০৫০/১১০২৫ Hz, `PcmSink` বর্ধনশীল ডাইরেক্ট বাফার), `audio/MediaAnalyser.kt` (`AnalysisQueue` = cache LRU ৪০০, শেয়ার্ড জব, একটা চলে, নতুন ৩টা অপেক্ষায়, দৈর্ঘ্য ১০–১২০০ সে.; `MediaAnalyser` = ডাউনলোড (Range bytes=0-, ১৫০MB সীমা, cache dir-এ temp, ডিকোডের পর মুছে) / লোকাল ফাইল সরাসরি → ডিকোড → Rust)। `PlaybackController`: `armSilenceTail/disarmSilenceTail` (৫০০ms পোলিং) ভরা; `AppContainer.analyser` যুক্ত। টেস্ট: `AnalysisQueueTest` (queue, cache, রিস্যাম্পলার, NaN-ম্যাপ)।
  - অমিল/সীমা: ব্রাউজারের `decodeAudioData` রিস্যাম্পলারের বদলে box-average (বিশ্লেষণের জন্য যথেষ্ট; ফলাফল সামান্য আলাদা হতে পারে, হুবহু নয়)। `mp4Only=true` ধরে স্ট্রিম রিজলভ। `transitioning()` সাময়িকভাবে `fadeToId != null` — STEP-c-তে আসল হবে।
- **স্টেজ ৪-৩b-২c (আনকম্পাইল্ড; `planBlend` golden ফাইল তৈরি, রান হয়নি): ক্রসফেড/Automix blend।** `audio/Blend.kt` (`fadeMs`, `plan` = `planBlend` হুবহু; বিশুদ্ধ গণিত, প্রতি গানে একবার → Kotlin-এ, Rust অপ্রয়োজনীয়)। গোল্ডেন: `tools/golden-generators/gen_blend.mjs` মূল `audio.ts` থেকে `planBlend` কেটে নিয়ে ৪০০ কেস → `app/src/test/resources/blend_golden.json`, টেস্ট `BlendTest` (CI-তে চলবে; এখানে চালানো যায়নি)। `PlaybackController`: `Fade`/`armed` স্টেট, `maybeArmTransition`, `beginFade` (পরের গান standby ডেকে লোড, বিশ্লেষণের জন্য ২.২s পর্যন্ত অপেক্ষা, প্ল্যান অনুযায়ী দেরি, late-start সংশোধন), ২৫ms `driveFade` (equal-power cos/sin, ৫০%-এ `blendInto`), `completeTransition` (ডেক-রোল অদলবদল, `engine.setMain`, `finishBlend`/`adoptIndex`), `abortFade`, `freezeFade/fadeResumeIfPaused` (pause/resume-এ ব্লেন্ড জমে/চলে), `refreshVolumes` এখন ফেড কার্ভ ধরে, `handleTrackChangeInFlight` (ব্লেন্ডের গানে Next = promote), `onTrackEnded` ব্লেন্ডে promote। `PlayerStore.adoptIndex` নতুন।
  - **সিদ্ধান্ত/অমিল:** (১) মূল স্ক্রিন-অফ (`pageHidden`) অবস্থায় blend বন্ধ রাখত (WebView থ্রটল); নেটিভে থ্রটল নেই, তাই এখানে blend সবসময় চলে — রানওয়ে (d) আসলেও blend ছাড়া গ্যাপলেস সেটাই সামলাবে। (২) `advancingToId` zustand-এর সিঙ্ক্রোনাস subscribe-এর বদলে StateFlow collector-এ **প্রথম নোটিফিকেশনে খরচ** হয় (`onPlayerChange`-এর শুরুতে) — নইলে blend শেষের পর গান আবার লোড হতো। এই অংশ প্রথম GitHub বিল্ডের পর টেস্টে সবচেয়ে সতর্কভাবে দেখো। (৩) `beginAccum` সিম (STEP-e: `accum` + `emitPlayEvent("start")`)।
- **স্টেজ ৪-৩b-২d (আনকম্পাইল্ড): গ্যাপলেস chain + native runway।** `PlaybackController`: `armChain/adoptChain/onEndedWithChain/cancelChain` (পরের গান standby ডেকে আগে থেকে প্রস্তুত; শেষ হলে নেটিভ নিজেই চালায়), runway (`desiredRunway/syncRunway/runwayUrl/settleOnRunwaySong/adoptAdvance/runwayNext/runwayLost`; ৮টি গান নেটিভ প্লেয়ারের নিজস্ব তালিকায়, স্ক্রিন বন্ধেও গ্যাপলেস), `handleTrackChangeInFlight`-এ runway/chain শাখা, `upNextCached` (টিকে বারবার JSON-op এড়াতে), `lockArt` (লক-স্ক্রিন কভার: localart:// ও অফলাইন http বাদ), `prewarmStreams` (পাবলিক), `visibilityChanged()`/`reconnected()` (পাবলিক হুক)। `Deck`: `clearChained/dropStartedChain`; `PlayerStore.advanceTo`; `AppContainer.appVisible` (onForeground/flushOnStop) → `playback.isBackground = { !appVisible }`।
  - **সিদ্ধান্ত:** মূল আচরণ রাখা হয়েছে — **অ্যাপ ব্যাকগ্রাউন্ডে থাকলে crossfade/blend হয় না, runway হাত-বদল করে** (২c-র `maybeArmTransition`-এ `pageHidden()` গার্ড যোগ হলো; আগের ২c নোটের "স্ক্রিন-অফেও blend" বাতিল)। runway চলার শর্ত: ব্লেন্ড পরিকল্পিত থাকলে শুধু ব্যাকগ্রাউন্ডে।
  - **বাকি (২e/f):** `reconnected()`-কে `Online`-এর নেটওয়ার্ক-ফিরে-আসা ইভেন্টে জোড়া (অ্যাপ-কন্টেইনারে), `warmTracks` UI-পেজ হুক (`useWarmTracks`) Stage 5-এ।
- **স্টেজ ৪-৩b-২e (আনকম্পাইল্ড): listening telemetry + EQ + মিডিয়া-বাটন।** `PlaybackController`: `accumulate/flushAccum/beginAccum/onSongStarted/onSongResumed/emitPlayEvent` = `audio.ts` accum + `playEvents.ts` + main.ts `playback:event` হ্যান্ডলার (`stats.noteTrackStart`, `stats.recordListening` যখন delta>0 ও episode নয়; stop-এ `isEarlyExit`→`listening.recordSkip`, `journal.record`); কনস্ট্রাক্টরে `stats/listening/journal/resetActive` (নতুন `AppContainer.dataResetActive`, `AccountFlows.resetData` ঘিরে)। EQ: `applyNativeEq` (`engine.eqSet`, `EqMath.BANDS`) — শুরুতে, সেটিংস বদলে, ও অডিও-সেশন তৈরির পর প্রথম "playing"-এ; `applyHeadroom` ইচ্ছাকৃত খালি (নেটিভে পেজ-গ্রাফ নেই)। `getPlaybackPosition()`। `DeckPlayer`: ৪৫০ms-এর মধ্যে দ্বিতীয় প্লে/পজ প্রেস = Next (হেডসেট ডাবল-প্রেস, মূলের `instant`)। **`PlayerStore.next()` (Transport) এখন `next(true)`** (মূলের `nexttrack`→`next(true)`; আগে ভুলভাবে `false` ছিল)।
  - **বাদ/অন্যভাবে:** `applySink/audio-output.ts` — Android-এ Media3 `setHandleAudioBecomingNoisy(true)` হেডফোন খুললে থামায় (ডেক "pause" ইভেন্ট→`setPlaying(false)`); WebView `setSinkId` ও `enumerateDevices` অপ্রযোজ্য। `audioSinkId`-পিকার UI Stage 5-এ (Android-এ সিস্টেম রাউটিং; দেখে সিদ্ধান্ত)। `syncPositionState` নেটিভ সেশন নিজেই (`mainPosition`)। `getSpectrumAnalyser/resumeAudioGraph` — স্পেকট্রাম Rust/`SpectrumTap` পথে (আগেই)।
  - **বাকি (জোড়া):** `reconnected()`→`Online` নেটওয়ার্ক-ফিরে-আসা ইভেন্ট; `warmTracks` UI হুক (Stage 5); `getHeadTrim(trackId)` পাবলিক (লিরিক্স সিঙ্ক, সরল: `silenceEdges(id)?.head ?: 0`)।
- **স্টেজ ৪-৩b-২f + ৪-৩c(১) (আনকম্পাইল্ড, টেস্টহীন):** `Online.reconnected` SharedFlow + `startWatching()` (ConnectivityManager default callback; নেটওয়ার্ক হারিয়ে ফিরলে emit); `PlaybackController.start()` সেটি শুনে `reconnected()` ডাকে। `getHeadTrim` আগেই ছিল। **`playback/Autoplay.kt`** = `lib/autoplay.ts` পোর্ট (radio≤৩ পেজ→অন্য seed→Home feed, `TrackMatch.pickSuggestions`, LOW_WATER=5, MAX_TAIL=25, retry ৬০s, 'Keep the music going?' ডায়ালগ একবার — flag SharedPreferences `autoplayOffered`); `AppContainer.autoplay` lazy, `start()`-এ Main-এ `engineBoot()` পরে `autoplay.start()`। সীমা: JNI-নির্ভর স্টোরের কারণে JVM টেস্ট লেখা যায়নি।
- **স্টেজ ৪-৩c(২) (আনকম্পাইল্ড, টেস্টহীন):** `playback/DownloadFlow.kt` = `lib/downloads.ts` পোর্ট: `startDownload` (queued সারি→`manager.enqueue`, মান standard=128/high=192/lossless=সীমাহীন kbps, ব্যর্থ→failed+toast), `cancelDownload`, `ProgressBuffer` (৫০০ms কোয়েলেসার), ইভেন্ট→লাইব্রেরি রেজিস্ট্রি (start/progress/done/failed/cancelled, ড্রেইনে একটাই 'Downloads finished' toast), বুটে `reconcileStale` (`staleDownloadIds`), `downloadAll` (লোকাল বাদ, >২৫ হলে ডায়ালগ)। `AppContainer.downloadFlow` lazy, `start()`-এ চালু। সীমা: `isApprovedPath` পরীক্ষা নেই (Android-এ `dirOverride` উপেক্ষিত); ProgressBuffer-এর JVM টেস্ট লেখা হয়নি।
- **স্টেজ ৪-৩c(৩) (আনকম্পাইল্ড, টেস্টহীন):** `playback/Collections.kt`: `Collections` (= `album.ts`+`playlist.ts`: `fetchAlbum/playAlbum/queueAlbum/playPlaylist`, একই toast টেক্সট/ত্রুটি) ও `DevicePlaylists` (= `devicePlaylists.ts`: `isLocalSong`, `staysOnDevice`, `addSongsToPlaylists`→(added,told), `newPlaylistWith`, সেশনে প্রথমবার 'Kept on this device' ডায়ালগ পরে toast)। `AppContainer.collections/devicePlaylists` lazy।
- **স্টেজ ৪-৩c(৪) (আনকম্পাইল্ড, টেস্টহীন):** `playback/TrackActions.kt` = `trackActions.ts`: `trackMenuItems/nowPlayingMenuItems/playlistMenuItems/playlistHeaderItems/playlistFolderItems/playlistOwnItems/historyMenuItems/confirmClearHistory/downloadMenuItems/browseMenuItems` — একই লেবেল/ক্রম/ডায়ালগ/toast; `MenuItem.icon` = মূল lucide নাম (String), Stage 5 ম্যাপ করবে। `BrowseItem(type,browseId,title,subtitle,thumb)` ডেটা ক্লাস। 'Show in folder' → `AppContainer.revealPath` হুক (Stage 5 UI বসাবে; Android-এ ফাইল-ম্যানেজার/Downloads)। `AppContainer.trackActions` lazy। `Collections.tracksIn()` companion।
- **স্টেজ ৪-৩c(৫) (Rust ✅ golden; Kotlin আনকম্পাইল্ড):** `native/src/share.rs` = `ytLink.ts`, `playlistShare.ts`-এর বিল্ড/পার্স, `importSongs.ts`-এর পার্সার, `moodMix.ts` (ops `share*`; golden `share.json` ২৭৮৮ কেস, `gen_share.mjs`, `golden_share.rs` পাস) + `Recs` র‍্যাপার। `playback/Sharing.kt` (copyLink, export/import, import পেজের pending তালিকা, ডায়ালগ; Android মূলের মতো `.m3u8`+`.json` দুটোই share sheet-এ)। `playback/CollectionPages.kt` = `collection.ts` (ফোল্ডার মেনু/তৈরি/ড্রপ, wallCovers, collectionFacts, rowIsOpen) + `CollectionPagesTest` (**চালানো হয়নি**)। `AppContainer.sharing/collectionPages`।
  - **স্টেজ ৫-এ জুড়তে হবে:** `sharing.shareFiles` (share sheet; Manifest-এ `FileProvider` এখনও নেই, `cacheDir/exports`), `sharing.pickFile` (SAF `OpenDocument` → `readPicked`), ড্র্যাগ থেকে `DragRef`, মেনু আইকন নাম "Pencil/Trash2", মুড পেজে `Recs.buildMix`, সার্চ বক্সে `Recs.youtubeLink`।
- **স্টেজ ৪-৩c(৬) (Rust ✅ golden; Kotlin আনকম্পাইল্ড):** `native/src/replay.rs` = `replayFormat.ts` (ops `replay*`; golden `replay.json` ১০,৮৭৬ কেস, ৬টি টাইমজোন, `gen_replay.mjs`, `golden_replay.rs` পাস; `creditNames` আগেই `stats.rs`-এ)। `replay/ReplayFormat.kt` (টাইপড `ReplayData`, `fmtHours` লোকেল অনুযায়ী, java.time থেকে today/টাইমজোন অফসেট, `journalReplay`)। `recs/ArtistImages.kt` (`artistImage.ts`), `recs/ArtistAbout.kt` (`artistAbout.ts`, স্টোর `artist-about-cache`); `AppContainer.artistImages/artistAbout`; `BundleCache.onPage` → `artistAbout.seed`; `RecsHub.start` হাইড্রেট করে। টেস্ট `ArtistImagesTest` (**চালানো হয়নি**)।
  - **স্টেজ ৫-এ:** Now Playing প্যানেলে `peek()` দিয়ে সাথে সাথে আঁকো, তারপর `panelData()/about()`; `artistAbout.state` collect করো।

- **স্টেজ ৪-৩c(৭) (আনকম্পাইল্ড, টেস্টহীন):** `replay/ReplayCard.kt` = `replayCard.ts` (১০৮০×১৯২০ PNG; `render(input)`, `export(png,name)` → `cacheDir/exports`), `AppContainer.replayCard`, `res/drawable-nodpi/blutheist_wordmark.png`; লোগো SVG → Path।
  - সম্ভাব্য অমিল (ডিভাইসে মূলের সাথে মিলিয়ে দেখো): blur ছোট বিটম্যাপে box-blur, shadow/letter-spacing আনুমানিক রূপান্তর, ফন্ট সিস্টেম sans।
  - **স্টেজ ৫-এ:** `ReplayView`-এর মতো `ReplayCardInput` বানানো (`shortTitle`, `fmtHours`, `colors`); Save/Share → `Sharing.shareFiles` (মূল Android-এর মতো share sheet); Copy → `FileProvider` URI + ক্লিপবোর্ড।

- **স্টেজ ৪-৩c(৮):** `data/SyncRestore.kt` (`syncRestore.ts`), `playback/SongMatches.kt` (`useSongMatches.ts`), `session.ts`-এর বাকি (`shownName`, `AppContainer.session/refreshSession`; `SessionStore` আগে ছিল কিন্তু কোথাও জোড়া ছিল না)।
  - ঠিক করা বাগ: cloud restore-এ আগে সব স্টোর (player সহ) rehydrate হতো; এখন মূলের মতো শুধু বদলানো library/settings/recent-searches/listening-signals।
  - ঠিক করা বিল্ড-ভাঙা ভুল: `Recs.kt`-এর KDoc-এ `recs/*` থেকে unclosed comment।
  - **যাচাই:** kotlinc 2.1.0 (GitHub release থেকে) দিয়ে সব `.kt`-তে সিনট্যাক্স পাস (`tools/kotlin-syntax-check.sh`); টাইপ-চেক নয়। `SyncRestoreTest`, `SongMatchesTest` JVM-এ চালিয়ে পাস (৩টি; `Track`/`ImportSong`-এর annotation-ছাড়া কপি দিয়ে)।
  - **স্টেজ ৫-এ:** UI নিজের অ্যাকাউন্ট-অ্যাকশনের পর `refreshSession()` ডাকবে; ম্যাচ-পেজ `songMatches.states(songs, prefer)` collect করবে (আবার collect = retry); Home `syncRestore.statsVersion` দেখে stats ক্যাশ ফেলবে।

- **স্টেজ ৪-৩c(৯):** `tools/kotlin-pure-tests.sh` (Android/JNI/Maven-মুক্ত টেস্ট)। চালিয়ে পাস: Format 4, EqMath 4, StreamPick 13, BackendHelpers 6, SyncRestore 1 = ২৮টি। (`SongMatchesTest`-এর ২টি আগের ধাপে stub দিয়ে পাস।) বাকি টেস্ট JNI/Android/serialization/OkHttp-নির্ভর, চালানো হয়নি। কোনো অ্যাপ-কোড বদলায়নি।

- **স্টেজ ৪-৩c(১০): কালার লজিক ১/৩ — `coverColor.ts` + `palette.ts`** (Rust ✅ golden; Kotlin আনকম্পাইল্ড)।
  - `native/src/color.rs` (`read_cover`, `lch_to_rgb`, `glow_brightness`, `cover_palette`, `artwork_palette` = `toPalette` + neutral); JNI `coverRead`, `artworkPalette`। golden `color.json` (৭০০ কভার + ৪০০০ LCH; `gen_color.mjs`), `golden_color.rs` পাস (RGB হুবহু; OKLab float ১e-৯ সহনশীলতা)।
  - `color/CoverColors.kt` (`useCoverRead/coverRead/prewarmCover/useArtworkPalette`: LRU ১২৮, রিট্রাই ৪০০ms×n, শেষ dark palette রাখা), `AppContainer.coverColors`। নতুন `backend/ArtworkLoader.kt` (কভার বাইট; `ReplayCard` এখন এটাই ব্যবহার করে)।
  - বিচ্যুতি: ৬৪×৬৪ ডাউনস্কেল Android-এর (`createScaledBitmap`), Chromium canvas-এর সাথে পিক্সেল-হুবহু নয়।
  - **বাকি সংযোগ:** `feed.ts`-এর `homeLead` (`coverRead(thumb).colored >= LEAD_COLOURED`) — এখন করা সম্ভব, `HomeFeed`-এ জোড়ো (স্টেজ ৫-এর আগে); UI-তে `prewarm` (পরের ২ গান) ও `pageColors` = `ArtworkPalette` সরাসরি।
  - যাচাই: `cargo test --release` ৫৭ পাস; Kotlin সিনট্যাক্স পাস; বিশুদ্ধ Kotlin টেস্ট ২৮ পাস (নতুন Kotlin কোডের কোনো টেস্ট নেই)।
  - টুল: এই পরিবেশে `apt-get install cargo-1.89 rustc-1.89 junit4`; `RUSTC=rustc-1.89 RUSTDOC=rustdoc-1.89 CARGO_PROFILE_RELEASE_LTO=false CARGO_PROFILE_RELEASE_CODEGEN_UNITS=16 cargo-1.89 test --release` (LTO সহ ৫ মিনিটে শেষ হয় না)।

- **স্টেজ ৪-৩c(১১): কালার লজিক ২/৩ — `ambient.ts` + `homeLead`** (Rust ✅ golden; Kotlin আনকম্পাইল্ড)।
  - `native/src/ambient.rs` (`extractPalette`; Float32 বিন), JNI `ambientPalette`, golden `ambient.json` (৯০০ কেস, `gen_ambient.mjs`), `golden_ambient.rs` পাস।
  - `color/Ambient.kt` (`set` = `setAmbientFromArtwork`, `extract` = `extractPalette`; `colors: StateFlow`), `AppContainer.ambient`। ছবি ডিকোড এখন এক জায়গায়: `ArtworkLoader.pixels(url,size)` (CoverColors-ও এটা ব্যবহার করে)।
  - `HomeFeed.lead: StateFlow` (= `useHomeLead`), `homeLead` প্রতি paint-এ; `run` বাতিল হলে বাতিল।
  - **স্টেজ ৫-এ:** গান বদলালে `ambient.set(thumb)` (App.tsx:246); `ReplayView`/`primitives.tsx` `ambient.extract` ব্যবহার করবে; Home `feed.lead` collect করবে।
  - যাচাই: Rust ৫৮ পাস, Kotlin সিনট্যাক্স + বিশুদ্ধ টেস্ট ২৮ পাস।

- **স্টেজ ৪-৩c(১২): কালার লজিক ৩/৩ + `lib/artwork.ts`** (Rust ✅ golden; Kotlin আনকম্পাইল্ড, বিশুদ্ধ অংশ JVM-টেস্টেড)।
  - `native/src/artwork.rs`-এ `upgradeArtwork/wideArtwork/spotifyHiRes/artworkUrlOk` (golden `artwork.json` ৩০০০ কেস), JNI `artworkOp`, `util/Artwork.kt`। UI-তে সব কভার URL এটা দিয়ে (`remember` করে; আগে পোর্ট ছিল না)। `PlaybackController.lockArt` এখন `Artwork.upgrade` (Spotify ছবি ও স্কিম-গেট যোগ হলো)।
  - `covers/`: `CoverDrum.kt` + **জেনারেটেড** `CoverDrumData.kt`, `PlaylistCovers.kt`, `ExploreCovers.kt` (স্টোর `explore-covers`, `AppContainer.exploreCovers`)। টেস্ট `CoversTest` (মূল TS golden `covers_golden.tsv`, পাস)।
  - `libraryCovers.ts` → `res/drawable/cover_{liked,replay,downloads,local}.xml` (vector; `gen_covers.mjs` বানায়)। XML পার্স যাচাই, **ডিভাইসে চেহারা যাচাই হয়নি**।
  - ছোট ফাংশন (`coverDrum/playlistCovers`) Kotlin-এ (JNI অযৌক্তিক)।
  - **স্টেজ ৫-এ:** `CoverDrum.warmOrder()` Coil দিয়ে ৬টি করে prefetch; Explore কার্ড দৃশ্যমান হলে `exploreCovers.request(key, load)` (`ready` ও entry বদলালে আবার), ছবি ব্যর্থ হলে লুকিয়ে `failed(key)`; `filterQuality` ইত্যাদি মূলের মতো।
  - (লক-স্ক্রিনে লোকাল কভারের ফাঁক ৪-৩c(১৩)-এ ঠিক হয়েছে।)
  - যাচাই: Rust ৫৯ পাস, Kotlin সিনট্যাক্স + বিশুদ্ধ টেস্ট ৩১ পাস।

- **স্টেজ ৪-৩c(১৩): লক-স্ক্রিনে লোকাল কভার** (Kotlin Android অংশ আনকম্পাইল্ড, ডিভাইসে অযাচাই)।
  - `audio/LockArt.kt` = `lockArt.ts` + `resolveLocalArt` (বিশুদ্ধ, ছোট → Kotlin)। golden `lockart_golden.tsv` (৩৬ কেস, `gen_lockart.mjs`), `LockArtTest` JVM-এ **পাস**।
  - লোকাল কভার → `AndroidLocalArt.artUri` (নাম-যাচাই, ফাইল থাকলে `file://`); Media3 1.5.0-এর ডিফল্ট `DataSourceBitmapLoader` `file://` পড়ে (সোর্স দেখে যাচাই, ডিভাইসে নয়)।
  - আরেক বাগ ঠিক: `updateMediaSession` কাঁচা `thumb` দিত; এখন runway-র মতো `lockArt` (৫১২px upgrade, অফলাইনে ওয়েব কভার বাদ)।
  - **মূলের মতোই রাখা:** অফলাইনে লোকাল কভারও লক-স্ক্রিনে যায় না (মূলে loopback `http:` হওয়ায় বাদ পড়ত)। দেখাতে চাইলে `LockArt`-এর অফলাইন শর্ত থেকে `local != null` সরাও — ব্যবহারকারীর অনুমতি লাগবে।
  - যাচাই: Rust ৫৯ পাস, সিনট্যাক্স পাস, বিশুদ্ধ Kotlin টেস্ট ৩৩ পাস।

- **স্টেজ ৪-৩c(১৪): `lib/romanize.ts`** (Rust ✅ golden; JNI/Kotlin আনকম্পাইল্ড)।
  - `native/src/romanize.rs`, JNI `NativeBridge.romanize(line): String?`; golden `romanize.json` (৬০০১ কেস, `gen_romanize.mjs`), `golden_romanize.rs` পাস।
  - **স্টেজ ৫-এ (SyncedLyrics):** `romanizeLyrics` চালু হলে `line.roman ?: NativeBridge.romanize(line.text)`, গান-প্রতি একবার (`remember`), প্রতি ফ্রেমে নয়। এখনো কোথাও ডাকা হয় না।
  - যাচাই: Rust ৬০ পাস, সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৩৩ পাস।

- **স্টেজ ৪-৩c(১৫): `lyricsLines` + `lyricsPhrases` + `lyricsOffset`** (বিশুদ্ধ অংশ JVM-টেস্টেড; স্টোর/AppContainer আনকম্পাইল্ড)।
  - `lyrics/LyricsText.kt` (ছোট → Kotlin): `visibleLines`, `nextNudges`, `describeShift`, `NUDGE_STEP`, `LOADING_LINES`, `INTRO_LINES`। golden `lyricstext_golden.tsv` (৬৫১১ সারি, `gen_lyricstext.mjs`) পাস।
  - `LyricsNudgeStore` (`lyrics-nudges`, `data/SmallStores.kt`), `AppContainer.lyricsNudges` (hydrate দুই জায়গায়)।
  - `backend/JsSpace.kt`: JS whitespace `JsText` থেকে সরানো (`JsText.isSpace/trim` এখন এটাকে ডাকে)।
  - **স্টেজ ৫-এ:** SyncedLyrics → `visibleLines`, লোডিং লাইন `LOADING_LINES.random()` গান-প্রতি একবার; LyricsCenter/NowPlaying → `lyricsNudges.offset(id, settings.lyricsOffset)` (state collect করে); LyricsTiming/Settings → `nudge/resetNudge/describeShift`; `[`/`]` কী (App.tsx)। `INTRO_LINES` মূলে কোথায় ব্যবহার হয় তা দেখে জোড়ো।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৩৪ পাস; Rust অপরিবর্তিত (৬০)।

- **স্টেজ ৪-৩c(১৬): `eqScale` + `persist` + `reconnect`** (eqScale JVM-টেস্টেড; reconnect আনকম্পাইল্ড, টেস্টহীন)।
  - `audio/EqScale.kt` (ছোট → Kotlin), golden `eqscale_golden.tsv` (১৬৫ কেস) পাস।
  - `lib/persist.ts`: আগেই পোর্ট (`DataFiles.kt`: `CoalescedWriter`, `flushAll`; সাধারণ স্টোর `DocStore`)। নতুন কোড নেই; লাইন ধরে golden যাচাই করা হয়নি।
  - `lib/reconnect.ts`: `Online` (২৫০ms পরে আবার যাচাই), `AppContainer`: "Back online" toast + `music.warmSession()` + `HomeFeed.refreshAfterReconnect()` (আগে কোথাও ডাকা হতো না)। বুটেও `warmSession` (মূল Android `main.ts`-এর মতো)। `InnerTube.warm()`।
  - **বিচ্যুতি:** মূলের ৩ সেকেন্ডের generate_204 probe নেই; `ConnectivityManager` callback-এর ওপর ভরসা। ডিভাইসে নেট বন্ধ/চালু করে দেখো।
  - **স্টেজ ৫-এ:** সার্চ স্ক্রিন ও ব্যর্থ কভার (`retryBrokenImages`) `online.reconnected` collect করে আবার চেষ্টা করবে।
  - **audit-এ দেখো:** `spotifyWarm` (`spotify:warm`) পোর্ট/জোড়া আছে কি না।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৩৫ পাস; Rust অপরিবর্তিত (৬০)।

- **স্টেজ ৪-৩c(১৭): audit (ফাইল-স্তরে) + ছোট ফাঁক** (বিশুদ্ধ অংশ JVM-টেস্টেড; wiring আনকম্পাইল্ড)।
  - পদ্ধতি: `src/lib|mobile|stores`, `electron`, `android-backend/src`-এর প্রতিটি ফাইলের নাম নেটিভ কোডে খোঁজা + ছোট ফাইল পড়া। **ফাংশন/IPC-চ্যানেল স্তরে মেলানো হয়নি।**
  - নতুন: `util/LibraryOrder.kt`, `util/AvatarLetter.kt` (golden `smalllib_golden.tsv`, ২০৮০ সারি), `LocalTrack.toTrack()`, `AppContainer`-এ update-notice playlist সরানো।
  - **বাকি logic (জোড়া নেই):**
    - [x] `openedFiles.ts`: বাইরে থেকে অডিও ফাইল খোলা। Manifest-এ intent-filter আছে, `LocalLibrary.openFiles` আছে, কিন্তু `content://` → পড়ার উপায়, intent হ্যান্ডলিং, কিউতে যোগ ও toast নেই।
    - [x] `Spotify.warm()` কোথাও ডাকা হয় না (মূল: `lib/spotify.ts:120`, সংযুক্ত থাকলে প্রথম status-এ)।
    - [x] `android-backend/src/main.ts`-এর চ্যানেল মেলানো (৪-৩c(১৯))।
  - **স্টেজ ৫-এ (UI-নির্ভর):** `coverImage` (ছবি বাছাই, ৩২০px JPEG), `theme`, `introGate`, `onboardingIntent`, `likedSet`, `warm` (`prewarmStreams` হুক), `panelDrop`, `dnd`, `useSortable`, `swipeNav`, `searchFx`, `buttonFx`, `useEdgeFades`, `useIdle`, `lazyView`, `mobile/*` (screens, `tabMemory`, `systemBars`, `mobileUi`, `liveSpectrum`)।
  - **Android-এ অপ্রযোজ্য ধরে নেওয়া (স্টেজ ৫-এ SettingsView দেখে নিশ্চিত করো; সন্দেহ হলে ব্যবহারকারীকে জিজ্ঞেস করো):** `discordPresence/discord-rpc`, `mac-menu`, `menuCommands`, `media-key-tap`, `pip`, `close-to-tray`, `window-state`, `scroll-direction`, `audio-output`, `background`, `bridge`, `preload`, `stream-proxy` (DataSource দিয়ে বদলানো), android-backend shims/RPC।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৩৬ পাস; Rust অপরিবর্তিত (৬০)।

- **স্টেজ ৪-৩c(১৮): বাইরে থেকে অডিও ফাইল খোলা + Spotify warm** (**পুরোটাই আনকম্পাইল্ড, টেস্টহীন**)।
  - `backend/OpenedAudio.kt` (= `OpenedAudio.java`: content:// → `cache/open`, ৪০০MB সীমা, ৩ দিন পর মোছা), `playback/OpenedFiles.kt` (VIEW/SEND intent, ৩০০ms ব্যাচ, `openFiles`, কিউ/প্লে, unplayable toast, `updated`), `MainActivity` হুক, Manifest-এ `file` scheme + ogg mime (মূল `patch-android.mjs`-এর মতো; SEND filter মূলেও ছিল না)।
  - বুটে Spotify সংযুক্ত থাকলে `spotify.warm()`।
  - **ডিভাইসে দেখো:** ফাইল ম্যানেজার থেকে mp3/flac/ogg খোলা (অ্যাপ বন্ধ ও চালু দুই অবস্থায়); কভার আসে কি না (opened ফাইলের কভার তোলা হয় কি না মূলের সাথে মিলিয়ে দেখা হয়নি)।
  - **স্টেজ ৫-এ:** Local স্ক্রিন `openedFiles.updated` collect করবে; `watchSpotify` (বুট/ফোরগ্রাউন্ড/কয়েক মিনিট পরপর playlist refresh) পোর্ট আছে কি না দেখো।

- **স্টেজ ৪-৩c(১৯): `android-backend/src/main.ts` চ্যানেল মেলানো + পাওয়া ফাঁক ঠিক** (`DownloadedSource` JVM-টেস্টেড; বাকি wiring আনকম্পাইল্ড, ডিভাইসে অযাচাই)।
  - **ঠিক করা বাগ:** (১) ডাউনলোড করা গান ফাইল থেকে না বেজে stream হতো (`DownloadedFiles.path` কোথাও ডাকা হতো না) → `AppContainer.downloadedSource` + `backend/DownloadedSource.kt`; `PlaybackController` (load/blend/chain-runway, loudness মাপা) ও `MediaAnalyser` এখন ফাইল নেয় (content:// সহ)। (২) `blutheist://room/CODE` OAuth-এ চলে যেত → `roomInvite`/`takeRoomInvite`। (৩) opened ফাইলে কভার তোলা হতো না → `LocalLibrary.extractCover` (মূলে শুধু embedded; এখানে `AndroidLocalArt`-এর MediaStore/ফোল্ডার ফলব্যাকও চলে)। (৪) `updater.start()` জোড়া (বন্ধ থাকায় no-op)।
  - **চ্যানেল ম্যাপ (ফাংশন আছে কি না দেখা; আচরণ লাইন ধরে মেলানো হয়নি):**
    - `music:*`, `market:*`, `local:gainDb` → `MusicService`/`StreamResolver`/`Market`; `library:*` → `LocalLibrary`; `files:*`, `android:putTemp` → `OpenedFiles`/SAF
    - `room:*` → `Rooms`; `spotify:*`, `match:song` → `Spotify`; `canvas:get` → `Canvas`; `updates:*` → `Updater` (restart অপ্রযোজ্য)
    - `playback:event`, `stats:summary` → `PlaybackController`/`Stats`; `download:*` → `DownloadFlow`/`DownloadManager`; `backup:*`, `playlist:*` → `Backup`/`Sharing`; `replay:saveImage` → `ReplayCard.export`
    - `auth:*`, `sync:*`, `app:resetData` → `Accounts`/`AccountFlows`/`Sync`
    - অপ্রযোজ্য (একই প্রসেস): `data:*`, `android:proxyPort`, `library:trackurl/artbytes`, `art:remoteBytes` (`RemoteArt.bytes` আছে), `app:pickFolder/revealPath/openPath`, `android:approveDir(s)` (প্রতি-ফোল্ডার allowlist পোর্ট হয়নি; media permission-ই সীমা)
  - **এখনও বাকি (পোর্ট নেই):** `android:listDir`, `android:storageRoots` (ফোল্ডার ব্রাউজার), `android:diagnostics`; `lib/spotify.ts`-এর স্টোর + `watchSpotify` (status/playlists ক্যাশ, ফোরগ্রাউন্ড/৫ মিনিট refresh)।
  - **স্টেজ ৫-এ জুড়বে:** `seedFromIndex`/`artTargets`/`attachArt` (mobile bridge-এর লাইব্রেরি পাস), `roomInvite`, `auth:usernameAvailable`-এর র‍্যাপার।
  - যাচাই: Rust ৬০ পাস (অপরিবর্তিত), সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৩৭ পাস।

- **স্টেজ ৪-৩c(২০): `lib/spotify.ts` স্টোর + `watchSpotify`** (`SpotifyWatch` JVM-টেস্টেড; `SpotifyHub`/wiring আনকম্পাইল্ড, ডিভাইসে অযাচাই)।
  - `playback/SpotifyWatch.kt` (বুটে intro শেষে, ফোরগ্রাউন্ডে ১৫ সে ফাঁক, নেট ফিরলে, প্রতি ৫ মিনিট, ব্যর্থ হলে ৬ বার backoff, `warm`); `playback/SpotifyHub.kt` (`state`, `refresh/connect/disconnect/reload`, ক্যাশ `spotify-ui-cache`, `recs.spotifyPlaylists` আপডেট, disconnect-এ may-like Spotify artists মোছা)। `AppContainer.spotifyHub/reloadSpotify`; `AccountFlows`-এ rehydrate-এর পর reload।
  - **বিচ্যুতি:** মূলে sign-in/out-এ পেজ reload হতো; এখানে `reload()` আগে তালিকা খালি করে আবার পড়ে।
  - **স্টেজ ৫-এ:** `connect(signIn)` = Spotify WebView সাইন-ইন (`sp_dc` ফেরত); `connectSpotify`-এর toast, `askToConnectSpotify/askToDisconnectSpotify` ডায়ালগ, `spotifyUrl`, `ipcMessage` — হুবহু `src/lib/spotify.ts` থেকে। ততদিন `recs.introDone.complete()` কেউ না ডাকলে watcher চালু হবে না (intro UI এটা ডাকবে)।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৩৯ পাস; Rust অপরিবর্তিত (৬০)।

- **স্টেজ ৪-৩c(২১): `android:listDir/storageRoots/diagnostics`** (`FolderBrowse` JVM-টেস্টেড; `AppContainer` অংশ আনকম্পাইল্ড, ডিভাইসে অযাচাই)।
  - `backend/FolderBrowse.kt`, `AppContainer.folderBrowse` (IO থ্রেডে ডাকো), `AppContainer.diagnostics()`।
  - **বিচ্যুতি:** সাজানো Java `Collator` + সংখ্যা-তুলনা (JS `localeCompare`-এর সাথে প্রান্তিক ক্ষেত্রে ভিন্ন হতে পারে; golden নেই)। diagnostics-এ `node/icu` নেই; `rssMb` = PSS।
  - **স্টেজ ৫-এ:** `mobile/FolderBrowser.tsx` Compose-এ; scoped storage-এ `listFiles` কী দেখায় ডিভাইসে যাচাই করো।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ৪০ পাস; Rust অপরিবর্তিত (৬০)।

## স্টেজ ৫ পরিকল্পনা (Compose UI)
নিয়ম: প্রতি ধাপে মূল TSX + `index.css` + `mobile/mobile.css`-এর (২৪৭৬ লাইন) সংশ্লিষ্ট অংশ পড়ো; ফোনে যা দেখা যায় সেটাই হুবহু (ডেস্কটপ-শুধু অংশ বাদ দিতে হলে আগে ব্যবহারকারীকে জিজ্ঞেস করো)। লাইন-সংখ্যা মূলের; বড় ধাপ লাগলে ক, খ-তে ভাঙো। কোনো Compose কোড এখানে কম্পাইল হয় না।
- [x] ৫-০: `App.tsx`, `MobileShell`, `mobile.css` পড়ে ফোনে আসলে কোন view/component রেন্ডার হয় তার ম্যাপ; GitHub Actions বিল্ড চাইতে বলো।
- [x] ৫-১ক: থিম টোকেন যাচাই + আইকন সেট।
- [x] ৫-১খ: `primitives.tsx`-এর মৌলিক অংশ।
- [x] ৫-১গ: `Shelf`, `ShelfScroller`, `Artwork`, `SmoothImg`/`revealWhenDecoded`, `PlayOverlay`, `CardMore` (`Dialog` → ৫-৩)।
- [x] ৫-২: অ্যাপ শেল: `MainActivity`, `MobileShell` (৪৭২), `systemBars`, `tabMemory`, নেভিগেশন (`UiStore`)।
  - [x] ৫-২ক: ফ্রেম, নিচের ট্যাব, tabMemory, Back, থিম/LocalCoverUri।
  - [x] ৫-২খ: MiniPlayer (সোয়াইপ/টান/স্ক্রাব, `m-pulse`, `animate-meta-in`, FitText), `useWarmUpcomingCovers`, `has-mini`।
  - [x] ৫-২গ-১: Drawer (সোয়াইপ) ও QueueSheet-এর ফ্রেম।
  - [x] ৫-২গ-২ক: সার্চ সাজেশন কন্ট্রোলার (`SearchSuggest`)।
  - [x] ৫-২গ-২খ: TopBar ফ্রেম (brand + জীবন্ত EyeLogo, প্রোফাইল বাটন/ProfileAvatar, ছবি-স্টোর), glass blur সিদ্ধান্ত।
  - [x] ৫-২গ-২গ: সার্চ সারি (ফিল্ড + string-wave `searchFx` + Explore কম্পাস + ড্রপডাউন UI `SearchSuggest`-এর ওপর + recent প্যানেল); StreakChip (FireMark অ্যানিমেশন); UpdateChip; MobileShell-এ `TopBar(chips=…, search=…)` জোড়া।
- [ ] ৫-৩: `Toasts`, ডায়ালগ, `ContextMenu` (৪৮০), `MobileMenu`, `PlaylistPicker`, `CreateMenu`, `OfflineBar`।
- [x] ৫-৪: ইন্ট্রো (`intro.css`, `preboot`, intro sound) → `recs.introDone.complete()`।
- [x] ৫-৫ক: onboarding গেট + guest ধাপ (choose/guestname/resume); `avatars`, `ProfileAvatar` আগেই ছিল।
- [x] ৫-৫খ: signup/signin/pickusername/restoring (Google সহ; ACCOUNTS_ENABLED-এর পেছনে), `Field`/`PasswordField`।
- [x] ৫-৬: `TrackList`, `Cards`, `recCards`, `CoverStack/Placeholder/Glow`, `PlaylistThumb/Stack`, `FitText` (আনকম্পাইল্ড; ফাঁক নোটে)।
- [ ] ৫-৭: `HomeView`, `HomeShortcuts`, `QuickPicks`, `StarterShelves`, `YouMayLike`, `PullToRefresh`, `Crate`, `CoverWall`, `coverflow`।
- [ ] ৫-৮: ফোনের `PlayerScreen` (`PlayerBar`/`NowPlaying` ডেস্কটপ-শুধু, বাদ)।
  - [x] ৫-৮ক: `ui/player/PlayerMath.kt` + `PlayerMathTest` (gesture, sheet transform, seek ratio, download %)।
  - [x] ৫-৮খ (ডিভাইসে চলে): `PlayerScreen.kt` শেল: sheet (উঠে .46s cubic(.16,1,.3,1); নামে .3s cubic(.5,0,.9,.45), scale .93, radius 34; settle .42s), header, কভার, title row (♥, shortTitle, add-to-playlist), artwork palette `pageColors`, পরের ২ কভার prewarm, MiniPlayer ট্যাপ/swipe-up থেকে খোলা, BackOrder।
  - [x] ৫-৮গ (CI-তে অযাচাই): `EyeTransport` (transport বোতাম, `skipFx`/`loopFx`, চোখ, seek slider; drag-এ শুধু draw-phase)।
  - [x] ৫-৮ঘ১ (spectrum, Download/EQ chip; CI-তে অযাচাই)
  - [x] ৫-৮ঘ২ (CI-তে অযাচাই): `MobileSpectrum` (+`liveSpectrum.ts`), `EyeExtras` (sleep, lyrics, queue), download/equalizer/more।
- [ ] ৫-৯: `Turntable`, `discs`, `Eye*`, `eye*`, `MobileSpectrum`, `liveSpectrum`, `MeshBackdrop`, `RowLight` (ভিজ্যুয়ালাইজার/অ্যানিমেশন)।
- [ ] ৫-১০ (ক: কিউ প্যানেল, খ: lyrics পেজ হয়েছে, CI-তে অযাচাই; গ: EQ উইন্ডো + About উইন্ডো হয়েছে, CI-তে অযাচাই; ঘ: কিউ reorder হয়েছে, CI-তে অযাচাই; ঙ: Room প্যানেলের accounts-off ভিউ, CI-তে অযাচাই; বাকি: Lobby/InRoom + roomSync): `SyncedLyrics`, `LyricsCenter`, `LyricsTiming`, কিউ/`RightRail`, `EqualizerBoard`।
- [ ] ৫-১১: `SearchView` (৯২০), `searchFx`, `PhoneSearchHome`।
- [ ] ৫-১২: `AlbumView`, `ArtistView`, `AboutBody`, `CollectionHero`, `PlaylistHero`।
- [ ] ৫-১৩: `LibraryView`, `LikedView`, `DownloadsView`, `FolderView`, `PlaylistView`, `libraryFx/Eye/Icons`, drag-reorder।
- [ ] ৫-১৪: `LocalMusicView` (৯৯৪), `FolderBrowser`, media permission, লাইব্রেরি পাস (`androidBridge`-এর seed/art)।
- [ ] ৫-১৫: `ExploreView`, `MoodView`, `PodcastsView`, `PodcastView`।
- [ ] ৫-১৬: `SpotifyView`, `RemotePlaylistView`, `MatchedPlaylistView`, Spotify WebView সাইন-ইন।
- [ ] ৫-১৭: `SettingsView` (১৮১৬; দুই ভাগে), `SettingsIcons`।
- [ ] ৫-১৮: `ReplayView` (১০৮৬), `Streak`।
- [ ] ৫-১৯: `RoomPanel`, `AccountModals` (বন্ধ থাকলেও পোর্ট)।
- [ ] ৫-২০: `swipeNav`, `SwipeArrow`, `buttonFx`, `PanelScrollbar`, `FloatingWindows`, `FileDropOverlay`, `ErrorBoundary`; HANDOFF-এর "স্টেজ ৫-এ" নোট মিলিয়ে চূড়ান্ত audit।

- **ধাপ ৫-০ (ফোনের রেন্ডার ম্যাপ; কোড বদলায়নি)।** `App.tsx`: onboarding (`session.mode`) → না হলে `isAndroid` হলে `MobileShell(panel)`।
  - `panel`: `CoverGlow, SwipeArrow, LyricsCenter (→SyncedLyrics), CurrentView, PanelScrollbar`।
  - `MobileShell`: `MayLikeRunner` (UI নয়), `TopBar (→EyeLogo, Streak), PullToRefresh, MiniPlayer, BottomNav (Home/Local/Search/Library/Menu), Drawer (MobileMenu), QueueSheet (RightRail→Turntable, RoomPanel), PlayerScreen (→EyeTransport, EyeExtras), Dialog, FloatingWindows (→EqualizerBoard), PlaylistPicker, ContextMenu, OfflineBar, Toasts`।
  - views: home, explore, search, library/playlists, playlist, folder, ytplaylist, import/spotify, album, artist, downloads, local, replay, podcast(s), mood, settings।
  - **ফোনে রেন্ডার হয় না (শুধু ডেস্কটপ শাখা):** `Sidebar`, `PlayerBar`, `NowPlaying`, `FileDropOverlay` → পোর্ট লাগবে না; ৫-৮ ও ৫-২০ থেকে বাদ ধরো (ব্যবহারকারীকে জানানো হয়েছে)। কোনো view/অন্য component এদের কিছু ব্যবহার করলে আগে দেখো।

- **ধাপ ৫-১ক (আইকন বিশুদ্ধ অংশ JVM-টেস্টেড; `LucideIcon` Composable আনকম্পাইল্ড, ডিভাইসে অযাচাই)।**
  - `ui/icons/LucideData.kt` **জেনারেটেড** (`tools/golden-generators/gen_icons_lucide.mjs`; lucide-react 0.468.0 রেন্ডার করে মূল অ্যাপের ১১৪টি আইকন)। `ui/icons/LucideIcon.kt`: `LucideIcon(name, size, color, strokeWidth, fill)`। drawable-এর বদলে পাথ-ডেটা, কারণ মূলে আইকনভেদে `strokeWidth`/`fill` বদলায়।
  - টেস্ট `LucideDataTest` (পাথ-ফরম্যাট, মেনুর আইকন-নাম আছে কি না) পাস।
  - থিম: `:root` ও light টোকেন মিলিয়ে দেখা; বাদ থাকা `pageBg/pageOn` যোগ।
  - **পরে মনে রাখো:** `index.css:3850` ও `mobile.css:2400`-এ নির্দিষ্ট আইকনে CSS `stroke-width: 2.4` (সেই ধাপে প্রয়োগ); `--m-gutter: 14px` (৫-২); কাস্টম SVG (Library/Mode/Settings/Spotify আইকন) নিজ নিজ ধাপে।

- **ধাপ ৫-১খ (Compose অংশ আনকম্পাইল্ড, ডিভাইসে অযাচাই; শুধু `CssMath` JVM-টেস্টেড)।**
  - `ui/components/Primitives.kt`: `Page, Btn, IconBtn, Pill, Pills, EmptyState, ErrorState, Skeleton সেট, ExplicitBadge, Switch, EqBars`। `ui/theme/Theme.kt` (`BlutheistTheme`, `LocalColors`, `LocalAppearance`), `ui/Css.kt` (`cssShadow`, `glass`), `ui/CssMath.kt`।
  - CSS ক্রম মনে রাখো: `index.css`-এর কাস্টম ক্লাস Tailwind utilities-এর পরে, তাই `.skeleton`-এর ১০px radius `rounded-*`-কে হারায়।
  - **৫-২-এ জুড়তে হবে:** `BlutheistTheme(Appearance(dark ← settings.themeMode, reduceMotion ← reduceAnimation, reduceBlur ← reduceDynamicBlur, liquidGlass))`; এখনো কোথাও ডাকা হয় না।
  - **ফাঁক/বিচ্যুতি:** `.glass`-এর backdrop blur(20px)+saturate নেই (৫-২-এ TopBar/sheet করার সময় সমাধান, নইলে ব্যবহারকারীকে জানাও); `cssShadow` API ২৮-এর নিচে দেখায় না; touch-এ sticky hover রঙ পোর্ট হয়নি; EqBars দেরির সময় ০.৩৫-এ থাকে (মূলে ১); light থিমের glass inset edge আনুমানিক ১dp border।
  - `ErrorState(detail=…)`: মূলের `__bluLastError` (যেকোনো ব্যর্থ backend কলের বার্তা)-এর নেটিভ উৎস নেই; স্ক্রিনগুলো ব্যতিক্রমের বার্তা পাঠাবে।

- **ধাপ ৫-১গ (Compose অংশ আনকম্পাইল্ড, ডিভাইসে অযাচাই; শুধু `shelfCardWidth` JVM-টেস্টেড)।**
  - `ui/components/Artwork.kt` (`Artwork`, `SmoothImg`, `CoverPlaceholder`, `LocalCoverUri`), `Clef.kt` (মূল থেকে কপি), `Shelf.kt` (`Shelf`, `ShelfScroller` = LazyRow, `CardMore`, `PlayOverlay`), `ui/ShelfMath.kt`। মান ফোনের `mobile.css` থেকে।
  - **৫-২-এ:** `CompositionLocalProvider(LocalCoverUri provides { container.localArt.artUri(it) })`।
  - **৫-৬-এ:** shelf-কার্ডের প্রস্থ `shelfCardWidth(screenWidthDp)`, padding 3, radius 10, লেখা 12.5/11.5sp (`mobile.css:1493-1509`); `CardMore`/`PlayOverlay` কভারের Box-এর কোণে; `PlayOverlay(visible=শেষ ছোঁয়া কার্ড)`।
  - **বিচ্যুতি (ব্যবহারকারীকে জানানো):** `ShelfScroller`-এর hover-তীর আঁকা হয়নি (ডেস্কটপ hover; WebView-এ ট্যাপের পর sticky hover-এ দেখা যেতে পারত) — ব্যবহারকারী চাইলে যোগ করো।
  - কভার ছবি Coil নিজের ক্যাশ/নেটওয়ার্কে আনে।

- **ধাপ ৫-২ক (Compose/wiring আনকম্পাইল্ড, ডিভাইসে অযাচাই)।**
  - `ui/shell/`: `TabMemory.kt` (golden `tabmemory_golden.tsv`, ৬০০০ চাল, `gen_tabmemory.mjs`; UI স্টোর স্টাব, শুধু tabMemory মূল) ও `BackOrder.kt` (preboot `handleBack` ক্রম) — `TabMemoryTest` JVM-এ **পাস**; `ShellNav.kt`, `MobileUi.kt`, `BottomNav.kt`, `MobileShell.kt`।
  - `UiStore`: `onViewChange`, `restoreTab`, `closeLyrics`, `closeRightPanel`, `readViewScroll` এখন var (স্ক্রল-করা স্ক্রিন এলে সেট করতে হবে, ৫-৬/৫-৭)। `AppContainer.shellNav`।
  - `MainActivity`: `BlutheistTheme`, `LocalCoverUri`, সিস্টেম-বার আইকনের রং। `systemBars.ts` (Android <11 বারের রং) দরকার নেই: edge-to-edge-এ অ্যাপই বারের পেছনে আঁকে।
  - **সাময়িক:** পেজ-এলাকা খালি; onboarding/intro গেট নেই (৫-৪/৫-৫), তাই `recs.introDone.complete()` এখনও কেউ ডাকে না। `MayLikeRunner` জোড়া যাচাই করো (৫-২খ)। Back-এ `FOLDER_BROWSER` ৫-১৪-তে; `searchFocused` সার্চ স্ক্রিন সেট করবে।
  - যাচাই: Rust ৬০ পাস (অপরিবর্তিত), সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ১৭টি PASS লাইন।

- **ধাপ ৫-২খ (MiniPlayer; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।**
  - `ui/shell/MiniPlayer.kt` (+`WarmUpcomingCovers`), `ui/components/FitText.kt` (শুধু ১ লাইন `auto`), `ui/MiniMath.kt` (বিশুদ্ধ; `MiniMathTest` JVM-এ পাস; প্রত্যাশিত মান মূল কোড পড়ে হাতে, golden নয়)।
  - বিচ্যুতি/ফাঁক: FitText-এর hover মোড, tooltip, ২-লাইন রূপ নেই (২-লাইন লাগলে ৫-৬-এ যোগ); লাল/হালকা থিমের `--lt-edge` ও art-shadow আনুমানিক/বাদ (light mini-art shadow নেই); shadow এক স্তর।
  - `openContextMenu`-এর x/y = window থেকে **dp** (৫-৩-এর মেনু তা-ই ধরবে)। মেনু/Now Playing স্ক্রিন এখনও আঁকা নেই, তাই ওই দুই বাটনে দৃশ্যমান কিছু হয় না।
  - `has-mini` ক্লাস শুধু Toast/OfflineBar-এর অবস্থান বদলায় → ৫-৩-এ।
  - **বাকি:** `MayLikeRunner` (`useMayLikeEngine`, `mayLike.ts`) কোথাও জোড়া নেই → `MayLike.update` চালানোর অংশ ৫-৭-এ (Home) অবশ্যই।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ১৮টি PASS লাইন; Rust অপরিবর্তিত (৬০)।

- **ধাপ ৫-২গ-১ (Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।**
  - `ui/shell/Drawer.kt`, `QueueSheet.kt`, `ui/DrawerMath.kt` (বিশুদ্ধ; `DrawerMathTest` পাস; হাতে হিসাব করা মান, golden নয়)।
  - ভেতরটা খালি: `MobileMenu` → ৫-৩, `RightRail` → ৫-১০।
  - বিচ্যুতি: sheet-এর shadow এক স্তর; `prefers-reduced-motion` Compose-এর animator scale-এ সামলায় (যাচাই হয়নি)।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ১৯টি PASS লাইন; Rust অপরিবর্তিত (৬০)।

- **ধাপ ৫-২গ-২ক (বিশুদ্ধ, JVM-টেস্টেড; কোথাও জোড়া নেই)।**
  - `ui/shell/SearchSuggest.kt` = TopBar.tsx-এর type-ahead (১৬০ms debounce, seq, ৩০ ক্যাশ, সার্চ-পেজ row দিয়ে ভরাট, তীর/Enter বাছাই, recent প্যানেলের শর্ত)। `SearchSuggestTest` পাস (মূল কোড পড়ে লেখা নিয়ম, golden নয়)।
  - **২গ-তে জোড়া:** `fetch` = `MusicService.getSuggestions(q)`-এর `items` (ব্যর্থ হলে null); `rows` = `RecsHub`-এর `SearchOnce` (`q`,"all"); `merge` = Rust `with_search_rows` (`ytm.rs`; JNI op আছে কি দেখো, `getSuggestions` ভেতরে আগে থেকেই merge করে কি না মিলিয়ে নাও); `isLink` = `Recs.youtubeLink`। scope = Main।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ২০টি PASS লাইন; Rust অপরিবর্তিত (৬০)।

- **ধাপ ৫-২গ-২খ (Compose আনকম্পাইল্ড; বিশুদ্ধ অংশ JVM-টেস্টেড)।**
  - `ui/shell/TopBar.kt`: `.platform-android .m-shell > .chrome-glass.app-drag` গ্রিড মোবাইল CSS থেকে: প্যাডিং ৮/১২/৬ (সার্চ-পেজ না হলে নিচে ৮), ব্যাকগ্রাউন্ড `base/0.97` (ব্লার নেই, সব থিমে), প্রথম সারিতে বাঁয়ে brand (`weight 1`), ডানে chips-slot + প্রোফাইল (`ml-1 mr-2`, gap ৮; খালি chips-box-ও gap ধরে, মূলের মতো), সার্চ সারি `SEARCH_VIEWS = {HOME, SEARCH, EXPLORE}`-এ (নিচে ৮ মার্জিন)। forward/refresh/Home-বাটন/ক্যাপশন বাটন ফোনে লুকানো, তাই আঁকা হয়নি। `MobileShell` এখন `TopBar(container, showSearch)` ডাকে।
  - Brand বাটন = `EyeLogo`(৩৬dp) + wordmark(২৬dp), প্যাডিং ৪/৮, উচ্চতা ৪০; ট্যাপ = `goHome()` (query মোছা, ফোকাস সরানো, Home)। সার্চ ড্রপডাউন/suggest বন্ধ করা ২গ-তে সার্চ সারির সাথে আসবে (`ui.searchQuery` ফাঁকা হলে সারি নিজেই বন্ধ করবে)।
  - `ui/components/EyeLogo.kt` + `EyeBrand.kt` (মূল `eyeBrand.ts` থেকে জেনারেট): আঙুল সরলে চোখের মণি অনুসরণ করে (পুরো স্ক্রিনে `PointerTrail`/`trackPointer`, কিছু consume করে না), পলক (২.৪–৬ সে. পরপর, ২২% দুবার), ৩ সে. একা থাকলে ২৫% সম্ভাবনায় এদিক-ওদিক তাকায়, ট্যাপে বন্ধ→খোলা→লাল মণি ৫ সে., সব easing/সময় মূলের। লুপ শুধু STARTED লাইফসাইকেলে; ফ্রেম-লুপ শুধু নড়লে; Reduce animation মানে। আঁকা `Canvas` draw-phase-এ, recomposition নেই। **সীমা:** ট্যাপ-এলাকা পুরো আয়তক্ষেত্র (মূলে শুধু লোগোর আকার), লাল glow `BlurMaskFilter` দিয়ে আনুমানিক (মূলে CSS drop-shadow)।
  - `ui/components/ProfileAvatar.kt`: ১০টি বিল্ট-ইন ছবি (`res/drawable-nodpi/avatar_*.webp`, মূল assets থেকে), নিজের ছবি (`c:data:image/…` base64), ছবি না থাকলে রঙিন অক্ষর (`AvatarLetter`); প্রোফাইল বাটন = ৪৪dp গোল, পটভূমি `ink-hi/10` (Settings খোলা থাকলে `/16`, ২০০ms), ট্যাপ = `ui.toggleSettings()`। নাম ফোনে লুকানো।
  - `util/AvatarChoices.kt` (বিশুদ্ধ; `lib/avatars.ts`) **golden `avatars_golden.tsv` (৫৩ কেস) + `AvatarChoicesTest` পাস**; `Profile.kt`-এর পুরনো `Avatars` অবজেক্ট এতে মিশে গেছে (`AvatarStore` এখন এটাই ব্যবহার করে; `AppContainer.avatars` যোগ)। জেনারেটর `tools/golden-generators/gen_avatars.mjs`।
  - **বাগ ঠিক:** `data/Profile.kt`-এ `shownName` দুবার ঘোষিত ছিল (Redeclaration — বিল্ডে ভাঙত); একটি সরানো। সব `main` ফাইলে টপ-লেভেল ঘোষণার ডুপ্লিকেট-স্ক্যান চালানো হয়েছে, আর কিছু নেই।
  - **Glass blur সিদ্ধান্ত:** TopBar-এর ব্লার লাগেই না (মোবাইল CSS `backdrop-filter: none`)। বাকি `Modifier.glass`-এ ব্যাকড্রপ-ব্লার Compose-এ সস্তায় হয় না (`RenderEffect` শুধু নিজের কনটেন্ট ঝাপসা করে, পেছনেরটা নয়; `graphicsLayer` ক্যাপচার প্রতি-ফ্রেম ব্যয়বহুল), তাই এখনকার মতো 40% গাঢ় ফিল ও মূলের reduce-blur/noglass রূপ রাখা হয়েছে। এটাই মোবাইলের `html.perf-low`-এর কাছাকাছি; পরিবর্তন চাইলে ব্যবহারকারীকে জিজ্ঞেস করো।
  - **২গ-তে জোড়া:** `TopBar(chips = { UpdateChip; StreakChip }, search = { SearchRow })`। `PullToRefresh`/Toasts ইত্যাদি ৫-৩-এ।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ২১টি PASS লাইন (নতুন: `util.AvatarChoicesTest`); Rust অপরিবর্তিত (৬০)।

- **ধাপ ৫-২গ-২গ-১ (সার্চ সারি; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।**
  - `ui/shell/SearchRow.kt`: ফিল্ড, clear, Explore কম্পাস (ট্যাপ-স্পিন), suggest ড্রপডাউন + recent প্যানেল (`Popup`), long-press = মেনু; `MobileShell`-এ জোড়া। `ytmParse` op 22 = `with_search_rows`।
  - **বাকি (২গ-২):** string-wave (`searchFx.ts` লাইন ২৪–১৭০), `StreakChip`, `UpdateChip`।
  - **বিচ্যুতি/ফাঁক:** menu-light গ্লাইড নেই; মেনুর shadow/gradient আনুমানিক; recent-এর ✕ অদৃশ্য কিন্তু ট্যাপযোগ্য; Back চাপলে ফোকাস/ড্রপডাউন বন্ধ হয় কি না যাচাই হয়নি।
  - যাচাই: Rust ৬০ পাস, সিনট্যাক্স পাস (বিশুদ্ধ Kotlin বদলায়নি; আগে ২১ PASS)।

- **ধাপ ৫-২গ-২গ-২ক (string-wave; সিমুলেশন golden-টেস্টেড, আঁকা/স্পর্শ আনকম্পাইল্ড)।**
  - `ui/shell/StringSim.kt` (+golden `stringwave_golden.tsv`, `gen_stringwave.mjs`), `ui/shell/StringWave.kt` (`Modifier.stringWave`), `SearchRow`-এ জোড়া। প্রতি ফ্রেমে চলে, তাই Kotlin।
  - **ফাঁক:** ফিল্ডের নিচের আলাদা hover/tap zone ও আঙুল-টেনে pluck নেই; caret মাপা আনুমানিক; API<28-এ glow দেখা নাও যেতে পারে।
  - **বাকি (২খ):** `StreakChip` + FireMark (index.css `.streak-chip`/`.fire`, mobile.css ~২২৫৯ light override; দিন = `stats.summary("all")["days"]`, `ReplayFormat.streakNow`), `UpdateChip`; তারপর `TopBar(chips=…)`।

- **ধাপ ৫-২গ-২গ-২খ (chips; পুরো Compose, আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই)।** ৫-২ শেষ।
  - `ui/shell/TopChips.kt`: `StreakChip` + `FireMark` (pop, rock, boil, bob, burst, spark), `UpdateChip` (updates বন্ধ, তাই অদৃশ্য); `MobileShell`-এ `TopBar(chips=…)` জোড়া।
  - **দেখার আছে:** flame-এর আকার/সময় মূলের সাথে ডিভাইসে মেলানো হয়নি; hover রূপ নেই; `ReplayView` এখনো আঁকা নেই, তাই চিপ ট্যাপে খালি পেজ।

- **ধাপ ৫-৩ক-১ (Toasts + OfflineBar; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, টেস্টহীন)।**
  - `ui/shell/Notices.kt`, `MobileShell`-এ জোড়া।
  - **বিচ্যুতি:** টোস্টে blur ফিল্টার/backdrop নেই; ✕ ও pause = কার্ডে ট্যাপ (আবার ট্যাপে ছাড়ে; মূলে sticky hover); shake ও shadow আনুমানিক; light থিমের রূপ আনুমানিক (mobile.css ~১৯৮৫, ২১৮৬ মিলিয়ে দেখো)।
  - **বাকি (৫-৩ক-২):** ডায়ালগ (`components/primitives.tsx`-এর Dialog; `ui.state.dialog`, `closeDialog`)।

- **ধাপ ৫-৩ক-২ (ডায়ালগ; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই — বিশুদ্ধ লজিক নেই)।**
  - `ui/shell/DialogHost.kt` = `primitives.tsx`-এর `Dialog`; `MobileShell`-এ Drawer-এর উপরে, QueueSheet-এর নিচে (z 120)। `Modifier.glassStrong` (`ui/Css.kt`; মেনু/পিকারে পুনর্ব্যবহারযোগ্য)। `Primitives.press` এখন `internal`।
  - আচরণ: fade ২০০ms + pop-in ২২০ms, exit অ্যানিমেশন নেই (মূলেও নেই); স্ক্রিম-ট্যাপ/Back/Escape = বাতিল; Enter/কিবোর্ড Done = নিশ্চিত (multiline-এ Ctrl/Cmd+Enter); body-র newline মূল HTML-এর মতো space হয়।
  - বিচ্যুতি/ফাঁক: ৩px backdrop blur নেই; shadow/inset-edge আনুমানিক; ইনপুট থাকলে ৩০ms পর ফোকাস → কিবোর্ড উঠবে (WebView-এ প্রোগ্রাম্যাটিক ফোকাসে হয়তো উঠত না; ডিভাইসে দেখো); বোতামের hover রূপ নেই।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ২২টি PASS লাইন; Rust অপরিবর্তিত (চালানো হয়নি)।

- **ধাপ ৫-৩খ (ContextMenu; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; শুধু `menuEntries` golden-টেস্টেড)।**
  - `ui/shell/ContextMenuHost.kt` (মেনু, সাবমেনু, subject হেডার, গ্লাইডিং লাইট, বাইরে চাপলে বন্ধ — press আটকায় না), `ui/MenuRows.kt` (+`MenuRowsTest`, golden `menurows_golden.tsv` ৬০০ কেস, `gen_menurows.mjs`)। `MobileShell`-এ সবার উপরে (z 300)।
  - ফোনের CSS (`.platform-android .menu.fixed`): নিচের sheet (৮dp, max ৬৮%, radius 20, row ≥৪৬), তাই x/y/above/alignRight ফোনে ব্যবহার হয় না; `transform:none !important` → শুধু ১৭০ms fade; সাবমেনু আরেকটি sheet।
  - বিচ্যুতি/ফাঁক: subject-এর blur(30px) = ৮×৮ কভার টেনে আঁকা; shadow/inset আনুমানিক; hover রূপ নেই (চাপলে লাইট); হার্ডওয়্যার কিবোর্ডে Up/Down Compose-এর নিজস্ব ফোকাস (wrap/Home/End নেই), বন্ধের পর আগের ফোকাস ফেরে না; `MenuItem.iconClassName` আঁকা হয় না (এখন কেউ দেয় না); সার্চের `Popup`-এর ভেতরের চাপ "বাইরে চাপ" হিসেবে ধরা পড়ে না।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ২৩টি PASS লাইন; Rust অপরিবর্তিত (চালানো হয়নি)।

- **ধাপ ৫-৩গ-১ (MobileMenu + Create; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই)।**
  - `ui/shell/MobileMenu.kt` (Drawer-এ জোড়া; profile, টাইল, Spotify, ফোল্ডার/প্লেলিস্ট lazy, foot, Create pill), `ui/components/LibIcon.kt` (`LibIcon` স্থির রূপ: liked/downloads/local/replay/playlist/folder; `SpotifyIcon`), `ui/components/PlaylistThumb.kt`। `MenuBounds.anchors` + `LocalMenuBounds`: নিজের মেনু-টগল বোতামে চাপলে বাইরে-চাপ ধরা হয় না।
  - **বাকি (ভুলবে না):** "Connect Spotify" বোতাম এখন কিছু করে না → ৫-১৬-এ সাইন-ইন স্ক্রিন + `spotifyHub.connect` জুড়তেই হবে। `LibIcon`-এর তারা/অ্যানিমেশন ও overview/settings/about আইকন ৫-১৩-এ। `warmLazyViews` নেটিভে দরকার নেই।
  - বিচ্যুতি: আঁকা shadow আনুমানিক; drawer-এ local ফোল্ডারের নোট দেখায় না (মূলেও `--lb-cut` সেখানে অসংজ্ঞায়িত; কোড পড়ে অনুমান, ডিভাইসে মিলিয়ে দেখো)।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ২৩টি PASS লাইন; Rust অপরিবর্তিত (চালানো হয়নি)।

- **ধাপ ৫-৩গ-২ (PlaylistPicker; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই)। ৫-৩ শেষ।**
  - `ui/shell/PlaylistPickerHost.kt`; `DialogHost.kt`-এর `ModalFrame` দুটোই ব্যবহার করে; `Btn`-এ `corner` প্যারামিটার যোগ।
  - বিচ্যুতি/ফাঁক: ৩px blur নেই; হার্ডওয়্যার কিবোর্ডে ফোকাস প্যানেলে যায় (মূলে প্রথম checkbox-এ); hover রূপের বদলে চাপলে রং।
  - যাচাই: সিনট্যাক্স পাস; বিশুদ্ধ লজিক বদলায়নি; Rust অপরিবর্তিত।

- **ধাপ ৫-৪ (লঞ্চ ইন্ট্রো; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; `IntroMath` golden-টেস্টেড)।**
  - `ui/IntroMath.kt` (+`IntroMathTest`, `intro_golden.tsv`, `gen_intro.mjs`: মূল `public/intro.js` ভার্চুয়াল ঘড়িতে চালানো), `ui/intro/IntroScreen.kt` (এক Canvas: লোগো/চোখ/রিপল/ওয়ার্ডমার্ক/স্পার্ক/ফ্লেয়ার, তারপর টপবারে গ্লাইড), `ui/intro/IntroTargets.kt`; `res/raw/intro_sound.ogg` (`intro-sound.js`-এর হুবহু বাইট), `drawable-nodpi/blutheist_letters.png`, `blutheist_spark.png`।
  - `MainActivity`: অ্যাপ শেল শো শেষে compose হয়; শেষে `recs.introDone.complete()`; rotation-এ আবার চলে না। থিম prefs `introTheme`।
  - `TopBar`: intro target + light থিমে ব্র্যান্ড invert (আগে বাদ পড়েছিল)।
  - বিচ্যুতি/ফাঁক: লাইভ Web Audio সিন্থ fallback নেই (ogg না বাজলে নীরব); অডিও ফোকাস চাওয়া হয় না; Android-এর সিস্টেম splash (কালো+আইকন) আগে দেখা যাবে, light থিমেও কালো; "Remove animations" = reduced motion; app warm-up = টার্গেট মাপা + ২ ফ্রেম (ছবি decode-এর অপেক্ষা নেই)। টাইমিং/অবস্থান ডিভাইসে মূলের পাশে মিলিয়ে দেখো।
  - যাচাই: সিনট্যাক্স পাস, বিশুদ্ধ Kotlin ২৪টি PASS লাইন; Rust অপরিবর্তিত (চালানো হয়নি)।

- **ধাপ ৫-৬ঘ-২ (Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।** `ui/components/RecCards.kt` (SideCard, MixCard, RadioCard, TrackColumns, EyebrowHeader, homeTrackMenu), `PlaylistStack.kt`; `CoverStack`-এ ⋯ ও Play (শেষ ছোঁয়া কার্ডে)।
  - `RecsHub.sources` যোগ: `PlaybackSources` আগে কোথাও তৈরি হয়নি। Rust নতুন op `pastelIndex` (hash32 একবারই থাকল; `tests/golden_pastel.rs`, Rust ৬১ পাস)। `TrackJson`-এর দুটি private কপি সরিয়ে `data.TrackJson`।
  - Cards-এর পুরনো ফাঁক: ২-লাইন fade/balance ঠিক (`TwoLineTitle`); playAlbum/playPlaylist নিজেই টোস্ট দেয় (নীরব নয়); HomeItem কী (`kind/track/album/artist/playlist`) `ytm.rs`-এর সাথে মেলে (chart shelf দেখা হয়েছে); `tintThumb` মূলের কোনো .tsx পড়ে না। section slide-up `Shelf`-এ আছে।
  - ৫-৭-এ: `RecCards`/`PlaylistStack`/`HomeShelfView` জুড়বে; স্ক্রিন `active` (শেষ ছোঁয়া কার্ড) রাখবে; eyebrow সেকশনে নিজে slide-up দিতে হবে (Shelf নেই)।
  - ফাঁক: কোনো স্ক্রিনে জোড়া নেই; টানা (drag/drop, ফোল্ডারে ফেলা) নেই; artwork hover zoom নেই; display ফন্ট = সিস্টেম ডিফল্ট; side-disc ও shadow আনুমানিক; MediaCard-এর প্রেস বাদে hover পটভূমি নেই।

- **ধাপ ৫-৭ক (আনকম্পাইল্ড, ডিভাইসে অযাচাই, টেস্ট নেই)।** `recs/MayLikeRunner.kt`: `tasteProfileNow(c)` (আগে `Recs.tasteProfile` কেউ ডাকত না) ও `startMayLikeRunner` (`RecsHub.start()`-এ)।
  - ফিক্স: `MayLike.update`-এর `timer.cancel()` চলমান বিল্ডও বাতিল করত; এখন বিল্ড আলাদা job; `onSettled` যোগ।
  - ৫-৭খ+: Home `tasteProfileNow` পুনর্ব্যবহার করে `recs.feed.run(profile)` ডাকবে; `recs.introDone.complete()` কেউ ডাকে কিনা grep করো। সারি পড়বে `recs.mayLike.state.saved.rows`।
  - যাচাই করো: profile ইনপুটের JSON আকার মূল `computeTasteProfile`-এর সাথে golden/হাতে (`artistMeta`, `history`)।

- **ফিক্স (৫-৭ক১, আনকম্পাইল্ড, ডিভাইসে অযাচাই)।** `AppContainer.start()`: প্রতিটি boot ধাপ `safely {}`-তে আলাদা; আগে একটি ব্যতিক্রমে বাকি ধাপ ও session refresh বাদ পড়ত (ফাঁকা পর্দা/ক্র্যাশ)। উপরের পুরনো ফাঁকটি বন্ধ।

- **ধাপ ৫-৭খ১ (HomeView; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; শুধু `HomeMath` golden-টেস্টেড)।**
  - `ui/home/HomeView.kt`, `QuickPicks.kt`, `ui/HomeMath.kt` (+`HomeMathTest`, `home_golden.tsv`, `gen_home.mjs`); `MobileShell`-এ জোড়া (view = HOME)। আছে: greeting, "You may like", Quick picks, sections (yt-shelf, moods, list, card সারি, eyebrow), skeleton, refresh fade, tap গণনা, last-touched, scroll মনে রাখা (`ui.readViewScroll` আগে কেউ দিত না)।
  - `Cards.kt`: `ShelfItemCard` আলাদা (Shelf ও Home একই কার্ড); `Shelf.kt`: `slideUpOnce` (lazy লিস্টে অ্যানিমেশন আবার চলে না)।
  - ৫-৭ক-এর profile JSON ফাঁক: ফিল্ড নাম হাতে মেলানো হয়েছে (skips, hidden, artistMeta, journal); golden/চালিয়ে যাচাই হয়নি।
  - **বাকি (৫-৭খ২):** HomeShortcuts, StarterShelves + starter loader (`lib/recs/starter.ts`; Rust `starterSeeds/Assemble` আছে, Kotlin লোডার নেই → নতুন ইনস্টলে Quick picks খালি থাকতে পারে, চূড়ান্ত QuickPicks `emptyList()`-এর জায়গায় starter.songs), Crate (এখন আঁকা হয় না; `recs.feed.lead`-এর ব্যবহারকারী তখন যাচাই করো), PullToRefresh, CoverWall, coverflow।
  - বিচ্যুতি: tap গণনা section-এর যেকোনো জায়গায় (মূলে শুধু বোতাম); QuickPicks snap Compose-এর নিজস্ব; long-press মেনু সারির মাঝ থেকে।

- **ধাপ ৫-৭খ৩ (HomeShortcuts; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই)।** `ui/home/HomeShortcuts.kt`, HomeView-এ greeting-এর নিচে জোড়া; `RecCards`-এর `gradient` internal।
  - বিচ্যুতি: playlist strip-এর `scroll-snap proximity` নেই; light থিমে রং আলাদা করে মেলানো হয়নি।
  - বাকি (৫-৭খ৪): Crate, PullToRefresh, CoverWall, coverflow।

- **ধাপ ৫-৭খ৪ (Crate; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; `CrateMath` golden-টেস্টেড, ৬০০ কেস)।** `ui/home/Crate.kt`, `ui/CrateMath.kt`, `gen_crate.mjs`; HomeView-এ layout "crate" জোড়া।
  - যাচাই বাকি: perspective (`cameraDistance`) ও `rotationY`-এর দিক, drag বনাম পাতার scroll, zIndex-এর ক্রম, sheen-এর কোণ।
  - বিচ্যুতি: mouse-এর hover/edge-scroll/glare/tilt/wheel/তীর-কী নেই (ট্যাবলেট-মাউসে লাগলে যোগ করো); ছোঁয়ার পর drift থামে ও Play দেখায় (মূলের sticky hover); shadow আনুমানিক; Play↔Pause আইকনের ঘূর্ণন-অ্যানিমেশন নেই; intro-র সময় পুরোনো `dealt` থাকলে আবার চলে না।
  - বাকি (৫-৭খ৫): PullToRefresh, CoverWall (onboarding), `recs.feed.lead` যাচাই।

- **ধাপ ৫-৭খ৫ (PullToRefresh; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই)।** `ui/shell/PullToRefresh.kt`; `MobileShell`-এ Home মোড়ানো, `viewReloadNonce`-এ view নতুন করে তৈরি।
  - এখন শুধু Home-এ। নতুন স্ক্রিন যোগ করলে তাকেও `PullToRefresh { key(reload) { ... } }`-এর ভেতরে রাখো।
  - যাচাই বাকি: nested scroll ও overscroll-এর আচরণ; আড়াআড়ি swipe-এ টান শুরু হয় কিনা।
  - বাকি (৫-৭খ৬): CoverWall (onboarding), Crate-এর ফাঁক, `recs.feed.lead` যাচাই।

- **ধাপ ৫-৭খ৬ক (CoverWall-এর ডেটা ও গতি; UI নেই; `WallMath.step` golden-টেস্টেড, ৫০০ ফ্রেম)।** `ui/CoverDrum.kt` (gen_wall.mjs থেকে), `ui/WallMath.kt`, `WallMathTest`।
  - **এখনো কোথাও জোড়া নয়।** ৫-৭খ৬খ: `CoverWall` composable (`components/CoverWall.tsx` + index.css `.ob-wall*`, `.ob-stage*`, `.ob-light*`; turn গণনা, busy=restoring), `OnboardingScreen`-এ জোড়া।
  - ৬খ-তে: drag-এর `PULL=1.1`, `FLING_MAX=3200`, ৯০ms থেমে ছাড়লে fling নয়; ৫২০০ms পরপর আলো; শুরুর off = -((i*0.137+0.08)%1)*width; MID=5।

- **ধাপ ৫-৭খ৬খ (CoverWall UI, onboarding-এ জোড়া; Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই, নতুন টেস্ট নেই)।** `ui/onboarding/CoverWall.kt`; `OnboardingScreen`-এ turn গণনা ও `wallDrag`।
  - যাচাই বাকি: rotation-এর ক্রম/দিক ও perspective, সারি বাছাই (আনুমানিক, y থেকে), drag-এর গতি, scroll-এর সাথে সংঘাত, ৪K না হলেও কম RAM-এ ~১২০টি ছবির চাপ।
  - বিচ্যুতি: নিচের ৪px backdrop blur ও তার mask নেই; app background-এ থাকলে আলোর টাইমার থামানো হয় না; perf-low/mid-এ সারি কমানো নেই; কভার আগে থেকে warm করা (`warmDrum`) নেই।
  - উপরের ৬ক-র "জোড়া নয়" আর প্রযোজ্য নয়।

- **বিল্ড-ফিক্স ১ (৫-৭খ৬খ১)।** প্রথম GitHub Actions রান `setup-android@v3`-এ থেমেছিল (`sdkmanager tools` আর নেই)। workflow: checkout@v7, setup-java@v6, setup-android@v4 (`packages: platform-tools`), setup-gradle@v6 (`cache-provider: basic`), upload-artifact@v7; `native` শাখায় push করলে debug বিল্ড। Kotlin/Compose এখনো একবারও কম্পাইল হয়নি।

- **বিল্ড-ফিক্স ২।** রান ২: Rust টেস্ট ও cargo-ndk পাস; `checkDebugAarMetadata` ফেল, কারণ `gradle.properties` ছিল না (`android.useAndroidX=true`)। যোগ হয়েছে; Gradle 8.14.3 (AGP 8.7.3 অপরিবর্তিত)। Kotlin/Compose এখনো কম্পাইল হয়নি।

- **বিল্ড-ফিক্স ৩।** রান ৩ `compileDebugKotlin`-এ থামে; ঠিক হয়েছে: AppContainer (`@UnstableApi` delegate), AudioEngine.eqSet, Downloads (nullable body), LyricsParser ও DeletionSync (import), Settings (ডুপ্লিকেট `jsRound`), Spotify.query, CoverStack (`maxWidth`)। বিশুদ্ধ টেস্ট ২৯ পাস। ডিভাইস বিল্ড এখনো অযাচাই।

- **বিল্ড-ফিক্স ৪।** রান ৪: KSP plugin ডাউনলোড ব্যর্থ (আগের রানে একই সংস্করণ নেমেছিল; কোডের ভুল নয়)। workflow-এ `gradle help` পুনঃচেষ্টার ধাপ যোগ। ফিক্স ৩-এর Kotlin বদল এখনো CI-তে কম্পাইল হয়নি।

- **বিল্ড-ফিক্স ৫।** রান ৫: ফিক্স ৩-এর পর Kotlin frontend পাস; JVM নাম-সংঘর্ষ `MusicService.discoveryGlobal` (`private set`)। Rust warning (`Field::Int`-এর অব্যবহৃত মান) সরানো; Rust ৬১ পাস, warning ০।

- **প্রথম ডিভাইস টেস্ট (রান ৬, APK বিল্ড পাস)।** চলছে: Home (dark/light), সার্চ সাজেশন ও প্লে, লক-স্ক্রিন কন্ট্রোল, মেনু, playlist তৈরি, like, download। ফাঁকা (এখনো পোর্ট হয়নি): সার্চ ফল (৫-১১; পেস্ট করা লিঙ্কও), Library/Downloads (৫-১৩), Local (৫-১৪), Explore (৫-১৫), Settings (৫-১৭), Encore (৫-১৮); ফুল-স্ক্রিন প্লেয়ার (৫-৮)। CoverWall, Crate, pull-to-refresh সম্পর্কে ব্যবহারকারী কিছু জানাননি।
  - **বিল্ড-ফিক্স ৬:** `compileDebugUnitTestKotlin` ফেল করেছিল (LocalScanTest constructor, MusicServiceTest `resetSession`); ঠিক হয়েছে, টেস্ট চালিয়ে যাচাই হয়নি। পরের ধাপ (৫-৮) ব্যবহারকারী এই বিল্ড দেখার পর।

- **বিল্ড-ফিক্স ৭ ।** রান ৭: APK পাস; unit test ১৭২টির ৬টি ফেল → ঠিক করা: `LyricsEngine.takeInPriorityOrder` (আসল বাগ: ConcurrentHashMap-এ null), `LocalLibraryTest`-এর ভুল প্রত্যাশা (মূল অ্যাপও Recordings ফোল্ডার রাখে), `DownloadsTest` non-void মেথড। **CI-তে অযাচাই।** `DownloadsTest` আগে কখনো চলেনি, তার অন্য টেস্টে নতুন ব্যর্থতা বের হতে পারে।

- **বিল্ড-ফিক্স ৮।** রান ৮: APK পাস; ১৮০ টেস্টের ১টি ফেল (`cancelRemovesPartAndEmits`)। আসল বাগ: cancel-এর পর catch ব্লকে `withContext(NonCancellable + IO)` থেকে ফিরতেই CancellationException, তাই `state.remove` ও "cancelled" ইভেন্ট বাদ যেত (ডাউনলোড চিরকাল "running")। `Downloads.runDownload`-এর cleanup ও চূড়ান্ত অংশ এখন এক NonCancellable ব্লকে। warning সরানো: PlaybackController-এর বাড়তি null চেক, Backup opt-in, LocalLifecycleOwner import, NestedScrollSource.UserInput, অকার্যকর `-opt-in=UnstableApi` ফ্ল্যাগ। যাচাই: cancel দৃশ্য JVM হারনেসে (okhttp 3.13, coroutines 1.6.4, নকল সার্ভার) আগে ৩৯/৪০ আটকাত, এখন ৬০/৬০ পাস; বিশুদ্ধ টেস্ট ও সিনট্যাক্স পাস। **CI-তে অযাচাই।** sdkmanager deprecation নোটিশ বাকি (CI টুলের)।

- **ধাপ ৫-৮ক।** রান ৯ (বিল্ড-ফিক্স ৮): বিল্ড সফল, Kotlin warning নেই। `PlayerMath` যোগ হয়েছে, **এখনো কোনো UI-তে জোড়া নয়** (৫-৮খ/গ-তে ব্যবহার হবে)। `MiniPlayer` এখনো ফুল প্লেয়ার খোলে না। বিশুদ্ধ Kotlin ৩০ PASS, সিনট্যাক্স পাস; CI-তে অযাচাই। Rust বদলায়নি।

- **ধাপ ৫-৮খ।** `ui/player/PlayerScreen.kt`: sheet (উঠা/নামা/settle, টেনে বন্ধ, কভার swipe-এ next/prev), header, কভার, title row, palette ব্যাকগ্রাউন্ড; `MobileShell`-এ জোড়া, তাই MiniPlayer-এর ট্যাপ/swipe-up এখন প্লেয়ার খোলে। কভার prewarm আগেই `WarmUpcomingCovers`-এ। **শুধু সিনট্যাক্স চেক পাস; Compose কম্পাইল ও ডিভাইস অযাচাই।** ফাঁক: প্লেয়ারে এখনো play/pause, seek, spectrum, chips, extras নেই (৫-৮গ, ঘ); title-এ display ফন্ট নেই (অ্যাপের বাকি অংশের মতো system); `max-height:640px` media rule (mobile.css) মেলানো হয়নি, ৫-৮ঘ-তে দেখো।

- **ধাপ ৫-৮গ।** ৫-৮খ CI-তে পাস ও ফোনে চলেছে (স্ক্রিনশট)। ফিক্স: প্লেয়ারের পিছনে Home ভেসে থাকত, এখন sheet-এর পিছনে shell রং। `ui/player/EyeTransport.kt`: shuffle/prev/চোখ/next/repeat, `skipFx`/`loopFx`, blink, loading pulse, seek bar (buffered, sparkle knob, tick)। চোখের pointer-follow মূলেও mouse-only, তাই নেই। **শুধু সিনট্যাক্স + বিশুদ্ধ টেস্ট; Compose ও ডিভাইস অযাচাই** (3D tilt-এর cameraDistance ও ক্ষুদ্র অ্যানিমেশন ডিভাইসে মিলিয়ে দেখো)।

- **ধাপ ৫-৮ঘ১।** `MobileSpectrum.kt` (নিজস্ব PCM tap, মাইক পারমিশন নেই; Rust FFT ৫০ms-এ একবার, seek টানার সময় থামে) ও `PlayerChips.kt` (Download + অগ্রগতি, Equalizer)। **অস্থায়ী:** Equalizer চাপলে "not ready" toast, EQ প্যানেল পোর্ট হলে `openFloating(Floating.EQ)` দাও ও toast সরাও। ফাঁক: perf-lite-এ ৩০fps tier নেই (অ্যাপে perf tier-ই পোর্ট হয়নি)। বাকি ঘ২: `EyeExtras` (ফোনে কোন বোতাম দেখায় মূল CSS মিলিয়ে নাও: sleep, lyrics, queue, room, volume...), `max-height:640px` rule। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**

- **ধাপ ৫-৮ঘ২।** `ui/player/EyeExtras.kt`: sleep timer (মেনু, Custom ডায়ালগ, বাকি সময়), lyrics, queue, room। অ্যানিমেশন হুবহু। `EyeTransport`-এর কিছু helper এখন `internal`। **অস্থায়ী:** Lyrics চাপলে "not ready" toast (lyrics view পোর্ট হলে `ui.toggleLyrics()` দাও); Queue/Room খোলে কিন্তু ভিতর ফাঁকা (ধাপ ৫-১০)। **৫-৮-এর বাকি ফাঁক:** `max-height:640px` media rule (ছোট পর্দা), EQ প্যানেল, perf-lite। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**

- **ধাপ ৫-১০ক।** `ui/shell/QueuePanel.kt`: Queue / Recently played ট্যাব, Now playing, Up next (Clear, AutoPlay switch), remove / like / don't-play, AutoPlay নোট, hold-মেনু। **বাকি:** hold করে টেনে ক্রম বদল (`useSortable`; `player.moveUpcoming` তৈরি আছে), drop-to-queue ডেস্কটপ-ধরনের, Room প্যানেল। **শুধু সিনট্যাক্স চেক; Compose/ডিভাইস অযাচাই।** এরপর ৫-১০খ lyrics, ৫-১০গ EQ, তারপর ৫-৯-এর বাকি।

- **ধাপ ৫-১০খ (নেক্সট সেশন এখান থেকে: ৫-১০গ EQ)।** `ui/shell/LyricsCenter.kt` (palette পটভূমি, বন্ধ, timing −/+), `ui/shell/LyricsView.kt` (loading/নেই/plain/synced, depth+blur, glide, karaoke sweep draw-phase-এ, gap ডট, romanize, seek), `lyrics/LyricsViewMath.kt` + টেস্ট, `lyrics/LyricsRequests.kt` (prefetch)। Lyrics বোতাম এখন `ui.toggleLyrics()`। **জানা ফারাক:** Android 12-এর নিচে অস্পষ্ট লাইনে blur হয় না (opacity/scale থাকে); fullscreen `hero` মাপ ও `[` `]` কি ডেস্কটপের, ফোনে নেই। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**

- **ধাপ ৫-১০গ (নেক্সট সেশন এখান থেকে: queue reorder)।** `ui/components/EqualizerBoard.kt` (preset চিপ, নিজের preset save/rename/update/delete, ১০ ব্যান্ড, double-tap = ০, Prevent clipping; Settings-এও এটাই ব্যবহার করবে), `ui/shell/FloatingWindows.kt` (EQ ও About), `audio/EqBoard.kt` + `EqScale.gainAt` + `EqBoardTest`। Equalizer চিপের "not ready" toast সরানো; মেনুর About আগে কিছু খুলত না, এখন খোলে। **ইচ্ছাকৃত ফারাক:** মূলে "Save as preset" ডায়ালগ (z120) EQ উইন্ডোর (z190) পিছনে পড়ে; নেটিভে ডায়ালগ উপরে। **বাকি:** Avatar উইন্ডো (Settings ধাপে)। "Prevent clipping" নেটিভ EQ-তে কাজ করে না (মূল ফোন-অ্যাপেও native EQ-তে তাই)। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**

- **ধাপ ৫-১০ঘ (নেক্সট সেশন এখান থেকে: Room প্যানেল)।** `ui/shell/QueuePanel.kt`-এ কিউ reorder (`useSortable` পোর্ট): ৪০০ms hold → সারি ওঠে, আঙুলের সাথে চলে, বাকিরা সরে, ১৮০ms-এ বসে `player.moveUpcoming`; ধারে গেলে auto-scroll; না নড়িয়ে ছাড়লে মেনু। নিজের গান ও AutoPlay আলাদা গ্রুপ। `QueueDragMath.kt` + টেস্ট। **ফারাক:** Alt+↑/↓ কিবোর্ড সরানো নেই (ফোনে কিবোর্ড নেই)। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই** (ডিভাইসে দেখো: sheet-এর ভিতরে gesture, auto-scroll, মেনু)।

- **ধাপ ৫-১০ঙ (নেক্সট সেশন এখান থেকে: ৫-৯-এর বাকি, তারপর ৫-১১)।** `ui/shell/RoomPanel.kt` + `QueueSheet.kt`: Room বোতামে আগে ফাঁকা শিট খুলত, এখন মূলের accounts-off বার্তা। **বাদ নয়, বাকি (ভুলো না):** `Lobby`/`InRoom` UI (`components/RoomPanel.tsx`) ও `lib/roomSync.ts` + `stores/room.ts`-এর start/join/leave (Kotlin-এ `updateRoom`/`onRoomChange` কেউ ডাকে না), invite লিঙ্ক নেওয়া (`takeRoomInvite`)। ACCOUNTS_ENABLED চালুর আগে লাগবে। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**

- **ধাপ ৫-১১ক (নেক্সট সেশন এখান থেকে: ৫-১১খ)।** `ui/search/SearchView.kt` + `SearchSections.kt` (টেস্ট সহ), `MobileShell.kt`; `Pills`-এ `height` param (সার্চ চিপ ৩৬dp)। চিপ, সেকশন, গান/অ্যালবাম/আর্টিস্ট/playlist সারি, paging, loading/error/empty, reconnect-এ retry।
  **৫-১১খ (বাকি, বাদ নয়):** `TopResultCard`/`TopBrowseCard` (এখন "Top result" সাধারণ সারি), `RecentlyOpened`, `RecentSearches`, `PhoneSearchHome`, পেস্ট করা লিঙ্ক (`LinkResult`), চিপ-সারির sticky ও slide-up, ফলের fade-in, চিপের পাশের spinner, `tintHover`, `.platform-android` CSS-এর সাথে gutter/মাপ মিলিয়ে দেখা (১৪dp ধরা হয়েছে, যাচাই হয়নি)। `searchFx` আলাদা।
  **জানা:** artist/album/playlist সারি ট্যাপ করলে পেজ ফাঁকা (৫-১২ হয়নি), Back কাজ করে। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**

- **ধাপ ৫-১১খ।** `ui/search/SearchRecents.kt` (`RecentlyOpened`, `RecentSearches`: দুই সারি swipe, hold-মেনু, remove, Clear all) + `RecentColumns.kt` (টেস্ট সহ)।
  **৫-১১গ (বাকি, বাদ নয়):** `TopResultCard`/`TopBrowseCard`, `PhoneSearchHome`, পেস্ট করা লিঙ্ক (`LinkResult`), চিপ sticky/slide-up, ফলের fade-in ও spinner, `tintHover`, recents-এর slide-up ও scroll-snap, light থিমের `--lt-edge/--lt-shadow` হুবহু মিলানো। **সিনট্যাক্স + বিশুদ্ধ টেস্ট পাস; Compose/ডিভাইস অযাচাই।**
- **ধাপ ৫-১১গ।** `ui/search/TopCards.kt` (`TopSongCard`, `TopBrowseCard`) `SearchView.kt`-এ জোড়া; গান আগে, না থাকলে artist/album/playlist কার্ড (শুধু All ফিল্টারে); "top" সারি কোনো সেকশনে আর আসে না।
  - Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; সিনট্যাক্স ও বিশুদ্ধ টেস্ট পাস।
  - বাকি ৫-১১ঘ: PhoneSearchHome, পেস্ট করা YouTube লিঙ্ক (LinkResult), chip sticky/slide-up, ফল fade-in ও spinner, tintHover, recents slide-up/scroll-snap, light থিমে edge/shadow।
- **ধাপ ৫-১১ঘ (নেক্সট সেশন এখান থেকে: ৫-১১ঙ)।** `ui/search/LinkResult.kt` (পেস্ট করা YouTube লিঙ্ক: গান ও playlist), `SearchView.kt` এখন লিঙ্ক হলে `LinkResult`, নইলে `SearchResults`; `TopCards.OutlineButton` internal।
  - Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; সিনট্যাক্স ও বিশুদ্ধ টেস্ট পাস।
  - বাকি ৫-১১ঙ: PhoneSearchHome (`mobile/PhoneSearchHome.tsx`), chip sticky/slide-up, ফল fade-in ও spinner, LinkResult-এর slide-up, tintHover, recents slide-up/scroll-snap, light থিমে edge/shadow।
- **বিল্ড-ফিক্স ৯ (step5-11d CI)।** একটিই এরর: `ui/shell/QueuePanel.kt` 454 `Color` import ছিল না। যোগ করা হয়েছে; আবার CI চালাতে হবে (zip: step5-11d-fix1)।
- **ধাপ ৫-১১ঙ।** বিল্ড-ফিক্স ৯-এর পর ব্যবহারকারী জানিয়েছেন সার্চ ডিভাইসে ঠিক চলছে। `ui/search/PhoneSearchHome.kt`: Popular right now (liked ৬ + starter, ২৪) + Browse all টাইল; `SearchView` খালি query-তে recents-এর নিচে দেখায় (পুরনো EmptyState বাদ, মূলেও ফোনে লুকানো)।
  - Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; সিনট্যাক্স ও বিশুদ্ধ টেস্ট পাস।
  - **অস্থায়ী:** টাইল চাপলে নাম দিয়ে সার্চ হয়; মূলে category পেজে (`mood` view) যায়। ৫-১৫-এ MoodView হলে `navigate(View(MOOD, params))` করো। mood cover ডিস্কে ক্যাশ হয় না (`exploreCovers.ts`, ৫-১৫)।
  - ৫-১১-এর বাকি অ্যানিমেশন (৫-২০ audit-এ): chip sticky/slide-up, ফল fade-in ও spinner, LinkResult slide-up, tintHover, recents slide-up/scroll-snap, light থিমে edge/shadow।
- **ধাপ ৫-১২ক।** `ui/collection/AlbumView.kt` (hero, Shuffle/Play/⋯, About More/Less, ট্র্যাক সারি), `MobileShell`-এ `ALBUM` view জোড়া।
  - Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; সিনট্যাক্স ও বিশুদ্ধ টেস্ট পাস।
  - বাকি ৫-১২খ: `views/ArtistView.tsx` + `components/AboutBody.tsx` (ARTIST view এখনো ফাঁকা, album-এর "Go to artist"-ও সেখানে যায়)। এরপর `CollectionHero`/`PlaylistHero` (YTPLAYLIST ৫-১৬-এ)।
- **ধাপ ৫-১৩গ (নেক্সট সেশন এখান থেকে: ৫-১৪ Local)।** `ui/library/PlaylistView.kt`; `TrackRow`-এ `height` প্যারাম। **CI/ডিভাইসে অযাচাই।**
  - বাকি ফাঁক (৫-১৪-এর আগে দেখো): playlist সারি drag-reorder (এখন মেনুর Move up/down); "Search for songs" Search পেজে যায় কিন্তু ফিল্ড focus হয় না (মূলে Home + focus); `useWarmTracks` জোড়া হয়েছে (playlist পেজ; folder-এ মূলেও নেই); playlist কভার warm; `TrackList` light রং।
- **ধাপ ৫-১৪ক (নেক্সট সেশন এখান থেকে: ৫-১৪খ)।** `ui/library/LocalView.kt`: permission, MediaStore seed, scan, rescan, সব গান title ক্রমে। **CI/ডিভাইসে অযাচাই।**
  - সাময়িক ভিন্নতা: মূলে প্রথমে ফোল্ডার কার্ড + "All songs"; এখন সরাসরি গান তালিকা।
  - বাকি: ১৪খ (কার্ড, ট্যাব, sort, search, facts-এ scannedLabel/leftOut, "Delete from phone" মেনু, খালি scan-এ পুনরায় চেষ্টা, `looksLost` পাহারা); ১৪গ (`FolderBrowser`, ফোল্ডার যোগ/rename/remove, opened ফাইল)।
  - ৫-১৪ক২: cover pass জোড়া হয়েছে (scan-এর পরে; মূলে scan-এর পাশাপাশি চলে)।
- **ধাপ ৫-১৪খ (নেক্সট সেশন এখান থেকে: ৫-১৪গ)।** `LocalView.kt` + `LocalListing.kt` (golden): ফোনের "All songs" পেজ (মূলে ফোনে `!rawParam → ALL`, তাই ফোল্ডার কার্ড তালিকা ফোনে নেই; আগের ৫-১৪ক নোট ভুল ছিল), hero facts (length, scanned, top artist, leftOut), Songs/Albums/Artists, Title/Artist sort, search, ডাউনলোড মেশানো, "Delete from phone", খালি scan আবার চেষ্টা, looksLost, ফিরে এলে re-check, Allow → Settings। **CI/ডিভাইসে অযাচাই।**
  - ভিন্নতা: Delete-এ `MANAGE_EXTERNAL_STORAGE` নেই (বাড়তি পারমিশন নয়); API 30+ এ অ্যাপ ডায়ালগের পর Android-ও প্রতিবার জিজ্ঞেস করে, তাই মূলের "One-time setup" ডায়ালগ নেই।
  - বাকি ১৪গ: opened files (Open with) পেজ ও "Remove from Opened files"; খালি লাইব্রেরির "Play your own files" + folder picker, ফোল্ডার যোগ/rename/remove, `FolderBrowser` (আগে মূলে ফোনে কোনটা পৌঁছানো যায় মেলাও)। অ্যানিমেশন (spinner, FitText ছাড়া hover) ৫-২০।
- **ধাপ ৫-১৪গ (নেক্সট সেশন এখান থেকে: ৫-১৩ ফাঁক, তারপর ৫-১৫ Explore)।** `FolderBrowserSheet.kt` (mobile/FolderBrowser.tsx) + `LocalView`-এ "Play your own files" খালি অবস্থা ও folder import। ৫-১৪ক/খ CI পাস (লগ logs_140503190313); ৫-১৪গ **CI/ডিভাইসে অযাচাই।**
  - ফোল্ডার কার্ড, rename/remove, "Add folders", Opened files পেজ ফোনে পৌঁছানো যায় না (মূলে `!rawParam → ALL`), তাই পোর্ট হয়নি। Open with দিয়ে প্লে আগে থেকেই জোড়া। Settings-এর folder picker (৫-১৭) এই sheet পুনর্ব্যবহার করবে।
- **ধাপ ৫-১৩ঘ (নেক্সট সেশন এখান থেকে: ৫-১৫ Explore)।** ৫-১৩ ফাঁক: playlist-এর "Search for songs" এখন Home + সার্চ ফিল্ড focus (`MobileUi.searchWanted`); `TrackRow`-এর চলমান সারি `--tw` (`c.tint`) রঙে। সিনট্যাক্স পাস; **CI/ডিভাইসে অযাচাই।**
  - বাকি: playlist সারি drag-reorder (এখন মেনুর Move up/down) ও folder drag-drop; মূলে HTML5 drag, ফোনে আদৌ কাজ করে কি না অযাচাই, ব্যবহারকারীকে জিজ্ঞেস করা হয়েছে।
- **ধাপ ৫-১৬খ (নেক্সট সেশন এখান থেকে: PodcastsView/PodcastView, তারপর ৫-১৬-এর বাকি: Spotify ইত্যাদি)।** টুলচেইন: Gradle 9.8.1, AGP 9.4.1 (built-in Kotlin, `kotlin-android` প্লাগইন বাদ), Kotlin 2.5.0, KSP 2.3.15, build-tools 36 (ব্যবহারকারীর অনুরোধ: "out of date" নোটিশ)। **এখানে যাচাই অসম্ভব, CI-ই প্রথম।** CI ফেল করলে লগ দেখে ঠিক করো; পিছিয়ে যাওয়ার জন্য `step5-16a` zip = একই কোড, পুরনো টুলচেইন। Room এখনো কোনো @Entity নেই। লোকাল টেস্ট স্ক্রিপ্ট kotlinc 2.1.0-ই ব্যবহার করে।
- **ধাপ ৫-১৬ক (ডিভাইস ফিডব্যাক)।** ১) `ui/collection/RemotePlaylistView.kt` + `YTPLAYLIST` route (Home-এর playlist চাপলে ফাঁকা পেজ আসত; পোর্ট হয়নি ছিল)। ২) MoodView "Up first" এখন এক কলাম (ব্যবহারকারীর অনুরোধ; মূলে দুই কলামে নাম অদৃশ্য)। ৩) Turntable deck 0.65 গুণ, ডানে 45dp (label লেখার উপর পড়ত)। সিনট্যাক্স পাস; **CI/ডিভাইসে অযাচাই।** ৫-১৫গ CI পাস (logs_140697603263)।
  - এখনো ফাঁকা route: SETTINGS, REPLAY, PODCAST(S), IMPORT, SPOTIFY।
- **ধাপ ৫-১৫গ (নেক্সট সেশন এখান থেকে: ৫-১৬)।** `ui/explore/{MoodView,MoodData,Turntable}.kt`; `ViewName.MOOD` route; Explore কার্ড, banner ও সার্চ টাইল এখন `openMood`-এ যায়। mix = `Recs.buildMix` (Rust)। সিনট্যাক্স পাস; **CI/ডিভাইসে অযাচাই।** (৫-১৫-এর `PodcastsView`, `PodcastView` এখনো বাকি।)
  - ব্যবহারকারীকে জিজ্ঞাস্য: মূল CSS-এ ফোনেও "Up first" দুই কলাম, হিসাবে গানের নামের জায়গা প্রায় থাকে না। হুবহু রাখা হয়েছে; অনুমতি পেলে ফোনে এক কলাম (`MoodView.kt`-এর upTitle-এর নিচের Row)।
  - ভিন্নতা: album নাম FitText-এর বদলে ২ লাইন ellipsis; header-এর radial আভা ellipse নয় বৃত্ত।
- **ধাপ ৫-১৫খ (নেক্সট সেশন এখান থেকে: ৫-১৫গ)।** `ui/explore/MoodArt.kt` (`moodCovers`, `SleeveArt`, `CoverFan`, `coverEnter`), `ExploreView`-এ featured banner ও কার্ডের sleeve। কভার এখন `covers/ExploreCovers` (ডিস্কে ৭ দিন) থেকে, সার্চ টাইলও তাই। সিনট্যাক্স ও বিশুদ্ধ Kotlin ৩৬ PASS; **CI/ডিভাইসে অযাচাই।**
  - সাময়িক: কার্ড ও banner চাপলে নাম দিয়ে সার্চ (MoodView এলে সেখানে)।
  - Podcasts কার্ড মূল কোডে নেই (শুধু পুরনো doc-comment), তাই বানানো হয়নি।
  - ভিন্নতা: কভার লোড ব্যর্থ হলে একবার আবার চায়; দ্বিতীয়বার ব্যর্থ হলে মূলের মতো লুকায় না, placeholder দেখায়।
- **ধাপ ৫-১৫ক (নেক্সট সেশন এখান থেকে: ৫-১৫খ)।** `ui/explore/ExploreView.kt` (header, section, category কার্ড), `MobileShell`-এ `EXPLORE`; `PhoneSearchHome`-এর `Mood` (+section) পুনর্ব্যবহার। সিনট্যাক্স পাস; **CI/ডিভাইসে অযাচাই।**
  - সাময়িক: কার্ড চাপলে নাম দিয়ে সার্চ; radial আভা বৃত্ত (মূলে ellipse)।
  - বাকি: ৫-১৫খ featured banner + sleeve/record কভার (`SleeveArt`, `exploreCovers.ts` ডিস্ক ক্যাশ), Podcasts কার্ড (মূল কোডে আছে কি না মেলাও); ৫-১৫গ `MoodView.tsx` (২৬৬ লাইন), তারপর সার্চ টাইল ও কার্ড সেখানে যাবে।
- **৫-১৪ পরিকল্পনা ।** ১৪ক: MediaStore permission + scan + গান তালিকা ও hero; ১৪খ: ট্যাব (album/artist/folder), sort, search; ১৪গ: `FolderBrowser`, ফোল্ডার যোগ/rename/remove, opened ফাইল। প্রতিটি ভাগ জোড়া অবস্থায় দাও।
- **ধাপ ৫-১৩খ ।** `ui/library/FolderView.kt`; `stackRows`/`Entry`/`playlistEntry` internal। **CI/ডিভাইসে অযাচাই।**
  - ৫-১৩গ: `PlaylistView` (`PlaylistHero`), `TrackList` light রং, drag-reorder। playlist পেজ এখনো ফাঁকা।
  - ফাঁক: folder পেজে playlist/album drag-drop ও drop highlight নেই।
- **ধাপ ৫-১৩ক ।** `ui/library/{LibraryView,LikedView,DownloadsView,WallHero}.kt`, `ui/components/Sleeve.kt`; `Artwork`-এ `sleeve:` ও `onFail`; `CreatePill` এখন internal ও ভাগ করা। **CI/ডিভাইসে অযাচাই।**
  - ৫-১৩খ: `FolderView`, `PlaylistView` (`PlaylistHero`), `TrackList` light রং, drag-reorder। এখন folder/playlist কার্ড চাপলে পেজ ফাঁকা।
  - ইচ্ছাকৃত ভিন্নতা: Downloads সারিতে status শিল্পীর নিচে (মূলের ১৭৬px কলামে ফোনে title-এর জায়গা থাকে না) — ব্যবহারকারীর সম্মতি বাকি।
  - ফাঁক: Downloads-এর "Open folder" শুধু error toast দেয়; hero-তে cover-glow-grain নেই; অ্যানিমেশন `titleStep` ছাড়া hover নেই; folder-এ drag/drop, Spotify shelf (৫-১৬), rowLight নেই।
- **ধাপ ৫-১২খ ।** `ui/collection/ArtistView.kt` (hero, stat chips, Shuffle/Play/⋯ follow, About, Top songs, shelves), ভাগ করা অংশ `CollectionParts.kt` (`CollectionHero`, `HeroActions`, `AboutSection`, `tap`), `MobileShell`-এ `ARTIST` view।
  - Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; সিনট্যাক্স ও বিশুদ্ধ টেস্ট পাস।
  - বাকি: `AboutBody.tsx` About উইন্ডোতে আগেই আছে কি না ৫-২০ audit-এ মেলাও; hero slide/fade অ্যানিমেশন; `PlaylistHero`/`CollectionHero.tsx` (playlist পেজ, ৫-১৩/৫-১৬)।

- **৬-২ক (অস্থায়ী ডিবাগ রিপোর্ট)।** ব্যবহারকারীর অনুরোধ: ড্রয়ারের নিচে "Debug" বোতাম → `diag/DiagActivity` (ডিভাইস, লাইব্রেরি সংখ্যা, exit reason, crash, events, logcat; Copy/Share)। **ফাইনাল ভার্সনে (৬-৩) পুরোপুরি মুছতে হবে:** `diag/` ফোল্ডার ও `grep -rn "DIAG"`-এর সব লাইন (MobileMenu, manifest, BlutheistApp, Ui, AudioEngine, Safety, Quiet), আর `tools/kotlin-pure-tests.sh`-এর `DiagLog.kt`। Compose CI/ফোনে অযাচাই।

- **৬-২খ (ফোন টেস্টের ফিক্স)।** সার্চ-হোমের ফাঁক, CoverGlow grain বাদ, pull-to-refresh ছায়া, Account cover wall, Spotify বোতাম ডানে, Library-তে "From Spotify" shelf, সার্চ filter strip glass blur (API 31+), Local cover scan-এর পাশাপাশি, delete করলে তালিকা থেকে সরে + `MANAGE_MEDIA` একবার। **CI/ফোনে অযাচাই।** নিশ্চিত হলে ৬-৩-এ Debug অংশ মুছতে হবে।

## বাকি (ক্রমানুসারে চেকলিস্ট)
- [x] ৩e-৬f-১ cloud rules (Rust) + Sync.kt শেষ।
- [x] ৩e-৬g ছোট সার্ভিস (downloaded-files, remote-art, updater) শেষ।
- [x] ৩e-৬h PoToken (WebView-এ BotGuard) শেষ (আনকম্পাইল্ড)।
- [x] ৪-১ AppContainer কোর।
- [x] ৪-২ AppContainer: stats/backup/sync/accounts/rooms/spotify/canvas/updater (শেষ)।
- [x] ৪-৩a অ্যাকাউন্ট গ্লু + লাইফসাইকেল + deep link (শেষ)। [x] ৪-৩b-১ recs সংযোগ (শেষ; DeletionSyncs→Rust পিছিয়ে, উপরের সিদ্ধান্ত দেখো)। [x] ৪-৩b-২a PlaybackController কোর। [x] ২b analysis+silence, [x] ২c blend, [x] ২d chain/runway, [x] ২e history/Stats/EQ। [x] ৪-৩b-২f reconnect। [ ] ৪-৩c বাকি `lib/*`: [x] autoplay; [x] downloads.ts; [x] devicePlaylists, album, playlist; [x] trackActions (মেনু মডেল); [x] importSongs, playlistShare, ytLink, moodMix, collection; [x] replayFormat, artistImage, artistAbout; [x] replayCard; [x] syncRestore, useSongMatches, session; [ ] কালার লজিক, romanize, lyrics*, ইত্যাদি (প্রতিটির আগে grep)।
- [x] ৩e-৬f-২ Supabase ক্লায়েন্ট + অ্যাকাউন্ট সার্ভিস + Realtime শেষ।
- [x] ৩e-৬e audio-format + rooms শেষ।
- [x] ৩e-৬d backup শেষ।
- [x] ৩e-৬c Spotify শেষ।
- [x] ৩e-৬b canvas শেষ।
- [x] ৩e-৬a stats শেষ (উপরে)।
- [x] ৩e-৫b শেষ।
- [x] ৪b: recs-এর বিশুদ্ধ লজিক Rust-এ (taste, profile, sides, region, mayLikeSeeds, starter, sections) ও স্টোর `Profile.kt`।
- [x] ৪c: recs-এর Kotlin (নিচে 'শেষ হয়েছে' দেখো)।
- [x] ৪d শেষ (উপরে)। (পুরনো বিবরণ:) `ui.ts` ViewModel, `electron/data-transition`, account-owner। (পুরনো ৪c বিবরণ:) recs-এর Kotlin অর্কেস্ট্রেশন (নেটওয়ার্ক+ক্যাশ): `candidates.ts` (ArtistBundle ক্যাশ ১২ঘ, getArtistBundle/peekBundle/pruneBundles/markBundlesStale), `queries.ts` (latestQueries/usableQuery/loadQuerySongs/peekQuerySongs), `feed.ts` (waves 0–3, market/charts/moods ক্যাশ ১ঘ/২৪ঘ, reloadHomeFeed), `mayLike.ts` (build + pool + lite ক্যাশ + runner; বিশুদ্ধ অংশ `Recs.collectSeeds/weaveRow/consensusNeighbours/moodSearches` ব্যবহার করো), `playback.ts` (`playSource`), `region.ts` `syncDiscoveryRegion` → `MusicService.setDiscoveryGlobal`; এছাড়া `ui.ts` ViewModel, `electron/data-transition`, account-owner।
- [ ] **৩e-৬ (পরের):** `stats.ts`, `canvas.ts`, `spotify*`, `backup`, audio-format, supabase/sync — **কিছু বাদ যাবে না** (ব্যবহারকারীর নির্দেশ), প্রতিটির জন্য আলাদা ধাপ।
- [ ] স্টেজ ৫: Compose UI। স্টেজ ৬: gradlew, আইকন, চূড়ান্ত।
- [ ] **৩e-নিউপাইপ:** NewPipeExtractor ফলব্যাক (JitPack `com.github.TeamNewPipe:NewPipeExtractor`, `coreLibraryDesugaring` লাগবে) — WEB/YTMUSIC/ANDROID/TV ক্লায়েন্ট সাইফার-লাগা URL দেয়, যা `PlayerResponse` এখন বাদ দেয়; ফলে বাস্তবে এখন শুধু প্রথম ৩ ক্লায়েন্ট + Piped কাজ করবে (মূল ফোন-অ্যাপের আচরণও তাই ছিল)। GitHub বিল্ড পাস হওয়ার পর করা ভালো।
- [ ] **৩e-৫+:** লোকাল লাইব্রেরি MediaStore + `READ_MEDIA_AUDIO` (`local-library.ts`), music-service.ts-এর বাকি (ক্যাশ, queue credits, durations, search orchestration), audio-format, stats, canvas, spotify*, backup, persist।
- [ ] **স্টেজ ৪:** ডেটা/স্টোর (Room/DataStore, প্লেয়ার স্টোর = `Transport` ইমপ্লিমেন্ট, sync, supabase)।
- [ ] **স্টেজ ৫:** সব Compose UI (`src/views` ~9.2k লাইন, `src/components` ~11.2k) হুবহু নকল, লিস্ট ভার্চুয়ালাইজেশন, সস্তা blur।
- [ ] **স্টেজ ৬:** বাকি টেস্ট, `gradlew`, launcher icon (ব্যবহারকারীর আইকন ফাইল লাগবে), README/CI, চূড়ান্ত zip। এরপর GitHub বিল্ড-ফিক্স রাউন্ড ব্যবহারকারীর লগ দিয়ে।
- আনুমানিক: ৩e বাকি ~৮–১২ রাউন্ড, স্টেজ ৪ ~৫–৭, ৫ ~২০–৩০, ৬ ~৩–৪।

## সিদ্ধান্ত ও সতর্কতা
- **নিয়ম:** সাইনিং কী কখনও কমিট নয়। `applicationId` বদলানো যাবে না। চলমান ফিচার না জিজ্ঞেস করে মোছা/বদলানো যাবে না। যা পরীক্ষা হয়নি তা "পরীক্ষিত" বলা যাবে না।
- **ভেরিফিকেশন স্তর:** Rust = golden দিয়ে ভেরিফাইড (মূল TS-এর সাথে হুবহু)। Kotlin = **সম্পূর্ণ আনকম্পাইল্ড**। ঝুঁকি: `SimpleBasePlayer` API, `buildAudioSink` সিগনেচার, JNI JSON শেপ, `Json.encodeToString` reified, `LyricsNet/Sources/Engine`, `PlayerClients`। GitHub লগ থেকে ঠিক করতে হবে।
- **Rust↔JS পার্থক্য (ইতিমধ্যে সামলানো):** ASCII `\b` = `(?-u:\b)`; JS `\s` = `jsutil::JS_S`; UTF-16 দৈর্ঘ্য; `Math.round`=floor(x+0.5); `split`, `$` (Java regex-এ `\z` ব্যবহার); JS `trim` = `jsutil::js_trim` (U+0085/FEFF পার্থক্য)। Kotlin-এ JS `\s` = `JsText.JS_S`।
- **জানা, ঘোষিত বিচ্যুতি (ব্যবহারকারীর চোখে পড়ে না):** মূল TS যেখানে exception ছোঁড়ে (non-string syllable, null array element) সেখানে Rust skip/null দেয়; serde_json লোন সারোগেট escape রিজেক্ট করে; `(?i)` Unicode folding প্রান্তিক কেস।
- **ফোন-মোড:** মূল অ্যাপ Android-এ `BLUTHEIST_NO_POTOKEN=1`, `CHUNKED=1`, `RACE_CLIENTS=3` দিয়ে চলত → **PO token/WebView লাগবে না**; স্ট্রিম = VISIONOS/IOS/ANDROID_VR (সরাসরি URL), চাঙ্ক ১ MiB ×৪ সামনে, প্রথম চাঙ্ক ২৫৬ KiB, ৪০৩ হলে একবার re-resolve, রেন্ডিশন বদলালে (itag:clen) mid-song range প্রত্যাখ্যান।
- `EIGHT_BIT_FULL_SCALE = 127` (spectrum) আন্দাজ — ডিভাইসে টিউন করতে হবে।
- `LyricsProviders.kt`-এ অব্যবহৃত import থাকতে পারে (ওয়ার্নিং, নিরীহ)।
- **ডাউনলোড সিদ্ধান্ত (Android-বাধ্য):** ডেস্কটপের "ফোল্ডার বেছে নাও" (`dirOverride`) Android-এ উপেক্ষিত (নইলে `MANAGE_EXTERNAL_STORAGE` লাগত)। exportCompat সফল হলে অ্যাপ-কপি মুছে MediaStore URI-ই `done.path`; ব্যর্থ বা API<29 হলে অ্যাপ-কপি থাকে। স্টেজ ৫-এ UI-তে ফোল্ডার-সেটিং কী দেখাবে সেটা ব্যবহারকারীকে জিজ্ঞেস করতে হবে (SAF ট্রি পিকার সম্ভব)।
- `DownloadManager` একটি অ্যাপ-ব্যাপী সিংগেলটন হবে (স্টেজ ৪), `scope` এ SupervisorJob লাগবে; `resolve` = `{id,kbps -> streamResolver.resolve(id, refresh=true, kbps, mp4Only=true)}`, `tagger = M4aTagger(NativeBridge::m4aTag)`, `upgradeThumb = { NativeBridge.upgradeThumb(it, 1000) }`। অ্যাপ বন্ধ/সার্ভিস ধ্বংসে `abandon()` ডাকতে হবে।
- **লোকাল লাইব্রেরি সিদ্ধান্ত:** মূল ফোন-অ্যাপের মতোই পাথ-ভিত্তিক (ID = sha1(lowercase path)[:16], Android 11+ এ `READ_MEDIA_AUDIO` দিয়ে পাথে ফাইল পড়া যায়)। ফোল্ডার-সাবফোল্ডার ক্রম `localeCompare`-এর বদলে Java `Collator` (সামান্য ভিন্ন হতে পারে)। Rust `local.rs` শুধু POSIX; relative পাথ `/` থেকে resolve হয় (Android-এ আসে না)। ইনডেক্স-টেক্সট ২০০ UTF-16 ইউনিটে কাটার সময় সারোগেট জোড়া ভাঙলে Rust পুরো জোড়া বাদ দেয় (JS lone surrogate রাখত)।
- golden জেনারেটর: `tools/golden-generators/` (মূল সোর্স + esbuild লাগে)।

## পরবর্তী প্রম্পট (পরের AI-এর জন্য)
প্রথমে ব্যবহারকারীর GitHub Actions লগ থেকে কম্পাইল-এরর ঠিক করো (লগ না থাকলেও কাজ আটকাবে না), তারপর **ধাপ ৫-৭** (চেকলিস্ট দেখো; onboarding হলে `MainActivity`-তে ইন্ট্রোর পরে, আর টপবার না থাকলে ইন্ট্রো শুধু fade করে — onboarding-এর `data-intro-target` জুড়তে `LocalIntroTargets` দাও)।

## ইতিহাস
- stage1–2: Gradle/CI/Manifest, অডিও ইঞ্জিন, EQ, স্পেকট্রাম, DeckPlayer/PlaybackService।
- stage3a–3c: InnerTube + Rust YTM পার্সার, golden পাস।
- stage3d1–3d3b: লিরিক্স পার্সার/প্রোভাইডার/পরিচালক; Rust golden পাস; Kotlin আনকম্পাইল্ড।
- stage3e1: ট্র্যাক ম্যাচিং + রেডিও পিক (Rust golden ~১৭k কেস), StreamPick, YtVideo।
- step3e2: স্ট্রিম রিজলভার, চাঙ্কড ফেচার, Media3 DataSource, PlayerClients (Kotlin আনকম্পাইল্ড; Rust টেস্ট আবার পাস)।
- step3e3: ডাউনলোড ম্যানেজার (Kotlin) + m4a ট্যাগ লেখক (Rust, golden ৭৬০ কেস পাস) + `upgradeThumb` JNI।
- step3e4a: লোকাল লাইব্রেরির বিশুদ্ধ যুক্তি (Rust golden ১২৬২ ট্র্যাক হুবহু) + Kotlin ফোল্ডার/স্টোর/সিড (আনকম্পাইল্ড)।
- step3e4b: লোকাল লাইব্রেরি স্ক্যান + Android MediaStore/ট্যাগ রিডার (আনকম্পাইল্ড)।
- step3e4c: ReplayGain (Rust, golden ১৬৮ ফাইল হুবহু) + কভার আর্ট + opened files (Kotlin, আনকম্পাইল্ড)।
- step3e5a: MusicService (সার্চ/পেজ/হোম/চার্ট/মুড/রেডিও/ডিউরেশন/লিংক) + Rust হোম-ফিড পার্সার (আনকম্পাইল্ড Kotlin; Rust টেস্ট পাস)।
- step3e5b: লিরিক্স র‍্যাপার + embedded lyrics (Rust golden ৩০ ফাইল হুবহু; Kotlin আনকম্পাইল্ড)।
- step4a: ডেটা স্তর (DataFiles, DeletionSync, Settings, Library, Player+Rust queue golden, ছোট স্টোর)।
- step4a: ডেটা স্তর (DataFiles/Settings/Library/Player…) + queue.rs golden।
- step4b: recs বিশুদ্ধ লজিক Rust-এ (taste/profile/sides/region/mayLikeSeeds/starter/sections), golden ১৬২১ কেস হুবহু; JNI recsOp + Recs.kt।
- step4c: recs Kotlin (bundle/query cache, region, feed waves, mayLike engine, playSource) + Rust `shuffleBySeedKey`।
- step4d: `UiStore` (ui.ts) + `DataTransition` (data-transition.ts), Kotlin আনকম্পাইল্ড।
- step3e6a: stats (Rust + golden ২৪৯ কেস, Kotlin Stats.kt)।
- step3e6b: canvas (Rust + golden ২৭৮৪ কেস, Kotlin Canvas.kt)।
- step3e6c: Spotify (Rust + golden ১১৭৩ কেস, Kotlin Spotify/Secrets/SpotifyArtists)।
- step3e6d: backup (Rust + golden ১০৩২ কেস, Kotlin Backup.kt)।
- step3e6e: rooms (Rust + golden ৮৮৭ কেস, Kotlin Rooms.kt + RoomBackend); audio-format আগেই StreamPick-এ।
- step3e6f1: cloud rules (Rust + golden ৬০০০ কেস) + Sync.kt।
- step3e6f2: Supabase.kt + Accounts.kt (OkHttp GoTrue/PostgREST/Realtime), BuildConfig।
- step3e6g: downloaded-files, remote-art, updater।
- step3e6h: PoToken (WebView BotGuard) + OkHttpPlayerApi wiring।
- step4-1: AppContainer কোর + প্লেয়ারে yt স্ট্রিম সোর্স।
- step4-3b-2e: telemetry/EQ/headset double-press।
- step4-3b-2d: gapless chain + native runway।
- step4-3b-2c: crossfade/Automix blend (Blend.kt + controller)।
- step4-3b-2b: analysis.rs (golden ৫৪/৫৪) + MediaAnalyser + Skip-silence tail।
- step4-3b-2a: PlaybackController কোর (Deck, Loudness, SleepTimer, Format)।
- step4-3b-1: RecsHub (recs সংযোগ), SearchOnce, Online।
- step4-3a: AccountFlows, লাইফসাইকেল, deep link, downloads↔downloadedFiles।
- step4-2: AppContainer-এ stats/backup/sync/accounts/rooms/spotify/canvas/updater + StoreWrites হুক।
- step4-3c5: share.rs (golden ২৭৮৮) + Sharing.kt + CollectionPages.kt।
- step4-3c6: replay.rs (golden ১০,৮৭৬) + ReplayFormat.kt + ArtistImages/ArtistAbout।
- step4-3c7: ReplayCard.kt (শেয়ার কার্ড; আনকম্পাইল্ড)।
- step4-3c8: SyncRestore, SongMatches, session জোড়া; Recs.kt সিনট্যাক্স ফিক্স।
- step4-3c9: বিশুদ্ধ Kotlin টেস্ট স্ক্রিপ্ট।
- step4-3c10: color.rs (golden) + CoverColors + ArtworkLoader।
- step4-3c11: ambient.rs (golden) + Ambient.kt + HomeFeed.lead।
- step4-3c12: lib/artwork.ts, coverDrum, playlistCovers, exploreCovers, libraryCovers।
- step4-3c13: লক-স্ক্রিনে লোকাল কভার (LockArt.kt)।
- step4-3c14: romanize.rs (golden ৬০০১)।
- step4-3c15: LyricsText.kt + LyricsNudgeStore।
- step4-3c16: eqScale, reconnect জোড়া।
- step4-3c17: audit + LibraryOrder, AvatarLetter, toTrack, update-notice।
- step4-3c18: opened files + Spotify warm।
- step4-3c19: চ্যানেল মেলানো; ডাউনলোড-ফাইল প্লেব্যাক, room invite, opened কভার ঠিক।
- step4-3c20: SpotifyHub + SpotifyWatch।
- step4-3c21: FolderBrowse, diagnostics।
- step5-plan: স্টেজ ৫ ধাপ-তালিকা (কোড বদলায়নি)।
- step5-0: ফোনের রেন্ডার ম্যাপ।
- step5-0b: মূল অ্যাপের launcher icon যোগ (manifest-এ চাওয়া ছিল কিন্তু ফাইল ছিল না → বিল্ড ভাঙত), `roundIcon`। বিল্ড এখানে চালানো হয়নি। স্টেজ ৬-এ আইকন আর চাইতে হবে না, তবে ব্যবহারকারী নতুন আইকন দিলে বদলাও।
- step5-1a: lucide আইকন সেট + pageBg/pageOn টোকেন।
- step5-1b: মৌলিক primitives + থিম provider + glass/shadow।
- step5-1c: Artwork/SmoothImg/placeholder, Shelf/ShelfScroller, CardMore/PlayOverlay।
- step5-2a: অ্যাপ শেল ফ্রেম, নিচের ট্যাব, tabMemory, Back।
- step5-2b: MiniPlayer, FitText, cover warm-up।
- step5-2c1: Drawer ও QueueSheet ফ্রেম।
- step5-2c2a: সার্চ সাজেশন কন্ট্রোলার।
- step5-2c2b: TopBar ফ্রেম, জীবন্ত EyeLogo, ProfileAvatar/ছবি-স্টোর, `shownName` ডুপ্লিকেট-বাগ ঠিক।
- step5-3a2: ডায়ালগ (DialogHost, glassStrong)।
- step5-3b: ContextMenu (ContextMenuHost, MenuRows)।

- **ধাপ ৫-৫ক (Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।** `ui/onboarding/OnboardingScreen.kt`, `ui/OnboardingText.kt` (টেস্ট হাতে লেখা, golden নয়), `MainActivity`-তে গেট।
  - বাকি/বিচ্যুতি: `CoverWall` ও কভার-আলো নেই (৫-৭-এ CoverWall পোর্টের সময় এখানে জুড়তেই হবে; `turn` ধাপ-গণনাও); `ob-way`-এর hover/press কভার-রূপ ও press scale নেই; brand-এর `ob-fade` নেই; field-এর label ভাসার অ্যানিমেশন, মাপ/রং আনুমানিক (`index.css:3072-3170` মিলিয়ে নাও); Skip/Continue বিন্যাস ও লেখা মূলের guest ফর্মের সাথে মেলাও; light-এ wordmark tint আনুমানিক; reduce-motion-এ সরাসরি শেষ অবস্থা।

- **ধাপ ৫-৫খ (Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই; ACCOUNTS_ENABLED=false-এ পৌঁছানো যায় না)।** `ui/onboarding/AccountSteps.kt` (AccountWays, signup/signin/pickusername, Field), `AccountFlows.setUsername/skipUsername`, `OnboardingText.usernameStatus` (টেস্ট হাতে লেখা)।
  - ফাঁক (৫-২০ audit-এ মেলাও): Google G লোগো নেই (Cloud আইকন/শুধু লেখা); spinner, ভাসমান label, hint/placeholder, autofocus, IME action/autofill, status-এর good/warn রং, secondary বোতামের রূপ (এখন primary), "Sign in" লিংক আলাদা রং, ways-এর আলাদা stagger নেই; Google চলাকালীন busy রূপ আনুমানিক।
  - ৫-৫ক-র ফাঁকগুলোও খোলা।

- **ধাপ ৫-৬ক (Compose আনকম্পাইল্ড; শুধু `StackMath` JVM-টেস্টেড, হাতে হিসাব)।** `ui/components/CoverStack.kt`, `ui/StackMath.kt`; `PlaylistThumb` আগেই ছিল।
  - কোথাও জোড়া নেই। `PlaylistStack` (drag/drop, pin, menu items) → ৫-১৩ বা ৫-৬খ; `onPlay`/`PlayOverlay` ও ⋯ বোতাম নেই (ফোনে মূলে sticky hover-এ দেখা যায়; কার্ডে জোড়ার সময় `CardMore`/`PlayOverlay` যোগ করো)। `onMenu` এখন long-press (মূলের `PlaylistStack` মিলিয়ে নাও)।
  - বাকি ৫-৬: `TrackList`, `Cards`, `recCards`, `CoverGlow` (`CoverStack/Placeholder/Thumb/FitText` আছে)।

- **ধাপ ৫-৬খ + audit ফিক্স (আনকম্পাইল্ড)।** `ui/components/CoverGlow.kt` (MobileShell প্যানেলে জোড়া; grain আনুমানিক)।
  - ফিক্স: `setSearchFocused` কেউ ডাকত না (Back ড্রপডাউন বন্ধ করত না); signup/signin-এ Back; CoverStack warn-এর ring ঢাকা পড়ত।
  - নজরে: `AppContainer.start()`-এ `refreshSession` পর্যন্ত পৌঁছানোর আগে ব্যতিক্রম হলে প্রথম চালুতে ফাঁকা পর্দা থাকতে পারে (ডিভাইসে যাচাই)।

- **ধাপ ৫-৬গ-১ (Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।** `ui/components/TrackList.kt`: `DownloadBadge`, `TrackRow` (ফোনের রূপ), `LazyListScope.trackList`।
  - কোনো স্ক্রিনে জোড়া নেই। album কলাম/নম্বর/সময়/like/header ফোনে লুকানো, তাই আঁকা হয়নি।
  - ফাঁক: `drag` (dnd) নেই — ফোনে long-press মেনু বনাম টানা মূলে মিলিয়ে নাও; playing light-এর রং আনুমানিক (`--tw` = inkHi ধরা); EmptyState কলার দেখাবে; সারির tint hover নেই।

- **ধাপ ৫-৬ঘ-১ (Compose আনকম্পাইল্ড, ডিভাইসে অযাচাই)।** `ui/components/Cards.kt` (`HomeShelfView`: track/album/artist/playlist কার্ড); `SearchRow`-এর `JsonObject.track()` এখন internal।
  - কোনো স্ক্রিনে জোড়া নেই (৫-৭)। `HomeItem`-এর JSON কী (`kind`, `year`, `subtitle`) backend আউটপুটের সাথে মিলিয়ে নাও।
  - ফাঁক: ২-লাইন শিরোনামে শেষের fade/balance নেই (ellipsis); artwork hover zoom নেই; section-title-এর `animate-slide-up`, `Shelf` শিরোনামের মাপ যাচাই; drag নেই; playAlbum ব্যর্থ হলে নীরব (মূল `playAlbum`-এর error আচরণ মিলিয়ে নাও)।
- **ধাপ ৫-১৬গ।** ৫-১৬খ টুলচেইন CI-তে পাস (BUILD SUCCESSFUL)। লগের ৭১টা Kotlin warning সরানো: ৫২টা অব্যবহৃত `runCatching` → `util/Quiet.kt`-এর `runQuietly`; বাকি অপ্রয়োজনীয় `!!`, `?.`, cast। লোকাল: সিনট্যাক্স ও ৩৬ PASS; warning শূন্য কিনা CI-তে যাচাই বাকি। Gradle 10 deprecation নোটিশ রয়ে গেছে (লগে কোন ফিচার বলা নেই)। পরের: PodcastsView/PodcastView, তারপর ৫-১৬-এর বাকি।
- **ধাপ ৫-১৬ঘ।** `ui/collection/PodcastViews.kt` (PodcastsView, PodcastView) + MobileShell রাউট। সিনট্যাক্স পাস; Compose কম্পাইল CI-তে অযাচাই (৫-১৬গ-ও)। মূলে `podcasts` পেজে যাওয়ার কোনো বোতাম নেই (ExploreView-এর মন্তব্যে কার্ডের কথা আছে, কোডে নেই), তাই যোগ করিনি; শো পেজ সার্চ থেকে খোলে। মূলের শেলফ কার্ডের hover tint ফোনে নেই। পরের: ৫-১৬-এর বাকি (Spotify সাইন-ইন সহ)।
- **ধাপ ৫-১৬ঙ।** `SpotifyLoginActivity.kt` (+`SpotifySignIn`) + manifest; `AppContainer.connectSpotify`; মেনুর "Connect Spotify" বোতাম এখন কাজ করে (মূল ফোন মেনুর মতো: ডায়ালগ/toast নেই)। সিনট্যাক্স পাস; CI/ডিভাইসে অযাচাই। **পরের (৫-১৬চ):** `views/SpotifyView.tsx` (SPOTIFY পেজ এখনো ফাঁকা; disconnect ডায়ালগ, `connectSpotify`-এর toast, `spotifyUrl` সেখানে), তারপর MatchedPlaylistView। খেয়াল: `clearSignInStorage` সব WebView কুকি মোছে (শুধু Spotify নয়), প্রভাব যাচাই করো।
- **৫-১৬ঙ-fix1।** CI রান (logs_140724914258): `org.jetbrains.kotlin.plugin.compose:2.5.0` resolve হয়নি, Gradle `help` ধাপেই ফেল। একই ভার্সন ১ ঘণ্টা আগে ৫-১৬খ-তে পাস, তাই সম্ভবত রিপোজিটরির সাময়িক সমস্যা (লগে HTTP কোড নেই)। workflow: retry-তে `--refresh-dependencies`, `cache-read-only: false`। অ্যাপের কোড অপরিবর্তিত; ৫-১৬গ/ঘ/ঙ এখনো CI-তে অযাচাই।

- **৫-১৬ঙ-fix2।** fix1-এর পরও একই ধাপে ফেল (logs_140729350018)। সম্ভাব্য কারণ Maven Central-এর HTTP 429 (লগে কোড নেই; অন্য প্রজেক্টের রিপোর্ট থেকে অনুমান)। `settings.gradle.kts`: plugin ও dependency repo-তে `maven-central.storage-download.googleapis.com` mirror আগে; workflow-এ ব্যর্থ হলে আসল HTTP উত্তর ছাপার ধাপ। CI-তে অযাচাই। 

## পুশ কমান্ড
### PowerShell (Windows; zip থাকবে C:\Users\<আপনি>\Downloads-এ)
```powershell
& { $ErrorActionPreference='Stop'; function gx { git @args; if ($LASTEXITCODE) { throw "git failed: $args" } }; cd ([Environment]::GetFolderPath("Desktop")); if (Test-Path .\bl_native) { Remove-Item .\bl_native -Recurse -Force }; gx clone https://github.com/nilkons-dev/Bluteist_mp_ad.git bl_native; cd .\bl_native; gx config user.name "nilkons-dev"; gx config user.email "ankan6610@gmail.com"; gx checkout --orphan native; gx rm -rfq --ignore-unmatch .; Expand-Archive "$env:USERPROFILE\Downloads\Blutheist-native-step6-2b.zip" -DestinationPath . -Force; gx add -A; gx commit -q -m "Native Android port step 6-2b"; gx push -f origin native; Write-Host PUSH_OK }
```
### Termux
```bash
cd ~ && rm -rf ~/bl_native && git clone https://github.com/nilkons-dev/Bluteist_mp_ad.git ~/bl_native && cd ~/bl_native && git config user.name "nilkons-dev" && git config user.email "ankan6610@gmail.com" && git checkout --orphan native && git rm -rfq --ignore-unmatch . && unzip -oq ~/storage/downloads/Blutheist-native-step6-2b.zip -d . && git add -A && git commit -q -m "Native Android port step 6-2b" && git push -f origin native && echo PUSH_OK
```
- **৫-১৬চ।** ৫-১৬ঙ-fix2 CI পাস (logs_140734303041; ফলে ৫-১৬গ/ঘ/ঙ কম্পাইল-যাচাই হলো; "Why plugin resolution failed" skipped = স্বাভাবিক)। `Quiet.kt` warning সাফ (`block: () -> Unit`)। `ui/library/SpotifyView.kt` + route (param == null); `WallHero`-তে `mark`/`glow`, `CoverStack`-এ `sleeveArt`; connect toast ও disconnect ডায়ালগ `AppContainer`-এ। সিনট্যাক্স পাস; CI/ডিভাইসে অযাচাই। CoverWall-এর grain নেই। "Spotify in Settings" ৫-১৭ পর্যন্ত ফাঁকা পেজে যায়। **পরের (৫-১৬ছ):** MatchedPlaylistView (`SPOTIFY` route, param != null; এখন ফাঁকা)।
- **৫-১৬ছ।** ৫-১৬চ CI পাস (ব্যবহারকারী জানিয়েছেন)। `ui/library/MatchedPlaylistView.kt` (SPOTIFY param ও IMPORT route): ম্যাচিং অগ্রগতি, Play/Shuffle/Save/মেনু, না-পাওয়া গান ভাঁজ হয়ে সরে, Retry। মূল থেকে ফারাক: progress bar ও সারির spinner-এর বদলে শুধু লেখা/"…"; "Try again" hero-র নিচে; সারির like বোতাম নেই (অন্য মোবাইল তালিকার মতো, মেনুতে আছে); playing-light-এর বদলে tint। সিনট্যাক্স পাস; CI/ডিভাইসে অযাচাই। এতে ৫-১৬ শেষ। **পরের: ৫-১৭ Settings** (Avatar, EQ বোর্ড; আগে ছোট ভাগে ভাঙো)।
- **৫-১৬ছ-fix1।** ৫-১৬ছ CI ও ডিভাইসে ঠিক; বাগ: মেনুর Connect Spotify (ইমেইল কোড) শেষে "Connecting…"-এ আটকে থাকত। সম্ভাব্য কারণ: cookie শুধু onPageFinished-এ দেখা হত। এখন ৭০০ms poll + history callback + onDestroy-তেও দেখা; অ-http লিঙ্ক আটকানো; `connectWithCookie` ব্যর্থ হলে error ছোড়ে (toast আসে)। ডিভাইসে অযাচাই। **পরের: ৫-১৭ Settings** (আগে এই fix যাচাই)।
- **৫-১৬ছ-fix2।** fix1-এর পরও "Connecting…" আটকে ছিল। আসল কারণ (টেস্টে পুনরুৎপাদিত): `spotify.rs::player_secret`-এর fancy-regex ৪ MB script-এ backtrack limit error দিত, `.flatten()` সেটা অনন্তকাল ঘোরাত। এখন `regex` crate। টেস্ট `native/tests/spotify_secret_big.rs`। **শিক্ষা:** fancy-regex-এর iterator-এ `.flatten()` নয়; stats.rs ও names.rs-এ একই ধাঁচ আছে, তবে ছোট লেখায় চলে; পরে সাফ করো। ফোনে অযাচাই। পরের: ৫-১৭।
- **৫-১৭খ-৫।** Avatar উইন্ডো (`ui/shell/AvatarWindow.kt`: ১০টি ছবি, ফাইল থেকে মাঝের বর্গ JPEG, Surprise me) + কার্ডে "Change picture"। ফোনের About উইন্ডো থেকেও desktop/computer শব্দ বাদ। CI/ডিভাইসে অযাচাই। এতে ৫-১৭ শেষ। **পরের: ৫-১৮ Encore।**
- **৫-১৭খ-৪।** Settings → Account (`ui/settings/AccountPane.kt`): পরিচয় কার্ড + কভার ওয়াল, নাম বদল, Spotify, Song versions; সাইন-ইন থাকলে Backup/Session/username। `PORTED` সরানো। CI/ডিভাইসে অযাচাই। **বাকি:** ৫-১৭খ-৫ Avatar উইন্ডো (`Floating.AVATAR` এখনো ফাঁকা, তাই "Change picture" বোতাম তখন যোগ হবে)। ভিন্নতা: ওয়ালের mask/অবস্থান আনুমানিক।
- **৫-১৭খ-৩।** Settings → Library (`ui/settings/LibraryPane.kt`; `FolderBrowserSheet` পুনর্ব্যবহার, অনুমতি চাওয়া)। "Download folder" নেই (মূলও Android-এ লুকায়)। ব্যবহারকারীর অনুমতিতে ("যা বেশি প্রফেশনাল") ফোন-উপযোগী লেখা: guest ডায়ালগ "this device", About থেকে desktop/computer বাদ, Export নোটে "folder above" → "inside Blutheist"; Reset সারিতে লাল pill ফিরেছে। CI/ডিভাইসে অযাচাই। **বাকি ৫-১৭খ:** Account।
- **৫-১৭খ-২।** Settings → Your data (`ui/settings/DataPane.kt`): Encore, Export, Import (সিস্টেম ফাইল পিকার), Reset (guest ডায়ালগ: Delete anyway / Keep my data)। CI/ডিভাইসে অযাচাই। ফারাক: reload নেই, তাই toast-এ "Reloading…" নেই; Reset সারিতে আলাদা বোতামের বদলে পুরো সারি চাপা যায় — ব্যবহারকারীর মত বাকি; Encore পেজ ৫-১৮ পর্যন্ত ফাঁকা। **বাকি ৫-১৭খ:** Library, Account।
- **৫-১৭খ-১।** Settings → About (`ui/settings/AboutPane.kt`, `AboutText.kt` মূল `AboutBody.tsx` থেকে তৈরি), সার্চেও আসে; সংস্করণ `BuildConfig.VERSION_NAME`। লোগো = স্থির `EyeLogo`। মূলের লেখায় "desktop … computer" হুবহু রাখা (ব্যবহারকারীর মত বাকি)। CI/ডিভাইসে অযাচাই। **বাকি ৫-১৭খ:** Your data, Library, Account।
- **৫-১৭ক।** `ui/settings/{SettingsView,SettingsParts,SettingsPanes,SettingsIcons,SettingsModel}.kt` + `MobileShell` রাউট (SETTINGS): শিরোনাম, সার্চ, ক্যাটাগরি chip সারি (নিজস্ব অ্যানিমেটেড আইকন), Playback, Sound (EQ বোর্ডসহ), Lyrics, Display। সিনট্যাক্স ও ৩৭ বিশুদ্ধ টেস্ট পাস (নতুন `SettingsModelTest`, প্রত্যাশিত মান হাতে হিসাব, golden নয়); Rust অপরিবর্তিত (চালানো হয়নি); **Compose CI/ডিভাইসে অযাচাই।**
  - **বাকি (৫-১৭খ):** Account (IdentityCard + cover wall, Avatar উইন্ডো, Connected services, Song versions), Library, Your data, About; এখন এগুলোতে "next build step" লেখা, সার্চেও আসে না।
  - **ব্যবহারকারীর মত বাকি:** Display-এর Performance ("Graphics effects") সারি যোগ হয়নি: নেটিভে perf tier নেই, তাই পিকারটা কিছুই করত না।
  - ভিন্নতা: ফোনে hover নেই, তাই আইকন অ্যানিমেশন ক্যাটাগরি বাছলে একবার চলে; light থিমে card-এর ছায়া আনুমানিক।

- **৫-১৮ক।** `ui/replay/ReplayView.kt` + `MobileShell` রাউট (REPLAY): সময়কাল chip, মোট সময়/play, সেরা ১০ গান (চাপলে বাজে), সেরা ৫ শিল্পী। সিনট্যাক্স চেক পাস; বিশুদ্ধ/Rust টেস্ট চালানো হয়নি (লজিক অপরিবর্তিত); CI/ফোনে অযাচাই। **বাকি ৫-১৮খ:** মূলের হুবহু header (FireMark)/রং/অ্যানিমেশন/reduce-motion, Hero রেকর্ড + Play/Share, LinerNotes, Top albums, Pattern (ক্যালেন্ডার/গ্রাফ), ShareSheet, শিল্পী পেজ খোলা, creditArtists-এর `whole` নাম।

- **৫-১৮খ।** Encore: "Play your Replay" (৫০ গান), শিল্পী পেজ খোলা (না পেলে সার্চ) ও ছবি, Top albums (অ্যালবাম পেজ বা সার্চ)। `RecsHub.resolveArtist` আলাদা করা (Home-ও এটাই ব্যবহার করে)। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। **বাকি ৫-১৮গ:** Pattern (ক্যালেন্ডার, biggest day, streak), LinerNotes (Your hour গ্রাফ); **৫-১৮ঘ:** Hero রেকর্ড, ShareSheet, হুবহু header/রং/অ্যানিমেশন/reduce-motion, creditArtists-এর `whole`।

- **৫-১৮গ।** `ui/replay/ReplayPattern.kt`: biggest day, active days, longest streak, ক্যালেন্ডার (week/month/lastMonth), ঘণ্টাভিত্তিক বার ও "Your hour"। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। মূল থেকে ভিন্ন: মাস-নেভিগেশন নেই, গ্রাফ বার (মূলে বাঁকা রেখা), CountTile নেই। **বাকি ৫-১৮ঘ:** ওই তিনটি, LinerNotes-এর Top artist কার্ড, Hero রেকর্ড, ShareSheet, হুবহু header/রং/অ্যানিমেশন/reduce-motion, creditArtists-এর `whole`।

- **৫-১৮ঘ।** Encore: সংখ্যার টাইল ৩টা, Top artist কার্ড, বাঁকা ঘণ্টা-গ্রাফ (Canvas) ও শতাংশ, year/all-এ মাস-নেভিগেশন ক্যালেন্ডার। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। মূল থেকে ভিন্ন: টাইলে কভারের স্তূপ ও count-up নেই, year-এর চওড়া গ্রিড নেই। **বাকি ৫-১৮ঙ:** Hero রেকর্ড, ShareSheet, হুবহু header/রং/অ্যানিমেশন/reduce-motion, টাইলের pile, creditArtists-এর `whole`।

- **৫-১৮ঙ।** `ui/replay/ReplayHero.kt`: রেকর্ড হিরো ও Share (`ReplayCard` → cacheDir/exports → `FileProvider`; manifest-এ provider + `res/xml/file_paths.xml`)। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। মূল থেকে ভিন্ন: ShareSheet প্রিভিউ নেই, কার্ডের রং theme accent (মূলে সেরা গানের রং), রেকর্ড ঘোরে না। **বাকি (৫-২০ audit):** হুবহু header/রং/অ্যানিমেশন/reduce-motion, টাইলের pile, প্রিভিউ, creditArtists-এর `whole`।
- **ব্যবহারকারীর সিদ্ধান্ত:** playlist drag-reorder ও folder টেনে সাজানো **চাই** (আর "মত বাকি" নয়)। ৫-১৯-এর আগে আলাদা ধাপ হিসেবে করো।

- **৫-১৮চ (drag-১)।** `ui/components/DragReorder.kt` + PlaylistView: গানের ডান পাশের হ্যান্ডেল টেনে সাজানো (`moveInPlaylist`), কিনারায় auto-scroll। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। **পরের (drag-২):** Library-র সারি/playlist ও folder টেনে সাজানো (`setLibraryOrder`, `LibraryOrder`) এবং playlist টেনে folder-এ রাখা (`setPlaylistFolder`); মূল `Sidebar.tsx`-এর আচরণ দেখো।

- **৫-১৮ছ (drag-২)।** Drawer-এর playlist/folder তালিকা: হ্যান্ডেল টেনে সাজানো (`libraryOrder`), playlist folder-এর মাঝখানে ছাড়লে ভিতরে যায়; `DragReorder`-এ drop-into ও contentPadding offset ঠিক। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। Library পেজের গ্রিডে drag নেই (মূলেও সাজানো sidebar-এ); folder থেকে বের করা FolderView মেনুতে।

- **৫-১৯ বন্ধ।** মিলিয়ে দেখা: `RoomPanel` (accounts-off) ও `GuestDeleteModal` (DataPane `askReset` ডায়ালগ) আগেই আছে। Room Lobby/InRoom/roomSync accounts চালু না হলে পৌঁছানো যায় না: ব্যবহারকারীর সিদ্ধান্ত চাই।
- **৫-২০ক।** `buttonFx` পোর্ট: `Btn` ও `IconBtn`-এ চাপলে squash, আইকনে ছোট ঘোরা (reduce-motion-এ বন্ধ)। `swipeNav`/`SwipeArrow` (trackpad-only) ও `PanelScrollbar` (ডেস্কটপ) পোর্ট লাগবে না; `ErrorBoundary` বাকি সিদ্ধান্ত (Android-এ সমতুল্য নেই)। সিনট্যাক্স পাস; CI/ফোনে অযাচাই। **বাকি ৫-২০:** HANDOFF-এর "৫-২০ audit" নোটের অ্যানিমেশন/ফাঁক।

- **৫-২০খ।** ব্যবহারকারীর সিদ্ধান্ত: **Room থাকবে**; Google লগইন + Firebase যোগ করার সময় চালু হবে, আপাতত "Coming soon"। `RoomPanel` সেই বার্তা দেখায়; invite link (`blutheist://room/…`) এখন প্যানেল খোলে (`ui.openRoom`; আগে কিছুই হতো না)। Rooms ব্যাকএন্ড অপরিবর্তিত। Encore: ক্যাটালগে এক শিল্পী এমন জোড়া নাম ("Mumford & Sons") আর ভাঙে না (`replay/SameName.kt` + টেস্ট)। সিনট্যাক্স ও ৩৮ বিশুদ্ধ টেস্ট পাস; Rust অপরিবর্তিত (চালানো হয়নি); CI/ফোনে অযাচাই।
  - **খেয়াল (Firebase):** বর্তমান accounts/sync/rooms কোড মূলের মতো **Supabase**-নির্ভর। Firebase-এ গেলে এই স্তর নতুন করে লিখতে হবে; শুরুর আগে ব্যবহারকারীর সাথে ঠিক করো।
  - **বাকি ৫-২০:** Encore-এর header/রং/অ্যানিমেশন/reduce-motion, টাইলের pile, share প্রিভিউ; HANDOFF-এর অন্য "৫-২০ audit" নোট; `ErrorBoundary` সিদ্ধান্ত।
- **৫-২০গ।** Encore header (`ReplayHeader.kt`): আগুনের টাইল (`FireMark` পুনর্ব্যবহার), বড় "Encore", সময়কালের নাম (`PeriodLabel.kt` + টেস্ট, প্রত্যাশিত মান হাতে), সাদা thumb সরে যাওয়া period switch; header ও hero slide-up, reduce-motion-এ স্থির। সিনট্যাক্স ও ৩৯ বিশুদ্ধ টেস্ট পাস; CI/ফোনে অযাচাই। **বাকি ৫-২০ঘ:** টাইলের pile ও count-up, বাকি section-এর রং/slide-up, share প্রিভিউ।
- **৫-২০ঘ।** `ui/replay/ReplayCounts.kt`: তিন সংখ্যার কালো কার্ড (ফোনে এক কলাম, ৫২০dp-র বেশি চওড়ায় তিন কলাম বাকি), কভারের স্তূপ (slide-in), count-up; মূলের মতো "Your listening"-এর নিচে সরানো (আগে ওপরে ছিল); ওই অংশে slide-up; reduce-motion-এ স্থির। অ্যালবাম কভার শুধু stats-এর `thumb` (মূলের fallback নেই)। সিনট্যাক্স পাস; বিশুদ্ধ/Rust লজিক অপরিবর্তিত, টেস্ট চালানো হয়নি; CI/ফোনে অযাচাই। **বাকি ৫-২০ঙ:** share প্রিভিউ, Top songs/artists/albums-এর রূপ ও slide-up।
- **৫-২০ঙ।** `ui/replay/ReplayShareSheet.kt`: "Share" এখন প্রিভিউ sheet খোলে (Copy image = clipboard content URI; Save image = সিস্টেম share sheet, মূল Android-এর মতো; Back/বাইরে ট্যাপে বন্ধ; rp-pop)। hero ও কার্ডের সময়-নাম এখন header-এর সাথে এক (`replay/PeriodLabel`)। বিচ্যুতি: light থিমেও sheet-এ dark token। সিনট্যাক্স পাস; লজিক অপরিবর্তিত, টেস্ট চালানো হয়নি; CI/ফোনে অযাচাই। **বাকি ৫-২০চ:** Top songs/artists/albums-এর রূপ ও slide-up, অন্য audit নোট।
- **৫-২০চ।** Encore-এর Top songs/artists/albums মূলের রূপে (`ui/replay/ReplayTops.kt`): গানের সারিতে "01" নম্বর, কভারের রঙের meter (বাড়ে, `replay/MeterTint.kt` + টেস্ট, প্রত্যাশিত মান হাতে), বাজতে থাকা গান accent; শিল্পী ২ কলামে গোল ছবি ও ক্রম-ব্যাজ (৮টা থাকলে ৮, নইলে ৪); অ্যালবাম রেকর্ড-ওয়াল ২ কলামে ৬টা (`ui/components/RecordArt.kt`, MoodView থেকে সরিয়ে দুজনেই ব্যবহার করে); প্রতি section slide-up, reduce-motion-এ স্থির। বিচ্যুতি: শিল্পীর নাম ২ লাইনে ellipsis (মূলে FitText), light থিমে গাঢ় ব্যাজের সংখ্যা সাদা (মূলে কালো-তে-কালো হতো)। সিনট্যাক্স ও ৪০ বিশুদ্ধ টেস্ট পাস; Rust অপরিবর্তিত (চালানো হয়নি); **Compose CI/ফোনে অযাচাই।** ৫-২০ঙ পর্যন্ত CI বিল্ড error/warning ছাড়া (ব্যবহারকারী জানিয়েছেন)।
  - **বাকি ৫-২০ছ:** hero রেকর্ডের রং (সেরা গানের কভার) ও ঘোরা; উপরের "Top artist" কার্ড/"Play your Replay"-এর বিন্যাস মূলের Hero/LinerNotes-এর সাথে মেলানো; অন্য "৫-২০ audit" নোট; `ErrorBoundary` সিদ্ধান্ত।
- **৫-২০ছ।** Encore-এর ওপরের অংশ মূলের রূপে: `ReplayHero.kt` (মিনিট count-up, play · দিন, Play/Share, সেরা গানের কভারের রঙ, রেকর্ড ঢোকে ও Replay বাজলে ঘোরে, চওড়া পর্দায় অ্যালবাম sleeve, দুই থিমেই গাঢ়), `ReplayNotes.kt` (Top artist কার্ড ও "Your hour" কার্ড; curve মূলের `monotonePath`, `replay/HourCurve.kt` + টেস্ট, প্রত্যাশিত মান মূল কোড node-এ চালিয়ে), `ReplayColors.kt` (meter-ও ব্যবহার করে)। আলাদা মোট-ঘণ্টা/Top artist/Play বোতাম ও Pattern-এর ভিতরের ঘণ্টা-অংশ সরে hero ও কার্ডে গেছে (মূলের মতো; মোট সময় এখন মিনিটে)। `slideUpOnce(delayMs)`। বিচ্যুতি: cover blur-এর বদলে রঙের radial glow (hero-তে শুধু ওপরের কোণের আলো), grain ও দিকের shade নেই। **ব্যবহারকারীর মত বাকি:** মূলে hero-র ভিতরের প্রস্থ ৪০০px-এর কম হলে (সাধারণ ফোন) রেকর্ড লুকানো; এখানে রাখা হয়েছে (শব্দের ওপরে)। সিনট্যাক্স ও ৪১ বিশুদ্ধ টেস্ট পাস; Rust অপরিবর্তিত (চালানো হয়নি); **Compose CI/ফোনে অযাচাই** (৫-২০চ-ও)।
  - **বাকি:** অন্য "৫-২০ audit" নোট, `ErrorBoundary` সিদ্ধান্ত, তারপর স্টেজ ৬।
- **৫-২০জ।** ব্যবহারকারীর সিদ্ধান্ত: **সবকিছু মূলের মতো**। (১) hero-র ভিতরের প্রস্থ ৪০০ বা কম হলে রেকর্ড লুকানো (৫-২০ছ-এর "মত বাকি" শেষ)। (২) "Your listening" = মূলের `Pattern` (`ReplayPattern.kt`): গাঢ় কার্ড, biggest day, "N of M days with music", Less→More legend; week/month/lastMonth-এ মাস ক্যালেন্ডার ও তীর, year/all-এ সপ্তাহ-গ্রিড; সবচেয়ে বড় দিনে amber ring, দিনে ট্যাপে tip, pop-in (reduce-motion-এ স্থির); ক্যালেন্ডার `stats.summary("all")` থেকে। মূলে নেই বলে "Longest streak" লাইন সরানো (share কার্ডে আছে)। (৩) light থিমে দ্বিতীয়+ শিল্পী-ব্যাজের সংখ্যা এখন মূলের মতো theme ink (গাঢ় ব্যাজে গাঢ় লেখা; মূলেরই আচরণ)। সিনট্যাক্স পাস; বিশুদ্ধ/Rust লজিক অপরিবর্তিত, টেস্ট চালানো হয়নি; **Compose CI/ফোনে অযাচাই** (৫-২০চ, ছ-ও)।
  - **বাকি:** hero-র blur wash/grain/shade, Top artists-এর নামে FitText ২ লাইন, header/অন্য "৫-২০ audit" নোট, `ErrorBoundary` সিদ্ধান্ত, স্টেজ ৬।
- **৫-২০ঝ।** মূলের সাথে মেলানো: (১) hero-র `::before` shade + grain এবং কভারের ঝাপসা আলো (`ui/replay/ReplayBackdrop.kt`, `replay/CoverWash.kt` + টেস্ট; ছোট বিটম্যাপে box blur, তাই সব Android ভার্সনে; আলোটা রেকর্ড দেখা গেলেই, মূলের মতো)। (২) `FitText lines={2}` = `FitLines` (balanced, দ্বিতীয় লাইনের শেষ মিলিয়ে যায়, "…" নেই): Encore-এর শিল্পী/অ্যালবাম নাম, Top artist কার্ড, Mood-এর record wall। সিনট্যাক্স ও ৪২ বিশুদ্ধ টেস্ট পাস; Rust অপরিবর্তিত; **Compose CI/ফোনে অযাচাই** (৫-২০চ–জ-ও)।
  - **বাকি:** অন্য জায়গার ২-লাইন লেখা মূলের `lines={2}` মিলিয়ে দেখা, "৫-২০ audit" নোট, `ErrorBoundary` সিদ্ধান্ত, স্টেজ ৬।
- **৫-২০ঞ।** মূলের `lines={2}` মিলিয়ে: সার্চের Top result (গান ও browse), LinkResult, recents, podcast episode-এর নাম এবং Artist পেজের সেকশন কার্ডের নাম এখন `FitLines` (২ লাইন, শেষে fade)। Artist কার্ড আগে ১ লাইন sliding ছিল। সিনট্যাক্স ও pure টেস্ট পাস; CI/ফোনে অযাচাই। ৫-২০চ–ঝ CI বিল্ড পাস (ব্যবহারকারীর লগ; Kotlin warning নেই; ফোনে অযাচাই)।
  - **বাকি:** `HomeShortcuts`/`Crate`-এর ২ লাইন (ellipsis) মূলের CSS-এর সাথে মেলানো, "৫-২০ audit" নোট, `ErrorBoundary` সিদ্ধান্ত, স্টেজ ৬।
- **৫-২০ট।** সার্চের বাদ পড়া অ্যানিমেশন: Top result/browse কার্ড, recents, LinkResult-এ `slideUpOnce`; ফলাফলের সারি, "No results" ও লিংক-loading-এ ২০০ms fade-in (reduce-motion-এ বন্ধ)। `HomeShortcuts`/`Crate`-এর ২ লাইন ellipsis মূলেও `line-clamp` — বদল নেই। সিনট্যাক্স ও pure টেস্ট পাস; CI/ফোনে অযাচাই। সীমা: একই সার্চ আবার করলে কার্ড আর slide করে না।
  - **বাকি:** সার্চের chip sticky, tintHover, recents scroll-snap, light থিমে edge/shadow; সাইন-ইন ফাঁক (৫-২০ audit); `ErrorBoundary` সিদ্ধান্ত, স্টেজ ৬।
- **৫-২০ঠ।** Onboarding মূলের কাছে: `ui/onboarding/ObField.kt` (`.ob-field`: ভাসমান label, focus-এ hint, status good/warn, password reveal, IME), guest নাম ও account ফর্মে ব্যবহার, autofocus; `BackLink`; guest সারি/বোতামে press scale (০.৯৯/০.৯৮), disabled ০.৪; brand `ob-fade`; "Skip for now" বিন্যাস। account অংশে ACCOUNTS_ENABLED=false বলে পৌঁছানো যায় না। সিনট্যাক্স ও pure টেস্ট পাস; CI/ফোনে অযাচাই।
  - **বাকি:** account ফর্মের secondary বোতাম/"Sign in" লিংক রং/spinner/autofill (অগম্য, কম জরুরি; Google G লোগো যোগ করা হয়নি); সার্চের chip sticky, tintHover, recents scroll-snap; `ErrorBoundary` সিদ্ধান্ত, স্টেজ ৬।
- **৫-২০ড।** ৫-২০ঠ পর্যন্ত ব্যবহারকারী চেক করেছেন ("সব ঠিক আছে")। সার্চ: filter chips এখন `stickyHeader` (`.search-band`-এর মতো ৪৮dp scroll-এ পটভূমি ফোটে; blur নেই, ৯৪% base), loading-এ chips-এর পাশে spinner, খালি সার্চে chips দেখায় না (মূলের মতো)। সিনট্যাক্স ও pure টেস্ট পাস; CI/ফোনে অযাচাই।
  - **বাকি:** recents/filters/shortcut সারির scroll-snap (proximity); tintHover মাউস-hover বলে ফোনে লাগবে না; `ErrorBoundary` সিদ্ধান্ত, স্টেজ ৬।
- **৫-২০ঢ।** `scroll-snap: x proximity`: হোমের playlist strip ও সার্চের "Recently opened" সারি থামার পর কলামের শুরুর কাছে থাকলে সেখানে বসে (`ui/SnapMath.kt` + টেস্ট, `ui/components/ProximitySnap.kt`)। filter chips ও "Recent searches"-এর প্রস্থ অসমান, সেখানে দেওয়া হয়নি। ৩০% সীমা অনুমান (ব্রাউজারের proximity মান অনির্দিষ্ট)। সিনট্যাক্স ও pure টেস্ট (৪৩) পাস; CI/ফোনে অযাচাই।
  - **বাকি:** `ErrorBoundary` সিদ্ধান্ত (ব্যবহারকারীকে জিজ্ঞেস করা হয়েছে), স্টেজ ৬।
- **৫-২০ণ (ক্র্যাশ-রোধ)।** **ব্যবহারকারীর সিদ্ধান্ত:** ক্র্যাশ-রিপোর্ট পাতা/মেনু চাই না (`ErrorBoundary` বাদ, পরে যোগ কোরো না); লক্ষ্য অ্যাপ ক্র্যাশ না করা। করা হয়েছে: (ক) Rust `panic = "abort"` → `unwind`, ২১টি JNI entry `guard()`-এ (panic → Java `RuntimeException`); নতুন entry point যোগ করলে `guard` দিতেই হবে। (খ) সব দীর্ঘজীবী CoroutineScope-এ `util/Safety.kt`-এর `LogFailures`; নতুন scope-এও দিও। (গ) `requestFocus`, Settings `startActivity`, বড় ছবি (OOM) সুরক্ষিত। Rust test (লোকাল, cargo) ও release build পাস; Kotlin সিনট্যাক্স ও pure (৪৩) পাস; CI/ফোনে অযাচাই। সীমা: UI composition-এর ভিতরের ত্রুটি, সিস্টেমের memory kill ও decoder/driver-এর native ক্র্যাশ এতে ধরা পড়ে না।
  - **বাকি:** স্টেজ ৬ (README, CI, চূড়ান্ত zip)।
- **৬-১ (রিলিজ প্রস্তুতি)।** ৫-২০ণ ব্যবহারকারী বিল্ড করে যাচাই করেছেন (সমস্যা পাননি)। `README.md`; CI: ঐচ্ছিক signing secrets, আলাদা minified `Blutheist-release-test` APK (ব্যর্থ হলেও debug APK আটকায় না); `BLUTHEIST_TEST_SIGN`; proguard-এ `@JavascriptInterface` keep। Release build কখনো চালানো হয়নি: CI লগ দরকার। YAML parse পাস; Gradle বদল অযাচাই।
  - **বাকি:** ৬-২ release APK ফোনে যাচাই ও ফিক্স; ৬-৩ চূড়ান্ত zip। ঐচ্ছিক (ব্যবহারকারীর সিদ্ধান্ত): NewPipeExtractor ফলব্যাক। Room Lobby/InRoom/roomSync ও AccountModals: accounts বন্ধ বলে অগম্য, পোর্ট হয়নি।
- **৬-১ক (সাইনিং)।** মূল অ্যাপের key repo-র `main`-এ আছে (`scripts/android/blutheist-sideload.jks`, alias `blutheist`); secret না থাকলে CI সেটি পড়ে release সই করে (মূলের আচরণ)। `native` branch/zip-এ key রাখা হয় না; নতুন key বানিও না। debug APK অপরিবর্তিত। repo public: ব্যবহারকারীকে private করতে বলা হয়েছে। গান ঠিক চলছে বলে ব্যবহারকারী জানিয়েছেন: NewPipeExtractor আপাতত লাগবে না। CI-তে অযাচাই।
