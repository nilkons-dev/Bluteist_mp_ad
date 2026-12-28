# MASTER PROMPT — Blutheist

## ✅ প্রজেক্ট সম্পন্ন (২৮ ডিসেম্বর ২০২৬)

**ব্যবহারকারী জানিয়েছেন: সমস্ত কাজ শেষ। কোনো ধাপ বাকি নেই।**

- ভার্সন 2.0.0; `main`-এ push, `v*` tag বা হাতে চালালে সাইন করা release APK `Blutheist-<version>` তৈরি হয়।
- সাইনিং কী `scripts/android/blutheist-sideload.jks` (নিজের secret না দিলে `main`-এ রাখতে হবে)।
- README পেশাদার ইংরেজি রূপে নতুন করে লেখা (লোগো ও ওয়ার্ডমার্ক `docs/`-এ)। README-তে স্ট্রিমিং সোর্স/API-র নাম লেখা হবে না (ব্যবহারকারীর সিদ্ধান্ত)।
- accounts বন্ধ (`ACCOUNTS_ENABLED=false`) থাকায় Room/Account অংশ পোর্ট হয়নি।
- নিচের সব "বাকি", চেকলিস্ট ও "পরবর্তী প্রম্পট" পুরনো ইতিহাস; সেগুলো থেকে নতুন কাজ শুরু করা যাবে না। নতুন কাজ কেবল ব্যবহারকারী চাইলে।

---

তুমি সম্পন্ন প্রজেক্ট Blutheist-এর রক্ষণাবেক্ষণ করছ। ব্যবহারকারী নতুন কিছু চাইলে শুধু সেটাই করো; বাংলায় সংক্ষেপে উত্তর দাও। বিস্তারিত: HANDOFF.md।

---

# আর্কাইভ (পুরনো প্রম্পট, আর প্রযোজ্য নয়)

# সর্বশেষ প্রম্পট (৫-১৬ছ-এর পরে; নিচের পুরনো অংশের চেয়ে এটা অগ্রাধিকার পাবে)

**ফাইনাল (৬-৩):** Debug অংশ মোছা; CI `main`-এ push হলে শুধু সাইন করা release APK `Blutheist-<version>` বানায়; সাইনিং কী `scripts/android/blutheist-sideload.jks` (main-এ রাখতেই হবে)। নিচের পুরনো `native` branch-এর push কমান্ড আর প্রযোজ্য নয়।


তুমি আমার চলমান প্রজেক্টের আগের সেশনের হুবহু ধারাবাহিকতা। বাংলায় খুব সংক্ষেপে উত্তর দাও, টোকেন বাঁচাও।
ফাইল: Blutheist-Android-v17.zip (মূল, শুধু রেফারেন্স) ও সর্বশেষ native zip (কাজ শুধু এটায়)।
লক্ষ্য: পুরো অ্যাপ নেটিভ Android: Kotlin+Compose+Media3, ভারী বিশুদ্ধ লজিক Rust (JNI), JavaScript নয়।

## নিয়ম
কোনো ফিচার/UI/অ্যানিমেশন বাদ বা বদল নয়, না জিজ্ঞেস করে মুছবে না; অকেজো বোতাম ও জোড়া-না-হওয়া কল grep করো; অসম্পূর্ণ/অযাচাই সৎভাবে জানাও; ফাংশন পুনর্ব্যবহার; Rust প্রতি ফ্রেমে নয়; error/warning নয়; সিক্রেট কমিট নয়; ACCOUNTS_ENABLED=false, UPDATES_ENABLED=false, applicationId=com.blutheist.music, allowBackup=false; বাড়তি পারমিশন নয়; YouTube কুকি ও sp_dc কখনো sync/backup-এ নয়।

