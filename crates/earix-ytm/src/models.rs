//! Minimal InnerTube response shapes.
//!
//! Only the fields the player path needs are modelled; the full ~90-model
//! catalogue comes with the browse/search slice. Unknown fields are ignored so a
//! server-side addition cannot break parsing.

use serde::{Deserialize, Deserializer};

/// InnerTube sends some numeric fields as strings (`"expiresInSeconds": "21540"`).
fn opt_i64_lenient<'de, D>(deserializer: D) -> Result<Option<i64>, D::Error>
where
    D: Deserializer<'de>,
{
    let value = Option::<serde_json::Value>::deserialize(deserializer)?;
    Ok(match value {
        Some(serde_json::Value::String(s)) => s.parse().ok(),
        Some(serde_json::Value::Number(n)) => n.as_i64(),
        _ => None,
    })
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PlayerResponse {
    #[serde(default)]
    pub playability_status: Option<PlayabilityStatus>,
    #[serde(default)]
    pub streaming_data: Option<StreamingData>,
    #[serde(default)]
    pub video_details: Option<VideoDetails>,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PlayabilityStatus {
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub reason: Option<String>,
}

impl PlayabilityStatus {
    pub fn is_ok(&self) -> bool {
        self.status == "OK"
    }
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct StreamingData {
    #[serde(default, deserialize_with = "opt_i64_lenient")]
    pub expires_in_seconds: Option<i64>,
    #[serde(default)]
    pub formats: Vec<Format>,
    #[serde(default)]
    pub adaptive_formats: Vec<Format>,
    #[serde(default)]
    pub hls_manifest_url: Option<String>,
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct Format {
    #[serde(default)]
    pub itag: i32,
    #[serde(default)]
    pub url: Option<String>,
    #[serde(default)]
    pub mime_type: String,
    #[serde(default)]
    pub bitrate: i64,
    #[serde(default)]
    pub content_length: Option<String>,
    #[serde(default)]
    pub audio_sample_rate: Option<String>,
    #[serde(default)]
    pub loudness_db: Option<f64>,
    #[serde(default)]
    pub approx_duration_ms: Option<String>,
}

impl Format {
    pub fn is_audio(&self) -> bool {
        self.mime_type.starts_with("audio/")
    }

    pub fn content_length_bytes(&self) -> Option<i64> {
        self.content_length.as_deref().and_then(|s| s.parse().ok())
    }
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct VideoDetails {
    #[serde(default)]
    pub video_id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub length_seconds: Option<String>,
    #[serde(default)]
    pub is_live_content: Option<bool>,
}

impl VideoDetails {
    pub fn duration_ms(&self) -> Option<u64> {
        self.length_seconds
            .as_deref()
            .and_then(|s| s.parse::<u64>().ok())
            .map(|s| s * 1000)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const FIXTURE: &str = r#"{
      "playabilityStatus": {"status": "OK"},
      "streamingData": {
        "expiresInSeconds": "21540",
        "formats": [
          {"itag": 18, "url": "https://cdn.invalid/v18", "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"", "bitrate": 500000, "contentLength": "3600000"}
        ],
        "adaptiveFormats": [
          {"itag": 140, "url": "https://cdn.invalid/a140", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 129000, "contentLength": "3900000", "audioSampleRate": "44100", "loudnessDb": -3.2},
          {"itag": 251, "url": "https://cdn.invalid/a251", "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000}
        ]
      },
      "videoDetails": {"videoId": "dQw4w9WgXcQ", "title": "Never Gonna Give You Up", "author": "Rick Astley", "lengthSeconds": "213"}
    }"#;

    #[test]
    fn parses_player_response_and_ignores_unknown_fields() {
        let parsed: PlayerResponse = serde_json::from_str(FIXTURE).unwrap();
        assert!(parsed.playability_status.unwrap().is_ok());
        let streaming = parsed.streaming_data.unwrap();
        assert_eq!(streaming.expires_in_seconds, Some(21_540));
        assert_eq!(streaming.adaptive_formats.len(), 2);
        assert_eq!(streaming.formats[0].content_length_bytes(), Some(3_600_000));
        assert_eq!(parsed.video_details.unwrap().duration_ms(), Some(213_000));
    }

    #[test]
    fn mime_type_decides_audio() {
        let parsed: PlayerResponse = serde_json::from_str(FIXTURE).unwrap();
        let streaming = parsed.streaming_data.unwrap();
        assert!(streaming.adaptive_formats[0].is_audio());
        assert!(!streaming.formats[0].is_audio());
    }

    #[test]
    fn non_ok_playability_is_visible() {
        let parsed: PlayerResponse = serde_json::from_str(
            r#"{"playabilityStatus":{"status":"AGE_CHECK_REQUIRED","reason":"Sign in"}}"#,
        )
        .unwrap();
        let status = parsed.playability_status.unwrap();
        assert!(!status.is_ok());
        assert_eq!(status.reason.as_deref(), Some("Sign in"));
    }
}
