//! Range-aware stream resolution (audit C2/B3, v1.1 §4.8, §5.3).
//!
//! A URL is never treated as permanent: every request names the byte range it
//! will read, and failures are typed so the player can distinguish "refresh the
//! URL" from "this video cannot be played".

use thiserror::Error;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StreamRequest {
    pub video_id: String,
    pub offset: u64,
    pub length: u64,
    pub cpn: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StreamUrl {
    pub url: String,
    pub itag: i32,
    /// Absolute Unix expiry, seconds, when the catalogue supplied one.
    pub expires_at: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum StreamError {
    #[error("stream URL expired")]
    Expired,

    #[error("stream URL rejected with 403")]
    Forbidden403,

    #[error("format no longer offered")]
    Gone,

    #[error("no playable format: {reasons:?}")]
    NoPlayableFormat { reasons: Vec<String> },

    #[error("network failure: {message}")]
    Network { message: String },
}

pub trait StreamResolver: Send + Sync {
    fn resolve(&self, request: &StreamRequest) -> Result<StreamUrl, StreamError>;
}

/// The reference's 5 MiB chunk boundary, kept because a bare media id resolves
/// to a file data source that dies non-retriably after cache eviction.
pub const CHUNK_BYTES: u64 = 10 * 512 * 1024;

pub fn is_expired(now_seconds: i64, expires_at: Option<i64>) -> bool {
    match expires_at {
        Some(expiry) => now_seconds >= expiry,
        None => false,
    }
}

/// Classify an HTTP status seen while reading a resolved URL.
pub fn classify_status(status: u16) -> Option<StreamError> {
    match status {
        403 => Some(StreamError::Forbidden403),
        410 => Some(StreamError::Gone),
        s if (500..=599).contains(&s) => Some(StreamError::Network {
            message: format!("upstream status {s}"),
        }),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn expiry_is_inclusive_of_the_deadline() {
        assert!(!is_expired(100, Some(101)));
        assert!(is_expired(101, Some(101)));
        assert!(is_expired(102, Some(101)));
        assert!(!is_expired(9_999_999_999, None));
    }

    #[test]
    fn status_classification_distinguishes_refresh_from_permanent() {
        assert_eq!(classify_status(403), Some(StreamError::Forbidden403));
        assert_eq!(classify_status(410), Some(StreamError::Gone));
        assert!(matches!(
            classify_status(503),
            Some(StreamError::Network { .. })
        ));
        assert_eq!(classify_status(206), None);
        assert_eq!(classify_status(200), None);
    }

    #[test]
    fn chunk_size_matches_the_reference() {
        assert_eq!(CHUNK_BYTES, 5 * 1024 * 1024);
    }

    struct Fixed;
    impl StreamResolver for Fixed {
        fn resolve(&self, r: &StreamRequest) -> Result<StreamUrl, StreamError> {
            if r.length > CHUNK_BYTES {
                return Err(StreamError::Network {
                    message: "range too large".into(),
                });
            }
            Ok(StreamUrl {
                url: format!(
                    "https://cdn.invalid/{}?range={}+{}",
                    r.video_id, r.offset, r.length
                ),
                itag: 140,
                expires_at: Some(1_700_000_000),
            })
        }
    }

    #[test]
    fn resolver_contract_is_range_aware() {
        let r = Fixed;
        let ok = r
            .resolve(&StreamRequest {
                video_id: "dQw4w9WgXcQ".into(),
                offset: 0,
                length: CHUNK_BYTES,
                cpn: "abcdefghijklmnop".into(),
            })
            .unwrap();
        assert!(ok.url.contains("range=0+5242880"));
        let err = r
            .resolve(&StreamRequest {
                video_id: "dQw4w9WgXcQ".into(),
                offset: 0,
                length: CHUNK_BYTES + 1,
                cpn: "abcdefghijklmnop".into(),
            })
            .unwrap_err();
        assert!(matches!(err, StreamError::Network { .. }));
    }
}
