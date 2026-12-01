//! Quality ladder and format selection (audit §4, v1.1 §4.8).

use crate::extract::ExtractedFormat;
use thiserror::Error;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AudioQuality {
    Low,
    Normal,
    High,
    Highest,
}

impl AudioQuality {
    /// Preference order: m4a twins first, then opus, then anything.
    pub fn itags(self) -> &'static [i32] {
        match self {
            Self::Low => &[139, 140, 251],
            Self::Normal => &[140, 251, 139],
            Self::High => &[141, 251, 140],
            Self::Highest => &[251, 141, 140],
        }
    }

    pub fn parse(raw: &str) -> Self {
        match raw {
            "low" => Self::Low,
            "high" => Self::High,
            "highest" => Self::Highest,
            _ => Self::Normal,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VideoQuality {
    P360,
    P720,
    P1080,
}

impl VideoQuality {
    pub fn itags(self) -> &'static [i32] {
        match self {
            Self::P360 => &[18, 243, 134, 396],
            Self::P720 => &[22, 136, 247, 398],
            Self::P1080 => &[137, 248, 399, 22, 18],
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum SelectError {
    #[error("no playable {kind} format in {count} candidates")]
    NoPlayableFormat { kind: &'static str, count: usize },
}

/// Pick an audio format by the ladder, then by bitrate.
pub fn select_audio(
    formats: &[ExtractedFormat],
    quality: AudioQuality,
) -> Result<&ExtractedFormat, SelectError> {
    for itag in quality.itags() {
        if let Some(f) = formats
            .iter()
            .find(|f| f.itag == *itag && f.is_audio && !f.url.is_empty())
        {
            return Ok(f);
        }
    }
    formats
        .iter()
        .filter(|f| f.is_audio && !f.url.is_empty())
        .max_by_key(|f| f.bitrate)
        .ok_or(SelectError::NoPlayableFormat {
            kind: "audio",
            count: formats.len(),
        })
}

/// Pick a video format by the ladder; muxed manifests are preferred when asked.
pub fn select_video(
    formats: &[ExtractedFormat],
    quality: VideoQuality,
    muxed: bool,
) -> Result<&ExtractedFormat, SelectError> {
    if muxed {
        if let Some(f) = formats
            .iter()
            .filter(|f| f.is_manifest && !f.url.is_empty())
            .max_by_key(|f| f.bitrate)
        {
            return Ok(f);
        }
    }
    for itag in quality.itags() {
        if let Some(f) = formats
            .iter()
            .find(|f| f.itag == *itag && !f.is_audio && !f.url.is_empty())
        {
            return Ok(f);
        }
    }
    formats
        .iter()
        .filter(|f| !f.is_audio && !f.url.is_empty())
        .max_by_key(|f| f.bitrate)
        .ok_or(SelectError::NoPlayableFormat {
            kind: "video",
            count: formats.len(),
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fmt(itag: i32, audio: bool, bitrate: i64) -> ExtractedFormat {
        ExtractedFormat {
            itag,
            url: format!("https://cdn.invalid/{itag}"),
            mime: "audio/mp4".into(),
            codecs: None,
            bitrate,
            sample_rate: None,
            content_length: None,
            loudness_db: None,
            is_audio: audio,
            is_manifest: false,
        }
    }

    #[test]
    fn prefers_configured_itag() {
        let formats = vec![
            fmt(139, true, 48_000),
            fmt(140, true, 128_000),
            fmt(251, true, 160_000),
        ];
        let picked = select_audio(&formats, AudioQuality::Normal).unwrap();
        assert_eq!(picked.itag, 140);
        let picked = select_audio(&formats, AudioQuality::Highest).unwrap();
        assert_eq!(picked.itag, 251);
    }

    #[test]
    fn falls_back_to_highest_bitrate_audio() {
        let formats = vec![fmt(999, true, 64_000), fmt(998, true, 256_000)];
        assert_eq!(
            select_audio(&formats, AudioQuality::High).unwrap().itag,
            998
        );
    }

    #[test]
    fn ignores_non_audio_and_empty_urls() {
        let mut silent = fmt(140, true, 999_999);
        silent.url = String::new();
        let formats = vec![fmt(137, false, 5_000_000), silent, fmt(251, true, 160_000)];
        assert_eq!(
            select_audio(&formats, AudioQuality::Normal).unwrap().itag,
            251
        );
    }

    #[test]
    fn no_audio_is_a_typed_error_not_empty() {
        let formats = vec![fmt(137, false, 5_000_000)];
        assert_eq!(
            select_audio(&formats, AudioQuality::Normal),
            Err(SelectError::NoPlayableFormat {
                kind: "audio",
                count: 1
            })
        );
    }

    #[test]
    fn video_ladder_and_manifest_preference() {
        let mut hls = fmt(96, false, 0);
        hls.is_manifest = true;
        hls.url = "https://cdn.invalid/manifest.m3u8".into();
        let formats = vec![fmt(18, false, 500_000), fmt(136, false, 2_000_000), hls];
        assert_eq!(
            select_video(&formats, VideoQuality::P720, false)
                .unwrap()
                .itag,
            136
        );
        assert_eq!(
            select_video(&formats, VideoQuality::P720, true).unwrap().itag,
            96
        );
    }

    #[test]
    fn quality_parse_defaults_to_normal() {
        assert_eq!(AudioQuality::parse("high"), AudioQuality::High);
        assert_eq!(AudioQuality::parse("nonsense"), AudioQuality::Normal);
    }
}
