//! The UniFFI surface.
//!
//! Deliberately coarse: one call per user action or per track resolution. There
//! is no per-frame or per-sample crossing, and every queue mutation returns a
//! full snapshot with a revision so two Compose screens cannot disagree about
//! what is playing.

#![cfg_attr(test, allow(clippy::unwrap_used, clippy::expect_used, clippy::panic))]

use std::sync::{Arc, Mutex};

use earix_core::queue::{Queue, QueueItem, Repeat};
use earix_core::{CoreError, VideoId};
use earix_lyrics::LyricsError;
use earix_ytm::select::{select_audio, AudioQuality, SelectError};
use earix_ytm::ExtractError;

uniffi::setup_scaffolding!();

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Track {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub duration_ms: Option<i64>,
}

impl Track {
    fn into_item(self) -> Result<QueueItem, EarixError> {
        let video_id = VideoId::parse(&self.video_id).map_err(|_| EarixError::InvalidVideoId {
            id: self.video_id.clone(),
        })?;
        Ok(QueueItem {
            video_id,
            title: self.title,
            artist: self.artist,
            duration_ms: self.duration_ms.map(|ms| ms.max(0) as u64),
        })
    }

    fn from_item(item: &QueueItem) -> Self {
        Self {
            video_id: item.video_id.to_string(),
            title: item.title.clone(),
            artist: item.artist.clone(),
            duration_ms: item.duration_ms.map(|ms| ms as i64),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct AdvanceOutcome {
    pub snapshot: QueueSnapshot,
    pub playing: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct QueueSnapshot {
    pub revision: i64,
    pub items: Vec<Track>,
    pub current_index: Option<i32>,
    pub current_video_id: Option<String>,
    pub repeat: String,
    pub shuffle: bool,
}

impl QueueSnapshot {
    fn empty() -> Self {
        Self {
            revision: 0i64,
            items: Vec::new(),
            current_index: None,
            current_video_id: None,
            repeat: "off".into(),
            shuffle: false,
        }
    }
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum EarixError {
    #[error("invalid video id: {id}")]
    InvalidVideoId { id: String },
    #[error("index {index} out of bounds (len {len})")]
    IndexOutOfBounds { index: i32, len: i32 },
    #[error("queue is empty")]
    QueueEmpty,
    #[error("invalid repeat mode: {mode}")]
    InvalidRepeat { mode: String },
    #[error("unknown item: {id}")]
    UnknownItem { id: String },
}

impl From<CoreError> for EarixError {
    fn from(err: CoreError) -> Self {
        match err {
            CoreError::InvalidVideoId(id) => Self::InvalidVideoId { id },
            CoreError::QueueEmpty => Self::QueueEmpty,
            CoreError::IndexOutOfBounds { index, len } => Self::IndexOutOfBounds {
                index: index as i32,
                len: len as i32,
            },
            CoreError::UnknownItem(id) => Self::UnknownItem { id },
            CoreError::InvalidRepeat(mode) => Self::InvalidRepeat { mode },
        }
    }
}

/// The playback queue. Owned by Rust; the UI renders snapshots.
#[derive(uniffi::Object)]
pub struct PlayerEngine {
    queue: Mutex<Queue>,
}

impl Default for PlayerEngine {
    fn default() -> Self {
        Self {
            queue: Mutex::new(Queue::new()),
        }
    }
}

impl PlayerEngine {
    fn snapshot_locked(&self, queue: &Queue) -> QueueSnapshot {
        QueueSnapshot {
            revision: queue.revision().0 as i64,
            items: queue.items().iter().map(Track::from_item).collect(),
            current_index: queue.current_index().map(|i| i as i32),
            current_video_id: queue.current().map(|i| i.video_id.to_string()),
            repeat: queue.repeat().as_str().to_owned(),
            shuffle: queue.shuffle(),
        }
    }

    fn with_queue<T>(
        &self,
        f: impl FnOnce(&mut Queue) -> Result<T, EarixError>,
    ) -> Result<(T, QueueSnapshot), EarixError> {
        let mut guard = self.queue.lock().map_err(|_| EarixError::QueueEmpty)?;
        let value = f(&mut guard)?;
        let snapshot = self.snapshot_locked(&guard);
        Ok((value, snapshot))
    }
}

#[uniffi::export]
impl PlayerEngine {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    /// Replace the queue. Returns the new snapshot.
    pub fn set_queue(&self, tracks: Vec<Track>, start: i32) -> Result<QueueSnapshot, EarixError> {
        let items: Vec<QueueItem> = tracks
            .into_iter()
            .map(Track::into_item)
            .collect::<Result<_, _>>()?;
        let (_, snap) = self.with_queue(|q| {
            q.replace(items, start.max(0) as usize)?;
            Ok(())
        })?;
        Ok(snap)
    }

    pub fn append(&self, tracks: Vec<Track>) -> Result<QueueSnapshot, EarixError> {
        let items: Vec<QueueItem> = tracks
            .into_iter()
            .map(Track::into_item)
            .collect::<Result<_, _>>()?;
        let (_, snap) = self.with_queue(|q| {
            q.append(items)?;
            Ok(())
        })?;
        Ok(snap)
    }

    pub fn insert_next(&self, track: Track) -> Result<QueueSnapshot, EarixError> {
        let item = track.into_item()?;
        let (_, snap) = self.with_queue(|q| {
            q.insert_next(item)?;
            Ok(())
        })?;
        Ok(snap)
    }

    pub fn remove_at(&self, index: i32) -> Result<QueueSnapshot, EarixError> {
        let (_, snap) = self.with_queue(|q| {
            q.remove_at(index.max(0) as usize)?;
            Ok(())
        })?;
        Ok(snap)
    }

    pub fn move_item(&self, from: i32, to: i32) -> Result<QueueSnapshot, EarixError> {
        let (_, snap) = self.with_queue(|q| {
            q.move_item(from.max(0) as usize, to.max(0) as usize)?;
            Ok(())
        })?;
        Ok(snap)
    }

    /// Jump to an index in play order; returns the index the UI should play.
    pub fn play_at(&self, index: i32) -> Result<QueueSnapshot, EarixError> {
        let (_, snap) = self.with_queue(|q| {
            q.play_at(index.max(0) as usize)?;
            Ok(())
        })?;
        Ok(snap)
    }

    /// Advance for natural track end. `playing == false` means stop at the end.
    pub fn advance(&self) -> AdvanceOutcome {
        let Ok(mut guard) = self.queue.lock() else {
            return AdvanceOutcome {
                snapshot: QueueSnapshot::empty(),
                playing: false,
            };
        };
        let next = guard.advance();
        AdvanceOutcome {
            snapshot: self.snapshot_locked(&guard),
            playing: next.is_some(),
        }
    }

    pub fn previous(&self) -> AdvanceOutcome {
        let Ok(mut guard) = self.queue.lock() else {
            return AdvanceOutcome {
                snapshot: QueueSnapshot::empty(),
                playing: false,
            };
        };
        let prev = guard.previous();
        AdvanceOutcome {
            snapshot: self.snapshot_locked(&guard),
            playing: prev.is_some(),
        }
    }

    pub fn set_repeat(&self, mode: String) -> Result<QueueSnapshot, EarixError> {
        let parsed = Repeat::parse(&mode)?;
        let (_, snap) = self.with_queue(|q| {
            q.set_repeat(parsed);
            Ok(())
        })?;
        Ok(snap)
    }

    pub fn set_shuffle(&self, shuffle: bool) -> Result<QueueSnapshot, EarixError> {
        let (_, snap) = self.with_queue(|q| {
            q.set_shuffle(shuffle);
            Ok(())
        })?;
        Ok(snap)
    }

    pub fn clear(&self) -> QueueSnapshot {
        let Ok(mut guard) = self.queue.lock() else {
            return QueueSnapshot::empty();
        };
        guard.clear();
        self.snapshot_locked(&guard)
    }

    pub fn snapshot(&self) -> QueueSnapshot {
        let Ok(guard) = self.queue.lock() else {
            return QueueSnapshot::empty();
        };
        self.snapshot_locked(&guard)
    }
}

// ---------------------------------------------------------------------------
// Stream resolution
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ExtractedStream {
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

/// Everything one extractor call produced, so Rust does not need a second call
/// to learn the expiry or the playback nonce.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Extraction {
    pub formats: Vec<ExtractedStream>,
    pub expires_in_seconds: Option<i64>,
    pub cpn: Option<String>,
    /// Which tier answered ("local", "pipepipe.dev", "brave"); surfaced in the
    /// UI and logs so a silent tier downgrade is visible.
    pub tier: String,
}

#[derive(Debug, Clone, thiserror::Error, uniffi::Error)]
pub enum StreamFailure {
    #[error("all extraction tiers exhausted: {tiers:?}")]
    TierExhausted { tiers: Vec<String> },
    #[error("playability rejected: {reason}")]
    Playability { reason: String },
    // Named `detail`, not `message`: UniFFI's Kotlin generator emits a
    // `val message` for such a field, which Kotlin rejects as hiding
    // Throwable.message.
    #[error("network failure: {detail}")]
    Network { detail: String },
    #[error("no playable {kind} format in {count} candidates")]
    NoPlayableFormat { kind: String, count: i32 },
    #[error("stream URL expired; re-resolve")]
    UrlExpired,
}

impl From<ExtractError> for StreamFailure {
    fn from(err: ExtractError) -> Self {
        match err {
            ExtractError::TierExhausted { tiers_tried } => {
                Self::TierExhausted { tiers: tiers_tried }
            }
            ExtractError::Playability { reason } => Self::Playability { reason },
            ExtractError::Network { message } => Self::Network { detail: message },
        }
    }
}

impl From<SelectError> for StreamFailure {
    fn from(err: SelectError) -> Self {
        match err {
            SelectError::NoPlayableFormat { kind, count } => Self::NoPlayableFormat {
                kind: kind.to_owned(),
                count: count as i32,
            },
        }
    }
}

/// Implemented in Kotlin by the three-tier extractor host.
#[uniffi::export(with_foreign)]
pub trait HostExtractor: Send + Sync {
    fn extract(&self, video_id: String) -> Result<Extraction, StreamFailure>;
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ResolvedStream {
    pub url: String,
    pub itag: i32,
    pub mime: String,
    pub codecs: Option<String>,
    pub content_length: Option<i64>,
    pub expires_at_unix: Option<i64>,
    pub loudness_db: Option<f64>,
    pub is_manifest: bool,
    pub tier: String,
}

fn host_format(stream: &ExtractedStream) -> earix_ytm::ExtractedFormat {
    earix_ytm::ExtractedFormat {
        itag: stream.itag,
        url: stream.url.clone(),
        mime: stream.mime.clone(),
        codecs: stream.codecs.clone(),
        bitrate: stream.bitrate,
        sample_rate: stream.sample_rate,
        content_length: stream.content_length,
        loudness_db: stream.loudness_db,
        is_audio: stream.is_audio,
        is_manifest: stream.is_manifest,
    }
}

fn is_manifest_url(url: &str) -> bool {
    let path = url.split('?').next().unwrap_or(url);
    path.ends_with(".m3u8") || path.ends_with("/manifest")
}

/// Append the playback nonce and a bounded range, mirroring the reference.
fn decorate(url: &str, cpn: Option<&str>, content_length: Option<i64>) -> String {
    if is_manifest_url(url) {
        return match cpn {
            Some(cpn) if !cpn.is_empty() => format!(
                "{url}{}cpn={cpn}",
                if url.contains('?') { '&' } else { '?' }
            ),
            _ => url.to_owned(),
        };
    }
    let range = content_length.unwrap_or(10_000_000);
    match cpn {
        Some(cpn) if !cpn.is_empty() => format!("{url}&cpn={cpn}&range=0-{range}"),
        _ => format!("{url}&range=0-{range}"),
    }
}

/// Resolve a playable audio URL for `video_id` through the host extractor.
///
/// One host call per resolution. Fails with [`StreamFailure::UrlExpired`] when the
/// caller already knows the URL is stale, so the caller re-resolves instead of
/// handing Media3 a dead URL.
#[uniffi::export]
pub fn resolve_audio(
    extractor: Arc<dyn HostExtractor>,
    video_id: String,
    quality: String,
    now_unix: i64,
) -> Result<ResolvedStream, StreamFailure> {
    let _ = VideoId::parse(&video_id).map_err(|_| StreamFailure::Playability {
        reason: format!("invalid video id {video_id}"),
    })?;
    let extraction = extractor.extract(video_id)?;
    let formats: Vec<earix_ytm::ExtractedFormat> =
        extraction.formats.iter().map(host_format).collect();
    let picked = select_audio(&formats, AudioQuality::parse(&quality))?;
    let expires_at_unix = extraction
        .expires_in_seconds
        .map(|secs| now_unix.saturating_add(secs));
    if let Some(expiry) = expires_at_unix {
        if earix_ytm::resolve::is_expired(now_unix, Some(expiry)) {
            return Err(StreamFailure::UrlExpired);
        }
    }
    Ok(ResolvedStream {
        url: decorate(
            &picked.url,
            extraction.cpn.as_deref(),
            picked.content_length,
        ),
        itag: picked.itag,
        mime: picked.mime.clone(),
        codecs: picked.codecs.clone(),
        content_length: picked.content_length,
        expires_at_unix,
        loudness_db: picked.loudness_db,
        is_manifest: is_manifest_url(&picked.url),
        tier: extraction.tier,
    })
}

/// What the player should do with an HTTP status seen while reading a stream.
/// `"ok"` — keep playing; `"refresh"` — re-resolve; `"fatal"` — unplayable;
/// `"retry"` — transient.
#[uniffi::export]
pub fn http_action(status: i32) -> String {
    match status {
        403 => "refresh",
        410 => "fatal",
        s if (500..=599).contains(&s) => "retry",
        _ => "ok",
    }
    .to_owned()
}

// ---------------------------------------------------------------------------
// Artwork and lyrics
// ---------------------------------------------------------------------------

#[uniffi::export]
pub fn artwork_url(video_id: String) -> String {
    format!("https://i.ytimg.com/vi/{video_id}/hqdefault.jpg")
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LyricWordDto {
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub text: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LyricLineDto {
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub text: String,
    pub words: Vec<LyricWordDto>,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum LyricsFailure {
    #[error("empty lyric document")]
    Empty,
    #[error("no timed lines found")]
    NoTimedLines,
}

impl From<LyricsError> for LyricsFailure {
    fn from(err: LyricsError) -> Self {
        match err {
            LyricsError::Empty => Self::Empty,
            LyricsError::NoTimedLines => Self::NoTimedLines,
        }
    }
}

/// A parsed lyric document. Active-line lookup lives in Rust so the UI and any
/// future client share one definition of "current line".
#[derive(uniffi::Object)]
pub struct LyricsTimeline {
    inner: earix_lyrics::LyricsTimeline,
}

#[uniffi::export]
impl LyricsTimeline {
    #[uniffi::constructor]
    pub fn parse(
        text: String,
        offset_ms: i64,
        duration_ms: Option<i64>,
    ) -> Result<Arc<Self>, LyricsFailure> {
        let inner = earix_lyrics::parse_lrc(&text, offset_ms, duration_ms)?;
        Ok(Arc::new(Self { inner }))
    }

    #[uniffi::constructor]
    pub fn parse_ttml(
        text: String,
        offset_ms: i64,
        duration_ms: Option<i64>,
    ) -> Result<Arc<Self>, LyricsFailure> {
        let inner = earix_lyrics::parse_ttml(&text, offset_ms, duration_ms)?;
        Ok(Arc::new(Self { inner }))
    }

    #[uniffi::constructor]
    pub fn unsynced(text: String) -> Arc<Self> {
        Arc::new(Self {
            inner: earix_lyrics::LyricsTimeline::unsynced(&text),
        })
    }

    pub fn is_synced(&self) -> bool {
        self.inner.is_synced()
    }

    pub fn offset_ms(&self) -> i64 {
        self.inner.offset_ms()
    }

    pub fn lines(&self) -> Vec<LyricLineDto> {
        self.inner
            .lines()
            .iter()
            .map(|l| LyricLineDto {
                start_ms: l.start_ms,
                end_ms: l.end_ms,
                text: l.text.clone(),
                words: l
                    .words
                    .iter()
                    .map(|w| LyricWordDto {
                        start_ms: w.start_ms,
                        end_ms: w.end_ms,
                        text: w.text.clone(),
                    })
                    .collect(),
            })
            .collect()
    }

    pub fn active_index(&self, position_ms: i64) -> Option<i32> {
        self.inner.active_index(position_ms).map(|i| i as i32)
    }

    pub fn active_word_index(&self, position_ms: i64) -> Option<i32> {
        self.inner.active_word_index(position_ms).map(|i| i as i32)
    }

    pub fn line_progress(&self, position_ms: i64) -> Option<f32> {
        self.inner.line_progress(position_ms)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU32, Ordering};

    struct FakeHost {
        calls: AtomicU32,
        formats: Vec<ExtractedStream>,
        fail: bool,
    }

    impl HostExtractor for FakeHost {
        fn extract(&self, _video_id: String) -> Result<Extraction, StreamFailure> {
            self.calls.fetch_add(1, Ordering::SeqCst);
            if self.fail {
                return Err(StreamFailure::TierExhausted {
                    tiers: vec!["local".into(), "pipepipe.dev".into(), "brave".into()],
                });
            }
            Ok(Extraction {
                formats: self.formats.clone(),
                expires_in_seconds: Some(21_600),
                cpn: Some("abcdefghijklmnop".into()),
                tier: "local".into(),
            })
        }
    }

    fn stream(itag: i32, audio: bool, bitrate: i64) -> ExtractedStream {
        ExtractedStream {
            itag,
            url: format!("https://cdn.invalid/{itag}"),
            mime: if audio { "audio/mp4" } else { "video/mp4" }.into(),
            codecs: Some("mp4a.40.2".into()),
            bitrate,
            sample_rate: Some(44_100),
            content_length: Some(4_000_000),
            loudness_db: Some(-7.5),
            is_audio: audio,
            is_manifest: false,
        }
    }

    #[test]
    fn queue_snapshot_tracks_current_item_and_revision() {
        let engine = PlayerEngine::new();
        let snap = engine
            .set_queue(
                vec![
                    Track {
                        video_id: "dQw4w9WgXcQ".into(),
                        title: "One".into(),
                        artist: "A".into(),
                        duration_ms: Some(1_000),
                    },
                    Track {
                        video_id: "abcdefghijk".into(),
                        title: "Two".into(),
                        artist: "B".into(),
                        duration_ms: None,
                    },
                ],
                1,
            )
            .expect("queue");
        assert_eq!(snap.items.len(), 2);
        assert_eq!(snap.current_video_id.as_deref(), Some("abcdefghijk"));
        let first_rev = snap.revision;
        let moved = engine.move_item(0, 1).expect("move");
        assert!(moved.revision > first_rev);
        assert_eq!(moved.current_video_id.as_deref(), Some("abcdefghijk"));
    }

    #[test]
    fn invalid_ids_are_rejected_at_the_boundary() {
        let engine = PlayerEngine::new();
        let err = engine
            .set_queue(
                vec![Track {
                    video_id: "bad id".into(),
                    title: "x".into(),
                    artist: "y".into(),
                    duration_ms: None,
                }],
                0,
            )
            .unwrap_err();
        assert!(matches!(err, EarixError::InvalidVideoId { .. }));
    }

    #[test]
    fn advance_reports_stop_at_the_end() {
        let engine = PlayerEngine::new();
        engine
            .set_queue(
                vec![Track {
                    video_id: "dQw4w9WgXcQ".into(),
                    title: "only".into(),
                    artist: "a".into(),
                    duration_ms: Some(1),
                }],
                0,
            )
            .unwrap();
        let outcome = engine.advance();
        assert!(!outcome.playing, "the end of an unshuffled queue must stop");
        assert_eq!(
            outcome.snapshot.current_video_id.as_deref(),
            Some("dQw4w9WgXcQ")
        );
    }

    #[test]
    fn repeat_and_shuffle_survive_a_queue_replacement() {
        let engine = PlayerEngine::new();
        let track = |id: &str| Track {
            video_id: id.into(),
            title: id.into(),
            artist: String::new(),
            duration_ms: None,
        };

        engine
            .set_queue(vec![track("dQw4w9WgXcQ"), track("abcdefghijk")], 0)
            .unwrap();
        engine.set_repeat("all".into()).unwrap();
        engine.set_shuffle(true).unwrap();

        let replaced = engine
            .set_queue(vec![track("dQw4w9WgXcQ"), track("abcdefghijk")], 1)
            .unwrap();
        assert_eq!(replaced.repeat, "all");
        assert!(replaced.shuffle);
        assert_eq!(replaced.current_video_id.as_deref(), Some("abcdefghijk"));

        let appended = engine.append(vec![track("zzzzzzzzzzz")]).unwrap();
        assert_eq!(appended.items.len(), 3);
        assert!(appended.revision > replaced.revision);
        assert_eq!(appended.repeat, "all");
        assert!(appended.shuffle);
        assert_eq!(appended.current_video_id.as_deref(), Some("abcdefghijk"));
    }

    #[test]
    fn resolve_calls_the_host_exactly_once_and_decorates() {
        let host = Arc::new(FakeHost {
            calls: AtomicU32::new(0),
            formats: vec![stream(137, false, 2_000_000), stream(140, true, 128_000)],
            fail: false,
        });
        let resolved = resolve_audio(
            host.clone(),
            "dQw4w9WgXcQ".into(),
            "normal".into(),
            1_700_000_000,
        )
        .expect("resolved");
        assert_eq!(host.calls.load(Ordering::SeqCst), 1);
        assert_eq!(resolved.itag, 140);
        assert!(resolved.url.contains("cpn=abcdefghijklmnop"));
        assert!(resolved.url.contains("range=0-4000000"));
        assert_eq!(resolved.expires_at_unix, Some(1_700_021_600));
        assert_eq!(resolved.tier, "local");
    }

    #[test]
    fn resolve_surfaces_tier_exhaustion() {
        let host = Arc::new(FakeHost {
            calls: AtomicU32::new(0),
            formats: vec![],
            fail: true,
        });
        let err = resolve_audio(host, "dQw4w9WgXcQ".into(), "high".into(), 0).unwrap_err();
        match err {
            StreamFailure::TierExhausted { tiers } => assert_eq!(tiers.len(), 3),
            other => panic!("unexpected {other:?}"),
        }
    }

    #[test]
    fn resolve_rejects_already_expired_urls() {
        let host = Arc::new(FakeHost {
            calls: AtomicU32::new(0),
            formats: vec![stream(140, true, 128_000)],
            fail: false,
        });
        // A saturated expiry is still an expiry: at i64::MAX the URL is dead.
        let err = resolve_audio(host, "dQw4w9WgXcQ".into(), "normal".into(), i64::MAX).unwrap_err();
        assert!(matches!(err, StreamFailure::UrlExpired));
    }

    #[test]
    fn http_action_maps_403_to_refresh() {
        assert_eq!(http_action(403), "refresh");
        assert_eq!(http_action(410), "fatal");
        assert_eq!(http_action(503), "retry");
        assert_eq!(http_action(200), "ok");
        assert_eq!(http_action(206), "ok");
    }

    #[test]
    fn lyrics_object_answers_the_same_as_the_core() {
        let tl =
            LyricsTimeline::parse("[00:01.00]one\n[00:05.00]two".into(), 0, Some(10_000)).unwrap();
        assert!(tl.is_synced());
        assert_eq!(tl.lines().len(), 2);
        assert_eq!(tl.active_index(5_000), Some(1));
        assert_eq!(tl.active_index(200), None);
        assert!(matches!(
            LyricsTimeline::parse("".into(), 0, None).map(|_| ()),
            Err(LyricsFailure::Empty)
        ));
    }

    #[test]
    fn artwork_url_is_derived_not_invented() {
        assert_eq!(
            artwork_url("dQw4w9WgXcQ".into()),
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
        );
    }
}
