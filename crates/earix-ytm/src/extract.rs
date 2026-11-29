//! The extraction boundary.
//!
//! Implemented by the Android host (three tiers, unchanged), called by Rust. The
//! interface is deliberately coarse: one call per track resolution, never per
//! audio frame or per playback operation.

use thiserror::Error;

#[derive(Debug, Clone, PartialEq)]
pub struct ExtractedFormat {
    pub itag: i32,
    pub url: String,
    pub mime: String,
    pub codecs: Option<String>,
    pub bitrate: i64,
    pub sample_rate: Option<i32>,
    pub content_length: Option<i64>,
    pub loudness_db: Option<f64>,
    pub is_audio: bool,
    pub is_manifest: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum ExtractError {
    #[error("all extraction tiers exhausted: {tiers_tried:?}")]
    TierExhausted { tiers_tried: Vec<String> },

    #[error("playability rejected: {reason}")]
    Playability { reason: String },

    #[error("network failure during extraction: {message}")]
    Network { message: String },
}

/// Host-provided extractor. Returns every candidate format; selection is Rust's.
pub trait StreamExtractor: Send + Sync {
    fn extract(&self, video_id: &str) -> Result<Vec<ExtractedFormat>, ExtractError>;
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Host(Vec<ExtractedFormat>);

    impl StreamExtractor for Host {
        fn extract(&self, _video_id: &str) -> Result<Vec<ExtractedFormat>, ExtractError> {
            Ok(self.0.clone())
        }
    }

    fn fmt(itag: i32, is_audio: bool) -> ExtractedFormat {
        ExtractedFormat {
            itag,
            url: format!("https://example.invalid/{itag}"),
            mime: if is_audio { "audio/mp4" } else { "video/mp4" }.into(),
            codecs: None,
            bitrate: 128_000,
            sample_rate: is_audio.then_some(44_100),
            content_length: None,
            loudness_db: None,
            is_audio,
            is_manifest: false,
        }
    }

    #[test]
    fn trait_is_object_safe_and_callable() {
        let host = Host(vec![fmt(140, true)]);
        let extracted = host.extract("dQw4w9WgXcQ").unwrap();
        assert_eq!(extracted.len(), 1);
        assert!(extracted[0].is_audio);
    }

    #[test]
    fn tier_exhaustion_carries_which_tiers_ran() {
        let err = ExtractError::TierExhausted {
            tiers_tried: vec!["local".into(), "pipepipe.dev".into(), "brave".into()],
        };
        assert!(err.to_string().contains("pipepipe.dev"));
    }
}
