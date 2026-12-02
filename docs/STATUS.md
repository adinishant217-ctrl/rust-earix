# Implementation status

Legend: **done** = implemented and covered by passing tests · **partial** = implemented
but incomplete for its slice · **planned** = not started · **blocked** = needs something
from outside this branch.

Last updated after a fully green GitHub Actions run
([46738247550](https://github.com/adinishant217-ctrl/rust-earix/actions/runs/46738247550),
commit `966bb01`): Rust fmt/clippy/tests, UniFFI bindings and the Android APK all
succeeded, and the `app-debug-apk` artifact was produced. The first green run
before the Home screen work was
[46689724243](https://github.com/adinishant217-ctrl/rust-earix/actions/runs/46689724243)
(commit `0481f76`).

## Rust (verified locally with `cargo test --workspace`)

| Slice | Status | Evidence |
|---|---|---|
| Queue, repeat, shuffle, move, remove | done | 14 queue tests |
| Crossfade envelope + trigger policy | done | envelope/timing tests |
| Download state machine + reconciliation | done | 7 download tests |
| Corrected auth (C1/C2) | done | golden vector + guard tests |
| Quality ladder | done | 6 selection tests |
| Range-aware resolver contract | done | 3 resolver tests |
| InnerTube player models | partial | player response only; browse/search models pending |
| LRC parsing, offset, active line | done | 9 lyrics tests |
| UniFFI boundary (queue, resolve, lyrics) | done | 9 ffi tests |
| `earix-store` (SQLite, migrations, import) | planned | — |
| `earix-room` (Listen Together) | planned | — |
| `earix-integrations` | planned | — |

Total at the time of writing: **72 Rust tests, 0 failures**, Clippy clean with `-D warnings`.

## Android

Build status comes from CI only; nothing here has run on a device.

| Slice | Status |
|---|---|
| Gradle project, Compose, Media3 deps | **build-verified** (CI produces `app-debug.apk`) |
| Three-tier extractor host behind `HostExtractor` | **build-verified**; tier 1 uses PipePipe's bundled decoder |
| Faraday/QuickJS on-device cipher engine | **not ported** — next extraction milestone |
| Search + results | implemented, unverified on device |
| Stream resolution + range/nonce decoration | implemented (Rust side tested) |
| Media3 session, background playback, notification | implemented, unverified on device |
| Queue wiring through Rust snapshots | implemented |
| Now Playing + synced lyrics UI | implemented, unverified on device |
| 403 refresh path | implemented (error-code trigger), unverified |
| Downloads, Listen Together | not implemented |
| Settings (see below) | implemented; JVM unit-tested, not device-verified |
| Library, playlists, home discovery, artist/album pages | not implemented |

## Build facts that cost a cycle each

These are recorded so the next change does not re-discover them:

- PipePipe's fork keeps its **own** `dev.maxrave.pipepipe.extractor.*` types, so it
  needs its own `Downloader` implementation (both `execute` and `executeAsync`);
  BravePipe keeps `org.schabi.newpipe.extractor.*`. Their `Response` constructors
  differ: PipePipe takes six arguments including the raw byte body, Brave five.
- Both forks expose `StreamingService.getSearchExtractor(query)`, which avoids the
  abstract `SearchExtractor` constructor and the query-handler factory.
- Kotlin must be 2.2.x: a transitive dependency ships `kotlin-stdlib` 2.2.21, whose
  metadata a 2.0 compiler cannot read.
- `compileSdk = 36` is required by the resolved AndroidX artifacts.
- An extractor fork pulls the full `protobuf-java`, which collides with Media3's
  `protobuf-javalite`; the full runtime is excluded.
- UniFFI 0.28 generates `val message` for a Rust error field named `message`, which
  Kotlin 2.2 rejects. The FFI error field is therefore named `detail`.
- In `android/app/build.gradle.kts`, `java` resolves to the project's `java`
  extension, so `java.util.Base64` is an unresolved reference; the script imports
  `java.util.Base64` at the top instead.
- AGP creates `preBuild` after evaluation, so a build script must not use
  `tasks.named("preBuild")` at top level; `tasks.matching { ... }.configureEach { }`
  is safe.

## Honesty notes

- No physical Android device or emulator has run this build. Nothing here is
  device-verified, and playback is **not** proven by a successful compile.
- YouTube extraction is not guaranteed; it depends on YouTube's player changes and
  on the extractor forks staying current. Tier failures are surfaced, not hidden.
- The reference's Faraday cipher engine is not yet ported, so tier 1 is weaker than
  the reference's tier 1. Tiers 2 and 3 are intact and ordered.
- `LICENSE` (GPL-3.0 text) is still missing from the tree; `NOTICE` records that it
  must be added before any distribution.

## Home screen and app opening (Liquid Glass redesign)

Implemented in this milestone; green on CI run
[46738247550](https://github.com/adinishant217-ctrl/rust-earix/actions/runs/46738247550)
(commit `966bb01`), which compiled the UI, ran the JVM greeting/dock tests and
packaged the wallpaper into the APK.

| Slice | Status |
|---|---|
| Supplied cosmic wallpaper as `res/drawable-nodpi/earix_home_background.webp` | implemented (768x1376 WebP, cropped to fill, neutral scrim only; assembled from `artwork/` parts at build time) |
| Reusable glass material (`GlassSurface`, `GlassCircleButton`) | implemented |
| Wordmark + tagline header, notification-only glass button | implemented |
| Greeting hero card with sound-wave badge and orbit decoration | implemented |
| Seven greetings, rotated per Home visit and persisted | implemented, JVM-tested |
| Your Playlists / Your Favorite Artists sections and add tiles | implemented (visual only; tiles open Library) |
| One continuous floating dock, five destinations, sliding indicator | implemented, JVM-tested order |
| Home as start destination; Search only from the dock; back returns Home | implemented |
| Search screen split out of the old single screen | implemented, same extractor path |
| Library / Listen Together / Settings destinations | placeholder empty states |
| Brand intro player (`assets/earix_intro.mp4`) | implemented; original clip supplied (2,940,117 bytes, no audio track); unverified on device |

### Intro asset

The intro VideoPlayer is wired to `android/app/src/main/assets/earix_intro.mp4`.
It plays once per cold start, full screen, `RESIZE_MODE_FIT` (original aspect
ratio, never cropped), original frame rate, with audio focus.

The supplied clip is committed there unchanged: 2,940,117 bytes, H.264
1080x1920, 60 fps, 3.98 s, SHA-256
`51bff0dd8368deaec781b6b467241b237a084b1a047ed5df5d770ddf5d494793`. The source
has **no audio track** (one `trak`, handler `vide`), which is expected and is why
no soundtrack is heard. The MP4 structure was verified with a box parser; the clip
has **not** been played on a device.

### Wallpaper asset

The artwork is committed as four base64 parts in `artwork/`
(`earix_home_background.webp.b64.001` - `.004`) because this workspace cannot push
binary blobs. The Gradle task `assembleHomeWallpaper` runs before `preBuild`,
concatenates the parts, base64-decodes them and writes
`android/app/src/main/res/drawable-nodpi/earix_home_background.webp`
(768x1376 WebP, 20,098 bytes). That generated file is git-ignored and rebuilt on
every build. The CI APK step asserts the drawable is packaged in `app-debug.apk`,
and run 46738247550 passed that check. To assemble it by hand:
`cat artwork/earix_home_background.webp.b64.* | base64 -d > android/app/src/main/res/drawable-nodpi/earix_home_background.webp`;
`artwork/README.md` describes replacing it with a new image later.

### Settings

One model, one store: `SettingsRepository` over `SharedPreferences` (file
`earix.settings`), read by the screen and applied live by the playback service.

Genuinely wired in this build:

- **Audio quality** — the selected id is passed to `resolveAudio`, so it drives
the Rust quality ladder (`low`/`normal`/`high`/`highest`, default highest).
- **Equalizer** — ten peaking biquads inserted into the ExoPlayer audio sink,
22 presets, preamp, reset. Applied without rebuilding the player.
- **Normalize volume** — block-RMS leveler in the same audio sink.
- **Skip silence** — `ExoPlayer.setSkipSilenceEnabled`, live.
- **Crossfade** (default off, 2-12 s) — fade-out/advance/fade-in driven by the
same timing policy as `earix-core/timing.rs`.
- **Save playback state** (default off) — queue, cursor and position persisted and
restored through `PlayerEngine.setQueue`, never by replacing the Rust queue.
- **Kill service on exit** (default on) / **Keep service alive** (default off) —
mutually exclusive in the repository, decided by `ServiceLifecycle`.
- **Clear listening history** — history is now recorded on successful playback, in
its own preference file, with a confirmation dialog; it deletes only that key.
- **Main lyrics provider** — LRCLIB (default), local `.lrc` files in
`files/lyrics/<videoId>.lrc`, or off. LRC parsing and sync stay in Rust.
- **App language** — English (default), Hindi, Spanish; per-app locale on
Android 13+, configuration override below it. Only the Settings screen's own
strings are translated so far.

Present but honestly unavailable (labelled `Not in this build`, not toggleable):
YouTube sign-in, automatic download of liked songs, explicit-content filtering
(the extractor exposes no explicit flag), automatic backup and playlist import
(no library/playlist database exists), and update checks (no update system).
Listen Together settings are deliberately absent until the feature exists.
The About Us body is blank pending copy.

### Not done in this milestone

- No playlist, artist or notification feature was invented: the add tiles and the
  notification button are wired to existing destinations or intentionally inert.
- Library and Listen Together are visual placeholders only.
- Settings is implemented, but the YouTube account, likes/downloads, explicit
  filtering, backup and update rows are honest "not in this build" rows.
- No device or emulator has rendered this UI, so none of it is device-verified.
