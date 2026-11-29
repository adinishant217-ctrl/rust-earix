//! Typed core errors. No stringly-typed failure crosses a boundary.

use thiserror::Error;

#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum CoreError {
    #[error("invalid video id: {0}")]
    InvalidVideoId(String),

    #[error("queue is empty")]
    QueueEmpty,

    #[error("queue index {index} out of bounds (len {len})")]
    IndexOutOfBounds { index: usize, len: usize },

    #[error("unknown item: {0}")]
    UnknownItem(String),

    #[error("invalid repeat mode: {0}")]
    InvalidRepeat(String),
}
