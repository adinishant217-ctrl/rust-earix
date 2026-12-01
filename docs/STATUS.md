# Implementation status

Legend: **done** = implemented and covered by passing tests · **partial** = implemented
but incomplete for its slice · **planned** = not started · **blocked** = needs something
from outside this branch.

Last updated for the first GitHub Actions build.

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

## Android (build status comes from CI only)

| Slice | Status |
|---|---|
| Gradle project, Compose, Media3 deps | implemented, CI builds it |
| Three-tier extractor host behind `HostExtractor` | implemented; tier 1 uses PipePipe's bundled decoder |
| Faraday/QuickJS on-device cipher engine | **not ported** — next extraction milestone |
| Search + results | implemented, unverified on device |
| Stream resolution + range/nonce decoration | implemented (Rust side tested) |
| Media3 session, background playback, notification | implemented, unverified on device |
| Queue wiring through Rust snapshots | implemented |
| Now Playing + synced lyrics UI | implemented, unverified on device |
| 403 refresh path | implemented (error-code trigger), unverified |
| Downloads, Listen Together, equalizer, crossfade UI | not implemented |
| Library, playlists, home discovery, artist/album pages | not implemented |

## Honesty notes

- No physical Android device or emulator has run this build. Nothing here is
  device-verified.
- YouTube extraction is not guaranteed; it depends on YouTube's player changes and
  on the extractor forks staying current. Tier failures are surfaced, not hidden.
- The reference's Faraday cipher engine is not yet ported, so tier 1 is weaker than
  the reference's tier 1. Tiers 2 and 3 are intact and ordered.
