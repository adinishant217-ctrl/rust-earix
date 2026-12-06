#![cfg_attr(test, allow(clippy::unwrap_used, clippy::expect_used))]

//! Synchronised lyrics.
//!
//! V1 supports LRC (the format both YouTube Music community uploads and local
//! `.lrc` files use) plus a manual per-track offset. Timing is expressed in
//! milliseconds because that is what the player reports; parsing never rounds to
//! tenths, which is how a "synchronised" lyric view drifts.

pub mod lrc;

pub use lrc::{parse_lrc, parse_ttml, LyricLine, LyricWord, LyricsError, LyricsTimeline};
