//! Identifiers.

use crate::error::CoreError;
use std::fmt;

/// A YouTube video id.
///
/// Validated on construction so an empty or obviously malformed id cannot reach
/// the extractor or the database. The accepted alphabet matches what YouTube
/// actually serves (`A-Z a-z 0-9 - _`), 6..=32 characters.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct VideoId(String);

impl VideoId {
    pub fn parse(raw: impl AsRef<str>) -> Result<Self, CoreError> {
        let raw = raw.as_ref();
        if !(6..=32).contains(&raw.len()) {
            return Err(CoreError::InvalidVideoId(raw.to_owned()));
        }
        if !raw
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
        {
            return Err(CoreError::InvalidVideoId(raw.to_owned()));
        }
        Ok(Self(raw.to_owned()))
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }
}

impl fmt::Display for VideoId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl TryFrom<&str> for VideoId {
    type Error = CoreError;

    fn try_from(value: &str) -> Result<Self, Self::Error> {
        Self::parse(value)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_real_shaped_ids() {
        for id in ["dQw4w9WgXcQ", "KdrqFlzJXl9EcCwlmEy", "abc-_123"] {
            assert!(VideoId::parse(id).is_ok(), "{id} should be valid");
        }
    }

    #[test]
    fn rejects_empty_short_and_illegal() {
        for id in [
            "",
            "abc",
            "has space",
            "semi;colon",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        ] {
            assert_eq!(
                VideoId::parse(id),
                Err(CoreError::InvalidVideoId(id.to_owned())),
                "{id} should be rejected"
            );
        }
    }

    #[test]
    fn display_round_trips() {
        let id = VideoId::parse("dQw4w9WgXcQ").unwrap();
        assert_eq!(id.to_string(), "dQw4w9WgXcQ");
        assert_eq!(id.as_str(), "dQw4w9WgXcQ");
    }
}