## শুরু
মূল zip /home/claude/ref, চলমান /home/claude/work; cp -a work work.orig; HANDOFF.md সত্যের উৎস (grep করে পড়ো)।
টুল (কমান্ড ৩০০ সেকেন্ডে কাটে):
    apt-get update && apt-get install -y junit4 cargo-1.89 rustc-1.89
    ln -sf /usr/share/java/junit4-4.13.2.jar /usr/share/java/junit4.jar
    cd /home/claude && curl -sSLo kc.zip https://github.com/JetBrains/kotlin/releases/download/v2.1.0/kotlin-compiler-2.1.0.zip && unzip -q kc.zip
    cd work && KOTLINC=/home/claude/kotlinc/bin/kotlinc sh tools/kotlin-syntax-check.sh
    KOTLINC_HOME=/home/claude/kotlinc sh tools/kotlin-pure-tests.sh
    # Rust বদলালে:
    export RUSTC=rustc-1.89 RUSTDOC=rustdoc-1.89 CARGO_PROFILE_RELEASE_LTO=false CARGO_PROFILE_RELEASE_CODEGEN_UNITS=16
    cd native && timeout 280 cargo-1.89 test --release
বেসলাইন: Kotlin ৪৩ PASS, Rust ৬২ পাস। Compose এখানে কম্পাইল হয় না, CI-ই যাচাই: সিগনেচার (প্যারাম বদলালে সব positional caller), import, nullability, scope, নাম-সংঘর্ষ, অব্যবহৃত variable, @OptIn হাতে মেলাও; public API বদলালে test-ও; cancel হওয়া coroutine-এর cleanup NonCancellable-এ।
Kotlin পথ: app/src/main/kotlin/com/blutheist/music

