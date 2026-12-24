# Earix — Aeri Android beta

This branch replaces the previous Rust Earix implementation with the upstream Aeri (formerly ytm-rs) Rust application and its experimental Android port.

## Source and attribution

- Upstream: https://github.com/Grace-Rasaily780/ytm-rs
- Pinned upstream commit: `75b3b3e5037607d6179b297807b46144cadc37e4`
- Upstream Android port branch: `android-port`
- License: GPL-3.0. The upstream source and its license are retained as a Git submodule at `aeri/`. Keep the license, copyright notices, and attribution when modifying or distributing this beta.

## Android beta build

GitHub Actions builds an arm64 Android APK from the pinned Aeri source. Open Actions → **Aeri Android beta** → latest successful run → Artifacts → `aeri-android-beta-arm64`.

This is an experimental upstream Android port, not a completed native Android product. Its UI, playback engine, and application logic are Rust; a small Android Java Activity/PlaybackService bridge remains necessary for Android lifecycle, notifications, media session and background playback. The upstream README lists known limitations, including verification-window-dependent lyrics sources and possible playback-source fallback requirements.

YouTube/YouTube Music availability and extraction are not guaranteed. Network, regional, account, upstream API, and extractor changes can affect individual songs. A successful APK build is not proof that every song plays; test playback on a real device before treating this as a usable beta.

## Project structure

- `aeri/`: pinned upstream Aeri Rust application and experimental Android port.
- `.github/workflows/android-beta.yml`: arm64 Android beta build and artifact upload.


Beta build workflow: `.github/workflows/android-beta.yml`.
