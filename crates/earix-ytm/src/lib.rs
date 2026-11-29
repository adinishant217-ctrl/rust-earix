#![cfg_attr(test, allow(clippy::unwrap_used, clippy::expect_used))]

//! YouTube Music integration for Earix.
//!
//! Scope: the catalogue request builder and the stream lifecycle. The three-tier
//! extractor (PipePipe local cipher → PipePipe remote cipher → BravePipe) stays
//! in the Android host behind [`extract::StreamExtractor`], exactly as the Batch 8
//! integration map requires.

pub mod auth;
pub mod extract;
pub mod models;
pub mod resolve;
pub mod select;

pub use extract::{ExtractError, ExtractedFormat, StreamExtractor};
pub use resolve::{StreamError, StreamRequest, StreamResolver, StreamUrl};