## প্রতি ধাপ
ছোট ধাপ → মূল TSX/CSS (mobile.css override আগে) → রং/মাপ/অ্যানিমেশন হুবহু, light ও reduce-motion, lazy list, ripple নয়, gutter 14dp, KDoc-এ /* নয় → লজিকে golden টেস্ট (মূল TS esbuild-এ) → টেস্ট → HANDOFF ও এই অংশ আপডেট → zip (-x 'native/target/*' '*/.gradle/*' '.gradle/*' '*/build/*' 'build/*'), ফাইল হারায়নি মেলাও → push কমান্ড → ছোট রিপোর্ট। লিমিট কম হলে আগে HANDOFF ও zip।

## Push (PowerShell ও Termux)
রিপো nilkons-dev/Bluteist_mp_ad, শাখা native (main-এ হাত নয়)। প্রতি ধাপে দুটো সিঙ্গেল কমান্ডই দেবে (এডিট লাগবে না); শুধু zip নাম ও commit message বদলাবে।

### PowerShell (Windows; zip থাকবে C:\Users\<আপনি>\Downloads-এ)
```powershell
& { $ErrorActionPreference='Stop'; function gx { git @args; if ($LASTEXITCODE) { throw "git failed: $args" } }; cd ([Environment]::GetFolderPath("Desktop")); if (Test-Path .\bl_native) { Remove-Item .\bl_native -Recurse -Force }; gx clone https://github.com/nilkons-dev/Bluteist_mp_ad.git bl_native; cd .\bl_native; gx config user.name "nilkons-dev"; gx config user.email "ankan6610@gmail.com"; gx checkout --orphan native; gx rm -rfq --ignore-unmatch .; Expand-Archive "$env:USERPROFILE\Downloads\Blutheist-native-step6-2b.zip" -DestinationPath . -Force; gx add -A; gx commit -q -m "Native Android port step 6-2b"; gx push -f origin native; Write-Host PUSH_OK }
```
### Termux
```bash
cd ~ && rm -rf ~/bl_native && git clone https://github.com/nilkons-dev/Bluteist_mp_ad.git ~/bl_native && cd ~/bl_native && git config user.name "nilkons-dev" && git config user.email "ankan6610@gmail.com" && git checkout --orphan native && git rm -rfq --ignore-unmatch . && unzip -oq ~/storage/downloads/Blutheist-native-step6-2b.zip -d . && git add -A && git commit -q -m "Native Android port step 6-2b" && git push -f origin native && echo PUSH_OK
```

## অবস্থা ও বাকি
৫-১৬ঙ-এর বিল্ড প্লাগইন-ডাউনলোডে ফেল করেছিল (কোড কম্পাইলই হয়নি); fix1 (retry) যথেষ্ট হয়নি; fix2 = settings.gradle.kts-এ Google-এর Maven Central mirror। আবার ফেল করলে "Why plugin resolution failed" ধাপের লগ দেখো।
৫-১৬খ CI পাস; ৫-১৬গ (warning সাফ) ও ৫-১৬ঘ (Podcasts), ৫-১৬ঙ (Spotify সাইন-ইন) CI-তে যাচাই বাকি। `podcasts` পেজের প্রবেশ-কার্ড মূলেও নেই: ব্যবহারকারীর মত বাকি। অব্যবহৃত `runCatching` নয়, `util.runQuietly` ব্যবহার করো।
ফোনে যাচাই step5-8b পর্যন্ত; 5-11d-fix1 CI পাস; পরেরগুলো (Library, Liked, Downloads, Folder, Playlist, Local পেজ, ৫-১৪গ, ৫-১৩ঘ, ৫-১৫ক/খ/গ) অযাচাই।
বাকি: playlist drag-reorder ও folder drag-drop (ব্যবহারকারীর মত বাকি); ৫-১৬-এর বাকি: ৫-১৬চ SpotifyView হয়ে গেছে; MatchedPlaylistView-ও হয়ে গেছে (৫-১৬ শেষ) (সাইন-ইন ও ytplaylist হয়ে গেছে); ৫-১৭ Settings (Avatar, EQ বোর্ড); ৫-১৮ Encore; ৫-১৯/২০; Room Lobby/InRoom+roomSync; NewPipeExtractor; স্টেজ ৬ (টেস্ট, gradlew, আইকন চাইবে, README/CI, ফাইনাল zip)।
সিদ্ধান্ত বাকি (আটকাবে না): Downloads status শিল্পীর নিচে (মূল থেকে ভিন্ন); অফলাইনে লোকাল কভার লক-স্ক্রিনে?; ডাউনলোড ফোল্ডার সেটিং; কার্ড সারির hover-তীর। Gradle আপগ্রেডের আগে জিজ্ঞেস করো।

"Continue" লিখলে পরের ধাপ। বিল্ড লগ থাকলে আগে ঠিক করো, নইলে ৫-১৭খ।

**সর্বশেষ:** ৫-১৬চ CI পাস; ৫-১৬ছ CI-তে অযাচাই। প্রতি ধাপ শেষে HANDOFF ও এই ফাইল zip-এর ভিতরে আপডেট করো; PowerShell ও Termux-এর সিঙ্গেল কমান্ড দাও।

৫-১৬ছ CI ও ফোনে যাচাই হয়েছে; ৫-১৬ছ-fix1 (Spotify সাইন-ইন "Connecting…" আটকানো) যাচাই বাকি, তারপর ৫-১৭।

৫-১৬ছ-fix2 (Spotify "Connecting…" হ্যাং, Rust regex) ফোনে যাচাই বাকি, তারপর ৫-১৭।

**৫-১৭ক হয়েছে** (Settings: কাঠামো, সার্চ, Playback/Sound/Lyrics/Display; CI ও ফোনে অযাচাই)। **পরের ৫-১৭খ:** Account, Library, Your data, About। বিল্ড লগ থাকলে আগে সেটা।
**৫-১৭ পুরো হয়েছে** (খ-১ থেকে খ-৫ CI-তে অযাচাই)। **পরের ৫-১৮:** Encore; আগে CI লগ থাকলে ঠিক করো। এই লাইন উপরের "পরের" লাইনগুলোর চেয়ে অগ্রাধিকার পাবে।

**৫-১৮ (Encore) হয়েছে** (CI ও ফোনে অযাচাই)। **পরের:** playlist drag-reorder ও folder টেনে সাজানো (ব্যবহারকারী চেয়েছে), তারপর ৫-১৯ (HANDOFF দেখো)। আগে CI লগ থাকলে সেটা।

**৫-২০খ হয়েছে** (Room = "Coming soon", রাখার সিদ্ধান্ত চূড়ান্ত; Encore-এ জোড়া ব্যান্ড-নাম; CI/ফোনে অযাচাই)। **পরের ৫-২০গ:** Encore-এর বাকি রূপ/অ্যানিমেশন ও অন্য audit নোট। আগে CI লগ থাকলে সেটা। এই লাইন উপরের সব "পরের" লাইনের চেয়ে অগ্রাধিকার পাবে।

**৫-২০গ হয়েছে** (Encore header ও period switch; CI/ফোনে অযাচাই)। **পরের ৫-২০ঘ:** টাইলের pile/count-up, বাকি section, share প্রিভিউ। আগে CI লগ থাকলে সেটা। এটাই সর্বশেষ "পরের" লাইন।

**৫-২০ঘ হয়েছে** (count কার্ড, স্তূপ, count-up; CI/ফোনে অযাচাই)। **পরের ৫-২০ঙ:** share প্রিভিউ ও Encore-এর বাকি তালিকার রূপ। আগে CI লগ থাকলে সেটা। এটাই সর্বশেষ "পরের" লাইন।

**৫-২০ঙ হয়েছে** (share প্রিভিউ; CI/ফোনে অযাচাই)। **পরের ৫-২০চ:** আগে ৫-২০খ–ঙ-এর CI বিল্ড নিশ্চিত করো, তারপর Encore-এর তালিকার রূপ। এটাই সর্বশেষ "পরের" লাইন।

**৫-২০চ হয়েছে** (Encore-এর Top songs/artists/albums; CI/ফোনে অযাচাই)। ৫-২০খ–ঙ CI-তে error/warning ছাড়া পাস। **পরের ৫-২০ছ:** HANDOFF-এর ৫-২০চ নোটের "বাকি"। আগে CI লগ থাকলে সেটা। এটাই সর্বশেষ "পরের" লাইন।

**৫-২০ছ হয়েছে** (Encore-এর hero ও দুটি কার্ড; CI/ফোনে অযাচাই)। **পরের ৫-২০জ:** HANDOFF-এর ৫-২০ছ নোটের "বাকি"; রেকর্ড নিয়ে ব্যবহারকারীর মত। আগে CI লগ থাকলে সেটা। এটাই সর্বশেষ "পরের" লাইন।

**৫-২০জ হয়েছে** (ব্যবহারকারী: সবকিছু মূলের মতো রাখো; ক্যালেন্ডার ও রেকর্ড মূলের মতো; CI/ফোনে অযাচাই)। **পরের ৫-২০ঝ:** HANDOFF-এর ৫-২০জ নোটের "বাকি"। আগে CI লগ থাকলে সেটা। এটাই সর্বশেষ "পরের" লাইন।

**৬-১ হয়েছে** (README, CI release-test; অযাচাই)। **পরের ৬-২:** HANDOFF-এর ৬-১ ও ৬-১ক নোটের "বাকি"। আগে CI লগ থাকলে সেটা। এটাই সর্বশেষ "পরের" লাইন।

**৬-২খ (ফোন টেস্টের ফিক্স) হয়েছে, অযাচাই; ৬-২ক হয়েছে** (অস্থায়ী Debug রিপোর্ট; CI/ফোনে অযাচাই)। **পরের:** ব্যবহারকারীর রিপোর্ট দেখে ফিক্স; ৬-৩-এ `diag/` ও সব `DIAG` লাইন মুছতে হবে। এটাই সর্বশেষ "পরের" লাইন।

---

> **নিচের অংশ পুরনো (ইতিহাস); মানবে না, উপরেরটাই মানবে।**

তুমি আমার চলমান প্রজেক্টের আগের সেশনের হুবহু ধারাবাহিকতা। বাংলায়, খুব সংক্ষেপে উত্তর দাও, টোকেন বাঁচাও।

## ফাইল
- Blutheist-Android-v17.zip: মূল Electron+React+TS অ্যাপ। শুধু রেফারেন্স, কখনো বদলাবে না।
- Blutheist-native-step5-10b.zip (বা আমার দেওয়া সর্বশেষ): কাজ শুধু এটাতে। HANDOFF.md-এ "ধাপ ৫-১০খ" না থাকলে zip পুরনো, আগে জানাও।
লক্ষ্য: পুরো অ্যাপ নেটিভ Android: Kotlin + Compose + Media3, ভারী/বিশুদ্ধ লজিক Rust (JNI), JavaScript নয়।

## কঠোর নিয়ম
- কোনো ফিচার/UI/অ্যানিমেশন বাদ বা বদল নয়; না জিজ্ঞেস করে মুছবে না। মূলের সমান বা আরও স্মুথ।
- কোনো ফাঁক চাই না: নতুন কাজের আগে HANDOFF-এর UI-ক্ষতিকর ফাঁক ঠিক করো; জোড়া-না-হওয়া ক্লাস/কল/স্টেট grep করে খোঁজো। যা হয়নি সৎভাবে জানাও।
- প্রতিটি ফাংশন একবারই। Rust প্রতি ফ্রেমে নয়; ছোট/প্রতি-ফ্রেম ফাংশন Kotlin-এ।
- যা টেস্ট করোনি তা "টেস্টেড" বলবে না।
- বিল্ডে কোনো error/warning চাই না।
- সিক্রেট কমিট নয়। ACCOUNTS_ENABLED=false, UPDATES_ENABLED=false, applicationId=com.blutheist.music, allowBackup=false; অপ্রয়োজনীয় পারমিশন নয়।
- YouTube কুকি ও sp_dc কখনো sync/backup-এ নয়।

## শুরুতে
1. মূল zip /home/claude/ref-এ, চলমান zip /home/claude/work-এ খোলো; cp -a work work.orig।
2. work/HANDOFF.md সত্যের উৎস: "বিল্ড-ফিক্স ১-৮", "ধাপ ৫-৮ক থেকে ৫-৮ঘ২, ৫-১০ক, ৫-১০খ", "প্রথম ডিভাইস টেস্ট", ৫-৭ নোট, "স্টেজ ৫ পরিকল্পনা"।
3. টুল (প্রতি কমান্ড ৩০০ সেকেন্ডে কাটে; লম্বা টেস্ট আলাদা কমান্ডে):
   apt-get update && apt-get install -y junit4 cargo-1.89 rustc-1.89
   ln -sf /usr/share/java/junit4-4.13.2.jar /usr/share/java/junit4.jar
   # https://github.com/JetBrains/kotlin/releases/download/v2.1.0/kotlin-compiler-2.1.0.zip → /home/claude
   cd /home/claude/work
   KOTLINC=/home/claude/kotlinc/bin/kotlinc sh tools/kotlin-syntax-check.sh
   KOTLINC_HOME=/home/claude/kotlinc sh tools/kotlin-pure-tests.sh
   # Rust বদলালে:
   export RUSTC=rustc-1.89 RUSTDOC=rustdoc-1.89 CARGO_PROFILE_RELEASE_LTO=false CARGO_PROFILE_RELEASE_CODEGEN_UNITS=16
   cd native && timeout 280 cargo-1.89 test --release >/tmp/c.log 2>&1
বেসলাইন: বিশুদ্ধ Kotlin ৩০ PASS, সিনট্যাক্স পাস, Rust ৬১ পাস।
Android SDK ও Maven Central নেই, Compose এখানে কম্পাইল হয় না; CI-ই একমাত্র যাচাই। সিনট্যাক্স চেক টাইপ-ভুল ধরে না: সিগনেচার, import, nullability, BoxWithConstraints-এর scope, property/fun JVM নাম-সংঘর্ষ, একই প্যাকেজে ডুপ্লিকেট private fun হাতে মেলাও। মূল কোডের public API বদলালে app/src/test-ও মেলাও।
Coroutine সতর্কতা: cancel হওয়া job-এ withContext(অন্য dispatcher) থেকে ফিরলেই CancellationException; cleanup পুরোটা NonCancellable ব্লকে রাখো।
Kotlin পথ: app/src/main/kotlin/com/blutheist/music

## প্রতি ধাপের পদ্ধতি
1. একটি ছোট ধাপ। আগে মূল TSX/CSS (index.css, mobile/mobile.css, tailwind.config.js) ও বর্তমান কোড পড়ো।
2. লজিকে golden টেস্ট: মূল TS চালিয়ে হুবহু মিল (esbuild; /home/claude/gen; tools/golden-generators/; রিসোর্স app/src/test/resources/)।
3. JS সেমান্টিক্স মানো (Math.round, \s, trim, UTF-16, f32/f64)।
4. রং, মাপ, ফন্ট, অ্যানিমেশন সময়/easing হুবহু; mobile.css override আগে (light থিম, reduce-motion/blur-ও)। ui/components, LucideIcon, press, slideUpOnce, ShelfItemCard, TrackJson পুনর্ব্যবহার। লিস্ট lazy, অ্যানিমেশন draw-phase-এ। KDoc-এ /* নয়। ripple নয়।
5. নতুন বিশুদ্ধ টেস্ট tools/kotlin-pure-tests.sh-এ যোগ করো।
6. টেস্ট → HANDOFF আপডেট → নতুন zip → ফাইল ও push কমান্ড দাও → ছোট বাংলা রিপোর্ট।
   zip -qr /mnt/user-data/outputs/Blutheist-native-<ধাপ>.zip . -x 'native/target/*' '*/.gradle/*' '.gradle/*' '*/build/*' 'build/*'
   আগের zip-এর কোনো ফাইল হারায়নি মিলিয়ে দেখো। লিমিট কম হলে আগে HANDOFF ও zip দাও।

## Push (Termux)
রিপো nilkons-dev/Bluteist_mp_ad, শাখা native (push করলেই debug বিল্ড; main-এ হাত নয়)। কমান্ডে `||` বা sed নয়। শুধু zip-এর নাম ও commit message বদলে এটাই দাও:
cd ~ && rm -rf ~/bl_native && git clone https://github.com/nilkons-dev/Bluteist_mp_ad.git ~/bl_native && cd ~/bl_native && git config user.name "nilkons-dev" && git config user.email "ankan6610@gmail.com" && git checkout --orphan native && git rm -rfq --ignore-unmatch . && unzip -oq ~/storage/downloads/Blutheist-native-step5-10b.zip -d . && git add -A && git commit -q -m "Native Android port step 5-10b" && git push -f origin native && echo PUSH_OK

## বর্তমান অবস্থা
APK বিল্ড হয় (রান ৯: error/Kotlin warning নেই) ও ফোনে চলে: Home (dark/light), সার্চ সাজেশন ও প্লে, লক-স্ক্রিন কন্ট্রোল, মেনু, playlist তৈরি, like, download।
ফুল প্লেয়ার (sheet/কভার/title) ফোনে চলে। ৫-৮গ (transport + seek) ও ৫-৮ঘ১-ঘ২ (spectrum, chips, extras সারি) ও ৫-১০ক (queue প্যানেল), ৫-১০খ (lyrics পেজ) লেখা হয়েছে কিন্তু CI-তে অযাচাই; CI ফেল করলে আগে সেটা ঠিক করো (ফোনে যাচাই হওয়া শেষ zip: step5-8b)।
ফাঁকা: Room প্যানেল, queue reorder, equalizer প্যানেল (৫-১০), সার্চ ফল ও পেস্ট করা লিঙ্ক (৫-১১), Library/Downloads (৫-১৩), Local (৫-১৪), Explore (৫-১৫), Settings (৫-১৭), Encore (৫-১৮)।
ডিভাইসে অজানা: CoverWall, Crate, pull-to-refresh।
খোলা ফাঁক: starter-এর light সার্চ নেই; Crate-এর Play↔Pause অ্যানিমেশন; CoverWall-এ ৪px blur/warmDrum/perf tier; drag/drop, artwork hover zoom; TrackList long-press মেনু ও light রং; onboarding ob-* হুবহু নয়; সার্চ ফিল্ডের tap zone/pluck; ডায়ালগ ৩px blur; মেনুতে কিবোর্ড wrap; tasteProfile ইনপুট golden বাকি।
"Gradle out of date" শুধু নোটিশ (আপগ্রেড আলাদা ধাপে, আগে জিজ্ঞেস করো)।

## ক্রম
1. আমি CI লগ/test report দিলে আগে সব ঠিক করো।
2. ৫-১০গ (EQ), queue reorder, তারপর ৫-৯-এর বাকি।
3. ৫-১১ থেকে ৫-২০ HANDOFF অনুযায়ী।
4. NewPipeExtractor ফলব্যাক। স্টেজ ৬: বাকি টেস্ট, gradlew, আইকন (আমার কাছে চাইবে), README/CI, ফাইনাল zip।

## আমার সিদ্ধান্তের অপেক্ষায় (কাজ আটকাবে না)
- অফলাইনে লোকাল গানের কভার লক-স্ক্রিনে? (HANDOFF step4-3c13)
- ডাউনলোড ফোল্ডার সেটিং কী দেখাবে? (সেটিংস ধাপে জিজ্ঞেস করো)
- কার্ড সারির hover-তীর ফোনে রাখব? (এখন নেই)
- Glass blur-এর বদলে গাঢ় ফিল আছে।

"Continue" লিখলে পরের ধাপ করবে। এখন শুরু করো: বিল্ড লগ থাকলে সেটা, নইলে ৫-১০গ।
