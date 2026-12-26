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
