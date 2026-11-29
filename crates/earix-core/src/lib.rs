#![cfg_attr(test, allow(clippy::unwrap_used, clippy::expect_used))]

//! Earix core: pure domain logic. No I/O, no platform types, no async.
//!
//! Everything here is deterministic and unit-testable, which is the point: the
//! queue, the transition policy and the download state machine are where the
//! current Android and desktop implementations have drifted apart.

pub mod download;
pub mod envelope;
pub mod error;
pub mod ids;
pub mod queue;
pub mod timing;

pub use error::CoreError;
pub use ids::VideoId;

/// A monotonically increasing revision, bumped by every state mutation.
///
/// Consumers compare revisions instead of diffing state, so two UI surfaces
/// cannot show different tracks while claiming to be current.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Default)]
pub struct Revision(pub u64);

impl Revision {
    pub fn next(self) -> Self {
        Self(self.0.saturating_add(1))
    }
}
