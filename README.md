<div align="center">

<img src="docs/logo.png" width="120" alt="Blutheist logo">

<br><br>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/wordmark-dark.png">
  <img src="docs/wordmark-light.png" width="340" alt="Blutheist">
</picture>

### Beyond Music. Beyond Ordinary.

A professional music application for Android, by **Bluetheist**.

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-111111)
![Version](https://img.shields.io/badge/version-2.0.0-1f6feb)
![Built with](https://img.shields.io/badge/built%20with-Kotlin%20%2B%20Rust-111111)

</div>

---

## About

Blutheist is a thoughtfully engineered music player built around the art of listening. Combining a refined dark interface with powerful audio features, it delivers a seamless environment where your music takes center stage. Every element is designed with purpose, bringing together performance, personalization and simplicity to create a listening experience that feels entirely your own.

## Features

### Your music, your library
- Playlists, favorites and downloads in one unified library
- Local music folders, each kept as its own collection
- Offline downloads with selectable quality
- Playlist import from a Spotify link, a CSV file or a list of songs

### Precision in every sound
- 10-band equalizer
- Real-time audio visualizer
- Crossfade between tracks
- Background playback with lock-screen and notification controls

### Lyrics in perfect sync
- Synchronized lyrics that follow each song
- Adjustable timing to keep every line aligned

### Made for you
- Dark and light themes
- Listening replay with your top artists and tracks
- Backup and restore of your data

## Privacy

You can start listening without creating an account. Your music library and personal settings are stored on your device.

## Installation

1. Download the latest `Blutheist-<version>.apk`.
2. Open the file on your Android device (Android 8.0 or later).
3. If prompted, allow installation from this source.

An APK signed with a different key cannot be installed over an existing one. If you have to uninstall first, export a backup from **Settings** beforehand, because uninstalling removes the app's data.

## For developers

**Stack:** Kotlin, Jetpack Compose, Media3 and a Rust core (JNI).

A push to `main`, a `v*` tag or a manual run of the **Build Android APK** workflow produces a signed release APK named `Blutheist-<version>`.

To use your own signing key, add these repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

Local checks:

```sh
cargo test --manifest-path native/Cargo.toml
KOTLINC=/path/to/kotlinc/bin/kotlinc tools/kotlin-syntax-check.sh
KOTLINC_HOME=/path/to/kotlinc tools/kotlin-pure-tests.sh
```

---

<div align="center">

**Built with Purpose. Designed for Music. Defined by You.**

© 2026 Bluetheist. All rights reserved.

</div>
