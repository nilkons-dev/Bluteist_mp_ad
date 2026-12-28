# Blutheist (নেটিভ Android)

Kotlin + Jetpack Compose + Media3, ভারী হিসাব Rust-এ (JNI)। JavaScript নেই।

## APK বানানো (GitHub Actions)

`native` branch-এ push করলেই `Build Android APK` চলে।

| Artifact | কী |
|---|---|
| `Blutheist-apk` | debug APK (tag `v*` বা হাতে `release` চালালে release APK) |
| `Blutheist-release-test` | ছোট করা (R8) release APK, ফোনে পরীক্ষার জন্য। নিচের নিয়মে সই করা; key না পেলে debug key, তখন প্রকাশ করার জন্য নয় |
| `unit-test-report` | টেস্টের ফল |

## Release APK-র সই

Repository-তে secret না থাকলে CI `main` branch-এর `scripts/android/blutheist-sideload.jks` দিয়ে সই করে (মূল অ্যাপের key),
তাই `main` থেকে ফাইলটি মুছবেন না। নিজের key চাইলে Settings → Secrets and variables → Actions-এ রাখুন:
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`।
Repository public হলে key-টিও সবার হাতে: **private** রাখুন।

অন্য key-তে সই করা APK আগেরটির উপরে বসে না: আগে uninstall করতে হয়, তাতে অ্যাপের ডেটা মুছে যায়।
দরকার হলে আগে Settings থেকে backup export করুন।

## লোকাল পরীক্ষা

```sh
cargo test --manifest-path native/Cargo.toml
KOTLINC=/path/to/kotlinc/bin/kotlinc tools/kotlin-syntax-check.sh
KOTLINC_HOME=/path/to/kotlinc tools/kotlin-pure-tests.sh
```
